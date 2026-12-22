import { afterEach, describe, expect, it, vi } from 'vitest';
import { clearAuthSession, setAuthSession } from './authSessionStorage';
import { listDataSourceConfigRefs } from './dataExchangeApi';

describe('database types in configured source references', () => {
  afterEach(() => { clearAuthSession(); vi.unstubAllGlobals(); });

  it.each(['POSTGRESQL', 'MYSQL', 'CLICKHOUSE', 'ORACLE'] as const)('validates the actual %s server catalog', async databaseType => {
    setAuthSession({ accessToken: 'fixture-access', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify({ success: true,
      data: [{ label: 'reader', configRef: 'saasforge.data-exchange.sources.reader', current: false, databaseType }]
    }), { status: 200 })));
    if (databaseType === 'ORACLE') await expect(listDataSourceConfigRefs()).rejects.toThrow('不支持');
    else await expect(listDataSourceConfigRefs()).resolves.toEqual([
      { label: 'reader', configRef: 'saasforge.data-exchange.sources.reader', current: false, databaseType }
    ]);
  });
});
