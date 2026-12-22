import type {
  BiExpectedVersionPayload,
  BiId,
  BiMetadataPayload,
  BiResourceListQuery,
  BiScalar,
  BiScalarPayload,
  BiScalarType,
  BiValidationResult,
  BiVersionNo,
  BiVersionStatus
} from './commonTypes';

export const datasetParameterBindingTypes = ['FIXED', 'VIEWER_FILTER'] as const;
export type DatasetParameterBindingType = (typeof datasetParameterBindingTypes)[number];

export const biDataScopeEnforcements = ['DATABASE_POLICY', 'SQL_GUARD'] as const;
export type BiDataScopeEnforcement = (typeof biDataScopeEnforcements)[number];

export type DatasetParameterBinding = {
  name: string;
  type: DatasetParameterBindingType;
  value: BiScalar;
  viewerFilterKey?: string;
  required?: boolean;
  scalarType?: import('./commonTypes').BiScalarPayloadType;
};

export type BiDatasetSummary = {
  datasetId: BiId;
  code: string;
  name: string;
  description?: string;
  currentPublishedVersionId?: BiId;
  enabled: boolean;
  createdBy?: BiId;
  updatedBy?: BiId;
  versionNo: BiVersionNo;
};

export type BiDatasetVersion = {
  versionId: BiId;
  datasetId: BiId;
  revisionNo: number;
  status: BiVersionStatus;
  queryVersionId: BiId;
  parameterSchemaSnapshot?: string;
  outputSchemaSnapshot?: string;
  bindings?: DatasetParameterBinding[];
  maxRows: number;
  queryTimeoutSeconds: number;
  cacheTtlSeconds: number;
  versionNo: BiVersionNo;
  validation?: BiValidationResult;
};

export type BiDatasetListQuery = BiResourceListQuery;

export type CreateDatasetPayload = {
  code: string;
  name: string;
  description?: string;
  queryVersionId: BiId;
  bindings: DatasetParameterBinding[];
  maxRows: number;
  queryTimeoutSeconds: number;
  cacheTtlSeconds: number;
};

export type UpdateDatasetDraftPayload = BiExpectedVersionPayload & {
  queryVersionId: BiId;
  bindings: DatasetParameterBinding[];
  maxRows: number;
  queryTimeoutSeconds: number;
  cacheTtlSeconds: number;
};

export type BiDatasetPreviewRequest = {
  viewerFilterValues: Record<string, BiScalarPayload>;
};

export type BiPublishedQuery = {
  queryId: BiId;
  queryCode: string;
  queryVersionId: BiId;
  queryVersionDigest: string;
  dataSourceId: BiId;
  dataSourceVersionId: BiId;
  dataScopeResourceCode: string;
  dataScopeEnforcement: BiDataScopeEnforcement;
  parameterSchemaSnapshot?: string;
  outputSchemaSnapshot?: string;
  maxRows: number;
  queryTimeoutSeconds: number;
};

export type BiDatasetQueryColumn = {
  name: string;
  type: BiScalarType;
  sensitive: boolean;
};

export type BiDatasetQueryRow = Record<string, BiScalar>;

export type BiDatasetQueryResult = {
  columns: string[];
  rows: { values: Record<string, BiScalarPayload> }[];
  refreshedAt: string;
};

export type {
  BiExpectedVersionPayload,
  BiMetadataPayload
};
