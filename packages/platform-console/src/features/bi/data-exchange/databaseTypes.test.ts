import { describe, expect, it } from 'vitest';
import { databaseDefaults, databaseTypeLabel, departmentPredicate, parseDatabaseType, tlsModes } from './databaseTypes';

describe('Exchange database contracts', () => {
  it('keeps all three database identities exact and rejects unknown values', () => {
    for (const value of ['POSTGRESQL', 'MYSQL', 'CLICKHOUSE']) expect(parseDatabaseType(value)).toBe(value);
    for (const value of ['ORACLE', 'mysql', 0, null, undefined]) expect(() => parseDatabaseType(value)).toThrow();
    expect(databaseTypeLabel('MYSQL')).toBe('MySQL');
    expect(databaseTypeLabel('CLICKHOUSE')).toBe('ClickHouse');
  });

  it('uses database-specific ports and verified TLS for new external types', () => {
    expect(databaseDefaults('MYSQL')).toEqual({ port: '3306', sslMode: 'VERIFY_FULL' });
    expect(databaseDefaults('CLICKHOUSE')).toEqual({ port: '8443', sslMode: 'VERIFY_FULL' });
    expect(tlsModes('CLICKHOUSE')).toEqual(['DISABLE', 'VERIFY_FULL']);
    expect(tlsModes('MYSQL')).not.toContain('PREFER');
  });

  it('shows a bindable department predicate in the selected SQL dialect', () => {
    expect(departmentPredicate('POSTGRESQL')).toBe('f.org_id = ANY(:__orgIds)');
    expect(departmentPredicate('MYSQL')).toBe('f.org_id IN (:__orgIds)');
    expect(departmentPredicate('CLICKHOUSE')).toBe('f.org_id IN (:__orgIds)');
  });
});
