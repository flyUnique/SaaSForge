import { getAuthSessionVersion, subscribeAuthSession } from './authSessionStorage';
import { StaleAuthSessionError } from './httpClient';
import type { Parser } from './wire';
const keys = () => Array.from({ length: sessionStorage.length }, (_, i) => sessionStorage.key(i)).filter((k): k is string => k !== null);
export function clearSessionRecovery(prefixes: readonly string[], version: string | null) {
  if (version) for (const key of keys()) if (prefixes.some(p => key.startsWith(`${p}:${version}:`))) sessionStorage.removeItem(key);
}
const watched = new Set<string>();
/** Subscription survives the view closing; token refresh retains version, logout/replacement purges payloads. */
export function watchSessionRecovery(prefixes: readonly string[]) {
  const version = getAuthSessionVersion();
  const watchKey = JSON.stringify([prefixes, version]);
  if (watched.has(watchKey)) return;
  for (const key of keys()) if (prefixes.some(p => key.startsWith(`${p}:`)) && !prefixes.some(p => version && key.startsWith(`${p}:${version}:`))) sessionStorage.removeItem(key);
  if (!version) return;
  const unsubscribe = subscribeAuthSession(session => {
    if (session?.version === version) return;
    watched.delete(watchKey);
    unsubscribe();
    try { clearSessionRecovery(prefixes, version); }
    catch { /* The next session checks for stale keys again when storage is accessible. */ }
  });
  watched.add(watchKey);
}
function storageKey(prefix: string, name: string) {
  const version = getAuthSessionVersion(); if (!version) throw new StaleAuthSessionError();
  return `${prefix}:${version}:${name}`;
}
export function saveSessionRecovery(prefix: string, name: string, value: unknown) { watchSessionRecovery([prefix]); sessionStorage.setItem(storageKey(prefix, name), JSON.stringify(value)); }
export function loadSessionRecovery<T>(prefix: string, name: string, parse: Parser<T>): T | undefined {
  watchSessionRecovery([prefix]);
  const key = storageKey(prefix, name);
  const raw = sessionStorage.getItem(key);
  if (raw === null) return undefined;
  try { return parse(JSON.parse(raw)); }
  catch { throw damagedRecovery(prefix, name, key, raw); }
}
export function removeSessionRecovery(prefix: string, name: string) { sessionStorage.removeItem(storageKey(prefix, name)); }

export class DamagedSessionRecovery extends Error {
  constructor(readonly repair: () => boolean) {
    super('本标签页的核对记录无法识别');
  }
}

/** A review can outlive both its session and the original value. Never clear a replacement. */
function damagedRecovery(prefix: string, name: string, key: string, raw: string, valid?: readonly unknown[]) {
  return new DamagedSessionRecovery(() => {
    if (!getAuthSessionVersion() || storageKey(prefix, name) !== key || sessionStorage.getItem(key) !== raw) return false;
    if (valid?.length) sessionStorage.setItem(key, JSON.stringify(valid));
    else sessionStorage.removeItem(key);
    return true;
  });
}

/** Keep valid identifiers from mixed lists. Reading alone must never discard an unconfirmed operation. */
export function loadSessionRecoveryList<T>(prefix: string, name: string, parse: Parser<T>): T[] {
  watchSessionRecovery([prefix]);
  const key = storageKey(prefix, name);
  const raw = sessionStorage.getItem(key);
  if (raw === null) return [];
  let items: unknown;
  try { items = JSON.parse(raw); } catch { items = undefined; }
  const valid: T[] = [];
  if (Array.isArray(items)) {
    for (const item of items) {
      try { valid.push(parse(item)); } catch { /* Prompt before removing unreadable entries. */ }
    }
    if (items.length === valid.length) return valid;
  }
  throw damagedRecovery(prefix, name, key, raw, valid);
}
