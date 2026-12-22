import { afterEach, expect, it, vi } from 'vitest';
import { clearAuthSession, replaceAuthSession } from './authSessionStorage';
import { getFileParseDiagnosticArtifactBody } from './fileParsingDiagnosticBodyApi';

const session = { accessToken: 'synthetic-access', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'synthetic-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '123' };
const body = () => new Response('bytes', { headers: { 'Content-Type': 'image/png', 'Content-Disposition': 'inline; filename="synthetic.png"' } });
afterEach(() => { clearAuthSession(); window.localStorage.clear(); vi.unstubAllGlobals(); });

it('reads protected bytes at the API origin without depending on storage CORS or a signed URL', async () => {
  replaceAuthSession(session);
  const fetcher = vi.fn().mockResolvedValue(body());
  vi.stubGlobal('fetch', fetcher);
  const result = await getFileParseDiagnosticArtifactBody('9007199254740993', '9007199254740995');
  expect(result).toMatchObject({ filename: 'synthetic.png', contentType: 'image/png' });
  expect(result.blob.size).toBe(5);
  expect(fetcher).toHaveBeenCalledOnce();
  expect(fetcher.mock.calls[0][0]).toBe('/api/v1/file-parsing/requests/9007199254740993/artifacts/9007199254740995/content');
  expect(fetcher.mock.calls[0][1]).toMatchObject({ method: 'GET', cache: 'no-store', redirect: 'error', headers: { Authorization: 'Bearer synthetic-access' } });
});

it.each([['0', '2'], ['1', '../2'], ['1', '02'], ['1.0', '2']])('rejects invalid identities before IO: %s/%s', async (requestId, artifactId) => {
  const fetcher = vi.fn(); vi.stubGlobal('fetch', fetcher);
  await expect(getFileParseDiagnosticArtifactBody(requestId, artifactId)).rejects.toThrow('Invalid artifact identity');
  expect(fetcher).not.toHaveBeenCalled();
});

it('preserves an authorized backend denial without replaying a body or requesting a grant', async () => {
  const fetcher = vi.fn().mockResolvedValue(new Response(JSON.stringify({ success: false, code: 'FILE_ACCESS_DENIED', message: '无权查看文件' }), { status: 403, headers: { 'Content-Type': 'application/json' } }));
  vi.stubGlobal('fetch', fetcher);
  await expect(getFileParseDiagnosticArtifactBody('1', '2')).rejects.toMatchObject({ status: 403, code: 'FILE_ACCESS_DENIED', message: '无权查看文件' });
  expect(fetcher).toHaveBeenCalledOnce();
});

it('cancels body IO when the caller closes the preview', async () => {
  const controller = new AbortController();
  let pendingSignal: AbortSignal | undefined;
  const fetcher = vi.fn((_url: string, init: RequestInit) => new Promise<Response>((_resolve, reject) => {
    pendingSignal = init.signal as AbortSignal;
    pendingSignal.addEventListener('abort', () => reject(new DOMException('cancelled', 'AbortError')), { once: true });
  }));
  vi.stubGlobal('fetch', fetcher);
  const pending = getFileParseDiagnosticArtifactBody('1', '2', controller.signal);
  expect(fetcher).toHaveBeenCalledOnce();
  controller.abort();
  await expect(pending).rejects.toMatchObject({ name: 'AbortError' });
  expect(pendingSignal?.aborted).toBe(true);
});

it('aborts an old identity body request when the authentication session changes', async () => {
  replaceAuthSession(session);
  let pendingSignal: AbortSignal | undefined;
  const fetcher = vi.fn((_url: string, init: RequestInit) => new Promise<Response>((_resolve, reject) => {
    pendingSignal = init.signal as AbortSignal;
    pendingSignal.addEventListener('abort', () => reject(new DOMException('cancelled', 'AbortError')), { once: true });
  }));
  vi.stubGlobal('fetch', fetcher);
  const pending = getFileParseDiagnosticArtifactBody('1', '2');
  expect(fetcher).toHaveBeenCalledOnce();
  replaceAuthSession({ ...session, sessionId: '456' });
  await expect(pending).rejects.toMatchObject({ name: 'StaleAuthSessionError' });
  expect(pendingSignal?.aborted).toBe(true);
});

it('uses the standard Chinese network error without exposing the storage URL', async () => {
  const fetcher = vi.fn().mockRejectedValue(new TypeError('Failed to fetch'));
  vi.stubGlobal('fetch', fetcher);
  await expect(getFileParseDiagnosticArtifactBody('1', '2')).rejects.toMatchObject({ kind: 'network', message: '网络异常' });
  expect(fetcher).toHaveBeenCalledOnce();
});
