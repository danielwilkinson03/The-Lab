// Recipes Claude suggests. They become the app's own `Recipe` (Kinds.kt), like those the phone sends.
import { z } from 'zod';
import { Explain } from './common';
import { NUTRIENTS, type Nutrients, type RecordData, cleanText } from './format';
import { nutrientMap, showNutrients } from './nutrients';
import { gramsFromMg } from './numbers';

/** The app's `Ingredient`: `amount` times `unit`, and `nutrients` for `per` of its measure. */
type Ingredient = {
  name: string;
  brand: string | null;
  source: 'claude';
  amount: number;
  unit: string;
  measure: 'g' | 'ml' | 'serving';
  unit_size: number;
  per: number;
  nutrients: Nutrients;
};
export type ProposedRecipe = { name: string; ingredients: Ingredient[]; cooked_weight_mg: number | null; servings: number };

const nutrient = (text: string) => z.number().min(0).max(100_000).nullable().describe(`${text}. null if unknown, never a guess of 0`);
export const proposedRecipe = z.strictObject({
  type: z.literal('recipe'),
  name: z.string().max(100),
  servings: z.number().min(0.1).max(1000).describe('How many servings the whole dish makes'),
  cooked_weight_g: z
    .number()
    .min(1)
    .max(100_000)
    .nullable()
    .default(null)
    .describe('What the finished dish weighs, only if the owner weighed it. Otherwise null, never the sum of the ingredients'),
  ingredients: z
    .array(
      z.strictObject({
        name: z.string().max(100).describe('Such as "Ground turkey, 93% lean, raw"'),
        brand: z.string().max(60).nullable().default(null),
        amount: z.number().min(0.01).max(10_000).describe('How many of unit go into the whole dish'),
        unit: z.string().max(60).describe('One of what amount counts, such as "1 cup, chopped" or "1 clove", or just g, oz, ml or fl oz'),
        weight_g: z.number().min(0.01).max(10_000).nullable().describe('Weight of the whole amount in grams. Give your best estimate; null only if there is none'),
        energy_kcal: nutrient('Calories, for the whole amount and not per 100 g. The same goes for the rest'),
        protein_g: nutrient('Protein'),
        carbs_g: nutrient('Carbs, with fiber'),
        fat_g: nutrient('Fat'),
        fiber_g: nutrient('Fiber'),
      }),
    )
    .min(1)
    .max(60)
    .describe('Everything in the dish that has calories, oil included, in the order of the recipe'),
});
type Wanted = z.infer<typeof proposedRecipe>;

/** The units the app has buttons for, with the same names and sizes as in its Portion.kt. */
const PLAIN = {
  g: { measure: 'g', unit_size: 1 },
  oz: { measure: 'g', unit_size: 28.349523 },
  ml: { measure: 'ml', unit_size: 1 },
  'fl oz': { measure: 'ml', unit_size: 29.57353 },
} as const;
const isPlain = (unit: string): unit is keyof typeof PLAIN => Object.hasOwn(PLAIN, unit);
const PLAIN_NAMES: Record<string, keyof typeof PLAIN> = { gram: 'g', grams: 'g', ounce: 'oz', ounces: 'oz', milliliter: 'ml', milliliters: 'ml' };
/** The app's limit for one saved number. */
const MOST = 100_000_000;
const thousandths = (value: number | null) => (value === null ? null : Math.round(value * 1000));

function ingredient(wanted: Wanted['ingredients'][number]): Ingredient {
  const name = cleanText(wanted.name, 100);
  if (!name) throw new Explain('Give every ingredient a name.');
  const { amount, weight_g } = wanted;
  let unit = cleanText(wanted.unit, 60);
  if (!unit) throw new Explain(`${name} needs a unit.`);
  const plain = PLAIN_NAMES[unit.toLowerCase()] ?? unit.toLowerCase();
  if (isPlain(plain)) unit = plain;
  // The app shows "2 × 1 cup", so that the count and the unit can't be read as one number.
  else if (!/^[\d½⅓⅔¼¾⅛]/.test(unit)) unit = `1 ${unit}`;

  const size = isPlain(unit) ? PLAIN[unit]
    : weight_g === null ? { measure: 'serving' as const, unit_size: 1 }
    : { measure: 'g' as const, unit_size: weight_g / amount };
  const per = isPlain(unit) ? amount * size.unit_size : (weight_g ?? amount);
  const grams = size.measure === 'g' ? per : weight_g;
  if (grams !== null && weight_g !== null && Math.abs(grams - weight_g) > 1 + weight_g * 0.05) {
    throw new Explain(`${name}: ${amount} ${unit} is not ${weight_g} g.`);
  }
  if (grams !== null && (wanted.protein_g ?? 0) + (wanted.carbs_g ?? 0) + (wanted.fat_g ?? 0) > grams * 1.02 + 1) {
    throw new Explain(`${name}: protein, carbs and fat weigh more than the ingredient itself. Check the numbers and the weight.`);
  }
  return {
    name,
    brand: (wanted.brand && cleanText(wanted.brand, 60)) || null,
    source: 'claude',
    amount,
    unit,
    measure: size.measure,
    unit_size: size.unit_size,
    per,
    nutrients: {
      energy_cal: thousandths(wanted.energy_kcal),
      protein_mg: thousandths(wanted.protein_g),
      carbs_mg: thousandths(wanted.carbs_g),
      fat_mg: thousandths(wanted.fat_g),
      fiber_mg: thousandths(wanted.fiber_g),
    },
  };
}

export function recipeChange(wanted: Wanted): ProposedRecipe {
  const name = cleanText(wanted.name, 100);
  if (!name) throw new Explain('Give the recipe a name.');
  const recipe = {
    name,
    ingredients: wanted.ingredients.map(ingredient),
    cooked_weight_mg: thousandths(wanted.cooked_weight_g),
    servings: wanted.servings,
  };
  if (Object.values(total(recipe)).some((value) => value !== null && value > MOST)) {
    throw new Explain('The whole dish has more calories or macros than the app can save. Check the numbers.');
  }
  return recipe;
}

type AnyRecipe = Omit<RecordData['recipe'], 'cooked_weight_mg'>;
/** Like the app's `Recipe.total`: unknown as soon as one ingredient doesn't have it. */
const total = ({ ingredients }: Pick<AnyRecipe, 'ingredients'>) =>
  Object.fromEntries(
    NUTRIENTS.map((n) => {
      const values = ingredients.map(({ nutrients, amount, unit_size, per }) => {
        const value = nutrients[n];
        return value === null ? null : Math.round((value * amount * unit_size) / per);
      });
      return [n, values.includes(null) ? null : values.reduce<number>((sum, value) => sum + value!, 0)];
    }),
  ) as Nutrients;

/** The app works out a serving in whole thousandths first. */
export function oneServing(recipe: AnyRecipe) {
  const whole = total(recipe);
  return showNutrients(nutrientMap((n) => (whole[n] === null ? null : Math.round(whole[n] / recipe.servings))));
}

export const listIngredients = ({ ingredients }: Pick<AnyRecipe, 'ingredients'>) =>
  ingredients.map((one) => `${one.name}, ${one.amount} ${isPlain(one.unit) ? '' : '× '}${one.unit}`);

/** Short, because Claude just wrote it, with the numbers for one serving to check against the source. */
export const showProposedRecipe = (recipe: ProposedRecipe) => ({
  name: recipe.name,
  servings: recipe.servings,
  ...(recipe.cooked_weight_mg === null ? {} : { cooked_weight_g: gramsFromMg(recipe.cooked_weight_mg) }),
  one_serving: oneServing(recipe),
  ingredients: listIngredients(recipe),
});
