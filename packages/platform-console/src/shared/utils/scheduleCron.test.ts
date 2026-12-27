import { describe, expect, it } from 'vitest';
import { cronError, parseScheduleCron, scheduleCronRule } from './scheduleCron';

describe('Spring schedule expressions', () => {
  it.each([
    '0 30 9 * *', '0 30 9 * * * *', '60 0 9 * * *', '0 60 9 * * *', '0 0 24 * * *',
    '0 */0 * * * *', '0 0 9 32W * *', '0 0 9 L-0 * *', '0 0 9 * JUN-JAN *', '0 0 9 * * 1#0',
    '0 0 9 * * SAT-MON', '0 0 9 * * NEVER', '0 0 9 ? ? *', '@weekly2'
  ])('rejects %s in the schedule form', async cron => {
    await expect(scheduleCronRule.validator(null, cron)).rejects.toThrow(cronError);
  });

  it('allows the required field rule to handle an empty expression', async () => {
    await expect(scheduleCronRule.validator(null, ' ')).resolves.toBeUndefined();
  });

  it('supports named ranges, steps, lists and month-end weekdays', () => {
    const parsed = parseScheduleCron(' 0,30 5/20 9-17/4 ? JAN-MAR MON#2,FRIL ');
    expect(parsed).toMatchObject({ seconds: [0, 30], minutes: [5, 25, 45], hours: [9, 13, 17], months: [1, 2, 3] });
    expect(parsed?.matchesDay(11, 1, 31)).toBe(true);
    expect(parsed?.matchesDay(18, 1, 31)).toBe(false);
    expect(parsed?.matchesDay(29, 5, 31)).toBe(true);
    expect(parseScheduleCron('0 0 9 LW * ?')?.matchesDay(26, 5, 28)).toBe(true);
    expect(parseScheduleCron('0 0 9 LW * ?')?.matchesDay(29, 4, 29)).toBe(true);
  });

  it('starts wildcard steps on Monday and accepts both Sunday numbers', () => {
    const days = (field: string) => {
      const parsed = parseScheduleCron('0 0 9 * * ' + field);
      return [0, 1, 2, 3, 4, 5, 6].filter(day => parsed?.matchesDay(6 + day, day, 31));
    };
    expect(days('*/2')).toEqual([0, 1, 3, 5]);
    expect(days('0/2')).toEqual([0, 2, 4, 6]);
    expect(days('7/2')).toEqual([0]);
    expect(days('SUN-WED')).toEqual([0, 1, 2, 3]);
    expect(parseScheduleCron('@weekly')?.matchesDay(6, 0, 31)).toBe(true);
  });
});
