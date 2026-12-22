import { afterEach, describe, expect, it, vi } from 'vitest';
import { clearAuthSession, replaceAuthSession, setAuthSession } from './authSessionStorage';
import { ApiError, requestJsonSource, StaleAuthSessionError } from './httpClient';

const precise = '{"amount":9007199254740993.01,"nested":[0.123456789012345678901,{"power":1.234567890123456789e+80},null,false]}';
const session = (token: string) => ({ accessToken: token, refreshToken: `${token}-refresh`, accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
const response = (data: string, status = 200) => new Response(data, { status, headers: { 'Content-Type': 'application/json' } });
afterEach(() => { clearAuthSession(); vi.unstubAllGlobals(); });

describe('authenticated JSON source transport', () => {
  it.each([precise, '9007199254740993.01', 'null', '[1e400,"text",true]'])('keeps arbitrary data tokens through the response envelope: %s', async (data) => {
    setAuthSession(session('source-token'));
    const fetcher = vi.fn().mockResolvedValue(response(`{"success":true,"data":${data}}`));
    vi.stubGlobal('fetch', fetcher);
    const result = await requestJsonSource('/file-parsing/debug/revisions/1/expected');
    expect(result.literal).toBe(data);
    expect(fetcher.mock.calls[0][1].headers.Authorization).toBe('Bearer source-token');
  });

  it.each(['{}', '{"success":true}', '{"success":"true","data":null}', '{"success":true,"data":1,"data":2}'])('rejects incomplete/ambiguous envelopes: %s', async (data) => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response(data)));
    await expect(requestJsonSource('/file-parsing/debug/revisions/1/expected')).rejects.toMatchObject({ code: 'API_RESPONSE_INVALID' });
  });

  it('retains permission and CAS errors instead of returning a source tree', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response('{"success":false,"code":"FORBIDDEN","message":"无权读取","details":{"reason":"revoked"}}', 403)));
    await expect(requestJsonSource('/file-parsing/debug/revisions/1/expected')).rejects.toEqual(expect.objectContaining<Partial<ApiError>>({ kind: 'permission', status: 403, code: 'FORBIDDEN', details: expect.objectContaining({ reason: 'revoked' }) }));
  });

  it('refreshes 401 through the existing session transport and preserves the retried bytes', async () => {
    setAuthSession(session('old'));
    const fetcher = vi.fn().mockResolvedValueOnce(response('{"success":false,"message":"expired"}', 401))
      .mockResolvedValueOnce(response(JSON.stringify({ success: true, data: { status: 'AUTHENTICATED', tokenType: 'Bearer', ...session('new') } })))
      .mockResolvedValueOnce(response(`{"success":true,"data":${precise}}`));
    vi.stubGlobal('fetch', fetcher);
    expect((await requestJsonSource('/file-parsing/debug/revisions/1/expected')).literal).toBe(precise);
    expect(fetcher.mock.calls[1][0]).toBe('/api/v1/auth/refresh');
    expect(fetcher.mock.calls[2][1].headers.Authorization).toBe('Bearer new');
  });

  it('discards an old-session response and respects AbortSignal', async () => {
    setAuthSession(session('old'));
    let finish!: (value: Response) => void;
    vi.stubGlobal('fetch', vi.fn(() => new Promise<Response>(resolve => { finish = resolve; })));
    const pending = requestJsonSource('/file-parsing/debug/revisions/1/expected');
    replaceAuthSession(session('other'));
    finish(response(`{"success":true,"data":${precise}}`));
    await expect(pending).rejects.toBeInstanceOf(StaleAuthSessionError);
    const controller = new AbortController(); controller.abort();
    await expect(requestJsonSource('/file-parsing/debug/revisions/1/expected', { signal: controller.signal })).rejects.toMatchObject({ name: 'AbortError' });
  });
});
