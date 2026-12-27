import type { ReportDefinitionPayload } from '../../../../entities/reporting/definitionTypes';
import type { ReportExpression, ReportScalar } from '../../../../entities/reporting/formulaTypes';
import type { ReportCatalogDataset } from '../../../../shared/api/reportingApi';
import { parseReportExpressionText } from '../../formula-editor/reportExpressionDisplay';
import { createCellAddressIndex } from '../reportDesignerModel';
import type { ReportResourceDiagnostic } from './reportResourceModel';

type DatasetBinding = ReportDefinitionPayload['datasets'][number];

export function createDatasetBinding(catalog: ReportCatalogDataset, datasetKey: string): DatasetBinding {
  return {
    datasetKey,
    datasetVersionId: catalog.datasetVersionId,
    parameterBindings: {},
    selectedFields: [],
    orderBy: [],
    uniqueLookupFields: [],
    maximumRows: catalog.maximumRows
  };
}

export function isUnavailablePinnedDataset(
  binding: DatasetBinding,
  catalogDatasets: readonly ReportCatalogDataset[]
): boolean {
  return Object.prototype.hasOwnProperty.call(binding, 'datasetId')
    || !binding.datasetVersionId
    || !catalogDatasets.some((catalog) => catalog.datasetVersionId === binding.datasetVersionId);
}

export function unavailablePinnedDatasetDiagnostic(
  binding: DatasetBinding,
  catalogDatasets: readonly ReportCatalogDataset[]
): ReportResourceDiagnostic | undefined {
  if (catalogDatasets.some(item => item.datasetVersionId === binding.datasetVersionId && item.boundOnly)) {
    return error(
      'REPORT_DATASET_PINNED_VERSION_UNAVAILABLE',
      `datasets/${binding.datasetKey}/datasetVersionId`,
      `数据集 ${binding.datasetKey} 引用历史版本，请选择已发布版本或解除依赖后移除绑定`
    );
  }
  if (!isUnavailablePinnedDataset(binding, catalogDatasets)) return undefined;
  return error(
    'REPORT_DATASET_PINNED_VERSION_UNAVAILABLE',
    `datasets/${binding.datasetKey}/datasetVersionId`,
    `数据集 ${binding.datasetKey} 已固定版本 ${binding.datasetVersionId} 的目录元数据不可用，无法安全编辑或删除`
  );
}

export function parseDatasetParameterExpression(
  text: string,
  definition: ReportDefinitionPayload,
  sheetKey: string
): ReportExpression {
  return parseReportExpressionText(text, {
    addressIndex: createCellAddressIndex(definition.workbook, sheetKey),
    datasetKeys: definition.datasets.map((dataset) => dataset.datasetKey),
    regionKeys: definition.workbook.sheets.flatMap((sheet) => sheet.repeatRegions.map((region) => region.regionKey))
  });
}

export function datasetBindingDiagnostics(
  binding: DatasetBinding,
  catalog: ReportCatalogDataset,
  definition: ReportDefinitionPayload
): ReportResourceDiagnostic[] {
  const diagnostics: ReportResourceDiagnostic[] = [];
  const location = `datasets/${binding.datasetKey}`;
  const fieldKeys = new Set(catalog.outputFields.map((field) => field.fieldKey));
  const parameterByKey = new Map(catalog.inputParameters.map((parameter) => [parameter.parameterKey, parameter]));

  if (!Number.isInteger(binding.maximumRows) || binding.maximumRows < 1) {
    diagnostics.push(error('REPORT_DATASET_MAXIMUM_ROWS', `${location}/maximumRows`, '最大行数必须是正整数'));
  } else if (binding.maximumRows > catalog.maximumRows) {
    diagnostics.push(error('REPORT_DATASET_MAXIMUM_ROWS', `${location}/maximumRows`, `最大行数不能超过目录上限 ${catalog.maximumRows}`));
  }
  catalog.inputParameters.forEach((parameter) => {
    if (parameter.required && binding.parameterBindings[parameter.parameterKey] === undefined) {
      diagnostics.push(error('REPORT_DATASET_REQUIRED_PARAMETER', `${location}/parameterBindings/${parameter.parameterKey}`, `必填参数 ${parameter.parameterKey} 尚未映射`));
    }
  });
  Object.entries(binding.parameterBindings).forEach(([parameterKey, expression]) => {
    const parameter = parameterByKey.get(parameterKey);
    if (parameter === undefined) {
      diagnostics.push(error('REPORT_DATASET_PARAMETER_NOT_FOUND', `${location}/parameterBindings/${parameterKey}`, `参数 ${parameterKey} 不在当前 Dataset 目录中`));
      return;
    }
    if (expression.type === 'PARAM_REF' && !definition.parameters.some((candidate) => candidate.parameterKey === expression.parameterKey)) {
      diagnostics.push(error('REPORT_DATASET_PARAMETER_REFERENCE_NOT_FOUND', `${location}/parameterBindings/${parameterKey}`, `参数引用 ${expression.parameterKey} 不存在`));
      return;
    }
    const actualType = provenExpressionType(expression, definition);
    if (actualType === 'COMPLEX') {
      diagnostics.push(warning('REPORT_DATASET_PARAMETER_BACKEND_VALIDATION', `${location}/parameterBindings/${parameterKey}`, '保存后由后端校验'));
    } else if (actualType !== undefined && actualType !== parameter.valueType) {
      diagnostics.push(error('REPORT_DATASET_PARAMETER_TYPE_MISMATCH', `${location}/parameterBindings/${parameterKey}`, `参数 ${parameterKey} 需要 ${parameter.valueType} 类型`));
    }
  });
  const selectedKeys = new Set<string>();
  binding.selectedFields.forEach((fieldKey, index) => {
    if (selectedKeys.has(fieldKey)) diagnostics.push(error('REPORT_DATASET_DUPLICATE_SELECTED_FIELD', `${location}/selectedFields/${index}`, `选择字段 ${fieldKey} 重复`));
    selectedKeys.add(fieldKey);
    if (!fieldKeys.has(fieldKey)) diagnostics.push(error('REPORT_DATASET_FIELD_NOT_FOUND', `${location}/selectedFields/${fieldKey}`, `字段 ${fieldKey} 不在当前 Dataset 目录中`));
  });
  const sortKeys = new Set<string>();
  binding.orderBy.forEach((order, index) => {
    if (sortKeys.has(order.fieldKey)) diagnostics.push(error('REPORT_DATASET_DUPLICATE_SORT_FIELD', `${location}/orderBy/${index}`, `排序字段 ${order.fieldKey} 重复`));
    sortKeys.add(order.fieldKey);
    if (!fieldKeys.has(order.fieldKey)) diagnostics.push(error('REPORT_DATASET_FIELD_NOT_FOUND', `${location}/orderBy/${index}/fieldKey`, `字段 ${order.fieldKey} 不在当前 Dataset 目录中`));
  });
  const uniqueKeys = new Set<string>();
  binding.uniqueLookupFields.forEach((fieldKey, index) => {
    if (uniqueKeys.has(fieldKey)) diagnostics.push(error('REPORT_DATASET_DUPLICATE_UNIQUE_FIELD', `${location}/uniqueLookupFields/${index}`, `唯一字段 ${fieldKey} 重复`));
    uniqueKeys.add(fieldKey);
    if (!fieldKeys.has(fieldKey)) diagnostics.push(error('REPORT_DATASET_FIELD_NOT_FOUND', `${location}/uniqueLookupFields/${fieldKey}`, `字段 ${fieldKey} 不在当前 Dataset 目录中`));
  });
  return diagnostics;
}

function provenExpressionType(
  expression: ReportExpression,
  definition: ReportDefinitionPayload
): ReportScalar['type'] | 'COMPLEX' | undefined {
  if (expression.type === 'LITERAL') return expression.value.type;
  if (expression.type === 'PARAM_REF') return definition.parameters.find((parameter) => parameter.parameterKey === expression.parameterKey)?.valueType;
  return 'COMPLEX';
}

function error(code: string, location: string, message: string): ReportResourceDiagnostic {
  return { severity: 'ERROR', code, location, message };
}

function warning(code: string, location: string, message: string): ReportResourceDiagnostic {
  return { severity: 'WARNING', code, location, message };
}
