import { afterEach, describe, expect, it, vi } from 'vitest';

import { getAsyncJob, listAsyncJobs } from './asyncJobApi';
import { clearAuthSession, setAuthSession } from './authSessionStorage';

describe('asyncJobApi execution scope', () => {
  afterEach(() => {
    clearAuthSession();
    vi.unstubAllGlobals();
  });

  it('trims text filters and omits blank filters from list queries', async () => {
    const fetch = vi.fn().mockResolvedValue(response({ items: [], total: '0', pageNo: 1, pageSize: 20, totalPages: '0', hasNext: false }));
    vi.stubGlobal('fetch', fetch);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await listAsyncJobs({ pageNo: 1, pageSize: 20, jobType: '  job & task  ', bizType: ' \t ' });

    const url = new URL(fetch.mock.calls[0][0], 'https://example.test');
    expect(url.searchParams.get('jobType')).toBe('job & task');
    expect(url.searchParams.has('bizType')).toBe(false);
    expect(url.searchParams.has('bizId')).toBe(false);
  });

  it.each([
    { executionScope: 'PLATFORM', sourceAppId: null },
    { executionScope: 'APP', sourceAppId: '9007199254740993' },
    { executionScope: 'APP', sourceAppId: '2' }
  ])('preserves $executionScope execution and App $sourceAppId in list and detail', async (scope) => {
    const record = { ...jobResponse(), ...scope, status: 'RUNNING', cancellationRequestedAt: '2026-09-20T00:00:30Z' };
    vi.stubGlobal('fetch', vi.fn()
      .mockResolvedValueOnce(response({ items: [{ ...record, steps: undefined, payload: undefined, resultPayload: undefined, canRetry: false, canCancel: false }], total: '1', pageNo: 1, pageSize: 20, totalPages: '1', hasNext: false }))
      .mockResolvedValueOnce(response(record)));
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const summary = (await listAsyncJobs({ pageNo: 1, pageSize: 20 })).items[0];
    expect(summary).toMatchObject({ ...scope, cancellationRequestedAt: record.cancellationRequestedAt, canCancel: false, canRetry: false });
    expect(summary).not.toHaveProperty('steps');
    expect(summary).not.toHaveProperty('payload');
    expect(await getAsyncJob('301')).toMatchObject({ ...scope, cancellationRequestedAt: record.cancellationRequestedAt });
  });

  it.each([
    { executionScope: 'PLATFORM', sourceAppId: '1' },
    { executionScope: 'PLATFORM', sourceAppId: undefined },
    { executionScope: 'APP', sourceAppId: null },
    { executionScope: 'APP', sourceAppId: '' },
    { executionScope: 'APP', sourceAppId: 9007199254740992 },
    { executionScope: 'GLOBAL', sourceAppId: null },
    { executionScope: undefined, sourceAppId: '1' }
  ])('rejects contradictory or missing execution context %j', async (scope) => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({ ...jobResponse(), ...scope })));
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await expect(getAsyncJob('301')).rejects.toThrow();
  });
});

function response(data: unknown) {
  return { ok: true, json: async () => ({ success: true, data }) };
}

function jobResponse() {
  return {
    jobId: '301', tenantId: '10', jobType: 'scheduled-task',
    executionScope: 'PLATFORM', sourceAppId: null,
    payload: {}, maxAttempts: 3, triggerMode: 'SCHEDULED', priority: 0,
    status: 'SUCCEEDED', attempts: 1, progressPercent: 100, resultPayload: {},
    createdAt: '2026-09-20T00:00:00Z', updatedAt: '2026-09-20T00:01:00Z', versionNo: '1', steps: []
  };
}
