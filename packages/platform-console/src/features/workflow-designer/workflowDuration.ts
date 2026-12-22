export function parseWorkflowDurationSeconds(text: string, unit: number): number | undefined {
  if (![1, 60, 3600, 86400].includes(unit) || !/^\d{1,16}(?:\.\d{0,16})?$/.test(text)) return undefined;
  const [whole, rawFraction = ''] = text.split('.');
  const fraction = rawFraction.replace(/0+$/, '');
  // These units cannot produce integer seconds beyond seven decimal places.
  // Multiplying the fractional digits separately keeps every intermediate integer safe.
  if (fraction.length > 7) return undefined;
  const wholeSeconds = Number(whole) * unit;
  const scale = 10 ** fraction.length;
  const numerator = Number(fraction) * unit;
  if (!Number.isSafeInteger(wholeSeconds) || numerator % scale !== 0) return undefined;
  const seconds = wholeSeconds + numerator / scale;
  return Number.isSafeInteger(seconds) && seconds > 0 ? seconds : undefined;
}
