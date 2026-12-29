import { describe, expect, it } from 'vitest';

import type { TemplateTestVariableType } from './messageTemplateTestModel';
import { normalizeTemplateTestVariables } from './templateTestValues';

function normalized(type: TemplateTestVariableType, value: string) {
  return normalizeTemplateTestVariables([{ name: 'field', type, required: true }], { field: value }).field;
}

describe('template preview and test delivery variables', () => {
  it.each<[TemplateTestVariableType, string, string]>([
    ['LONG_ID', '+0009223372036854775807', '9223372036854775807'],
    ['LONG_ID', '-9223372036854775808', '-9223372036854775808'],
    ['LONG_ID', '-0', '0'],
    ['LONG_ID', '００１２３', '123'],
    ['DECIMAL', '١٢.٢٠٠', '12.200'],
    ['DECIMAL', '+001.23000e+1', '12.3000'],
    ['DECIMAL', '-0012.e-3', '-0.012'],
    ['DECIMAL', '-0.00', '0.00'],
    ['DECIMAL', '.01E+6', '10000'],
    ['DECIMAL', '9999999999999999999.200', '9999999999999999999.200'],
    ['BOOLEAN', 'FaLsE', 'false'],
    ['STRING', ' 01 ', ' 01 '],
    ['ENUM', 'PENDING', 'PENDING'],
    ['DATE', '2000-02-29', '2000-02-29'],
    ['DATE', '+002000-02-29', '2000-02-29'],
    ['DATE', '-0001-02-28', '-0001-02-28'],
    ['DATETIME', '+10000-02-29T08:00:00Z', '+10000-02-29T08:00Z'],
    ['DATETIME', '2028-02-29t00:00:00.000-00:00', '2028-02-29T00:00Z'],
    ['DATETIME', '2026-05-03T12:25:07.1234+08', '2026-05-03T12:25:07.123400+08:00'],
    ['DATETIME', '2026-05-03T12:25:00.000000001+05:30', '2026-05-03T12:25:00.000000001+05:30'],
    ['DATETIME', '2026-05-03T12:25-18:00', '2026-05-03T12:25-18:00']
  ])('renders %s value %s without losing precision or changing its zone', (type, input, output) => {
    expect(normalized(type, input)).toBe(output);
  });

  it.each<[TemplateTestVariableType, string]>([
    ['LONG_ID', '-9223372036854775809'], ['LONG_ID', '9223372036854775808'], ['LONG_ID', '0xFF'],
    ['LONG_ID', '1.0'], ['DECIMAL', 'Infinity'], ['DECIMAL', '1e9999999999'], ['DECIMAL', '1,234'],
    ['LONG_ID', '¹'], ['DATE', '-0000-01-01'], ['DATE', '+2026-01-01'],
    ['BOOLEAN', 'yes'], ['DATE', '1900-02-29'], ['DATE', '2026-04-31'],
    ['DATETIME', '2027-02-29T10:12:03Z'], ['DATETIME', '2026-01-02T10:00'],
    ['DATETIME', '2026-01-02T24:00:00Z'], ['DATETIME', '2026-01-02T11:00+18:01'],
    ['DATETIME', '2026-01-02T10:00:01.0000000001Z']
  ])('rejects invalid %s value %s', (type, input) => {
    expect(() => normalized(type, input)).toThrow(expect.objectContaining({
      code: 'NOTIFICATION_TEMPLATE_TEST_VARIABLE_TYPE_INVALID', variable: 'field'
    }));
  });

  it('checks unknown and missing variables and does not invent values for absent optional fields', () => {
    const fields = [{ name: 'name', type: 'STRING', required: true }, { name: 'id', type: 'LONG_ID', required: false }] as const;
    expect(() => normalizeTemplateTestVariables(fields, { other: 'x' })).toThrow(expect.objectContaining({
      code: 'NOTIFICATION_TEMPLATE_TEST_VARIABLE_UNKNOWN'
    }));
    expect(() => normalizeTemplateTestVariables(fields, { name: '   ' })).toThrow(expect.objectContaining({
      code: 'NOTIFICATION_TEMPLATE_VARIABLE_MISSING'
    }));
    expect(normalizeTemplateTestVariables(fields, { name: 'x' })).toEqual({ name: 'x' });
  });
});
