import type { ReportCellDefinition, ReportDefinitionPayload, ReportWorkbookDocument } from '../../../entities/reporting/definitionTypes';
import type { ReportExpression } from '../../../entities/reporting/formulaTypes';
import type { ReportRendererCatalogItem } from '../../../entities/reporting/rendererTypes';
import { formatCellAddress, type ReportCellAddressIndex } from '../formula-editor/a1Projection';

export type ReportRendererSlotDiagnostic = {
  severity: 'ERROR' | 'WARNING';
  slotKey: string;
  message: string;
};

export type ReportExpressionDependency =
  | { type: 'CELL'; cellKey: string }
  | { type: 'PARAMETER'; parameterKey: string }
  | { type: 'DATASET_FIELD'; datasetKey: string; fieldKey: string }
  | { type: 'ROW_FIELD'; regionKey?: string | null; fieldKey: string }
  | { type: 'METRIC'; metricId?: string | number | null; metricVersionId?: string | number | null }
  | { type: 'NODE'; nodeKey: string }
  | { type: 'LOOKUP_INDEX'; indexKey: string };

export type ReportCellLocation = {
  sheetKey: string;
  cell: ReportCellDefinition;
};

export function setWorkbookPresentation(draft: ReportDefinitionPayload): ReportDefinitionPayload {
  return {
    ...draft,
    presentation: {
      viewType: 'WORKBOOK',
      rendererKey: null,
      rendererContractVersion: null,
      rendererConfig: null
    }
  };
}

export function setCustomPresentation(
  draft: ReportDefinitionPayload,
  renderer: ReportRendererCatalogItem
): ReportDefinitionPayload {
  const rendererConfig = draft.presentation.viewType === 'CUSTOM'
    && draft.presentation.rendererKey === renderer.rendererKey
    && draft.presentation.rendererContractVersion === renderer.contractVersion
    ? draft.presentation.rendererConfig
    : { ...renderer.defaultConfig };
  return {
    ...draft,
    presentation: {
      viewType: 'CUSTOM',
      rendererKey: renderer.rendererKey,
      rendererContractVersion: renderer.contractVersion,
      rendererConfig
    }
  };
}

export function validateRendererSlotContracts(
  draft: ReportDefinitionPayload,
  renderer: ReportRendererCatalogItem
): ReportRendererSlotDiagnostic[] {
  return [
    ...validateSlotContracts(draft, renderer.requiredSlots, 'ERROR'),
    ...validateSlotContracts(draft, renderer.optionalSlots, 'WARNING')
  ];
}

export function createCellAddressIndex(document: ReportWorkbookDocument, sheetKey: string): ReportCellAddressIndex {
  const sheet = document.sheets.find((candidate) => candidate.sheetKey === sheetKey);
  if (sheet === undefined) {
    return { addressToCellKey: {}, cellKeyToAddress: {} };
  }
  const addressToCellKey: Record<string, string> = {};
  const cellKeyToAddress: Record<string, string> = {};
  sheet.cells.forEach((cell) => {
    const address = formatCellAddress(cell.position);
    addressToCellKey[address] = cell.cellKey;
    cellKeyToAddress[cell.cellKey] = address;
  });
  return { addressToCellKey, cellKeyToAddress };
}

export function selectedCell(
  document: ReportWorkbookDocument,
  sheetKey: string | undefined,
  cellKey: string | undefined
): ReportCellDefinition | undefined {
  return document.sheets.find((sheet) => sheet.sheetKey === sheetKey)?.cells.find((cell) => cell.cellKey === cellKey);
}

export function findCellByKey(document: ReportWorkbookDocument, cellKey: string): ReportCellLocation | undefined {
  for (const sheet of document.sheets) {
    const cell = sheet.cells.find((candidate) => candidate.cellKey === cellKey);
    if (cell !== undefined) {
      return { sheetKey: sheet.sheetKey, cell };
    }
  }
  return undefined;
}

export function collectExpressionDependencies(expression: ReportExpression | null | undefined): ReportExpressionDependency[] {
  const dependencies: ReportExpressionDependency[] = [];
  const seen = new Set<string>();

  function add(dependency: ReportExpressionDependency) {
    const key = dependencyIdentity(dependency);
    if (seen.has(key)) {
      return;
    }
    seen.add(key);
    dependencies.push(dependency);
  }

  function visit(current: ReportExpression | null | undefined) {
    if (current === null || current === undefined) {
      return;
    }
    switch (current.type) {
      case 'LITERAL':
        return;
      case 'PARAM_REF':
        add({ type: 'PARAMETER', parameterKey: current.parameterKey });
        return;
      case 'CELL_REF':
        add({ type: 'CELL', cellKey: current.cellKey });
        return;
      case 'ROW_FIELD_REF':
        add({ type: 'ROW_FIELD', regionKey: current.regionKey, fieldKey: current.fieldKey });
        return;
      case 'DATASET_FIELD_REF':
        add({ type: 'DATASET_FIELD', datasetKey: current.datasetKey, fieldKey: current.fieldKey });
        return;
      case 'METRIC_REF':
        add({ type: 'METRIC', metricId: current.metricId, metricVersionId: current.metricVersionId });
        return;
      case 'UNARY':
        visit(current.operand);
        return;
      case 'BINARY':
        visit(current.left);
        visit(current.right);
        return;
      case 'FUNCTION_CALL':
        current.arguments.forEach(visit);
        return;
      case 'CONDITIONAL':
        visit(current.condition);
        visit(current.whenTrue);
        visit(current.whenFalse);
        return;
      case 'AGGREGATE':
        visit(current.expression);
        return;
      case 'LOOKUP':
        add({ type: 'DATASET_FIELD', datasetKey: current.datasetKey, fieldKey: current.keyField });
        add({ type: 'DATASET_FIELD', datasetKey: current.datasetKey, fieldKey: current.valueField });
        visit(current.key);
        visit(current.defaultValue);
        return;
      case 'NODE_REF':
        add({ type: 'NODE', nodeKey: current.nodeKey });
        return;
      case 'INDEXED_LOOKUP':
        add({ type: 'LOOKUP_INDEX', indexKey: current.indexKey });
        visit(current.key);
        visit(current.defaultValue);
        return;
    }
  }

  visit(expression);
  return dependencies;
}

function validateSlotContracts(
  draft: ReportDefinitionPayload,
  contracts: ReportRendererCatalogItem['requiredSlots'],
  severity: ReportRendererSlotDiagnostic['severity']
): ReportRendererSlotDiagnostic[] {
  return contracts.flatMap((contract) => {
    const slot = draft.resultSlots.find((candidate) => candidate.slotKey === contract.slotKey);
    if (slot === undefined) {
      return severity === 'ERROR' ? [{ severity, slotKey: contract.slotKey, message: `缺少 Slot ${contract.slotKey}` }] : [];
    }
    if (slot.type === contract.slotType) return [];
    return [{
      severity,
      slotKey: contract.slotKey,
      message: `Slot ${contract.slotKey} 类型不兼容: 需要 ${contract.slotType}，当前为 ${slot.type}`
    }];
  });
}

function dependencyIdentity(dependency: ReportExpressionDependency): string {
  switch (dependency.type) {
    case 'CELL':
      return `CELL:${dependency.cellKey}`;
    case 'PARAMETER':
      return `PARAMETER:${dependency.parameterKey}`;
    case 'DATASET_FIELD':
      return `DATASET_FIELD:${dependency.datasetKey}:${dependency.fieldKey}`;
    case 'ROW_FIELD':
      return `ROW_FIELD:${dependency.regionKey ?? ''}:${dependency.fieldKey}`;
    case 'METRIC':
      return `METRIC:${dependency.metricId ?? ''}:${dependency.metricVersionId ?? ''}`;
    case 'NODE':
      return `NODE:${dependency.nodeKey}`;
    case 'LOOKUP_INDEX':
      return `LOOKUP_INDEX:${dependency.indexKey}`;
  }
}
