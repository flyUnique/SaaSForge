import { beforeEach, expect, it, vi } from 'vitest';
import { clearAuthSession, getAuthSessionVersion, refreshAuthSessionToken, replaceAuthSession } from './authSessionStorage';
import { DamagedSessionRecovery, loadSessionRecovery, loadSessionRecoveryList, saveSessionRecovery } from './sessionRecoveryStorage';
import { text } from './wire';
beforeEach(() => { sessionStorage.clear(); replaceAuthSession({ accessToken: 'fixture', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); });
it('preserves original IM schema and same-session refresh, then purges closed-domain payload on replacement', () => {
  const version = getAuthSessionVersion();
  saveSessionRecovery('saasforge.im.controls', 'transfer:21', 'private transfer');
  saveSessionRecovery('saasforge.im.pending', '7:11:write', 'private source');
  sessionStorage.setItem('unrelated', 'retain');
  expect(sessionStorage.getItem(`saasforge.im.controls:${version}:transfer:21`)).toBe('"private transfer"');
  refreshAuthSessionToken({ accessToken: 'refreshed', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  expect(loadSessionRecovery('saasforge.im.pending', '7:11:write', text)).toBe('private source');
  replaceAuthSession({ accessToken: 'replacement', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  expect(sessionStorage.getItem(`saasforge.im.controls:${version}:transfer:21`)).toBeNull();
  expect(sessionStorage.getItem(`saasforge.im.pending:${version}:7:11:write`)).toBeNull();
  expect(sessionStorage.getItem('unrelated')).toBe('retain');
});
it('cleans stale records discovered after reload and refuses unauthenticated writes', () => {
  sessionStorage.setItem('saasforge.im.pending:old:7:11:write', 'old private');
  loadSessionRecovery('saasforge.im.pending', '7:11:write', text);
  expect(sessionStorage.getItem('saasforge.im.pending:old:7:11:write')).toBeNull();
  clearAuthSession(); expect(() => saveSessionRecovery('saasforge.im.pending', 'write', 'private')).toThrow();
});
it('registers IM cleanup after reload without reopening its page', async () => {
  const version = getAuthSessionVersion(); const key = `saasforge.im.pending:${version}:7:11:write`;
  sessionStorage.setItem(key, 'restored private source');
  const { watchImLocalDrafts } = await import('../../features/im-console/imOutbox');
  watchImLocalDrafts();
  clearAuthSession();
  expect(sessionStorage.getItem(key)).toBeNull();
});

it('does not enumerate the whole tab again when reading a watched prefix in the same session', () => {
  sessionStorage.setItem('other', 'retained');
  saveSessionRecovery('test.watch', 'pending', 'sample');
  const enumerate = vi.spyOn(sessionStorage, 'key');
  try {
    expect(loadSessionRecovery('test.watch', 'pending', text)).toBe('sample');
    expect(enumerate).not.toHaveBeenCalled();
    clearAuthSession();
    expect(sessionStorage.getItem('other')).toBe('retained');
  } finally { enumerate.mockRestore(); }
});

it.each(['{', 'null', '{"broken":"private example"}'])('only discards a damaged single record after review (%s)', raw => {
  const key = 'test.single:' + getAuthSessionVersion() + ':pending';
  sessionStorage.setItem(key, raw);
  let problem: unknown;
  try { loadSessionRecovery('test.single', 'pending', text); } catch (error) { problem = error; }
  expect(problem).toBeInstanceOf(DamagedSessionRecovery);
  expect(String(problem)).not.toContain('private example');
  expect(sessionStorage.getItem(key)).toBe(raw);
  expect((problem as DamagedSessionRecovery).repair()).toBe(true);
  expect(sessionStorage.getItem(key)).toBeNull();
});

it('retains a newly replaced single request even when an older review is confirmed', () => {
  saveSessionRecovery('test.single', 'pending', null);
  let problem: unknown;
  try { loadSessionRecovery('test.single', 'pending', text); } catch (error) { problem = error; }
  saveSessionRecovery('test.single', 'pending', 'new request');
  expect(problem).toBeInstanceOf(DamagedSessionRecovery);
  expect((problem as DamagedSessionRecovery).repair()).toBe(false);
  expect(loadSessionRecovery('test.single', 'pending', text)).toBe('new request');
});

it.each(['{', 'null', '{}', '[false]'])('requires confirmation before discarding an unreadable list (%s)', raw => {
  const key = 'test.list:' + getAuthSessionVersion() + ':pending';
  sessionStorage.setItem(key, raw);
  let problem: unknown;
  try { loadSessionRecoveryList('test.list', 'pending', text); } catch (error) { problem = error; }
  expect(problem).toBeInstanceOf(DamagedSessionRecovery);
  expect(sessionStorage.getItem(key)).toBe(raw);
  expect((problem as DamagedSessionRecovery).repair()).toBe(true);
  expect(sessionStorage.getItem(key)).toBeNull();
  expect(loadSessionRecoveryList('test.list', 'pending', text)).toEqual([]);
});

it('cannot repair another session even when the unreadable bytes match', () => {
  saveSessionRecovery('test.list', 'pending', [1, 'keep']);
  let problem: unknown;
  try { loadSessionRecoveryList('test.list', 'pending', text); } catch (error) { problem = error; }
  expect(problem).toBeInstanceOf(DamagedSessionRecovery);
  replaceAuthSession({ accessToken: 'replacement', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
    refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9002' });
  saveSessionRecovery('test.list', 'pending', [1, 'keep']);
  expect((problem as DamagedSessionRecovery).repair()).toBe(false);
  expect(loadSessionRecovery('test.list', 'pending', value => value)).toEqual([1, 'keep']);
});
