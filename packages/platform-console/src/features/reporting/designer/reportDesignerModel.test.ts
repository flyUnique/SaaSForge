import { describe, expect, it } from 'vitest';

import type { ReportDefinitionPayload, ReportWorkbookDocument } from '../../../entities/reporting/definitionTypes';
import type { ReportRendererCatalogItem } from '../../../entities/reporting/rendererTypes';
import {
  collectExpressionDependencies,
  createCellAddressIndex,
  selectedCell,
  setCustomPresentation,
  setWorkbookPresentation,
  validateRendererSlotContracts
} from './reportDesignerModel';

describe('reportDesignerModel', () => {
  it('maps semantic cell keys to their A1 editing projection', () => {
    const document = workbook();

    expect(createCellAddressIndex(document, 'summary')).toEqual({
      addressToCellKey: { B4: 'revenue', D4: 'profit', F4: 'profit_rate' },
      cellKeyToAddress: { revenue: 'B4', profit: 'D4', profit_rate: 'F4' }
    });
  });

  it('projects columns beyond Z to multi-letter A1 addresses', () => {
    const document = workbook();
    document.sheets[0].cells.push(cell('far_right', 9, 26));

    expect(createCellAddressIndex(document, 'summary')).toMatchObject({
      addressToCellKey: { AA10: 'far_right' },
      cellKeyToAddress: { far_right: 'AA10' }
    });
  });

  it('returns the selected semantic cell from the active sheet', () => {
    expect(selectedCell(workbook(), 'summary', 'profit_rate')?.cellKey).toBe('profit_rate');
  });

  it('collects nested formula dependencies by semantic keys for highlighting', () => {
    expect(collectExpressionDependencies({
      type: 'FUNCTION_CALL',
      functionKey: 'ROUND',
      arguments: [
        {
          type: 'BINARY',
          operator: 'DIVIDE',
          left: { type: 'CELL_REF', cellKey: 'profit' },
          right: { type: 'CELL_REF', cellKey: 'revenue' }
        },
        {
          type: 'LOOKUP',
          datasetKey: 'sales',
          keyField: 'region',
          valueField: 'target',
          key: { type: 'PARAM_REF', parameterKey: 'region' },
          defaultValue: { type: 'ROW_FIELD_REF', regionKey: 'sales_region', fieldKey: 'fallback_target' }
        }
      ]
    })).toEqual([
      { type: 'CELL', cellKey: 'profit' },
      { type: 'CELL', cellKey: 'revenue' },
      { type: 'DATASET_FIELD', datasetKey: 'sales', fieldKey: 'region' },
      { type: 'DATASET_FIELD', datasetKey: 'sales', fieldKey: 'target' },
      { type: 'PARAMETER', parameterKey: 'region' },
      { type: 'ROW_FIELD', regionKey: 'sales_region', fieldKey: 'fallback_target' }
    ]);
  });

  it('switches between workbook and custom semantic presentations', () => {
    const custom = setCustomPresentation(draft(), renderer());

    expect(custom.presentation).toEqual({
      viewType: 'CUSTOM',
      rendererKey: 'operation_summary',
      rendererContractVersion: 'v1',
      rendererConfig: { layout: 'summary' }
    });
    expect(setWorkbookPresentation(custom).presentation).toEqual({
      viewType: 'WORKBOOK',
      rendererKey: null,
      rendererContractVersion: null,
      rendererConfig: null
    });
  });

  it('keeps unsaved config only when selecting the same renderer version', () => {
    const v2 = { ...renderer(), contractVersion: 'v2', defaultConfig: { density: 'COMFORTABLE' } };
    const existing = {
      ...draft(),
      presentation: {
        viewType: 'CUSTOM' as const,
        rendererKey: 'operation_summary',
        rendererContractVersion: 'v2',
        rendererConfig: { density: 'COMPACT' }
      }
    };

    expect(setCustomPresentation(existing, v2).presentation.rendererConfig).toEqual({ density: 'COMPACT' });
    expect(setCustomPresentation(existing, renderer()).presentation.rendererConfig).toEqual({ layout: 'summary' });
  });

  it('reports missing and incompatible required renderer slots', () => {
    expect(validateRendererSlotContracts(draft(), renderer())).toEqual([
      { severity: 'ERROR', slotKey: 'revenue_table', message: '缺少 Slot revenue_table' }
    ]);

    expect(validateRendererSlotContracts(draft([{ slotKey: 'revenue_table', type: 'SCALAR', cellKey: 'revenue' }]), renderer())).toEqual([
      { severity: 'ERROR', slotKey: 'revenue_table', message: 'Slot revenue_table 类型不兼容: 需要 TABLE，当前为 SCALAR' }
    ]);
  });
});

function draft(resultSlots: ReportDefinitionPayload['resultSlots'] = []): ReportDefinitionPayload {
  return {
    schemaVersion: 1,
    title: '经营日报',
    parameters: [],
    datasets: [],
    workbook: workbook(),
    resultSlots,
    presentation: { viewType: 'WORKBOOK', rendererKey: null, rendererContractVersion: null, rendererConfig: null },
    zoneId: 'Asia/Shanghai',
    locale: 'zh-CN'
  };
}

function renderer(): ReportRendererCatalogItem {
  return {
    rendererKey: 'operation_summary',
    contractVersion: 'v1',
    displayName: '经营日报',
    requiredSlots: [{ slotKey: 'revenue_table', slotType: 'TABLE' }],
    optionalSlots: [],
    capabilities: ['SCREEN'],
    configSchema: {},
    defaultConfig: { layout: 'summary' }
  };
}

function workbook(): ReportWorkbookDocument {
  return {
    sheets: [{
      sheetKey: 'summary',
      title: '汇总',
      cells: [
        cell('revenue', 3, 1),
        cell('profit', 3, 3),
        cell('profit_rate', 3, 5)
      ],
      mergedRanges: [],
      repeatRegions: []
    }]
  };
}

function cell(cellKey: string, rowIndex: number, columnIndex: number) {
  return {
    cellKey,
    position: { sheetKey: 'summary', rowIndex, columnIndex },
    kind: 'FORMULA' as const,
    valueType: 'NUMBER' as const,
    style: {
      bold: false,
      italic: false,
      horizontalAlignment: 'LEFT' as const,
      verticalAlignment: 'TOP' as const,
      border: 'NONE' as const,
      fill: 'NONE' as const,
      visible: true
    }
  };
}
