import { describe, expect, it } from 'vitest';

import { createReportParameterInputs, parseReportParameters, type ReportParameterDefinition } from './reportParameters';

const parameter = (valueType: ReportParameterDefinition['valueType'], required = true): ReportParameterDefinition => ({ parameterKey: 'value', valueType, required });

describe('report parameter parsing', () => {
  it.each([
    ['NUMBER', ''], ['NUMBER', '  '], ['NUMBER', 'NaN'], ['NUMBER', 'Infinity'], ['NUMBER', '0x10'],
    ['BOOLEAN', ''], ['BOOLEAN', 'yes'], ['DATE', '2026-02-30'], ['DATE', 'yesterday'],
    ['DATETIME', '2026-02-30T09:00'], ['DATETIME', '2026-09-05T25:00'], ['ERROR', 'broken']
  ] as const)('rejects invalid %s input %s', (type, value) => {
    expect(parseReportParameters([parameter(type)], { value })).toMatchObject({ successful: false, errors: { value: expect.any(String) } });
  });

  it.each([
    ['NUMBER', '9007199254740993.12', { type: 'NUMBER', value: '9007199254740993.12' }],
    ['NUMBER', '0', { type: 'NUMBER', value: 0 }], ['NUMBER', '-12.5', { type: 'NUMBER', value: -12.5 }],
    ['BOOLEAN', 'false', { type: 'BOOLEAN', value: false }], ['BOOLEAN', 'true', { type: 'BOOLEAN', value: true }],
    ['DATE', '2024-02-29', { type: 'DATE', value: '2024-02-29' }],
    ['DATETIME', '2026-09-05T09:30Z', { type: 'DATETIME', value: '2026-09-05T09:30:00.000Z' }],
    ['TEXT', 'hello', { type: 'TEXT', value: 'hello' }], ['TEXT', '  exact text  ', { type: 'TEXT', value: '  exact text  ' }], ['NULL', '', { type: 'NULL' }]
  ] as const)('preserves valid %s input %s', (type, value, scalar) => {
    expect(parseReportParameters([parameter(type)], { value })).toEqual({ successful: true, parameters: { value: scalar }, errors: {} });
  });

  it('applies defaults only to untouched inputs and lets an optional default be cleared', () => {
    const definition = { ...parameter('NUMBER', false), defaultValue: { type: 'NUMBER' as const, value: 3 } };
    expect(createReportParameterInputs([definition])).toEqual({ value: '3' });
    expect(parseReportParameters([definition], {})).toMatchObject({ parameters: { value: { type: 'NUMBER', value: 3 } } });
    expect(parseReportParameters([definition], { value: '' })).toMatchObject({ parameters: { value: { type: 'NULL' } } });
    expect(parseReportParameters([parameter('NUMBER', false)], {})).toMatchObject({ parameters: {} });
  });
});
