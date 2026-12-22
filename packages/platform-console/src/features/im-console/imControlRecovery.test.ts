import { expect, it } from 'vitest';
import { replaceAuthSession } from '../../shared/api/authSessionStorage';
import { rememberImControl, recoverImControl, clearImControl } from './imControlRecovery';
import { watchImLocalDrafts } from './imOutbox';
import { text } from '../../shared/api/wire';
it('preserves exact serialized requests and removes sensitive controls on session replacement', () => {
  sessionStorage.clear(); replaceAuthSession({ accessToken: 'one', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); watchImLocalDrafts();
  rememberImControl('human:21', 'exact serialized body');
  expect(recoverImControl('human:21', text)).toBe('exact serialized body');
  replaceAuthSession({ accessToken: 'two', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); expect(sessionStorage.length).toBe(0); expect(recoverImControl('human:21', text)).toBeUndefined();
  rememberImControl('human:21', 'next'); clearImControl('human:21'); expect(recoverImControl('human:21', text)).toBeUndefined();
});
