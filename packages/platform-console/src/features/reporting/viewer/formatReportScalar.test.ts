import { describe, expect, it } from 'vitest';
import { formatReportScalar } from './formatReportScalar';

describe('formatReportScalar', () => {
  it('formats decimal strings without losing precision and rounds ties to even', () => {
    expect(formatReportScalar({ type: 'NUMBER', value: '9007199254740993.125' }, { numberFormat: '#,##0.00' }).text).toBe('9,007,199,254,740,993.12');
    expect(formatReportScalar({ type: 'NUMBER', value: '1.135' }, { numberFormat: '0.00' }).text).toBe('1.14');
    expect(formatReportScalar({ type: 'NUMBER', value: '1.2345e3' }, { numberFormat: '0.00' }).text).toBe('1234.50');
  });
  it('uses accounting negative and zero sections after rounding', () => {
    const style = { numberFormat: '#,##0.00;[Red](#,##0.00);"—"' };
    expect(formatReportScalar({ type: 'NUMBER', value: '-1234.50' }, style)).toEqual({ text: '(1,234.50)', color: '#ff0000' });
    expect(formatReportScalar({ type: 'NUMBER', value: '-0.004' }, style)).toEqual({ text: '—' });
    expect(formatReportScalar({ type: 'NUMBER', value: '-0' }, { numberFormat: '0.00' }).text).toBe('0.00');
  });
  it('renders date-only values without timezone shifts and preserves legacy formats as raw text', () => {
    expect(formatReportScalar({ type: 'DATE', value: '2026-09-10' }, { dateFormat: 'yyyy-MM-dd' }).text).toBe('2026-09-10');
    expect(formatReportScalar({ type: 'NUMBER', value: '123.45' }, { numberFormat: 'unsupported' }).text).toBe('123.45');
    expect(formatReportScalar({ type: 'NULL' }, {}).text).toBe('');
  });
});
