import { parsePath } from 'react-router-dom';

export function safeInternalPath(value: unknown) {
  if (typeof value !== 'string' || !value.startsWith('/') || /[\s\\]/u.test(value)) return undefined;
  const { pathname } = parsePath(value);
  if (!pathname || pathname.startsWith('//')) return undefined;

  // The browser and router must interpret the preserved pathname the same way.
  const base = 'https://console.invalid';
  const url = new URL(value, base);
  if (url.origin !== base || url.pathname !== pathname) return undefined;
  try {
    decodeURIComponent(pathname);
  } catch {
    return undefined;
  }
  return value;
}

export function readReturnPath(state: unknown) {
  return state && typeof state === 'object' && 'from' in state ? safeInternalPath(state.from) : undefined;
}
