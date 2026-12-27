import type { BiDatasetQueryColumn, BiDatasetVersion } from '../../../entities/bi/catalogTypes';
import type { BiScalarType } from '../../../entities/bi/commonTypes';
import type {
  BiDimensionSemanticType,
  BiDimensionValueType,
  BiFilterOperator,
  BiMetricAggregation,
  BiMetricEmptyValuePolicy,
  BiTimeGranularity,
  CreateDimensionPayload,
  CreateMetricPayload
} from '../../../entities/bi/visualizationTypes';
import { BiFieldError } from '../resource-editor/biEditorFields';
import { datasetColumnsFromOutputSchema } from '../dataset-editor/datasetFormModel';

export type DimensionFormValues = {
  code: string;
  name: string;
  description?: string;
  datasetId: string;
  sourceColumn: string;
  valueType: BiDimensionValueType;
  semanticType: BiDimensionSemanticType;
  temporalSemantics?: string;
  timeGranularities: BiTimeGranularity[];
  filterOperators: BiFilterOperator[];
  analysisTimeZone?: string;
};

export type MetricFormValues = {
  code: string;
  name: string;
  description?: string;
  datasetId: string;
  sourceColumn?: string;
  aggregation: BiMetricAggregation;
  resultType: BiScalarType;
  emptyValuePolicy: BiMetricEmptyValuePolicy;
};

export const metricAggregationOptions: BiMetricAggregation[] = [
  'SUM',
  'COUNT_ROWS',
  'COUNT',
  'COUNT_DISTINCT',
  'AVG',
  'MIN',
  'MAX'
];

export function datasetOutputColumns(datasetVersion: BiDatasetVersion): BiDatasetQueryColumn[] {
  return datasetColumnsFromOutputSchema(datasetVersion.outputSchemaSnapshot);
}

export function newDimensionValues(
  datasetVersion: BiDatasetVersion,
  values: Partial<DimensionFormValues> = {}
): DimensionFormValues {
  const valueType = values.valueType ?? 'STRING';
  const semanticType = values.semanticType ?? 'CATEGORY';
  const isTime = semanticType === 'TIME';
  return {
    code: values.code ?? '',
    name: values.name ?? '',
    description: values.description,
    datasetId: datasetVersion.datasetId,
    sourceColumn: values.sourceColumn ?? datasetOutputColumns(datasetVersion)[0]?.name ?? '',
    valueType,
    semanticType,
    temporalSemantics: 'ISO_V1',
    timeGranularities: values.timeGranularities ?? (isTime ? ['DAY'] : []),
    filterOperators: values.filterOperators ?? ['EQ', 'IN'],
    analysisTimeZone: isTime && valueType === 'DATETIME'
      ? values.analysisTimeZone
      : undefined
  };
}

export function compatibleDimensionOperators(valueType: BiDimensionValueType, operators: BiFilterOperator[]): BiFilterOperator[] {
  if (valueType !== 'STRING' && valueType !== 'BOOLEAN') return operators;
  const compatible = operators.filter(operator => operator === 'EQ' || operator === 'IN' || operator === 'IS_NULL');
  return compatible.length ? compatible : ['EQ', 'IN'];
}

function sourceColumnIssue(source?: string) {
  if (!source?.trim()) return new BiFieldError('sourceColumn', '请选择来源列');
  if (source.trim() !== source || source.length > 128) {
    return new BiFieldError('sourceColumn', '请选择不含首尾空格且长度不超过 128 个字符的来源列');
  }
}

export function toDimensionDraftPayload(values: DimensionFormValues): CreateDimensionPayload {
  const issue = sourceColumnIssue(values.sourceColumn);
  if (issue) throw issue;
  const isTime = values.semanticType === 'TIME';
  const zone = values.analysisTimeZone?.trim();
  if (isTime && values.valueType !== 'DATE' && values.valueType !== 'DATETIME') {
    throw new BiFieldError('valueType', '时间维度的值类型必须是 DATE 或 DATETIME');
  }
  if (isTime && values.valueType === 'DATETIME') {
    if (!zone) throw new BiFieldError('analysisTimeZone', '请显式选择分析时区');
    // The service owns the ISO_V1 catalog. Only reject invalid syntax and fixed offsets here.
    if (!/^[A-Za-z][A-Za-z0-9_+./-]{0,63}$/.test(zone) || /^(?:GMT|UTC?)[-+]/.test(zone)) {
      throw new BiFieldError('analysisTimeZone', '请输入有效的 IANA 时区，例如 Asia/Shanghai 或 UTC');
    }
  } else if (zone) {
    throw new BiFieldError('analysisTimeZone', '日历日期和分类维度不支持分析时区');
  }
  return {
    code: values.code.trim(),
    name: values.name.trim(),
    description: values.description?.trim() || undefined,
    datasetId: values.datasetId,
    sourceColumn: values.sourceColumn,
    valueType: values.valueType,
    semanticType: values.semanticType,
    temporalSemantics: 'ISO_V1',
    timeGranularities: values.timeGranularities,
    filterOperators: compatibleDimensionOperators(values.valueType, values.filterOperators),
    analysisTimeZone: zone || undefined
  };
}

export function metricEmptyValuePolicy(aggregation: BiMetricAggregation): BiMetricEmptyValuePolicy {
  return aggregation === 'AVG' || aggregation === 'MIN' || aggregation === 'MAX' ? 'NULL' : 'ZERO';
}

export function fixedMetricResultType(aggregation: BiMetricAggregation): BiScalarType | undefined {
  if (aggregation === 'AVG') return 'DECIMAL';
  if (aggregation === 'COUNT' || aggregation === 'COUNT_ROWS' || aggregation === 'COUNT_DISTINCT') return 'INTEGER';
}

export function metricFormIssue(values: MetricFormValues) {
  if (values.aggregation !== 'COUNT_ROWS') {
    const issue = sourceColumnIssue(values.sourceColumn);
    if (issue) return issue;
  }
  const fixed = fixedMetricResultType(values.aggregation);
  if (fixed && values.resultType !== fixed) {
    return new BiFieldError('resultType', fixed === 'INTEGER' ? '计数指标必须使用 INTEGER 结果类型' : 'AVG 必须使用 DECIMAL 结果类型');
  }
  if (values.resultType !== 'INTEGER' && values.resultType !== 'DECIMAL') {
    return new BiFieldError('resultType', '指标结果类型必须是 INTEGER 或 DECIMAL');
  }
}

export function toMetricDraftPayload(values: MetricFormValues): CreateMetricPayload {
  const base = {
    code: values.code.trim(),
    name: values.name.trim(),
    description: values.description?.trim() || undefined,
    datasetId: values.datasetId,
    aggregation: values.aggregation,
    resultType: values.resultType,
    emptyValuePolicy: metricEmptyValuePolicy(values.aggregation)
  };
  if (values.aggregation === 'COUNT_ROWS') {
    return base;
  }
  return {
    ...base,
    sourceColumn: values.sourceColumn
  };
}
