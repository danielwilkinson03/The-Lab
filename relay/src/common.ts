// What every answer to Claude needs: which days the copy covers, how whole it is, and the owner's preferences.
import type { RecordData, Section } from './format';
import { type State, readState } from './state';

const DAY_MS = 86_400_000;
export const addDays = (date: string, days: number) =>
  new Date(Date.parse(`${date}T00:00:00Z`) + days * DAY_MS).toISOString().slice(0, 10);
export const daysBetween = (from: string, to: string) => (Date.parse(to) - Date.parse(from)) / DAY_MS;
export function* eachDay(from: string, to: string) {
  for (let date = from; date <= to; date = addDays(date, 1)) yield date;
}
/** Today where the phone last was, so a late dinner isn't counted as tomorrow. */
const localDay = (state: State, at: number) =>
  new Date(at + state.utc_offset_minutes * 60_000).toISOString().slice(0, 10);
export const todayFor = (state: State) => localDay(state, Date.now());
/** The last day the copy knows about, and only part of it. Later days weren't skipped, they just aren't here yet. */
export const lastDayFor = (state: State) => (state.data_as_of ? localDay(state, Date.parse(state.data_as_of)) : todayFor(state));

/** Something Claude can fix or explain, as opposed to a fault. */
export class Explain extends Error {}

export function checkRange(from: string, to: string, maxDays: number) {
  if (from > to) throw new Explain('"from" is after "to".');
  if (daysBetween(from, to) >= maxDays) throw new Explain(`Ask for ${maxDays} days or fewer at a time.`);
}

export function copyStatus(state: State) {
  const complete = state.complete === 1;
  const lastDay = lastDayFor(state);
  return {
    complete,
    data_as_of: state.data_as_of,
    ...(lastDay < todayFor(state) ? { behind: `Nothing after ${lastDay} has been sent yet, and that day may be cut short.` } : {}),
    ...(complete
      ? {}
      : { warning: 'The phone has not finished sending its data, so numbers here may be missing or out of date.' }),
  };
}

export const OFF_NAMES: Record<Section, string> = {
  nutrition: 'Food data',
  weight: 'Weight data',
  goals: 'Goals and targets',
  habits: 'Habits',
  workouts: 'Workouts and programs',
};
export function requireOn(state: State, section: Section) {
  if (state[`${section}_on`] !== 1) {
    throw new Explain(`${OFF_NAMES[section]} ${section === 'nutrition' || section === 'weight' ? 'is' : 'are'} switched off for Claude. The owner can turn it on in The Lab.`);
  }
}

/** Reads the data and the sync state in one transaction, so an answer can't call a half-sent copy complete. */
export async function readTogether(db: D1Database, queries: D1PreparedStatement[]) {
  const [first, ...rest] = await db.batch([readState(db), ...queries]);
  return { state: first!.results[0] as State, rows: rest.map((result) => result.results as any[]) };
}

const WEEK_STARTS = { sunday: 0, monday: 1, saturday: 6 };
export function weekStart(date: string, startsOn: keyof typeof WEEK_STARTS) {
  const weekday = new Date(`${date}T00:00:00Z`).getUTCDay();
  return addDays(date, -((weekday - WEEK_STARTS[startsOn] + 7) % 7));
}

export const preferencesQuery = (db: D1Database) =>
  db.prepare(`SELECT data FROM records WHERE kind = 'preferences' ORDER BY rev DESC LIMIT 1`);
export const preferencesFrom = (rows: { data: string }[]): RecordData['preferences'] =>
  rows[0] ? JSON.parse(rows[0].data) : { weight_unit: 'kg', week_starts_on: 'monday' };
