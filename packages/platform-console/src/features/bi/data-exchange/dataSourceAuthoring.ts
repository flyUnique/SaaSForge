import type { ExchangeDatabaseType } from '../../../shared/api/dataExchangeApi';

export type DataSourceFormValues = {
  code: string;
  configRef: string;
  host: string;
  port: string;
  database: string;
  sslMode: string;
  credentialId: string | undefined;
  tables: string;
  views: string;
  functions: string;
};

export class DataSourceFieldError extends Error {
  readonly field: keyof DataSourceFormValues;

  constructor(field: keyof DataSourceFormValues, message: string) {
    super(message);
    this.field = field;
  }
}

// ExchangeDataSourceJsonPolicy accepts one or two identifier segments, not SQL expressions.
const identifier = /^[a-z_][a-z0-9_]{0,62}(?:\.[a-z_][a-z0-9_]{0,62})?$/;
const mixedCaseFunction = new RegExp(identifier, 'i');

export function invalidResourceField(policy: Record<string, unknown>, databaseType: ExchangeDatabaseType) {
  for (const [field, label] of [['tables', '授权表'], ['views', '授权视图'], ['functions', '授权函数']] as const) {
    const names = policy[field];
    if (names === undefined) continue;
    const pattern = field === 'functions' && databaseType !== 'POSTGRESQL' ? mixedCaseFunction : identifier;
    if (!Array.isArray(names) || !names.length || names.some(name => typeof name !== 'string' || !pattern.test(name))) {
      return new DataSourceFieldError(field, label + '格式不正确，请检查标识符及限定名称');
    }
  }
}

export type DataSourceResourcePolicy = {
  schemas: string[];
  tables?: string[];
  views?: string[];
  functions?: string[];
  statementTimeout: number;
  fetchSize: number;
};

export function defaultDataSourceResourcePolicy(tables: string[] = [], views: string[] = [], functions: string[] = []): DataSourceResourcePolicy {
  const schemas = [...new Set([...tables, ...views].map((name) => name.includes('.') ? name.split('.')[0] : 'public'))];
  const policy: DataSourceResourcePolicy = {
    schemas: schemas.length > 0 ? schemas : ['public'],
    statementTimeout: 30000,
    fetchSize: 500
  };
  if (tables.length > 0) {
    policy.tables = tables;
  }
  if (views.length > 0) {
    policy.views = views;
  }
  if (functions.length > 0) policy.functions = functions;
  return policy;
}

export function updateDataSourceResourcePolicy(
  original: Record<string, unknown>,
  edits: Partial<Record<'tables' | 'views' | 'functions', string[]>>
): Record<string, unknown> {
  const policy = { ...original };
  for (const field of ['tables', 'views', 'functions'] as const) {
    const values = edits[field];
    if (values === undefined) continue;
    if (values.length > 0) policy[field] = [...values];
    else delete policy[field]; // Native policy lists are optional, but cannot be empty.
  }
  return policy;
}

export function configRefDataSourcePayload(configRef: string, resourcePolicy: Record<string, unknown>, databaseType: ExchangeDatabaseType, tenantIsolationMode: 'SQL_GUARD' | 'DATABASE_POLICY') {
  const normalizedConfigRef = configRef.trim();
  if (!normalizedConfigRef) {
    throw new DataSourceFieldError('configRef', '请选择服务端配置引用');
  }
  return {
    databaseType,
    credentialMode: 'CONFIG_REF',
    configRef: normalizedConfigRef,
    connectionConfig: {},
    resourcePolicy,
    tenantIsolationMode
  } as const;
}

export function managedDataSourcePayload(
  host: string,
  portText: string,
  database: string,
  sslMode: string,
  credentialId: string | undefined,
  resourcePolicy: Record<string, unknown>,
  databaseType: ExchangeDatabaseType,
  tenantIsolationMode: 'SQL_GUARD' | 'DATABASE_POLICY'
) {
  const normalizedHost = host.trim();
  const normalizedDatabase = database.trim();
  const port = Number(portText);
  if (!normalizedHost) {
    throw new DataSourceFieldError('host', '请输入 Host');
  }
  if (!/^\d+$/.test(portText.trim()) || port < 1 || port > 65535) {
    throw new DataSourceFieldError('port', '请输入有效端口');
  }
  if (!normalizedDatabase) {
    throw new DataSourceFieldError('database', '请输入 Database');
  }
  if (!credentialId || !/^[1-9][0-9]*$/.test(credentialId)) {
    throw new DataSourceFieldError('credentialId', '请选择数据库凭据');
  }
  return {
    databaseType,
    credentialMode: 'MANAGED',
    credentialId,
    connectionConfig: {
      host: normalizedHost,
      port,
      database: normalizedDatabase,
      sslMode
    },
    resourcePolicy,
    tenantIsolationMode
  } as const;
}
