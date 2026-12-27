import type { DatasetParameterBinding } from '../../../packages/platform-console/src/entities/bi/catalogTypes';
import type {
  BiScalarPayload,
  BiScalarPayloadType
} from '../../../packages/platform-console/src/entities/bi/commonTypes';
import type { ReportDefinitionPayload } from '../../../packages/platform-console/src/entities/reporting/definitionTypes';
import type { ReportPreviewResult } from '../../../packages/platform-console/src/entities/reporting/executionTypes';
import type {
  ReportExpression,
  ReportScalar
} from '../../../packages/platform-console/src/entities/reporting/formulaTypes';
import type { ReportTableView } from '../../../packages/platform-console/src/entities/reporting/snapshotTypes';
import type { ReportCatalogDataset } from '../../../packages/platform-console/src/shared/api/reportingApi';
import {
  datasetParametersFromSchema,
  parameterScalarType
} from '../../../packages/platform-console/src/features/bi/dataset-editor/datasetFormModel';
import { collectExpressionDependencies } from '../../../packages/platform-console/src/features/reporting/designer/reportDesignerModel';
import { datasetResult, outputColumns } from './biFixtures';
import { compareValues, empty } from './reportFormula';
import { MockFailure, type Fields } from './runtime';

type Binding = ReportDefinitionPayload['datasets'][number];
export type ReportDataset = ReturnType<typeof reportDataset>;

const types = {
  STRING: 'TEXT',
  INTEGER: 'NUMBER',
  DECIMAL: 'NUMBER',
  INSTANT: 'DATETIME',
  DATETIME: 'DATETIME',
  BOOLEAN: 'BOOLEAN',
  NULL: 'NULL',
  DATE: 'DATE'
} as const satisfies Record<BiScalarPayloadType, ReportScalar['type']>;

function scalar(input: BiScalarPayload): ReportScalar {
  const type = types[input.type];
  if (type === 'NULL' || input.value === null) return empty;
  if (type === 'BOOLEAN') return { type, value: input.value === true };
  if (type === 'NUMBER') return { type, value: typeof input.value === 'number' ? input.value : String(input.value) };
  return { type, value: String(input.value) };
}

// Match the reporting adapter, including exposed viewer filters and pinned BI versions.
export function reportDataset(
  row: { code: string; name: string; enabled: boolean },
  version: Fields & { versionId: string; revisionNo: number },
  requireQuery: () => void
) {
  const parameters = datasetParametersFromSchema(String(version.parameterSchemaSnapshot));
  const filters = new Map<string, { type: BiScalarPayloadType; required: boolean }>();
  for (const binding of version.bindings as DatasetParameterBinding[]) {
    if (binding.type !== 'VIEWER_FILTER') continue;
    const parameter = parameters.find((item) => item.name === binding.name);
    const key = binding.viewerFilterKey ?? binding.name;
    filters.set(key, {
      type: parameterScalarType(parameter),
      required: Boolean(
        filters.get(key)?.required || (binding.value == null && (binding.required || parameter?.required))
      )
    });
  }
  const catalog: ReportCatalogDataset = {
    datasetId: String(version.datasetId),
    datasetCode: row.code,
    datasetName: row.name,
    datasetVersionId: version.versionId,
    revisionNo: version.revisionNo,
    maximumRows: Number(version.maxRows),
    contentDigest: 'dataset-' + version.versionId,
    inputParameters: Array.from(filters, ([parameterKey, { type, required }]) => ({
      parameterKey,
      valueType: types[type],
      required
    })),
    outputFields: outputColumns(String(version.outputSchemaSnapshot)).map(({ name, type }) => ({
      fieldKey: name,
      valueType: types[type]
    }))
  };

  function read(binding: Binding, values: Record<string, ReportScalar>): ReportTableView {
    if (!row.enabled) throw new MockFailure('关联数据集已停用，请检查 ' + row.name);
    requireQuery();
    const viewerFilterValues: Record<string, BiScalarPayload> = Object.create(null);
    for (const [key, filter] of filters) {
      const input = values[key];
      if (!input || input.type === 'NULL') {
        if (filter.required) throw new MockFailure('请填写数据集的必填参数 ' + key);
        continue;
      }
      if (input.type === 'ERROR' || input.type !== types[filter.type]) throw new MockFailure('请检查参数类型 ' + key);
      viewerFilterValues[key] = { type: filter.type, value: input.value };
    }
    const data = datasetResult(
      { ...version, maxRows: Math.min(binding.maximumRows, catalog.maximumRows) },
      { viewerFilterValues },
      () => new MockFailure('数据集结果超过最大行数，请缩小查询范围或调整数据集上限', 400, 'REPORT_DATASET_ROW_LIMIT')
    );
    const columns = binding.selectedFields.map((columnKey) => ({
      columnKey,
      valueType: catalog.outputFields.find((f) => f.fieldKey === columnKey)!.valueType
    }));
    const rows = data.rows.map((row) => ({
      values: Object.fromEntries(binding.selectedFields.map((key) => [key, scalar(row.values[key])]))
    }));
    rows.sort((a, b) => {
      for (const { fieldKey, direction } of binding.orderBy) {
        const diff = compareValues(a.values[fieldKey], b.values[fieldKey]);
        if (diff !== 0) return direction === 'ASC' ? diff : -diff;
      }
      return 0;
    });
    return { columns, rows, rowCount: String(rows.length) };
  }
  return { catalog, read };
}

export function loadReportTables(
  definition: ReportDefinitionPayload,
  sources: ReportDataset[],
  evaluate: (expression: ReportExpression) => ReportScalar,
  result: ReportPreviewResult,
  validating: boolean
) {
  const tables = new Map<string, ReportTableView>();
  const regions = definition.workbook.sheets.flatMap((sheet) => sheet.repeatRegions);
  for (const binding of definition.datasets) {
    const { datasetKey: key, selectedFields, uniqueLookupFields, orderBy } = binding;
    const source = sources.find(({ catalog }) => catalog.datasetVersionId === binding.datasetVersionId);
    const issue = (code: string, message: string) =>
      result.diagnostics.push({ code, message, location: 'datasets/' + key, logicalPath: ['datasets', key] });
    if (!source) {
      issue('REPORT_DATASET_UNAVAILABLE', '请检查数据集 ' + key + ' 的已发布版本');
      continue;
    }
    const { catalog } = source;
    result.dependencies.push({
      dependencyType: 'BI_DATASET_VERSION',
      resourceId: catalog.datasetVersionId,
      resourceKey: key,
      version: String(catalog.revisionNo),
      contentDigest: catalog.contentDigest
    });
    if (selectedFields.some((field) => !catalog.outputFields.some((f) => f.fieldKey === field))) {
      issue('REPORT_DATASET_SELECTED_FIELD_UNKNOWN', '所选字段已不在数据集 ' + key + ' 中');
      continue;
    }
    if (orderBy.some((rule) => !selectedFields.includes(rule.fieldKey))) {
      issue('REPORT_DATASET_ORDER_FIELD', '排序字段必须在所选字段中');
      continue;
    }
    const boundRegions = regions.filter((region) => region.datasetKey === key);
    const ordered =
      boundRegions.length || definition.resultSlots.some((slot) => slot.type === 'TABLE' && slot.datasetKey === key);
    if (ordered && (!orderBy.length || !uniqueLookupFields.includes(orderBy[orderBy.length - 1].fieldKey)))
      issue('REPORT_DATASET_NONDETERMINISTIC_ORDER', '数据集 ' + key + ' 的最后一个排序字段必须是唯一查找字段');
    for (const region of boundRegions) {
      const regionIssue = (code: string, message: string) =>
        result.diagnostics.push({ code, message, location: region.regionKey, logicalPath: [region.regionKey] });
      if (
        !region.rowKeyField ||
        !selectedFields.includes(region.rowKeyField) ||
        !uniqueLookupFields.includes(region.rowKeyField)
      )
        regionIssue('REPORT_REPEAT_ROW_KEY', '请为重复区域 ' + region.regionKey + ' 选择唯一的行键字段');
      if (region.groupByField && !selectedFields.includes(region.groupByField))
        regionIssue(
          'REPORT_GROUP_BY_FIELD',
          '重复区域 ' + region.regionKey + ' 的分组字段 ' + region.groupByField + ' 不在所选字段中，请重新选择'
        );
    }
    if (
      Object.values(binding.parameterBindings).some((expression) =>
        collectExpressionDependencies(expression).some((dependency) => dependency.type !== 'PARAMETER')
      )
    ) {
      issue('REPORT_DATASET_PARAMETER_DEPENDENCY', '数据集输入不能引用单元格或其他数据集，请使用常量或报表参数');
      continue;
    }
    if (validating) {
      tables.set(key, { columns: [], rows: [], rowCount: '0' });
    } else {
      const params = Object.fromEntries(
        Object.entries(binding.parameterBindings).map(([k, expr]) => [k, evaluate(expr)])
      );
      tables.set(key, source.read(binding, params));
      result.datasetExecutionStamps[key] = catalog.contentDigest;
    }
  }
  return tables;
}
