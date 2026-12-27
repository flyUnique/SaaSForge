/** Validate the ISO calendar and offset before converting to an epoch for comparison. */
export function isoInstantMillis(value: unknown): number | null {
  if (typeof value !== 'string') return null;
  const match = /^(\d{4}-\d{2}-\d{2})T(\d{2}):(\d{2}):(\d{2})(?:\.\d{1,9})?(Z|[+-]\d{2}:\d{2})$/.exec(value);
  if (!match || Number(match[2]) > 23 || Number(match[3]) > 59 || Number(match[4]) > 59) return null;
  const calendar = new Date(`${match[1]}T00:00:00Z`);
  if (!Number.isFinite(calendar.getTime()) || calendar.toISOString().slice(0, 10) !== match[1]) return null;
  const millis = Date.parse(value);
  return Number.isFinite(millis) ? millis : null;
}

/** Compare server instants without rounding distinct sub-millisecond values to the same date. */
export function isoInstantNanos(value: unknown): bigint | null {
  const millis = isoInstantMillis(value);
  if (millis === null || typeof value !== 'string') return null;
  const fraction = /\.(\d+)/.exec(value)?.[1] ?? '';
  return BigInt(millis) * BigInt(1_000_000) + BigInt(fraction.padEnd(9, '0').slice(3));
}

/** Earliest whole millisecond at or after the instant, for inclusive start / exclusive end checks. */
export function isoInstantBoundary(value: string): number {
  const nanos = isoInstantNanos(value);
  if (nanos === null) return NaN;
  const perMillis = BigInt(1_000_000);
  return Number(nanos / perMillis) + Number(nanos % perMillis > BigInt(0));
}
