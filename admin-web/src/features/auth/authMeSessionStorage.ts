import { parseAuthContext } from '../../shared/api/authApi';
import type { AuthMeResponse } from '../../shared/api/authTypes';

const AUTH_ME_STORAGE_KEY = 'saasforge.admin.authMe';

type VersionedAuthMe = {
  sessionVersion: string;
  me: AuthMeResponse;
};

let memoryAuthMe: VersionedAuthMe | null = null;

export function getAuthMeFromSession(sessionVersion?: string | null) {
  const stored = memoryAuthMe ?? readStoredAuthMe();
  if (!stored || (sessionVersion && stored.sessionVersion !== sessionVersion)) {
    return null;
  }
  memoryAuthMe = stored;
  return stored.me;
}

export function setAuthMeSession(authMe: AuthMeResponse, sessionVersion = '') {
  memoryAuthMe = { sessionVersion, me: authMe };
  if (typeof window !== 'undefined') {
    window.sessionStorage.setItem(AUTH_ME_STORAGE_KEY, JSON.stringify(memoryAuthMe));
  }
}

export function clearAuthMeSession() {
  memoryAuthMe = null;
  if (typeof window !== 'undefined') {
    window.sessionStorage.removeItem(AUTH_ME_STORAGE_KEY);
  }
}

function readStoredAuthMe(): VersionedAuthMe | null {
  if (typeof window === 'undefined') {
    return null;
  }
  const rawValue = window.sessionStorage.getItem(AUTH_ME_STORAGE_KEY);
  if (!rawValue) {
    return null;
  }
  try {
    const value = JSON.parse(rawValue) as Partial<VersionedAuthMe>;
    if (typeof value.sessionVersion === 'string' && isAuthMeResponse(value.me)) {
      return value as VersionedAuthMe;
    }
    window.sessionStorage.removeItem(AUTH_ME_STORAGE_KEY);
    return null;
  } catch {
    window.sessionStorage.removeItem(AUTH_ME_STORAGE_KEY);
    return null;
  }
}

function isAuthMeResponse(value: unknown): value is AuthMeResponse {
  try { parseAuthContext(value); return true; } catch { return false; }
}
