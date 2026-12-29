import { isInternalId } from '../../shared/utils/internalId';

/** The console applies tighter resource and terminal bounds than the provider protocol. */
export const processFieldBounds = {
  timeoutSeconds: { min: 1, max: 30 * 24 * 60 * 60 },
  memoryMib: { min: 16, max: 16_384 },
  cpuCount: { min: 1, max: 1_024 },
  outputBytes: { min: 1_024, max: 1_048_576 },
  columns: { min: 1, max: 500 },
  rows: { min: 1, max: 200 }
} as const;

export function validProcessField(field: keyof typeof processFieldBounds, value: unknown) {
  const { min, max } = processFieldBounds[field];
  const number = typeof value === 'string' && /^[1-9]\d*$/.test(value) ? Number(value) : value;
  return typeof number === 'number' && Number.isInteger(number) && number >= min && number <= max;
}

/** Matches SandboxProviderRequests.SandboxWorkspacePath, including Windows separators. */
export function workspacePath(value?: string): string | undefined {
  if (!value?.trim() || value.length > 4096) return undefined;
  const path = value.replace(/\\/g, '/');
  if (path === '.') return path;
  if (/^[A-Za-z]:/.test(path) || path.split('/').some((part) => !part || part === '.' || part === '..'))
    return undefined;
  return path;
}

export function validByteOffset(value?: string) {
  return value === '0' || isInternalId(value);
}

/** Validate the original request target before a URL parser can normalize away dot segments. */
export function validPortPath(value: string) {
  if (!value.startsWith('/') || value.length > 4096 || /[^\x21-\x7e]|[\\#<>"{}|^`]|%(?![0-9a-f]{2})/i.test(value))
    return false;
  let path = value.split('?', 1)[0];
  if (path.includes('[') || path.includes(']')) return false;
  for (let pass = 0; pass < 5; pass++) {
    if (path.startsWith('//') || path.includes('\\') || [...path].some((c) => c.charCodeAt(0) < 32)
      || path.split('/').some((segment) => segment === '..' || segment === '.')) return false;
    if (!path.includes('%')) return true;
    try {
      path = decodeURIComponent(path);
    } catch {
      return false;
    }
  }
  return false;
}
