// Turning stored whole numbers into the numbers people read. The app must use the same rules
// (docs/SYNC_FORMAT.md, "Numbers"), so its screens and Claude's answers agree.

/** numerator / divisor as a whole number; exact halves round away from zero. */
export function divideRounded(numerator: number, divisor: number): number {
  const size = Math.abs(numerator);
  const rounded = Math.floor((2 * size + divisor) / (2 * divisor));
  return numerator < 0 && rounded !== 0 ? -rounded : rounded;
}

const tenths = (numerator: number, divisor: number) => divideRounded(numerator * 10, divisor) / 10;

/** `count` divides too, so an average is rounded once, not twice. */
export const kcal = (cal: number, count = 1) => divideRounded(cal, 1000 * count);
export const gramsFromMg = (mg: number, count = 1) => tenths(mg, 1000 * count);

export type WeightUnit = 'kg' | 'lb';
/** 1 lb is exactly 453.59237 g. */
export const weight = (g: number, unit: WeightUnit) =>
  unit === 'kg' ? tenths(g, 1000) : tenths(g * 100_000, 45_359_237);
