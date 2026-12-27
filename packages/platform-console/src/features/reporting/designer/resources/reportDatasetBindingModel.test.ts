import { describe, expect, it } from 'vitest';

import type { ReportDefinitionPayload } from '../../../../entities/reporting/definitionTypes';
import type { ReportCatalogDataset } from '../../../../shared/api/reportingApi';
import {
  createDatasetBinding,
  datasetBindingDiagnostics,
  unavailablePinnedDatasetDiagnostic,
  parseDatasetParameterExpression
} from './reportDatasetBindingModel';

describe('reportDatasetBindingModel', () => {
  it.each([0, -1, 2.5, NaN, Infinity])('reports %s as an invalid row count', maximumRows => {
    const catalog = catalogDataset();
    const binding = { ...createDatasetBinding(catalog, 'sales'), maximumRows };
    expect(datasetBindingDiagnostics(binding, catalog, reportDefinition())).toContainEqual({
      severity: 'ERROR', code: 'REPORT_DATASET_MAXIMUM_ROWS',
      location: 'datasets/sales/maximumRows', message: '最大行数必须是正整数'
    });
  });

  it('pins the selected published version and caps maximum rows', () => {
    const binding = createDatasetBinding(catalogDataset({
      datasetId: '10', datasetVersionId: '101', maximumRows: 250
    }), 'sales');

    expect(binding).toEqual({
      datasetKey: 'sales', datasetVersionId: '101', maximumRows: 250,
      parameterBindings: {}, selectedFields: [], orderBy: [], uniqueLookupFields: []
    });
  });

  it('emits a blocking diagnostic when a pinned version is unavailable from the catalog', () => {
    const diagnostic = unavailablePinnedDatasetDiagnostic({
      datasetKey: 'sales', datasetVersionId: 'archived-101', maximumRows: 100,
      parameterBindings: {}, selectedFields: [], orderBy: [], uniqueLookupFields: []
    }, []);

    expect(diagnostic).toEqual({
      severity: 'ERROR',
      code: 'REPORT_DATASET_PINNED_VERSION_UNAVAILABLE',
      location: 'datasets/sales/datasetVersionId',
      message: '数据集 sales 已固定版本 archived-101 的目录元数据不可用，无法安全编辑或删除'
    });
  });

  it('parses parameter expressions with the report address, dataset, and region context', () => {
    const definition = reportDefinition({
      parameters: [{ parameterKey: 'region', valueType: 'TEXT', required: true }],
      datasets: [{ datasetKey: 'sales', datasetVersionId: '101', parameterBindings: {}, selectedFields: [], orderBy: [], uniqueLookupFields: [], maximumRows: 100 }],
      workbook: {
        sheets: [{
          sheetKey: 'summary', title: 'Summary', mergedRanges: [], repeatRegions: [{
            regionKey: 'lines', datasetKey: 'sales', rowAlias: 'line', itemBand: { startRowIndex: 0, endRowIndex: 0 }, maximumRows: 100, overflowPolicy: 'SHIFT_DOWN'
          }],
          cells: [{ cellKey: 'total', position: { sheetKey: 'summary', rowIndex: 0, columnIndex: 0 }, kind: 'VALUE', valueType: 'NUMBER', style: defaultStyle() }]
        }]
      }
    });

    expect(parseDatasetParameterExpression('PARAM(region)', definition, 'summary')).toEqual({ type: 'PARAM_REF', parameterKey: 'region' });
    expect(parseDatasetParameterExpression('DATE(2026-09-01)', definition, 'summary')).toEqual({ type: 'LITERAL', value: { type: 'DATE', value: '2026-09-01' } });
  });

  it('reports repairable required, finite-cap, duplicate sort, and unsafe catalog values', () => {
    const diagnostics = datasetBindingDiagnostics({
      datasetKey: 'sales', datasetVersionId: '101', maximumRows: 251,
      parameterBindings: { obsolete_filter: { type: 'LITERAL', value: { type: 'TEXT', value: 'legacy' } } },
      selectedFields: ['amount', 'removed_field'],
      orderBy: [{ fieldKey: 'amount', direction: 'ASC' }, { fieldKey: 'amount', direction: 'DESC' }, { fieldKey: 'removed_field', direction: 'ASC' }],
      uniqueLookupFields: ['customer', 'removed_field']
    }, catalogDataset({ maximumRows: 250 }), reportDefinition({
      parameters: [{ parameterKey: 'region', valueType: 'TEXT', required: true }]
    }));

    expect(diagnostics.map((diagnostic) => diagnostic.code)).toEqual(expect.arrayContaining([
      'REPORT_DATASET_REQUIRED_PARAMETER',
      'REPORT_DATASET_MAXIMUM_ROWS',
      'REPORT_DATASET_DUPLICATE_SORT_FIELD',
      'REPORT_DATASET_FIELD_NOT_FOUND',
      'REPORT_DATASET_PARAMETER_NOT_FOUND'
    ]));
  });

  it('retains removed fields and bindings as visible repair diagnostics after a catalog change', () => {
    const diagnostics = datasetBindingDiagnostics({
      datasetKey: 'sales', datasetVersionId: '102', maximumRows: 100,
      parameterBindings: { retired_filter: { type: 'PARAM_REF', parameterKey: 'region' } },
      selectedFields: ['retired_amount'], orderBy: [{ fieldKey: 'retired_amount', direction: 'ASC' }], uniqueLookupFields: ['retired_amount']
    }, catalogDataset({ datasetVersionId: '102' }), reportDefinition({
      parameters: [{ parameterKey: 'region', valueType: 'TEXT', required: true }]
    }));

    expect(diagnostics).toEqual(expect.arrayContaining([
      expect.objectContaining({ severity: 'ERROR', code: 'REPORT_DATASET_FIELD_NOT_FOUND', location: 'datasets/sales/selectedFields/retired_amount' }),
      expect.objectContaining({ severity: 'ERROR', code: 'REPORT_DATASET_PARAMETER_NOT_FOUND', location: 'datasets/sales/parameterBindings/retired_filter' })
    ]));
  });

  it('flags duplicate legacy selected and unique fields without removing them', () => {
    const diagnostics = datasetBindingDiagnostics({
      datasetKey: 'sales', datasetVersionId: '101', maximumRows: 100,
      parameterBindings: {}, selectedFields: ['amount', 'amount'], orderBy: [], uniqueLookupFields: ['customer', 'customer']
    }, catalogDataset(), reportDefinition());

    expect(diagnostics).toEqual(expect.arrayContaining([
      expect.objectContaining({ severity: 'ERROR', code: 'REPORT_DATASET_DUPLICATE_SELECTED_FIELD', location: 'datasets/sales/selectedFields/1' }),
      expect.objectContaining({ severity: 'ERROR', code: 'REPORT_DATASET_DUPLICATE_UNIQUE_FIELD', location: 'datasets/sales/uniqueLookupFields/1' })
    ]));
  });

  it('proves literal and parameter-reference types locally while leaving compound expressions backend-authoritative', () => {
    const definition = reportDefinition({
      parameters: [{ parameterKey: 'region', valueType: 'TEXT', required: true }]
    });
    const catalog = catalogDataset({ inputParameters: [
      { parameterKey: 'report_region', valueType: 'TEXT', required: true },
      { parameterKey: 'cutoff', valueType: 'DATE', required: false },
      { parameterKey: 'computed', valueType: 'NUMBER', required: false }
    ] });

    const diagnostics = datasetBindingDiagnostics({
      datasetKey: 'sales', datasetVersionId: '101', maximumRows: 100,
      parameterBindings: {
        report_region: { type: 'PARAM_REF', parameterKey: 'region' },
        cutoff: { type: 'LITERAL', value: { type: 'TEXT', value: 'not-a-date' } },
        computed: { type: 'BINARY', operator: 'ADD', left: { type: 'LITERAL', value: { type: 'NUMBER', value: 1 } }, right: { type: 'LITERAL', value: { type: 'NUMBER', value: 2 } } }
      },
      selectedFields: [], orderBy: [], uniqueLookupFields: []
    }, catalog, definition);

    expect(diagnostics).toEqual(expect.arrayContaining([
      expect.objectContaining({ code: 'REPORT_DATASET_PARAMETER_TYPE_MISMATCH', location: 'datasets/sales/parameterBindings/cutoff' }),
      expect.objectContaining({ severity: 'WARNING', code: 'REPORT_DATASET_PARAMETER_BACKEND_VALIDATION', location: 'datasets/sales/parameterBindings/computed', message: '保存后由后端校验' })
    ]));
    expect(diagnostics.find((diagnostic) => diagnostic.location.endsWith('/report_region'))).toBeUndefined();
  });

  it('rejects a parameter reference that cannot be resolved from the current definition', () => {
    const diagnostics = datasetBindingDiagnostics({
      datasetKey: 'sales', datasetVersionId: '101', maximumRows: 100,
      parameterBindings: { report_region: { type: 'PARAM_REF', parameterKey: 'missing_region' } },
      selectedFields: [], orderBy: [], uniqueLookupFields: []
    }, catalogDataset(), reportDefinition());

    expect(diagnostics).toEqual(expect.arrayContaining([
      expect.objectContaining({ severity: 'ERROR', code: 'REPORT_DATASET_PARAMETER_REFERENCE_NOT_FOUND', location: 'datasets/sales/parameterBindings/report_region' })
    ]));
  });
});

function catalogDataset(overrides: Partial<ReportCatalogDataset> = {}): ReportCatalogDataset {
  return {
    datasetId: '10', datasetCode: 'SALES', datasetName: '销售', datasetVersionId: '101', revisionNo: 3,
    contentDigest: 'a'.repeat(64), maximumRows: 100,
    outputFields: [{ fieldKey: 'amount', valueType: 'NUMBER' }, { fieldKey: 'customer', valueType: 'TEXT' }],
    inputParameters: [{ parameterKey: 'report_region', valueType: 'TEXT', required: true }],
    ...overrides
  };
}

function reportDefinition(overrides: Partial<ReportDefinitionPayload> = {}): ReportDefinitionPayload {
  return {
    schemaVersion: 1, title: '测试报表', parameters: [], datasets: [], workbook: { sheets: [] }, resultSlots: [],
    presentation: { viewType: 'WORKBOOK', rendererKey: null, rendererContractVersion: null, rendererConfig: null },
    zoneId: 'Asia/Shanghai', locale: 'zh-CN', ...overrides
  };
}

function defaultStyle() {
  return { bold: false, italic: false, horizontalAlignment: 'LEFT' as const, verticalAlignment: 'TOP' as const, border: 'NONE' as const, fill: 'NONE' as const, visible: true };
}
