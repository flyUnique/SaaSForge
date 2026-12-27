import { describe, expect, it } from 'vitest';
import { scheduleTimeZone } from './scheduleTimeZone';

describe('schedule time zones', () => {
  it.each(['Asia/Shanghai', 'America/New_York', 'Europe/London', 'UTC'])('keeps %s as a named zone', zone => {
    expect(scheduleTimeZone(' ' + zone + ' ')).toEqual({ timeZone: zone, offsetSeconds: 0 });
  });

  it.each([
    ['UTC+08:00', 28800], ['GMT-3', -10800], ['+0545', 20700], ['-01:30:45', -5445],
    ['+18:00', 64800], ['UT', 0], ['Z', 0]
  ] as const)('resolves the fixed offset %s', (zone, offsetSeconds) => {
    expect(scheduleTimeZone(zone)).toEqual({ timeZone: 'UTC', offsetSeconds });
  });

  it.each(['', ' ', 'Asia/NoSuchZone', 'asia/shanghai', 'UTC+18:01', 'GMT-19', '+03:60', '-01:20:60', '+8:30', 'UTC+8:0030'])
    ('rejects invalid zone %s', zone => {
      expect(scheduleTimeZone(zone)).toBeUndefined();
    });
});
