import { describe, expect, it } from 'vitest';

import type { ReportWorkbookDocument } from '../../../entities/reporting/definitionTypes';
import type { ReportScalar } from '../../../entities/reporting/formulaTypes';
import type { ReportSnapshotView } from '../../../entities/reporting/snapshotTypes';
import { projectSnapshotToWorkbook } from './snapshotWorkbookProjection';

describe('projectSnapshotToWorkbook', () => {
  it('omits hidden helper rows and blanks hidden cells before presentation', () => {
    const workbook = workbookWithOneRegionAndFooter();
    workbook.sheets[0].cells.push({ ...cell('helper', 50, 0, 'VALUE'), style: { ...cell('helper', 50, 0, 'VALUE').style, visible: false } });
    const projected = projectSnapshotToWorkbook(workbook, snapshotWithRegionRows(1));
    expect(projected.rows.some(row => row.key === 'helper')).toBe(false);
  });

  it('zips explicitly paired regions, pads the short side and shifts the footer by the taller side', () => {
    const workbook = workbookWithOneRegionAndFooter();
    const sheet = workbook.sheets[0];
    sheet.repeatRegions[0].layout = { startColumnIndex: 0, endColumnIndex: 1 };
    sheet.repeatRegions.push({ ...sheet.repeatRegions[0], regionKey: 'right_lines', layout: { startColumnIndex: 3, endColumnIndex: 4 } });
    sheet.pairedRegions = [{ pairKey: 'sides', leftRegionKey: 'sales_lines', rightRegionKey: 'right_lines' }];
    sheet.cells.push(cell('right_amount', 5, 3, 'FORMULA'));
    const snapshot = snapshotWithRegionRows(3);
    snapshot.regionResults.right_lines = { ...snapshotWithRegionRows(7).regionResults.sales_lines, regionKey: 'right_lines',
      rows: snapshotWithRegionRows(7).regionResults.sales_lines.rows.map(row => ({ ...row, calculatedCells: { right_amount: { type: 'NUMBER', value: 9 } } })) };
    const rows = projectSnapshotToWorkbook(workbook, snapshot).rows;
    expect(rows.filter(row => row.displayRowIndex >= 5 && row.displayRowIndex < 12)).toHaveLength(7);
    expect(rows.find(row => row.displayRowIndex === 11)?.cells[0].value).toBeNull();
    expect(rows.find(row => row.displayRowIndex === 11)?.cells[3].value).toEqual({ type: 'NUMBER', value: 9 });
    expect(rows.at(-1)?.displayRowIndex).toBe(12);
  });

  it('expands repeat region rows from snapshot order and shifts lower content', () => {
    const projected = projectSnapshotToWorkbook(workbookWithOneRegionAndFooter(), snapshotWithRegionRows(3));

    expect(projected.rows.map((row) => row.key)).toEqual([
      'header_0',
      'sales_lines:row:0:template-row:5',
      'sales_lines:row:1:template-row:5',
      'sales_lines:row:2:template-row:5',
      'footer_0'
    ]);
    expect(projected.rows.at(-1)?.displayRowIndex).toBe(8);
  });

  it('uses immutable scalar and calculated row values without evaluating formulas', () => {
    const projected = projectSnapshotToWorkbook(workbookWithOneRegionAndFooter(), snapshotWithRegionRows(1));

    expect(projected.rows[0]?.cells[0]).toMatchObject({ cellKey: 'header_0', value: { type: 'TEXT', value: '销售报表' } });
    expect(projected.rows[1]?.cells[0]).toMatchObject({ cellKey: 'line_amount', value: { type: 'NUMBER', value: 100 } });
  });

  it('renders a repeat region header band once before its snapshot rows', () => {
    const workbook = workbookWithOneRegionAndFooter();
    workbook.sheets[0].cells.push(cell('region_header', 4, 0, 'LABEL'));
    workbook.sheets[0].repeatRegions[0].headerBand = { startRowIndex: 4, endRowIndex: 4 };

    const projected = projectSnapshotToWorkbook(workbook, snapshotWithRegionRows(1));

    expect(projected.rows.map((row) => row.key)).toEqual(['header_0', 'region_header', 'sales_lines:row:0:template-row:5', 'footer_0']);
  });

  it('renders label-only template cells when snapshot values omit static headers', () => {
    const projected = projectSnapshotToWorkbook(labelOnlyWorkbookWithRegionHeader(), {
      ...snapshotWithRegionRows(1),
      cellValues: {},
      regionResults: {
        sales_lines: {
          regionKey: 'sales_lines',
          rows: [{
            rowIndex: 0,
            rowKey: { type: 'TEXT', value: 'line-0' },
            sourceValues: { product_label: { type: 'TEXT', value: '标准版' } },
            calculatedCells: { amount_value: { type: 'NUMBER', value: 100 } }
          }],
          groups: [],
          regionAggregates: {}
        }
      }
    });

    expect(projected.rows[0]?.cells[0]).toMatchObject({ cellKey: 'period_header', value: { type: 'TEXT', value: '期间' } });
    expect(projected.rows[1]?.cells[0]).toMatchObject({ cellKey: 'product_header', value: { type: 'TEXT', value: '产品' } });
    expect(projected.rows[1]?.cells[1]).toMatchObject({ cellKey: 'amount_header', value: { type: 'TEXT', value: '金额' } });
  });

  it('assigns unique keys to every template row in a multi-row item band', () => {
    const workbook = workbookWithOneRegionAndFooter();
    workbook.sheets[0].cells.push(cell('line_note', 6, 0, 'LABEL'));
    workbook.sheets[0].repeatRegions[0].itemBand.endRowIndex = 6;
    workbook.sheets[0].cells = workbook.sheets[0].cells.filter((candidate) => candidate.cellKey !== 'footer_0');

    const projected = projectSnapshotToWorkbook(workbook, snapshotWithRegionRows(1));

    expect(projected.rows.map((row) => row.key)).toEqual(['header_0', 'sales_lines:row:0:template-row:5', 'sales_lines:row:0:template-row:6']);
    expect(new Set(projected.rows.map((row) => row.key))).toHaveLength(projected.rows.length);
  });

  it('lays out repeated horizontal merges alongside a vertical merge and restores cells below its end', () => {
    const workbook = workbookWithOneRegionAndFooter();
    const sheet = workbook.sheets[0];
    sheet.cells.push(
      styledCell('line_end', 5, 1, 'PLACEHOLDER', null),
      cell('v_start', 0, 2, 'LABEL'),
      styledCell('v_end', 6, 2, 'PLACEHOLDER', null),
      cell('below', 7, 2, 'VALUE')
    );
    sheet.mergedRanges = [
      { startCellKey: 'line_amount', endCellKey: 'line_end' },
      { startCellKey: 'v_start', endCellKey: 'v_end' }
    ];
    const { rows } = projectSnapshotToWorkbook(workbook, snapshotWithRegionRows(100));
    expect(rows[0].cells[2]).toMatchObject({ cellKey: 'v_start', rowSpan: 106 });
    expect(rows.slice(1, 101).every(row => row.cells.length === 1 && row.cells[0].colSpan === 2)).toBe(true);
    expect(rows[101].cells).toHaveLength(2);
    expect(rows[102].cells[2].cellKey).toBe('below');
  });

  it('keeps template dimensions and merged ranges after projecting snapshot values', () => {
    const workbook = workbookWithOneRegionAndFooter();
    workbook.sheets[0].columnWidths = { 0: 96, 1: 120, 2: 144 };
    workbook.sheets[0].rowHeights = { 0: 32, 5: 28 };
    workbook.sheets[0].cells.push(
      styledCell('title_start', 0, 0, 'VALUE', { type: 'TEXT', value: '月度经营报表' }),
      styledCell('title_mid', 0, 1, 'PLACEHOLDER', null),
      styledCell('title_end', 0, 2, 'PLACEHOLDER', null)
    );
    workbook.sheets[0].mergedRanges.push({ startCellKey: 'title_start', endCellKey: 'title_end' });

    const projected = projectSnapshotToWorkbook(workbook, {
      ...snapshotWithRegionRows(2),
      cellValues: {
        ...snapshotWithRegionRows(2).cellValues,
        title_start: { type: 'TEXT', value: '月度经营报表' }
      }
    });

    const sheet = projected.sheets[0];
    expect(sheet.columnWidths).toEqual({ 0: 96, 1: 120, 2: 144 });
    expect(sheet.rows[0]).toMatchObject({ displayRowIndex: 0, height: 32 });
    expect(sheet.rows[1]).toMatchObject({ displayRowIndex: 5, height: 28 });
    expect(sheet.mergedRanges).toContainEqual({
      startRowIndex: 0,
      endRowIndex: 0,
      startColumnIndex: 0,
      endColumnIndex: 2
    });
  });
});

function workbookWithOneRegionAndFooter(): ReportWorkbookDocument {
  return {
    sheets: [{
      sheetKey: 'summary',
      title: '汇总',
      cells: [
        cell('header_0', 0, 0, 'LABEL'),
        cell('line_amount', 5, 0, 'FORMULA'),
        cell('footer_0', 6, 0, 'VALUE')
      ],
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

function labelOnlyWorkbookWithRegionHeader(): ReportWorkbookDocument {
  return {
    sheets: [{
      sheetKey: 'summary',
      title: '汇总',
      cells: [
        labelCell('period_header', 0, 0, '期间'),
        labelCell('product_header', 4, 0, '产品'),
        labelCell('amount_header', 4, 1, '金额'),
        cell('product_label', 5, 0, 'BINDING'),
        cell('amount_value', 5, 1, 'FORMULA')
      ],
      mergedRanges: [],
      repeatRegions: [{
        regionKey: 'sales_lines',
        datasetKey: 'sales',
        rowAlias: 'row',
        headerBand: { startRowIndex: 4, endRowIndex: 4 },
        itemBand: { startRowIndex: 5, endRowIndex: 5 },
        maximumRows: 100,
        overflowPolicy: 'SHIFT_DOWN'
      }]
    }]
  };
}

function snapshotWithRegionRows(count: number): ReportSnapshotView {
  return {
    id: '401', executionId: '301', reportDefinitionId: '101', reportVersionId: '201', createdAt: '2026-08-22T00:00:00Z',
    manifest: {
      schemaVersion: 1, executionId: '301', reportDefinitionId: '101', reportVersionId: '201', definitionContentDigest: 'definition',
      compiledPlanDigest: 'plan', compilerVersion: '1', executedAt: '2026-08-22T00:00:00Z', zoneId: 'Asia/Shanghai', locale: 'zh-CN',
      datasetExecutionStamps: {}, slotSchemas: {}, repeatRegionRowCounts: { sales_lines: String(count) }, encodedPayloadBytes: '1'
    },
    cellValues: { header_0: { type: 'TEXT', value: '销售报表' }, footer_0: { type: 'TEXT', value: '合计' } },
    regionResults: {
      sales_lines: {
        regionKey: 'sales_lines',
        rows: Array.from({ length: count }, (_, rowIndex) => ({
          rowIndex, rowKey: { type: 'TEXT' as const, value: `line-${rowIndex}` }, sourceValues: {},
          calculatedCells: { line_amount: { type: 'NUMBER' as const, value: (rowIndex + 1) * 100 } }
        })),
        groups: [], regionAggregates: {}
      }
    },
    slotResults: {}
  };
}

function cell(cellKey: string, rowIndex: number, columnIndex: number, kind: 'LABEL' | 'VALUE' | 'FORMULA' | 'BINDING') {
  return {
    cellKey, position: { sheetKey: 'summary', rowIndex, columnIndex }, kind, valueType: kind === 'FORMULA' ? 'NUMBER' as const : 'TEXT' as const,
    style: { bold: false, italic: false, horizontalAlignment: 'LEFT' as const, verticalAlignment: 'TOP' as const, border: 'NONE' as const, fill: 'NONE' as const, visible: true }
  };
}

function labelCell(cellKey: string, rowIndex: number, columnIndex: number, label: string) {
  return {
    ...cell(cellKey, rowIndex, columnIndex, 'LABEL'),
    label
  };
}

function styledCell(
  cellKey: string,
  rowIndex: number,
  columnIndex: number,
  kind: 'VALUE' | 'PLACEHOLDER',
  literal: ReportScalar | null
) {
  return {
    cellKey,
    position: { sheetKey: 'summary', rowIndex, columnIndex },
    kind,
    valueType: 'TEXT' as const,
    literal,
    style: {
      bold: true,
      italic: false,
      horizontalAlignment: 'CENTER' as const,
      verticalAlignment: 'MIDDLE' as const,
      border: 'THIN' as const,
      fill: 'BLUE' as const,
      visible: true
    }
  };
}
