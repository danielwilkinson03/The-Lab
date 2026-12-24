// How Claude gets in: the owner types a short-lived code from The Lab on this page.
import { AuthorizationError, CimdFetchError, type ConsentDescription } from '@cloudflare/workers-oauth-provider';
import { type Env, getState, log, sha256, wasReplaced } from './state';

export const SCOPE = 'lab:use';
/** https://claude.com/docs/connectors/building/authentication.md */
const CLAUDE_CALLBACK = 'https://claude.ai/api/mcp/auth_callback';
const CLAUDE_HOST = 'claude.ai';
const OWNER = 'owner';

const CODE_LETTERS = 'ABCDEFGHJKMNPQRSTVWXYZ23456789'; // no look-alikes: I L O U 0 1
const CODE_LENGTH = 8;
const CODE_LIFETIME_MS = 10 * 60 * 1000;
const MAX_TRIES = 5;

export async function newSignInCode(env: Env, pairingId: string) {
  let code = '';
  while (code.length < CODE_LENGTH) {
    const byte = crypto.getRandomValues(new Uint8Array(1))[0]!;
    // Skip the bytes that would make some letters likelier than others.
    if (byte < 256 - (256 % CODE_LETTERS.length)) code += CODE_LETTERS[byte % CODE_LETTERS.length];
  }
  const expiresAt = Date.now() + CODE_LIFETIME_MS;
  await env.DB.prepare(
    `INSERT INTO sign_in_code (id, code_hash, pairing_id, expires_at, tries) VALUES (1, ?1, ?2, ?3, 0)
     ON CONFLICT (id) DO UPDATE SET code_hash = ?1, pairing_id = ?2, expires_at = ?3, tries = 0`,
  )
    .bind(await sha256(code), pairingId, expiresAt)
    .run();
  return { code: `${code.slice(0, 4)}-${code.slice(4)}`, expires_at: new Date(expiresAt).toISOString() };
}

/** Uses up the code. Returns the pairing it belongs to, or null if it is wrong, late or worn out. */
async function redeem(env: Env, typed: string): Promise<string | null> {
  const hash = await sha256(typed.toUpperCase().replace(/[^A-Z0-9]/g, ''));
  // Count the try before looking at the answer, so parallel guesses can't share one.
  const code = await env.DB.prepare(
    `UPDATE sign_in_code SET tries = tries + 1 WHERE tries < ?1 AND expires_at > ?2 RETURNING code_hash`,
  )
    .bind(MAX_TRIES, Date.now())
    .first<{ code_hash: string }>();
  if (code?.code_hash !== hash) return null;
  const used = await env.DB.prepare('DELETE FROM sign_in_code WHERE code_hash = ?1 RETURNING pairing_id')
    .bind(hash)
    .first<{ pairing_id: string }>();
  return used && (await isCurrent(env, used)) ? used.pairing_id : null;
}

async function hasLiveCode(env: Env) {
  const code = await env.DB.prepare('SELECT pairing_id FROM sign_in_code WHERE tries < ?1 AND expires_at > ?2')
    .bind(MAX_TRIES, Date.now())
    .first<ClaudeAccess>();
  return code !== null && (await isCurrent(env, code));
}

/** Ends every access Claude was given. The pairing check in index.ts already blocks it; this tidies up. */
export async function revokeClaude(env: Env) {
  try {
    const grants = await env.OAUTH_PROVIDER.listUserGrants(OWNER);
    for (const grant of grants.items) await env.OAUTH_PROVIDER.revokeGrant(grant.id, OWNER);
  } catch {
    log('tidy old access', false);
  }
}

export async function handleSignIn(request: Request, env: Env): Promise<Response> {
  try {
    if (request.method === 'GET') return await showPage(request, env);
    if (request.method === 'POST') return await submit(request, env);
    return new Response(null, { status: 405, headers: { Allow: 'GET, POST' } });
  } catch (error) {
    if (error instanceof AuthorizationError || error instanceof CimdFetchError) {
      return page('This sign-in link has expired or is not valid', '<p>Go back to Claude and connect again.</p>', 400);
    }
    log('sign in', false);
    return page('Something went wrong', '<p>Wait a minute, then go back to Claude and connect again.</p>', 500);
  }
}

async function showPage(request: Request, env: Env) {
  const params = new URL(request.url).searchParams;
  // Checked before anything is looked up, so a stranger's link can't make the relay fetch other sites.
  if (!isClaude(params.getAll('client_id')) || params.get('redirect_uri') !== CLAUDE_CALLBACK) {
    return page('Only Claude can connect here', '<p>Nothing was shared.</p>', 403);
  }
  if (!(await hasLiveCode(env))) {
    return needCode(200);
  }
  const authRequest = await env.OAUTH_PROVIDER.parseAuthRequest(request);
  const details = await env.OAUTH_PROVIDER.describeConsent(authRequest);
  const consent = await env.OAUTH_PROVIDER.beginConsent(authRequest);
  return codePage(consent.handle, details, consent.headers);
}

const needCode = (status: number, headers?: Headers) =>
  page(
    'Get a code from The Lab',
    `<p>Open <strong>The Lab</strong> on your phone, go to <strong>Claude connection</strong> and ask for a sign-in
     code. Then go back to Claude and press Connect again.</p>
     <p>Codes work once, last 10 minutes, and stop after 5 wrong tries.</p>`,
    status,
    headers,
  );

async function submit(request: Request, env: Env) {
  const form = await request.clone().formData();
  const field = (name: string) => String(form.get(name) ?? '').slice(0, 2000);
  if (field('decision') === 'deny') {
    const denied = await env.OAUTH_PROVIDER.denyConsent(request, field('handle'));
    return new Response(null, { status: 302, headers: denied.headers });
  }
  // The form is checked first, so a stray or expired one can't use up a try or the code itself.
  const approved = await env.OAUTH_PROVIDER.approveConsent(request, field('handle'), { scope: [SCOPE] });
  const pairingId = await redeem(env, field('code'));
  if (pairingId === null) {
    log('sign in', false);
    if (!(await hasLiveCode(env))) return needCode(403, approved.headers);
    // Each form works once, so another try needs a fresh one.
    const details = await env.OAUTH_PROVIDER.describeConsent(approved.request);
    const consent = await env.OAUTH_PROVIDER.beginConsent(approved.request);
    for (const cookie of approved.headers.getSetCookie()) consent.headers.append('Set-Cookie', cookie);
    return codePage(consent.handle, details, consent.headers, 'That code did not work. Check it and try again.');
  }
  const { redirectTo } = await env.OAUTH_PROVIDER.completeAuthorization({
    request: approved.request,
    userId: OWNER,
    metadata: {},
    scope: approved.request.scope,
    props: { pairing_id: pairingId } satisfies ClaudeAccess,
    revokeExistingGrants: true,
  });
  log('sign in', true);
  approved.headers.set('Location', redirectTo);
  return new Response(null, { status: 302, headers: approved.headers });
}

export type ClaudeAccess = { pairing_id: string };

/** Access given before a disconnect or a new setup is worthless, even while its token is still valid. */
export async function isCurrent(env: Env, access: ClaudeAccess | undefined) {
  const state = await getState(env.DB);
  return state.pairing_id !== null && access?.pairing_id === state.pairing_id && !(await wasReplaced(state, env));
}

/**
 * Token requests from anyone but Claude stop here. The sign-in library looks up whatever address a request
 * names as its app, so without this a stranger could make the relay visit any site.
 */
export async function isClaudeTokenRequest(request: Request) {
  if (request.headers.has('Authorization') || Number(request.headers.get('Content-Length') ?? 0) > 16_384) return false;
  try {
    const form = await request.clone().formData();
    return isClaude(form.getAll('client_id')) && !form.has('client_assertion');
  } catch {
    return false;
  }
}

function isClaude(clientIds: unknown[]) {
  const url = clientIds.length === 1 && typeof clientIds[0] === 'string' ? URL.parse(clientIds[0]) : null;
  return url?.protocol === 'https:' && url.host === CLAUDE_HOST;
}

const escape = (value: string) => value.replace(/[&<>"']/g, (char) => `&#${char.charCodeAt(0)};`);

function codePage(handle: string, details: ConsentDescription, headers: Headers, problem = '') {
  return page(
    'Connect Claude to The Lab?',
    `<p><strong>${escape(details.clientDomain ?? 'Claude')}</strong> is asking to read what The Lab has copied here, and to
       suggest changes. Nothing in The Lab changes until you approve it there. Access goes to <strong>${escape(details.redirectHost)}</strong>.</p>
     <p>Continue only if <strong>you</strong> just pressed Connect in your own Claude app. If someone sent you this
       link, close it: your code would give them your data.</p>
     ${problem && `<p role="alert"><strong>${problem}</strong></p>`}
     <form method="post">
       <input type="hidden" name="handle" value="${escape(handle)}">
       <label>Code from The Lab
         <input name="code" autocomplete="off" autocapitalize="characters" spellcheck="false" maxlength="20"></label>
       <button name="decision" value="approve">Allow</button>
       <button name="decision" value="deny" class="quiet">Cancel</button>
     </form>`,
    problem ? 403 : 200,
    headers,
  );
}

function page(title: string, body: string, status: number, headers = new Headers()) {
  headers.set('Content-Type', 'text/html; charset=utf-8');
  headers.set('Cache-Control', 'no-store');
  headers.set('Referrer-Policy', 'no-referrer');
  headers.set('X-Frame-Options', 'DENY');
  headers.set(
    'Content-Security-Policy',
    "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'",
  );
  return new Response(
    `<!doctype html>
<html lang="en">
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${title}</title>
<style>
  :root { color-scheme: light dark; }
  body { font: 18px/1.5 system-ui, sans-serif; max-width: 30rem; margin: 3rem auto; padding: 0 1.25rem; }
  h1 { font-size: 1.6rem; line-height: 1.2; }
  label { display: block; margin: 1.5rem 0 1rem; }
  input { display: block; box-sizing: border-box; width: 100%; padding: .75rem; margin-top: .25rem;
    font: 1.5rem ui-monospace, monospace; letter-spacing: .1em; }
  button { font: inherit; font-weight: 600; padding: .75rem 1.5rem; margin-right: .5rem; border: 0;
    border-radius: .5rem; background: #1f6f54; color: #fff; }
  button.quiet { background: none; color: inherit; }
</style>
<h1>${title}</h1>
${body}
</html>`,
    { status, headers },
  );
}
