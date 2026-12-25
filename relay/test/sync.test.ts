import { beforeEach, expect, test } from 'vitest';
import { cleanText } from '../src/format';
import { kcal, weight } from '../src/numbers';
import { ALL_ON, FIRST_CODE, PHONE_KEY, env, habits, newSyncId, pair, phone, records, relay, reset, rowCount, sync, syncAll } from './helpers';

const LAST = records.length;
/** Habits don't come as records, but each one is a row too. */
const ALL_ROWS = LAST + habits.sent.habits.length;
const NEW_CODE = 'made-up-setup-code-0000000002';
const OTHER_KEY = 'another-phone-key-'.padEnd(43, 'y');
const weighIn = (id: string, rev: number, weight_g = 80000) => ({
  kind: 'weigh_in', id, rev, deleted: false,
  data: { day: '2031-04-05', at: '2031-04-05T07:00:00+02:00', weight_g },
});
const begin = (changes: object = {}) => {
  const body = { format: 1, sync_id: newSyncId(), mode: 'full', from_rev: 0, to_rev: LAST, phone_time: '2031-04-06T00:30:00+02:00', ...changes };
  return phone('POST', 'start', body).then((answer) => ({ ...answer, id: body.sync_id }));
};
const stored = async (id: string) =>
  (await env.DB.prepare('SELECT rev, data FROM records WHERE id = ?').bind(id).first<{ rev: number; data: string }>());

beforeEach(async () => {
  await reset();
  await pair();
});

test('syncing twice adds no duplicates', async () => {
  await syncAll();
  await syncAll();
  expect(await rowCount()).toBe(ALL_ROWS);
  const same = await sync([], { mode: 'changes', from: LAST, to: LAST });
  expect(same).toMatchObject({ status: 200, body: { synced_rev: LAST } });
});

test('changes and deletions arrive, and an older version never wins', async () => {
  await syncAll();
  await sync([weighIn('new-weigh-in', LAST + 1), weighIn('new-weigh-in', LAST + 2, 81000)], { mode: 'changes', from: LAST, to: LAST + 2, partSize: 1 });
  expect(JSON.parse((await stored('new-weigh-in'))!.data).weight_g).toBe(81000);
  const backwards = [weighIn('new-weigh-in', LAST + 4, 82000), weighIn('new-weigh-in', LAST + 3, 70000)];
  for (const partSize of [1, 2]) {
    const answer = await sync(backwards, { mode: 'changes', from: LAST + 2, to: LAST + 4, partSize });
    expect(answer.body.error).toBe('wrong_order');
  }
  await sync([{ kind: 'weigh_in', id: 'new-weigh-in', rev: LAST + 5, deleted: true }], { mode: 'changes', from: LAST + 2, to: LAST + 5 });
  expect(await stored('new-weigh-in')).toBeNull();
  expect(await rowCount()).toBe(ALL_ROWS);
});

test('a lost answer can be repeated at every step', async () => {
  const { id } = await begin({ to_rev: 2 });
  const parts = [1, 2].map((part) => ({ sync_id: id, part, records: [weighIn(`repeat-${part}`, part)] }));
  await phone('POST', 'records', parts[0]);
  expect((await phone('POST', 'records', parts[0])).status).toBe(200);
  // The phone restarts and picks up where it was.
  expect((await begin({ sync_id: id, to_rev: 2 })).body.parts_received).toBe(1);
  await phone('POST', 'records', parts[1]);
  const done = await phone('POST', 'finish', { sync_id: id, parts: 2, current_rev: 0 });
  expect(await phone('POST', 'finish', { sync_id: id, parts: 2, current_rev: 0 })).toEqual(done);
  expect(await rowCount()).toBe(2);
  expect((await begin({ sync_id: id, to_rev: 2 })).body.error).toBe('sync_already_finished');
});

test('a record edited while a sync is cut off does not make the relay skip others', async () => {
  const all = [1, 2, 3, 4].map((n) => weighIn(`cut-off-${n}`, n));
  const { id } = await begin({ to_rev: 4 });
  await phone('POST', 'records', { sync_id: id, part: 1, records: all.slice(0, 2) });
  const { received_through: through, parts_received } = (await begin({ sync_id: id, to_rev: 4 })).body;
  expect(through).toEqual({ rev: 2, kind: 'weigh_in', id: 'cut-off-2' });
  // Record 1 is now rev 5, so it is left for the next sync; the rest follow from where the relay got to.
  const rest = all.slice(1).filter((r) => r.rev > through.rev);
  await phone('POST', 'records', { sync_id: id, part: parts_received + 1, records: rest });
  expect((await phone('POST', 'finish', { sync_id: id, parts: 2, current_rev: 0 })).status).toBe(200);
  await sync([weighIn('cut-off-1', 5, 90000)], { mode: 'changes', from: 4, to: 5 });
  expect(await rowCount()).toBe(4);
});

test('a record deleted and brought back in one part stays', async () => {
  const gone = { kind: 'weigh_in', id: 'back-again', rev: 1, deleted: true };
  await sync([gone, weighIn('back-again', 2)], { to: 2 });
  expect((await stored('back-again'))!.rev).toBe(2);
});

test('a sync with a gap can not finish', async () => {
  const { id } = await begin();
  await phone('POST', 'records', { sync_id: id, part: 1, records: records.slice(0, 5) });
  expect((await phone('POST', 'records', { sync_id: id, part: 3, records: records.slice(5, 9) })).body.error).toBe('wrong_part');
  expect((await phone('POST', 'finish', { sync_id: id, parts: 3, current_rev: 0 })).body.error).toBe('parts_missing');
  expect((await phone('GET', 'status')).body).toMatchObject({ synced_rev: null, data_as_of: null, running_sync: { parts_received: 1 } });
});

test('a sync that does not continue from the copy is refused', async () => {
  expect((await begin({ mode: 'changes' })).body.error).toBe('full_sync_needed');
  await syncAll();
  // For example, a phone restored from an old backup.
  expect((await begin({ mode: 'changes', from_rev: LAST - 5 })).body.error).toBe('full_sync_needed');
  expect(await rowCount()).toBe(ALL_ROWS);
});

test('an interrupted full sync has to be a full sync again', async () => {
  await syncAll();
  await begin();
  expect((await begin({ mode: 'changes', from_rev: LAST, to_rev: LAST + 1 })).body.error).toBe('full_sync_needed');
  expect((await phone('GET', 'status')).body.synced_rev).toBeNull();
  expect((await syncAll()).status).toBe(200);
});

test('a newer sync ends the older one', async () => {
  const first = await begin();
  await begin();
  expect((await phone('POST', 'records', { sync_id: first.id, part: 1, records: records.slice(0, 5) })).body.error).toBe('sync_not_running');
  expect(await rowCount()).toBe(0);
});

test('the copy counts as whole only when nothing is left out', async () => {
  const { id } = await begin({ to_rev: 2 });
  await phone('POST', 'records', { sync_id: id, part: 1, records: [weighIn('left-in-1', 1)] });
  // Another record changed during the sync, so the counter has moved past to_rev.
  expect((await phone('POST', 'finish', { sync_id: id, parts: 1, current_rev: 3 })).body).toMatchObject({ synced_rev: 2, complete: false });
  expect((await sync([weighIn('left-out-1', 3)], { mode: 'changes', from: 2, to: 3 })).body.complete).toBe(true);
  // A switch cancels a sync that had already sent something.
  const next = await begin({ mode: 'changes', from_rev: 3, to_rev: 5 });
  await phone('POST', 'records', { sync_id: next.id, part: 1, records: [weighIn('half-sent-1', 4)] });
  expect((await phone('PUT', 'sections', { ...ALL_ON, goals: false })).body).toMatchObject({ synced_rev: 3, complete: false, running_sync: null });
});

test('an odd name never blocks a sync', async () => {
  const food = records.find((r) => r.kind === 'food_entry')!;
  const odd = [{ name: 'x'.repeat(5000) }, { name: '' }, { brand: '', unit: ' ' }, { amount: 0 }];
  const list = odd.map((change, i) => ({ ...food, id: `odd-food-${i}`, rev: i + 1, data: { ...food.data, ...change } }));
  expect((await sync(list, { to: 4 })).status).toBe(200);
  expect(JSON.parse((await stored('odd-food-1'))!.data).name).toBe('(unnamed)');
  expect(JSON.parse((await stored('odd-food-2'))!.data)).toMatchObject({ brand: null, unit: null });
});

test('only listed fields get in, and errors never repeat the data', async () => {
  const { id } = await begin();
  const send = (record: object) => phone('POST', 'records', { sync_id: id, part: 1, records: [record] });
  const good = weighIn('checked-1', 1);
  const bad = [
    { ...good, data: { ...good.data, note: 'SECRET' } },
    { ...good, data: { ...good.data, weight_g: 'SECRET' } },
    { ...good, data: { ...good.data, weight_g: 80000.5 } },
    { ...good, data: { ...good.data, day: '2031-02-30' } },
    { ...good, data: { ...good.data, at: '2031-04-05T07:00:00Z' } },
    { ...good, kind: 'SECRET' },
    { ...good, kind: 'constructor' },
    { ...good, email: 'SECRET' },
    { ...good, rev: LAST + 1 },
  ];
  for (const record of bad) {
    const answer = await send(record);
    expect(answer.status).toBe(400);
    expect(JSON.stringify(answer.body)).not.toContain('SECRET');
  }
  expect(await rowCount()).toBe(0);
  expect((await send(good)).status).toBe(200);
});

test('kinds that are off are refused, and turning one on needs a full sync', async () => {
  await phone('PUT', 'sections', { ...ALL_ON, weight: false });
  const { id } = await begin();
  expect((await phone('POST', 'records', { sync_id: id, part: 1, records: [weighIn('hidden-1', 1)] })).body.error).toBe('section_off');
  await sync(records.filter((r) => !['weigh_in', 'weight_trend_day'].includes(r.kind)), { to: LAST });
  expect((await phone('PUT', 'sections', { ...ALL_ON, weight: false })).body.synced_rev).toBe(LAST);
  expect((await phone('PUT', 'sections', ALL_ON)).body.synced_rev).toBeNull();
});

test('requests without the phone key are refused', async () => {
  const wrong = await phone('GET', 'status', undefined, OTHER_KEY);
  expect(wrong).toMatchObject({ status: 401, body: { error: 'not_connected' } });
  for (const [method, path] of [['GET', 'status'], ['PUT', 'sections'], ['POST', 'start'], ['POST', 'records'], ['POST', 'finish'], ['POST', 'sign-in-code'], ['DELETE', 'copy']]) {
    expect((await relay(`/sync/v1/${path}`, { method })).status).toBe(401);
  }
  expect((await relay('/sync/v1/other')).status).toBe(404);
});

test('a setup code works once, and a new one cuts the old phone off', async () => {
  await syncAll();
  const setUp = (setup_code: string, phone_key: string) => phone('POST', 'pair', { setup_code, phone_key });
  expect((await setUp(FIRST_CODE, PHONE_KEY)).status).toBe(200); // the same phone, repeating itself
  expect(await rowCount()).toBe(ALL_ROWS);
  expect((await setUp(FIRST_CODE, OTHER_KEY)).body.error).toBe('setup_code_used');
  expect((await setUp('made-up-setup-code-guess-00000', OTHER_KEY)).body.error).toBe('wrong_setup_code');

  env.SETUP_CODE = NEW_CODE;
  expect((await phone('GET', 'status')).status).toBe(401);
  expect((await setUp(NEW_CODE, OTHER_KEY)).status).toBe(200);
  expect(await rowCount()).toBe(0);
  expect((await phone('GET', 'status')).status).toBe(401);
  expect((await phone('GET', 'status', undefined, OTHER_KEY)).body).toMatchObject({ synced_rev: null, sections: { nutrition: false } });

  env.SETUP_CODE = 'short';
  expect((await setUp('short', PHONE_KEY)).status).toBe(403);
  env.SETUP_CODE = undefined;
  expect((await phone('GET', 'status', undefined, OTHER_KEY)).status).toBe(401);
  expect((await setUp('', PHONE_KEY)).status).toBe(403);
});

test('a phone that was cut off can still delete the copy', async () => {
  await syncAll();
  env.SETUP_CODE = NEW_CODE;
  expect((await phone('DELETE', 'copy')).status).toBe(200);
  expect(await rowCount()).toBe(0);
});

test('records of different kinds can share an id and a rev', async () => {
  const day = '2031-04-05';
  const pair = [
    { kind: 'expenditure_day', id: day, rev: 1, deleted: false, data: { day, energy_cal: 2_500_000 } },
    { kind: 'weight_trend_day', id: day, rev: 1, deleted: false, data: { day, weight_g: 80000 } },
  ];
  for (const partSize of [1, 2]) expect((await sync(pair, { to: 1, partSize })).status).toBe(200);
  expect(await rowCount()).toBe(2);
});

test('habits are replaced as a whole, and only by the sync that is running', async () => {
  const stored = async () => (await env.DB.prepare(`SELECT id, day, data FROM records WHERE kind = 'habit' ORDER BY sort_at`).all<any>()).results;
  await syncAll();
  expect((await stored()).map((row) => JSON.parse(row.data))).toEqual(habits.sent.habits);
  const [first, second] = habits.sent.habits;
  const send = (sync_id: string, body: object) => phone('PUT', 'habits', { sync_id, day: '2031-04-07', habits: [first], ...body });
  expect((await send('not-running', {})).body.error).toBe('sync_not_running');

  const { id } = await begin({ mode: 'changes', from_rev: LAST, to_rev: LAST + 1 });
  const long = { ...second, name: `Read\u202e\n ${'x'.repeat(200)}` };
  for (let i = 0; i < 2; i++) expect((await send(id, { habits: [long, first] })).body).toEqual({ habits: 2 });
  const rows = await stored();
  expect(rows.map((row) => [row.id, row.day])).toEqual([[second!.id, '2031-04-07'], [first!.id, '2031-04-07']]);
  expect(JSON.parse(rows[0].data).name).toBe(`Read ${'x'.repeat(95)}`);
  for (const wrong of [{ note: 'x' }, { auto: 'steps' }, { weeks: [{ ...first!.weeks[0], days: 'dx' }] }]) {
    expect((await send(id, { habits: [{ ...first, ...wrong }] })).body.error).toBe('bad_request');
  }
  expect((await stored()).length).toBe(2);
  expect((await send(id, { habits: [] })).body).toEqual({ habits: 0 });
  expect(await stored()).toEqual([]);
  // Habits are not records: the relay can't be made to store one half worked out.
  const record = { kind: 'habit', id: first!.id, rev: LAST + 1, deleted: false, data: first };
  expect((await phone('POST', 'records', { sync_id: id, part: 1, records: [record] })).body.error).toBe('unknown_kind');
});

test('a phone from before habits could count can still send them', async () => {
  await syncAll();
  const { id } = await begin({ mode: 'changes', from_rev: LAST, to_rev: LAST + 1 });
  const { goal: _, ...older } = habits.sent.habits[0]!;
  const weeks = older.weeks.map(({ amounts: _, ...week }) => week);
  expect((await phone('PUT', 'habits', { sync_id: id, day: '2031-04-07', habits: [{ ...older, weeks }] })).body).toEqual({ habits: 1 });
});

test('a phone from before habits can still connect', async () => {
  const { habits: _, ...older } = ALL_ON;
  expect((await phone('PUT', 'sections', older)).body.sections).toEqual({ ...older, habits: false });
  const { id } = await begin({ mode: 'full', from_rev: 0, to_rev: LAST });
  expect((await phone('PUT', 'habits', { sync_id: id, ...habits.sent })).body.error).toBe('section_off');
});

test('disconnect deletes everything and can be repeated', async () => {
  await syncAll();
  const { id } = await begin({ mode: 'changes', from_rev: LAST, to_rev: LAST + 1 });
  expect(await phone('DELETE', 'copy')).toEqual({ status: 200, body: { disconnected: true } });
  expect((await phone('DELETE', 'copy')).status).toBe(200);
  expect(await rowCount()).toBe(0);
  expect((await phone('POST', 'records', { sync_id: id, part: 1, records: [weighIn('too-late', LAST + 1)] })).status).toBe(401);
  expect((await phone('POST', 'pair', { setup_code: FIRST_CODE, phone_key: PHONE_KEY })).body.error).toBe('setup_code_used');
});

test('a body that is too big is refused', async () => {
  const response = await relay('/sync/v1/pair', { method: 'POST', body: 'x'.repeat(600 * 1024) });
  expect(response.status).toBe(413);
});

test('numbers round the way the app must', () => {
  expect([kcal(1499), kcal(1500), kcal(10_000, 4), kcal(0)]).toEqual([1, 2, 3, 0]);
  expect([weight(81_828, 'lb'), weight(80_050, 'kg'), weight(-50, 'kg'), weight(-49, 'kg')]).toEqual([180.4, 80.1, -0.1, 0]);
  expect(cleanText('\u200b\u202e', 10)).toBe('');
});
