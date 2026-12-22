import { describe, expect, it } from 'vitest';

import type { ReportDefinitionPayload } from '../../../entities/reporting/definitionTypes';
import type { ReportExpression } from '../../../entities/reporting/formulaTypes';
import type { ReportCatalogDataset } from '../../../shared/api/reportingApi';
import { inferPastedFormulaTypes, inferReportExpressionValueType } from './reportFormulaValueType';

const definition = {
  schemaVersion: 1,
  title: '科目分析',
  parameters: [],
  datasets: [{ datasetKey: 'account_facts', datasetVersionId: '9007199254740993', parameterBindings: {}, selectedFields: [], orderBy: [], uniqueLookupFields: [], maximumRows: 100 }],
  workbook: { sheets: [{
    sheetKey: 'details',
    title: '明细',
    cells: [],
    mergedRanges: [],
    repeatRegions: [{ regionKey: 'accounts', datasetKey: 'account_facts', rowAlias: 'row', itemBand: { startRowIndex: 4, endRowIndex: 4 }, maximumRows: 100, overflowPolicy: 'SHIFT_DOWN' }]
  }] },
  resultSlots: [],
  presentation: { viewType: 'WORKBOOK', rendererKey: null, rendererContractVersion: null, rendererConfig: null },
  zoneId: 'Asia/Shanghai',
  locale: 'zh-CN'
} satisfies ReportDefinitionPayload;

const catalog = [{
  datasetVersionId: '9007199254740993',
  outputFields: [{ fieldKey: 'account_code', valueType: 'TEXT' }, { fieldKey: 'period_debit', valueType: 'NUMBER' }]
}] as ReportCatalogDataset[];

describe('inferReportExpressionValueType', () => {
  it('uses the exact pinned dataset version for row and aggregate formulas', () => {
    expect(inferReportExpressionValueType(
      { type: 'ROW_FIELD_REF', regionKey: 'accounts', fieldKey: 'account_code' }, definition, catalog, 'details', 4
    )).toBe('TEXT');
    expect(inferReportExpressionValueType(
      { type: 'AGGREGATE', operation: 'SUM', scope: 'DATASET', expression: {
        type: 'DATASET_FIELD_REF', datasetKey: 'account_facts', fieldKey: 'period_debit'
      } }, definition, catalog, 'details', 4
    )).toBe('NUMBER');
  });

  it('does not guess a type from a different published dataset version', () => {
    expect(inferReportExpressionValueType(
      { type: 'DATASET_FIELD_REF', datasetKey: 'account_facts', fieldKey: 'period_debit' },
      definition, [{ ...catalog[0], datasetVersionId: '9007199254740994' }], 'details', 4
    )).toBeUndefined();
  });
});

describe('inferPastedFormulaTypes', () => {
  it('handles long forward references without recursion and leaves cycles to server validation', () => {
    const formulas = new Map<string, ReportExpression>();
    for (let row = 1; row <= 10000; row += 1) {
      formulas.set('A' + row, { type: 'CELL_REF', cellKey: 'A' + (row + 1) });
    }
    formulas.set('B1', { type: 'CELL_REF', cellKey: 'B2' });
    formulas.set('B2', { type: 'CELL_REF', cellKey: 'B1' });
    const result = inferPastedFormulaTypes(formulas, key => key === 'A10001' ? 'NUMBER' : 'TEXT');
    expect(result.get('A1')).toBe('NUMBER');
    expect(result.size).toBe(10000);
  });

  it('propagates built-in and argument-dependent types without guessing custom functions', () => {
    const cell = (cellKey: string): ReportExpression => ({ type: 'CELL_REF', cellKey });
    const call = (functionKey: string, ...args: ReportExpression[]): ReportExpression =>
      ({ type: 'FUNCTION_CALL', functionKey, arguments: args });
    const result = inferPastedFormulaTypes(new Map([
      ['A1', call('IF', cell('A2'), cell('A3'), cell('A3'))],
      ['A2', call('IS_NULL', cell('A4'))],
      ['A3', call('COALESCE', cell('A4'), cell('A5'))],
      ['A5', call('DATE', cell('A6'))],
      ['A7', call('CUSTOM', cell('A1'))]
    ]), key => key === 'A4' ? 'NULL' : 'DATETIME');
    expect(result.get('A1')).toBe('DATE');
    expect(result.get('A2')).toBe('BOOLEAN');
    expect(result.has('A7')).toBe(false);
  });
});
