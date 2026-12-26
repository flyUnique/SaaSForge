import { isInternalId } from '../../shared/utils/internalId';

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
