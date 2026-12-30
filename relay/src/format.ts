// The sync format, version 1. docs/SYNC_FORMAT.md explains it; keep the two in step.
import { z } from 'zod';

z.config({ jitless: true }); // Workers don't allow generated code

export const FORMAT = 1;
export const MAX_RECORDS_PER_PART = 200;
export const MAX_BODY_BYTES = 512 * 1024;

export const SECTIONS = ['nutrition', 'weight', 'goals', 'habits', 'workouts'] as const;
export type Section = (typeof SECTIONS)[number];

const isRealDay = (value: string) => {
  const date = new Date(`${value}T00:00:00Z`);
  return !Number.isNaN(date.getTime()) && date.toISOString().startsWith(value);
};
export const day = z
  .string()
  .regex(/^20\d{2}-\d{2}-\d{2}$/)
  .refine(isRealDay, 'not a real date');

const TIME = /^(20\d{2}-\d{2}-\d{2})T([01]\d|2[0-3]):[0-5]\d:[0-5]\d([+-])(0\d|1[0-4]):([0-5]\d)$/;
export const time = z.string().refine((value) => {
  const match = TIME.exec(value);
  return match !== null && isRealDay(match[1]!);
}, 'needs a real local time with its offset, like 2031-03-09T07:30:00-05:00');

export function offsetMinutes(value: string): number {
  const match = TIME.exec(value)!;
  return (match[3] === '-' ? -1 : 1) * (Number(match[4]) * 60 + Number(match[5]));
}

const id = z.string().regex(/^[A-Za-z0-9_-]{8,64}$/);
const rev = z.int().positive();
const calories = z.int().min(0).max(100_000_000);
const milligrams = z.int().min(0).max(100_000_000);
const grams = z.int().positive().max(1_000_000);
/** Thousandths of a milliliter, with the app's own limits in Water.kt. */
const oneDrink = z.int().min(1).max(10_000_000);
const volume = z.int().min(0).max(100_000_000);

const nutrients = {
  energy_cal: calories.nullable(),
  protein_mg: milligrams.nullable(),
  carbs_mg: milligrams.nullable(),
  fat_mg: milligrams.nullable(),
  fiber_mg: milligrams.nullable(),
};
export const NUTRIENTS = Object.keys(nutrients) as (keyof typeof nutrients)[];
export type Nutrients = Record<keyof typeof nutrients, number | null>;

export const WEEKDAYS = ['monday', 'tuesday', 'wednesday', 'thursday', 'friday', 'saturday', 'sunday'] as const;
export const MUSCLES = [
  'chest', 'front_delts', 'side_delts', 'rear_delts', 'triceps', 'biceps', 'forearms', 'lats', 'upper_back', 'traps', 'lower_back',
  'abs', 'obliques', 'hip_flexors', 'quads', 'hamstrings', 'glutes', 'adductors', 'abductors', 'calves', 'shins', 'neck',
] as const;
export const EQUIPMENT = [
  'barbell', 'dumbbell', 'cable', 'machine', 'plate_loaded', 'smith_machine', 'bodyweight', 'kettlebell', 'ez_bar', 'trap_bar', 'band', 'other',
] as const;
export const TRACKING = ['weight_reps', 'bodyweight_reps', 'time', 'distance_time'] as const;
export const SET_TYPES = ['working', 'warm_up', 'drop', 'rest_pause'] as const;
export const ORDERS = ['next_in_line', 'weekdays'] as const;
export const METHODS = ['reps_then_weight', 'weight'] as const;

// Lifting. The limits are the app's own, in WorkoutKinds.kt.
const reps = z.int().min(0).max(10_000).nullable();
const seconds = z.int().min(0).max(86_400).nullable();
/** Below zero on a bodyweight exercise with help. */
const load = z.int().min(-1_000_000).max(1_000_000).nullable();
const equipmentWeight = z.int().min(0).max(1_000_000);
const inReserve = z.int().min(0).max(200).nullable();
const centimeters = z.int().min(0).max(100_000_000).nullable();
const exercise = z.strictObject({
  name: z.string(),
  main_muscle: z.enum(MUSCLES),
  other_muscles: z.array(z.enum(MUSCLES)),
  equipment: z.enum(EQUIPMENT),
  tracking: z.enum(TRACKING),
  // Missing in what was saved before the app had it. Ask isCardio.
  cardio: z.boolean().nullable().default(null),
});
/** What a cardio machine was set to. Missing in sets saved before the app had them. */
const machine = {
  incline_tenths: z.int().min(0).max(1_000).nullable().default(null),
  level_tenths: z.int().min(0).max(10_000).nullable().default(null),
};
const plannedSet = z.strictObject({
  type: z.enum(SET_TYPES),
  reps_min: reps,
  reps_max: reps,
  weight_g: load,
  percent_tenths: z.int().min(1).max(2_000).nullable(),
  rir_tenths: inReserve,
  seconds,
  distance_cm: centimeters,
  ...machine,
});
const progression = z
  .strictObject({
    method: z.enum(METHODS),
    step_g: grams.nullable(),
    good_workouts: z.int().min(1).max(20),
    bad_workouts: z.int().min(1).max(20).nullable(),
    back_off_tenths: z.int().min(1).max(900),
  })
  .nullable();
const superset = z.int().nullable();

const plannedExercise = z.strictObject({ id, exercise_id: id, exercise, sets: z.array(plannedSet), superset, rest_s: seconds, progression });

const foodEntry = z.strictObject({
  day,
  at: time,
  name: z.string(), // any length: a long name is cut short, not refused, or it would block every sync
  brand: z.string().nullable(),
  source: z.string().regex(/^[a-z0-9_]{1,30}$/),
  amount: z.number().min(0).max(1_000_000).nullable(),
  unit: z.string().nullable(),
  weight_mg: milligrams.nullable(),
  ...nutrients,
});
const size = z.number().positive().max(1_000_000);

const data = {
  food_entry: foodEntry,
  /** Food for later, saved apart from what was eaten. Never add the two up. */
  planned_food: foodEntry,
  custom_food: z.strictObject({
    name: z.string(),
    brand: z.string().nullable(),
    serving_name: z.string(),
    serving_weight_mg: milligrams.nullable(),
    serving_volume_ul: volume.nullable(),
    /** For one serving. */
    nutrients: z.strictObject(nutrients),
  }),
  recipe: z.strictObject({
    name: z.string(),
    ingredients: z.array(
      z.strictObject({
        name: z.string(),
        brand: z.string().nullable(),
        source: z.string().regex(/^[a-z0-9_]{1,30}$/),
        amount: size,
        unit: z.string(),
        measure: z.enum(['g', 'ml', 'serving']),
        unit_size: size,
        /** What `nutrients` are for, in `measure`. */
        per: size,
        nutrients: z.strictObject(nutrients),
      }),
    ),
    cooked_weight_mg: milligrams.nullable(),
    servings: z.number().positive().max(10_000),
  }),
  water_entry: z.strictObject({ day, at: time, name: z.string().nullable(), volume_ul: oneDrink }),
  water_goal: z.strictObject({ effective_from: day, volume_ul: z.int().min(1).max(20_000_000).nullable() }),
  water_settings: z.strictObject({
    unit: z.enum(['fl_oz', 'ml']),
    cups: z.array(z.strictObject({ name: z.string(), volume_ul: oneDrink })).nullable(),
  }),
  nutrition_day: z.strictObject({ day, status: z.enum(['complete', 'partial', 'fasted']) }),
  expenditure_day: z.strictObject({ day, energy_cal: calories }),
  weigh_in: z.strictObject({ day, at: time, weight_g: grams }),
  weight_trend_day: z.strictObject({ day, weight_g: grams }),
  goal: z.strictObject({
    effective_from: day,
    phase: z.enum(['bulk', 'cut', 'maintain']),
    weekly_change_g: z.int().min(-10_000).max(10_000).nullable(),
    goal_weight_g: grams.nullable(),
  }),
  targets: z.strictObject({
    effective_from: day,
    every_day: z.strictObject(nutrients),
    training_day: z.strictObject(nutrients).nullable(),
    rest_day: z.strictObject(nutrients).nullable(),
  }),
  /** What a day has more or less than its targets, to save for a big day. */
  target_shift: z.strictObject({ day, energy_cal: z.int().min(-10_000_000).max(10_000_000) }),
  preferences: z.strictObject({
    weight_unit: z.enum(['kg', 'lb']),
    week_starts_on: z.enum(['monday', 'sunday', 'saturday']),
  }),
  exercise,
  exercise_settings: z.strictObject({
    rest_s: seconds,
    max_g: grams.nullable(),
    suggest: z.boolean(),
    progression,
    /** What the owner wants to lift once, and the day that was decided. */
    goal: z.strictObject({ weight_g: grams, since: day }).nullable().default(null),
  }),
  /** Working sets a week for some muscles together. */
  set_goals: z.strictObject({
    effective_from: day,
    goals: z.array(z.strictObject({ muscles: z.array(z.enum(MUSCLES)).min(1), sets: z.int().min(1).max(100) })),
    workouts_a_week: z.int().min(1).max(14).nullable(),
  }),
  /** Lighter weights after time off. 0 steps means that the owner went on with the usual ones. */
  ease_back: z.strictObject({ day, last_day: day, off_since: day, steps: z.int().min(0).max(10) }),
  gym: z.strictObject({
    name: z.string(),
    weight_unit: z.enum(['kg', 'lb']),
    bars: z.array(z.strictObject({ name: z.string(), equipment: z.enum(EQUIPMENT), weight_g: equipmentWeight })),
    plates: z.array(z.strictObject({ weight_g: grams, pairs: z.int().min(1).max(100).nullable() })),
    dumbbells_g: z.array(grams),
    machines: z.array(
      z.strictObject({ exercise_id: id, weights_g: z.array(grams).nullable(), empty_g: equipmentWeight.nullable(), one_end: z.boolean() }),
    ),
  }),
  program: z.strictObject({
    effective_from: day,
    program_id: id,
    name: z.string(),
    order: z.enum(ORDERS),
    routines: z.array(
      z.strictObject({
        id,
        name: z.string(),
        weekdays: z.array(z.enum(WEEKDAYS)),
        week: z.int().min(1).max(52).nullable(),
        exercises: z.array(plannedExercise),
      }),
    ),
    cycle_weeks: z.int().min(1).max(52),
    cycle_start: day.nullable(),
    archived: z.boolean(),
  }),
  active_program: z.strictObject({ effective_from: day, program_id: id.nullable() }),
  lighter_week: z.strictObject({ day, last_day: day }),
  life_pause: z.strictObject({ day, last_day: day.nullable() }),
  planned_workout: z.strictObject({
    day,
    name: z.string(),
    program_id: id.nullable(),
    routine_id: id.nullable(),
    exercises: z.array(plannedExercise),
    /** Older apps leave this out, and planned_id below too. */
    moved_from: day.nullable().default(null),
  }),
  workout: z.strictObject({
    day,
    at: time,
    ended_at: time.nullable(),
    name: z.string(),
    program_id: id.nullable(),
    routine_id: id.nullable(),
    gym_id: id.nullable(),
    // Missing in workouts saved before the app had it.
    easier: z.boolean().nullable().optional(),
    exercises: z.array(
      z.strictObject({
        id,
        plan_id: id.nullable(),
        exercise_id: id,
        exercise,
        superset,
        rest_s: seconds,
        sets: z.array(
          z.strictObject({
            id,
            type: z.enum(SET_TYPES),
            plan: plannedSet.nullable(),
            done_at: time.nullable(),
            weight_g: load,
            reps,
            rir_tenths: inReserve,
            seconds,
            distance_cm: centimeters,
            ...machine,
          }),
        ),
      }),
    ),
    planned_id: id.nullable().default(null),
  }),
};
export type Kind = keyof typeof data;
export type RecordData = { [K in Kind]: z.infer<(typeof data)[K]> };

/** Habits don't come as records: the phone sends what it worked out about each one, whole, with every sync. */
export type StoredKind = Kind | 'habit';

/** The kinds behind each switch. Preferences have none: without the unit, weights would come out wrong. */
export const KINDS: Record<Section, StoredKind[]> = {
  nutrition: ['food_entry', 'nutrition_day', 'expenditure_day', 'planned_food', 'custom_food', 'recipe', 'water_entry', 'water_goal', 'water_settings'],
  weight: ['weigh_in', 'weight_trend_day'],
  goals: ['goal', 'targets', 'target_shift'],
  habits: ['habit'],
  workouts: ['workout', 'program', 'active_program', 'planned_workout', 'exercise', 'exercise_settings', 'gym', 'lighter_week', 'life_pause', 'set_goals', 'ease_back'],
};
const SECTION_OF = Object.fromEntries(SECTIONS.flatMap((s) => KINDS[s].map((k) => [k, s]))) as Partial<
  Record<StoredKind, Section>
>;

const envelope = z.discriminatedUnion('deleted', [
  z.strictObject({ kind: z.string(), id, rev, deleted: z.literal(false), data: z.unknown() }),
  z.strictObject({ kind: z.string(), id, rev, deleted: z.literal(true) }),
]);

export const pairBody = z.strictObject({
  setup_code: z.string().max(200),
  phone_key: z.string().regex(/^[A-Za-z0-9_-]{43}$/),
});
export const sectionsBody = z.strictObject({
  nutrition: z.boolean(),
  weight: z.boolean(),
  goals: z.boolean(),
  // A phone from before one of these doesn't mention it.
  habits: z.boolean().default(false),
  workouts: z.boolean().default(false),
});
export const startBody = z.strictObject({
  format: z.literal(FORMAT),
  sync_id: id,
  mode: z.enum(['changes', 'full']),
  from_rev: z.int().min(0),
  to_rev: z.int().min(0),
  phone_time: time,
});
export const partBody = z.strictObject({
  sync_id: id,
  part: z.int().positive(),
  records: z.array(z.unknown()).min(1).max(MAX_RECORDS_PER_PART),
});
export const finishBody = z.strictObject({ sync_id: id, parts: z.int().min(0), current_rev: z.int().min(0) });

export const AUTO_TICKS = ['protein', 'calories', 'food_logged', 'weigh_in', 'workout'] as const;
export const MAX_HABIT_WEEKS = 26;
const timesAWeek = z.int().min(1).max(7);
const percent = z.int().min(0).max(100);
export const schedule = {
  weekdays: z.array(z.enum(WEEKDAYS)).min(1).max(7).nullable(),
  times_a_week: timesAWeek.nullable(),
};
/** What makes a day done for a habit the owner counts. `step` is what one tap adds. */
const countable = z.int().min(1).max(99_999);
export const habitGoal = z.strictObject({ amount: countable, unit: z.string().nullable(), step: countable });
const habit = z.strictObject({
  id,
  version: rev,
  name: z.string(),
  since: day,
  effective_from: day,
  ...schedule,
  auto: z.enum(AUTO_TICKS).nullable(),
  paused: z.boolean(),
  /** Left out by an app from before habits could count. */
  goal: habitGoal.nullable().default(null),
  needs_target: z.boolean(),
  weeks: z
    .array(
      z.strictObject({
        from: day,
        days: z.string().regex(/^[dem-]{1,7}$/),
        done: z.int().min(0).max(7),
        planned: z.int().min(0).max(7),
        extra: z.int().min(0).max(7),
        strength: percent,
        /** One for each of the days, or null for a day that wasn't counted in this unit. */
        amounts: z.array(z.int().min(0).nullable()).max(7).nullable().default(null),
      }),
    )
    .max(MAX_HABIT_WEEKS),
});
export type Habit = z.infer<typeof habit>;
export const habitsBody = z.strictObject({ sync_id: id, day, habits: z.array(habit) });

export const answersBody = z.strictObject({
  answers: z
    .array(z.strictObject({ id, status: z.enum(['approved', 'rejected', 'expired']), decided_at: time }))
    .min(1)
    .max(MAX_RECORDS_PER_PART),
});

/** A request the phone got wrong. The message names fields, never their values. */
export class Refusal extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message: string,
  ) {
    super(message);
  }
}

export function check<T>(schema: z.ZodType<T>, value: unknown, where = ''): T {
  const result = schema.safeParse(value);
  if (result.success) return result.data;
  const issue = result.error.issues[0]!;
  // Only codes and field paths go back: zod's own messages can repeat what was sent.
  const path = [where, ...issue.path.map(String)].filter(Boolean).join('.');
  throw new Refusal(400, 'bad_request', `${path || 'body'}: ${issue.code}`);
}

/** Names come from public food databases and from typing: strip anything invisible, and shorten. */
export function cleanText(value: string, max: number): string {
  const cleaned = value
    .normalize('NFC')
    .replace(/[\p{C}\p{Z}]+/gu, (run) => (/[\s\p{Z}]/u.test(run) ? ' ' : ''))
    .trim();
  return [...cleaned].slice(0, max).join('').trim();
}

const PLAIN_LETTERS: Record<string, string> = { ø: 'o', ß: 'ss', æ: 'ae', œ: 'oe', ł: 'l', đ: 'd', ð: 'd', þ: 'th', ı: 'i' };
/** The form text is searched in: plain lower case letters and digits, with single spaces. */
export const searchable = (value: string) =>
  value
    .normalize('NFKD')
    .toLowerCase()
    .replace(/[\p{M}'’‘`´ʼ]+/gu, '')
    .replace(/[øßæœłđðþı]/g, (letter) => PLAIN_LETTERS[letter]!)
    .replace(/[^\p{L}\p{N}]+/gu, ' ')
    .trim();

type Longest = Record<string, number>;
const LONGEST: Longest = { name: 100, brand: 60, unit: 30, serving_name: 60 };
/** Cleans every text the owner or a food database wrote, at every level of a record. */
function cleanTexts(value: unknown, longest: Longest) {
  if (typeof value !== 'object' || value === null) return;
  const fields = value as Record<string, unknown>;
  for (const [field, inside] of Object.entries(fields)) {
    if (typeof inside === 'string' && Object.hasOwn(longest, field)) {
      fields[field] = cleanText(inside, longest[field]!) || (field === 'name' ? '(unnamed)' : field === 'brand' || field === 'unit' ? null : '');
    } else cleanTexts(inside, longest);
  }
}

/** So that the workouts with one exercise are found without reading them all. Spaces around each id keep it whole. */
const exerciseIds = (workout: RecordData['workout']) => ` ${[...new Set(workout.exercises.map((e) => e.exercise_id))].join(' ')} `;

export type StoredRow = {
  kind: Kind;
  id: string;
  rev: number;
  day: string;
  sort_at: string;
  search: string;
  data: string;
};
export type ReadRecord = { kind: Kind; section?: Section; id: string; rev: number; row: StoredRow | null };

export function readRecord(value: unknown, index: number): ReadRecord {
  const where = `records.${index}`;
  const record = check(envelope, value, where);
  if (!Object.hasOwn(data, record.kind)) throw new Refusal(400, 'unknown_kind', `${where}.kind is not in this format`);
  const kind = record.kind as Kind;
  const base = { kind, id: record.id, rev: record.rev };
  if (record.deleted) return { ...base, section: SECTION_OF[kind], row: null };

  const fields = check<Record<string, unknown>>(data[kind] as z.ZodType<any>, record.data, `${where}.data`);
  // In a recipe a unit says more, such as "1 cup, chopped".
  cleanTexts(fields, kind === 'recipe' ? { ...LONGEST, unit: 60 } : LONGEST);
  const at = fields.at as string | undefined;
  return {
    ...base,
    section: SECTION_OF[kind],
    row: {
      ...base,
      day: (fields.day ?? fields.effective_from ?? '') as string,
      sort_at: at ? new Date(at).toISOString() : '',
      search:
        kind === 'food_entry' || kind === 'custom_food' || kind === 'recipe' ? searchable(`${fields.name} ${fields.brand ?? ''}`)
        : kind === 'workout' ? exerciseIds(fields as RecordData['workout'])
        : '',
      data: JSON.stringify(fields),
    },
  };
}
