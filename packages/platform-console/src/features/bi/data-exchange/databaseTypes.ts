import type { ExchangeDatabaseType } from '../../../shared/api/dataExchangeApi';

export { parseDatabaseType } from '../../../shared/api/dataExchangeApi';

export const databaseTypeOptions = [
  { value: 'POSTGRESQL', label: 'PostgreSQL' },
  { value: 'MYSQL', label: 'MySQL' },
  { value: 'CLICKHOUSE', label: 'ClickHouse' }
] as const;

export function databaseTypeLabel(type: ExchangeDatabaseType): string {
  return databaseTypeOptions.find(option => option.value === type)?.label ?? type;
}

export function databaseDefaults(type: ExchangeDatabaseType): { port: string; sslMode: string } {
  if (type === 'MYSQL') return { port: '3306', sslMode: 'VERIFY_FULL' };
  if (type === 'CLICKHOUSE') return { port: '8443', sslMode: 'VERIFY_FULL' };
  return { port: '5432', sslMode: 'DISABLE' };
}

export function tlsModes(type: ExchangeDatabaseType): string[] {
  if (type === 'CLICKHOUSE') return ['DISABLE', 'VERIFY_FULL'];
  if (type === 'MYSQL') return ['DISABLE', 'REQUIRE', 'VERIFY_CA', 'VERIFY_FULL'];
  return ['DISABLE', 'ALLOW', 'PREFER', 'REQUIRE', 'VERIFY_CA', 'VERIFY_FULL'];
}

export function departmentPredicate(type: ExchangeDatabaseType): string {
  return type === 'POSTGRESQL' ? 'f.org_id = ANY(:__orgIds)' : 'f.org_id IN (:__orgIds)';
}
