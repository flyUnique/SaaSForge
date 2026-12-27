// Spring uses six fields and accepts both 0 and 7 for Sunday.
const macros = new Map([
  ['@yearly', '0 0 0 1 1 *'], ['@annually', '0 0 0 1 1 *'],
  ['@monthly', '0 0 0 1 * *'], ['@weekly', '0 0 0 * * 0'],
  ['@daily', '0 0 0 * * *'], ['@midnight', '0 0 0 * * *'], ['@hourly', '0 0 * * * *']
]);

const months = 'JAN FEB MAR APR MAY JUN JUL AUG SEP OCT NOV DEC'.split(' ');
const weekdays = 'MON TUE WED THU FRI SAT SUN'.split(' ');

export const cronError = '请填写有效的六段 Cron 表达式';

function ordinal(text: string, labels: string[]) {
  const index = labels.indexOf(text.toUpperCase());
  return index < 0 ? text : String(index + 1);
}

function numbers(field: string, min: number, max: number, labels: string[] = []) {
  const values = new Set<number>();
  for (const part of field.split(',')) {
    const match = /^(\*|\d+|[a-z]{3})(?:-(\d+|[a-z]{3}))?(?:\/(\d+))?$/i.exec(part);
    if (!match || (match[1] === '*' && match[2])) return;
    const step = Number(match[3] ?? 1);
    // The weekday wildcard starts at Monday. An explicit 0 still means Sunday.
    const lower = labels === weekdays ? 1 : min;
    let start = match[1] === '*' ? lower : Number(ordinal(match[1], labels));
    if (labels === weekdays && start === 7 && match[2]) start = 0;
    const end = match[2] ? Number(ordinal(match[2], labels)) : match[1] === '*' || match[3] ? max : start;
    if (!(min <= start && start <= end && end <= max && step >= 1 && step <= 2147483647)) return;
    for (let n = start; n <= end; n += step) values.add(labels === weekdays ? n % 7 : n);
  }
  return Array.from(values).sort((a, b) => a - b);
}

type DayMatch = (day: number, weekday: number, last: number) => boolean;

function weekdayNear(day: number, weekday: number) {
  if (weekday === 6) return day === 1 ? 3 : day - 1;
  return weekday === 0 ? day + 1 : day;
}

function dayRule(field: string, byWeekday: boolean): DayMatch | undefined {
  const rules: DayMatch[] = [];
  for (const part of (field === '?' ? '*' : field).toUpperCase().split(',')) {
    if (!byWeekday && part === 'LW') {
      rules.push((day, weekday, last) => {
        const monthEnd = (weekday + last - day) % 7;
        return day === last - (monthEnd === 0 ? 2 : monthEnd === 6 ? 1 : 0);
      });
    } else if (!byWeekday && /^L(?:-\d+)?$/.test(part)) {
      const offset = part === 'L' ? 0 : Number(part.slice(2));
      if ((part !== 'L' && offset === 0) || offset > 2147483647) return;
      rules.push((day, _weekday, last) => day === last - offset);
    } else if (!byWeekday && /^\d+W$/.test(part)) {
      const target = Number(part.slice(0, -1));
      if (target < 1 || target > 31) return;
      rules.push((day, weekday, last) => target <= last && day === weekdayNear(target, (weekday + target - day + 35) % 7));
    } else if (byWeekday && (part.endsWith('L') || part.includes('#'))) {
      const match = /^(\d+|[A-Z]{3})(?:L|#(\d+))$/.exec(part);
      if (!match) return;
      const [, name, index] = match;
      const target = Number(ordinal(name, weekdays));
      if (!(target >= 0 && target <= 7) || (index && (+index < 1 || +index > 2147483647))) return;
      rules.push((day, weekday, last) => weekday === target % 7 && (index ? Math.ceil(day / 7) === +index : day + 7 > last));
    } else {
      const values = byWeekday ? numbers(part, 0, 7, weekdays) : numbers(part, 1, 31);
      if (!values) return;
      rules.push((day, weekday) => values.includes(byWeekday ? weekday : day));
    }
  }
  return (day, weekday, last) => rules.some(matches => matches(day, weekday, last));
}

export function parseScheduleCron(value: string) {
  const text = value.trim();
  const fields = (macros.get(text.toLowerCase()) ?? text).split(/\s+/);
  if (fields.length !== 6) return;
  const seconds = numbers(fields[0], 0, 59);
  const minutes = numbers(fields[1], 0, 59);
  const hours = numbers(fields[2], 0, 23);
  const monthDay = dayRule(fields[3], false);
  const monthNumbers = numbers(fields[4], 1, 12, months);
  const weekDay = dayRule(fields[5], true);
  if (!seconds || !minutes || !hours || !monthDay || !monthNumbers || !weekDay) return;
  return {
    seconds, minutes, hours, months: monthNumbers,
    monthEndOffset: /^L-\d+$/i.test(fields[3]) && fields[4] === '*' && ['*', '?'].includes(fields[5])
      ? Number(fields[3].slice(2)) : undefined,
    matchesDay: (day: number, weekday: number, last: number) => monthDay(day, weekday, last) && weekDay(day, weekday, last)
  };
}

export const scheduleCronRule = {
  validator: async (_: unknown, value?: string) => {
    if (value?.trim() && !parseScheduleCron(value)) throw new Error(cronError);
  }
};
