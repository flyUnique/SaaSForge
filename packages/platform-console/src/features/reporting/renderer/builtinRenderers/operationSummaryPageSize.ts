import { DEFAULT_PAGE_SIZE, MAX_PAGE_SIZE } from '../../../../shared/api/pageTypes';

// The renderer contract accepts any integer, but slot reads use the platform page limits.
export function operationSummaryPageSize(value: unknown) {
  const size = typeof value === 'number' && Number.isFinite(value) ? Math.trunc(value) : DEFAULT_PAGE_SIZE;
  return Math.max(1, Math.min(MAX_PAGE_SIZE, size));
}
