// The exercises that come with the app, from the app's own list. The owner's own and changed ones are in the copy.
import list from '../../feature/workouts/src/main/assets/exercises.txt';
import { type RecordData, searchable } from './format';

export type Exercise = RecordData['exercise'];
export type LibraryExercise = { id: string; exercise: Exercise; words: string };

const items = (text: string) => text.split(',').map((item) => item.trim()).filter(Boolean);
/** Everything an exercise can be found by. */
const wordsOf = ({ name, main_muscle, other_muscles, equipment }: Exercise, alsoCalled = '') =>
  searchable([name, alsoCalled, main_muscle, ...other_muscles, equipment].join(' ').replaceAll('_', ' '));

/** The first lines of the file name the columns. */
const STANDARD: LibraryExercise[] = list
  .split('\n')
  .filter((line) => line.trim() && !line.startsWith('#'))
  .map((line) => {
    const [id, name, main_muscle, other_muscles, equipment, tracking, alsoCalled] = line.split('|').map((part) => part.trim());
    const exercise = { name: name!.replace(/^\*/, ''), main_muscle, other_muscles: items(other_muscles!), equipment, tracking, cardio: items(alsoCalled!).includes('cardio') } as Exercise;
    return { id: id!, exercise, words: wordsOf(exercise, alsoCalled) };
  });

/** Every exercise that can be picked, the owner's own first. One the owner changed takes the place of the app's. */
export function library(saved: { id: string; data: string }[]): Map<string, LibraryExercise> {
  const own = new Map(saved.map(({ id, data }) => {
    const exercise = JSON.parse(data) as Exercise;
    return [id, { id, exercise, words: wordsOf(exercise) }];
  }));
  const standard = STANDARD.map((entry) => {
    const changed = own.get(entry.id);
    // Still found by the app's own name for it.
    // Whether it is cardio isn't the owner's to change.
    return [entry.id, changed ? { ...changed, exercise: { ...changed.exercise, cardio: entry.exercise.cardio }, words: `${changed.words} ${entry.words}` } : entry] as const;
  });
  const made = [...own].filter(([id]) => !STANDARD_IDS.has(id));
  return new Map([...made, ...standard]);
}
/** The app's own cardio. Workouts from before `cardio` was saved with an exercise only have the id. */
export const CARDIO_IDS = STANDARD.filter((entry) => entry.exercise.cardio).map((entry) => entry.id);
const STANDARD_IDS = new Set(STANDARD.map((entry) => entry.id));
export const isStandard = (id: string) => STANDARD_IDS.has(id);
