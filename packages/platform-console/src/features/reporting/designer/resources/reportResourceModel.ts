import type { ReportDefinitionPayload, ReportValidationIssueView } from '../../../../entities/reporting/definitionTypes';
import type { ReportExpression } from '../../../../entities/reporting/formulaTypes';
import type { ReportRendererCatalogItem } from '../../../../entities/reporting/rendererTypes';
import type { ReportCatalogDataset } from '../../../../shared/api/reportingApi';
import { formatCellAddress } from '../../formula-editor/a1Projection';
import { validateRendererSlotContracts } from '../reportDesignerModel';
import { validateRendererConfig } from '../rendererConfigSchemaModel';
import { datasetBindingDiagnostics, unavailablePinnedDatasetDiagnostic } from './reportDatasetBindingModel';
import { validateResultSlotGraph } from './reportResultSlotModel';

export type ReportResourceTarget =
  | { type: 'PARAMETER'; key: string }
  | { type: 'DATASET'; key: string }
  | { type: 'SLOT'; key: string };

export const resourceTypeLabels = { PARAMETER: '参数', DATASET: '数据集', SLOT: '结果槽位' } as const;

export type ReportWorkbookReference = { type: 'CELL' | 'REGION'; sheetKey: string; key: string };

export function workbookReference(location: string): ReportWorkbookReference | undefined {
  const [root, group, sheetKey, section, key] = location.split('/');
  if (root !== 'workbook' || group !== 'sheets' || !sheetKey || !key) return undefined;
  if (section === 'cells') return { type: 'CELL', sheetKey, key };
  if (section === 'repeatRegions') return { type: 'REGION', sheetKey, key };
  return undefined;
}

export type ReportResourceReference = { location: string; label: string };

export type ReportResourceDiagnostic = {
  severity: 'ERROR' | 'WARNING';
  code: string;
  location: string;
  message: string;
};

export type RendererCatalogStatus = 'LOADING' | 'READY' | 'ERROR';

export class ReportResourceInUseError extends Error {
  constructor(public readonly references: ReportResourceReference[]) {
    super(references.map((reference) => reference.label).join('；'));
    this.name = 'ReportResourceInUseError';
  }
}

export type DatasetReconciliation = {
  binding: ReportDefinitionPayload['datasets'][number];
  missingFields: string[];
  missingParameterKeys: string[];
};

const resourceKeyPattern = /^[a-z][a-z0-9_]{0,63}$/;

export function reportKeyError(key: string, label: string): string | undefined {
  if (!resourceKeyPattern.test(key)) return label + '必须匹配 [a-z][a-z0-9_]{0,63}';
}

export function validateReportResourceKey(
  key: string,
  existingKeys: readonly string[],
  originalKey?: string
): string | undefined {
  const error = reportKeyError(key, '资源键');
  if (error) return error;
  if (key !== originalKey && existingKeys.includes(key)) {
    return `资源键 ${key} 已存在`;
  }
  return undefined;
}

export function collectReportResourceReferences(
  definition: ReportDefinitionPayload,
  target: ReportResourceTarget,
  renderer?: ReportRendererCatalogItem
): ReportResourceReference[] {
  const references: ReportResourceReference[] = [];
  const add = (location: string, label: string) => references.push({ location, label });

  definition.datasets.forEach((dataset) => {
    Object.entries(dataset.parameterBindings).forEach(([parameterKey, expression]) => {
      collectExpressionReferences(
        expression,
        `datasets/${dataset.datasetKey}/parameterBindings/${parameterKey}`,
        target,
        (path, label) => add(path, `数据集 ${dataset.datasetKey} 的参数 ${parameterKey} ${label}`)
      );
    });
  });

  definition.workbook.sheets.forEach((sheet) => {
    sheet.repeatRegions.forEach((region) => {
      if (target.type === 'DATASET' && region.datasetKey === target.key) {
        add(
          `workbook/sheets/${sheet.sheetKey}/repeatRegions/${region.regionKey}`,
          `“${sheet.title}”中的重复区域 ${region.regionKey} 引用了数据集 ${target.key}`
        );
      }
    });
    sheet.cells.forEach((cell) => {
      collectExpressionReferences(
        cell.expression,
        `workbook/sheets/${sheet.sheetKey}/cells/${cell.cellKey}/expression`,
        target,
        (path, label) => add(path, `“${sheet.title}”中的 ${formatCellAddress(cell.position)} ${label}`)
      );
    });
  });

  definition.resultSlots.forEach((slot) => {
    if (target.type === 'DATASET' && slot.type === 'TABLE' && 'datasetKey' in slot && slot.datasetKey === target.key) {
      add(`resultSlots/${slot.slotKey}`, `表格槽位 ${slot.slotKey} 引用了数据集 ${target.key}`);
    }
    if (target.type === 'SLOT' && slot.type === 'TABLE' && 'sourceSlotKey' in slot && slot.sourceSlotKey === target.key) {
      add(`resultSlots/${slot.slotKey}/sourceSlotKey`, `槽位 ${slot.slotKey} 引用了槽位 ${target.key}`);
    }
    if (target.type === 'SLOT' && slot.type === 'CHART' && slot.chartSpec.tableSlotKey === target.key) {
      add(
        `resultSlots/${slot.slotKey}/chartSpec/tableSlotKey`,
        `图表槽位 ${slot.slotKey} 引用了槽位 ${target.key}`
      );
    }
  });

  if (target.type === 'SLOT' && renderer !== undefined) {
    renderer.requiredSlots.forEach((slot) => {
      if (slot.slotKey === target.key) {
        add(`renderer/requiredSlots/${slot.slotKey}`, `当前自定义页面需要槽位 ${target.key}`);
      }
    });
  }

  return references;
}

export function removeReportResource(
  definition: ReportDefinitionPayload,
  target: ReportResourceTarget,
  renderer?: ReportRendererCatalogItem
): ReportDefinitionPayload {
  throwIfReferenced(definition, target, renderer);
  switch (target.type) {
    case 'PARAMETER':
      return definition.parameters.some((parameter) => parameter.parameterKey === target.key)
        ? { ...definition, parameters: definition.parameters.filter((parameter) => parameter.parameterKey !== target.key) }
        : definition;
    case 'DATASET':
      return definition.datasets.some((dataset) => dataset.datasetKey === target.key)
        ? { ...definition, datasets: definition.datasets.filter((dataset) => dataset.datasetKey !== target.key) }
        : definition;
    case 'SLOT':
      return definition.resultSlots.some((slot) => slot.slotKey === target.key)
        ? { ...definition, resultSlots: definition.resultSlots.filter((slot) => slot.slotKey !== target.key) }
        : definition;
  }
}

export function renameReportResource(
  definition: ReportDefinitionPayload,
  target: ReportResourceTarget,
  nextKey: string,
  renderer?: ReportRendererCatalogItem
): ReportDefinitionPayload {
  throwIfReferenced(definition, target, renderer);
  const validationError = validateReportResourceKey(nextKey, keysFor(definition, target.type), target.key);
  if (validationError !== undefined) {
    throw new Error(validationError);
  }
  switch (target.type) {
    case 'PARAMETER':
      return definition.parameters.some((parameter) => parameter.parameterKey === target.key)
        ? {
          ...definition,
          parameters: definition.parameters.map((parameter) => parameter.parameterKey === target.key
            ? { ...parameter, parameterKey: nextKey }
            : parameter)
        }
        : definition;
    case 'DATASET':
      return definition.datasets.some((dataset) => dataset.datasetKey === target.key)
        ? {
          ...definition,
          datasets: definition.datasets.map((dataset) => dataset.datasetKey === target.key
            ? { ...dataset, datasetKey: nextKey }
            : dataset)
        }
        : definition;
    case 'SLOT':
      return definition.resultSlots.some((slot) => slot.slotKey === target.key)
        ? {
          ...definition,
          resultSlots: definition.resultSlots.map((slot) => slot.slotKey === target.key
            ? { ...slot, slotKey: nextKey }
            : slot)
        }
        : definition;
  }
}

export function unusedReportResourceDiagnostics(
  definition: ReportDefinitionPayload,
  renderer?: ReportRendererCatalogItem
): ReportResourceDiagnostic[] {
  return [
    ...definition.parameters.flatMap((parameter) => unusedDiagnostic(
      definition,
      { type: 'PARAMETER', key: parameter.parameterKey },
      undefined,
      'REPORT_UNUSED_PARAMETER',
      `parameters/${parameter.parameterKey}`,
      `参数 ${parameter.parameterKey} 未被引用`
    )),
    ...definition.datasets.flatMap((dataset) => unusedDiagnostic(
      definition,
      { type: 'DATASET', key: dataset.datasetKey },
      undefined,
      'REPORT_UNUSED_DATASET',
      `datasets/${dataset.datasetKey}`,
      `数据集 ${dataset.datasetKey} 未被引用`
    )),
    ...definition.resultSlots.flatMap((slot) => unusedSlotDiagnostic(definition, slot.slotKey, renderer))
  ];
}

export function selectedRenderer(definition: ReportDefinitionPayload, rendererCatalog: ReportRendererCatalogItem[]): ReportRendererCatalogItem | undefined {
  return definition.presentation.viewType === 'CUSTOM'
    ? rendererCatalog.find((renderer) => renderer.rendererKey === definition.presentation.rendererKey
      && renderer.contractVersion === definition.presentation.rendererContractVersion)
    : undefined;
}

export function reportResourceDiagnostics(
  definition: ReportDefinitionPayload,
  catalogDatasets: readonly ReportCatalogDataset[],
  renderer?: ReportRendererCatalogItem,
  rendererCatalogStatus: RendererCatalogStatus = 'READY',
  checkingDatasets = false
): ReportResourceDiagnostic[] {
  return uniqueDiagnostics([
    ...unusedReportResourceDiagnostics(definition, renderer),
    ...definition.datasets.flatMap((dataset) => {
      const catalog = catalogDatasets.find((candidate) => candidate.datasetVersionId === dataset.datasetVersionId);
      const unavailable = checkingDatasets ? undefined : unavailablePinnedDatasetDiagnostic(dataset, catalogDatasets);
      return [
        ...(unavailable === undefined ? [] : [unavailable]),
        ...(catalog === undefined ? [] : datasetBindingDiagnostics(dataset, catalog, definition))
      ];
    }),
    ...validateResultSlotGraph(definition.resultSlots, definition, catalogDatasets),
    ...rendererCatalogDiagnostics(definition, renderer, rendererCatalogStatus),
    ...(renderer === undefined ? [] : validateRendererSlotContracts(definition, renderer).map((diagnostic) => ({
      severity: diagnostic.severity,
      code: diagnostic.severity === 'ERROR' ? 'REPORT_RENDERER_REQUIRED_SLOT' : 'REPORT_RENDERER_OPTIONAL_SLOT',
      location: `resultSlots/${diagnostic.slotKey}`,
      message: diagnostic.message
    }))),
    ...(renderer === undefined ? [] : validateRendererConfig(renderer.configSchema, definition.presentation.rendererConfig ?? {}).map((issue) => ({
      severity: 'ERROR' as const,
      code: 'REPORT_RENDERER_CONFIG_INVALID',
      location: issue.path === '' ? 'presentation/rendererConfig' : `presentation/rendererConfig/${issue.path.replace(/\./g, '/')}`,
      message: issue.message
    })))
  ]);
}

function rendererCatalogDiagnostics(
  definition: ReportDefinitionPayload,
  renderer: ReportRendererCatalogItem | undefined,
  status: RendererCatalogStatus
): ReportResourceDiagnostic[] {
  if (definition.presentation.viewType !== 'CUSTOM') return [];
  if (status === 'LOADING') {
    return [{
      severity: 'ERROR', code: 'REPORT_RENDERER_CATALOG_LOADING', location: 'presentation',
      message: 'Renderer 目录正在加载，暂时无法发布自定义视图'
    }];
  }
  if (status === 'ERROR') {
    return [{
      severity: 'ERROR', code: 'REPORT_RENDERER_CATALOG_UNAVAILABLE', location: 'presentation',
      message: 'Renderer 目录加载失败，暂时无法发布自定义视图'
    }];
  }
  return renderer === undefined
    ? [{
      severity: 'ERROR', code: 'REPORT_RENDERER_IDENTITY_MISSING', location: 'presentation',
      message: '当前 Renderer 身份不在目录中，无法发布'
    }]
    : [];
}

export function resourceTargetFromValidationIssue(
  issue: ReportValidationIssueView
): ReportResourceTarget | undefined {
  const fromLogicalPath = structuredResourceTarget(issue.logicalPath);
  const fromLocation = structuredResourceTarget(issue.location.split('/').filter(Boolean));
  if (fromLogicalPath === undefined || fromLocation === undefined) {
    return undefined;
  }
  return fromLogicalPath.type === fromLocation.type && fromLogicalPath.key === fromLocation.key
    ? fromLogicalPath
    : undefined;
}

export function reconcileDatasetBinding(
  binding: ReportDefinitionPayload['datasets'][number],
  catalog: ReportCatalogDataset
): DatasetReconciliation {
  const availableFields = new Set(catalog.outputFields.map((field) => field.fieldKey));
  const missingFields = uniqueInOrder([
    ...binding.selectedFields,
    ...binding.orderBy.map((order) => order.fieldKey),
    ...binding.uniqueLookupFields
  ].filter((fieldKey) => !availableFields.has(fieldKey)));
  const availableParameterKeys = new Set(catalog.inputParameters.map((parameter) => parameter.parameterKey));
  const missingParameterKeys = Object.keys(binding.parameterBindings)
    .filter((parameterKey) => !availableParameterKeys.has(parameterKey));

  return {
    binding: {
      ...binding,
      parameterBindings: { ...binding.parameterBindings },
      selectedFields: [...binding.selectedFields],
      orderBy: binding.orderBy.map((order) => ({ ...order })),
      uniqueLookupFields: [...binding.uniqueLookupFields]
    },
    missingFields,
    missingParameterKeys
  };
}

function collectExpressionReferences(
  expression: ReportExpression | null | undefined,
  location: string,
  target: ReportResourceTarget,
  add: (location: string, label: string) => void
): void {
  if (expression === null || expression === undefined) return;
  switch (expression.type) {
    case 'LITERAL':
    case 'CELL_REF':
    case 'ROW_FIELD_REF':
    case 'METRIC_REF':
    case 'NODE_REF':
      return;
    case 'PARAM_REF':
      if (target.type === 'PARAMETER' && expression.parameterKey === target.key) {
        add(location, `引用了参数 ${target.key}`);
      }
      return;
    case 'DATASET_FIELD_REF':
      if (target.type === 'DATASET' && expression.datasetKey === target.key) {
        add(location, `引用了数据集 ${target.key}`);
      }
      return;
    case 'UNARY':
      collectExpressionReferences(expression.operand, `${location}/operand`, target, add);
      return;
    case 'BINARY':
      collectExpressionReferences(expression.left, `${location}/left`, target, add);
      collectExpressionReferences(expression.right, `${location}/right`, target, add);
      return;
    case 'FUNCTION_CALL':
      expression.arguments.forEach((argument, index) => {
        collectExpressionReferences(argument, `${location}/arguments/${index}`, target, add);
      });
      return;
    case 'CONDITIONAL':
      collectExpressionReferences(expression.condition, `${location}/condition`, target, add);
      collectExpressionReferences(expression.whenTrue, `${location}/whenTrue`, target, add);
      collectExpressionReferences(expression.whenFalse, `${location}/whenFalse`, target, add);
      return;
    case 'AGGREGATE':
      collectExpressionReferences(expression.expression, `${location}/expression`, target, add);
      return;
    case 'LOOKUP':
      if (target.type === 'DATASET' && expression.datasetKey === target.key) {
        add(location, `查找时引用了数据集 ${target.key}`);
      }
      collectExpressionReferences(expression.key, `${location}/key`, target, add);
      collectExpressionReferences(expression.defaultValue, `${location}/defaultValue`, target, add);
      return;
    case 'INDEXED_LOOKUP':
      collectExpressionReferences(expression.key, `${location}/key`, target, add);
      collectExpressionReferences(expression.defaultValue, `${location}/defaultValue`, target, add);
      return;
  }
}

function throwIfReferenced(
  definition: ReportDefinitionPayload,
  target: ReportResourceTarget,
  renderer?: ReportRendererCatalogItem
): void {
  const references = collectReportResourceReferences(definition, target, renderer);
  if (references.length > 0) throw new ReportResourceInUseError(references);
}

function keysFor(definition: ReportDefinitionPayload, type: ReportResourceTarget['type']): readonly string[] {
  switch (type) {
    case 'PARAMETER': return definition.parameters.map((parameter) => parameter.parameterKey);
    case 'DATASET': return definition.datasets.map((dataset) => dataset.datasetKey);
    case 'SLOT': return definition.resultSlots.map((slot) => slot.slotKey);
  }
}

function unusedDiagnostic(
  definition: ReportDefinitionPayload,
  target: ReportResourceTarget,
  renderer: ReportRendererCatalogItem | undefined,
  code: string,
  location: string,
  message: string
): ReportResourceDiagnostic[] {
  return collectReportResourceReferences(definition, target, renderer).length === 0
    ? [{ severity: 'WARNING', code, location, message }]
    : [];
}

function unusedSlotDiagnostic(
  definition: ReportDefinitionPayload,
  slotKey: string,
  renderer: ReportRendererCatalogItem | undefined
): ReportResourceDiagnostic[] {
  if (definition.presentation.viewType === 'WORKBOOK') return [];
  const target: ReportResourceTarget = { type: 'SLOT', key: slotKey };
  const referenced = collectReportResourceReferences(definition, target, renderer).length > 0;
  const rendererOptional = renderer?.optionalSlots.some((slot) => slot.slotKey === slotKey) ?? false;
  return referenced || rendererOptional
    ? []
    : [{
      severity: 'WARNING',
      code: 'REPORT_UNUSED_SLOT',
      location: `resultSlots/${slotKey}`,
      message: `结果槽位 ${slotKey} 未被引用`
    }];
}

export function structuredResourceTarget(path: readonly string[]): ReportResourceTarget | undefined {
  const [group, key] = path;
  if (key === undefined || key === '') return undefined;
  switch (group) {
    case 'parameters': return { type: 'PARAMETER', key };
    case 'datasets': return { type: 'DATASET', key };
    case 'resultSlots': return { type: 'SLOT', key };
    default: return undefined;
  }
}

function uniqueDiagnostics(diagnostics: readonly ReportResourceDiagnostic[]): ReportResourceDiagnostic[] {
  const seen = new Set<string>();
  return diagnostics.filter((diagnostic) => {
    const identity = `${diagnostic.severity}/${diagnostic.code}/${diagnostic.location}`;
    if (seen.has(identity)) return false;
    seen.add(identity);
    return true;
  });
}

function uniqueInOrder(values: readonly string[]): string[] {
  return [...new Set(values)];
}
