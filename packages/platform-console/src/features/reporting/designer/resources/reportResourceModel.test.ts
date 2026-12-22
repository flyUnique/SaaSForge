import { describe, expect, it } from 'vitest';

import type { ReportDefinitionPayload, ReportResultSlotDefinition, ReportValidationIssueView } from '../../../../entities/reporting/definitionTypes';
import type { ReportExpression } from '../../../../entities/reporting/formulaTypes';
import type { ReportRendererCatalogItem } from '../../../../entities/reporting/rendererTypes';
import type { ReportCatalogDataset } from '../../../../shared/api/reportingApi';
import {
  collectReportResourceReferences,
  reconcileDatasetBinding,
  removeReportResource,
  reportResourceDiagnostics,
  renameReportResource,
  ReportResourceInUseError,
  resourceTargetFromValidationIssue,
  unusedReportResourceDiagnostics,
  validateReportResourceKey
} from './reportResourceModel';

describe('report resource model', () => {
  it('blocks deleting parameters referenced by dataset expressions', () => {
    const definition = reportDefinition({
      parameters: [{ parameterKey: 'cutoff', valueType: 'DATE', required: true }],
      datasets: [{
        datasetKey: 'sales', datasetVersionId: '101', parameterBindings: {
          query_cutoff: { type: 'PARAM_REF', parameterKey: 'cutoff' }
        }, selectedFields: ['amount'], orderBy: [], uniqueLookupFields: [], maximumRows: 100
      }]
    });

    expect(() => removeReportResource(definition, { type: 'PARAMETER', key: 'cutoff' }))
      .toThrowError(ReportResourceInUseError);
  });

  it('blocks deleting a renderer-required slot', () => {
    const definition = reportDefinition({ resultSlots: [scalarSlot('summary')] });
    const renderer = rendererCatalogItem({
      requiredSlots: [{ slotKey: 'summary', slotType: 'SCALAR' }]
    });

    expect(() => removeReportResource(
      definition,
      { type: 'SLOT', key: 'summary' },
      renderer
    )).toThrowError(/当前自定义页面需要槽位 summary/);
  });

  it('allows deleting an otherwise-unreferenced renderer-optional slot', () => {
    const definition = reportDefinition({ resultSlots: [scalarSlot('optional')] });
    const renderer = rendererCatalogItem({
      optionalSlots: [{ slotKey: 'optional', slotType: 'SCALAR' }]
    });

    expect(removeReportResource(definition, { type: 'SLOT', key: 'optional' }, renderer).resultSlots).toEqual([]);
  });

  it('finds Dataset references in regions, expressions, lookups, and TABLE slots', () => {
    const definition = reportDefinition({
      datasets: [dataset('sales')],
      workbook: {
        sheets: [{
          sheetKey: 'main', title: 'Main', cells: [cell('formula', {
            type: 'BINARY', operator: 'ADD',
            left: { type: 'DATASET_FIELD_REF', datasetKey: 'sales', fieldKey: 'amount' },
            right: {
              type: 'LOOKUP', datasetKey: 'sales', keyField: 'code', valueField: 'amount',
              key: { type: 'LITERAL', value: { type: 'TEXT', value: 'x' } }
            }
          })], mergedRanges: [], repeatRegions: [region('sales-region', 'sales')]
        }]
      },
      resultSlots: [tableDatasetSlot('sales-table', 'sales')]
    });

    const references = collectReportResourceReferences(definition, { type: 'DATASET', key: 'sales' });

    expect(references.map((reference) => reference.location)).toEqual([
      'workbook/sheets/main/repeatRegions/sales-region',
      'workbook/sheets/main/cells/formula/expression/left',
      'workbook/sheets/main/cells/formula/expression/right',
      'resultSlots/sales-table'
    ]);
  });

  it('finds Slot references from source slots and charts', () => {
    const definition = reportDefinition({
      resultSlots: [
        tableDatasetSlot('source', 'sales'),
        { slotKey: 'copy', type: 'TABLE', sourceSlotKey: 'source' },
        { slotKey: 'chart', type: 'CHART', chartSpec: { tableSlotKey: 'source', dimensionColumnKey: 'month', measureColumnKeys: ['amount'] } }
      ]
    });

    expect(collectReportResourceReferences(definition, { type: 'SLOT', key: 'source' })).toEqual([
      { location: 'resultSlots/copy/sourceSlotKey', label: '槽位 copy 引用了槽位 source' },
      { location: 'resultSlots/chart/chartSpec/tableSlotKey', label: '图表槽位 chart 引用了槽位 source' }
    ]);
  });

  it('rejects invalid and duplicate resource keys', () => {
    expect(validateReportResourceKey(' bad key ', ['other'])).toBe('资源键必须匹配 [a-z][a-z0-9_]{0,63}');
    expect(validateReportResourceKey('sales', ['sales'])).toBe('资源键 sales 已存在');
    expect(validateReportResourceKey('sales', ['sales'], 'sales')).toBeUndefined();
  });

  it('removes an unreferenced resource immutably without changing untouched structures', () => {
    const definition = reportDefinition({ parameters: [parameter('unused'), parameter('keep')] });

    const result = removeReportResource(definition, { type: 'PARAMETER', key: 'unused' });

    expect(result).not.toBe(definition);
    expect(result.parameters).toEqual([parameter('keep')]);
    expect(result.datasets).toBe(definition.datasets);
    expect(definition.parameters).toEqual([parameter('unused'), parameter('keep')]);
  });

  it('renames an unreferenced resource in place', () => {
    const definition = reportDefinition({ datasets: [dataset('old'), dataset('keep')] });

    const result = renameReportResource(definition, { type: 'DATASET', key: 'old' }, 'new');

    expect(result.datasets.map((binding) => binding.datasetKey)).toEqual(['new', 'keep']);
    expect(result.datasets[1]).toBe(definition.datasets[1]);
  });

  it('allows renaming an otherwise-unreferenced renderer-optional slot', () => {
    const definition = reportDefinition({ resultSlots: [scalarSlot('optional')] });
    const renderer = rendererCatalogItem({
      optionalSlots: [{ slotKey: 'optional', slotType: 'SCALAR' }]
    });

    expect(renameReportResource(definition, { type: 'SLOT', key: 'optional' }, 'renamed', renderer).resultSlots)
      .toEqual([{ ...scalarSlot('optional'), slotKey: 'renamed' }]);
  });

  it('blocks renaming a renderer-required slot', () => {
    const definition = reportDefinition({ resultSlots: [scalarSlot('summary')] });
    const renderer = rendererCatalogItem({
      requiredSlots: [{ slotKey: 'summary', slotType: 'SCALAR' }]
    });

    expect(() => renameReportResource(definition, { type: 'SLOT', key: 'summary' }, 'renamed', renderer))
      .toThrowError(/当前自定义页面需要槽位 summary/);
  });

  it.each([
    ['PARAMETER', reportDefinition({ parameters: [parameter('cutoff')], datasets: [{ ...dataset('sales'), parameterBindings: { cutoff: { type: 'PARAM_REF', parameterKey: 'cutoff' } } }] }), 'cutoff'],
    ['DATASET', reportDefinition({ datasets: [dataset('sales')], resultSlots: [tableDatasetSlot('sales-table', 'sales')] }), 'sales'],
    ['SLOT', reportDefinition({ resultSlots: [tableDatasetSlot('source', 'sales'), { slotKey: 'copy', type: 'TABLE', sourceSlotKey: 'source' }] }), 'source']
  ] as const)('blocks renaming referenced %s keys without rewriting references', (type, definition, key) => {
    expect(() => renameReportResource(definition, { type, key }, `${key}-next`)).toThrowError(ReportResourceInUseError);
    expect(JSON.stringify(definition)).toContain(key);
  });

  it('reports unreferenced resources but treats renderer required and optional Slots as used', () => {
    const definition = reportDefinition({
      presentation: { viewType: 'CUSTOM', rendererKey: 'test', rendererContractVersion: '1', rendererConfig: {} },
      parameters: [parameter('unused-parameter')],
      datasets: [dataset('unused-dataset')],
      resultSlots: [scalarSlot('required-slot'), scalarSlot('optional-slot'), scalarSlot('unused-slot')]
    });
    const renderer = rendererCatalogItem({
      requiredSlots: [{ slotKey: 'required-slot', slotType: 'SCALAR' }],
      optionalSlots: [{ slotKey: 'optional-slot', slotType: 'SCALAR' }]
    });

    expect(unusedReportResourceDiagnostics(definition, renderer)).toEqual([
      expect.objectContaining({ code: 'REPORT_UNUSED_PARAMETER', location: 'parameters/unused-parameter' }),
      expect.objectContaining({ code: 'REPORT_UNUSED_DATASET', location: 'datasets/unused-dataset' }),
      expect.objectContaining({ code: 'REPORT_UNUSED_SLOT', location: 'resultSlots/unused-slot' })
    ]);
  });

  it('treats result Slots as visible output in workbook reports', () => {
    const definition = reportDefinition({ resultSlots: [tableDatasetSlot('details', 'sales')] });

    expect(unusedReportResourceDiagnostics(definition)).not.toEqual(expect.arrayContaining([
      expect.objectContaining({ code: 'REPORT_UNUSED_SLOT' })
    ]));
  });

  it('includes stale CHART fields in unified ERROR diagnostics for publish blocking', () => {
    const definition = reportDefinition({
      datasets: [{ ...dataset('sales'), selectedFields: ['amount'] }],
      resultSlots: [
        tableDatasetSlot('sales_table', 'sales'),
        { slotKey: 'sales_chart', type: 'CHART', chartSpec: { tableSlotKey: 'sales_table', dimensionColumnKey: 'region', measureColumnKeys: ['legacy'] } }
      ]
    });

    expect(reportResourceDiagnostics(definition, [catalogDataset({ datasetVersionId: '101' })])).toEqual(expect.arrayContaining([
      expect.objectContaining({ severity: 'ERROR', code: 'REPORT_SLOT_CHART_DIMENSION_NOT_FOUND', location: 'resultSlots/sales_chart/chartSpec/dimensionColumnKey' }),
      expect.objectContaining({ severity: 'ERROR', code: 'REPORT_SLOT_CHART_MEASURE_NOT_FOUND', location: 'resultSlots/sales_chart/chartSpec/measureColumnKeys/legacy' })
    ]));
  });

  it.each([
    ['LOADING', 'REPORT_RENDERER_CATALOG_LOADING'],
    ['ERROR', 'REPORT_RENDERER_CATALOG_UNAVAILABLE'],
    ['READY', 'REPORT_RENDERER_IDENTITY_MISSING']
  ] as const)('fails closed for a CUSTOM renderer when the catalog is %s', (catalogStatus, expectedCode) => {
    const definition = reportDefinition({
      presentation: {
        viewType: 'CUSTOM', rendererKey: 'operation_summary', rendererContractVersion: 'v2', rendererConfig: {}
      }
    });

    expect(reportResourceDiagnostics(definition, [], undefined, catalogStatus)).toContainEqual(expect.objectContaining({
      severity: 'ERROR',
      code: expectedCode,
      location: 'presentation'
    }));
  });

  it('does not apply renderer catalog availability diagnostics to WORKBOOK presentations', () => {
    expect(reportResourceDiagnostics(reportDefinition(), [], undefined, 'ERROR'))
      .not.toEqual(expect.arrayContaining([expect.objectContaining({ location: 'presentation' })]));
  });

  it('routes structured backend validation paths without parsing messages', () => {
    expect(resourceTargetFromValidationIssue(issue('parameters/cutoff', ['parameters', 'cutoff']))).toEqual({ type: 'PARAMETER', key: 'cutoff' });
    expect(resourceTargetFromValidationIssue(issue('datasets/sales', ['datasets', 'sales']))).toEqual({ type: 'DATASET', key: 'sales' });
    expect(resourceTargetFromValidationIssue(issue('resultSlots/summary', ['resultSlots', 'summary']))).toEqual({ type: 'SLOT', key: 'summary' });
    expect(resourceTargetFromValidationIssue(issue('workbook/sheets/main', ['workbook', 'sheets', 'main']))).toBeUndefined();
  });

  it('retains missing Dataset fields and parameter bindings while reporting reconciliation problems', () => {
    const binding: ReportDefinitionPayload['datasets'][number] = {
      ...dataset('sales'),
      selectedFields: ['amount', 'removed'],
      orderBy: [{ fieldKey: 'removed', direction: 'ASC' as const }],
      uniqueLookupFields: ['amount', 'removed'],
      parameterBindings: {
        cutoff: { type: 'PARAM_REF', parameterKey: 'cutoff' },
        removed_parameter: { type: 'LITERAL', value: { type: 'TEXT', value: 'preserve me' } }
      }
    };

    const reconciliation = reconcileDatasetBinding(binding, catalogDataset({
      outputFields: [{ fieldKey: 'amount', valueType: 'NUMBER' }],
      inputParameters: [{ parameterKey: 'cutoff', valueType: 'DATE', required: true }]
    }));

    expect(reconciliation.binding).toEqual(binding);
    expect(reconciliation.binding).not.toBe(binding);
    expect(reconciliation.missingFields).toEqual(['removed']);
    expect(reconciliation.missingParameterKeys).toEqual(['removed_parameter']);
  });
});

function reportDefinition(overrides: Partial<ReportDefinitionPayload> = {}): ReportDefinitionPayload {
  return {
    schemaVersion: 1,
    title: 'Sales report',
    parameters: [],
    datasets: [],
    workbook: { sheets: [] },
    resultSlots: [],
    presentation: { viewType: 'WORKBOOK', rendererKey: null, rendererContractVersion: null, rendererConfig: null },
    zoneId: 'Asia/Shanghai',
    locale: 'zh-CN',
    ...overrides
  };
}

function parameter(parameterKey: string): ReportDefinitionPayload['parameters'][number] {
  return { parameterKey, valueType: 'DATE', required: false };
}

function dataset(datasetKey: string): ReportDefinitionPayload['datasets'][number] {
  return { datasetKey, datasetVersionId: '101', parameterBindings: {}, selectedFields: ['amount'], orderBy: [], uniqueLookupFields: [], maximumRows: 100 };
}

function scalarSlot(slotKey: string): ReportResultSlotDefinition {
  return { slotKey, type: 'SCALAR', cellKey: `${slotKey}-cell` };
}

function tableDatasetSlot(slotKey: string, datasetKey: string): ReportResultSlotDefinition {
  return { slotKey, type: 'TABLE', datasetKey };
}

function cell(cellKey: string, expression: ReportExpression) {
  return {
    cellKey,
    position: { sheetKey: 'main', rowIndex: 0, columnIndex: 0 },
    kind: 'FORMULA' as const,
    valueType: 'NUMBER' as const,
    expression,
    style: { bold: false, italic: false, horizontalAlignment: 'LEFT' as const, verticalAlignment: 'TOP' as const, border: 'NONE' as const, fill: 'NONE' as const, visible: true }
  };
}

function region(regionKey: string, datasetKey: string) {
  return {
    regionKey, datasetKey, rowAlias: 'row', itemBand: { startRowIndex: 0, endRowIndex: 0 }, maximumRows: 100, overflowPolicy: 'SHIFT_DOWN' as const
  };
}

function rendererCatalogItem(overrides: Partial<ReportRendererCatalogItem> = {}): ReportRendererCatalogItem {
  return {
    rendererKey: 'summary', contractVersion: 'v1', displayName: 'Summary', requiredSlots: [], optionalSlots: [], capabilities: ['SCREEN'], configSchema: {}, defaultConfig: {}, ...overrides
  };
}

function issue(location: string, logicalPath: string[]): ReportValidationIssueView {
  return { code: 'INVALID', message: 'This must not be parsed', location, logicalPath };
}

function catalogDataset(overrides: Partial<ReportCatalogDataset> = {}): ReportCatalogDataset {
  return {
    datasetId: '101', datasetCode: 'sales', datasetName: 'Sales', datasetVersionId: '201', revisionNo: 1, contentDigest: 'a'.repeat(64), maximumRows: 100,
    outputFields: [{ fieldKey: 'amount', valueType: 'NUMBER' }], inputParameters: [], ...overrides
  };
}
