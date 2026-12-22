import dayjs from 'dayjs';
import type { LedgerDefinitionView, LedgerValue } from './types';

export { ledgerDecimalPattern } from '../../shared/api/ledgerTypes';

/** Display original decimals verbatim; never round by converting to a JS number. */
export function formatLedgerValue(value: LedgerValue | undefined): string {
  if (!value || value.type === 'NULL') return '—';
  if (value.type === 'BOOLEAN') return value.value === 'true' ? '是' : '否';
  if (value.type === 'DATETIME') return dayjs(value.value).format('YYYY-MM-DD HH:mm:ss');
  return value.value;
}

export function initialLedgerParameters(definition: LedgerDefinitionView | undefined): Record<string, LedgerValue> {
  return Object.fromEntries((definition?.parameters ?? []).filter(parameter => parameter.type === 'NULL').map(parameter => [parameter.key, { type: 'NULL' as const }]));
}

export function normalizeLedgerGrouping(definition: LedgerDefinitionView | undefined, dimensions: string[]): string[] {
  if (!definition || dimensions.length === 0) return [];
  const required = new Set(definition.metrics.filter(metric => metric.aggregate === 'SUM').flatMap(metric => metric.unitDimensions));
  return definition.dimensions.filter(key => dimensions.includes(key) || required.has(key));
}
