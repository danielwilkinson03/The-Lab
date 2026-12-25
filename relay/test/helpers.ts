import { applyD1Migrations } from 'cloudflare:test';
import { env as testEnv, exports } from 'cloudflare:workers';
import { Client, StreamableHTTPClientTransport } from '@modelcontextprotocol/client';
import habits from '../fixtures/habits.json';
import foodAndWeight from '../fixtures/records.json';
import workouts from '../fixtures/workouts.json';
import type { Env } from '../src/state';

export const env = testEnv as unknown as Env & { TEST_MIGRATIONS: any };
export const RELAY = 'https://relay.example';
export const CLIENT_ID = 'https://claude.ai/oauth/test-client';
export const CALLBACK = 'https://claude.ai/api/mcp/auth_callback';
export const PHONE_KEY = 'made-up-phone-key-'.padEnd(43, 'x');
export const FIRST_CODE = 'made-up-setup-code-0000000001';
export { habits };
/** Their revs go on from each other, so the last one's rev is how many there are. */
export const records: { kind: string; id: string; rev: number; deleted: boolean; data: any }[] = [...foodAndWeight, ...workouts.sent];

export const relay = (path: string, init?: RequestInit): Promise<Response> =>
  (exports as any).default.fetch(new Request(new URL(path, RELAY), { redirect: 'manual', ...init }));

export async function reset() {
  await applyD1Migrations(env.DB, env.TEST_MIGRATIONS);
  await env.DB.batch([
    env.DB.prepare('DELETE FROM records'),
    env.DB.prepare('DELETE FROM proposals'),
    env.DB.prepare('DELETE FROM sign_in_code'),
    env.DB.prepare('DELETE FROM state'),
    env.DB.prepare('INSERT INTO state (id) VALUES (1)'),
  ]);
  env.SETUP_CODE = FIRST_CODE;
}

export async function phone(method: string, path: string, body?: unknown, key = PHONE_KEY) {
  const response = await relay(`/sync/v1/${path}`, {
    method,
    headers: { Authorization: `Bearer ${key}`, 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  return { status: response.status, body: (await response.json()) as any };
}

export const ALL_ON = { nutrition: true, weight: true, goals: true, habits: true, workouts: true };
export async function pair() {
  await phone('POST', 'pair', { setup_code: FIRST_CODE, phone_key: PHONE_KEY });
  await phone('PUT', 'sections', ALL_ON);
}

let syncs = 0;
export const newSyncId = () => `test-sync-${++syncs}`;
type Sync = { mode?: 'full' | 'changes'; from?: number; to: number; time?: string; partSize?: number; habits?: { day: string; habits: object[] } };
export async function sync(list: unknown[], { mode = 'full', from = 0, to, time, partSize = 90, habits }: Sync) {
  const sync_id = newSyncId();
  const phone_time = time ?? '2031-04-06T00:30:00+02:00';
  const started = await phone('POST', 'start', { format: 1, sync_id, mode, from_rev: from, to_rev: to, phone_time });
  if (started.status !== 200) return started;
  let part = 0;
  for (let i = 0; i < list.length; i += partSize) {
    const sent = await phone('POST', 'records', { sync_id, part: ++part, records: list.slice(i, i + partSize) });
    if (sent.status !== 200) return sent;
  }
  if (habits) {
    const sent = await phone('PUT', 'habits', { sync_id, ...habits });
    if (sent.status !== 200) return sent;
  }
  return phone('POST', 'finish', { sync_id, parts: part, current_rev: to });
}
export const syncAll = () => sync(records, { to: records.length, habits: habits.sent });

const base64url = (bytes: Uint8Array) =>
  btoa(String.fromCharCode(...bytes)).replaceAll('+', '-').replaceAll('/', '_').replaceAll('=', '');
const VERIFIER = 'made-up-verifier-'.padEnd(60, 'v');

export async function authorizeUrl(changes: Record<string, string> = {}) {
  const challenge = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(VERIFIER));
  const query = new URLSearchParams({
    response_type: 'code',
    client_id: CLIENT_ID,
    redirect_uri: CALLBACK,
    scope: 'lab:use offline_access',
    state: 'made-up-state',
    resource: `${RELAY}/mcp`,
    code_challenge: base64url(new Uint8Array(challenge)),
    code_challenge_method: 'S256',
    ...changes,
  });
  return `/authorize?${query}`;
}

export async function openSignIn() {
  const response = await relay(await authorizeUrl());
  return readPage(response);
}

export async function readPage(response: Response) {
  const html = await response.text();
  return {
    response,
    html,
    handle: /name="handle" value="([^"]+)"/.exec(html)?.[1] ?? '',
    cookie: response.headers.getSetCookie().map((c) => c.split(';')[0]).join('; '),
  };
}

export const submitCode = (page: { handle: string; cookie: string }, code: string, decision = 'approve') =>
  relay('/authorize', {
    method: 'POST',
    headers: { Cookie: page.cookie, 'Content-Type': 'application/x-www-form-urlencoded', Origin: RELAY },
    body: new URLSearchParams({ handle: page.handle, code, decision }),
  });

export const token = async (fields: Record<string, string>) => {
  const response = await relay('/oauth/token', {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({ client_id: CLIENT_ID, resource: `${RELAY}/mcp`, ...fields }),
  });
  return { status: response.status, body: (await response.json()) as any };
};

export async function signIn() {
  const { body } = await phone('POST', 'sign-in-code');
  const answer = await submitCode(await openSignIn(), body.code);
  const code = new URL(answer.headers.get('Location')!).searchParams.get('code')!;
  const tokens = await token({ grant_type: 'authorization_code', code, redirect_uri: CALLBACK, code_verifier: VERIFIER });
  return tokens.body as { access_token: string; refresh_token: string };
}

/** Talks to the relay the way Claude does, with the official client. */
export async function claude(accessToken: string) {
  const client = new Client({ name: 'test', version: '1' });
  await client.connect(
    new StreamableHTTPClientTransport(new URL('/mcp', RELAY), {
      requestInit: { headers: { Authorization: `Bearer ${accessToken}` } },
      fetch: (url: string | URL, init?: RequestInit) => relay(String(url), init),
    } as any),
  );
  const call = async (name: string, args: Record<string, unknown> = {}) => {
    const result = (await client.callTool({ name, arguments: args })) as any;
    const text = result.content[0].text as string;
    return result.isError ? { error: text } : JSON.parse(text);
  };
  return { client, call };
}

export const rawMcp = (accessToken?: string) =>
  relay('/mcp', {
    method: 'POST',
    headers: {
      ...(accessToken ? { Authorization: `Bearer ${accessToken}` } : {}),
      'Content-Type': 'application/json',
      Accept: 'application/json, text/event-stream',
    },
    body: JSON.stringify({ jsonrpc: '2.0', id: 1, method: 'tools/list', params: {} }),
  });

export const rowCount = async () => (await env.DB.prepare('SELECT COUNT(*) AS n FROM records').first<{ n: number }>())!.n;
