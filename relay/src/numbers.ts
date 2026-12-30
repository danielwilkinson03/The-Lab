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

/** A weight to lift, with up to two decimals: 61.25 kg, 135 lb. The app's `shownLoad`. */
export const load = (g: number, unit: WeightUnit) =>
  (unit === 'kg' ? divideRounded(g * 100, 1000) : divideRounded(g * 10_000_000, 45_359_237)) / 100;
/** The app's `toGrams`: showing it again gives the same number. */
export const gramsOf = (value: number, unit: WeightUnit) => {
  const hundredths = Math.round(Math.abs(value) * 100);
  const g = unit === 'kg' ? hundredths * 10 : divideRounded(hundredths * 45_359_237, 10_000_000);
  return value < 0 && g !== 0 ? -g : g;
};

export type VolumeUnit = 'fl_oz' | 'ml';
/** The app's `VolumeUnit.shown`: whole milliliters, or ounces with one decimal. 1 fl oz is exactly 29,573.5295625 µl. */
export const volume = (ul: number, unit: VolumeUnit) =>
  unit === 'ml' ? divideRounded(ul, 1000) : divideRounded(ul * 160_000, 473_176_473) / 10;
/** The app's `toMicroliters`. */
export const microlitersOf = (value: number, unit: VolumeUnit) => Math.round(value * (unit === 'ml' ? 1000 : 29_573.5295625));
