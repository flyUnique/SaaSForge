import { describe, expect, it } from 'vitest';

import type { ReportDefinitionPayload, ReportWorkbookDocument } from '../../../entities/reporting/definitionTypes';
import {
  createRepeatRegion,
  findRegionCell,
  setItemBandCellExpression,
  setRepeatRegionSort,
  setRepeatRegionGroup
} from './repeatRegionModel';

describe('repeatRegionModel', () => {
  it('changes only the primary sort and promotes the next field when cleared', () => {
    const workbook = createRepeatRegion(emptyWorkbook(), regionAt('lines', 3, 0, 1));
    const definition: ReportDefinitionPayload = {
      schemaVersion: 1, title: '销售汇总', zoneId: 'Asia/Shanghai', locale: 'zh-CN', workbook, parameters: [], resultSlots: [],
      presentation: { viewType: 'WORKBOOK', rendererKey: null, rendererContractVersion: null, rendererConfig: null },
      datasets: [{
        datasetKey: 'sales', datasetVersionId: '101', selectedFields: ['region', 'quantity'], parameterBindings: {},
        uniqueLookupFields: ['quantity'], maximumRows: 500,
        orderBy: [{ fieldKey: 'region', direction: 'ASC' }, { fieldKey: 'quantity', direction: 'DESC' }]
      }]
    };
    const update = (fieldKey: string | null) =>
      setRepeatRegionSort(definition, 'sheet_1', 'lines', fieldKey ? { fieldKey, direction: 'DESC' } : null).datasets[0].orderBy;
    expect(update('region')).toEqual([{ fieldKey: 'region', direction: 'DESC' }, { fieldKey: 'quantity', direction: 'DESC' }]);
    expect(update('quantity')).toEqual([{ fieldKey: 'quantity', direction: 'DESC' }]);
    expect(update(null)).toEqual([{ fieldKey: 'quantity', direction: 'DESC' }]);
    expect(definition.datasets[0].orderBy[0].direction).toBe('ASC');
  });

  it('drops the previous grouping expression together with its field', () => {
    const workbook = createRepeatRegion(emptyWorkbook(), regionAt('lines', 3, 0, 1));
    const region = workbook.sheets[0].repeatRegions[0];
    region.groupByField = 'region';
    region.groupByExpression = { type: 'ROW_FIELD_REF', regionKey: 'lines', fieldKey: 'region' };
    expect(setRepeatRegionGroup(workbook, 'sheet_1', 'lines', null).sheets[0].repeatRegions[0].groupByExpression).toBeNull();
    expect(region.groupByExpression).toBeDefined();
  });

  it('creates a non-overlapping repeat region with stable bands', () => {
    const workbook = createRepeatRegion(emptyWorkbook(), {
      sheetKey: 'sheet_1',
      regionKey: 'sales_lines',
      datasetKey: 'sales',
      anchor: { rowIndex: 5, columnIndex: 0 },
      width: 6,
      itemBandRowCount: 1,
      rowAlias: 'row'
    });

    const region = workbook.sheets[0].repeatRegions.find((item) => item.regionKey === 'sales_lines');
    expect(region?.itemBand).toEqual({ startRowIndex: 5, endRowIndex: 5 });
    expect(region?.layout).toEqual({ startColumnIndex: 0, endColumnIndex: 5 });
    expect(region?.overflowPolicy).toBe('SHIFT_DOWN');
  });

  it('rejects overlapping repeat regions on the same sheet', () => {
    const first = createRepeatRegion(emptyWorkbook(), regionAt('sales_lines', 5, 0, 6));

    expect(() => createRepeatRegion(first, regionAt('refund_lines', 5, 3, 4)))
      .toThrow('REPORT_REPEAT_REGION_OVERLAP');
  });

  it('rejects side-by-side repeat regions that claim the same row band', () => {
    const first = createRepeatRegion(emptyWorkbook(), regionAt('sales_lines', 5, 0, 2));

    expect(() => createRepeatRegion(first, regionAt('refund_lines', 5, 4, 2)))
      .toThrow('REPORT_REPEAT_REGION_OVERLAP');
  });

  it('keeps persisted footprints while enforcing full-row ownership', () => {
    const workbook = workbookWithOrdinaryTemplateCells();

    expect(() => createRepeatRegion(workbook, regionAt('refund_lines', 5, 2, 2)))
      .toThrow('REPORT_REPEAT_REGION_OVERLAP');
    expect(() => createRepeatRegion(workbook, regionAt('refund_lines', 5, 4, 1)))
      .toThrow('REPORT_REPEAT_REGION_OVERLAP');
    expect(() => createRepeatRegion(workbook, regionAt('refund_lines', 6, 4, 1)))
      .not.toThrow();
  });

  it('rejects a merge rectangle that encloses a repeat region', () => {
    const workbook = emptyWorkbook();
    workbook.sheets[0].cells.push(cell('merge_start', 4, 0), cell('merge_end', 6, 3));
    workbook.sheets[0].mergedRanges.push({ startCellKey: 'merge_start', endCellKey: 'merge_end' });

    expect(() => createRepeatRegion(workbook, regionAt('sales_lines', 5, 1, 2)))
      .toThrow('REPORT_REPEAT_REGION_CROSS_BOUNDARY_MERGE');
  });

  it('keeps formulas scoped to row fields inside an item band', () => {
    const updated = setItemBandCellExpression(regionWorkbook(), 'sheet_1', 'sales_lines', 'line_amount', {
      type: 'BINARY',
      operator: 'MULTIPLY',
      left: { type: 'ROW_FIELD_REF', regionKey: 'sales_lines', fieldKey: 'quantity' },
      right: { type: 'ROW_FIELD_REF', regionKey: 'sales_lines', fieldKey: 'unitPrice' }
    });

    expect(findRegionCell(updated, 'sheet_1', 'sales_lines', 'line_amount')?.expression).toMatchObject({
      type: 'BINARY'
    });
    expect(findRegionCell(updated, 'sheet_1', 'sales_lines', 'line_amount')?.kind).toBe('FORMULA');
  });

  it('rejects row field references without an explicit region key', () => {
    expect(() => setItemBandCellExpression(regionWorkbook(), 'sheet_1', 'sales_lines', 'line_amount', {
      type: 'ROW_FIELD_REF', fieldKey: 'amount'
    } as unknown as import('../../../entities/reporting/formulaTypes').ReportExpression)).toThrow('REPORT_REPEAT_REGION_INVALID_ROW_SCOPE');
  });

  it('rejects foreign row field references nested inside aggregate expressions', () => {
    expect(() => setItemBandCellExpression(regionWorkbook(), 'sheet_1', 'sales_lines', 'line_amount', {
      type: 'AGGREGATE',
      operation: 'SUM',
      scope: 'CURRENT_REGION',
      expression: { type: 'ROW_FIELD_REF', regionKey: 'refund_lines', fieldKey: 'amount' }
    })).toThrow('REPORT_REPEAT_REGION_INVALID_ROW_SCOPE');
  });
});

function emptyWorkbook(): ReportWorkbookDocument {
  return {
    sheets: [{ sheetKey: 'sheet_1', title: 'Sheet 1', cells: [], mergedRanges: [], repeatRegions: [] }]
  };
}

function regionAt(regionKey: string, rowIndex: number, columnIndex: number, width: number) {
  return {
    sheetKey: 'sheet_1',
    regionKey,
    datasetKey: 'sales',
    anchor: { rowIndex, columnIndex },
    width,
    itemBandRowCount: 1,
    rowAlias: 'row'
  };
}

function regionWorkbook(): ReportWorkbookDocument {
  return {
    sheets: [{
      sheetKey: 'sheet_1',
      title: 'Sheet 1',
      cells: [{
        cellKey: 'line_amount',
        position: { sheetKey: 'sheet_1', rowIndex: 5, columnIndex: 0 },
        kind: 'FORMULA',
        valueType: 'NUMBER',
        style: defaultStyle()
      }],
      mergedRanges: [],
      repeatRegions: [{
        regionKey: 'sales_lines',
        datasetKey: 'sales',
        rowAlias: 'row',
        itemBand: { startRowIndex: 5, endRowIndex: 5 },
        maximumRows: 100,
        overflowPolicy: 'SHIFT_DOWN'
      }]
    }]
  };
}

function workbookWithOrdinaryTemplateCells(): ReportWorkbookDocument {
  return {
    sheets: [{
      sheetKey: 'sheet_1',
      title: 'Sheet 1',
      cells: [
        cell('line_label', 5, 0),
        valueCell('line_value', 5, 1),
        cell('line_formula', 5, 2, { type: 'LITERAL', value: { type: 'NUMBER', value: 1 } }),
        cell('unrelated_label', 5, 4)
      ],
      mergedRanges: [],
      repeatRegions: [{
        regionKey: 'sales_lines', datasetKey: 'sales', rowAlias: 'row',
        itemBand: { startRowIndex: 5, endRowIndex: 5 },
        layout: { startColumnIndex: 0, endColumnIndex: 2 },
        maximumRows: 100, overflowPolicy: 'SHIFT_DOWN'
      }]
    }]
  };
}

function valueCell(cellKey: string, rowIndex: number, columnIndex: number) {
  return {
    cellKey,
    position: { sheetKey: 'sheet_1', rowIndex, columnIndex },
    kind: 'VALUE' as const,
    valueType: 'NUMBER' as const,
    literal: { type: 'NUMBER' as const, value: 1 },
    style: defaultStyle()
  };
}

function cell(cellKey: string, rowIndex: number, columnIndex: number, expression?: import('../../../entities/reporting/formulaTypes').ReportExpression) {
  return {
    cellKey,
    position: { sheetKey: 'sheet_1', rowIndex, columnIndex },
    kind: expression === undefined ? 'LABEL' as const : 'FORMULA' as const,
    valueType: expression === undefined ? 'TEXT' as const : 'NUMBER' as const,
    expression,
    style: defaultStyle()
  };
}

function defaultStyle() {
  return {
    bold: false,
    italic: false,
    horizontalAlignment: 'LEFT' as const,
    verticalAlignment: 'TOP' as const,
    border: 'NONE' as const,
    fill: 'NONE' as const,
    visible: true
  };
}
