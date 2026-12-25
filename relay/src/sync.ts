// What the phone calls. The phone holds the original; everything here is a copy.
import {
  FORMAT,
  KINDS,
  MAX_BODY_BYTES,
  type ReadRecord,
  Refusal,
  SECTIONS,
  check,
  cleanText,
  finishBody,
  habitsBody,
  offsetMinutes,
  pairBody,
  partBody,
  readRecord,
  sectionsBody,
  startBody,
} from './format';
import { SECTION_OF_CHANGE, saveAnswers, unanswered } from './proposals';
import { newSignInCode, revokeClaude } from './signin';
import { type Env, type State, getState, isOn, log, sha256, wasReplaced } from './state';

const MIN_SETUP_CODE_LENGTH = 26;

export async function handlePhone(request: Request, env: Env): Promise<Response> {
  const route = `${request.method} ${new URL(request.url).pathname}`;
  let ok = false;
  try {
    const answer = await dispatch(route, request, env);
    ok = true;
    return json(200, answer);
  } catch (error) {
    if (error instanceof Refusal) return json(error.status, { error: error.code, message: error.message });
    return json(500, { error: 'relay_failed', message: 'The relay could not finish this. Try again later.' });
  } finally {
    log(KNOWN_ROUTES.has(route) ? route : 'unknown route', ok);
  }
}

const KNOWN_ROUTES = new Set([
  'POST /sync/v1/pair',
  'GET /sync/v1/status',
  'PUT /sync/v1/sections',
  'POST /sync/v1/start',
  'POST /sync/v1/records',
  'PUT /sync/v1/habits',
  'POST /sync/v1/finish',
  'GET /sync/v1/proposals',
  'POST /sync/v1/proposals',
  'POST /sync/v1/sign-in-code',
  'DELETE /sync/v1/copy',
]);

async function dispatch(route: string, request: Request, env: Env): Promise<object> {
  if (!KNOWN_ROUTES.has(route)) throw new Refusal(404, 'not_found', 'No such address');
  if (route === 'POST /sync/v1/pair') return pair(await readBody(request), env);

  const keyHash = await sha256(/^Bearer (\S+)$/.exec(request.headers.get('Authorization') ?? '')?.[1] ?? '');
  const state = await getState(env.DB);
  if (route === 'DELETE /sync/v1/copy' && keyHash === state.disconnected_key_hash) return { disconnected: true };
  const refused = new Refusal(401, 'not_connected', 'This phone is not connected to the relay');
  if (state.key_hash === null || keyHash !== state.key_hash) throw refused;
  // Even a phone that was cut off may delete the copy: that can only take data away.
  if (route === 'DELETE /sync/v1/copy') return disconnect(env, keyHash);
  if (await wasReplaced(state, env)) throw refused;

  switch (route) {
    case 'GET /sync/v1/status':
      return status(env, state);
    case 'PUT /sync/v1/sections':
      return setSections(await readBody(request), env, keyHash);
    case 'POST /sync/v1/start':
      return start(await readBody(request), env, keyHash);
    case 'POST /sync/v1/records':
      return savePart(await readBody(request), env, state);
    case 'PUT /sync/v1/habits':
      return saveHabits(await readBody(request), env, state);
    case 'POST /sync/v1/finish':
      return finish(await readBody(request), env, keyHash);
    case 'GET /sync/v1/proposals':
      return unanswered(env);
    case 'POST /sync/v1/proposals':
      return saveAnswers(await readBody(request), env, keyHash);
    default:
      return newSignInCode(env, state.pairing_id!);
  }
}

async function pair(body: unknown, env: Env) {
  const { setup_code, phone_key } = check(pairBody, body);
  const codeHash = await sha256(setup_code);
  if (!env.SETUP_CODE || env.SETUP_CODE.length < MIN_SETUP_CODE_LENGTH || codeHash !== (await sha256(env.SETUP_CODE))) {
    throw new Refusal(403, 'wrong_setup_code', 'That setup code is not valid');
  }
  const keyHash = await sha256(phone_key);
  const pairingId = crypto.randomUUID();
  const [saved] = await env.DB.batch([
    env.DB.prepare(
      `UPDATE state SET pairing_id = ?1, key_hash = ?2, used_code_hash = ?3, disconnected_key_hash = NULL,
         ${ALL_OFF}, ${FORGET_SYNC}
       WHERE id = 1 AND used_code_hash IS NOT ?3`,
    ).bind(pairingId, keyHash, codeHash),
    env.DB.prepare('DELETE FROM records WHERE (SELECT pairing_id FROM state) = ?1').bind(pairingId),
    // A phone set up again counts its changes from another number, so an old base_rev means nothing to it.
    env.DB.prepare('DELETE FROM proposals WHERE (SELECT pairing_id FROM state) = ?1').bind(pairingId),
    env.DB.prepare('DELETE FROM sign_in_code WHERE pairing_id IS NOT (SELECT pairing_id FROM state)'),
  ]);
  if (saved!.meta.changes === 0) {
    // Same code again: fine if it is this phone repeating itself after a lost answer.
    if ((await getState(env.DB)).key_hash === keyHash) return { connected: true };
    throw new Refusal(403, 'setup_code_used', 'That setup code was already used. Make a new one.');
  }
  await revokeClaude(env);
  return { connected: true };
}

const ALL_OFF = SECTIONS.map((section) => `${section}_on = 0`).join(', ');
const CANCEL_SYNC = `sync_id = NULL, sync_from_rev = NULL, sync_to_rev = NULL, sync_started_at = NULL,
  sync_utc_offset_minutes = NULL, parts_received = 0, sync_last_rev = NULL, sync_last_kind = NULL, sync_last_id = NULL`;
const FORGET_SYNC = `synced_rev = NULL, complete = 0, data_as_of = NULL, last_sync_id = NULL, ${CANCEL_SYNC}`;

async function status(env: Env, state: State) {
  const counts = await env.DB.prepare('SELECT kind, COUNT(*) AS n FROM records GROUP BY kind').all<{
    kind: string;
    n: number;
  }>();
  return {
    format: FORMAT,
    sections: Object.fromEntries(SECTIONS.map((section) => [section, isOn(state, section)])),
    synced_rev: state.synced_rev,
    complete: state.complete === 1,
    data_as_of: state.data_as_of,
    running_sync: state.sync_id && progress(state),
    record_counts: Object.fromEntries(counts.results.map((row) => [row.kind, row.n])),
  };
}

type Place = { rev: number; kind: string; id: string };
const lastReceived = (state: State): Place | null =>
  state.sync_last_id === null
    ? null
    : { rev: state.sync_last_rev!, kind: state.sync_last_kind!, id: state.sync_last_id };
/** One save can stamp the same rev on many records, so kind and then id settle the order. */
const comesAfter = (a: Place, b: Place) =>
  a.rev !== b.rev ? a.rev > b.rev : a.kind !== b.kind ? a.kind > b.kind : a.id > b.id;

/** Where to carry on: everything up to and including `received_through` is saved. */
const progress = (state: State) => ({
  sync_id: state.sync_id,
  parts_received: state.parts_received,
  received_through: lastReceived(state),
});

async function setSections(body: unknown, env: Env, keyHash: string) {
  const wanted = check(sectionsBody, body);
  const turnedOn = SECTIONS.map((s, i) => `(${s}_on = 0 AND ?${i + 2} = 1)`).join(' OR ');
  const changed = SECTIONS.map((s, i) => `${s}_on <> ?${i + 2}`).join(' OR ');
  const off = SECTIONS.filter((section) => !wanted[section]);
  // A recipe can be proposed but is never copied, so the two lists differ.
  const offKinds = off.flatMap((section) => KINDS[section]);
  const offChanges = Object.entries(SECTION_OF_CHANGE).flatMap(([type, section]) => (off.includes(section) ? [type] : []));
  await env.DB.batch([
    // Turning a kind on needs a full sync, because the phone has not been sending it.
    env.DB.prepare(
      `UPDATE state SET synced_rev = CASE WHEN ${turnedOn} THEN NULL ELSE synced_rev END,
         complete = CASE WHEN ${turnedOn} THEN 0 ELSE complete END,
         ${SECTIONS.map((s, i) => `${s}_on = ?${i + 2}`).join(', ')}, ${CANCEL_SYNC}
       WHERE key_hash = ?1 AND (${changed})`,
    ).bind(keyHash, ...SECTIONS.map((section) => Number(wanted[section]))),
    ...([['records WHERE kind', offKinds], ['proposals WHERE type', offChanges]] as const).map(([rows, gone]) =>
      env.DB.prepare(
        `DELETE FROM ${rows} IN (SELECT value FROM json_each(?2)) AND (SELECT key_hash FROM state) = ?1`,
      ).bind(keyHash, JSON.stringify(gone)),
    ),
  ]);
  return status(env, await getState(env.DB));
}

async function start(body: unknown, env: Env, keyHash: string) {
  const sync = check(startBody, body);
  if (sync.to_rev < sync.from_rev || (sync.mode === 'full' && sync.from_rev !== 0)) {
    throw new Refusal(400, 'bad_request', 'from_rev and to_rev do not fit together');
  }
  const state = await getState(env.DB);
  if (state.last_sync_id === sync.sync_id) throw new Refusal(409, 'sync_already_finished', 'Use a new sync_id');
  if (state.sync_id === sync.sync_id) {
    if (state.sync_from_rev !== sync.from_rev || state.sync_to_rev !== sync.to_rev) {
      throw new Refusal(409, 'sync_changed', 'A sync keeps its revs when it resumes. Use a new sync_id');
    }
    return progress(state);
  }
  const full = sync.mode === 'full';
  const [saved] = await env.DB.batch([
    env.DB.prepare(
      `UPDATE state SET sync_id = ?2, sync_from_rev = ?3, sync_to_rev = ?4, sync_started_at = ?5,
         sync_utc_offset_minutes = ?6, parts_received = 0, sync_last_rev = NULL, sync_last_kind = NULL, sync_last_id = NULL, complete = 0,
         synced_rev = CASE WHEN ?7 THEN NULL ELSE synced_rev END
       WHERE key_hash = ?1 AND (?7 OR synced_rev = ?3)`,
    ).bind(
      keyHash,
      sync.sync_id,
      sync.from_rev,
      sync.to_rev,
      new Date().toISOString(),
      offsetMinutes(sync.phone_time),
      Number(full),
    ),
    env.DB.prepare('DELETE FROM records WHERE ?2 AND (SELECT sync_id FROM state) = ?1').bind(
      sync.sync_id,
      Number(full),
    ),
  ]);
  if (saved!.meta.changes === 0) {
    throw new Refusal(409, 'full_sync_needed', 'The copy does not continue from from_rev. Send a full sync');
  }
  return { sync_id: sync.sync_id, parts_received: 0, received_through: null };
}

async function savePart(body: unknown, env: Env, state: State) {
  const part = check(partBody, body);
  const records = part.records.map(readRecord);
  requireRunning(state, part.sync_id);
  for (const [index, record] of records.entries()) {
    if (record.section && !isOn(state, record.section)) {
      throw new Refusal(400, 'section_off', `records.${index} is a kind of data that is switched off`);
    }
    if (record.rev <= state.sync_from_rev! || record.rev > state.sync_to_rev!) {
      throw new Refusal(400, 'rev_out_of_range', `records.${index}.rev is outside this sync`);
    }
  }
  // The next part, or the last one again if its answer got lost.
  if (part.part !== state.parts_received + 1 && part.part !== state.parts_received) {
    throw new Refusal(409, 'wrong_part', `Expected part ${state.parts_received + 1}`);
  }
  // In order, a sync that was cut off can carry on from the last record without skipping any.
  let previous = part.part === state.parts_received ? null : lastReceived(state);
  for (const [index, record] of records.entries()) {
    if (previous && !comesAfter(record, previous)) {
      throw new Refusal(400, 'wrong_order', `records.${index} does not come after the one before it`);
    }
    previous = record;
  }
  const newest = [...new Map(records.map((record) => [`${record.kind} ${record.id}`, record])).values()];
  const last: ReadRecord = records.at(-1)!;
  // Every statement re-checks the sync, so nothing lands after a disconnect or a newer sync.
  const running = '(SELECT sync_id FROM state) = ?2';
  const [, , saved] = await env.DB.batch([
    env.DB.prepare(
      `INSERT INTO records (kind, id, rev, day, sort_at, search, data)
       SELECT value ->> 'kind', value ->> 'id', value ->> 'rev', value ->> 'day', value ->> 'sort_at',
         value ->> 'search', value ->> 'data'
       FROM json_each(?1) WHERE ${running}
       ON CONFLICT (kind, id) DO UPDATE SET rev = excluded.rev, day = excluded.day, sort_at = excluded.sort_at,
         search = excluded.search, data = excluded.data
       WHERE excluded.rev > records.rev`,
    ).bind(JSON.stringify(newest.flatMap((r) => r.row ?? [])), part.sync_id),
    env.DB.prepare(
      `DELETE FROM records WHERE (kind, id) IN (SELECT value ->> 'kind', value ->> 'id' FROM json_each(?1))
         AND ${running}`,
    ).bind(JSON.stringify(newest.filter((r) => !r.row).map(({ kind, id }) => ({ kind, id }))), part.sync_id),
    env.DB.prepare(
      `UPDATE state SET sync_last_rev = CASE WHEN ?1 > parts_received THEN ?3 ELSE sync_last_rev END,
         sync_last_id = CASE WHEN ?1 > parts_received THEN ?4 ELSE sync_last_id END,
         sync_last_kind = CASE WHEN ?1 > parts_received THEN ?5 ELSE sync_last_kind END,
         parts_received = MAX(parts_received, ?1)
       WHERE sync_id = ?2`,
    ).bind(part.part, part.sync_id, last.rev, last.id, last.kind),
  ]);
  if (saved!.meta.changes === 0) requireRunning(await getState(env.DB), part.sync_id);
  return { parts_received: part.part };
}

/** Replaces everything known about habits. They change with the calendar, not only with a save, so there is no rev to go by. */
async function saveHabits(body: unknown, env: Env, state: State) {
  const { sync_id, day, habits } = check(habitsBody, body);
  requireRunning(state, sync_id);
  if (!isOn(state, 'habits')) throw new Refusal(400, 'section_off', 'Habits are switched off');
  const rows = habits.map((habit, place) => ({
    id: habit.id,
    rev: habit.version,
    place: String(place).padStart(4, '0'),
    data: JSON.stringify({
      ...habit,
      name: cleanText(habit.name, 100) || '(unnamed)',
      goal: habit.goal && { ...habit.goal, unit: habit.goal.unit && (cleanText(habit.goal.unit, 40) || null) },
    }),
  }));
  const running = '(SELECT sync_id FROM state) = ?2';
  await env.DB.batch([
    env.DB.prepare(`DELETE FROM records WHERE kind = 'habit' AND (SELECT sync_id FROM state) = ?1`).bind(sync_id),
    env.DB.prepare(
      `INSERT OR REPLACE INTO records (kind, id, rev, day, sort_at, search, data)
       SELECT 'habit', value ->> 'id', value ->> 'rev', ?3, value ->> 'place', '', value ->> 'data'
       FROM json_each(?1) WHERE ${running}`,
    ).bind(JSON.stringify(rows), sync_id, day),
  ]);
  requireRunning(await getState(env.DB), sync_id);
  return { habits: habits.length };
}

function requireRunning(state: State, syncId: string) {
  if (state.sync_id !== syncId) throw new Refusal(409, 'sync_not_running', 'That sync is not running. Start a new one');
}

async function finish(body: unknown, env: Env, keyHash: string) {
  const { sync_id, parts, current_rev } = check(finishBody, body);
  const saved = await env.DB.prepare(
    // A record changed since the sync began was left out of it, so the copy is whole only after the next one.
    `UPDATE state SET synced_rev = sync_to_rev, complete = sync_to_rev >= ?4, data_as_of = sync_started_at,
       utc_offset_minutes = sync_utc_offset_minutes, last_sync_id = sync_id, ${CANCEL_SYNC}
     WHERE key_hash = ?1 AND sync_id = ?2 AND parts_received = ?3`,
  )
    .bind(keyHash, sync_id, parts, current_rev)
    .run();
  const state = await getState(env.DB);
  if (saved.meta.changes === 0 && state.last_sync_id !== sync_id) {
    requireRunning(state, sync_id);
    throw new Refusal(409, 'parts_missing', `Only ${state.parts_received} parts arrived`);
  }
  return { synced_rev: state.synced_rev, complete: state.complete === 1, data_as_of: state.data_as_of };
}

async function disconnect(env: Env, keyHash: string) {
  await env.DB.batch([
    env.DB.prepare('DELETE FROM records WHERE (SELECT key_hash FROM state) = ?1').bind(keyHash),
    env.DB.prepare('DELETE FROM proposals WHERE (SELECT key_hash FROM state) = ?1').bind(keyHash),
    env.DB.prepare('DELETE FROM sign_in_code WHERE (SELECT key_hash FROM state) = ?1').bind(keyHash),
    env.DB.prepare(
      `UPDATE state SET pairing_id = NULL, key_hash = NULL, disconnected_key_hash = ?1,
         ${ALL_OFF}, utc_offset_minutes = 0, ${FORGET_SYNC}
       WHERE key_hash = ?1`,
    ).bind(keyHash),
  ]);
  await revokeClaude(env);
  return { disconnected: true };
}

async function readBody(request: Request): Promise<unknown> {
  const tooBig = () => new Refusal(413, 'too_big', 'Send smaller parts');
  if (Number(request.headers.get('Content-Length') ?? 0) > MAX_BODY_BYTES) throw tooBig();
  const body = await request.arrayBuffer();
  if (body.byteLength > MAX_BODY_BYTES) throw tooBig();
  try {
    return JSON.parse(new TextDecoder().decode(body));
  } catch {
    throw new Refusal(400, 'bad_request', 'The body is not JSON');
  }
}

const json = (status: number, body: object) =>
  Response.json(body, { status, headers: { 'Cache-Control': 'no-store' } });
