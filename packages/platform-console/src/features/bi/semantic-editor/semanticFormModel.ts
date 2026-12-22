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

export function toDimensionDraftPayload(values: DimensionFormValues): CreateDimensionPayload {
  const isTime = values.semanticType === 'TIME';
  if (isTime && values.valueType === 'DATETIME' && !values.analysisTimeZone?.trim()) throw new Error('请显式选择分析时区');
  if (!(isTime && values.valueType === 'DATETIME') && values.analysisTimeZone?.trim()) throw new Error('日历日期和分类维度不支持分析时区');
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
    analysisTimeZone: isTime && values.valueType === 'DATETIME'
      ? values.analysisTimeZone?.trim()
      : undefined
  };
}

export function metricEmptyValuePolicy(aggregation: BiMetricAggregation): BiMetricEmptyValuePolicy {
  return aggregation === 'AVG' || aggregation === 'MIN' || aggregation === 'MAX' ? 'NULL' : 'ZERO';
}

export function validateMetricForm(values: MetricFormValues): string[] {
  const issues: string[] = [];
  if ((values.aggregation === 'COUNT' || values.aggregation === 'COUNT_ROWS' || values.aggregation === 'COUNT_DISTINCT') && values.resultType !== 'INTEGER') issues.push('计数指标必须使用 INTEGER 结果类型');
  if (values.aggregation === 'AVG' && values.resultType !== 'DECIMAL') issues.push('AVG 必须使用 DECIMAL 结果类型');
  if (values.aggregation !== 'COUNT_ROWS' && !values.sourceColumn) {
    issues.push('请选择来源列');
  }
  return issues;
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
