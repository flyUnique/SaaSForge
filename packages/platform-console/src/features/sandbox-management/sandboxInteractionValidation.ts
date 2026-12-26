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
