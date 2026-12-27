import dayjs from 'dayjs';
import type { Dayjs } from 'dayjs';
import { isoInstantMillis } from './isoInstant';

/** A local editor value must match its display exactly, including calendar and clock fields. */
export function parseLocalDateTime(value: string, format: string): Dayjs | null {
  const parsed = dayjs(value);
  return parsed.isValid() && parsed.format(format) === value ? parsed : null;
}

/** Preserve ISO precision in the stored string; this result is only for rendering a picker. */
export function parseIsoInstant(value: unknown): Dayjs | null {
  const millis = isoInstantMillis(value);
  return millis === null ? null : dayjs(millis);
}

/** ISO values render locally; formatted server calendar values retain their supplied clock. */
export function formatDateTime(value?: string | null): string {
  const instant = parseIsoInstant(value);
  if (instant) return instant.format('YYYY-MM-DD HH:mm:ss');
  return typeof value === 'string'
    ? parseLocalDateTime(value, 'YYYY-MM-DD HH:mm:ss')?.format('YYYY-MM-DD HH:mm:ss') ?? '—'
    : '—';
}

export function formatDateRange(from?: string, to?: string) {
  if (from && to) return `${formatDateTime(from)} 至 ${formatDateTime(to)}`;
  if (from) return `自 ${formatDateTime(from)} 起`;
  if (to) return `截至 ${formatDateTime(to)}`;
  return undefined;
}
