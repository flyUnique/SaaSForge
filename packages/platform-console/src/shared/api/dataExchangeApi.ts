import { requireCurrentMetadataFields } from './metadataScopeContract';
import { metadataScopeField } from './metadataScopeContract';
import { internalId as validateInternalId } from './strictValues';
import { internalId, optionalInternalId } from './strictValues';
import { requestJson } from './httpClient';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import type { PageQuery, PageResult } from './pageTypes';

export type ExchangeMetadataScope = 'TENANT' | 'APP';
export type ExchangeVersionStatus = 'DRAFT' | 'PENDING_REVIEW' | 'PUBLISHED' | 'REJECTED' | 'ARCHIVED';
export type ExchangeConfigSource = 'ONLINE' | 'CODE';
export type QueryDataScope = 'TENANT' | 'PLATFORM';

export type ExchangeListQuery = PageQuery & {
  keyword?: string;
  enabled?: boolean;
};

export type ExchangeDataSource = {
  id: string;
  dataSourceCode: string;
  metadataScope: ExchangeMetadataScope;
  tenantId?: string | null;
  currentPublishedVersionId?: string | null;
  pendingReviewVersionId?: string | null;
  pendingReviewStatus?: ExchangeVersionStatus | null;
  enabled: boolean;
  createdAt?: string;
  updatedAt?: string;
};

export type ExchangeDataSourceVersion = {
  resourceType: string;
  resourceId: string;
  versionId: string;
  versionNo: number;
  source: ExchangeConfigSource;
  status: ExchangeVersionStatus;
  contentDigest: string;
  credentialsConfigured: boolean;
};

export type ExchangeDatabaseType = 'POSTGRESQL' | 'MYSQL' | 'CLICKHOUSE';

export type ExchangeDataSourceVersionDetail = ExchangeDataSourceVersion & {
  databaseType: ExchangeDatabaseType;
  credentialMode: 'CONFIG_REF' | 'ENCRYPTED_DB' | 'MANAGED';
  configRef?: string | null;
  connectionConfig: Record<string, unknown>;
  resourcePolicy: Record<string, unknown>;
  tenantIsolationMode: 'SQL_GUARD' | 'DATABASE_POLICY';
};

export type DataSourceConnectionTestResult = {
  versionId: string;
  status: 'SUCCEEDED' | 'FAILED';
  message: string;
};

export type DataSourceConfigRef = {
  databaseType: ExchangeDatabaseType;
  label: string;
  configRef: string;
  current: boolean;
};

export type ExchangeQuery = {
  id: string;
  queryCode: string;
  metadataScope: ExchangeMetadataScope;
  tenantId?: string | null;
  currentPublishedVersionId?: string | null;
  enabled: boolean;
  createdAt?: string;
  updatedAt?: string;
};

export type ExchangeQueryVersion = {
  resourceType: string;
  resourceId: string;
  versionId: string;
  versionNo: number;
  source: ExchangeConfigSource;
  status: ExchangeVersionStatus;
  contentDigest: string;
};

export type ExchangePublishedQuerySelection = {
  queryId: string;
  versionId: string;
  metadataScope: ExchangeMetadataScope;
  dataScope: QueryDataScope;
};

export type ExchangeQueryVersionDetail = ExchangeQueryVersion & {
  sql: string;
  dataScope: QueryDataScope;
  dataSourceId: string;
  dataSourceVersionId: string;
  parameterSchema: Record<string, unknown>;
  outputSchema: Array<Record<string, unknown>>;
  maxRows: number;
  queryTimeoutSeconds: number;
  securityScopeContract: ExchangeQuerySecurityScopeContract | null;
};

export type ExchangeQuerySecurityScopeContract = {
  resourceCode: string;
  contractVersion: number;
  enforcementMode: 'SQL_GUARD' | 'DATABASE_POLICY';
  supportedDataScopeTypes: string[];
  protectedRelationsOrViews: string[];
  requiredSessionKeys: string[];
  guardProfileCode?: string;
  requiredPermissionCode?: string;
};

export type CreateExchangeDataSourcePayload = {
  dataSourceCode: string;
  metadataScope?: ExchangeMetadataScope;
};

export type CreateExchangeQueryPayload = {
  queryCode: string;
  metadataScope?: ExchangeMetadataScope;
};

export type CreateExchangeDataSourceConfigRefVersionPayload = {
  databaseType: ExchangeDatabaseType;
  credentialMode: 'CONFIG_REF';
  configRef: string;
  connectionConfig: Record<string, unknown>;
  resourcePolicy: Record<string, unknown>;
  tenantIsolationMode: 'SQL_GUARD' | 'DATABASE_POLICY';
};

export type CreateExchangeManagedDataSourceVersionPayload = {
  databaseType: ExchangeDatabaseType;
  credentialMode: 'MANAGED';
  credentialId: string;
  connectionConfig: {
    host: string;
    port: number;
    database: string;
    sslMode: string;
  };
  resourcePolicy: Record<string, unknown>;
  tenantIsolationMode: 'SQL_GUARD' | 'DATABASE_POLICY';
};

export type CreateExchangeDataSourceVersionPayload =
  | CreateExchangeDataSourceConfigRefVersionPayload
  | CreateExchangeManagedDataSourceVersionPayload;

export type CreateExchangeQueryVersionPayload = {
  configRevisionId?: string;
  sql: string;
  dataScope: QueryDataScope;
  dataSourceVersionId: string;
  parameterSchema: Record<string, unknown>;
  outputSchema: Array<Record<string, unknown>>;
  maxRows: number;
  queryTimeoutSeconds: number;
  securityScopeContract?: ExchangeQuerySecurityScopeContract;
};

export type QueryOutputSchemaColumn = {
  name: string;
  type: string;
  sensitive: boolean;
};

export type InferExchangeQueryOutputSchemaPayload = {
  dataSourceVersionId: string;
  dataScope: QueryDataScope;
  sql: string;
};

const currentAppDataSourceVersionPayload = {
  databaseType: 'POSTGRESQL',
  credentialMode: 'CONFIG_REF',
  configRef: 'saasforge.data-exchange.sources.current',
  connectionConfig: {},
  resourcePolicy: {
    schemas: ['public'],
    statementTimeout: 30000,
    fetchSize: 500
  },
  tenantIsolationMode: 'SQL_GUARD'
} as const;

export async function listExchangeDataSources(query: ExchangeListQuery): Promise<PageResult<ExchangeDataSource>> {
  return parsePageResult(
    await requestJson<unknown>(`/data-exchange/data-sources?${exchangeListParams(query).toString()}`),
    parseDataSource
  );
}

export async function getExchangeDataSource(dataSourceId: string): Promise<ExchangeDataSource> {
  return parseDataSource(await requestJson<unknown>(`/data-exchange/data-sources/${pathSegment(validateInternalId(dataSourceId))}`));
}

export async function listDataSourceConfigRefs(): Promise<DataSourceConfigRef[]> {
  const value = await requestJson<unknown>('/data-exchange/data-source-config-refs');
  if (!Array.isArray(value)) {
    throw new Error('Invalid data source config refs');
  }
  return value.map(parseDataSourceConfigRef);
}

export async function createExchangeDataSource(
  payload: CreateExchangeDataSourcePayload
): Promise<ExchangeDataSource> {
  requireCurrentMetadataFields(payload);
  return parseDataSource(await post('/data-exchange/data-sources', payload));
}

export async function createExchangeDataSourceVersion(
  dataSourceId: string,
  payload: CreateExchangeDataSourceVersionPayload
): Promise<ExchangeDataSourceVersion> {
  return parseDataSourceVersion(await post(
    `/data-exchange/data-sources/${pathSegment(validateInternalId(dataSourceId))}/versions`,
    payload
  ));
}

export async function createCurrentAppDataSourceVersion(
  dataSourceId: string
): Promise<ExchangeDataSourceVersion> {
  return createExchangeDataSourceVersion(dataSourceId, currentAppDataSourceVersionPayload);
}

export async function getExchangeDataSourceVersion(versionId: string): Promise<ExchangeDataSourceVersionDetail> {
  return parseDataSourceVersionDetail(
    await requestJson<unknown>(`/data-exchange/data-source-versions/${pathSegment(validateInternalId(versionId))}`)
  );
}

export async function captureDataSourceConfigRevision(versionId: string): Promise<{ revisionId: string }> {
  const raw = record(await post(
    `/data-exchange/data-source-versions/${pathSegment(validateInternalId(versionId))}/configuration-revisions`
  ), 'Invalid configuration revision');
  return { revisionId: internalId(raw.revisionId, 'Invalid configuration revision') };
}

export async function testDataSourceVersion(versionId: string): Promise<DataSourceConnectionTestResult> {
  return parseDataSourceConnectionTestResult(
    await post(`/data-exchange/data-source-versions/${pathSegment(validateInternalId(versionId))}/test`)
  );
}

export async function submitDataSourceVersion(versionId: string): Promise<ExchangeDataSourceVersion> {
  return parseDataSourceVersion(await post(`/data-exchange/data-source-versions/${pathSegment(validateInternalId(versionId))}/submit`));
}

export async function approveDataSourceVersion(versionId: string): Promise<ExchangeDataSourceVersion> {
  return parseDataSourceVersion(await post(`/data-exchange/data-source-versions/${pathSegment(validateInternalId(versionId))}/approve`));
}

export async function grantDataSourceToCurrentTenant(dataSourceId: string): Promise<void> {
  await post(`/data-exchange/data-sources/${pathSegment(validateInternalId(dataSourceId))}/grants/current-tenant`);
}

export async function listExchangeQueries(query: ExchangeListQuery): Promise<PageResult<ExchangeQuery>> {
  return parsePageResult(
    await requestJson<unknown>(`/data-exchange/queries?${exchangeListParams(query).toString()}`),
    parseQuery
  );
}

export async function listExchangeQueriesForManagement(query: ExchangeListQuery): Promise<PageResult<ExchangeQuery>> {
  return parsePageResult(
    await requestJson<unknown>(`/data-exchange/queries/management?${exchangeListParams(query).toString()}`),
    parseQuery
  );
}

export async function createExchangeQuery(payload: CreateExchangeQueryPayload): Promise<ExchangeQuery> {
  requireCurrentMetadataFields(payload);
  return parseQuery(await post('/data-exchange/queries', payload));
}

export async function getExchangeQueryVersion(versionId: string): Promise<ExchangeQueryVersionDetail> {
  return parseQueryVersionDetail(
    await requestJson<unknown>(`/data-exchange/query-versions/${pathSegment(validateInternalId(versionId))}`)
  );
}

export async function getExchangePublishedQuerySelection(versionId: string): Promise<ExchangePublishedQuerySelection> {
  const requested = validateInternalId(versionId);
  const raw = record(await requestJson<unknown>(`/data-exchange/query-versions/${pathSegment(requested)}/selection`),
    'Invalid published query selection');
  requireCurrentMetadataFields(raw);
  const selection = {
    queryId: internalId(raw.queryId),
    versionId: internalId(raw.versionId),
    metadataScope: metadataScopeField(raw, ['APP', 'TENANT']),
    dataScope: queryDataScope(raw.dataScope)
  };
  if (selection.versionId !== requested) throw new Error('Published query selection version mismatch');
  return selection;
}

export async function getLatestOpenExchangeQueryVersionId(queryId: string): Promise<string | undefined> {
  const raw = record(await requestJson<unknown>(`/data-exchange/queries/${pathSegment(validateInternalId(queryId))}/open-version`),
    'Invalid open query version');
  return raw.versionId == null ? undefined : internalId(raw.versionId, 'Invalid open query version id');
}

export async function createExchangeQueryVersion(
  queryId: string,
  payload: CreateExchangeQueryVersionPayload
): Promise<ExchangeQueryVersion> {
  if ((payload.dataScope === 'TENANT' && !payload.securityScopeContract)
      || (payload.dataScope === 'PLATFORM' && payload.securityScopeContract != null)) {
    throw new Error('Query data metadataScope and security contract disagree');
  }
  return parseQueryVersion(await post(`/data-exchange/queries/${pathSegment(validateInternalId(queryId))}/versions`, {
    ...payload,
    configRevisionId: payload.configRevisionId == null ? undefined : internalId(payload.configRevisionId, 'Invalid id'),
    dataSourceVersionId: internalId(payload.dataSourceVersionId, 'Invalid id')
  }));
}

export async function submitExchangeQueryVersion(versionId: string): Promise<ExchangeQueryVersion> {
  return parseQueryVersion(await post(`/data-exchange/query-versions/${pathSegment(validateInternalId(versionId))}/submit`));
}

export async function approveExchangeQueryVersion(versionId: string): Promise<ExchangeQueryVersion> {
  return parseQueryVersion(await post(`/data-exchange/query-versions/${pathSegment(validateInternalId(versionId))}/approve`));
}

export async function inferExchangeQueryOutputSchema(
  payload: InferExchangeQueryOutputSchemaPayload
): Promise<QueryOutputSchemaColumn[]> {
  const value = await post('/data-exchange/query-output-schema/infer', {
    ...payload,
    dataSourceVersionId: internalId(payload.dataSourceVersionId, 'Invalid id')
  });
  if (!Array.isArray(value)) {
    throw new Error('Invalid query output schema');
  }
  return value.map(parseQueryOutputSchemaColumn);
}

function exchangeListParams(query: ExchangeListQuery) {
  const params = toPageQuerySearchParams(query);
  const keyword = query.keyword?.trim();
  if (keyword) {
    params.set('keyword', keyword);
  }
  if (query.enabled !== undefined) {
    params.set('enabled', String(query.enabled));
  }
  return params;
}

function post(path: string, payload?: unknown) {
  return requestJson<unknown>(path, {
    method: 'POST',
    body: payload === undefined ? undefined : JSON.stringify(payload)
  });
}

function parseDataSource(value: unknown): ExchangeDataSource {
  const raw = record(value, 'Invalid data source');
  return {
    id: internalId(raw.id, 'Invalid data source'),
    dataSourceCode: text(raw.dataSourceCode, 'Invalid data source'),
    metadataScope: metadataScopeField(raw, ['APP', 'TENANT']),
    tenantId: optionalInternalId(raw.tenantId),
    currentPublishedVersionId: optionalInternalId(raw.currentPublishedVersionId),
    pendingReviewVersionId: optionalInternalId(raw.pendingReviewVersionId),
    pendingReviewStatus: raw.pendingReviewStatus === undefined || raw.pendingReviewStatus === null
      ? null
      : versionStatus(raw.pendingReviewStatus),
    enabled: bool(raw.enabled, 'Invalid data source'),
    createdAt: optionalText(raw.createdAt) ?? undefined,
    updatedAt: optionalText(raw.updatedAt) ?? undefined
  };
}

function parseDataSourceVersion(value: unknown): ExchangeDataSourceVersion {
  const raw = record(value, 'Invalid data source version');
  return {
    resourceType: text(raw.resourceType, 'Invalid data source version'),
    resourceId: internalId(raw.resourceId, 'Invalid data source version'),
    versionId: internalId(raw.versionId, 'Invalid data source version'),
    versionNo: positiveInteger(raw.versionNo, 'Invalid data source version'),
    source: configSource(raw.source),
    status: versionStatus(raw.status),
    contentDigest: text(raw.contentDigest, 'Invalid data source version'),
    credentialsConfigured: bool(raw.credentialsConfigured, 'Invalid data source version')
  };
}

function parseDataSourceVersionDetail(value: unknown): ExchangeDataSourceVersionDetail {
  const raw = record(value, 'Invalid data source version');
  const base = parseDataSourceVersion(raw);
  return {
    ...base,
    databaseType: parseDatabaseType(raw.databaseType),
    credentialMode: credentialMode(raw.credentialMode),
    configRef: optionalText(raw.configRef),
    connectionConfig: record(raw.connectionConfig, 'Invalid data source version'),
    resourcePolicy: record(raw.resourcePolicy, 'Invalid data source version'),
    tenantIsolationMode: tenantIsolationMode(raw.tenantIsolationMode)
  };
}

function parseDataSourceConnectionTestResult(value: unknown): DataSourceConnectionTestResult {
  const raw = record(value, 'Invalid data source connection test result');
  const statusValue = raw.status;
  if (statusValue !== 'SUCCEEDED' && statusValue !== 'FAILED') {
    throw new Error('Invalid data source connection test result');
  }
  return {
    versionId: internalId(raw.versionId, 'Invalid data source connection test result'),
    status: statusValue,
    message: text(raw.message, 'Invalid data source connection test result')
  };
}

function parseDataSourceConfigRef(value: unknown): DataSourceConfigRef {
  const raw = record(value, 'Invalid data source config ref');
  return {
    databaseType: parseDatabaseType(raw.databaseType),
    label: text(raw.label, 'Invalid data source config ref'),
    configRef: text(raw.configRef, 'Invalid data source config ref'),
    current: bool(raw.current, 'Invalid data source config ref')
  };
}

function parseQuery(value: unknown): ExchangeQuery {
  const raw = record(value, 'Invalid query');
  return {
    id: internalId(raw.id, 'Invalid query'),
    queryCode: text(raw.queryCode, 'Invalid query'),
    metadataScope: metadataScopeField(raw, ['APP', 'TENANT']),
    tenantId: optionalInternalId(raw.tenantId),
    currentPublishedVersionId: optionalInternalId(raw.currentPublishedVersionId),
    enabled: bool(raw.enabled, 'Invalid query'),
    createdAt: optionalText(raw.createdAt) ?? undefined,
    updatedAt: optionalText(raw.updatedAt) ?? undefined
  };
}

function parseQueryVersion(value: unknown): ExchangeQueryVersion {
  const raw = record(value, 'Invalid query version');
  return {
    resourceType: text(raw.resourceType, 'Invalid query version'),
    resourceId: internalId(raw.resourceId, 'Invalid query version'),
    versionId: internalId(raw.versionId, 'Invalid query version'),
    versionNo: positiveInteger(raw.versionNo, 'Invalid query version'),
    source: configSource(raw.source),
    status: versionStatus(raw.status),
    contentDigest: text(raw.contentDigest, 'Invalid query version')
  };
}

function parseQueryVersionDetail(value: unknown): ExchangeQueryVersionDetail {
  const raw = record(value, 'Invalid query version');
  const metadataScope = queryDataScope(raw.dataScope);
  if ((metadataScope === 'TENANT' && raw.securityScopeContract == null)
      || (metadataScope === 'PLATFORM' && raw.securityScopeContract != null)) {
    throw new Error('Query data metadataScope and security contract disagree');
  }
  return {
    ...parseQueryVersion(raw),
    sql: text(raw.sql, 'Invalid query version'),
    dataScope: queryDataScope(raw.dataScope),
    dataSourceId: internalId(raw.dataSourceId, 'Invalid query version'),
    dataSourceVersionId: internalId(raw.dataSourceVersionId, 'Invalid query version'),
    parameterSchema: record(raw.parameterSchema, 'Invalid query version'),
    outputSchema: recordArray(raw.outputSchema, 'Invalid query version'),
    maxRows: positiveInteger(raw.maxRows, 'Invalid query version'),
    queryTimeoutSeconds: positiveInteger(raw.queryTimeoutSeconds, 'Invalid query version'),
    securityScopeContract: raw.securityScopeContract == null
      ? null : parseQuerySecurityScopeContract(raw.securityScopeContract)
  };
}

function parseQuerySecurityScopeContract(value: unknown): ExchangeQuerySecurityScopeContract {
  const raw = record(value, 'Invalid query security metadataScope contract');
  if (raw.enforcementMode !== 'SQL_GUARD' && raw.enforcementMode !== 'DATABASE_POLICY') {
    throw new Error('Invalid query security metadataScope contract');
  }
  return {
    resourceCode: text(raw.resourceCode, 'Invalid query security metadataScope contract'),
    contractVersion: positiveInteger(raw.contractVersion, 'Invalid query security metadataScope contract'),
    enforcementMode: raw.enforcementMode,
    supportedDataScopeTypes: stringArray(raw.supportedDataScopeTypes, 'Invalid query security metadataScope contract'),
    protectedRelationsOrViews: stringArray(raw.protectedRelationsOrViews, 'Invalid query security metadataScope contract'),
    requiredSessionKeys: stringArray(raw.requiredSessionKeys, 'Invalid query security metadataScope contract'),
    guardProfileCode: raw.guardProfileCode == null ? undefined : text(raw.guardProfileCode, 'Invalid query security metadataScope contract'),
    requiredPermissionCode: raw.requiredPermissionCode == null ? undefined : text(raw.requiredPermissionCode, 'Invalid query security metadataScope contract')
  };
}

function stringArray(value: unknown, message: string): string[] {
  if (!Array.isArray(value)) throw new Error(message);
  return value.map((item) => text(item, message));
}

function parseQueryOutputSchemaColumn(value: unknown): QueryOutputSchemaColumn {
  const raw = record(value, 'Invalid query output schema');
  return {
    name: text(raw.name, 'Invalid query output schema'),
    type: text(raw.type, 'Invalid query output schema'),
    sensitive: raw.sensitive === undefined ? false : bool(raw.sensitive, 'Invalid query output schema')
  };
}

function record(value: unknown, message: string): Record<string, unknown> {
  if (!value || typeof value !== 'object') {
    throw new Error(message);
  }
  return value as Record<string, unknown>;
}

function text(value: unknown, message: string): string {
  if (typeof value !== 'string' || value.trim() === '') {
    throw new Error(message);
  }
  return value;
}

function optionalText(value: unknown): string | null {
  if (value === undefined || value === null) {
    return null;
  }
  if (typeof value !== 'string') {
    throw new Error('Invalid optional text');
  }
  return value;
}

function bool(value: unknown, message: string): boolean {
  if (typeof value !== 'boolean') {
    throw new Error(message);
  }
  return value;
}

function positiveInteger(value: unknown, message: string): number {
  if (!Number.isInteger(value) || !Number.isSafeInteger(value) || Number(value) <= 0) {
    throw new Error(message);
  }
  return Number(value);
}



function versionStatus(value: unknown): ExchangeVersionStatus {
  if (value === 'DRAFT' || value === 'PENDING_REVIEW' || value === 'PUBLISHED'
      || value === 'REJECTED' || value === 'ARCHIVED') {
    return value;
  }
  throw new Error('Invalid exchange version status');
}

function queryDataScope(value: unknown): QueryDataScope {
  if (value === 'TENANT' || value === 'PLATFORM') {
    return value;
  }
  throw new Error('Invalid query data scope');
}

function configSource(value: unknown): ExchangeConfigSource {
  if (value === 'ONLINE' || value === 'CODE') {
    return value;
  }
  throw new Error('Invalid exchange config source');
}

function credentialMode(value: unknown): 'CONFIG_REF' | 'ENCRYPTED_DB' | 'MANAGED' {
  if (value === 'CONFIG_REF' || value === 'ENCRYPTED_DB' || value === 'MANAGED') {
    return value;
  }
  throw new Error('Invalid credential mode');
}

function tenantIsolationMode(value: unknown): 'SQL_GUARD' | 'DATABASE_POLICY' {
  if (value === 'SQL_GUARD' || value === 'DATABASE_POLICY') {
    return value;
  }
  throw new Error('Invalid tenant isolation mode');
}

function recordArray(value: unknown, message: string): Array<Record<string, unknown>> {
  if (!Array.isArray(value)) {
    throw new Error(message);
  }
  return value.map((item) => record(item, message));
}

function pathSegment(value: string) {
  return encodeURIComponent(value);
}

export function parseDatabaseType(value: unknown): ExchangeDatabaseType {
  if (value === 'POSTGRESQL' || value === 'MYSQL' || value === 'CLICKHOUSE') return value;
  throw new Error('不支持的数据源数据库类型');
}
