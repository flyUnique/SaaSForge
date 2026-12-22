import { DEFAULT_PAGE_QUERY, MAX_PAGE_SIZE } from './pageTypes';
import type { PageQuery, PageResult } from './pageTypes';
import { longNumber } from './strictValues';

type RawPageResult = {
  items?: unknown;
  total?: unknown;
  pageNo?: unknown;
  pageSize?: unknown;
  totalPages?: unknown;
  hasNext?: unknown;
};

export function parsePageResult<T>(
  value: unknown,
  parseItem: (item: unknown) => T = (item) => item as T
): PageResult<T> {
  if (!value || typeof value !== 'object') {
    throw new Error('Invalid page result');
  }

  const raw = value as RawPageResult;
  if (!Array.isArray(raw.items) || typeof raw.hasNext !== 'boolean') {
    throw new Error('Invalid page result');
  }

  return {
    items: raw.items.map(parseItem),
    total: parseLongCounter(raw.total),
    pageNo: parsePositiveInteger(raw.pageNo),
    pageSize: parsePositiveInteger(raw.pageSize),
    totalPages: parseLongCounter(raw.totalPages),
    hasNext: raw.hasNext
  };
}

export function normalizePageQuery(query: Partial<PageQuery> = {}): PageQuery {
  const pageNo = query.pageNo ?? DEFAULT_PAGE_QUERY.pageNo;
  const pageSize = query.pageSize ?? DEFAULT_PAGE_QUERY.pageSize;
  assertPositiveSafeInteger(pageNo);
  assertPositiveSafeInteger(pageSize);

  if (pageSize > MAX_PAGE_SIZE) {
    throw new Error('Invalid page query');
  }

  return {
    pageNo,
    pageSize
  };
}

export function toPageQuerySearchParams(query: PageQuery) {
  const normalizedQuery = normalizePageQuery(query);
  const params = new URLSearchParams();
  params.set('pageNo', String(normalizedQuery.pageNo));
  params.set('pageSize', String(normalizedQuery.pageSize));
  return params;
}

function parsePositiveInteger(value: unknown) {
  const parsedValue = parseNonNegativeInteger(value);
  if (parsedValue < 1) {
    throw new Error('Invalid page result');
  }
  return parsedValue;
}

function parseLongCounter(value: unknown) {
  try { return longNumber(value); } catch { throw new Error('Invalid page result'); }
}

function parseNonNegativeInteger(value: unknown) {
  const parsedValue = typeof value === 'number' ? value : Number.NaN;

  if (
    !Number.isFinite(parsedValue) ||
    !Number.isInteger(parsedValue) ||
    !Number.isSafeInteger(parsedValue) ||
    parsedValue < 0
  ) {
    throw new Error('Invalid page result');
  }

  return parsedValue;
}

function assertPositiveSafeInteger(value: number) {
  if (!Number.isInteger(value) || !Number.isSafeInteger(value) || value < 1) {
    throw new Error('Invalid page query');
  }
}
