import { describe, expect, it } from 'vitest';
import { credentialExpiryNanos, isCredentialActive } from './expiry';

describe('credential deadlines', () => {
  const now = Date.parse('2026-10-17T00:00:00Z');

  it('offers only active credentials whose material has not expired', () => {
    const active = { status: 'ACTIVE' as const };
    expect(isCredentialActive(active, now)).toBe(true);
    expect(isCredentialActive({ ...active, expiresAt: '2026-10-17T00:00:00.000000001Z' }, now)).toBe(true);
    expect(isCredentialActive({ ...active, expiresAt: '2026-10-17T08:00:00+08:00' }, now)).toBe(false);
    expect(isCredentialActive({ ...active, expiresAt: 'invalid' }, now)).toBe(false);
    expect(isCredentialActive({ status: 'DISABLED' }, now)).toBe(false);
    expect(isCredentialActive({ status: 'REVOKED' }, now)).toBe(false);
  });

  it.each(['2026-10-17', '2026-10-17T01:00:00', '2027-02-29T12:00:00Z', '2027-03-29T12:00:00-18:01',
    '2027-01-01T01:00:00.0000000001Z', '2027-04-30T24:00:00Z'])('rejects invalid input %s', value => {
    expect(() => credentialExpiryNanos(value, now)).toThrow('请输入含时区的 ISO 时间');
  });

  it('compares the same instant in different time zones and preserves sub-millisecond precision', () => {
    expect(() => credentialExpiryNanos('2026-10-17T08:00:00+08:00', now)).toThrow('晚于当前时间');
    expect(() => credentialExpiryNanos('2026-10-16T23:59:59.999999999Z', now)).toThrow('晚于当前时间');
    const first = credentialExpiryNanos('2026-10-17T18:00:00.000000001+18:00', now);
    expect(first).toBe(BigInt(now) * 1_000_000n + 1n);
    expect(credentialExpiryNanos('2026-10-17T00:00:00.000000002Z', now)).toBe(first + 1n);
    expect(credentialExpiryNanos('2028-02-29T01:02:03.456789123Z', now))
      .toBe(credentialExpiryNanos('2028-02-28T20:02:03.456789123-05:00', now));
  });
});
