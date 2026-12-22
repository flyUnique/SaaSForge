import type { ExchangeDatabaseType } from '../../../shared/api/dataExchangeApi';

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
    throw new Error('请选择服务端配置引用');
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
    throw new Error('请输入 Host');
  }
  if (!Number.isInteger(port) || port < 1 || port > 65535) {
    throw new Error('请输入有效端口');
  }
  if (!normalizedDatabase) {
    throw new Error('请输入 Database');
  }
  if (!credentialId || !/^[1-9][0-9]*$/.test(credentialId)) {
    throw new Error('请选择数据库凭据');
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
