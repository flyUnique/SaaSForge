import dayjs from 'dayjs';
import timezone from 'dayjs/plugin/timezone';
import utc from 'dayjs/plugin/utc';
import { cronError, parseScheduleCron } from '../../../packages/platform-console/src/shared/utils/scheduleCron';
import { scheduleTimeZone } from '../../../packages/platform-console/src/shared/utils/scheduleTimeZone';
import { MockFailure } from './runtime';

dayjs.extend(utc);
dayjs.extend(timezone);

type Timing = NonNullable<ReturnType<typeof parseScheduleCron>>;
const daySeconds = 86400;

function nextTime(timing: Timing, start: number) {
  for (const hour of timing.hours) {
    if (hour * 3600 + 3599 < start) continue;
    for (const minute of timing.minutes) {
      const base = hour * 3600 + minute * 60;
      if (base + 59 < start) continue;
      const second = timing.seconds.find((value) => value + base >= start);
      if (second !== undefined) return base + second;
    }
  }
}

// Spring rolls a past L-n into the following month before adjusting again. For
// short months the resulting calendar date can fall back into the starting month.
function adjustedMonthEnd(day: number, offset: number) {
  const date = new Date(day * 1000);
  for (let i = 0; i < 366; i++) {
    const year = date.getUTCFullYear();
    const month = date.getUTCMonth();
    const target = new Date(Date.UTC(year, month + 1, -offset));
    if (target.getUTCDate() === date.getUTCDate()) return { midnight: date.getTime() / 1000, reset: i > 0 };
    if (target < date) target.setTime(Date.UTC(year, month + 2, -offset));
    // Rolling forward resets the time even if the adjusted date is unchanged.
    if (target.getTime() === date.getTime()) return { midnight: date.getTime() / 1000, reset: true };
    if (!Number.isFinite(target.getTime())) return;
    date.setTime(target.getTime());
  }
}

export function nextOccurrence(cron: string, zone: string, now = Date.now()) {
  const timing = parseScheduleCron(cron);
  if (!timing) throw new MockFailure(cronError);
  const resolved = scheduleTimeZone(zone);
  if (!resolved) throw new MockFailure('请检查计划的执行时区');
  const { timeZone, offsetSeconds } = resolved;
  const offsetAt = (instant: number) =>
    timeZone === 'UTC'
      ? offsetSeconds
      : dayjs
          .utc(instant * 1000)
          .tz(timeZone)
          .utcOffset() * 60;
  const start = Math.floor(now / 1000) + 1;
  const firstDay = Math.floor((start + offsetAt(start)) / daySeconds) * daySeconds;

  // A full Gregorian cycle also covers leap days combined with a specific weekday.
  for (let i = 0; i < 146097; i++) {
    const current = firstDay + i * daySeconds;
    let midnight = current;
    let reset = false;
    if (timing.monthEndOffset !== undefined) {
      const adjusted = adjustedMonthEnd(current, timing.monthEndOffset);
      if (adjusted === undefined) return null;
      ({ midnight, reset } = adjusted);
    } else {
      const date = new Date(midnight * 1000);
      if (!timing.months.includes(date.getUTCMonth() + 1)) continue;
      const last = new Date(Date.UTC(date.getUTCFullYear(), date.getUTCMonth() + 1, 0)).getUTCDate();
      if (!timing.matchesDay(date.getUTCDate(), date.getUTCDay(), last)) continue;
    }

    // Evaluate both sides of a clock change in instant order. A spring gap has no
    // valid instant and both occurrences of an autumn overlap can be scheduled.
    const earliest = !reset ? Math.max(start, midnight - 18 * 3600) : midnight - 18 * 3600;
    const latest = midnight + daySeconds + 18 * 3600;
    const before = offsetAt(earliest);
    const after = offsetAt(latest);
    let split = latest;
    if (before !== after) {
      let low = earliest;
      while (split - low > 1) {
        const middle = Math.floor((low + split) / 2);
        if (offsetAt(middle) === before) low = middle;
        else split = middle;
      }
    }
    for (const [from, to, offset] of [
      [earliest, split, before],
      [split, latest, after]
    ]) {
      if (from >= to) continue;
      const seconds = nextTime(timing, from + offset - midnight);
      if (seconds === undefined) continue;
      const instant = midnight + seconds - offset;
      if (instant < to) return new Date(instant * 1000).toISOString();
    }
  }
  return null;
}
