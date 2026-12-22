import { afterEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession, setAuthSession } from './authSessionStorage';
import { getAiInvocation, getAiInvocationDebug, listAiInvocations } from './aiInvocationApi';

describe('aiInvocationApi', () => {
  it('ties model debug payloads to the requested invocation and cancels reads with the owner', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(response({ invocation: invocationResponse(), attempts: [] }))
      .mockResolvedValueOnce(response({ items: [], pageNo: 1, pageSize: 20, total: '0', totalPages: '0', hasNext: false }));
    vi.stubGlobal('fetch', fetchMock);
    const { signal } = new AbortController();
    await expect(getAiInvocationDebug('5002', signal)).rejects.toThrow('调试记录与当前模型调用不一致');
    await listAiInvocations({ pageNo: 1, pageSize: 20 }, signal);
    expect(fetchMock).toHaveBeenCalledTimes(2);
    for (const [, options] of fetchMock.mock.calls) expect(options).toMatchObject({ cache: 'no-store', signal });
  });

  it.each([undefined, '1'])('requires the current numeric attempt count %s', async attemptCount => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response(invocationResponse({ attemptCount }))));
    await expect(getAiInvocation('5001')).rejects.toThrow();
  });
  afterEach(() => {
    clearAuthSession();
    vi.unstubAllGlobals();
  });

  it('lists AI invocations with pagination and trusted bearer context', async () => {
    const fetchMock = vi.fn().mockResolvedValue(response({
      items: [invocationResponse()],
      total: '1',
      pageNo: 2,
      pageSize: 10,
      totalPages: '1',
      hasNext: false
    }));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const page = await listAiInvocations({ pageNo: 2, pageSize: 10 });

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/ai/invocations?pageNo=2&pageSize=10',
      expect.objectContaining({
        headers: expect.objectContaining({ Authorization: 'Bearer access-token' })
      })
    );
    expect(page.items[0]).toMatchObject({
      invocationId: '5001',
      invocationType: 'AGENT_MODEL_TURN',
      status: 'SUCCEEDED',
      attemptCount: 1
    });
    expect(page.pageNo).toBe(2);
  });

  it('loads sensitive-capable AI invocation detail without client authority fields', async () => {
    const fetchMock = vi.fn().mockResolvedValue(response(invocationResponse({ result: '{"text":"done"}', request: '{"systemPrompt":"synthetic prompt"}', requestStatus: 'AVAILABLE' })));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const detail = await getAiInvocation('5001');

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/ai/invocations/5001',
      expect.objectContaining({
        headers: expect.objectContaining({ Authorization: 'Bearer access-token' })
      })
    );
    expect(detail.result).toBe('{"text":"done"}');
    expect(detail).toMatchObject({ request: '{"systemPrompt":"synthetic prompt"}', requestStatus: 'AVAILABLE' });
    expect(JSON.stringify(fetchMock.mock.calls[0]?.[1] ?? {})).not.toContain('tenantId');
    expect(JSON.stringify(fetchMock.mock.calls[0]?.[1] ?? {})).not.toContain('appId');
    expect(JSON.stringify(fetchMock.mock.calls[0]?.[1] ?? {})).not.toContain('userId');
  });

  it('forwards diagnostic filters and parses the immutable debug timeline', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(response({
        items: [invocationResponse()], total: '1', pageNo: 1, pageSize: 20, totalPages: '1', hasNext: false
      }))
      .mockResolvedValueOnce(response({
        invocation: invocationResponse(),
        contextSnapshotPayload: '{"messageCount":1}',
        attempts: [{
          attemptId: '5101', attemptNo: 1, status: 'SUCCEEDED', providerRequestId: 'provider-1',
          safeErrorCode: null, summaryPayload: '{}', startedAt: '2026-08-29T08:00:00Z',
          finishedAt: '2026-08-29T08:00:20Z', durationMillis: '20000'
        }]
      }));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await listAiInvocations({
      pageNo: 1, pageSize: 20, invocationType: 'AGENT_MODEL_TURN', status: 'SUCCEEDED',
      providerCode: 'oneapi', modelName: 'gpt-5.6', bizType: 'AGENT_RUN', bizId: '6001',
      createdFrom: '2026-08-29T00:00:00Z', createdTo: '2026-08-30T00:00:00Z'
    });
    const debug = await getAiInvocationDebug('5001');

    expect(fetchMock.mock.calls[0]?.[0]).toBe(
      '/api/v1/ai/invocations?pageNo=1&pageSize=20&invocationType=AGENT_MODEL_TURN&status=SUCCEEDED&providerCode=oneapi&modelName=gpt-5.6&bizType=AGENT_RUN&bizId=6001&createdFrom=2026-08-29T00%3A00%3A00Z&createdTo=2026-08-30T00%3A00%3A00Z'
    );
    expect(fetchMock.mock.calls[1]?.[0]).toBe('/api/v1/ai/invocations/5001/debug');
    expect(debug.attempts[0]).toMatchObject({ attemptId: '5101', attemptNo: 1, durationMillis: 20000 });
  });
});

function response(data: unknown) {
  return {
    ok: true,
    json: async () => ({ success: true, data })
  };
}

function invocationResponse(overrides: Record<string, unknown> = {}) {
  return {
    invocationId: '5001',
    invocationType: 'AGENT_MODEL_TURN',
    useCaseCode: null,
    bizType: 'agent_run',
    bizId: '6001',
    templateVersion: null,
    providerCode: 'oneapi',
    modelName: 'gpt-5.6',
    asyncJobId: '7001',
    providerRequestId: 'provider-1',
    providerErrorCode: null,
    resultSummaryPayload: '{"safeSummary":"done"}',
    result: null,
    status: 'SUCCEEDED',
    attemptCount: 1,
    leaseExpiresAt: null,
    nextAttemptAt: null,
    lastAttemptAt: '2026-08-29T08:00:00Z',
    retentionExpiresAt: '2026-09-05T08:00:00Z',
    createdAt: '2026-08-29T08:00:00Z',
    completedAt: '2026-08-29T08:00:20Z',
    updatedAt: '2026-08-29T08:00:20Z',
    ...overrides
  };
}
