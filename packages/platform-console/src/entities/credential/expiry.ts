import { parseIsoInstant } from '../../shared/utils/dateTime';

/** Credential deadlines are Instants. Preserve nanoseconds when two deadlines share a millisecond. */
export function credentialExpiryNanos(value: string, now = Date.now()): bigint {
  const instant = parseIsoInstant(value);
  const offset = /[+-](\d{2}):(\d{2})$/.exec(value);
  if (!instant || (offset && (Number(offset[1]) * 60 + Number(offset[2]) > 18 * 60))) {
    throw new Error('请输入含时区的 ISO 时间');
  }
  const fraction = /\.(\d+)/.exec(value)?.[1] ?? '';
  const nanos = BigInt(instant.valueOf()) * 1_000_000n + BigInt(fraction.padEnd(9, '0').slice(3));
  if (nanos <= BigInt(now) * 1_000_000n) throw new Error('到期时间必须晚于当前时间');
  return nanos;
}
