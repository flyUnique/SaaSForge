import type { Credential } from './types';
import { isoInstantMillis } from '../../shared/utils/isoInstant';

/** Credential deadlines are Instants. Preserve nanoseconds when two deadlines share a millisecond. */
function expiryNanos(value: string) {
  const instant = isoInstantMillis(value);
  const offset = /[+-](\d{2}):(\d{2})$/.exec(value);
  if (instant === null || (offset && (Number(offset[1]) * 60 + Number(offset[2]) > 18 * 60))) {
    return undefined;
  }
  const fraction = /\.(\d+)/.exec(value)?.[1] ?? '';
  return BigInt(instant) * 1_000_000n + BigInt(fraction.padEnd(9, '0').slice(3));
}

export function isCredentialActive(item: Pick<Credential, 'status' | 'expiresAt'>, now = Date.now()) {
  if (item.status !== 'ACTIVE') return false;
  if (item.expiresAt == null) return true;
  const deadline = expiryNanos(item.expiresAt);
  return deadline !== undefined && deadline > BigInt(now) * 1_000_000n;
}

export function credentialExpiryNanos(value: string, now = Date.now()): bigint {
  const nanos = expiryNanos(value);
  if (nanos === undefined) throw new Error('请输入含时区的 ISO 时间');
  if (nanos <= BigInt(now) * 1_000_000n) throw new Error('到期时间必须晚于当前时间');
  return nanos;
}
