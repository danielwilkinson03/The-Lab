// Water: what was drunk, the daily goal and the owner's cups. Always apart from food, as in the app.
import { z } from 'zod';
import { Explain, checkRange, copyStatus, eachDay, lastDayFor, preferencesFrom, preferencesQuery, readTogether, requireOn, todayFor } from './common';
import { type RecordData, cleanText } from './format';
import { type VolumeUnit, divideRounded, microlitersOf, volume } from './numbers';
import type { Change } from './proposals';
import type { Env, State } from './state';

type Drink = RecordData['water_entry'];
export type WaterGoalRow = { day: string; rev: number; ul: number | null };
/** What the app allows, in Water.kt. */
const MOST_IN_ONE_DRINK = 10_000_000;
const MOST_A_DAY = 20_000_000;
/** More days than this leave out the single drinks. */
const DAYS_WITH_DRINKS = 14;

const settingsQuery = (db: D1Database) => db.prepare(`SELECT data FROM records WHERE kind = 'water_settings' ORDER BY rev DESC LIMIT 1`);
const goalsQuery = (db: D1Database) =>
  db.prepare(`SELECT day, rev, data ->> 'volume_ul' AS ul FROM records WHERE kind = 'water_goal' ORDER BY day, rev`);
/** The goal in force on a day. One without a volume means that the owner stopped having one. */
export const waterGoalOn = (day: string, goals: WaterGoalRow[]) => goals.findLast((goal) => goal.day <= day);

/** Until the owner picks a unit the app goes by the region, which isn't sent. Pounds and ounces go together. */
function settingsFrom(rows: { data: string }[], preferences: { data: string }[]): RecordData['water_settings'] {
  if (rows[0]) return JSON.parse(rows[0].data);
  return { unit: preferencesFrom(preferences).weight_unit === 'lb' ? 'fl_oz' : 'ml', cups: null };
}

export async function getWater(env: Env, { from, to }: { from: string; to: string }) {
  checkRange(from, to, 92);
  const { state, rows } = await readTogether(env.DB, [
    env.DB.prepare(`SELECT data FROM records WHERE kind = 'water_entry' AND day BETWEEN ?1 AND ?2 ORDER BY day, sort_at, rev, id`).bind(from, to),
    goalsQuery(env.DB),
    settingsQuery(env.DB),
    preferencesQuery(env.DB),
  ]);
  requireOn(state, 'nutrition');
  const drinks = Map.groupBy((rows[0] as { data: string }[]).map((row) => JSON.parse(row.data) as Drink), (drink) => drink.day);
  const goals = rows[1] as WaterGoalRow[];
  const { unit, cups } = settingsFrom(rows[2]!, rows[3]!);
  const today = todayFor(state);
  const lastDay = lastDayFor(state);
  const dates = [...eachDay(from, to < today ? to : today)];
  const days = dates.map((date) => {
    const that = drinks.get(date) ?? [];
    const total = that.reduce((sum, drink) => sum + drink.volume_ul, 0);
    const goal = waterGoalOn(date, goals)?.ul ?? null;
    const known = state.complete === 1 && date <= lastDay;
    // Compared as shown: each cup in ounces was rounded a little when it was saved.
    const reached = goal !== null && volume(total, unit) >= volume(goal, unit);
    return { date, that, total, goal, known, reached };
  });
  const finished = days.filter((day) => day.date < lastDay && day.that.length);
  return {
    copy: copyStatus(state),
    today,
    unit,
    current_goal: showGoal(waterGoalOn(today, goals), unit),
    ...(cups ? { cups: cups.map((cup) => ({ name: cup.name, volume: volume(cup.volume_ul, unit) })) } : {}),
    days_with_water: finished.length,
    average_on_those_days: finished.length ? volume(divideRounded(finished.reduce((sum, day) => sum + day.total, 0), finished.length), unit) : null,
    days: days.map(({ date, that, total, goal, known, reached }) => ({
      date,
      ...(date === lastDay ? { in_progress: true } : {}),
      ...(that.length ? { total: volume(total, unit) } : known ? { nothing_logged: true } : { not_synced: true }),
      goal: goal === null ? null : volume(goal, unit),
      ...(goal !== null && that.length ? { reached_goal: reached } : {}),
      ...(dates.length <= DAYS_WITH_DRINKS && that.length
        ? { drinks: that.map((drink) => ({ at: drink.at, volume: volume(drink.volume_ul, unit), ...(drink.name === null ? {} : { name: drink.name }) })) }
        : {}),
    })),
  };
}

const showGoal = (goal: WaterGoalRow | undefined, unit: VolumeUnit) => ({
  version: goal?.rev ?? null,
  a_day: goal?.ul == null ? null : volume(goal.ul, unit),
});

export const waterOverviewQueries = (db: D1Database, day: string) => [
  db.prepare(`SELECT COUNT(*) AS n, SUM(data ->> 'volume_ul') AS ul FROM records WHERE kind = 'water_entry' AND day = ?1`).bind(day),
  goalsQuery(db),
  settingsQuery(db),
];
/** `day` is the last day the copy knows about. */
export function waterOverview(rows: any[][], state: State, day: string) {
  const { unit } = settingsFrom(rows[2]!, rows[3]!);
  const { n, ul } = rows[0]![0] as { n: number; ul: number | null };
  return { unit, date: day, total: n ? volume(ul!, unit) : null, goal: showGoal(waterGoalOn(todayFor(state), rows[1] as WaterGoalRow[]), unit) };
}

// ---- What Claude can suggest ----

const volumeUnit = z.enum(['fl_oz', 'ml']).describe('US fluid ounces or milliliters. Use the "unit" of get_water');
export const proposedDrink = {
  name: z.string().max(100).nullable().default(null).describe('The cup or bottle, such as "Bottle". null for a bare amount'),
  volume: z.number().positive().max(10_000),
  volume_unit: volumeUnit,
};
export const proposedWaterGoal = z.strictObject({
  type: z.literal('water_goal'),
  based_on_version: z.int().nullable().describe('"version" of current_goal in get_water, or null if there is none'),
  a_day: z.number().positive().max(20_000).nullable().describe('How much to drink on every day. null to stop having a goal'),
  volume_unit: volumeUnit,
});

function stored(value: number, unit: VolumeUnit, most: number) {
  const ul = microlitersOf(value, unit);
  if (ul < 1 || ul > most) throw new Explain(`The app takes up to ${volume(most, unit)} ${unit} there.`);
  return ul;
}

export function drinkChange(wanted: { name: string | null; volume: number; volume_unit: VolumeUnit }, when: Pick<Drink, 'day' | 'at'>): Change {
  const name = (wanted.name && cleanText(wanted.name, 100)) || null;
  return { type: 'water_entry', data: { ...when, name, volume_ul: stored(wanted.volume, wanted.volume_unit, MOST_IN_ONE_DRINK) } };
}

/** The change, and the version of the goal it replaces. */
export function waterGoalChange(wanted: z.infer<typeof proposedWaterGoal>, today: string, goals: WaterGoalRow[]): [Change, number | null] {
  const now = waterGoalOn(today, goals);
  if (wanted.based_on_version !== (now?.rev ?? null)) throw new Explain('based_on_version is not the current one. Read the goal again with get_water first.');
  const volume_ul = wanted.a_day && stored(wanted.a_day, wanted.volume_unit, MOST_A_DAY);
  if (volume_ul === (now?.ul ?? null)) throw new Explain('The goal is already like that, so there is nothing to change.');
  return [{ type: 'water_goal', data: { volume_ul } }, now?.rev ?? null];
}

/** Both units, because the proposal may use another one than the owner's. */
export const showVolume = (ul: number | null) => (ul === null ? null : { fl_oz: volume(ul, 'fl_oz'), ml: volume(ul, 'ml') });
export { goalsQuery as waterGoalsQuery };
