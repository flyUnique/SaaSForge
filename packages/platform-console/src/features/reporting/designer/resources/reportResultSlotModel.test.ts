import { describe, expect, it } from 'vitest';

import type { ReportDefinitionPayload, ReportResultSlotDefinition } from '../../../../entities/reporting/definitionTypes';
import type { ReportCatalogDataset } from '../../../../shared/api/reportingApi';
import {
  resultSlotColumnKeys,
  resultSlotSourceOptions,
  validateResultSlotGraph
} from './reportResultSlotModel';

describe('reportResultSlotModel', () => {
  it('detects direct and indirect TABLE source cycles', () => {
    const slots: ReportResultSlotDefinition[] = [
      { slotKey: 'a', type: 'TABLE', sourceSlotKey: 'b' },
      { slotKey: 'b', type: 'TABLE', sourceSlotKey: 'a' },
      { slotKey: 'self', type: 'TABLE', sourceSlotKey: 'self' }
    ];

    expect(validateResultSlotGraph(slots)).toEqual(expect.arrayContaining([
      expect.objectContaining({ severity: 'ERROR', code: 'REPORT_SLOT_REFERENCE_CYCLE', location: 'resultSlots/a/sourceSlotKey' }),
      expect.objectContaining({ severity: 'ERROR', code: 'REPORT_SLOT_REFERENCE_CYCLE', location: 'resultSlots/self/sourceSlotKey' })
    ]));
  });

  it('reports missing cells, Dataset, region, source Slot, and invalid chart source contracts', () => {
    const diagnostics = validateResultSlotGraph([
      { slotKey: 'scalar', type: 'SCALAR', cellKey: 'missing_cell' },
      { slotKey: 'dataset', type: 'TABLE', datasetKey: 'missing_dataset' },
      { slotKey: 'region', type: 'TABLE', regionKey: 'missing_region' },
      { slotKey: 'copy', type: 'TABLE', sourceSlotKey: 'missing_slot' },
      { slotKey: 'chart', type: 'CHART', chartSpec: { tableSlotKey: 'scalar', dimensionColumnKey: '', measureColumnKeys: [] } }
    ], definition().workbook);

    expect(diagnostics.map((diagnostic) => diagnostic.code)).toEqual(expect.arrayContaining([
      'REPORT_SLOT_CELL_NOT_FOUND',
      'REPORT_SLOT_DATASET_NOT_FOUND',
      'REPORT_SLOT_REGION_NOT_FOUND',
      'REPORT_SLOT_SOURCE_NOT_FOUND',
      'REPORT_SLOT_CHART_TABLE_NOT_FOUND',
      'REPORT_SLOT_CHART_DIMENSION_REQUIRED',
      'REPORT_SLOT_CHART_MEASURE_REQUIRED'
    ]));
  });

  it('derives chart columns from Dataset, repeat-region and source TABLE Slots', () => {
    const report = definition({
      datasets: [{ datasetKey: 'sales', datasetVersionId: '101', parameterBindings: {}, selectedFields: ['amount'], orderBy: [], uniqueLookupFields: [], maximumRows: 100 }],
      workbook: {
        sheets: [{
          sheetKey: 'summary', title: '汇总', mergedRanges: [],
          cells: [cell('line_label', 2)],
          repeatRegions: [{ regionKey: 'lines', datasetKey: 'sales', rowAlias: 'line', itemBand: { startRowIndex: 2, endRowIndex: 3 }, maximumRows: 100, overflowPolicy: 'SHIFT_DOWN' }]
        }]
      },
      resultSlots: [
        { slotKey: 'sales_table', type: 'TABLE', datasetKey: 'sales' },
        { slotKey: 'line_table', type: 'TABLE', regionKey: 'lines' },
        { slotKey: 'copy_table', type: 'TABLE', sourceSlotKey: 'sales_table' }
      ]
    });

    expect(resultSlotColumnKeys(report, [salesCatalog()], 'sales_table')).toEqual(['amount']);
    expect(resultSlotColumnKeys(report, [salesCatalog()], 'line_table')).toEqual(['amount', 'line_label']);
    expect(resultSlotColumnKeys(report, [salesCatalog()], 'copy_table')).toEqual(['amount']);
  });

  it('uses every catalog output field for an empty Dataset selection and rejects missing or cyclic resolution', () => {
    const report = definition({
      datasets: [{ datasetKey: 'sales', datasetVersionId: '101', parameterBindings: {}, selectedFields: [], orderBy: [], uniqueLookupFields: [], maximumRows: 100 }],
      resultSlots: [
        { slotKey: 'sales_table', type: 'TABLE', datasetKey: 'sales' },
        { slotKey: 'a', type: 'TABLE', sourceSlotKey: 'b' },
        { slotKey: 'b', type: 'TABLE', sourceSlotKey: 'a' }
      ]
    });

    expect(resultSlotColumnKeys(report, [salesCatalog()], 'sales_table')).toEqual(['region', 'amount']);
    expect(resultSlotColumnKeys(report, [salesCatalog()], 'a')).toEqual([]);
    expect(resultSlotColumnKeys(report, [], 'missing')).toEqual([]);
  });

  it('reports stale CHART dimensions and measures after a Dataset TABLE selected-field change', () => {
    const report = definition({
      datasets: [{ datasetKey: 'sales', datasetVersionId: '101', parameterBindings: {}, selectedFields: ['amount'], orderBy: [], uniqueLookupFields: [], maximumRows: 100 }],
      resultSlots: [
        { slotKey: 'sales_table', type: 'TABLE', datasetKey: 'sales' },
        { slotKey: 'sales_chart', type: 'CHART', chartSpec: { tableSlotKey: 'sales_table', dimensionColumnKey: 'region', measureColumnKeys: ['amount', 'legacy'] } }
      ]
    });

    expect(validateResultSlotGraph(report.resultSlots, report, [salesCatalog()])).toEqual(expect.arrayContaining([
      expect.objectContaining({ severity: 'ERROR', code: 'REPORT_SLOT_CHART_DIMENSION_NOT_FOUND', location: 'resultSlots/sales_chart/chartSpec/dimensionColumnKey' }),
      expect.objectContaining({ severity: 'ERROR', code: 'REPORT_SLOT_CHART_MEASURE_NOT_FOUND', location: 'resultSlots/sales_chart/chartSpec/measureColumnKeys/legacy' })
    ]));
  });

  it('reports stale CHART fields after a TABLE source chain changes', () => {
    const report = definition({
      datasets: [
        { datasetKey: 'sales', datasetVersionId: '101', parameterBindings: {}, selectedFields: [], orderBy: [], uniqueLookupFields: [], maximumRows: 100 },
        { datasetKey: 'totals', datasetVersionId: '102', parameterBindings: {}, selectedFields: ['total'], orderBy: [], uniqueLookupFields: [], maximumRows: 100 }
      ],
      resultSlots: [
        { slotKey: 'sales_table', type: 'TABLE', datasetKey: 'sales' },
        { slotKey: 'totals_table', type: 'TABLE', datasetKey: 'totals' },
        { slotKey: 'published_table', type: 'TABLE', sourceSlotKey: 'totals_table' },
        { slotKey: 'sales_chart', type: 'CHART', chartSpec: { tableSlotKey: 'published_table', dimensionColumnKey: 'region', measureColumnKeys: ['amount'] } }
      ]
    });

    expect(validateResultSlotGraph(report.resultSlots, report, [salesCatalog(), totalsCatalog()]).map((diagnostic) => diagnostic.code))
      .toEqual(expect.arrayContaining(['REPORT_SLOT_CHART_DIMENSION_NOT_FOUND', 'REPORT_SLOT_CHART_MEASURE_NOT_FOUND']));
  });

  it('reports a stale CELL_RANGE whose boundary cells are on different sheets', () => {
    const report = definition({
      workbook: {
        sheets: [
          { sheetKey: 'summary', title: '汇总', cells: [cell('range_start', 0, 'summary')], mergedRanges: [], repeatRegions: [] },
          { sheetKey: 'detail', title: '明细', cells: [cell('range_end', 0, 'detail')], mergedRanges: [], repeatRegions: [] }
        ]
      },
      resultSlots: [{ slotKey: 'cross_sheet', type: 'CELL_RANGE', startCellKey: 'range_start', endCellKey: 'range_end' }]
    });

    expect(validateResultSlotGraph(report.resultSlots, report)).toContainEqual(expect.objectContaining({
      severity: 'ERROR',
      code: 'REPORT_SLOT_RANGE_SHEET',
      location: 'resultSlots/cross_sheet/endCellKey'
    }));
  });

  it('offers only compatible existing TABLE sources and excludes the edited Slot itself', () => {
    const report = definition({ resultSlots: [
      { slotKey: 'table', type: 'TABLE', datasetKey: 'sales' },
      { slotKey: 'scalar', type: 'SCALAR', cellKey: 'total' }
    ] });

    expect(resultSlotSourceOptions(report, [salesCatalog()], 'table').tableSlots).toEqual([]);
    expect(resultSlotSourceOptions(report, [salesCatalog()]).tableSlots).toEqual([{ value: 'table', label: 'table' }]);
  });
});

function definition(overrides: Partial<ReportDefinitionPayload> = {}): ReportDefinitionPayload {
  return {
    schemaVersion: 1, title: '测试', parameters: [], datasets: [],
    workbook: { sheets: [{ sheetKey: 'summary', title: '汇总', cells: [cell('total', 0)], mergedRanges: [], repeatRegions: [] }] },
    resultSlots: [], presentation: { viewType: 'WORKBOOK', rendererKey: null, rendererContractVersion: null, rendererConfig: null },
    zoneId: 'Asia/Shanghai', locale: 'zh-CN', ...overrides
  };
}

function cell(cellKey: string, rowIndex: number, sheetKey = 'summary') {
  return {
    cellKey, position: { sheetKey, rowIndex, columnIndex: 0 }, kind: 'VALUE' as const, valueType: 'TEXT' as const,
    style: { bold: false, italic: false, horizontalAlignment: 'LEFT' as const, verticalAlignment: 'TOP' as const, border: 'NONE' as const, fill: 'NONE' as const, visible: true }
  };
}

function salesCatalog(): ReportCatalogDataset {
  return {
    datasetId: '10', datasetCode: 'SALES', datasetName: '销售', datasetVersionId: '101', revisionNo: 3,
    contentDigest: 'a'.repeat(64), maximumRows: 100, inputParameters: [],
    outputFields: [{ fieldKey: 'region', valueType: 'TEXT' }, { fieldKey: 'amount', valueType: 'NUMBER' }]
  };
}

function totalsCatalog(): ReportCatalogDataset {
  return {
    datasetId: '11', datasetCode: 'TOTALS', datasetName: '总计', datasetVersionId: '102', revisionNo: 3,
    contentDigest: 'b'.repeat(64), maximumRows: 100, inputParameters: [],
    outputFields: [{ fieldKey: 'total', valueType: 'NUMBER' }]
  };
}
