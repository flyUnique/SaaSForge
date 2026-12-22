import { afterEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession, setAuthSession } from './authSessionStorage';
import { createExchangeQueryVersion, inferExchangeQueryOutputSchema } from './dataExchangeApi';

describe('query data source version IDs', () => {
  afterEach(() => {
    clearAuthSession();
    vi.unstubAllGlobals();
  });

  it.each(['2098227000000000002', '42'])('preserves %s in schema inference and draft requests', async (dataSourceVersionId) => {
    const fetcher = vi.fn().mockImplementation(async (url: string, init: RequestInit) => {
      expect(JSON.parse(String(init.body)).dataSourceVersionId).toBe(dataSourceVersionId);
      const data = url.endsWith('/infer')
        ? [{ name: 'amount', type: 'DECIMAL', sensitive: false }]
        : {
            resourceType: 'QUERY', resourceId: '2102754968116187138',
            versionId: '2102754968116187139', versionNo: 1,
            source: 'ONLINE', status: 'DRAFT', contentDigest: 'digest'
          };
      return new Response(JSON.stringify({ success: true, data }), { status: 200 });
    });
    vi.stubGlobal('fetch', fetcher);
    setAuthSession({ accessToken: 'token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await expect(inferExchangeQueryOutputSchema({
      dataSourceVersionId, dataScope: 'PLATFORM', sql: 'SELECT 1 AS amount'
    })).resolves.toEqual([{ name: 'amount', type: 'DECIMAL', sensitive: false }]);
    await expect(createExchangeQueryVersion('2102754968116187138', {
      dataSourceVersionId, dataScope: 'PLATFORM', sql: 'SELECT 1 AS amount',
      parameterSchema: {}, outputSchema: [{ name: 'amount', type: 'DECIMAL' }],
      maxRows: 100, queryTimeoutSeconds: 15
    })).resolves.toMatchObject({ versionId: '2102754968116187139', status: 'DRAFT' });
  });

  it.each(['', '0', '-1', '1.5', 'invalid'])('rejects invalid ID %s before sending', async (dataSourceVersionId) => {
    const fetcher = vi.fn();
    vi.stubGlobal('fetch', fetcher);
    await expect(inferExchangeQueryOutputSchema({
      dataSourceVersionId, dataScope: 'PLATFORM', sql: 'SELECT 1 AS amount'
    })).rejects.toThrow('Invalid id');
    expect(fetcher).not.toHaveBeenCalled();
  });
});
