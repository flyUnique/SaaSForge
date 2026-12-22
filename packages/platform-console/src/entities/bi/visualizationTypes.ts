import type {
  BiExpectedVersionPayload,
  BiId,
  BiMetadataPayload,
  BiResourceListQuery,
  BiScalar,
  BiScalarType,
  BiValidationResult,
  BiVersionNo,
  BiVersionStatus
} from './commonTypes';
import type { BiDatasetQueryRow, BiDatasetQueryResult } from './catalogTypes';

export const biDimensionValueTypes = ['STRING', 'BOOLEAN', 'DATE', 'DATETIME', 'INTEGER', 'DECIMAL'] as const;
export type BiDimensionValueType = (typeof biDimensionValueTypes)[number];

export const biDimensionSemanticTypes = ['CATEGORY', 'TIME'] as const;
export type BiDimensionSemanticType = (typeof biDimensionSemanticTypes)[number];

export const biTimeGranularities = ['DAY', 'WEEK', 'MONTH', 'QUARTER', 'YEAR'] as const;
export type BiTimeGranularity = (typeof biTimeGranularities)[number];

export const biFilterOperators = ['EQ', 'IN', 'BETWEEN', 'GTE', 'LTE', 'IS_NULL'] as const;
export type BiFilterOperator = (typeof biFilterOperators)[number];

export const biMetricAggregations = ['SUM', 'COUNT_ROWS', 'COUNT', 'COUNT_DISTINCT', 'AVG', 'MIN', 'MAX'] as const;
export type BiMetricAggregation = (typeof biMetricAggregations)[number];

export const biMetricEmptyValuePolicies = ['ZERO', 'NULL'] as const;
export type BiMetricEmptyValuePolicy = (typeof biMetricEmptyValuePolicies)[number];

export const biChartTypes = ['KPI', 'TABLE', 'LINE', 'AREA', 'BAR', 'STACKED_BAR', 'PIE', 'DONUT'] as const;
export type BiChartType = (typeof biChartTypes)[number];

export const biChartDimensionRoles = ['CATEGORY', 'SERIES', 'TABLE_COLUMN'] as const;
export type BiChartDimensionRole = (typeof biChartDimensionRoles)[number];

export const biChartMetricRoles = ['VALUE', 'TABLE_COLUMN'] as const;
export type BiChartMetricRole = (typeof biChartMetricRoles)[number];

export const biChartSortTargets = ['DIMENSION', 'METRIC'] as const;
export type BiChartSortTarget = (typeof biChartSortTargets)[number];

export const biChartSortDirections = ['ASC', 'DESC'] as const;
export type BiChartSortDirection = (typeof biChartSortDirections)[number];

export const biChartNullOrders = ['FIRST', 'LAST'] as const;
export type BiChartNullOrder = (typeof biChartNullOrders)[number];

export type BiDimensionSummary = {
  dimensionId: BiId;
  datasetId: BiId;
  code: string;
  name: string;
  description?: string;
  currentPublishedVersionId?: BiId;
  enabled: boolean;
  versionNo: BiVersionNo;
};

export type BiDimensionVersion = {
  versionId: BiId;
  dimensionId: BiId;
  datasetId: BiId;
  datasetVersionId: BiId;
  revisionNo: number;
  status: BiVersionStatus;
  sourceColumn: string;
  valueType: BiScalarType;
  semanticType: BiDimensionSemanticType;
  temporalSemantics?: string;
  timeGranularities?: BiTimeGranularity[];
  filterOperators?: BiFilterOperator[];
  analysisTimeZone?: string;
  nullLabel?: string;
  displayFormat?: string;
  defaultSort?: string;
  versionNo: BiVersionNo;
  validation?: BiValidationResult;
};

export type BiMetricSummary = {
  metricId: BiId;
  datasetId: BiId;
  code: string;
  name: string;
  description?: string;
  currentPublishedVersionId?: BiId;
  enabled: boolean;
  versionNo: BiVersionNo;
};

export type BiMetricVersion = {
  versionId: BiId;
  metricId: BiId;
  datasetId: BiId;
  datasetVersionId: BiId;
  revisionNo: number;
  status: BiVersionStatus;
  sourceColumn?: string;
  aggregation: BiMetricAggregation;
  resultType: BiScalarType;
  displayFormat?: string;
  currencyOrUnit?: string;
  emptyValuePolicy?: BiMetricEmptyValuePolicy;
  versionNo: BiVersionNo;
  validation?: BiValidationResult;
};

export type BiDimensionListQuery = BiResourceListQuery & {
  datasetId?: BiId;
};

export type BiMetricListQuery = BiResourceListQuery & {
  datasetId?: BiId;
};

export type CreateDimensionPayload = {
  code: string;
  name: string;
  description?: string;
  datasetId: BiId;
  sourceColumn: string;
  valueType: BiDimensionValueType;
  semanticType: BiDimensionSemanticType;
  temporalSemantics?: string;
  timeGranularities: BiTimeGranularity[];
  filterOperators: BiFilterOperator[];
  analysisTimeZone?: string;
  nullLabel?: string;
  displayFormat?: string;
  defaultSort?: string;
};

export type UpdateDimensionDraftPayload = CreateDimensionPayload & BiExpectedVersionPayload;

export type CreateMetricPayload = {
  code: string;
  name: string;
  description?: string;
  datasetId: BiId;
  sourceColumn?: string;
  aggregation: BiMetricAggregation;
  resultType: BiScalarType;
  emptyValuePolicy: BiMetricEmptyValuePolicy;
  displayFormat?: string;
  currencyOrUnit?: string;
};

export type UpdateMetricDraftPayload = CreateMetricPayload & BiExpectedVersionPayload;

export type BiChartSummary = {
  chartId: BiId;
  code: string;
  name: string;
  description?: string;
  currentPublishedVersionId?: BiId;
  enabled: boolean;
  versionNo: BiVersionNo;
};

export type BiChartDimensionBinding = {
  dimensionVersionId: BiId;
  role: BiChartDimensionRole;
  orderNo: number;
  timeGranularity?: BiTimeGranularity;
};

export type BiChartMetricBinding = {
  metricVersionId: BiId;
  role: BiChartMetricRole;
  orderNo: number;
};

export type BiChartDimensionDraftBinding = {
  dimensionVersionId: BiId;
  role: BiChartDimensionRole;
  timeGranularity?: BiTimeGranularity;
};

export type BiChartMetricDraftBinding = {
  metricVersionId: BiId;
  role: BiChartMetricRole;
};

export type BiChartSort = {
  target: BiChartSortTarget;
  bindingOrder: number;
  direction: BiChartSortDirection;
  nullOrder: BiChartNullOrder;
};

export type BiChartStyle = Record<string, unknown>;

export type BiChartVersion = {
  versionId: BiId;
  chartId: BiId;
  datasetVersionId: BiId;
  revisionNo: number;
  status: BiVersionStatus;
  chartType: BiChartType;
  dimensions: BiChartDimensionBinding[];
  metrics: BiChartMetricBinding[];
  sort?: BiChartSort;
  style?: BiChartStyle;
  topN?: number;
  versionNo: BiVersionNo;
  validation?: BiValidationResult;
};

export type BiChartListQuery = BiResourceListQuery;

export type CreateChartPayload = {
  code: string;
  name: string;
  description?: string;
  datasetVersionId: BiId;
  chartType: BiChartType;
  dimensions: BiChartDimensionDraftBinding[];
  metrics: BiChartMetricDraftBinding[];
  style: BiChartStyle;
  sort?: BiChartSort;
  topN?: number;
};

export type UpdateChartDraftPayload = CreateChartPayload & BiExpectedVersionPayload;

export type BiChartPreviewRequest = BiExpectedVersionPayload & {
  filters: unknown[];
  result: BiDatasetQueryResult;
};

export type BiChartColumn = {
  key: string;
  label: string;
  scalarType: BiScalarType;
  role: string;
};

export type BiChartSeries = {
  key: string;
  name: string;
  values: BiScalar[];
};

export type BiChartMetricValue = {
  key: string;
  label: string;
  value: BiScalar;
};

export type BiChartData = {
  columns?: BiChartColumn[];
  categories?: string[];
  series?: BiChartSeries[];
  rows?: BiDatasetQueryRow[];
  metrics?: Record<string, BiScalar>;
};

export type {
  BiExpectedVersionPayload,
  BiMetadataPayload
};
