// What Claude can suggest around a program: one workout for one day, which program to follow, and what is set for an exercise.
import { z } from 'zod';
import { Explain, addDays } from './common';
import type { LibraryExercise } from './exercises';
import { type RecordData, day } from './format';
import { type ProgramVersion, type OneTimeWorkout, showRule } from './lifting';
import { type WeightUnit, gramsOf, load } from './numbers';
import { exerciseReader, nameOf, plannedExerciseShape, plannedRule, proposedRule, shortly, tidySupersets } from './programs';
import type { Change, ProposedSettings, ProposedWorkout } from './proposals';

type Library = Map<string, LibraryExercise>;
const unit = z.enum(['kg', 'lb']).describe('The unit of every weight in this change');

// ---- One workout ----

const DAYS_AHEAD = 28;
export const proposedWorkout = z.strictObject({
  type: z.literal('planned_workout'),
  planned_workout_id: z.string().max(200).nullable().default(null).describe('"id" from one_time_workouts in get_programs, to replace that one. null for a new one'),
  day: day.describe(`The day it is for, YYYY-MM-DD: today or up to ${DAYS_AHEAD} days ahead`),
  name: z.string().max(100).describe('Such as "Hotel gym, 40 minutes"'),
  instead_of_routine: z
    .string()
    .max(200)
    .nullable()
    .default(null)
    .describe('"id" of the routine in the followed program that this takes the place of, so the program goes on after it. null for an extra workout'),
  weight_unit: unit,
  exercises: z.array(z.strictObject(plannedExerciseShape)).min(1).max(40).describe('The whole workout in order'),
});

/** The change, and the version of the planned workout that it replaces. */
export function workoutChange(
  proposed: z.infer<typeof proposedWorkout>,
  today: string,
  planned: OneTimeWorkout[],
  followed: ProgramVersion | null,
  exercises: Library,
): [Change, number | null] {
  if (proposed.day < today || proposed.day > addDays(today, DAYS_AHEAD)) {
    throw new Explain(`day must be from today, ${today}, to ${DAYS_AHEAD} days ahead. Use a program for training that goes on longer.`);
  }
  const old = proposed.planned_workout_id === null ? undefined : planned.find(({ id }) => id === proposed.planned_workout_id);
  if (proposed.planned_workout_id !== null && !old) throw new Explain('There is no such workout waiting to be done. Read them with get_programs first.');
  const routine = proposed.instead_of_routine;
  if (routine !== null && !followed?.program.routines.some(({ id }) => id === routine)) {
    throw new Explain('instead_of_routine is not a routine of the program the owner follows. Read it with get_programs first.');
  }
  const name = nameOf(proposed.name, 'workout');
  const read = exerciseReader(exercises, proposed.weight_unit);
  const data: ProposedWorkout = {
    planned_workout_id: old?.id ?? null,
    day: proposed.day,
    name,
    program_id: routine === null ? null : followed!.program.program_id,
    routine_id: routine,
    exercises: tidySupersets(proposed.exercises.map((wanted) => read(wanted, name))),
  };
  return [{ type: 'planned_workout', data }, old?.rev ?? null];
}

export const showProposedWorkout = ({ exercises, ...workout }: ProposedWorkout) => ({ ...workout, exercises: shortly(exercises) });

// ---- Which program to follow ----

export const proposedFollow = z.strictObject({
  type: z.literal('active_program'),
  program_id: z.string().max(200).nullable().describe('The program to follow, from get_programs. null to train without one for now'),
});

export function followChange(
  { program_id }: z.infer<typeof proposedFollow>,
  programs: Map<string, ProgramVersion>,
  followed: ProgramVersion | null,
  /** The version of the choice in force, if there is one. */
  baseRev: number | null,
): [Change, number | null] {
  const wanted = program_id === null ? null : programs.get(program_id);
  if (wanted === undefined) throw new Explain('There is no program with that program_id. Read them with get_programs first.');
  if (wanted?.program.archived) throw new Explain('The owner put that program away. Use type program with follow true if they want it back.');
  if (wanted === followed) throw new Explain(wanted ? 'The owner follows that program already.' : 'The owner follows no program already.');
  return [{ type: 'active_program', data: { program_id } }, baseRev];
}

// ---- What is set for an exercise ----

type Settings = RecordData['exercise_settings'];
const USUAL: Settings = { rest_s: null, max_g: null, suggest: true, progression: null, goal: null };
export const proposedSettings = z.strictObject({
  type: z.literal('exercise_settings'),
  weight_unit: unit,
  exercises: z
    .array(
      z.strictObject({
        exercise_id: z.string().max(200).describe('From find_exercises'),
        max: z.number().positive().max(1000).nullable().optional().describe('What percent_of_max in programs is taken of, such as a training max. null for none'),
        rest_seconds: z.int().min(0).max(86_400).nullable().optional().describe('null for the usual rest'),
        suggests_weights: z.boolean().optional().describe('Whether the app suggests the next weight'),
        strength_goal: z.number().positive().max(1000).nullable().optional().describe('What the owner wants to lift once on this exercise. Lifting it counts from the day of approval. null for no goal'),
        next_weight_rule: proposedRule.nullable().optional().describe('null for the usual rule'),
      }),
    )
    .min(1)
    .max(30)
    .describe('Leave a field out to keep it as it is. These hold for the exercise everywhere, unless a program says something else'),
});

/** The same weight again is the same goal, so what was lifted since still counts. */
const newGoal = (g: number, was: Settings['goal'], today: string): Settings['goal'] =>
  was?.weight_g === g ? was : { weight_g: Math.max(1, g), since: today };

export function settingsChange({ weight_unit, exercises: wanted }: z.infer<typeof proposedSettings>, saved: { id: string; data: string }[], exercises: Library, today: string): Change {
  const current = new Map(saved.map(({ id, data }) => [id, JSON.parse(data) as Settings]));
  if (new Set(wanted.map((one) => one.exercise_id)).size < wanted.length) throw new Explain('An exercise is in there twice.');
  return {
    type: 'exercise_settings',
    data: {
      exercises: wanted.map(({ exercise_id, max, rest_seconds, suggests_weights, strength_goal, next_weight_rule }) => {
        const exercise = exercises.get(exercise_id)?.exercise;
        if (!exercise) throw new Explain('There is no exercise with that exercise_id. Look it up with find_exercises.');
        const was = current.get(exercise_id) ?? USUAL;
        const now: Settings = {
          rest_s: rest_seconds === undefined ? was.rest_s : rest_seconds,
          max_g: max === undefined ? was.max_g : max && Math.max(1, gramsOf(max, weight_unit)),
          suggest: suggests_weights ?? was.suggest,
          progression: next_weight_rule === undefined ? was.progression : next_weight_rule && plannedRule(next_weight_rule, weight_unit),
          goal: strength_goal === undefined ? was.goal : strength_goal === null ? null : newGoal(gramsOf(strength_goal, weight_unit), was.goal, today),
        };
        if (JSON.stringify(now) === JSON.stringify(was)) throw new Explain(`${exercise.name} is already like that. Leave it out.`);
        return { exercise_id, exercise, was, now };
      }),
    },
  };
}

export const showProposedSettings = ({ exercises }: ProposedSettings, unit: WeightUnit) => ({
  unit,
  exercises: exercises.map(({ exercise, now }) => ({
    name: exercise.name,
    max: now.max_g === null ? null : load(now.max_g, unit),
    rest_seconds: now.rest_s,
    suggests_weights: now.suggest,
    strength_goal: now.goal && load(now.goal.weight_g, unit),
    next_weight_rule: now.progression && showRule(now.progression, unit),
  })),
});
