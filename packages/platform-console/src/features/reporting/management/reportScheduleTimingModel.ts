import { scheduleTimeZone } from '../../../shared/utils/scheduleTimeZone';

export const scheduleFrequencies = {
  daily: '每天', weekdays: '周一至周五', weekly: '每周', monthly: '每月', custom: '自定义 Cron'
};
export const weekdays = ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'] as const;
export const weekdayLabels = ['周一', '周二', '周三', '周四', '周五', '周六', '周日'];

export type ScheduleTiming = {
  frequency: keyof typeof scheduleFrequencies;
  hour: number;
  minute: number;
  weekday: typeof weekdays[number];
  day: number;
};

export function parseTiming(cron: string): ScheduleTiming {
  const original: ScheduleTiming = { frequency: 'custom', hour: 9, minute: 0, weekday: 'MON', day: 1 };
  const parts = cron.trim().split(/\s+/);
  const [second, minute, hour, day, month, week] = parts;
  if (parts.length !== 6 || second !== '0' || month !== '*' || !/^\d{1,2}$/.test(minute)
    || !/^\d{1,2}$/.test(hour) || Number(hour) > 23 || Number(minute) > 59) return original;
  const base = { ...original, hour: Number(hour), minute: Number(minute) };
  if (day === '*') {
    if (week === '*') return { ...base, frequency: 'daily' };
    if (week === 'MON-FRI') return { ...base, frequency: 'weekdays' };
    const weekday = weekdays.find(value => value === week);
    if (weekday) return { ...base, frequency: 'weekly', weekday };
  }
  if (week === '*' && /^\d{1,2}$/.test(day) && Number(day) >= 1 && Number(day) <= 31) {
    return { ...base, frequency: 'monthly', day: Number(day) };
  }
  return original;
}

export function timingCron(timing: ScheduleTiming) {
  const { hour, minute, day, weekday, frequency } = timing;
  const week = frequency === 'weekdays' ? 'MON-FRI' : frequency === 'weekly' ? weekday : '*';
  return `0 ${minute} ${hour} ${frequency === 'monthly' ? day : '*'} * ${week}`;
}

export function timingSummary(cron: string) {
  const { frequency, weekday, day, hour, minute } = parseTiming(cron);
  if (frequency === 'custom') return cron;
  const period = frequency === 'weekly' ? '每' + weekdayLabels[weekdays.indexOf(weekday)]
    : frequency === 'monthly' ? `每月 ${day} 日` : scheduleFrequencies[frequency];
  return `${period} ${String(hour).padStart(2, '0')}:${String(minute).padStart(2, '0')}`;
}

export function formatTriggerTime(value: string | null, timezone: string) {
  if (!value || !Number.isFinite(Date.parse(value))) return '—';
  const resolved = scheduleTimeZone(timezone);
  if (!resolved) return value;
  try {
    return new Intl.DateTimeFormat('sv-SE', {
      timeZone: resolved.timeZone, year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit'
    }).format(new Date(Date.parse(value) + resolved.offsetSeconds * 1000));
  } catch {
    return value;
  }
}
