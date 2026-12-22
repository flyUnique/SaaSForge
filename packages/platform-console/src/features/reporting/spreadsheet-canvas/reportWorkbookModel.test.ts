import { describe, expect, it } from 'vitest';

import type { ReportCellDefinition, ReportWorkbookDocument } from '../../../entities/reporting/definitionTypes';
import { applyReportCanvasCommand, applyStyleToRange } from './reportWorkbookModel';

const defaultStyle = {
  bold: false,
  italic: false,
  horizontalAlignment: 'LEFT' as const,
  verticalAlignment: 'TOP' as const,
  border: 'NONE' as const,
  fill: 'NONE' as const,
  visible: true
};

function workbookWithCells(cells: Array<Partial<ReportCellDefinition> & Pick<ReportCellDefinition, 'cellKey' | 'kind' | 'position'>>): ReportWorkbookDocument {
  return {
    sheets: [{
      sheetKey: 'sheet_1',
      title: 'Sheet 1',
      cells: cells.map((cell) => ({
        valueType: 'NUMBER',
        style: defaultStyle,
        ...cell
      })),
      mergedRanges: [],
      repeatRegions: []
    }]
  };
}

function findCell(document: ReportWorkbookDocument, cellKey: string) {
  return document.sheets.flatMap((sheet) => sheet.cells).find((cell) => cell.cellKey === cellKey);
}

function allCellKeys(document: ReportWorkbookDocument): string[] {
  return document.sheets.flatMap((sheet) => sheet.cells.map((cell) => cell.cellKey));
}

function sourceWorkbook(): ReportWorkbookDocument {
  return workbookWithCells([
    {
      cellKey: 'revenue',
      position: { sheetKey: 'sheet_1', rowIndex: 1, columnIndex: 1 },
      kind: 'VALUE'
    },
    {
      cellKey: 'revenue_rate',
      position: { sheetKey: 'sheet_1', rowIndex: 1, columnIndex: 2 },
      kind: 'FORMULA',
      expression: {
        type: 'BINARY',
        operator: 'DIVIDE',
        left: { type: 'CELL_REF', cellKey: 'revenue' },
        right: { type: 'LITERAL', value: { type: 'NUMBER', value: 100 } }
      }
    }
  ]);
}

describe('reportWorkbookModel', () => {
  it('formats a reverse sparse range at once, preserves formulas and allocates keys across sheets', () => {
    const workbook = sourceWorkbook();
    workbook.sheets.push({
      sheetKey: 'sheet_2', title: 'Sheet 2', mergedRanges: [], repeatRegions: [],
      cells: [{
        cellKey: 'cell_r1_c1', kind: 'VALUE', valueType: 'NUMBER', style: defaultStyle,
        position: { sheetKey: 'sheet_2', rowIndex: 0, columnIndex: 0 }
      }]
    });
    const result = applyStyleToRange(workbook, 'sheet_1', {
      startRowIndex: 99, endRowIndex: 0, startColumnIndex: 25, endColumnIndex: 0
    }, { bold: true });
    expect(result.sheets[0].cells).toHaveLength(2600);
    expect(new Set(allCellKeys(result)).size).toBe(2601);
    expect(findCell(result, 'cell_r1_c1_2')?.style.bold).toBe(true);
    expect(findCell(result, 'revenue_rate')?.expression).toEqual(findCell(workbook, 'revenue_rate')?.expression);
    expect(findCell(result, 'cell_r1_c1')?.style.bold).toBe(false);
    expect(workbook.sheets[0].cells).toHaveLength(2);
    expect(findCell(workbook, 'revenue_rate')?.style.bold).toBe(false);
  });

  it('honors ordered value and formula changes to the same newly pasted target without duplicate cells', () => {
    const updated = applyReportCanvasCommand(workbookWithCells([]), {
      type: 'BATCH_CELL_EDITS',
      sheetKey: 'sheet_1',
      edits: [
        { type: 'SET_CELL_VALUE', sheetKey: 'sheet_1', position: { rowIndex: 0, columnIndex: 0 }, value: { type: 'NUMBER', value: 1 } },
        { type: 'SET_CELL_VALUE', sheetKey: 'sheet_1', position: { rowIndex: 0, columnIndex: 0 }, value: { type: 'NUMBER', value: 2 } },
        { type: 'SET_CELL_EXPRESSION', sheetKey: 'sheet_1', cellKey: 'cell_r1_c1', expression: { type: 'LITERAL', value: { type: 'NUMBER', value: 3 } } }
      ]
    });
    expect(updated.sheets[0].cells).toHaveLength(1);
    expect(findCell(updated, 'cell_r1_c1')).toMatchObject({ kind: 'FORMULA', expression: { value: { value: 3 } } });
    expect(findCell(updated, 'cell_r1_c1')).not.toHaveProperty('literal');
  });

  it('persists all cells from a pasted table in one workbook change', () => {
    const updated = applyReportCanvasCommand(workbookWithCells([]), {
      type: 'BATCH_CELL_EDITS',
      sheetKey: 'sheet_1',
      edits: [
        { type: 'SET_CELL_VALUE', sheetKey: 'sheet_1', position: { rowIndex: 3, columnIndex: 0 }, value: { type: 'TEXT', value: '科目编码' } },
        { type: 'SET_CELL_VALUE', sheetKey: 'sheet_1', position: { rowIndex: 3, columnIndex: 1 }, value: { type: 'TEXT', value: '科目名称' } }
      ]
    });

    expect(updated.sheets[0].cells).toEqual(expect.arrayContaining([
      expect.objectContaining({ position: { sheetKey: 'sheet_1', rowIndex: 3, columnIndex: 0 }, literal: { type: 'TEXT', value: '科目编码' } }),
      expect.objectContaining({ position: { sheetKey: 'sheet_1', rowIndex: 3, columnIndex: 1 }, literal: { type: 'TEXT', value: '科目名称' } })
    ]));
  });

  it('turns an ordinary value cell into a formula cell when an expression is committed', () => {
    const document = workbookWithCells([{
      cellKey: 'profit_rate',
      position: { sheetKey: 'sheet_1', rowIndex: 3, columnIndex: 4 },
      kind: 'VALUE',
      literal: { type: 'NUMBER', value: 0 }
    }]);

    const updated = applyReportCanvasCommand(document, {
      type: 'SET_CELL_EXPRESSION',
      sheetKey: 'sheet_1',
      cellKey: 'profit_rate',
      expression: { type: 'LITERAL', value: { type: 'NUMBER', value: 0.25 } }
    });

    expect(findCell(updated, 'profit_rate')).toMatchObject({
      kind: 'FORMULA',
      position: { sheetKey: 'sheet_1' },
      expression: { type: 'LITERAL', value: { type: 'NUMBER', value: 0.25 } }
    });
    expect(findCell(updated, 'profit_rate')).not.toHaveProperty('literal');
  });

  it('uses the proven expression result type when a placeholder becomes a formula', () => {
    const document = workbookWithCells([{
      cellKey: 'amount',
      position: { sheetKey: 'sheet_1', rowIndex: 4, columnIndex: 2 },
      kind: 'PLACEHOLDER',
      valueType: 'NULL'
    }]);

    const updated = applyReportCanvasCommand(document, {
      type: 'SET_CELL_EXPRESSION', sheetKey: 'sheet_1', cellKey: 'amount',
      expression: { type: 'DATASET_FIELD_REF', datasetKey: 'account_facts', fieldKey: 'period_debit' },
      valueType: 'NUMBER'
    });

    expect(findCell(updated, 'amount')).toMatchObject({ kind: 'FORMULA', valueType: 'NUMBER' });
  });

  it('moves a cell without changing formula cellKey references', () => {
    const document = workbookWithCells([
      { cellKey: 'revenue', position: { sheetKey: 'sheet_1', rowIndex: 3, columnIndex: 1 }, kind: 'VALUE' },
      {
        cellKey: 'profit_rate',
        position: { sheetKey: 'sheet_1', rowIndex: 3, columnIndex: 3 },
        kind: 'FORMULA',
        expression: {
          type: 'BINARY',
          operator: 'DIVIDE',
          left: { type: 'CELL_REF', cellKey: 'profit' },
          right: { type: 'CELL_REF', cellKey: 'revenue' }
        }
      }
    ]);

    const moved = applyReportCanvasCommand(document, {
      type: 'MOVE_CELL',
      sheetKey: 'sheet_1',
      cellKey: 'revenue',
      to: { sheetKey: 'sheet_1', rowIndex: 7, columnIndex: 5 }
    });

    expect(findCell(moved, 'revenue')?.position).toEqual({ sheetKey: 'sheet_1', rowIndex: 7, columnIndex: 5 });
    expect(findCell(moved, 'profit_rate')?.expression).toEqual(findCell(document, 'profit_rate')?.expression);
    expect(findCell(moved, 'profit_rate')?.expression).not.toBe(findCell(document, 'profit_rate')?.expression);
  });

  it('records a column width as presentation data without changing cell semantics', () => {
    const document = sourceWorkbook();

    const resized = applyReportCanvasCommand(document, {
      type: 'RESIZE_COLUMN',
      sheetKey: 'sheet_1',
      columnIndex: 2,
      width: 180
    });

    expect(resized.sheets[0]).toMatchObject({ columnWidths: { 2: 180 } });
    expect(document.sheets[0]).not.toHaveProperty('columnWidths');
    expect(findCell(resized, 'revenue_rate')?.expression).toEqual(findCell(document, 'revenue_rate')?.expression);
  });

  it('records a row height as presentation data without changing cell semantics', () => {
    const document = sourceWorkbook();

    const resized = applyReportCanvasCommand(document, {
      type: 'RESIZE_ROW',
      sheetKey: 'sheet_1',
      rowIndex: 1,
      height: 36
    });

    expect(resized.sheets[0]).toMatchObject({ rowHeights: { 1: 36 } });
    expect(document.sheets[0]).not.toHaveProperty('rowHeights');
    expect(findCell(resized, 'revenue_rate')?.expression).toEqual(findCell(document, 'revenue_rate')?.expression);
  });

  it('preserves sheet freeze presentation settings when applying a canvas command', () => {
    const document = sourceWorkbook();
    document.sheets[0].freeze = { startRow: 1, startColumn: 0, ySplit: 1, xSplit: 0 };

    const resized = applyReportCanvasCommand(document, {
      type: 'RESIZE_COLUMN',
      sheetKey: 'sheet_1',
      columnIndex: 2,
      width: 180
    });

    expect(resized.sheets[0].freeze).toEqual({ startRow: 1, startColumn: 0, ySplit: 1, xSplit: 0 });
  });

  it('copies cells with new keys and rewritten relative semantic references', () => {
    const copied = applyReportCanvasCommand(sourceWorkbook(), {
      type: 'COPY_RANGE',
      sheetKey: 'sheet_1',
      from: { startRowIndex: 1, startColumnIndex: 1, endRowIndex: 1, endColumnIndex: 2 },
      to: { rowIndex: 5, columnIndex: 1 },
      keyPrefix: 'copy_a'
    });

    expect(allCellKeys(copied)).toEqual(expect.arrayContaining(['copy_a_1', 'copy_a_2']));
    expect(allCellKeys(copied)).not.toContain('copy_a_1_duplicate');
    expect(new Set(allCellKeys(copied)).size).toBe(allCellKeys(copied).length);
    expect(findCell(copied, 'copy_a_2')?.expression).toEqual({
      type: 'BINARY',
      operator: 'DIVIDE',
      left: { type: 'CELL_REF', cellKey: 'copy_a_1' },
      right: { type: 'LITERAL', value: { type: 'NUMBER', value: 100 } }
    });
  });

  it('creates semantic placeholder endpoints when merging a blank grid range', () => {
    const merged = applyReportCanvasCommand(sourceWorkbook(), {
      type: 'MERGE_RANGE',
      sheetKey: 'sheet_1',
      range: { startRowIndex: 8, startColumnIndex: 1, endRowIndex: 8, endColumnIndex: 3 }
    });

    expect(merged.sheets[0].mergedRanges).toEqual([{ startCellKey: 'cell_r9_c2', endCellKey: 'cell_r9_c4' }]);
    expect(findCell(merged, 'cell_r9_c2')).toMatchObject({
      kind: 'PLACEHOLDER',
      valueType: 'NULL',
      position: { sheetKey: 'sheet_1', rowIndex: 8, columnIndex: 1 }
    });
    expect(findCell(merged, 'cell_r9_c4')).toMatchObject({
      kind: 'PLACEHOLDER',
      valueType: 'NULL',
      position: { sheetKey: 'sheet_1', rowIndex: 8, columnIndex: 3 }
    });
  });

  it('rejects merges that partially cross repeat region bounds', () => {
    const document = workbookWithCells([
      { cellKey: 'outside', position: { sheetKey: 'sheet_1', rowIndex: 1, columnIndex: 0 }, kind: 'VALUE' },
      { cellKey: 'inside_left', position: { sheetKey: 'sheet_1', rowIndex: 2, columnIndex: 0 }, kind: 'VALUE' },
      { cellKey: 'inside_right', position: { sheetKey: 'sheet_1', rowIndex: 2, columnIndex: 1 }, kind: 'VALUE' }
    ]);
    document.sheets[0].repeatRegions = [{
      regionKey: 'sales_region',
      datasetKey: 'sales',
      rowAlias: 'row',
      itemBand: { startRowIndex: 2, endRowIndex: 2 },
      layout: { startColumnIndex: 0, endColumnIndex: 1 },
      maximumRows: 100,
      overflowPolicy: 'SHIFT_DOWN'
    }];

    expect(() => applyReportCanvasCommand(document, {
      type: 'MERGE_RANGE',
      sheetKey: 'sheet_1',
      range: { startRowIndex: 1, startColumnIndex: 0, endRowIndex: 2, endColumnIndex: 1 }
    })).toThrow('REPORT_REPEAT_REGION_CROSS_BOUNDARY_MERGE');
  });
});
