import { describe, expect, it } from 'vitest';

import { normalizePageQuery, parsePageResult, toPageQuerySearchParams } from './pageResult';

describe('pageResult', () => {
  it('parses a backend page result and normalizes numeric totals', () => {
    const result = parsePageResult<{ id: string }>({
      items: [{ id: 'order-1' }],
      total: '41',
      pageNo: 2,
      pageSize: 20,
      totalPages: '3',
      hasNext: true
    });

    expect(result).toEqual({
      items: [{ id: 'order-1' }],
      total: 41,
      pageNo: 2,
      pageSize: 20,
      totalPages: 3,
      hasNext: true
    });
  });

  it('rejects malformed page results', () => {
    expect(() => parsePageResult({ items: {}, total: 'x' })).toThrow('Invalid page result');
  });

  it.each(['total', 'totalPages'] as const)('rejects numeric %s instead of accepting an alternate Long representation', field => {
    const page = { items: [], total: '0', pageNo: 1, pageSize: 20, totalPages: '0', hasNext: false };
    expect(() => parsePageResult({ ...page, [field]: 0 })).toThrow();
  });
  it.each(['pageNo', 'pageSize'] as const)('requires numeric integer %s', field => {
    const page = { items: [], total: '0', pageNo: 1, pageSize: 20, totalPages: '0', hasNext: false };
    expect(() => parsePageResult({ ...page, [field]: String(page[field]) })).toThrow();
  });

  it('rejects unsafe integer totals instead of silently losing precision', () => {
    expect(() =>
      parsePageResult({
        items: [],
        total: '9007199254740993',
        pageNo: 1,
        pageSize: 20,
        totalPages: 1,
        hasNext: false
      })
    ).toThrow('Invalid page result');
  });

  it('serializes page query parameters', () => {
    expect(toPageQuerySearchParams({ pageNo: 3, pageSize: 50 }).toString()).toBe(
      'pageNo=3&pageSize=50'
    );
  });

  it('normalizes missing page query values to the backend defaults', () => {
    expect(normalizePageQuery({})).toEqual({
      pageNo: 1,
      pageSize: 20
    });
  });

  it('rejects page queries outside the shared contract', () => {
    expect(() => toPageQuerySearchParams({ pageNo: 0, pageSize: 20 })).toThrow(
      'Invalid page query'
    );
    expect(() => toPageQuerySearchParams({ pageNo: 1, pageSize: 101 })).toThrow(
      'Invalid page query'
    );
  });
});
