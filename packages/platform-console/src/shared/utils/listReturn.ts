import type { Path } from 'react-router-dom';

export type ListSource = { href: string; scrollY?: number };

export function captureListSource({ pathname, search, hash }: Path): ListSource {
  return { href: pathname + search + hash, scrollY: window.scrollY };
}

export function readListSource(value: unknown, listPath: string): ListSource | undefined {
  if (!value || typeof value !== 'object' || !('href' in value)) return undefined;
  const candidate = value.href;
  if (typeof candidate !== 'string' || !candidate.startsWith('/') || candidate.startsWith('//')) return undefined;
  try {
    const origin = 'https://local.invalid';
    const parsed = new URL(candidate, origin);
    if (parsed.origin !== origin || parsed.pathname !== listPath) return undefined;
    const scrollY = 'scrollY' in value ? value.scrollY : undefined;
    return {
      href: parsed.pathname + parsed.search + parsed.hash,
      scrollY: typeof scrollY === 'number' && Number.isFinite(scrollY) && scrollY >= 0 ? scrollY : undefined
    };
  } catch {
    return undefined;
  }
}
