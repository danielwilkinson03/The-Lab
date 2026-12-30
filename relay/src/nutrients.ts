// Nutrition the way people read it, and one food the way Claude gets it.
import { NUTRIENTS, type Nutrients, type RecordData } from './format';
import { gramsFromMg, kcal } from './numbers';

export const nutrientMap = (value: (nutrient: keyof Nutrients) => number | null) =>
  Object.fromEntries(NUTRIENTS.map((n) => [n, value(n)])) as Nutrients;

export const READABLE = {
  energy_cal: 'energy_kcal',
  protein_mg: 'protein_g',
  carbs_mg: 'carbs_g',
  fat_mg: 'fat_g',
  fiber_mg: 'fiber_g',
} as const;
export const readable = (n: keyof Nutrients, value: number, count = 1) =>
  n === 'energy_cal' ? kcal(value, count) : gramsFromMg(value, count);
export const showNutrients = (values: Nutrients) =>
  Object.fromEntries(NUTRIENTS.map((n) => [READABLE[n], values[n] === null ? null : readable(n, values[n])]));

export const showEntry = (entry: RecordData['food_entry']) => ({
  date: entry.day,
  at: entry.at,
  name: entry.name,
  brand: entry.brand,
  source: entry.source,
  amount: entry.amount,
  unit: entry.unit,
  weight_g: entry.weight_mg === null ? null : gramsFromMg(entry.weight_mg),
  ...showNutrients(entry),
});

/** Added up, with `null` where nothing had a value, and how many foods didn't. */
export function showTotal(foods: Nutrients[]) {
  const known = (n: keyof Nutrients) => foods.flatMap((food) => food[n] ?? []);
  const unknown = NUTRIENTS.filter((n) => known(n).length < foods.length);
  return {
    ...showNutrients(nutrientMap((n) => (known(n).length ? known(n).reduce((a, b) => a + b, 0) : null))),
    ...(unknown.length ? { foods_without_a_value: Object.fromEntries(unknown.map((n) => [READABLE[n], foods.length - known(n).length])) } : {}),
  };
}
