// What came after the first fixtures: water, planned meals, own foods and recipes, and goals for lifting.
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import expected from '../fixtures/expected.json';
import more from '../fixtures/more.json';
import { ALL_ON, claude, env, pair, phone, records, reset, signIn, sync } from './helpers';

let call: Awaited<ReturnType<typeof claude>>['call'];
const all = [...records, ...more.sent];
beforeEach(async () => {
  vi.useFakeTimers({ toFake: ['Date'], now: new Date(expected.now) });
  await reset();
  await pair();
  expect((await sync(all, { to: all.length })).status).toBe(200);
  ({ call } = await claude((await signIn()).access_token));
});
afterEach(() => vi.useRealTimers());

const goalVersion = more.sent.find((r) => r.id === 'made-up-water-goal-2')!.rev;

test('water adds up by day, next to the goal each day had', async () => {
  const water = await call('get_water', { from: '2031-04-02', to: '2031-04-08' });
  expect(water).toMatchObject({
    unit: 'fl_oz',
    current_goal: { version: goalVersion, a_day: 16 },
    cups: [{ name: 'Glass', volume: 8 }, { name: 'Flask', volume: 24 }],
    days_with_water: 2,
    average_on_those_days: 24,
  });
  expect(water.days).toEqual([
    { date: '2031-04-02', nothing_logged: true, goal: 64 },
    { date: '2031-04-03', total: 32, goal: 64, reached_goal: false, drinks: [{ at: '2031-04-03T09:00:00+02:00', volume: 8, name: 'Glass' }, { at: '2031-04-03T13:00:00+02:00', volume: 24, name: 'Flask' }] },
    // Two glasses are 16 oz, though each was rounded down when saved.
    { date: '2031-04-04', total: 16, goal: 16, reached_goal: true, drinks: [expect.anything(), expect.anything()] },
    { date: '2031-04-05', nothing_logged: true, goal: 16 },
    { date: '2031-04-06', in_progress: true, total: 3.4, goal: 16, reached_goal: false, drinks: [{ at: '2031-04-06T00:10:00+02:00', volume: 3.4 }] },
  ]);
  expect((await call('get_water', { from: '2031-03-01', to: '2031-04-06' })).days.at(-1)).not.toHaveProperty('drinks');
  expect((await call('get_overview')).water).toEqual({ unit: 'fl_oz', date: '2031-04-06', total: 3.4, goal: { version: goalVersion, a_day: 16 } });
});

test('planned food is shown apart, and never counts as eaten', async () => {
  const plan = await call('get_meal_plan');
  expect(plan.days).toMatchObject([{ date: '2031-04-07', foods: [{ name: 'Made-up oats bowl', energy_kcal: 450, protein_g: 30 }], total: { energy_kcal: 450, fiber_g: null, foods_without_a_value: { fiber_g: 1 } } }]);
  expect(JSON.stringify(plan)).not.toContain('forgotten');
  expect((await call('search_food_log', { query: 'oats bowl' })).found).toBe(0);
  expect((await call('get_nutrition', { from: '2031-04-07', to: '2031-04-07' })).days).toEqual([]);
});

test('own foods and recipes come with one serving', async () => {
  const mine = await call('get_my_foods');
  expect(mine.found).toBe(3);
  expect(mine.foods).toMatchObject([
    { type: 'food', name: 'Made-up carrot juice', serving: '1 glass', serving_volume_ml: 240, one_serving: { energy_kcal: 95, protein_g: null } },
    // 1.5 cups of 190 g and 14 g of oil: 1126.96 kcal in four servings.
    { type: 'recipe', name: 'Made-up lentil soup', servings: 4, cooked_weight_g: 1400, one_serving: { energy_kcal: 282, protein_g: 17.5, carbs_g: 45.2, fat_g: 4.3, fiber_g: 7.6 }, ingredients: ['Lentils, dry, 1.5 × 1 cup, whole', 'Olive oil, 14 g'] },
    { type: 'food', name: 'Made-up oat bar', brand: 'Example Farm', serving: '1 bar', serving_weight_g: 45, one_serving: { energy_kcal: 190, protein_g: 10 } },
  ]);
  expect((await call('get_my_foods', { query: 'EXAMPLE bar' })).foods).toHaveLength(1);
  expect(await call('get_my_foods', { limit: 2 })).toMatchObject({ found: 3, more: 'Call again with skip 2' });
});

test('goals for lifting and the way back from time off are there', async () => {
  const goals = { since: '2031-04-01', workouts_a_week: 4, goals: [{ muscles: ['chest'], sets: 12 }, { muscles: ['lats', 'upper_back'], sets: 16 }] };
  const programs = await call('get_programs');
  expect(programs).toMatchObject({ weekly_set_goals: goals, easing_back: { from: '2031-04-02', to_at_most: '2031-04-15', last_workout_before: '2031-03-12', started_lighter_by_percent: 10 } });
  expect(programs.exercise_settings[0]).toMatchObject({ name: 'Barbell squat', strength_goal: { weight: 360, since: '2031-03-01' } });
  expect(await call('get_weekly_sets', { from: '2031-03-24', to: '2031-04-06' })).toMatchObject({ weekly_set_goals: goals });
  expect((await call('get_overview')).lifting.strength_goals).toEqual([{ exercise_id: 'std-barbell-squat', name: 'Barbell squat', weight: 360, unit: 'lb', since: '2031-03-01' }]);
});

test('a water goal can be dropped, based on the current one', async () => {
  const goal = (a_day: number | null, based_on_version: number | null = goalVersion) =>
    call('propose_change', { reason: 'You asked.', change: { type: 'water_goal', based_on_version, a_day, volume_unit: 'fl_oz' } });
  expect((await goal(80, null)).error).toContain('get_water');
  expect((await goal(null)).proposal).toMatchObject({ type: 'water_goal', change: { a_day: null } });
  expect((await phone('GET', 'proposals')).body.proposals).toMatchObject([{ type: 'water_goal', base_rev: goalVersion, change: { volume_ul: null } }]);
});

test('switching food off takes water, plans, own foods and recipes along', async () => {
  await phone('PUT', 'sections', { ...ALL_ON, nutrition: false });
  const kinds = (await env.DB.prepare('SELECT DISTINCT kind FROM records').all()).results.map((r) => r.kind);
  for (const { kind } of more.sent) if (!['set_goals', 'ease_back'].includes(kind)) expect(kinds).not.toContain(kind);
  expect(await call('get_overview')).not.toHaveProperty('water');
  for (const [tool, input] of [['get_water', { from: '2031-04-01', to: '2031-04-02' }], ['get_meal_plan', {}], ['get_my_foods', {}]] as const) {
    expect((await call(tool, input)).error, tool).toContain('switched off');
  }
});

test('names are cleaned at every level', async () => {
  const soup = structuredClone(more.sent.find((r) => r.kind === 'recipe')!) as any;
  soup.data.ingredients[0].name = 'Len\u200btils\u0007';
  const drink = structuredClone(more.sent.find((r) => r.kind === 'water_entry')!) as any;
  drink.data.name = '\u200b';
  const last = all.length;
  await sync([{ ...soup, rev: last + 1 }, { ...drink, rev: last + 2 }], { mode: 'changes', from: last, to: last + 2 });
  expect((await call('get_my_foods', { query: 'soup' })).foods[0].ingredients[0]).toBe('Lentils, 1.5 × 1 cup, whole');
  expect((await call('get_water', { from: '2031-04-03', to: '2031-04-03' })).days[0].drinks[0].name).toBe('(unnamed)');
});
