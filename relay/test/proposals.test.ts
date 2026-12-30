import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import expected from '../fixtures/expected.json';
import onThePhone from '../fixtures/proposals.json';
import { ALL_ON, FIRST_CODE, PHONE_KEY, claude, env, pair, phone, records, reset, signIn, sync, syncAll } from './helpers';

let call: Awaited<ReturnType<typeof claude>>['call'];
let version: number;
let phase: number;
let line: any;
let stretch: { id: string; version: number };
beforeEach(async () => {
  vi.useFakeTimers({ toFake: ['Date'], now: new Date(expected.now) });
  await reset();
  await pair();
  await syncAll();
  ({ call } = await claude((await signIn()).access_token));
  const overview = await call('get_overview');
  [version, phase] = [overview.targets.version, overview.goal.version];
  line = (await call('get_programs')).program;
  stretch = (await call('get_habits')).habits.find((h: any) => h.name === 'Stretch');
});
afterEach(() => vi.useRealTimers());

const DAY = 86_400_000;
const amounts = { energy_kcal: 520.5, protein_g: 31.25, carbs_g: 60, fat_g: 15, fiber_g: null };
const burrito = { type: 'food_entry', name: 'Made-up burrito', brand: null, eaten_at: '2031-04-05T19:30', is_estimate: false, amount: 1, unit: 'burrito', weight_g: 310, ...amounts };
const food = (changes: object = {}) => ({ reason: 'You described dinner.', change: { ...burrito, ...changes } });
const target = { energy_kcal: 2600, protein_g: 180, carbs_g: 290, fat_g: 80, fiber_g: 30 };
const targets = (changes: object = {}) => ({
  reason: 'Your trend is rising faster than planned.',
  change: { type: 'targets', based_on_version: version, every_day: target, training_day: null, rest_day: null, ...changes },
});
const walk = { type: 'habit', habit_id: null, based_on_version: null, name: 'Evening walk', weekdays: ['friday', 'monday', 'wednesday'], times_a_week: null, ticks_itself_by: null };
const habit = (changes: object = {}) => ({ reason: 'You want to move more on work days.', change: { ...walk, ...changes } });
const twoDays = {
  type: 'program', program_id: null, based_on_version: null, name: 'Two days', order: 'weekdays', follow: true, weight_unit: 'lb',
  routines: [{ name: 'Push and pull', weekdays: ['friday', 'monday'], exercises: [
    {
      exercise_id: 'std-barbell-bench-press', superset: 4,
      sets: [{ type: 'warm_up', reps_min: 10, reps_max: 10, weight: 45 }, { count: 2, reps_min: 6, reps_max: 10, reps_in_reserve: 1.5 }, { type: 'drop', percent_of_max: 62.5 }],
      next_weight_rule: { method: 'weight', add: 2.5, back_off_percent: 7.5 },
    },
    { exercise_id: 'std-pull-up', superset: 4, rest_seconds: 90, sets: [{ count: 3, reps_min: 5 }] },
  ] }],
};
const program = (changes: object = {}) => ({ reason: 'You can only train twice a week for now.', change: { ...twoDays, ...changes } });
const breakfast = {
  type: 'meal', eaten_at: '2031-04-05T08:10',
  foods: [
    { name: 'Eggs, scrambled', brand: null, is_estimate: true, amount: 3, unit: 'egg', weight_g: 150, energy_kcal: 220, protein_g: 18.9, carbs_g: 1.7, fat_g: 15.3, fiber_g: 0 },
    { name: 'Toast', brand: null, is_estimate: true, amount: 2, unit: 'slice', weight_g: 60, energy_kcal: 160, protein_g: 5.4, carbs_g: 29.5, fat_g: 2, fiber_g: 1.6 },
    { name: 'Butter', brand: null, is_estimate: true, amount: 2, unit: 'tsp', weight_g: 9.5, energy_kcal: 68, protein_g: 0.1, carbs_g: 0, fat_g: 7.7, fiber_g: 0 },
    { name: 'Protein shake', brand: null, is_estimate: false, amount: 1, unit: 'scoop', weight_g: null, energy_kcal: 120, protein_g: 24, carbs_g: 3, fat_g: 1.5, fiber_g: null },
  ],
};
const meal = (changes: object = {}) => ({ reason: 'You typed breakfast. I assumed one teaspoon of butter on each toast.', change: { ...breakfast, ...changes } });
const chili = {
  type: 'recipe', name: 'Made-up turkey chili', servings: 4,
  ingredients: [
    { name: 'Ground turkey', brand: 'Example Farm', amount: 1, unit: 'lb', weight_g: 453.6, energy_kcal: 680, protein_g: 85, carbs_g: 0, fat_g: 36, fiber_g: 0 },
    { name: 'Garlic', amount: 3, unit: '1 clove', weight_g: 10, energy_kcal: 14.9, protein_g: 0.64, carbs_g: 3.3, fat_g: 0.05, fiber_g: 0.21 },
    { name: 'Kidney beans', amount: 400, unit: 'grams', weight_g: 400, energy_kcal: 508, protein_g: 34.8, carbs_g: 91.2, fat_g: 2, fiber_g: 29.6 },
    { name: 'Broth', amount: 250, unit: 'ml', weight_g: null, energy_kcal: 10, protein_g: 1, carbs_g: 1, fat_g: 0, fiber_g: null },
    { name: 'Spice mix', amount: 1, unit: '1 packet', weight_g: null, energy_kcal: 90, protein_g: 3, carbs_g: 15, fat_g: 2, fiber_g: 5 },
  ],
};
const recipe = (changes: object = {}) => ({ reason: 'You sent a photo of the page.', change: { ...chili, ...changes } });
const oneTime = {
  type: 'planned_workout', day: '2031-04-08', name: 'Hotel gym', instead_of_routine: 'made-up-lower', weight_unit: 'lb',
  exercises: [
    { exercise_id: 'std-pull-up', superset: 1, rest_seconds: 60, sets: [{ count: 2, reps_min: 5, reps_max: 8 }] },
    { new_exercise: { name: 'Suitcase squat', main_muscle: 'quads', other_muscles: ['glutes'], equipment: 'other', tracking: 'weight_reps' }, superset: 1, sets: [{ count: 2, reps_min: 12, reps_max: 15, reps_in_reserve: 2 }] },
  ],
};
const once = (changes: object = {}) => ({ reason: 'The hotel has no barbell.', change: { ...oneTime, ...changes } });
const settings = (exercises: object[]) => ({ reason: 'Your bench has gone up.', change: { type: 'exercise_settings', weight_unit: 'lb', exercises } });
const goal = (changes: object = {}) => ({
  reason: 'You want to be leaner by summer.',
  change: { type: 'goal', based_on_version: phase, phase: 'cut', weight_unit: 'lb', weekly_change: -1, goal_weight: 170, every_day: target, training_day: null, rest_day: null, ...changes },
});
const follow = (program_id: string | null) => ({ reason: 'You are away for a while.', change: { type: 'active_program', program_id } });
const water = (changes: object = {}) => ({ reason: 'You said you drank a bottle.', change: { type: 'water_entry', eaten_at: '2031-04-05T21:10', name: 'Bottle', volume: 16.9, volume_unit: 'fl_oz', ...changes } });
const waterGoal = (changes: object = {}) => ({ reason: 'You want to drink more.', change: { type: 'water_goal', based_on_version: null, a_day: 80, volume_unit: 'fl_oz', ...changes } });
const salmon = {
  type: 'planned_meal', planned_for: '2031-04-06T19:00',
  foods: [
    { name: 'Salmon, baked', brand: null, is_estimate: true, amount: 1, unit: 'fillet', weight_g: 170, energy_kcal: 350, protein_g: 38, carbs_g: 0, fat_g: 21, fiber_g: 0 },
    { name: 'Rice, cooked', brand: null, is_estimate: true, amount: 1, unit: 'cup', weight_g: 158, energy_kcal: 205, protein_g: 4.3, carbs_g: 44.5, fat_g: 0.4, fiber_g: 0.6 },
  ],
};
const dinner = (changes: object = {}) => ({ reason: 'You wanted salmon for dinner tonight.', change: { ...salmon, ...changes } });
const waiting = async () => (await phone('GET', 'proposals')).body.proposals as any[];
const answer = (id: string, status: string) =>
  phone('POST', 'proposals', { answers: [{ id, status, decided_at: '2031-04-06T08:00:00+02:00' }] });
const copied = async () => (await env.DB.prepare('SELECT * FROM records ORDER BY kind, id').all()).results;

test('an estimate is marked as one, for the app and for Claude', async () => {
  const answered = await call('propose_change', food({ is_estimate: true }));
  expect(answered.proposal.change.source).toBe('claude_estimate');
  expect((await waiting()).map((p) => p.change.source)).toEqual(['claude_estimate']);
});

test('proposals reach the phone as the app expects them, and the copy is untouched', async () => {
  const before = await copied();
  const eaten = await call('propose_change', food({ eaten_at: '2031-04-05T00:20', day: '2031-04-04' }));
  expect(eaten.next).toContain('Nothing has changed yet');
  expect(eaten.proposal).toMatchObject({ type: 'food_entry', status: 'waiting', change: { energy_kcal: 521, protein_g: 31.3, fiber_g: null } });
  vi.advanceTimersByTime(1000);
  await call('propose_change', targets({ rest_day: { ...target, energy_kcal: 2400 } }));
  vi.advanceTimersByTime(1000);
  await call('propose_change', habit());
  vi.advanceTimersByTime(1000);
  await call('propose_change', program());
  vi.advanceTimersByTime(1000);
  await call('propose_change', recipe());
  for (const change of [follow('made-up-program-fixed'), once(), settings([{ exercise_id: 'std-barbell-squat', max: 325 }, { exercise_id: 'std-pull-up', rest_seconds: 90, next_weight_rule: { method: 'weight' } }]), goal(), water(), waterGoal(), dinner(), meal()]) {
    vi.advanceTimersByTime(1000);
    expect((await call('propose_change', change)).proposal.status).toBe('waiting');
  }
  // The app's own tests read the same file.
  const anyIdAndTime = { id: expect.stringMatching(/^[a-f0-9-]{36}$/), at: expect.stringMatching(/^2031-04-06T00:3\d:\d\d\+02:00$/) };
  expect(await waiting()).toEqual(onThePhone.proposals.map((proposal) => ({ ...proposal, ...anyIdAndTime })));
  expect(await copied()).toEqual(before);
});

test('targets based on an old version are refused', async () => {
  for (const based_on_version of [version - 1, null]) {
    expect((await call('propose_change', targets({ based_on_version }))).error).toContain('get_overview');
  }
  expect(await waiting()).toEqual([]);
});

test('proposing the same thing twice gives the first one back, unless it was turned down', async () => {
  const first = (await call('propose_change', food())).proposal.id;
  const again = await call('propose_change', { ...food(), reason: 'Said another way.' });
  expect(again.proposal.id).toBe(first);
  expect(again.note).toContain('already proposed');
  const both = await Promise.all([1, 2].map(() => call('propose_change', targets())));
  expect(both[0].proposal.id).toBe(both[1].proposal.id);
  expect(await waiting()).toHaveLength(2);

  await answer(first, 'approved');
  const repeated = await call('propose_change', food());
  expect(repeated.proposal).toMatchObject({ id: first, status: 'approved' });
  expect(repeated.next).toContain('already approved');
  await answer(both[0].proposal.id, 'rejected');
  expect((await call('propose_change', targets())).proposal.id).not.toBe(both[0].proposal.id);
});

test('Claude can see what was approved and what was turned down', async () => {
  const approved = (await call('propose_change', food())).proposal.id;
  vi.advanceTimersByTime(1000);
  const rejected = (await call('propose_change', targets())).proposal.id;
  expect((await answer(approved, 'approved')).body).toEqual({ saved: 1 });
  expect((await answer(rejected, 'rejected')).body).toEqual({ saved: 1 });
  expect(await waiting()).toEqual([]);
  const { proposals } = await call('list_proposals');
  expect(proposals.map((p: any) => [p.id, p.status])).toEqual([[rejected, 'rejected'], [approved, 'approved']]);
  expect(proposals[1].decided_at).toBe('2031-04-06T08:00:00+02:00');

  // The first answer stands, and an unknown one is ignored.
  expect((await answer(approved, 'rejected')).body).toEqual({ saved: 0 });
  expect((await answer('never-existed', 'approved')).body).toEqual({ saved: 0 });
  expect((await call('list_proposals')).proposals[1].status).toBe('approved');
});

test('an expired proposal still waits for the phone’s answer, but no longer counts as waiting', async () => {
  const old = (await call('propose_change', food())).proposal.id;
  vi.setSystemTime(Date.parse(expected.now) + 14 * DAY + 1000);
  ({ call } = await claude((await signIn()).access_token));
  expect((await waiting()).map((p) => p.id)).toEqual([old]);
  expect((await call('list_proposals')).proposals[0].status).toBe('expired');
  expect((await call('propose_change', food())).proposal.id).not.toBe(old);
});

test('an approved food that was deleted from the log can be proposed again', async () => {
  const { id } = (await call('propose_change', food())).proposal;
  const [{ change: data }] = await waiting();
  await answer(id, 'approved');
  vi.setSystemTime(new Date('2031-04-06T07:00:00Z')); // after the approval at 08:00+02:00
  ({ call } = await claude((await signIn()).access_token));
  const last = records.length;
  const time = '2031-04-06T09:00:00+02:00';
  const entry = { kind: 'food_entry', id: `proposal-${id}`, rev: last + 1 };
  await sync([{ ...entry, deleted: false, data }], { mode: 'changes', from: last, to: last + 1, time });
  expect((await call('propose_change', food())).proposal.id).toBe(id);
  await sync([{ ...entry, rev: last + 2, deleted: true }], { mode: 'changes', from: last + 1, to: last + 2, time });
  expect((await call('propose_change', food())).proposal).toMatchObject({ status: 'waiting', id: expect.not.stringMatching(id) });
});

test('a meal shows its foods and their total, and all of them count as one suggestion', async () => {
  const { proposal } = await call('propose_change', meal());
  expect(proposal.change.foods.map((one: any) => [one.name, one.source, one.at])).toEqual([
    ['Eggs, scrambled', 'claude_estimate', '2031-04-05T08:10:00+02:00'], ['Toast', 'claude_estimate', '2031-04-05T08:10:00+02:00'],
    ['Butter', 'claude_estimate', '2031-04-05T08:10:00+02:00'], ['Protein shake', 'claude', '2031-04-05T08:10:00+02:00'],
  ]);
  expect(proposal.change.total).toEqual({ energy_kcal: 568, protein_g: 48.4, carbs_g: 34.2, fat_g: 26.5, fiber_g: 1.6, foods_without_a_value: { fiber_g: 1 } });
  expect(await waiting()).toHaveLength(1);
  expect((await call('propose_change', meal())).note).toContain('already proposed');

  const refused = async (changes: object) => (await call('propose_change', meal(changes))).error as string;
  expect(await refused({ foods: breakfast.foods.slice(0, 1) })).toBeTruthy();
  expect(await refused({ foods: [breakfast.foods[0], { ...breakfast.foods[1], name: '\u200b' }] })).toContain('food a name');
  expect(await refused({ eaten_at: '2031-04-07T08:10' })).toContain('in the future');
  expect(await refused({ day: '2031-04-03' })).toContain('the day before it');
  await phone('PUT', 'sections', { ...ALL_ON, nutrition: false });
  expect(await waiting()).toEqual([]);
  expect(await refused({})).toBeTruthy();
});

test('an approved meal can be proposed again only once all of its foods were deleted', async () => {
  const { id } = (await call('propose_change', meal())).proposal;
  const [{ change }] = await waiting();
  await answer(id, 'approved');
  vi.setSystemTime(new Date('2031-04-06T07:00:00Z')); // after the approval at 08:00+02:00
  ({ call } = await claude((await signIn()).access_token));
  const last = records.length;
  const time = '2031-04-06T09:00:00+02:00';
  const entry = (i: number, rev: number) => ({ kind: 'food_entry', id: `proposal-${id}-${i}`, rev });
  const foods = change.foods as any[];
  await sync(foods.map((data, i) => ({ ...entry(i, last + 1 + i), deleted: false, data })), { mode: 'changes', from: last, to: last + 4, time });
  expect((await call('propose_change', meal())).proposal.id).toBe(id);
  await sync([1, 2, 3].map((i) => ({ ...entry(i, last + 4 + i), deleted: true })), { mode: 'changes', from: last + 4, to: last + 7, time });
  expect((await call('propose_change', meal())).proposal.id).toBe(id);
  await sync([{ ...entry(0, last + 8), deleted: true }], { mode: 'changes', from: last + 7, to: last + 8, time });
  expect((await call('propose_change', meal())).proposal).toMatchObject({ status: 'waiting', id: expect.not.stringMatching(id) });
});

test('nothing is proposed from a copy that is not there yet', async () => {
  const full = { format: 1, sync_id: 'half-sent', mode: 'full', from_rev: 0, to_rev: records.length, phone_time: '2031-04-06T00:30:00+02:00' };
  await phone('POST', 'start', full);
  expect((await call('propose_change', targets({ based_on_version: null }))).error).toContain('not finished');
  expect((await call('propose_change', food())).proposal.status).toBe('waiting');

  env.SETUP_CODE = `${FIRST_CODE}-second`;
  await phone('POST', 'pair', { setup_code: env.SETUP_CODE, phone_key: PHONE_KEY });
  await phone('PUT', 'sections', ALL_ON);
  ({ call } = await claude((await signIn()).access_token));
  expect((await call('propose_change', food())).error).toContain('not finished');
});

test('food eaten in a new time zone can say so', async () => {
  // 00:30 at home is already 01:30 one zone further east.
  expect((await call('propose_change', food({ eaten_at: '2031-04-06T01:25' }))).error).toContain('utc_offset');
  await call('propose_change', food({ eaten_at: '2031-04-06T01:25', utc_offset: '+03:00' }));
  expect((await waiting())[0].change).toMatchObject({ day: '2031-04-06', at: '2031-04-06T01:25:00+03:00' });
});

test('no more than 20 can wait at once', async () => {
  for (let i = 0; i < 20; i++) await call('propose_change', food({ name: `Food ${i}` }));
  expect((await call('propose_change', food())).error).toContain('20 proposals');
  await answer((await waiting())[0].id, 'rejected');
  expect((await call('propose_change', food())).proposal.status).toBe('waiting');
});

test('switching a kind off blocks and deletes its proposals, and only those', async () => {
  await call('propose_change', food());
  await call('propose_change', targets());
  await phone('PUT', 'sections', { ...ALL_ON, nutrition: false });
  expect((await waiting()).map((p) => p.type)).toEqual(['targets']);
  expect((await call('propose_change', food())).error).toContain('switched off');
  await phone('PUT', 'sections', { ...ALL_ON, goals: false });
  expect(await waiting()).toEqual([]);
  expect((await call('propose_change', targets())).error).toContain('switched off');
});

test('a full sync keeps proposals; disconnecting and setting up again delete them', async () => {
  const count = async () => (await env.DB.prepare('SELECT COUNT(*) AS n FROM proposals').first<{ n: number }>())!.n;
  await call('propose_change', food());
  await sync(records, { to: records.length });
  expect(await count()).toBe(1);
  env.SETUP_CODE = `${FIRST_CODE}-second`;
  await phone('POST', 'pair', { setup_code: env.SETUP_CODE, phone_key: PHONE_KEY });
  expect(await count()).toBe(0);

  await phone('PUT', 'sections', ALL_ON);
  await syncAll();
  ({ call } = await claude((await signIn()).access_token));
  await call('propose_change', food());
  expect(await count()).toBe(1);
  await phone('DELETE', 'copy');
  expect(await count()).toBe(0);
});

test('only the connected phone can fetch or answer', async () => {
  await call('propose_change', food());
  const stranger = 'someone-else-'.padEnd(43, 'y');
  expect((await phone('GET', 'proposals', undefined, stranger)).status).toBe(401);
  const { status } = await phone('POST', 'proposals', { answers: [] }, stranger);
  expect(status).toBe(401);
  expect((await phone('POST', 'proposals', { answers: [{ id: 'made-up-1', status: 'waiting', decided_at: '2031-04-06T08:00:00+02:00' }] })).status).toBe(400);
});

test('a daily amount can be suggested, and stays unless it is changed', async () => {
  const daily_goal = { amount: 20, unit: 'minutes', each_tap_adds: 5 };
  await call('propose_change', habit({ daily_goal }));
  expect((await waiting())[0]).toMatchObject({ change: { goal: { amount: 20, unit: 'minutes', step: 5 } } });
  const refused = async (changes: object) => (await call('propose_change', habit(changes))).error as string;
  expect(await refused({ name: 'Weigh myself', ticks_itself_by: 'weigh_in', daily_goal })).toContain('daily_goal');

  const water = (await call('get_habits')).habits.find((h: any) => h.name === 'Drink water');
  const change = { habit_id: water.id, based_on_version: water.version, name: 'Drink water', weekdays: water.schedule.weekdays };
  expect(await refused(change)).toContain('nothing to change');
  const kept = await call('propose_change', habit({ ...change, name: 'Water' }));
  expect(kept.proposal.change.daily_goal).toEqual(water.daily_goal);
  const dropped = await call('propose_change', habit({ ...change, daily_goal: null }));
  expect(dropped.proposal.change.daily_goal).toBeNull();
});

test('a habit can be changed, but only from how it is now', async () => {
  const change = { habit_id: stretch.id, based_on_version: stretch.version, name: 'Stretch', weekdays: null, times_a_week: 5 };
  const { proposal } = await call('propose_change', habit(change));
  expect(proposal.change).toEqual({ habit_id: stretch.id, name: 'Stretch', weekdays: null, times_a_week: 5, ticks_itself_by: null, paused: false, daily_goal: null });
  expect((await waiting())[0]).toMatchObject({ type: 'habit', base_rev: stretch.version, change: { auto: null, goal: null } });
  const refused = async (changes: object) => (await call('propose_change', habit(changes))).error as string;
  expect(await refused({ ...change, based_on_version: stretch.version - 1 })).toContain('get_habits');
  expect(await refused({ ...change, habit_id: 'never-existed' })).toContain('no habit');
  expect(await refused({ name: 'STRETCH' })).toContain('already has that name');
  expect(await refused({ times_a_week: 3 })).toContain('either');
  expect(await refused({ weekdays: null })).toContain('either');
  expect(await refused({ weekdays: ['monday', 'monday'] })).toContain('twice');
  expect(await refused({ name: '\u200b' })).toContain('name');
  expect(await refused({ paused: true })).toContain('paused');
  const everyDay = ['monday', 'tuesday', 'wednesday', 'thursday', 'friday', 'saturday', 'sunday'];
  expect(await refused({ ...change, times_a_week: null, weekdays: everyDay })).toContain('already like that');
  expect(await waiting()).toHaveLength(1);
  await phone('PUT', 'sections', { ...ALL_ON, habits: false });
  expect(await refused({})).toContain('switched off');
});

test('impossible proposals are refused with a reason', async () => {
  const refused = async (input: any) => (await call('propose_change', input)).error as string;
  expect(await refused(food({ eaten_at: '2031-04-07T12:00' }))).toContain('future');
  expect(await refused(food({ eaten_at: '2031-02-30T12:00' }))).toContain('real date');
  expect(await refused(food({ day: '2031-04-03' }))).toContain('day before');
  expect(await refused(food({ name: ' \u200b ' }))).toContain('name');
  expect(await refused({ ...food(), reason: '\n' })).toContain('reason');
  expect(await refused(food({ energy_kcal: -5 }))).toBeTruthy();
  expect(await refused(targets({ rest_day: { ...target, energy_kcal: 1199 } }))).toContain('1200');
  expect(await refused(food({ notes: 'extra' }))).toBeTruthy();
  expect(await refused(food({ type: 'weigh_in' }))).toBeTruthy();
  expect(await waiting()).toEqual([]);
  await call('propose_change', food({ eaten_at: '2031-04-05T00:20', day: '2031-04-04', name: 'Late\u202e  snack\n' }));
  expect((await waiting())[0].change).toMatchObject({ day: '2031-04-04', at: '2031-04-05T00:20:00+02:00', name: 'Late snack' });
});

test('a change to a program keeps what it says to keep, and only fits the program as it is now', async () => {
  const [upper, lower] = line.routines;
  const saved = records.findLast((r) => r.kind === 'program')!.data;
  const base = { type: 'program', program_id: line.program_id, based_on_version: line.version, name: line.name, order: line.order, follow: false, weight_unit: 'lb' };
  const [bench, pullUp, fly] = upper.exercises;
  const swapped = { id: pullUp.id, exercise_id: 'std-barbell-squat', sets: [{ count: 2, reps_min: 5, reps_max: 5, weight: 225 }] };
  const more = { id: bench.id, exercise_id: bench.exercise_id, rest_seconds: bench.rest_seconds, sets: [{ count: 5, reps_min: 8, reps_max: 12 }] };
  const change = { ...base, routines: [{ keep: lower.id }, { id: upper.id, name: 'Upper', exercises: [swapped, more, { keep: fly.id }] }] };
  const { proposal } = await call('propose_change', { change, reason: 'More bench.' });
  expect(proposal.change.routines[1].exercises).toEqual(['Barbell squat, 2 sets', 'Barbell bench press, 5 sets', 'Made-up ring fly, 4 sets']);
  const [{ base_rev, change: sent }] = await waiting();
  expect(base_rev).toBe(line.version);
  expect(sent.routines[0]).toEqual(saved.routines[1]);
  const [squat, newBench, newFly] = sent.routines[1].exercises;
  expect(squat).toMatchObject({ id: pullUp.id, exercise_id: 'std-barbell-squat', exercise: { name: 'Barbell squat' }, progression: null, superset: null });
  expect(squat.sets[1].weight_g).toBe(102058);
  expect(newBench.progression).toEqual(saved.routines[0].exercises[0].progression); // not mentioned, so it stays
  expect(newBench.sets).toHaveLength(5);
  expect(newFly).toEqual({ ...saved.routines[0].exercises[2], superset: null }); // its partner is gone

  const refused = async (changes: object) => (await call('propose_change', { change: { ...base, ...changes }, reason: 'Made-up' })).error as string;
  const keepAll = [{ keep: upper.id }, { keep: lower.id }];
  const day = (exercises: object[], changes: object = {}) => [{ name: 'Day', exercises, ...changes }];
  const set = { reps_min: 5 };
  const squats = (sets: object[]) => day([{ exercise_id: 'std-barbell-squat', sets }]);
  expect(await refused({ routines: keepAll })).toContain('already like that');
  expect(await refused({ routines: keepAll, follow: true })).toContain('already like that'); // it is followed already
  expect(await refused({ routines: keepAll, based_on_version: line.version - 1 })).toContain('get_programs');
  expect(await refused({ routines: keepAll, program_id: 'never-existed' })).toContain('no program');
  expect(await refused({ routines: keepAll, name: 'TWO-week block' })).toContain('already has that name');
  expect(await refused({ routines: [{ keep: upper.id }, { keep: upper.id }] })).toContain('twice');
  expect(await refused({ routines: [{ keep: upper.id }, ...day([{ keep: bench.id }])] })).toContain('twice');
  expect(await refused({ routines: [{ keep: 'never-existed' }] })).toContain('no routine');
  expect(await refused({ routines: day([{ keep: 'never-existed' }]) })).toContain('no planned exercise');
  expect(await refused({ routines: day([{ exercise_id: 'never-existed', sets: [set] }]) })).toContain('find_exercises');
  expect(await refused({ routines: squats([{ reps_min: 9, reps_max: 8 }]) })).toContain('reps_min');
  expect(await refused({ routines: squats([{ weight: 100, percent_of_max: 80 }]) })).toContain('Give one');
  expect(await refused({ routines: squats([{ type: 'drop' }]) })).toContain('starts with');
  expect(await refused({ routines: [], name: 'Nothing' })).toBeTruthy();
  expect(await refused({ routines: day([{ exercise_id: 'std-pull-up', sets: [set] }], { weekdays: ['monday'] }) })).toContain('only for order weekdays');
  expect(await refused({ routines: keepAll, cycle_weeks: 2 })).toContain('list the routines');
  expect(await refused({ routines: keepAll, order: 'weekdays' })).toContain('no weekdays yet');
  expect(await refused({ routines: keepAll, order: 'weekdays', cycle_weeks: 2 })).toContain('week_now');
  expect(await waiting()).toHaveLength(1);
});

test('a program can be switched to as it is, and one that was put away can come back', async () => {
  const { other_programs } = await call('get_programs');
  const [fixed, away] = other_programs;
  const details = (await call('get_programs', { program_id: fixed.program_id })).program;
  const same = { type: 'program', program_id: fixed.program_id, based_on_version: fixed.version, name: fixed.name, order: 'weekdays', cycle_weeks: 2, weight_unit: 'lb', routines: details.routines.map((r: any) => ({ keep: r.id })) };
  expect((await call('propose_change', { change: { ...same, follow: false }, reason: 'x' })).error).toContain('already like that');
  await call('propose_change', { change: { ...same, follow: true }, reason: 'Time for the block.' });
  expect((await waiting())[0].change).toMatchObject({ follow: true, week_now: null, cycle_weeks: 2 });
  const back = { ...twoDays, program_id: away.program_id, based_on_version: away.version, name: away.name };
  expect((await call('propose_change', program({ ...back, follow: false }))).error).toContain('put that program away');
  expect((await call('propose_change', program(back))).proposal.status).toBe('waiting');
  await phone('PUT', 'sections', { ...ALL_ON, workouts: false });
  expect(await waiting()).toEqual([]);
  expect((await call('propose_change', program())).error).toContain('switched off');
});

test('a recipe shows one serving, and what the app could not save or show rightly is refused', async () => {
  const { proposal, next } = await call('propose_change', recipe());
  expect(next).toContain('Nothing has changed yet');
  // 1302.9 kcal in four servings. The broth has no fiber listed, so the dish has none either.
  expect(proposal.change).toMatchObject({ servings: 4, one_serving: { energy_kcal: 326, protein_g: 31.1, carbs_g: 27.6, fat_g: 10, fiber_g: null } });
  expect(proposal.change.ingredients).toEqual(['Ground turkey, 1 × 1 lb', 'Garlic, 3 × 1 clove', 'Kidney beans, 400 g', 'Broth, 250 ml', 'Spice mix, 1 × 1 packet']);
  expect((await call('propose_change', recipe())).note).toContain('already proposed');

  const [turkey] = chili.ingredients;
  const refused = async (changes: object) => (await call('propose_change', recipe(changes))).error as string;
  const one = (changes: object) => refused({ ingredients: [{ ...turkey, ...changes }] });
  expect(await refused({ name: '\u200b' })).toContain('recipe a name');
  expect(await refused({ ingredients: [] })).toBeTruthy();
  expect(await refused({ servings: 0 })).toBeTruthy();
  expect(await refused({ steps: 'Cook it.' })).toBeTruthy();
  expect(await one({ name: ' ' })).toContain('ingredient a name');
  expect(await one({ unit: ' ' })).toContain('unit');
  expect(await one({ amount: 0 })).toBeTruthy();
  expect(await one({ amount: 1, unit: 'g' })).toContain('is not 453.6 g');
  expect(await one({ weight_g: 45.36 })).toContain('weigh more');
  expect(await refused({ ingredients: Array(2).fill({ ...turkey, energy_kcal: 60_000 }) })).toContain('more calories');
  expect(await waiting()).toHaveLength(1);

  await phone('PUT', 'sections', { ...ALL_ON, nutrition: false });
  expect(await waiting()).toEqual([]);
  expect(await refused({})).toContain('switched off');
});

test('the same recipe can be proposed again only once a sync has followed its approval', async () => {
  const { id } = (await call('propose_change', recipe())).proposal;
  await answer(id, 'approved');
  expect((await call('propose_change', recipe())).proposal).toMatchObject({ id, status: 'approved' });
  vi.setSystemTime(new Date('2031-04-06T07:00:00Z'));
  ({ call } = await claude((await signIn()).access_token));
  await sync([], { mode: 'changes', from: records.length, to: records.length, time: '2031-04-06T09:00:00+02:00' });
  expect((await call('propose_change', recipe())).proposal).toMatchObject({ status: 'waiting', id: expect.not.stringMatching(id) });
});

test('a kept routine can move to other days, and only in a program with fixed days', async () => {
  const [fixed] = (await call('get_programs')).other_programs;
  const [heavy, light] = (await call('get_programs', { program_id: fixed.program_id })).program.routines;
  const base = { type: 'program', program_id: fixed.program_id, based_on_version: fixed.version, name: fixed.name, order: 'weekdays', cycle_weeks: 2, follow: false, weight_unit: 'lb' };
  const move = (routines: object[], changes: object = {}) => call('propose_change', { change: { ...base, ...changes, routines }, reason: 'Fridays suit you better.' });
  const { proposal } = await move([{ keep: heavy.id, weekdays: ['friday', 'tuesday'], week: null }, { keep: light.id }]);
  expect(proposal.change.routines).toMatchObject([{ weekdays: ['tuesday', 'friday'] }, { weekdays: ['sunday'], week: 2 }]);
  const [first, second] = (await waiting())[0].change.routines;
  const saved = records.find((r) => r.data?.program_id === fixed.program_id)!.data.routines;
  expect(first).toEqual({ ...saved[0], weekdays: ['tuesday', 'friday'], week: null });
  expect(second).toEqual(saved[1]);
  expect((await move([{ keep: heavy.id, weekdays: ['monday'] }], { order: 'next_in_line', cycle_weeks: 1 })).error).toContain('only for order weekdays');
  expect((await move([{ keep: heavy.id, weekdays: [] }])).error).toContain('no weekdays yet');
  expect((await move([{ keep: heavy.id, week: 3 }])).error).toContain('above cycle_weeks');
});

test('an exercise that is missing from the list can come with a program, but never twice', async () => {
  const made = { name: 'Wall ball\u200b  throw', main_muscle: 'quads', equipment: 'other', tracking: 'weight_reps' };
  const day = (...exercises: object[]) => program({ routines: [{ name: 'Day', weekdays: ['monday'], exercises: exercises.map((e) => ({ sets: [{ reps_min: 5 }], ...e })) }] });
  const { proposal } = await call('propose_change', day({ new_exercise: made }, { new_exercise: made }));
  expect(proposal.change.routines[0].exercises).toEqual(['Wall ball throw (new), 1 set', 'Wall ball throw (new), 1 set']);
  expect((await waiting())[0].change.routines[0].exercises[0]).toMatchObject({ exercise_id: null, exercise: { name: 'Wall ball throw', other_muscles: [] } });
  const refused = async (...exercises: object[]) => (await call('propose_change', day(...exercises))).error as string;
  expect(await refused({ new_exercise: { ...made, name: 'barbell SQUAT' } })).toContain('std-barbell-squat');
  expect(await refused({ new_exercise: { ...made, name: 'Made-up ring fly' } })).toContain('made-up-ring-fly');
  expect(await refused({ new_exercise: made }, { new_exercise: { ...made, main_muscle: 'glutes' } })).toContain('two different ways');
  expect(await refused({ new_exercise: { ...made, other_muscles: ['quads'] } })).toContain('twice');
  expect(await refused({ new_exercise: { ...made, name: '\u200b' } })).toContain('name');
  expect(await refused({ new_exercise: made, exercise_id: 'std-pull-up' })).toContain('either');
  expect(await refused({})).toContain('either');
});

test('a single workout is for a coming day, and one that waits can be replaced', async () => {
  const refused = async (changes: object) => (await call('propose_change', once(changes))).error as string;
  expect(await refused({ day: '2031-04-05' })).toContain('from today, 2031-04-06');
  expect(await refused({ day: '2031-05-05' })).toContain('28 days');
  expect(await refused({ instead_of_routine: 'made-up-fixed-heavy' })).toContain('not a routine'); // of another program
  expect(await refused({ planned_workout_id: 'made-up-once-old' })).toContain('no such workout'); // more than a week ago
  await call('propose_change', once({ planned_workout_id: 'made-up-once-trip', instead_of_routine: null }));
  const trip = records.find((r) => r.id === 'made-up-once-trip')!;
  expect((await waiting())[0]).toMatchObject({ base_rev: trip.rev, change: { planned_workout_id: trip.id, program_id: null, routine_id: null } });

  // Once it was started, it is no longer waiting to be done.
  const last = records.length;
  const done = structuredClone(records.findLast((r) => r.kind === 'workout')!);
  done.data.exercises[0].plan_id = 'made-up-once-trip-2';
  await sync([{ ...done, id: 'made-up-trip-done', rev: last + 1 }], { mode: 'changes', from: last, to: last + 1 });
  expect((await call('get_programs')).one_time_workouts).toEqual([]);
  expect(await refused({ planned_workout_id: 'made-up-once-trip' })).toContain('no such workout');
});

test('switching programs is one small change', async () => {
  const [fixed, away] = (await call('get_programs')).other_programs;
  const refused = async (id: string | null) => (await call('propose_change', follow(id))).error as string;
  expect(await refused(line.program_id)).toContain('already');
  expect(await refused(away.program_id)).toContain('put that program away');
  expect(await refused('never-existed')).toContain('no program');
  await call('propose_change', follow(fixed.program_id));
  await call('propose_change', follow(null));
  const inForce = records.find((r) => r.id === 'made-up-follow-2')!.rev;
  expect((await waiting()).map((p) => [p.base_rev, p.change.program_id]).sort()).toEqual([[inForce, null], [inForce, fixed.program_id]].sort());
});

test('settings of exercises keep what is not mentioned, and can be suggested again after they were set back', async () => {
  const { proposal } = await call('propose_change', settings([{ exercise_id: 'std-barbell-squat', max: 325.5 }]));
  expect(proposal.change).toEqual({ unit: 'lb', exercises: [{ name: 'Barbell squat', max: 325.5, rest_seconds: 180, suggests_weights: true, strength_goal: 360, next_weight_rule: null }] });
  const refused = async (...exercises: object[]) => (await call('propose_change', settings(exercises))).error as string;
  expect(await refused({ exercise_id: 'std-barbell-squat', max: 315 })).toContain('already like that');
  expect(await refused({ exercise_id: 'std-plank' })).toContain('already like that');
  expect(await refused({ exercise_id: 'never-existed', max: 1 })).toContain('find_exercises');
  expect(await refused({ exercise_id: 'std-pull-up', max: 1 }, { exercise_id: 'std-pull-up', max: 2 })).toContain('twice');
  await answer(proposal.id, 'approved');
  const again = settings([{ exercise_id: 'std-barbell-squat', max: 325.5 }]);
  expect((await call('propose_change', again)).proposal.id).toBe(proposal.id); // the phone may not have sent it yet
  vi.setSystemTime(new Date('2031-04-06T07:00:00Z'));
  ({ call } = await claude((await signIn()).access_token));
  await sync(records, { to: records.length, time: '2031-04-06T09:00:00+02:00' });
  expect((await call('propose_change', again)).proposal.id).not.toBe(proposal.id);
});

test('a strength goal counts from today, and the same one again is not a change', async () => {
  const refused = async (exercise: object) => (await call('propose_change', settings([exercise]))).error as string;
  expect(await refused({ exercise_id: 'std-barbell-squat', strength_goal: 360 })).toContain('already like that');
  await call('propose_change', settings([{ exercise_id: 'std-barbell-squat', strength_goal: null }, { exercise_id: 'std-pull-up', strength_goal: 45 }]));
  const [squat, pullUp] = (await waiting())[0].change.exercises;
  expect([squat.was.goal, squat.now.goal]).toEqual([{ weight_g: 163293, since: '2031-03-01' }, null]);
  expect(pullUp.now).toEqual({ rest_s: null, max_g: null, suggest: true, progression: null, goal: { weight_g: 20412, since: '2031-04-06' } });
});

test('a meal can be planned from now to a week ahead, and is not eaten', async () => {
  const refused = async (changes: object) => (await call('propose_change', dinner(changes))).error as string;
  expect(await refused({ planned_for: '2031-04-05T19:00' })).toContain('is over');
  expect(await refused({ planned_for: '2031-04-14T08:00' })).toContain('7 days ahead');
  expect(await refused({ planned_for: '2031-04-31T08:00' })).toContain('not a real date');
  expect(await refused({ planned_for: '2031-04-09T08:00', day: '2031-04-10' })).toContain('day before');
  expect(await refused({ foods: [] })).toBeTruthy();
  const { proposal } = await call('propose_change', dinner());
  expect(proposal.change.total).toMatchObject({ energy_kcal: 555, protein_g: 42.3 });
  expect((await call('get_meal_plan')).days).toEqual([]);

  // Approved, but not in the copy yet: the same one again must not become a second dinner.
  await answer(proposal.id, 'approved');
  expect((await call('propose_change', dinner())).proposal.id).toBe(proposal.id);
  const last = records.length;
  const food = { kind: 'planned_food', id: `proposal-${proposal.id}-0`, deleted: false, data: onThePhone.proposals.find((p) => p.type === 'planned_meal')!.change.foods![0] };
  await sync([...records, { ...food, rev: last + 1 }], { to: last + 1, time: '2031-04-06T09:00:00+02:00' });
  vi.setSystemTime(new Date('2031-04-06T07:00:00Z'));
  ({ call } = await claude((await signIn()).access_token));
  expect((await call('propose_change', dinner())).proposal.id).toBe(proposal.id);
  expect((await call('get_meal_plan')).days).toMatchObject([{ date: '2031-04-06', foods: [{ name: 'Salmon, baked' }] }]);
  await sync([{ kind: food.kind, id: food.id, rev: last + 2, deleted: true }], { mode: 'changes', from: last + 1, to: last + 2, time: '2031-04-06T09:10:00+02:00' });
  expect((await call('propose_change', dinner())).proposal.id).not.toBe(proposal.id);
});

test('water is suggested in the unit Claude names, and a goal needs the current one', async () => {
  const { proposal } = await call('propose_change', water({ volume: 500, volume_unit: 'ml', name: null }));
  expect(proposal.change).toMatchObject({ date: '2031-04-05', name: null, volume: { fl_oz: 16.9, ml: 500 } });
  expect((await call('propose_change', water({ volume: 400 }))).error).toContain('up to 338.1 fl_oz');
  expect((await call('propose_change', water({ eaten_at: '2031-04-08T10:00' }))).error).toContain('future');
  expect((await call('propose_change', waterGoal({ based_on_version: 3 }))).error).toContain('get_water');
  expect((await call('propose_change', waterGoal({ a_day: null }))).error).toContain('already like that');
  await phone('PUT', 'sections', { ...ALL_ON, nutrition: false });
  expect(await waiting()).toEqual([]);
  expect((await call('propose_change', water())).error).toContain('switched off');
});

test('a phase goes the way its name says, and needs the current goal', async () => {
  const refused = async (changes: object) => (await call('propose_change', goal(changes))).error as string;
  expect(await refused({ based_on_version: phase + 1 })).toContain('Read the goal again');
  expect(await refused({ weekly_change: 1 })).toContain('below zero');
  expect(await refused({ phase: 'bulk' })).toContain('above zero');
  expect(await refused({ phase: 'maintain' })).toContain('0 to maintain');
  expect(await refused({ phase: 'maintain', weekly_change: 0 })).toContain('no goal_weight');
  expect(await refused({ every_day: { ...target, energy_kcal: 900 } })).toContain('1200');
  const { proposal } = await call('propose_change', goal({ phase: 'maintain', weekly_change: 0, goal_weight: null }));
  expect(proposal.change).toMatchObject({ phase: 'maintain', weekly_change: 0, goal_weight: null, every_day: { energy_kcal: 2600 } });
  await phone('PUT', 'sections', { ...ALL_ON, goals: false });
  expect(await waiting()).toEqual([]);
});

test('a long block fits in one suggestion', async () => {
  const sets = [1, 2, 3, 4].map((n) => ({ count: n, reps_min: 5 + n, reps_max: 8 + n, reps_in_reserve: 2 }));
  const exercises = ['std-barbell-squat', 'std-pull-up', 'std-barbell-bench-press', 'std-plank', 'std-farmers-carry', 'made-up-ring-fly'].map((exercise_id) => ({ exercise_id, rest_seconds: 120, sets }));
  const routines = Array.from({ length: 48 }, (_, n) => ({ name: `Week ${1 + Math.floor(n / 4)}, day ${1 + (n % 4)}`, exercises }));
  const change = { ...twoDays, name: 'Twelve weeks', order: 'next_in_line', routines };
  expect(JSON.stringify(change).length).toBeGreaterThan(64 * 1024);
  expect((await call('propose_change', { change, reason: 'A whole block.' })).proposal.status).toBe('waiting');
});
