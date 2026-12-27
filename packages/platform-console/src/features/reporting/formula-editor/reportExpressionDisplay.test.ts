import { describe, expect, it } from 'vitest';

import type { ReportCellAddressIndex } from './a1Projection';
import { parseReportExpressionText, reportExpressionDisplay } from './reportExpressionDisplay';

const index: ReportCellAddressIndex = {
  addressToCellKey: {
    B4: 'revenue',
    D4: 'profit'
  },
  cellKeyToAddress: {
    revenue: 'B4',
    profit: 'D4'
  }
};

describe('reportExpressionDisplay', () => {
  it('uses the same precedence and grouping for semantic and A1 expressions', () => {
    const parse = (text: string) => parseReportExpressionText(text, { addressIndex: index, datasetKeys: [], regionKeys: [] });
    const arithmetic = '-(B4+D4)>=B4*(D4/4)';
    expect(parse(arithmetic)).toEqual(parse('=' + arithmetic));
    expect(reportExpressionDisplay(parse(arithmetic), index).text).toBe('=' + arithmetic);
    const semantic = 'PARAM(rate)>=B4 AND D4<>1 OR B4%(2*3)=0';
    const expression = parse(semantic);
    expect(reportExpressionDisplay(expression, index).text).toBe(semantic);
    expect(parse(reportExpressionDisplay(expression, index).text)).toEqual(expression);
  });

  it('keeps A1-compatible formulas editable in the formula bar', () => {
    expect(reportExpressionDisplay({
      type: 'BINARY',
      operator: 'DIVIDE',
      left: { type: 'CELL_REF', cellKey: 'profit' },
      right: { type: 'CELL_REF', cellKey: 'revenue' }
    }, index)).toEqual({
      text: '=D4/B4',
      a1Formula: '=D4/B4',
      editableAsA1: true
    });
  });

  it('formats semantic expressions without unsupported error markers', () => {
    const display = reportExpressionDisplay({
      type: 'FUNCTION_CALL',
      functionKey: 'CONCAT',
      arguments: [
        { type: 'PARAM_REF', parameterKey: 'start_date' },
        aggregateDatasetAmount()
      ]
    }, index);

    expect(display).toEqual({
      text: 'CONCAT(PARAM(start_date), SUM(DATASET:sales.amount))',
      a1Formula: null,
      editableAsA1: false
    });
    expect(display.text).not.toContain('UNSUPPORTED');
  });

  it('formats backend aggregate expressions from their nested source expression', () => {
    expect(reportExpressionDisplay(aggregateDatasetAmount(), index).text).toBe('SUM(DATASET:sales.amount)');
  });

  it('parses edited semantic aggregate text back into an AST', () => {
    expect(parseReportExpressionText('SUM(DATASET:sales.cost)', {
      addressIndex: index,
      datasetKeys: ['sales'],
      regionKeys: []
    })).toEqual({
      type: 'AGGREGATE',
      operation: 'SUM',
      scope: 'DATASET',
      expression: {
        type: 'DATASET_FIELD_REF',
        datasetKey: 'sales',
        fieldKey: 'cost'
      }
    });
  });

  it('parses semantic lookups and keeps repeat-region row references distinct from datasets', () => {
    expect(parseReportExpressionText('LOOKUP(rates.product_code->rate, sales_region.product_code, 1)', {
      addressIndex: index,
      datasetKeys: ['rates'],
      regionKeys: ['sales_region']
    })).toEqual({
      type: 'LOOKUP',
      datasetKey: 'rates',
      keyField: 'product_code',
      valueField: 'rate',
      key: {
        type: 'ROW_FIELD_REF',
        regionKey: 'sales_region',
        fieldKey: 'product_code'
      },
      defaultValue: { type: 'LITERAL', value: { type: 'NUMBER', value: 1 } }
    });
  });
});

function aggregateDatasetAmount() {
  return {
    type: 'AGGREGATE' as const,
    operation: 'SUM' as const,
    scope: 'DATASET' as const,
    expression: {
      type: 'DATASET_FIELD_REF' as const,
      datasetKey: 'sales',
      fieldKey: 'amount'
    }
  };
}
