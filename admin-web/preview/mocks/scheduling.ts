import dayjs from 'dayjs';
import timezone from 'dayjs/plugin/timezone';
import utc from 'dayjs/plugin/utc';
import {
  parseTiming,
  weekdays
} from '../../../packages/platform-console/src/features/reporting/management/reportScheduleTimingModel';
import { MockFailure } from './runtime';

dayjs.extend(utc);
dayjs.extend(timezone);

export function nextOccurrence(cron: string, zone: string) {
  // Spring accepts “?” for an unspecified day of month or week.
  const parts = cron.trim().split(/\s+/);
  for (const index of [3, 5]) if (parts[index] === '?') parts[index] = '*';
  const { frequency, hour, minute, day, weekday } = parseTiming(parts.join(' '));
  if (frequency === 'custom') return null;
  try {
    const today = dayjs().tz(zone);
    for (let n = 0; n <= 62; n++) {
      const date = today.add(n, 'day');
      if (frequency === 'weekdays' && [0, 6].includes(date.day())) continue;
      if (frequency === 'weekly' && date.day() !== (weekdays.indexOf(weekday) + 1) % 7) continue;
      if (frequency === 'monthly' && date.date() !== day) continue;
      const next = dayjs.tz(date.format('YYYY-MM-DD') + ' ' + hour + ':' + minute, zone);
      if (next.isAfter(today)) return next.toISOString();
    }
    return null;
  } catch {
    throw new MockFailure('请检查计划的执行时区');
  }
}
