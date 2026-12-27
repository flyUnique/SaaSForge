import { describe, expect, it } from 'vitest';
import { isoInstantBoundary, isoInstantNanos } from './isoInstant';
import { formatDateRange, formatDateTime, parseIsoInstant } from './dateTime';

describe('local display for ISO instants', () => {
  it('keeps sub-millisecond ordering and waits until the clock reaches the boundary', () => {
    expect(isoInstantNanos('1969-12-31T23:59:59.999999999Z')).toBe(BigInt(-1));
    expect(isoInstantBoundary('1969-12-31T23:59:59.999999999Z')).toBe(0);
    expect(isoInstantBoundary('1970-01-01T08:00:00.001+08:00')).toBe(1);
    expect(isoInstantBoundary('1970-01-01T00:00:00.001000001Z')).toBe(2);
    expect(isoInstantBoundary('invalid')).toBeNaN();
  });

  it('preserves the server-formatted calendar and clock without inventing a timezone', () => {
    expect(formatDateTime('2026-10-16 13:50:59')).toBe('2026-10-16 13:50:59');
  });
  it('formats equivalent instants consistently without exposing the protocol string', () => {
    const display = formatDateTime('2026-10-02T00:00:00Z');
    expect(display).toMatch(/^2026-10-\d{2} \d{2}:\d{2}:\d{2}$/);
    expect(display).toBe(formatDateTime('2026-10-02T08:00:00+08:00'));
    expect(display).not.toContain('T'); expect(display).not.toContain('Z');
  });
  it.each([undefined, null, '', 'unknown', '2026-02-30T00:00:00Z', '2026-02-30 00:00:00', '2026-10-16 25:00:00'])('leaves missing or invalid %s unknown', value => {
    expect(formatDateTime(value)).toBe('—');
  });
});

it('preserves open intervals and formats each submitted boundary in local time', () => {
  const start = '2026-09-14T00:00:00Z';
  const end = '2026-09-18T13:44:00Z';
  expect(formatDateRange(start, end)).toBe(`${formatDateTime(start)} 至 ${formatDateTime(end)}`);
  expect(formatDateRange(start)).toBe(`自 ${formatDateTime(start)} 起`);
  expect(formatDateRange(undefined, end)).toBe(`截至 ${formatDateTime(end)}`);
  expect(formatDateRange()).toBeUndefined();
  expect(formatDateRange('invalid', end)).not.toContain('invalid');
});

it('preserves epoch zero and millisecond precision while rejecting invalid offset timestamps', () => {
  expect(parseIsoInstant('1970-01-01T08:00:00+08:00')?.valueOf()).toBe(0);
  expect(parseIsoInstant('1969-12-31T23:59:59.999999999Z')?.valueOf()).toBe(-1);
  expect(parseIsoInstant('2025-02-29T12:00:00Z')).toBeNull();
  expect(parseIsoInstant('2028-02-29T12:00:00+08:60')).toBeNull();
  expect(parseIsoInstant('2028-02-29T12:00:00')).toBeNull();
});
