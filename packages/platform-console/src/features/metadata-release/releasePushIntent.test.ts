import { afterEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession, setAuthSession } from '../../shared/api/authSessionStorage';
import { StaleAuthSessionError } from '../../shared/api/httpClient';
import { DamagedSessionRecovery } from '../../shared/api/sessionRecoveryStorage';
import { releasePushIntent } from './releasePushIntent';

function login(sessionId: string) {
  setAuthSession({ sessionId, accessToken: 'fixture-access', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
    refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-01-02T00:00:00Z' });
}

describe('release push intent', () => {
  afterEach(() => {
    vi.restoreAllMocks();
    clearAuthSession();
  });

  it('isolates one unresolved push by App, tenant, actor, bundle, target and session', () => {
    login('901');
    const pending = releasePushIntent('app-a/1/7', '801', '901');
    const key = pending.reserve('wizard');
    expect(pending.read()).toBe(key);
    expect(releasePushIntent('app-a/1/7', '801', '901').reserve('history')).toBe(key);
    for (const owner of ['app-b/1/7', 'app-a/2/7', 'app-a/1/8']) {
      expect(releasePushIntent(owner, '801', '901').read()).toBeUndefined();
    }
    expect(releasePushIntent('app-a/1/7', '802', '901').read()).toBeUndefined();
    expect(releasePushIntent('app-a/1/7', '801', '902').read()).toBeUndefined();
    clearAuthSession();
    expect(Array.from({ length: sessionStorage.length }, (_, index) => sessionStorage.key(index))
      .some(key => key?.startsWith('metadata-release-push:'))).toBe(false);
    login('902');
    expect(releasePushIntent('app-a/1/7', '801', '901').read()).toBeUndefined();
    expect(() => pending.reserve('wizard')).toThrow(StaleAuthSessionError);
    expect(() => pending.acknowledge(key)).toThrow(StaleAuthSessionError);
  });

  it('keeps a replacement operation when an earlier receipt arrives late', () => {
    login('901');
    const intent = releasePushIntent('app-a/1/7', '801', '901');
    const key = intent.reserve('history');
    expect(key).toBe('metadata-promotion:history:801:901');
    intent.acknowledge(key);
    const replacement = intent.reserve('wizard');
    expect(replacement).not.toBe(key);
    intent.acknowledge(key);
    expect(intent.read()).toBe(replacement);
    intent.acknowledge(replacement);
    expect(intent.read()).toBeUndefined();
  });

  it('rejects a mismatched stored target instead of issuing another operation', () => {
    login('901');
    const intent = releasePushIntent('app-a/1/7', '801', '901');
    const original = intent.reserve('wizard');
    const name = Array.from({ length: sessionStorage.length }, (_, index) => sessionStorage.key(index))
      .find(key => key !== null && sessionStorage.getItem(key) === JSON.stringify(original))!;
    expect(name).toBeTruthy();
    sessionStorage.setItem(name, JSON.stringify(original.replace(':801:901:', ':801:902:')));
    expect(() => intent.reserve('history')).toThrow(DamagedSessionRecovery);
    expect(sessionStorage.getItem(name)).toContain(':801:902:');
  });
});
