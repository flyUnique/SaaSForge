import { describe, expect, it } from 'vitest';

import { formatTriggerTime, parseTiming, timingCron, timingSummary } from './reportScheduleTimingModel';

describe('schedule timing', () => {
  it.each([
    ['0 0 9 * * *', 'daily', '每天 09:00'],
    ['0 5 0 * * MON-FRI', 'weekdays', '周一至周五 00:05'],
    ['0 30 23 * * SUN', 'weekly', '每周日 23:30'],
    ['0 59 16 31 * *', 'monthly', '每月 31 日 16:59']
  ])('round trips %s across compact and advanced editing', (expression, frequency, label) => {
    const timing = parseTiming(expression);
    expect(timing.frequency).toBe(frequency);
    expect(timingCron(timing)).toBe(expression);
    expect(timingSummary(expression)).toBe(label);
  });

  it.each(['0 0 9 * * 1,4', '30 0 9 * * *', '0 5 24 * * *', '0 60 1 * * SUN', '0 0 15 L * ?', '@monthly'])(
    'keeps a custom expression intact instead of applying a lossy preset to %s', expression => {
      expect(parseTiming(expression).frequency).toBe('custom');
      expect(timingSummary(expression)).toBe(expression);
    });

  it('shows the trigger in its schedule zone even across a calendar boundary', () => {
    expect(formatTriggerTime('2026-10-31T22:10:22Z', 'Asia/Shanghai')).toBe('2026-11-01 06:10:22');
    expect(formatTriggerTime('2026-10-31T22:10:22Z', 'UTC+08:00')).toBe('2026-11-01 06:10:22');
    expect(formatTriggerTime('2026-11-01T01:30:00Z', '-03:30')).toBe('2026-10-31 22:00:00');
    expect(formatTriggerTime(null, 'UTC')).toBe('—');
  });
});
