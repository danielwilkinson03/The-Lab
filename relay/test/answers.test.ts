import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import expected from '../fixtures/expected.json';
import { ALL_ON, claude, env, habits, pair, phone, records, reset, signIn, sync, syncAll } from './helpers';

let call: Awaited<ReturnType<typeof claude>>['call'];
let client: Awaited<ReturnType<typeof claude>>['client'];
beforeEach(async () => {
  vi.useFakeTimers({ toFake: ['Date'], now: new Date(expected.now) });
  await reset();
  await pair();
  expect((await syncAll()).status).toBe(200);
  ({ call, client } = await claude((await signIn()).access_token));
});
afterEach(() => vi.useRealTimers());

const answers = expected.answers;
const twoWeeks = { from: '2031-03-24', to: '2031-04-06' };

test('every tool gives the numbers worked out separately', async () => {
  expect(await call('get_overview')).toMatchObject(answers.get_overview);
  expect(await call('get_habits')).toMatchObject(answers.get_habits);
  expect(await call('get_workouts', { from: '2031-02-20', to: '2031-04-06', limit: 50 })).toMatchObject(answers.get_workouts);
  for (const [exercise_id, history] of Object.entries(answers.get_exercise_history)) {
    const answer = await call('get_exercise_history', { exercise_id, limit: 100 });
    expect(answer, exercise_id).toMatchObject(history);
  }
  expect(await call('get_weekly_sets', { from: '2031-02-20', to: '2031-04-06' })).toMatchObject(answers.get_weekly_sets);
  expect(await call('get_programs')).toMatchObject(answers.get_programs);
  expect(await call('get_programs', { program_id: 'made-up-program-fixed' })).toMatchObject(answers.get_programs_fixed);
  expect(await call('get_nutrition', twoWeeks)).toMatchObject(answers.get_nutrition_by_day);
  expect(await call('get_nutrition', { from: '2031-03-05', to: '2031-04-06', by: 'week' })).toMatchObject(
    answers.get_nutrition_by_week,
  );
  expect(await call('get_weight_trend', { from: '2031-03-01', to: '2031-04-06' })).toMatchObject(
    answers.get_weight_trend,
  );
  expect(await call('search_food_log', { query: 'OATS rolled', limit: 100 })).toMatchObject(answers.search_oats);
  expect(await call('search_food_log', { query: 'creme brulee', limit: 100 })).toMatchObject(answers.search_creme_brulee);
  expect(await call('search_food_log', { from: '2031-04-04', to: '2031-04-04' })).toMatchObject(answers.search_one_day);
});

test('missing days stay missing, and a fast is a real zero', async () => {
  const { days } = await call('get_nutrition', twoWeeks);
  const on = (date: string) => days.find((d: any) => d.date === date);
  expect(on('2031-03-25')).toMatchObject({ status: 'missing', energy_kcal: null, protein_g: null });
  expect(on('2031-04-02')).toMatchObject({ status: 'fasted', energy_kcal: 0, protein_g: 0 });
  expect(on('2031-03-31')).toMatchObject({ fiber_g: null, entries_without_a_value: { fiber_g: 2 } });
});

test('claude is told how to go through a week, with tools that exist', async () => {
  const told = client.getInstructions()!;
  expect(told).toContain('go through a week');
  const names = (await client.listTools()).tools.map((t) => t.name);
  for (const [tool] of told.matchAll(/\b(get|list|find|search)_[a-z_]+/g)) expect(names).toContain(tool);
});

test('the reading tools can only read', async () => {
  const { tools } = await client.listTools();
  expect(tools.map((t) => t.name).sort()).toEqual([
    'find_exercises',
    'get_exercise_history',
    'get_habits',
    'get_meal_plan',
    'get_my_foods',
    'get_nutrition',
    'get_overview',
    'get_programs',
    'get_water',
    'get_weekly_sets',
    'get_weight_trend',
    'get_workouts',
    'list_proposals',
    'propose_change',
    'search_food_log',
  ]);
  for (const { name, annotations } of tools) {
    expect(annotations).toMatchObject({ readOnlyHint: name !== 'propose_change', destructiveHint: false });
  }
  const dump = async () => (await env.DB.prepare('SELECT * FROM records ORDER BY kind, id').all()).results;
  const before = await dump();
  await call('get_overview');
  await call('search_food_log', { query: `'; DELETE FROM records; --` });
  expect(await dump()).toEqual(before);
});

test('answers say when the copy is from, and when it is incomplete', async () => {
  const whole = (await call('get_overview')).copy;
  expect(whole).toEqual({ complete: true, data_as_of: new Date(expected.now).toISOString() });

  vi.setSystemTime(new Date('2031-04-05T23:00:00Z'));
  const last = records.length;
  const running = { format: 1, sync_id: 'half-sent', mode: 'changes', from_rev: last, to_rev: last + 5, phone_time: '2031-04-06T01:00:00+02:00' };
  await phone('POST', 'start', running);
  for (const [tool, input] of [['get_overview', {}], ['get_nutrition', twoWeeks], ['get_weight_trend', twoWeeks], ['search_food_log', {}]] as const) {
    expect((await call(tool, input)).copy).toMatchObject({ complete: false, data_as_of: whole.data_as_of, warning: expect.any(String) });
  }
  await phone('POST', 'finish', { sync_id: 'half-sent', parts: 0, current_rev: last + 5 });
  expect((await call('get_overview')).copy).toEqual({ complete: true, data_as_of: '2031-04-05T23:00:00.000Z' });
});

test('switching a kind off blocks it and deletes its rows', async () => {
  await phone('PUT', 'sections', { ...ALL_ON, nutrition: false });
  const kinds = (await env.DB.prepare('SELECT DISTINCT kind FROM records ORDER BY kind').all()).results.map((r) => r.kind);
  expect(kinds).toEqual([
    'active_program', 'exercise', 'exercise_settings', 'goal', 'gym', 'habit', 'lighter_week', 'planned_workout', 'preferences', 'program', 'target_shift', 'targets', 'weigh_in', 'weight_trend_day', 'workout',
  ]);
  expect((await call('get_nutrition', twoWeeks)).error).toContain('switched off');
  expect((await call('search_food_log')).error).toContain('switched off');
  const overview = await call('get_overview');
  expect(overview.switched_off).toEqual(['Food data']);
  expect(overview).not.toHaveProperty('food');
  expect(overview).not.toHaveProperty('estimated_calories_burned');
  expect((await call('get_weight_trend', twoWeeks)).days[0]).not.toHaveProperty('estimated_kcal_burned');

  await phone('PUT', 'sections', { nutrition: false, weight: false, goals: false });
  expect((await call('get_weight_trend', twoWeeks)).error).toContain('switched off');
  expect(Object.keys(await call('get_overview')).sort()).toEqual(['copy', 'preferences', 'switched_off', 'today']);
});

test('habits can be switched off by themselves', async () => {
  await phone('PUT', 'sections', { ...ALL_ON, habits: false });
  expect(await env.DB.prepare(`SELECT COUNT(*) AS n FROM records WHERE kind = 'habit'`).first('n')).toBe(0);
  expect((await call('get_habits')).error).toContain('switched off');
  expect(await call('get_overview')).toMatchObject({ switched_off: ['Habits'], food: answers.get_overview.food });
  expect(await call('get_overview')).not.toHaveProperty('habits');
});

test('workouts can be switched off by themselves', async () => {
  await phone('PUT', 'sections', { ...ALL_ON, workouts: false });
  const left = (await env.DB.prepare('SELECT DISTINCT kind FROM records').all()).results.map((r) => r.kind);
  for (const kind of ['workout', 'program', 'active_program', 'exercise', 'exercise_settings', 'gym', 'lighter_week']) expect(left).not.toContain(kind);
  const range = { from: '2031-03-01', to: '2031-04-06' };
  for (const [tool, input] of [['get_workouts', range], ['get_weekly_sets', range], ['get_programs', {}], ['find_exercises', {}], ['get_exercise_history', { exercise_id: 'std-pull-up' }]] as const) {
    expect((await call(tool, input)).error, tool).toContain('switched off');
  }
  expect(await call('get_overview')).toMatchObject({ switched_off: ['Workouts and programs'] });
  expect(await call('get_overview')).not.toHaveProperty('lifting');
});

test('exercises are found by any of their names, with those the owner does first', async () => {
  const find = async (input: Record<string, unknown>) => (await call('find_exercises', input)).exercises as any[];
  const done = await find({ limit: 6 });
  expect(done.map((e) => e.times_done)).toEqual(done.map((e) => e.times_done).sort((a, b) => b - a));
  const history = answers.get_exercise_history;
  for (const { id, times_done } of done) expect(times_done).toBe(history[id as keyof typeof history].times_done);
  expect((await find({ query: 'BB bench' }))[0]).toMatchObject({ id: 'std-barbell-bench-press', main_muscle: 'chest' });
  expect((await find({ query: 'plank' }))[0]).toMatchObject({ id: 'std-plank', name: 'Long plank' });
  expect((await find({ query: 'ring fly' }))[0]).toMatchObject({ id: 'made-up-ring-fly', made_by_the_owner: true });
  const chest = await find({ muscle: 'chest', equipment: 'dumbbell', limit: 5 });
  expect(chest.every((e) => e.main_muscle === 'chest' && e.equipment === 'dumbbell')).toBe(true);
  const all = await call('find_exercises', { limit: 100, skip: 500 });
  expect(all.found).toBeGreaterThan(500);
  expect((await call('find_exercises', { query: '?!' })).error).toContain('word');
});

test('workouts can be asked for by exercise and page by page', async () => {
  const range = { from: '2031-02-20', to: '2031-04-06' };
  const squats = await call('get_workouts', { ...range, exercise_id: 'std-barbell-squat', limit: 50 });
  const expectedIds = answers.get_workouts.workouts.filter((w) => w.exercises.some((e) => e.exercise_id === 'std-barbell-squat')).map((w) => w.id);
  expect(squats.workouts.map((w: any) => w.id)).toEqual(expectedIds);
  expect((await call('get_workouts', { ...range, exercise_id: 'std-barbell' })).found).toBe(0); // only whole ids
  const second = await call('get_workouts', { ...range, limit: 3, skip: 3 });
  expect(second.workouts.map((w: any) => w.id)).toEqual(answers.get_workouts.workouts.slice(3, 6).map((w) => w.id));
  expect(second.more).toContain('6');
  const history = await call('get_exercise_history', { exercise_id: 'std-pull-up', limit: 2, skip: 1 });
  expect(history.sessions).toEqual(answers.get_exercise_history['std-pull-up'].sessions.slice(1, 3));
  expect(history.records).toEqual(answers.get_exercise_history['std-pull-up'].records);
  expect((await call('get_exercise_history', { exercise_id: 'never-existed' })).error).toContain('find_exercises');
  expect((await call('get_programs', { program_id: 'never-existed' })).error).toContain('no program');
});

test('a program with fixed days says what is planned today, and one that was put away is not followed', async () => {
  const add = (kind: string, rev: number, data: object) => ({ kind, id: `made-up-later-${rev}`, rev, deleted: false, data });
  const last = records.length;
  const programs = records.filter((r) => r.kind === 'program').map((r) => r.data);
  const fixed = programs.find((p) => p.program_id === 'made-up-program-fixed');
  await sync([add('active_program', last + 1, { effective_from: '2031-04-06', program_id: fixed.program_id })], { mode: 'changes', from: last, to: last + 1 });
  // Sunday starts the week here: 6 April is in the second week of the cycle, because it stood still for a lighter week.
  expect(await call('get_programs')).toMatchObject({ following: { name: 'Two-week block' }, next_up: [{ name: 'Light' }], program: { week_now: 2 } });
  const planned = [add('lighter_week', last + 2, { day: '2031-04-06', last_day: '2031-04-12' })];
  await sync(planned, { mode: 'changes', from: last + 1, to: last + 2 });
  expect(await call('get_programs')).toMatchObject({ lighter_week: { from: '2031-04-06', to: '2031-04-12' }, program: { week_now: 2 } });
  vi.setSystemTime(new Date('2031-04-13T10:00:00Z'));
  ({ call } = await claude((await signIn()).access_token));
  expect(await call('get_programs')).toMatchObject({ next_up: [{ name: 'Light' }], program: { week_now: 2 } });
  // Moved to the day after: it isn't next today, and it is among the workouts for one day until it was started.
  const light = fixed.routines.find((r: any) => r.name === 'Light');
  const moved = { day: '2031-04-14', name: 'Light', program_id: fixed.program_id, routine_id: light.id, exercises: light.exercises.map((e: any) => ({ ...e, id: `moved-${e.id}` })), moved_from: '2031-04-13' };
  await sync([add('planned_workout', last + 3, moved)], { mode: 'changes', from: last + 2, to: last + 3, time: '2031-04-13T11:00:00+02:00' });
  expect(await call('get_programs')).toMatchObject({ next_up: [], program: { week_now: 2 } });
  const movedOnes = async () => (await call('get_programs')).one_time_workouts.filter((w: any) => w.moved_from);
  expect(await movedOnes()).toMatchObject([{ day: '2031-04-14', instead_of_routine: light.id, moved_from: '2031-04-13' }]);
  expect((await call('get_overview')).lifting).toMatchObject({ next_up: [] });
  const started = { ...records.find((r) => r.kind === 'workout')!.data, planned_id: `made-up-later-${last + 3}` };
  await sync([add('workout', last + 4, started)], { mode: 'changes', from: last + 3, to: last + 4, time: '2031-04-13T11:30:00+02:00' });
  expect(await movedOnes()).toEqual([]);
  await sync([add('program', last + 5, { ...fixed, archived: true })], { mode: 'changes', from: last + 4, to: last + 5, time: '2031-04-13T12:00:00+02:00' });
  expect(await call('get_programs')).toMatchObject({ following: null, next_up: [], program: null });
  expect((await call('get_overview')).lifting).toMatchObject({ program: null, next_up: [] });
});

test('a program holds its place while everything is on hold', async () => {
  const add = (kind: string, rev: number, data: object, id = `made-up-later-${rev}`) => ({ kind, id, rev, deleted: false, data });
  const last = records.length;
  const fixed = records.filter((r) => r.kind === 'program').map((r) => r.data).find((p) => p.program_id === 'made-up-program-fixed');
  await sync([
    add('active_program', last + 1, { effective_from: '2031-04-06', program_id: fixed.program_id }),
    add('life_pause', last + 2, { day: '2031-04-06', last_day: null }, 'made-up-pause'),
  ], { mode: 'changes', from: last, to: last + 2 });
  expect(await call('get_programs')).toMatchObject({ on_hold_since: '2031-04-06', next_up: [], program: { week_now: 2 } });
  expect((await call('get_overview')).lifting).toMatchObject({ on_hold_since: '2031-04-06', next_up: [] });
  vi.setSystemTime(new Date('2031-04-13T10:00:00Z'));
  ({ call } = await claude((await signIn()).access_token));
  const back = async (rev: number, last_day: string) => {
    await sync([add('life_pause', rev, { day: '2031-04-06', last_day }, 'made-up-pause')], { mode: 'changes', from: rev - 1, to: rev, time: '2031-04-13T12:00:00+02:00' });
    return call('get_programs');
  };
  const week = await back(last + 3, '2031-04-09');
  expect(week).toMatchObject({ next_up: [{ name: 'Light' }], program: { week_now: 2 } });
  expect(week.on_hold_since).toBeUndefined();
  // Three days are too few to take the week again.
  expect((await back(last + 4, '2031-04-08')).program.week_now).toBe(1);
  // What the owner has it for never leaves the phone.
  const why = add('life_pause', last + 5, { day: '2031-04-06', last_day: null, reason: 'sick' });
  expect((await sync([why], { mode: 'changes', from: last + 4, to: last + 5 })).status).toBe(400);
});

test('habits go back as many weeks as asked for', async () => {
  const sent = habits.sent.habits;
  const { habits: whole } = await call('get_habits', { weeks: 26 });
  expect(whole.map((h: any) => h.weeks.length)).toEqual(sent.map((h) => h.weeks.length));
  const { habits: now } = await call('get_habits', { weeks: 1 });
  expect(now.map((h: any) => h.weeks.map((w: any) => w.week_of))).toEqual(sent.map(() => ['2031-04-06']));
  expect(whole.map((h: any) => h.strength)).toEqual(now.map((h: any) => h.strength));
});

test('days the phone has not sent yet are not called missing', async () => {
  vi.setSystemTime(new Date('2031-04-09T10:00:00Z'));
  ({ call } = await claude((await signIn()).access_token));
  const overview = await call('get_overview');
  expect(overview.today).toBe('2031-04-09');
  expect(overview.copy).toMatchObject({ complete: true, behind: expect.stringContaining('2031-04-06') });
  expect(overview.food).toEqual(answers.get_overview.food);
  const { days, whole_range } = await call('get_nutrition', { from: '2031-04-05', to: '2031-04-30' });
  expect(days.map((d: any) => d.status)).toEqual(['logged', 'logged', 'not_synced', 'not_synced', 'not_synced']);
  expect(whole_range).toMatchObject({ days_counted: 1, days_missing: 0 });
  const weight = await call('get_weight_trend', { from: '2031-04-07', to: '2031-04-09' });
  expect(weight.days_without_a_weigh_in).toBe(0);
  expect(weight.days[0].not_synced).toBe(true);
});

test('while a full sync is running, nothing is called missing', async () => {
  const to_rev = records.length;
  await phone('POST', 'start', { format: 1, sync_id: 'full-again', mode: 'full', from_rev: 0, to_rev, phone_time: '2031-04-06T00:30:00+02:00' });
  const { food, copy } = await call('get_overview');
  expect(copy.complete).toBe(false);
  expect(food.last_7_days).toMatchObject({ days_counted: 0, days_missing: 0 });
  expect(food.latest_day.status).toBe('not_synced');
  expect(await call('get_weight_trend', twoWeeks)).toMatchObject({ days_without_a_weigh_in: 0, days: expect.arrayContaining([expect.objectContaining({ not_synced: true })]) });
});

test('weights keep the owner’s unit when goals are off', async () => {
  await phone('PUT', 'sections', { ...ALL_ON, goals: false });
  expect((await call('get_weight_trend', twoWeeks)).unit).toBe('lb');
  expect((await call('get_nutrition', { from: '2031-03-05', to: '2031-04-06', by: 'week' })).weeks).toEqual(answers.get_nutrition_by_week.weeks);
});

test('search copes with punctuation, apostrophes and special letters', async () => {
  const entry = records.find((r) => r.kind === 'food_entry')!;
  const rev = records.length + 1;
  await sync([{ ...entry, id: 'odd-letters', rev, data: { ...entry.data, name: 'Jerry’s Straße Smørrebrød (7-grain)' } }], { mode: 'changes', from: rev - 1, to: rev });
  for (const query of ["jerry's", 'JERRYS', 'smorrebrod, strasse', '7 grain', '7-grain']) {
    expect((await call('search_food_log', { query })).found, query).toBe(1);
  }
  expect((await call('search_food_log', { query: 'chicken, cooked' })).found).toBeGreaterThan(5);
  expect((await call('search_food_log', { query: '?!' })).error).toContain('word');
});

test('names from outside are cleaned and cut short', async () => {
  const entry = records.find((r) => r.kind === 'food_entry')!;
  const rev = records.length + 1;
  const name = `Soup\u202e\u200b\n\n  ${'x'.repeat(250)}`;
  await sync([{ ...entry, id: 'odd-name-1', rev, data: { ...entry.data, name } }], { mode: 'changes', from: rev - 1, to: rev });
  const { entries } = await call('search_food_log', { query: 'soup' });
  expect(entries[0].name).toBe(`Soup ${'x'.repeat(95)}`);
});

test('targets corrected the same day count once', async () => {
  const targets = records.findLast((r) => r.kind === 'targets')!;
  const rev = records.length;
  const versions = [1, 2].map((n) => ({
    ...targets, id: `same-day-${n}`, rev: rev + n,
    data: { ...targets.data, effective_from: '2031-04-03', every_day: { ...(targets.data as any).every_day, energy_cal: n * 1_000_000 } },
  }));
  await sync(versions, { mode: 'changes', from: rev, to: rev + 2 });
  const { targets_in_force } = await call('get_nutrition', twoWeeks);
  expect(targets_in_force.map((t: any) => t.every_day.energy_kcal)).toEqual([2800, 2000]);
});

test('days that save for a big day are listed beside the targets', async () => {
  const week = { from: '2031-04-08', to: '2031-04-12' };
  const shifts = [['08', -150], ['09', -150], ['10', -150], ['12', 600]].map(([n, energy]) => ({ date: `2031-04-${n}`, energy_kcal_added: energy }));
  expect((await call('get_nutrition', week)).big_day_shifts).toEqual(shifts);
  expect(await call('get_nutrition', { from: '2031-03-24', to: '2031-04-06' })).not.toHaveProperty('big_day_shifts');
  await phone('PUT', 'sections', { ...ALL_ON, goals: false });
  expect(await call('get_nutrition', week)).not.toHaveProperty('big_day_shifts');
  expect(await call('get_overview')).not.toHaveProperty('big_day_shifts');
  expect((await env.DB.prepare(`SELECT COUNT(*) AS n FROM records WHERE kind = 'target_shift'`).first<{ n: number }>())!.n).toBe(0);
});

test('bad questions get a useful answer', async () => {
  expect((await call('get_nutrition', { from: '2031-04-06', to: '2031-04-01' })).error).toContain('after');
  expect((await call('get_nutrition', { from: '2030-01-01', to: '2031-04-01' })).error).toContain('92 days');
  expect((await call('get_nutrition', { from: '9999-12-01', to: '9999-12-31' })).error).toBeTruthy();
  const page = await call('search_food_log', { limit: 10, skip: 10 });
  expect(page.entries).toHaveLength(10);
  expect(page.more).toContain('20');
});
