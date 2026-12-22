import { afterEach, describe, expect, it, vi } from 'vitest';
import { clearAuthSession, replaceAuthSession } from './authSessionStorage';
import { createFileAccessUrl, directUploadFile, getFileByCode, listFilesByBizRef } from './fileApi';
import { pauseAuthenticatedRequests, StaleAuthSessionError } from './httpClient';

const asset = { fileCode: 'FILE-1', originalFilename: 'report.txt', contentType: 'text/plain', extension: 'txt',
  sizeBytes: '12', checksumSha256: null, uploadMode: 'DIRECT', status: 'AVAILABLE', sensitivityLevel: 'INTERNAL',
  uploadExpiresAt: null, createdAt: '2026-09-09 06:24:34', updatedAt: '2026-09-09 06:24:34' };
const access = { fileCode: 'FILE-1', action: 'PREVIEW', url: 'https://storage.example.test/authorized', method: 'GET',
  headers: {}, expiresAt: '2026-09-09 07:24:34', contentType: 'text/plain', filename: 'report.txt' };
const session = (accessToken: string) => ({ accessToken, refreshToken: `${accessToken}-refresh`, accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
const options = { filePurpose: 'IM_ATTACHMENT', bizType: 'IM_ATTACHMENT_DRAFT', bizId: '9007199254740993', bizRole: 'IM_ATTACHMENT' };
const reply = (data: unknown) => new Response(JSON.stringify({ success: true, data: data && typeof data === 'object' && 'accessToken' in data ? { status: 'AUTHENTICATED', tokenType: 'Bearer', ...data } : data }), { status: 200 });
const operations = {
  upload: (signal?: AbortSignal) => directUploadFile(new File(['hello world!'], 'report.txt'), options, signal),
  access: (signal?: AbortSignal) => createFileAccessUrl('FILE-1', {}, signal),
  get: (signal?: AbortSignal) => getFileByCode('FILE-1', signal),
  list: (signal?: AbortSignal) => listFilesByBizRef(options, signal)
};

describe('File shared transport compatibility', () => {
  afterEach(() => { clearAuthSession(); vi.unstubAllGlobals(); });
  it.each(Object.keys(operations) as (keyof typeof operations)[])('%s waits at the auth gate and rejects stale response', async (kind) => {
    replaceAuthSession(session('A'));
    let resolve!: (value: Response) => void;
    const fetcher = vi.fn(() => new Promise<Response>((done) => { resolve = done; }));
    vi.stubGlobal('fetch', fetcher);
    const resume = pauseAuthenticatedRequests();
    const pending = operations[kind]();
    expect(fetcher).not.toHaveBeenCalled();
    resume();
    await vi.waitFor(() => expect(fetcher).toHaveBeenCalledOnce());
    replaceAuthSession(session('B'));
    resolve(reply(kind === 'list' ? [asset] : kind === 'access' ? access : asset));
    await expect(pending).rejects.toBeInstanceOf(StaleAuthSessionError);
  });
  it('uploads with the original multipart body after one refresh and preserves string byte sizes', async () => {
    replaceAuthSession(session('A'));
    const requests: { url: string; init: RequestInit }[] = [];
    vi.stubGlobal('fetch', async (url: string, init: RequestInit) => {
      requests.push({ url, init });
      if (url.endsWith('/auth/refresh')) return reply(session('rotated'));
      if (requests.length === 1) return new Response(JSON.stringify({ success: false, code: 'AUTH_UNAUTHORIZED' }), { status: 401 });
      return reply(asset);
    });
    await expect(operations.upload()).resolves.toMatchObject({ fileCode: 'FILE-1', sizeBytes: 12 });
    expect(requests).toHaveLength(3);
    const first = requests[0].init;
    const retry = requests[2].init;
    expect(first.body).toBeInstanceOf(FormData);
    expect(retry.body).toBe(first.body);
    expect((first.body as FormData).get('bizId')).toBe('9007199254740993');
    expect(new Headers(first.headers).has('Content-Type')).toBe(false);
    expect(new Headers(retry.headers).get('Authorization')).toBe('Bearer rotated');
  });
  it('returns authorized external access destinations without fetching them or forwarding Bearer', async () => {
    const fetcher = vi.fn().mockResolvedValue(reply(access));
    vi.stubGlobal('fetch', fetcher);
    await expect(createFileAccessUrl('FILE-1')).resolves.toEqual(access);
    expect(fetcher).toHaveBeenCalledOnce();
    expect(fetcher.mock.calls[0][0]).toBe('/api/v1/files/FILE-1/access-urls');
  });
  it.each(Object.keys(operations) as (keyof typeof operations)[])('%s preserves an already aborted signal without any request', async (kind) => {
    const fetcher = vi.fn();
    vi.stubGlobal('fetch', fetcher);
    const controller = new AbortController();
    controller.abort();
    await expect(operations[kind](controller.signal)).rejects.toMatchObject({ name: 'AbortError' });
    expect(fetcher).not.toHaveBeenCalled();
  });

});
