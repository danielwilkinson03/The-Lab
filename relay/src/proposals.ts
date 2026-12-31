// Changes Claude suggests. They wait here until the phone picks them up; only the app can apply one.
import { type Habit, type RecordData, type Section, answersBody, check } from './format';
import type { PlannedExercise, Routine } from './lifting';
import type { ProposedRecipe } from './recipes';
import type { Env, State } from './state';

/** The app uses the same number, in Proposals.kt. */
const DAYS_TO_ANSWER = 14;
/** So a confused chat can't bury the owner in suggestions. */
export const MAX_WAITING = 20;
const MAX_SENT = 100;

export type Targets = Omit<RecordData['targets'], 'effective_from'>;
/** `habit_id` is null for a new habit. */
export type ProposedHabit = { habit_id: string | null } & Pick<Habit, 'name' | 'weekdays' | 'times_a_week' | 'auto' | 'paused' | 'goal'>;
/** The whole program as it should be. An id is null for a routine or planned exercise that is new. */
export type ProposedProgram = Pick<RecordData['program'], 'name' | 'order' | 'cycle_weeks'> & {
  /** null for a new program. */
  program_id: string | null;
  /** Which week of the cycle the day of approval is in. null keeps the count it has. */
  week_now: number | null;
  /** Also makes it the program the owner follows. */
  follow: boolean;
  routines: (Omit<Routine, 'id' | 'exercises'> & { id: string | null; exercises: (NewExercise & { id: string | null; progression: PlannedExercise['progression'] })[] })[];
};
/** `exercise_id` is null for one that isn't in the owner's list yet. The app adds it, and gives it an id. */
type NewExercise = Omit<PlannedExercise, 'id' | 'exercise_id' | 'progression'> & { exercise_id: string | null };
/** One workout for one day, outside the program. */
export type ProposedWorkout = Pick<RecordData['planned_workout'], 'day' | 'name' | 'program_id' | 'routine_id'> & {
  /** null for a new one, or the one that this replaces. */
  planned_workout_id: string | null;
  exercises: NewExercise[];
};
/** `was` is what the change is based on. There can be several exercises, so one `base_rev` isn't enough. */
export type ProposedSettings = {
  exercises: ({ exercise_id: string; exercise: RecordData['exercise'] } & Record<'was' | 'now', RecordData['exercise_settings']>)[];
};
/** A phase and the targets that go with it, both from the day of approval on. */
export type ProposedGoal = Omit<RecordData['goal'], 'effective_from'> & { targets: Targets };
/** Foods that were eaten together. The app adds each as its own `food_entry`, all in one save. */
export type ProposedMeal = { foods: RecordData['food_entry'][] };
/** Food for later, all for one time. The app adds each to the meal plan as its own `planned_food`. */
export type ProposedPlan = { foods: RecordData['planned_food'][] };
/** What each type of proposal changes. The types are named after the kind of record they add, except for the meals. */
export type Change =
  | { type: 'food_entry'; data: RecordData['food_entry'] }
  | { type: 'meal'; data: ProposedMeal }
  | { type: 'planned_meal'; data: ProposedPlan }
  | { type: 'water_entry'; data: RecordData['water_entry'] }
  | { type: 'water_goal'; data: Omit<RecordData['water_goal'], 'effective_from'> }
  | { type: 'recipe'; data: ProposedRecipe }
  | { type: 'targets'; data: Targets }
  | { type: 'habit'; data: ProposedHabit }
  | { type: 'program'; data: ProposedProgram }
  | { type: 'active_program'; data: { program_id: string | null } }
  | { type: 'planned_workout'; data: ProposedWorkout }
  | { type: 'exercise_settings'; data: ProposedSettings }
  | { type: 'goal'; data: ProposedGoal };
export const SECTION_OF_CHANGE: Record<Change['type'], Section> = {
  food_entry: 'nutrition',
  meal: 'nutrition',
  planned_meal: 'nutrition',
  water_entry: 'nutrition',
  water_goal: 'nutrition',
  recipe: 'nutrition',
  targets: 'goals',
  habit: 'habits',
  program: 'workouts',
  active_program: 'workouts',
  planned_workout: 'workouts',
  exercise_settings: 'workouts',
  goal: 'goals',
};

export type ProposalRow = {
  id: string;
  type: Change['type'];
  change: string;
  reason: string;
  base_rev: number | null;
  at: string;
  expires_at: number;
  status: 'waiting' | 'approved' | 'rejected' | 'expired';
  decided_at: string | null;
};

/** `2031-04-05T07:30:00-05:00`: a moment as a clock with this offset shows it. */
export function localTime(at: number, offsetMinutes: number): string {
  const size = Math.abs(offsetMinutes);
  const two = (value: number) => String(value).padStart(2, '0');
  const clock = new Date(at + offsetMinutes * 60_000).toISOString().slice(0, 19);
  return `${clock}${offsetMinutes < 0 ? '-' : '+'}${two(Math.floor(size / 60))}:${two(size % 60)}`;
}

/**
 * Saves a proposal once: asking again for the same change gives back the first one, so a repeated request can't
 * become a second meal. Gives `null` if it was not saved, because too many are waiting or the kind was just switched off.
 */
export async function addProposal(env: Env, state: State, change: Change, reason: string, baseRev: number | null) {
  const now = Date.now();
  // An approved food that is no longer in the log was deleted, so it may be proposed again. Until a whole copy from
  // after the approval has arrived, it may just not be here yet. A meal counts as deleted once none of its foods are
  // left, and a planned one also once it was eaten.
  // Settings of an exercise can have been set back by hand. A change that has a base_rev can't repeat, because that moved on.
  const same = `type = ?1 AND change = ?2 AND base_rev IS ?3 AND (
    (status = 'waiting' AND expires_at > ?4)
    OR (status = 'approved' AND (type NOT IN ('food_entry', 'meal', 'planned_meal', 'water_entry', 'recipe', 'planned_workout', 'exercise_settings')
      OR EXISTS (SELECT 1 FROM records WHERE kind IN ('food_entry', 'water_entry', 'recipe', 'planned_workout') AND kind = type AND id = 'proposal-' || proposals.id)
      OR (type IN ('meal', 'planned_meal') AND EXISTS (SELECT 1 FROM json_each(change, '$.foods') AS food
        JOIN records ON records.kind = CASE proposals.type WHEN 'meal' THEN 'food_entry' ELSE 'planned_food' END AND records.id = 'proposal-' || proposals.id || '-' || food.key))
      OR (SELECT complete = 0 OR unixepoch(data_as_of) <= unixepoch(proposals.decided_at) FROM state))))`;
  const what = [change.type, JSON.stringify(change.data), baseRev, now];
  const [added, found] = await env.DB.batch([
    env.DB.prepare(
      `INSERT INTO proposals (id, type, change, reason, base_rev, at, created_at, expires_at)
       SELECT ?5, ?1, ?2, ?6, ?3, ?7, ?4, ?8
       WHERE (SELECT ${SECTION_OF_CHANGE[change.type]}_on FROM state) = 1
         AND NOT EXISTS (SELECT 1 FROM proposals WHERE ${same})
         AND (SELECT COUNT(*) FROM proposals WHERE status = 'waiting' AND expires_at > ?4) < ${MAX_WAITING}`,
    ).bind(
      ...what,
      crypto.randomUUID(),
      reason,
      localTime(now, state.utc_offset_minutes),
      now + DAYS_TO_ANSWER * 86_400_000,
    ),
    env.DB.prepare(`SELECT * FROM proposals WHERE ${same} ORDER BY created_at DESC LIMIT 1`).bind(...what),
  ]);
  const proposal = found!.results[0] as ProposalRow | undefined;
  return proposal ? { proposal, isNew: added!.meta.changes > 0 } : null;
}

/** Everything the phone hasn't answered, expired ones too: it may have approved one before it could say so. */
export async function unanswered(env: Env) {
  const { results } = await env.DB.prepare(
    `SELECT * FROM proposals WHERE status = 'waiting' ORDER BY created_at, id LIMIT ${MAX_SENT}`,
  ).all<ProposalRow>();
  return {
    proposals: results.map(({ id, type, change, reason, base_rev, at }) => ({
      id, type, change: JSON.parse(change), reason, base_rev, at,
    })),
  };
}

/** The first answer to a proposal stands, so an answer sent twice changes nothing. */
export async function saveAnswers(body: unknown, env: Env, keyHash: string) {
  const { answers } = check(answersBody, body);
  const saved = await env.DB.prepare(
    `UPDATE proposals SET status = answer.value ->> 'status', decided_at = answer.value ->> 'decided_at'
     FROM json_each(?1) AS answer
     WHERE proposals.id = answer.value ->> 'id' AND proposals.status = 'waiting' AND (SELECT key_hash FROM state) = ?2`,
  )
    .bind(JSON.stringify(answers), keyHash)
    .run();
  return { saved: saved.meta.changes };
}

