import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { clearAuthSession, setAuthSession } from './authSessionStorage';
import { ApiError, requestJson, requestJsonSource } from './httpClient';

beforeEach(() => {
  setAuthSession({
    accessToken: 'service-error-test-token',
    accessTokenExpiresAt: '2099-01-01T00:00:00Z',
    refreshToken: 'service-error-test-refresh',
    refreshTokenExpiresAt: '2099-02-01T00:00:00Z',
    sessionId: '9001'
  });
});

afterEach(() => {
  clearAuthSession();
  vi.unstubAllGlobals();
});

describe.each([
  { name: 'requestJson', request: requestJson },
  { name: 'requestJsonSource', request: requestJsonSource }
])('$name response failures', ({ request }) => {
  it.each([
    { status: 500, body: '', contentType: 'application/json' },
    { status: 502, body: '', contentType: 'application/json' },
    { status: 500, body: '<html><body>Internal Server Error</body></html>', contentType: 'text/html' },
    { status: 502, body: '<html><body>Bad Gateway</body></html>', contentType: 'text/html' },
    { status: 500, body: '{"error":"upstream unavailable"}', contentType: 'application/json' },
    { status: 502, body: '[]', contentType: 'application/json' }
  ])('reports service unavailability for an invalid $status body: $body', async ({ status, body, contentType }) => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(body, {
      status,
      headers: { 'Content-Type': contentType }
    })));

    await expect(request('/file-parsing/catalog/tools?stageCode=PREPROCESS')).rejects.toMatchObject({
      name: 'ApiError',
      kind: 'server',
      status,
      code: undefined,
      message: '服务暂时不可用，请稍后重试'
    });
  });

  it('retains a structured backend 500 error and its details', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify({
      success: false,
      code: 'CATALOG_UNAVAILABLE',
      message: '工具目录暂不可用',
      details: { reason: 'catalog_loading', retryable: true }
    }), { status: 500, headers: { 'Content-Type': 'application/json' } })));

    await expect(request('/file-parsing/catalog/tools')).rejects.toMatchObject({
      name: 'ApiError',
      kind: 'server',
      status: 500,
      code: 'CATALOG_UNAVAILABLE',
      message: '工具目录暂不可用',
      details: { reason: 'catalog_loading', retryable: true }
    });
  });

  it.each(['{}', '{"success":true}', '{"success":"true","data":[]}'])(
    'still rejects an invalid 200 response envelope: %s', async (body) => {
      vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(body, { status: 200 })));

      await expect(request('/file-parsing/catalog/tools')).rejects.toMatchObject({
        kind: 'server',
        status: 200,
        code: 'API_RESPONSE_INVALID'
      });
    }
  );

  it('still rejects malformed JSON in a 200 response', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('{"success":true,', { status: 200 })));

    await expect(request('/file-parsing/catalog/tools')).rejects.toBeInstanceOf(ApiError);
  });

  it('does not automatically replay a POST after an empty 502 response', async () => {
    const fetcher = vi.fn().mockResolvedValue(new Response('', { status: 502 }));
    vi.stubGlobal('fetch', fetcher);

    await expect(request('/file-parsing/debug/requests', {
      method: 'POST',
      body: '{"profileCode":"published-profile"}'
    })).rejects.toMatchObject({
      kind: 'server',
      status: 502,
      message: '服务暂时不可用，请稍后重试'
    });
    expect(fetcher).toHaveBeenCalledOnce();
  });
});
