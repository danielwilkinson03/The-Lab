// The sync format, version 1. docs/SYNC_FORMAT.md explains it; keep the two in step.
import { z } from 'zod';

z.config({ jitless: true }); // Workers don't allow generated code

export const FORMAT = 1;
export const MAX_RECORDS_PER_PART = 200;
export const MAX_BODY_BYTES = 512 * 1024;

export const SECTIONS = ['nutrition', 'weight', 'goals', 'habits'] as const;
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

const nutrients = {
  energy_cal: calories.nullable(),
  protein_mg: milligrams.nullable(),
  carbs_mg: milligrams.nullable(),
  fat_mg: milligrams.nullable(),
  fiber_mg: milligrams.nullable(),
};
export const NUTRIENTS = Object.keys(nutrients) as (keyof typeof nutrients)[];
export type Nutrients = Record<keyof typeof nutrients, number | null>;

const data = {
  food_entry: z.strictObject({
    day,
    at: time,
    name: z.string(), // any length: a long name is cut short, not refused, or it would block every sync
    brand: z.string().nullable(),
    source: z.string().regex(/^[a-z0-9_]{1,30}$/),
    amount: z.number().min(0).max(1_000_000).nullable(),
    unit: z.string().nullable(),
    weight_mg: milligrams.nullable(),
    ...nutrients,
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
  preferences: z.strictObject({
    weight_unit: z.enum(['kg', 'lb']),
    week_starts_on: z.enum(['monday', 'sunday', 'saturday']),
  }),
};
export type Kind = keyof typeof data;
export type RecordData = { [K in Kind]: z.infer<(typeof data)[K]> };

/** Habits don't come as records: the phone sends what it worked out about each one, whole, with every sync. */
export type StoredKind = Kind | 'habit';

/** The kinds behind each switch. Preferences have none: without the unit, weights would come out wrong. */
export const KINDS: Record<Section, StoredKind[]> = {
  nutrition: ['food_entry', 'nutrition_day', 'expenditure_day'],
  weight: ['weigh_in', 'weight_trend_day'],
  goals: ['goal', 'targets'],
  habits: ['habit'],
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
  habits: z.boolean().default(false), // a phone from before habits doesn't mention them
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

export const WEEKDAYS = ['monday', 'tuesday', 'wednesday', 'thursday', 'friday', 'saturday', 'sunday'] as const;
export const AUTO_TICKS = ['protein', 'calories', 'food_logged', 'weigh_in', 'workout'] as const;
export const MAX_HABIT_WEEKS = 26;
const timesAWeek = z.int().min(1).max(7);
const percent = z.int().min(0).max(100);
export const schedule = {
  weekdays: z.array(z.enum(WEEKDAYS)).min(1).max(7).nullable(),
  times_a_week: timesAWeek.nullable(),
};
const habit = z.strictObject({
  id,
  version: rev,
  name: z.string(),
  since: day,
  effective_from: day,
  ...schedule,
  auto: z.enum(AUTO_TICKS).nullable(),
  paused: z.boolean(),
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
  if (kind === 'food_entry') {
    fields.name = cleanText(fields.name as string, 100) || '(unnamed)';
    if (fields.brand !== null) fields.brand = cleanText(fields.brand as string, 60) || null;
    if (fields.unit !== null) fields.unit = cleanText(fields.unit as string, 30) || null;
  }
  const at = fields.at as string | undefined;
  return {
    ...base,
    section: SECTION_OF[kind],
    row: {
      ...base,
      day: (fields.day ?? fields.effective_from ?? '') as string,
      sort_at: at ? new Date(at).toISOString() : '',
      search: kind === 'food_entry' ? searchable(`${fields.name} ${fields.brand ?? ''}`) : '',
      data: JSON.stringify(fields),
    },
  };
}
