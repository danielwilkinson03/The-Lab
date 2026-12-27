// A program Claude suggests, new or changed. It is checked here, so Claude hears at once what is wrong with it.
import { z } from 'zod';
import { Explain } from './common';
import type { LibraryExercise } from './exercises';
import { EQUIPMENT, METHODS, MUSCLES, ORDERS, SET_TYPES, TRACKING, WEEKDAYS, cleanText } from './format';
import type { PlannedExercise, PlannedSet, ProgramVersion } from './lifting';
import { type WeightUnit, gramsOf } from './numbers';
import type { Change, ProposedProgram } from './proposals';

const MAX_ROUTINES = 60;
const optional = <T extends z.ZodType>(schema: T, text: string) => schema.nullable().default(null).describe(text);
const seconds = z.int().min(0).max(86_400);
const reps = z.int().min(0).max(10_000);

const proposedSet = z.strictObject({
  count: z.int().min(1).max(20).default(1).describe('How many of these in a row'),
  type: z.enum(SET_TYPES).default('working').describe('drop and rest_pause go on from the set before them'),
  reps_min: optional(reps, 'Least reps. Same as reps_max for an exact number'),
  reps_max: optional(reps, 'Most reps. null for "reps_min or more"'),
  weight: optional(z.number().min(-1000).max(1000), 'Only when the program names a weight. Usually null: the app suggests one from what was lifted'),
  percent_of_max: optional(z.number().min(0.1).max(200), 'Such as 82.5, of the "max" in exercise_settings'),
  reps_in_reserve: optional(z.number().min(0).max(20), 'Such as 2 or 1.5'),
  seconds: optional(seconds, 'For exercises done for time'),
  distance_m: optional(z.number().min(0).max(1_000_000), 'For runs, rides and carries'),
  incline_percent: optional(z.number().min(0).max(100), 'For a treadmill'),
  level: optional(z.number().min(0).max(1000), 'What a cardio machine is set to'),
});
export const proposedRule = z.strictObject({
  method: z.enum(METHODS).describe('reps_then_weight: more reps up to reps_max, then more weight. weight: more weight as soon as every set has reps_min'),
  add: optional(z.number().positive().max(1000), 'How much to add. null for the usual 2.5 kg or 5 lb'),
  good_workouts: z.int().min(1).max(20).default(1).describe('Good workouts in a row before going up'),
  bad_workouts: z.int().min(1).max(20).nullable().default(3).describe('Bad workouts in a row before going down. null for never'),
  back_off_percent: z.number().min(0.1).max(90).default(10).describe('How much to go down'),
});
const weekdays = z.array(z.enum(WEEKDAYS)).max(7);
const cycleWeek = z.int().min(1).max(52).nullable();
const keepExercise = z.strictObject({ keep: z.string().max(200).describe('"id" of a planned exercise that stays exactly as it is') });
const keepRoutine = z.strictObject({
  keep: z.string().max(200).describe('"id" of a routine whose name and exercises stay exactly as they are'),
  weekdays: weekdays.optional().describe('Only to move it to other days'),
  week: cycleWeek.optional().describe('Only to move it to another week of the cycle. null for every week'),
});
const madeUpExercise = z
  .strictObject({
    name: z.string().max(100).describe('Such as "Chest-supported dumbbell row"'),
    main_muscle: z.enum(MUSCLES),
    other_muscles: z.array(z.enum(MUSCLES)).max(10).default([]),
    equipment: z.enum(EQUIPMENT),
    tracking: z.enum(TRACKING).describe('What is written down for a set. bodyweight_reps: the weight is only what was added'),
    cardio: z.boolean().default(false).describe('true for a run, a ride, a class or a sport. Its sets never count for a muscle'),
  })
  .nullable()
  .default(null)
  .describe('Only when find_exercises has nothing that fits. Approving adds it to the exercise list. Then leave out exercise_id');
export const plannedExerciseShape = {
  exercise_id: optional(z.string().max(200), 'From find_exercises'),
  new_exercise: madeUpExercise,
  superset: optional(z.int().min(1).max(100), 'Neighbors with the same number are done in turns'),
  rest_seconds: optional(seconds, 'null for the usual rest'),
  sets: z.array(proposedSet).min(1).max(40),
};
const proposedExercise = z.strictObject({
  id: optional(z.string().max(200), '"id" of the planned exercise this changes or swaps. null for a new one'),
  ...plannedExerciseShape,
  next_weight_rule: proposedRule.nullable().optional().describe('Leave out to keep the rule it has. null for the usual one'),
});
const proposedRoutine = z.strictObject({
  id: optional(z.string().max(200), '"id" of the routine this changes. null for a new one'),
  name: z.string().max(100).describe('Such as "Push A"'),
  weekdays: weekdays.default([]).describe('Only when order is weekdays'),
  week: cycleWeek.default(null).describe('Which week of the cycle. null for every week'),
  exercises: z.array(z.union([keepExercise, proposedExercise])).min(1).max(40),
});
export const proposedProgram = z.strictObject({
  type: z.literal('program'),
  program_id: z.string().max(200).nullable().describe('The program to change, from get_programs. null for a new one'),
  based_on_version: z.int().nullable().describe('"version" of that program in get_programs. null for a new one'),
  name: z.string().max(100),
  order: z.enum(ORDERS).describe('next_in_line: the routines in turn, on any days. weekdays: each on its fixed days'),
  cycle_weeks: z.int().min(1).max(52).default(1).describe('How many different weeks before the first comes back. Only when order is weekdays'),
  week_now: optional(z.int().min(1).max(52), 'Which week of the cycle the coming approval falls in. Needed for a new cycle. null keeps the current count'),
  follow: z.boolean().describe('true when the owner should follow this program from approval on. false leaves the choice of program as it is'),
  weight_unit: z.enum(['kg', 'lb']).describe('The unit of every weight in this change'),
  routines: z
    .array(z.union([keepRoutine, proposedRoutine]))
    .min(1)
    .max(MAX_ROUTINES)
    .describe('The whole program in order. A routine or exercise that is in the current program but not in here is taken out'),
});

const tenths = (value: number | null) => (value === null ? null : Math.round(value * 10));

function plannedSets(sets: z.infer<typeof proposedSet>[], unit: WeightUnit, where: string): PlannedSet[] {
  if (['drop', 'rest_pause'].includes(sets[0]!.type)) throw new Explain(`${where} starts with a ${sets[0]!.type} set, which needs a set before it.`);
  return sets.flatMap((set) => {
    if (set.reps_min !== null && set.reps_max !== null && set.reps_min > set.reps_max) throw new Explain(`In ${where}, reps_min is above reps_max.`);
    if (set.weight !== null && set.percent_of_max !== null) throw new Explain(`In ${where}, a set has both weight and percent_of_max. Give one.`);
    const planned: PlannedSet = {
      type: set.type,
      reps_min: set.reps_min,
      reps_max: set.reps_max,
      weight_g: set.weight === null ? null : gramsOf(set.weight, unit),
      percent_tenths: tenths(set.percent_of_max),
      rir_tenths: tenths(set.reps_in_reserve),
      seconds: set.seconds,
      distance_cm: set.distance_m === null ? null : Math.round(set.distance_m * 100),
      incline_tenths: tenths(set.incline_percent),
      level_tenths: tenths(set.level),
    };
    return Array.from({ length: set.count }, () => planned);
  });
}

export const plannedRule = (rule: z.infer<typeof proposedRule>, unit: WeightUnit): PlannedExercise['progression'] => ({
  method: rule.method,
  step_g: rule.add === null ? null : Math.max(1, gramsOf(rule.add, unit)),
  good_workouts: rule.good_workouts,
  bad_workouts: rule.bad_workouts,
  back_off_tenths: tenths(rule.back_off_percent)!,
});

type NewRoutine = ProposedProgram['routines'][number];
type NewExercise = NewRoutine['exercises'][number];

type WantedExercise = z.infer<z.ZodObject<typeof plannedExerciseShape>>;
/** Turns what Claude wrote into the app's planned exercises, for a program or for a single workout. */
export function exerciseReader(exercises: Map<string, LibraryExercise>, unit: WeightUnit) {
  const made = new Map<string, NewExercise['exercise']>();
  const madeUp = (wanted: NonNullable<WantedExercise['new_exercise']>): NewExercise['exercise'] => {
    const name = cleanText(wanted.name, 100);
    if (!name) throw new Explain('Give the new exercise a name.');
    const key = name.toLowerCase();
    const known = [...exercises.values()].find(({ exercise }) => exercise.name.toLowerCase() === key);
    if (known) throw new Explain(`${name} is in the exercise list already. Give its exercise_id: ${known.id}`);
    const { main_muscle, other_muscles, equipment, tracking, cardio } = wanted;
    if (new Set([main_muscle, ...other_muscles]).size <= other_muscles.length) throw new Explain(`${name} has a muscle in there twice.`);
    const exercise = { name, main_muscle, other_muscles, equipment, tracking, cardio };
    const before = made.get(key);
    if (before && JSON.stringify(before) !== JSON.stringify(exercise)) throw new Explain(`${name} is described in two different ways.`);
    made.set(key, exercise);
    return exercise;
  };
  /** `before` is the planned exercise in this place now. */
  return (wanted: WantedExercise, where: string, before?: PlannedExercise): Omit<NewExercise, 'id' | 'progression'> => {
    const { exercise_id, new_exercise } = wanted;
    if ((exercise_id === null) === (new_exercise === null)) throw new Explain(`Give each exercise in ${where} either an exercise_id or a new_exercise.`);
    // One that was deleted from the library can stay where it is.
    const exercise = new_exercise ? madeUp(new_exercise)
      : (exercises.get(exercise_id!)?.exercise ?? (before?.exercise_id === exercise_id ? before!.exercise : undefined));
    if (!exercise) throw new Explain(`There is no exercise with exercise_id ${cleanText(exercise_id!, 70)}. Look it up with find_exercises.`);
    return {
      exercise_id,
      exercise,
      sets: plannedSets(wanted.sets, unit, `${exercise.name} on ${where}`),
      superset: wanted.superset,
      rest_s: wanted.rest_seconds,
    };
  };
}

/** The part of an exercise the app reads from a proposal. */
const asProposed = ({ id, exercise_id, exercise, sets, superset, rest_s, progression }: PlannedExercise): NewExercise => ({ id, exercise_id, exercise, sets, superset, rest_s, progression });

/** Numbers supersets from 1, like the app does. One without a neighbor isn't a superset. */
export function tidySupersets<E extends { superset: number | null }>(exercises: E[]): E[] {
  let number = 0;
  return exercises.map((exercise, place) => {
    const joins = (other?: E) => exercise.superset !== null && other?.superset === exercise.superset;
    const [before, after] = [joins(exercises[place - 1]), joins(exercises[place + 1])];
    if (after && !before) number++;
    return { ...exercise, superset: before || after ? number : null };
  });
}

/** What would be different, whatever the exercises are called by now. */
const compared = (program: ProposedProgram) =>
  JSON.stringify({ ...program, follow: false, routines: program.routines.map((r) => ({ ...r, exercises: r.exercises.map(({ exercise: _, ...rest }) => rest) })) });

/** The change, and the version of the program it is based on. */
export const nameOf = (text: string, what: string) => {
  const name = cleanText(text, 100);
  if (!name) throw new Explain(`Give the ${what} a name.`);
  return name;
};

export function programChange(
  proposed: z.infer<typeof proposedProgram>,
  programs: Map<string, ProgramVersion>,
  followed: ProgramVersion | null,
  exercises: Map<string, LibraryExercise>,
): [Change, number | null] {
  const { program_id, order, follow, weight_unit: unit } = proposed;
  const base = program_id === null ? undefined : programs.get(program_id);
  if (program_id !== null && !base) throw new Explain('There is no program with that program_id. Read them with get_programs first.');
  if (proposed.based_on_version !== (base?.rev ?? null)) {
    throw new Explain('based_on_version is not the current one. Read the program again with get_programs first.');
  }
  const old = base?.program;
  if (old?.archived && !follow) throw new Explain('The owner put that program away. Set follow to true if they want it back.');
  const name = nameOf(proposed.name, 'program');
  if ([...programs.values()].some((other) => other !== base && !other.program.archived && other.program.name.toLowerCase() === name.toLowerCase())) {
    throw new Explain('Another program already has that name. To change that one, give its program_id.');
  }

  const fixedDays = order === 'weekdays';
  const cycle_weeks = proposed.cycle_weeks;
  if (!fixedDays && cycle_weeks > 1) throw new Explain('cycle_weeks is only for order weekdays. For next_in_line, list the routines of every week in turn.');
  const newCycle = cycle_weeks > 1 && cycle_weeks !== old?.cycle_weeks;
  if (newCycle && proposed.week_now === null) throw new Explain('Give week_now: which week of the new cycle it is now.');
  if (proposed.week_now !== null && proposed.week_now > cycle_weeks) throw new Explain('week_now is above cycle_weeks.');

  const oldRoutines = new Map(old?.routines.map((routine) => [routine.id, routine]));
  const oldExercises = new Map(old?.routines.flatMap((routine) => routine.exercises).map((exercise) => [exercise.id, exercise]));
  const used = new Set<string>();
  const existing = <T>(id: string, from: Map<string, T>, what: string): T => {
    const found = from.get(id);
    if (!found) throw new Explain(`There is no ${what} with id ${cleanText(id, 70)} in the current program. Use null for a new one.`);
    if (used.has(id)) throw new Explain(`The ${what} with id ${id} is in there twice.`);
    used.add(id);
    return found;
  };

  const read = exerciseReader(exercises, unit);
  const exerciseFrom = (wanted: z.infer<typeof proposedRoutine>['exercises'][number], routine: string): NewExercise => {
    if ('keep' in wanted) return asProposed(existing(wanted.keep, oldExercises, 'planned exercise'));
    const before = wanted.id === null ? undefined : existing(wanted.id, oldExercises, 'planned exercise');
    // A rule that suits a squat doesn't suit a curl.
    const rule = before?.exercise_id === wanted.exercise_id ? before.progression : null;
    return {
      id: wanted.id,
      ...read(wanted, routine, before),
      progression: wanted.next_weight_rule === undefined ? rule : wanted.next_weight_rule && plannedRule(wanted.next_weight_rule, unit),
    };
  };
  const checkDays = (weekdays: readonly unknown[], week: number | null) => {
    if (!fixedDays && weekdays.length) throw new Explain('weekdays are only for order weekdays.');
    if (week !== null && cycle_weeks === 1) throw new Explain('week is only for a cycle: set cycle_weeks too.');
  };
  const inOrder = (weekdays: readonly string[]) => WEEKDAYS.filter((weekday) => weekdays.includes(weekday));
  const routines = proposed.routines.map((wanted): NewRoutine => {
    if ('keep' in wanted) {
      checkDays(wanted.weekdays ?? [], wanted.week ?? null);
      const { id, name, weekdays, week, exercises } = existing(wanted.keep, oldRoutines, 'routine');
      exercises.forEach((exercise) => existing(exercise.id, oldExercises, 'planned exercise'));
      return { id, name, weekdays: fixedDays ? inOrder(wanted.weekdays ?? weekdays) : [], week: cycle_weeks > 1 ? (wanted.week === undefined ? week : wanted.week) : null, exercises: exercises.map(asProposed) };
    }
    if (wanted.id !== null) existing(wanted.id, oldRoutines, 'routine');
    const routineName = nameOf(wanted.name, 'routine');
    checkDays(wanted.weekdays, wanted.week);
    return {
      id: wanted.id,
      name: routineName,
      weekdays: inOrder(wanted.weekdays),
      week: wanted.week,
      exercises: tidySupersets(wanted.exercises.map((exercise) => exerciseFrom(exercise, routineName))),
    };
  });
  for (const routine of routines) {
    if (fixedDays && !routine.weekdays.length) throw new Explain(`${routine.name} has no weekdays yet.`);
    if (routine.week !== null && routine.week > cycle_weeks) throw new Explain(`${routine.name} is in a week above cycle_weeks.`);
  }

  const data: ProposedProgram = { program_id, name, order, cycle_weeks, week_now: proposed.week_now, follow, routines };
  const unchanged = old && !old.archived && compared(data) === compared({
    program_id, name: old.name, order: old.order, cycle_weeks: old.cycle_weeks, week_now: null, follow,
    routines: old.routines.map(({ id, name, weekdays, week, exercises }) => ({ id, name, weekdays, week, exercises: exercises.map(asProposed) })),
  });
  if (unchanged && (!follow || followed === base)) throw new Explain('The program is already like that, so there is nothing to change.');
  return [{ type: 'program', data }, base?.rev ?? null];
}

/** Short, because Claude just wrote it, and a list of them would be long. */
export const showProposedProgram = ({ routines, ...program }: ProposedProgram) => ({
  ...program,
  routines: routines.map(({ name, weekdays, week, exercises }) => ({
    name,
    ...(weekdays.length ? { weekdays } : {}),
    ...(week === null ? {} : { week }),
    exercises: shortly(exercises),
  })),
});
export const shortly = (exercises: Pick<NewExercise, 'exercise_id' | 'exercise' | 'sets'>[]) =>
  exercises.map(({ exercise_id, exercise, sets }) => `${exercise.name}${exercise_id === null ? ' (new)' : ''}, ${sets.length} ${sets.length === 1 ? 'set' : 'sets'}`);
