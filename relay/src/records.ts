// Lifting records, worked out from the sets that were done, by the same rules as the app's LiftRecords.kt.
// docs/WORKOUTS.md has them in words. Both are tested against the same made-up answers.
import type { SET_TYPES, TRACKING } from './format';
import { divideRounded } from './numbers';

/** A set that was done in a finished workout. */
export type DoneSet = {
  workout_id: string;
  day: string;
  tracking: (typeof TRACKING)[number];
  type: (typeof SET_TYPES)[number];
  weight_g: number | null;
  reps: number | null;
  rir_tenths: number | null;
  seconds: number | null;
  distance_cm: number | null;
  incline_tenths: number | null;
  level_tenths: number | null;
};

const MOST_REPS_TENTHS = 120;

/** By Brzycki's formula, with reps in reserve counted as reps. `null` where it would be a guess. */
export function estimatedMaxG(set: DoneSet): number | null {
  if (set.type !== 'working' || set.tracking !== 'weight_reps' || !set.weight_g || set.weight_g < 0 || !set.reps) return null;
  const tenths = set.reps * 10 + (set.rir_tenths ?? 0);
  return tenths > MOST_REPS_TENTHS ? null : divideRounded(set.weight_g * 360, 370 - tenths);
}

export const BESTS = ['estimated_max', 'weight', 'reps', 'time', 'distance'] as const;
export type Best = (typeof BESTS)[number];

/** Grams, reps, seconds or centimeters. `null` when the set has none, or doesn't count. */
function valueOf(best: Best, set: DoneSet): number | null {
  const { tracking, weight_g, reps, seconds, distance_cm } = set;
  if (set.type !== 'working') return null;
  const bodyweight = tracking === 'bodyweight_reps';
  if ((bodyweight || tracking === 'weight_reps') && !reps) return null; // a lift that failed
  const aboveZero = (value: number | null) => (value !== null && value > 0 ? value : null);
  switch (best) {
    case 'estimated_max':
      return estimatedMaxG(set);
    case 'weight':
      return bodyweight ? (weight_g ?? 0) : aboveZero(weight_g);
    case 'reps':
      return (bodyweight && (weight_g ?? 0) >= 0) || (tracking === 'weight_reps' && !weight_g) ? reps : null;
    case 'time':
      return tracking === 'time' || (tracking === 'distance_time' && distance_cm === null) ? aboveZero(seconds) : null;
    case 'distance':
      return tracking === 'distance_time' ? aboveZero(distance_cm) : null;
  }
}

export type Top = { best: Best; value: number; set: DoneSet };
/** The best set of all, and the first one of several that are equal. The sets must be oldest first. */
export function top(best: Best, sets: DoneSet[]): Top | null {
  let found: Top | null = null;
  for (const set of sets) {
    const value = valueOf(best, set);
    if (value !== null && (found === null || value > found.value)) found = { best, value, set };
  }
  return found;
}

export const recordsOf = (sets: DoneSet[]): Top[] =>
  BESTS.flatMap((best) => top(best, sets) ?? []).filter(({ best, value }) => best !== 'weight' || value !== 0);
