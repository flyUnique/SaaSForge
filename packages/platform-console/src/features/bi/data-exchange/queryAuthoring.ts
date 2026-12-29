import { isPositiveInt32 } from '../../../shared/utils/int32';
import type {
  ExchangeQuerySecurityScopeContract, ExchangeQueryVersionDetail, QueryDataScope, QueryOutputSchemaColumn
} from '../../../shared/api/dataExchangeApi';

export const outputSchemaTypes = ['STRING', 'INTEGER', 'LONG', 'DECIMAL', 'BOOLEAN', 'DATE', 'DATETIME'] as const;
const schemaFieldNamePattern = /^[A-Za-z_][A-Za-z0-9_]*$/;
const forbiddenSqlPattern = /\b(insert|update|delete|drop|truncate|alter|create|merge|grant|revoke)\b/i;

type OutputSchemaType = typeof outputSchemaTypes[number];
type OutputSchemaColumn = {
  name: string;
  type: OutputSchemaType;
  sensitive: boolean;
};

function defaultOutputSchemaColumns(): OutputSchemaColumn[] {
  return [{ name: 'amount', type: 'DECIMAL', sensitive: false }];
}

export function defaultParameterSchema(): Record<string, unknown> {
  return { type: 'object', properties: {}, required: [] };
}

export type QueryFields = {
  code: string;
  dataSourceId?: string;
  dataScope: QueryDataScope;
  sql: string;
  resourceCode: string;
  requiredPermission: string;
  protectedRelations: string;
  supportedScopes: string[];
  maxRows: number;
  queryTimeoutSeconds: number;
  outputSchema: OutputSchemaColumn[];
};

export function queryFields(code: string, sourceId?: string, version?: ExchangeQueryVersionDetail): QueryFields {
  const contract = version?.securityScopeContract;
  return {
    code,
    dataSourceId: version?.dataSourceId ?? sourceId,
    dataScope: version?.dataScope ?? 'TENANT',
    sql: version?.sql ?? '',
    resourceCode: contract?.resourceCode ?? '',
    requiredPermission: contract?.requiredPermissionCode ?? '',
    protectedRelations: contract?.protectedRelationsOrViews.join('\n') ?? '',
    supportedScopes: contract?.supportedDataScopeTypes ?? ['ALL'],
    maxRows: version?.maxRows ?? 1000,
    queryTimeoutSeconds: version?.queryTimeoutSeconds ?? 15,
    outputSchema: version ? outputSchemaColumnsFrom(version) : defaultOutputSchemaColumns()
  };
}

type QueryField = keyof QueryFields | ['outputSchema', number, 'name' | 'type'];

export class QueryFieldError extends Error {
  readonly field: QueryField;
  readonly section: string;

  constructor(field: QueryField, message: string) {
    super(message);
    this.field = field;
    this.section = field === 'code' || field === 'dataSourceId' ? '0'
      : Array.isArray(field) || field === 'maxRows' || field === 'queryTimeoutSeconds' || field === 'outputSchema' ? '2' : '1';
  }
}

export function querySecurityContract(fields: QueryFields, databasePolicy?: ExchangeQuerySecurityScopeContract): ExchangeQuerySecurityScopeContract | undefined {
  if (fields.dataScope === 'PLATFORM') return undefined;
  if (databasePolicy) return databasePolicy;
  const resourceCode = fields.resourceCode.trim();
  const requiredPermissionCode = fields.requiredPermission.trim() || undefined;
  const protectedRelationsOrViews = fields.protectedRelations.split(/[\s,]+/).map(item => item.trim()).filter(Boolean);
  if (!/^[a-z][a-z0-9-]*:[a-z][a-z0-9-]*$/.test(resourceCode)) {
    throw new QueryFieldError('resourceCode', '作用域资源码格式应为 resource:action');
  }
  if (requiredPermissionCode && (requiredPermissionCode.length > 160 || !/^(?:[a-z][a-z0-9-]*:)+[a-z][a-z0-9-]*$/.test(requiredPermissionCode))) {
    throw new QueryFieldError('requiredPermission', '执行权限码应由冒号分隔的小写标识组成，最多 160 个字符');
  }
  if (!protectedRelationsOrViews.length || protectedRelationsOrViews.some(item =>
    !/^[a-z][a-z0-9_]*\.[a-z][a-z0-9_]*$/.test(item))) {
    throw new QueryFieldError('protectedRelations', '请填写 SQL 中受保护的 schema.table 或 schema.view');
  }
  if (!fields.supportedScopes.length) throw new QueryFieldError('supportedScopes', '请至少选择一种数据范围');
  return {
    resourceCode, contractVersion: 1, enforcementMode: 'SQL_GUARD',
    supportedDataScopeTypes: fields.supportedScopes,
    protectedRelationsOrViews: [...new Set(protectedRelationsOrViews)],
    requiredSessionKeys: [], guardProfileCode: 'first-phase-v1', requiredPermissionCode
  };
}

export function validateQueryLimits(fields: QueryFields) {
  for (const [key, label] of [['maxRows', '最大行数'], ['queryTimeoutSeconds', '查询超时秒数']] as const) {
    const value = fields[key];
    if (!isPositiveInt32(value)) {
      throw new QueryFieldError(key, '请输入有效的' + label);
    }
  }
}

function outputSchemaColumnsFrom(version: ExchangeQueryVersionDetail): OutputSchemaColumn[] {
  if (version.outputSchema.length === 0) {
    return defaultOutputSchemaColumns();
  }
  return version.outputSchema.map((column) => {
    return {
      name: typeof column.name === 'string' ? column.name : '',
      type: outputSchemaTypeFrom(column.type),
      sensitive: column.sensitive === true
    };
  });
}

export function outputSchemaColumnsFromInferred(columns: QueryOutputSchemaColumn[]): OutputSchemaColumn[] {
  return columns.map((column) => ({
    name: column.name,
    type: outputSchemaTypeFrom(column.type),
    sensitive: column.sensitive
  }));
}

export function validateQuerySql(value: string, dataScope: QueryDataScope): string {
  const normalized = value.trim();
  if (!normalized) {
    throw new QueryFieldError('sql', '请输入 SQL');
  }
  if (!/^select\b/i.test(normalized)) {
    throw new QueryFieldError('sql', 'SQL 仅支持 SELECT 查询');
  }
  if (forbiddenSqlPattern.test(normalized)) {
    throw new QueryFieldError('sql', 'SQL 仅支持 SELECT 查询');
  }
  if (dataScope === 'TENANT' && !normalized.includes(':__tenantId')) {
    throw new QueryFieldError('sql', 'SQL 必须包含 :__tenantId 租户参数');
  }
  return normalized;
}

export function validateOutputSchema(columns: OutputSchemaColumn[]): Array<Record<string, unknown>> {
  if (columns.length === 0) {
    throw new QueryFieldError('outputSchema', '输出 Schema 至少需要 1 个字段');
  }
  const names = new Set<string>();
  return columns.map((column, index) => {
    const name = column.name.trim();
    if (!name) {
      throw new QueryFieldError(['outputSchema', index, 'name'], '输出 Schema 字段名不能为空');
    }
    if (!schemaFieldNamePattern.test(name)) {
      throw new QueryFieldError(['outputSchema', index, 'name'], '输出 Schema 字段名只能包含字母、数字、下划线，且必须以字母或下划线开头');
    }
    const normalizedName = name.toLowerCase();
    if (names.has(normalizedName)) {
      throw new QueryFieldError(['outputSchema', index, 'name'], '输出 Schema 字段名不能重复');
    }
    names.add(normalizedName);
    if (!outputSchemaTypes.includes(column.type)) {
      throw new QueryFieldError(['outputSchema', index, 'type'], '输出 Schema 字段类型不支持');
    }
    return {
      name,
      type: schemaPayloadType(column.type),
      sensitive: column.sensitive
    };
  });
}

function outputSchemaTypeFrom(value: unknown): OutputSchemaType {
  if (typeof value !== 'string') {
    return 'STRING';
  }
  const normalized = value.toLowerCase();
  switch (normalized) {
    case 'string':
      return 'STRING';
    case 'integer':
      return 'INTEGER';
    case 'long':
      return 'LONG';
    case 'number':
    case 'decimal':
      return 'DECIMAL';
    case 'boolean':
      return 'BOOLEAN';
    case 'date':
      return 'DATE';
    case 'datetime':
      return 'DATETIME';
    default:
      return 'STRING';
  }
}

function schemaPayloadType(type: OutputSchemaType): string {
  switch (type) {
    case 'INTEGER':
    case 'LONG':
      return 'integer';
    case 'DECIMAL':
      return 'number';
    case 'STRING':
      return 'string';
    case 'BOOLEAN':
      return 'boolean';
    case 'DATE':
      return 'date';
    case 'DATETIME':
      return 'datetime';
    default:
      return 'string';
  }
}
