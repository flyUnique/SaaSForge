import type { AuthTokenSession } from './authTypes';
import { parseAuthTokenSession } from './authContract';
const DEFAULT_AUTH_SESSION_NAMESPACE = 'saasforge.admin';

type AuthSessionStorageNames = {
  authSessionStorageKey: string;
  authSessionRevisionStorageKey: string;
  authSessionChannel: string;
  authRefreshLockStorageKey: string;
  authRefreshLockChannel: string;
};

export type AuthSessionStorageConfig = {
  namespace: string;
  storage?: 'local' | 'memory';
};

export type StoredAuthSession = AuthTokenSession & { version: string };

export type AuthSessionInput = Omit<StoredAuthSession, 'version'>;

export type AuthRefreshLock = {
  ownerId: string;
  sessionVersion: string;
  expiresAt: number;
};

let memoryOnly = false;
const tabValues = new Map<string, string>();
const memoryTabStorage = {
  getItem(key: string) { return tabValues.get(key) ?? null; },
  setItem(key: string, value: string) { tabValues.set(key, value); },
  removeItem(key: string) { tabValues.delete(key); }
};

/** Login attempts survive a provider redirect only in a browser-backed session. */
export function getAuthTabStorage(): Pick<Storage, 'getItem' | 'setItem' | 'removeItem'> {
  return memoryOnly ? memoryTabStorage : window.sessionStorage;
}

const memoryUpdates = new EventTarget();
let memoryAuthRevision: string | null = null;
let memoryAuthSession: StoredAuthSession | null = null;
let memoryAuthSessionRawValue: string | null | undefined;
let storageNames = createStorageNames(DEFAULT_AUTH_SESSION_NAMESPACE);

export function configureAuthSessionStorage(config: AuthSessionStorageConfig) {
  const nextNames = createStorageNames(config.namespace);
  const nextMemoryOnly = config.storage === 'memory';
  if (sameStorageNames(storageNames, nextNames) && nextMemoryOnly === memoryOnly) {
    return;
  }
  memoryAuthSession = null;
  memoryAuthRevision = null;
  tabValues.clear();
  memoryAuthSessionRawValue = undefined;
  storageNames = nextNames;
  memoryOnly = nextMemoryOnly;
}

export function getAuthSession(): StoredAuthSession | null {
  const storage = getLocalStorage();
  if (!storage) {
    return memoryAuthSession;
  }

  const rawValue = storage.getItem(storageNames.authSessionStorageKey);
  if (rawValue !== memoryAuthSessionRawValue) {
    memoryAuthSession = parseAuthSession(rawValue);
    memoryAuthSessionRawValue = rawValue;
  }
  return memoryAuthSession;
}

export function replaceAuthSession(session: AuthSessionInput): StoredAuthSession {
  const nextSession = { ...parseAuthTokenSession(session), version: createSessionVersion() };
  persistAuthSession(nextSession);
  publishSessionChange();
  return nextSession;
}

export function refreshAuthSessionToken(session: AuthSessionInput): StoredAuthSession {
  const current = getAuthSession();
  const nextSession = { ...parseAuthTokenSession(session), version: current?.version ?? createSessionVersion() };
  persistAuthSession(nextSession);
  publishSessionChange();
  return nextSession;
}

export function setAuthSession(session: AuthSessionInput | StoredAuthSession): StoredAuthSession {
  if ('version' in session) {
    persistAuthSession(session);
    return session;
  }
  return replaceAuthSession(session);
}

export function clearAuthSession() {
  memoryAuthSession = null;
  memoryAuthSessionRawValue = null;
  const storage = getLocalStorage();
  memoryAuthRevision = createSessionVersion();
  storage?.removeItem(storageNames.authSessionStorageKey);
  storage?.removeItem(storageNames.authRefreshLockStorageKey);
  try { storage?.setItem(storageNames.authSessionRevisionStorageKey, memoryAuthRevision); }
  catch { storage?.removeItem(storageNames.authSessionRevisionStorageKey); }
  publishSessionChange();
  publishRefreshLockChange(null);
}

export function getAccessToken() {
  return getAuthSession()?.accessToken ?? null;
}

export function getAuthSessionVersion() {
  return getAuthSession()?.version ?? null;
}

export function acquireAuthRefreshLock(sessionVersion: string, ttlMs: number) {
  const storage = getLocalStorage();
  if (!storage) {
    return () => undefined;
  }

  const now = Date.now();
  const current = parseRefreshLock(storage.getItem(storageNames.authRefreshLockStorageKey));
  if (current && current.expiresAt > now) {
    return null;
  }

  const lock: AuthRefreshLock = {
    ownerId: createSessionVersion(),
    sessionVersion,
    expiresAt: now + ttlMs
  };
  storage.setItem(storageNames.authRefreshLockStorageKey, JSON.stringify(lock));
  const storedLock = parseRefreshLock(storage.getItem(storageNames.authRefreshLockStorageKey));
  if (!storedLock || storedLock.ownerId !== lock.ownerId) {
    return null;
  }
  publishRefreshLockChange(lock);

  return () => {
    const latest = parseRefreshLock(storage.getItem(storageNames.authRefreshLockStorageKey));
    if (latest?.ownerId === lock.ownerId) {
      storage.removeItem(storageNames.authRefreshLockStorageKey);
      publishRefreshLockChange(null);
    }
  };
}

export function getAuthRefreshLock(): AuthRefreshLock | null {
  const lock = parseRefreshLock(getLocalStorage()?.getItem(storageNames.authRefreshLockStorageKey) ?? null);
  if (!lock) {
    return null;
  }
  if (lock.expiresAt <= Date.now()) {
    getLocalStorage()?.removeItem(storageNames.authRefreshLockStorageKey);
    return null;
  }
  return lock;
}

export function subscribeAuthSession(listener: (session: StoredAuthSession | null) => void) {
  const subscribedStorageNames = storageNames;
  // A delayed event may describe an older login. Read the body and its cache key together.
  const onMessage = () => {
    if (storageNames === subscribedStorageNames) listener(getAuthSession());
  };
  if (memoryOnly) {
    memoryUpdates.addEventListener('change', onMessage);
    return () => memoryUpdates.removeEventListener('change', onMessage);
  }
  const onStorage = (event: StorageEvent) => {
    if (event.key === subscribedStorageNames.authSessionStorageKey || event.key === null) onMessage();
  };
  window.addEventListener('storage', onStorage);

  const channel = typeof BroadcastChannel === 'undefined'
    ? null
    : new BroadcastChannel(subscribedStorageNames.authSessionChannel);
  channel?.addEventListener('message', onMessage);

  return () => {
    window.removeEventListener('storage', onStorage);
    channel?.removeEventListener('message', onMessage);
    channel?.close();
  };
}

function persistAuthSession(session: StoredAuthSession) {
  memoryAuthRevision = session.version;
  getLocalStorage()?.setItem(storageNames.authSessionRevisionStorageKey, session.version);
  memoryAuthSession = session;
  memoryAuthSessionRawValue = JSON.stringify(session);
  const storage = getLocalStorage();
  storage?.setItem(storageNames.authSessionStorageKey, memoryAuthSessionRawValue);
}

function parseAuthSession(rawValue: string | null): StoredAuthSession | null {
  if (!rawValue) {
    return null;
  }
  try {
    const value = JSON.parse(rawValue) as Partial<StoredAuthSession>;
    if (typeof value.accessToken !== 'string' || typeof value.version !== 'string') {
      return null;
    }
    return { ...parseAuthTokenSession(value), version: value.version };
  } catch {
    return null;
  }
}

function parseRefreshLock(rawValue: string | null): AuthRefreshLock | null {
  if (!rawValue) {
    return null;
  }
  try {
    const value = JSON.parse(rawValue) as Partial<AuthRefreshLock>;
    if (
      typeof value.ownerId !== 'string' ||
      typeof value.sessionVersion !== 'string' ||
      typeof value.expiresAt !== 'number'
    ) {
      return null;
    }
    return {
      ownerId: value.ownerId,
      sessionVersion: value.sessionVersion,
      expiresAt: value.expiresAt
    };
  } catch {
    return null;
  }
}

function publishSessionChange() {
  if (memoryOnly) {
    memoryUpdates.dispatchEvent(new Event('change'));
    return;
  }
  if (typeof BroadcastChannel === 'undefined') {
    return;
  }
  const channel = new BroadcastChannel(storageNames.authSessionChannel);
  channel.postMessage('changed');
  channel.close();
}

function publishRefreshLockChange(lock: AuthRefreshLock | null) {
  if (memoryOnly || typeof BroadcastChannel === 'undefined') {
    return;
  }
  const channel = new BroadcastChannel(storageNames.authRefreshLockChannel);
  channel.postMessage(lock);
  channel.close();
}

function createSessionVersion() {
  return globalThis.crypto?.randomUUID?.() ?? `${Date.now()}-${Math.random()}`;
}

function getLocalStorage() {
  if (memoryOnly || typeof window === 'undefined') {
    return null;
  }
  try {
    return window.localStorage ?? null;
  } catch {
    return null;
  }
}

function createStorageNames(namespace: string): AuthSessionStorageNames {
  const normalizedNamespace = namespace.trim() || DEFAULT_AUTH_SESSION_NAMESPACE;
  return {
    authSessionStorageKey: `${normalizedNamespace}.authSession`,
    authSessionRevisionStorageKey: `${normalizedNamespace}.authSessionRevision`,
    authSessionChannel: `${normalizedNamespace}.authSession`,
    authRefreshLockStorageKey: `${normalizedNamespace}.authRefreshLock`,
    authRefreshLockChannel: `${normalizedNamespace}.authRefreshLock`
  };
}

function sameStorageNames(left: AuthSessionStorageNames, right: AuthSessionStorageNames) {
  return left.authSessionStorageKey === right.authSessionStorageKey
    && left.authSessionChannel === right.authSessionChannel
    && left.authRefreshLockStorageKey === right.authRefreshLockStorageKey
    && left.authRefreshLockChannel === right.authRefreshLockChannel;
}

/** Durable login/logout generation, including the signed-out state. Token refresh preserves it. */
export function getAuthSessionRevision(): string {
  const storage = getLocalStorage();
  const recorded = storage?.getItem(storageNames.authSessionRevisionStorageKey);
  if (recorded) return recorded;
  const revision = getAuthSession()?.version ?? memoryAuthRevision ?? createSessionVersion();
  memoryAuthRevision = revision;
  storage?.setItem(storageNames.authSessionRevisionStorageKey, revision);
  return revision;
}
