import { describe, expect, it } from 'vitest';
import { compatibleDimensionOperators, metricEmptyValuePolicy, toDimensionDraftPayload } from './semanticFormModel';

describe('time dimension analysis timezone', () => {
  const values = { code: 'TIME', name: 'Time', datasetId: '1', sourceColumn: 'date', valueType: 'DATETIME' as const,
    semanticType: 'TIME' as const, timeGranularities: ['DAY' as const], filterOperators: ['EQ' as const] };
  it('always supplies the native temporal semantics for a category dimension', () => {
    expect(toDimensionDraftPayload({ ...values, valueType: 'STRING', semanticType: 'CATEGORY', timeGranularities: [] }).temporalSemantics).toBe('ISO_V1');
  });
  it('rejects a time dimension without an explicitly selected timezone', () => {
    expect(() => toDimensionDraftPayload(values)).toThrow('分析时区');
  });
  it('preserves timestamp timezone and rejects timezone on calendar dates', () => {
    expect(toDimensionDraftPayload({ ...values, analysisTimeZone: 'Europe/London' }).analysisTimeZone).toBe('Europe/London');
    expect(() => toDimensionDraftPayload({ ...values, valueType: 'DATE', analysisTimeZone: 'UTC' })).toThrow('不支持分析时区');
  });
});


describe('native semantic compatibility', () => {
  it.each(['AVG', 'MIN', 'MAX'] as const)('%s uses NULL empty values', aggregation => {
    expect(metricEmptyValuePolicy(aggregation)).toBe('NULL');
  });
  it.each(['SUM', 'COUNT', 'COUNT_ROWS', 'COUNT_DISTINCT'] as const)('%s uses ZERO empty values', aggregation => {
    expect(metricEmptyValuePolicy(aggregation)).toBe('ZERO');
  });
  it('preserves ordered filters until the user selects a simple scalar type', () => {
    expect(compatibleDimensionOperators('DECIMAL', ['GTE', 'BETWEEN', 'IS_NULL'])).toEqual(['GTE', 'BETWEEN', 'IS_NULL']);
    expect(compatibleDimensionOperators('STRING', ['GTE', 'BETWEEN', 'IS_NULL'])).toEqual(['IS_NULL']);
    expect(compatibleDimensionOperators('BOOLEAN', ['GTE'])).toEqual(['EQ', 'IN']);
  });
});
