import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { CLIENT_ID, env, FIRST_CODE, PHONE_KEY, RELAY, authorizeUrl, claude, openSignIn, pair, phone, rawMcp, readPage, relay, reset, signIn, submitCode, syncAll, token } from './helpers';

const newCode = async () => (await phone('POST', 'sign-in-code')).body.code as string;

beforeEach(async () => {
  await reset();
  await pair();
});
afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
});

test('without a sign-in, nothing is readable', async () => {
  for (const attempt of [undefined, 'made-up-token', 'owner:made:up', PHONE_KEY]) {
    const response = await rawMcp(attempt);
    expect(response.status).toBe(401);
    expect(response.headers.get('WWW-Authenticate')).toContain(`${RELAY}/.well-known/oauth-protected-resource/mcp`);
  }
  expect((await relay('/mcp')).status).toBe(401);
  expect((await relay('/')).status).toBe(404);
});

test('the relay tells Claude how to sign in, and offers no open registration', async () => {
  const metadata = (await (await relay('/.well-known/oauth-authorization-server')).json()) as any;
  expect(metadata).toMatchObject({ issuer: RELAY, client_id_metadata_document_supported: true, code_challenge_methods_supported: ['S256'] });
  expect(metadata.token_endpoint_auth_methods_supported).toContain('none');
  expect(metadata).not.toHaveProperty('registration_endpoint');
  const resource = await (await relay('/.well-known/oauth-protected-resource/mcp')).json();
  expect(resource).toMatchObject({ resource: `${RELAY}/mcp`, authorization_servers: [RELAY] });
});

test('a code from the app signs Claude in, once', async () => {
  const code = await newCode();
  const page = await openSignIn();
  expect(page.response.status).toBe(200);
  expect(page.html).toContain('claude.ai');
  expect(page.html).not.toContain('<b>');
  expect(page.response.headers.get('Content-Security-Policy')).toContain("frame-ancestors 'none'");
  const second = await openSignIn();
  const answer = await submitCode(page, code.toLowerCase().replace('-', ' '));
  expect(answer.status).toBe(302);
  expect(answer.headers.get('Location')).toMatch(/^https:\/\/claude\.ai\/api\/mcp\/auth_callback\?/);
  expect((await submitCode(second, code)).status).toBe(403);
});

test('five wrong tries kill the code', async () => {
  const code = await newCode();
  let page = await openSignIn();
  for (let i = 0; i < 4; i++) {
    page = await readPage(await submitCode(page, 'WRONG-ONE'));
    expect(page.html).toContain('did not work');
  }
  const spare = await openSignIn();
  expect((await submitCode(page, 'WRONG-ONE')).status).toBe(403);
  expect((await submitCode(spare, code)).status).toBe(403);
});

test('a wrong code can be corrected on the same page', async () => {
  const code = await newCode();
  const again = await readPage(await submitCode(await openSignIn(), 'WRONG-ONE'));
  expect((await submitCode(again, code)).status).toBe(302);
});

test('forms without a sign-in page behind them use up nothing', async () => {
  const code = await newCode();
  for (let i = 0; i < 6; i++) expect((await submitCode({ handle: '', cookie: '' }, 'x')).status).toBe(400);
  const page = await openSignIn();
  expect((await submitCode({ ...page, cookie: '' }, code)).status).toBe(400);
  expect((await submitCode(page, code)).status).toBe(302);
});

test('a code dies after 10 minutes, and when a newer one is made', async () => {
  const old = await newCode();
  const latest = await newCode();
  const page = await readPage(await submitCode(await openSignIn(), old));
  expect(page.response.status).toBe(403);
  vi.useFakeTimers({ toFake: ['Date'], now: Date.now() + 10 * 60 * 1000 + 1000 });
  expect((await submitCode(page, latest)).status).toBe(403);
  expect((await openSignIn()).html).toContain('Get a code from The Lab');
});

test('only Claude at its own address can ask', async () => {
  await newCode();
  const strangers: Record<string, string>[] = [
    { redirect_uri: 'https://evil.example/callback' },
    { redirect_uri: 'http://localhost/callback' },
    { client_id: 'https://evil.example/client' },
    { client_id: 'https://claude.ai.evil.example/client' },
    { client_id: 'made-up' },
  ];
  for (const change of strangers) {
    const response = await relay(await authorizeUrl(change));
    expect(response.status).toBe(403);
    expect(await response.text()).not.toContain('<form');
  }
});

test('strangers can not use the token address to make the relay visit other sites', async () => {
  const outside = vi.spyOn(globalThis, 'fetch');
  const ask = (body: BodyInit, headers = {}) => relay('/oauth/token', { method: 'POST', headers, body });
  const evil = 'https://evil.example/client';
  const form = (...pairs: [string, string][]) => new URLSearchParams([['grant_type', 'refresh_token'], ['refresh_token', 'x'], ...pairs]);
  for (const response of [
    await ask(form(['client_id', evil])),
    await ask(form(['client_id', CLIENT_ID], ['client_id', evil])),
    await ask(form(['client_id', CLIENT_ID], ['client_assertion', 'a.b.c'])),
    await ask(form(), { Authorization: `Basic ${btoa(`${encodeURIComponent(evil)}:x`)}` }),
    await ask('not a form'),
  ]) {
    expect(response.status).toBe(400);
  }
  expect(outside).not.toHaveBeenCalled();
});

test('a new setup code cuts Claude off before the new phone is set up', async () => {
  const tokens = await signIn();
  const code = await newCode();
  const page = await openSignIn();
  env.SETUP_CODE = 'made-up-setup-code-0000000002';
  expect((await rawMcp(tokens.access_token)).status).toBe(401);
  expect((await token({ grant_type: 'refresh_token', refresh_token: tokens.refresh_token })).body.error).toBe('invalid_grant');
  expect((await submitCode(page, code)).status).toBe(403);
});

test('Cancel shares nothing', async () => {
  await newCode();
  const cancelled = await submitCode(await openSignIn(), '', 'deny');
  expect(cancelled.headers.get('Location')).toContain('error=access_denied');
});

test('disconnecting ends access at once, for old tokens and for refreshing', async () => {
  await syncAll();
  const tokens = await signIn();
  const { call } = await claude(tokens.access_token);
  expect(await call('get_overview')).toHaveProperty('food');
  const refreshed = await token({ grant_type: 'refresh_token', refresh_token: tokens.refresh_token });
  expect(refreshed.status).toBe(200);
  // Pretend the tidy-up of stored access failed, so only the pairing check is left to stop it.
  await env.DB.prepare("UPDATE state SET pairing_id = 'someone-else'").run();
  expect((await rawMcp(refreshed.body.access_token)).status).toBe(401);
  expect((await token({ grant_type: 'refresh_token', refresh_token: refreshed.body.refresh_token })).body.error).toBe('invalid_grant');

  const again = await signIn();
  expect((await rawMcp(again.access_token)).status).toBe(200);
  await phone('DELETE', 'copy');
  expect((await rawMcp(again.access_token)).status).toBe(401);
  expect((await token({ grant_type: 'refresh_token', refresh_token: again.refresh_token })).body.error).toBe('invalid_grant');
  expect((await env.OAUTH_KV.list({ prefix: 'grant:' })).keys).toHaveLength(0);
});

test('the log holds only the time, what was called and whether it worked', async () => {
  const lines: string[] = [];
  for (const level of ['log', 'info', 'warn', 'error', 'debug'] as const) {
    vi.spyOn(console, level).mockImplementation((...args) => void lines.push(args.map(String).join(' ')));
  }
  await syncAll();
  const { call } = await claude((await signIn()).access_token);
  await call('search_food_log', { query: 'oats' });
  await call('get_nutrition', { from: '2031-04-06', to: '2031-04-01' });
  await rawMcp('made-up-token');
  await relay('/sync/v1/oats?food=oats');
  await phone('POST', 'pair', { setup_code: FIRST_CODE, phone_key: 'bad' });
  expect(lines.length).toBeGreaterThan(5);
  for (const line of lines) {
    expect(Object.keys(JSON.parse(line))).toEqual(['time', 'what', 'ok']);
    expect(line).not.toContain('oats');
  }
});
