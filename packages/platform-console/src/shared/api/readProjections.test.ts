import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { clearAuthSession, setAuthSession } from './authSessionStorage';
import { imApi } from './im/imApi';
import f from './read-projection-fixtures.json';
const id = '9007199254740993';
const response = (data: unknown) => new Response(JSON.stringify({ success: true, data }), { headers: { 'Content-Type': 'application/json' } });
beforeEach(() => { setAuthSession({ accessToken: 'fixture', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); });
afterEach(() => { clearAuthSession(); vi.unstubAllGlobals(); });
const cases: Array<[string, () => Promise<unknown>, unknown]> = [
  [`/im/conversations/${id}/read-state`, () => imApi.readState(id), f.readState],
  [`/im/conversations/${id}/history?after=0&limit=1`, () => imApi.history(id, { after: '0', limit: 1 }), [f.history]],
];
it.each(cases)('%s uses authenticated no-store wire', async (path, call, expected) => {
  const fetcher = vi.fn().mockResolvedValue(response(expected)); vi.stubGlobal('fetch', fetcher);
  expect(await call()).toEqual(expected);
  const [url, init] = fetcher.mock.calls[0];
  expect(url).toBe('/api/v1' + path); expect(init.method ?? 'GET').toBe('GET'); expect(init.cache).toBe('no-store');
  expect(new Headers(init.headers).get('Authorization')).toBe('Bearer fixture');
});
it.each(cases)('%s rejects malformed 200 and preserves denial', async (_path, call, expected) => {
  const malformed = Array.isArray(expected) ? [{ ...expected[0], id: 9007199254740992 }] : { ...(expected as object), conversationId: 9, documentId: 9 };
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response(malformed)));
  await expect(call()).rejects.toThrow();
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify({ success: false, code: 'IM_ACCESS_DENIED', message: 'Denied' }), { status: 403 })));
  await expect(call()).rejects.toMatchObject({ status: 403, code: 'IM_ACCESS_DENIED' });
});
it('preserves watermark above the remaining visible maximum after handler transfer', async () => {
  const state = { ...f.readState, readSequence: '8', latestVisibleSequence: '3', unreadCount: '0' };
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response(state)));
  expect(await imApi.readState(id)).toEqual(state);
});
