import { describe, expect, it } from 'vitest';
import { formatIsoDuration, parseIsoDurationNanoseconds } from './isoDuration';

describe('Java ISO duration boundaries and display', () => {
  it.each([
    ['P90D', '90 天'], ['PT24H', '1 天'], ['PT1H30M', '1 小时 30 分钟'],
    ['P1DT2H3M4.123456789S', '1 天 2 小时 3 分钟 4.123456789 秒'],
    ['PT0S', '0 秒'], ['PT0.000000001S', '0.000000001 秒'],
    ['PT-0.5S', '-0.5 秒'], ['-P1DT2H', '-1 天 2 小时'], ['PT1H-30M', '30 分钟'],
    ['pt1,5s', '1.5 秒']
  ])('formats %s without losing precision', (input, expected) => { expect(formatIsoDuration(input)).toBe(expected); });
  it.each(['PT', 'P', 'P1DT', 'P1M', 'P1W', 'PT1.5H', 'PT1.1234567890S', 'PT1Sgarbage', ' P1D ', '', null, 'PT9223372036854775808S', '-PT9223372036854775808.1S'])('does not turn invalid %s into zero', input => {
    expect(parseIsoDurationNanoseconds(input)).toBeUndefined(); expect(formatIsoDuration(input)).toBe('—');
  });
  it('preserves the maximum Java Duration fraction and rejects overflow', () => {
    expect(parseIsoDurationNanoseconds('PT9223372036854775807.999999999S')).toBe(9223372036854775807999999999n);
    expect(parseIsoDurationNanoseconds('PT-9223372036854775808S')).toBe(-9223372036854775808000000000n);
    expect(parseIsoDurationNanoseconds('P106751991167300DT15H30M7S')).toBe(9223372036854775807000000000n);
    expect(parseIsoDurationNanoseconds('P106751991167300DT15H30M8S')).toBeUndefined();
  });
});
