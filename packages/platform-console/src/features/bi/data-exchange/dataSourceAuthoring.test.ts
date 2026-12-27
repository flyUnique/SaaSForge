import { describe, expect, it } from 'vitest';
import { configRefDataSourcePayload, invalidResourceField, defaultDataSourceResourcePolicy, managedDataSourcePayload, updateDataSourceResourcePolicy } from './dataSourceAuthoring';

describe('database source authoring', () => {
  it.each(['POSTGRESQL', 'MYSQL', 'CLICKHOUSE'] as const)('preserves %s identity, credentials and function policy', type => {
    const policy = defaultDataSourceResourcePolicy(['reporting.record'], [], ['toDate', 'sum']);
    const payload = managedDataSourcePayload('db.internal', '8443', 'reporting', 'VERIFY_FULL',
      '9007199254740993', policy, type, 'SQL_GUARD');
    expect(payload.databaseType).toBe(type);
    expect(payload.resourcePolicy.functions).toEqual(['toDate', 'sum']);
    expect(payload.resourcePolicy.schemas).toEqual(['reporting']);
    expect(payload.connectionConfig).toEqual({ host: 'db.internal', port: 8443, database: 'reporting', sslMode: 'VERIFY_FULL' });
    expect(payload).toMatchObject({ credentialMode: 'MANAGED', credentialId: '9007199254740993' });
    expect(payload).not.toHaveProperty('credentialPlaintext');
    expect(configRefDataSourcePayload('configured-source', policy, type, 'SQL_GUARD'))
      .toMatchObject({ databaseType: type, tenantIsolationMode: 'SQL_GUARD', configRef: 'configured-source' });
  });

  it('retains PostgreSQL database policy and refuses incomplete authoring inputs', () => {
    expect(configRefDataSourcePayload('current', defaultDataSourceResourcePolicy(), 'POSTGRESQL', 'DATABASE_POLICY'))
      .toMatchObject({ tenantIsolationMode: 'DATABASE_POLICY' });
    expect(() => managedDataSourcePayload('db', '0', 'reporting', 'DISABLE', '9007199254740993',
      defaultDataSourceResourcePolicy(), 'MYSQL', 'SQL_GUARD')).toThrow('有效端口');
  });

  it.each(['1e3', '0xFF', '8000.0', '65536', '-1', ''])('rejects an invalid decimal port %s on the port field', port => {
    expect(() => managedDataSourcePayload('db', port, 'reporting', 'DISABLE', '9007199254740993',
      defaultDataSourceResourcePolicy(), 'MYSQL', 'SQL_GUARD')).toThrow(expect.objectContaining({ field: 'port' }));
  });

  it('checks SQL identifiers and per-database function case before creating a source', () => {
    expect(invalidResourceField({ tables: ['public.a.b'], views: ['Foo'] }, 'MYSQL')?.field).toBe('tables');
    expect(invalidResourceField({ tables: ['public.a'], views: ['Foo'] }, 'CLICKHOUSE')?.field).toBe('views');
    expect(invalidResourceField({ functions: ['reporting.toDate'] }, 'POSTGRESQL')?.field).toBe('functions');
    expect(invalidResourceField({ functions: ['reporting.toDate', 'sum'] }, 'CLICKHOUSE')).toBeUndefined();
    expect(invalidResourceField({ functions: ['toDate'] }, 'MYSQL')).toBeUndefined();
    expect(invalidResourceField({ tables: ['a'.repeat(64)] }, 'MYSQL')?.field).toBe('tables');
    expect(invalidResourceField({ views: ['a'.repeat(63)] }, 'POSTGRESQL')).toBeUndefined();
  });

  it('patches only explicitly edited resource lists and never expands the published schema authorization', () => {
    const original = Object.freeze({
      schemas: ['public', 'restricted_reporting'], tables: ['public.fact'], views: ['public.summary'], functions: ['count'],
      maxPoolSize: 3, connectionTimeout: 2500, statementTimeout: 7000, lockTimeout: 3000, fetchSize: 64
    });
    expect(updateDataSourceResourcePolicy(original, {})).toEqual(original);
    expect(updateDataSourceResourcePolicy(original, { tables: ['other_schema.fact'] })).toEqual({
      ...original, tables: ['other_schema.fact']
    });
    expect(original.tables).toEqual(['public.fact']);
    expect(original.schemas).toEqual(['public', 'restricted_reporting']);
  });

  it('distinguishes an explicitly cleared list from an untouched list without inserting optional policy defaults', () => {
    const original = { tables: ['public.fact'], views: ['public.summary'], functions: ['count'] };
    expect(updateDataSourceResourcePolicy(original, { views: [], functions: undefined })).toEqual({
      tables: ['public.fact'], functions: ['count']
    });
    expect(updateDataSourceResourcePolicy(original, { functions: ['sum'] })).toEqual({
      ...original, functions: ['sum']
    });
    expect(updateDataSourceResourcePolicy({}, {})).toEqual({});
  });
});
