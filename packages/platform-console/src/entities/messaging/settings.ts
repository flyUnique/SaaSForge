import { parseIsoDurationNanoseconds } from '../../shared/utils/isoDuration';
/** Native java.time.Duration supports minutes and fractional seconds; never substitute a guessed budget. */
export function messagingTimeoutSeconds(value: string): number {
  const nanos = parseIsoDurationNanoseconds(value);
  if (nanos === undefined || nanos < 1_000_000n || nanos > 300_000_000_000n) throw new Error('Invalid messaging timeout');
  return Number(nanos) / 1_000_000_000;
}
