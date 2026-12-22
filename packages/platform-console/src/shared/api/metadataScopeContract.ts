export type MetadataScope = 'GLOBAL' | 'APP' | 'TENANT';

export function requireCurrentMetadataFields(raw: Record<string, unknown>): void {
  if (Object.prototype.hasOwnProperty.call(raw, 'scope') || Object.prototype.hasOwnProperty.call(raw, 'resourceScope')) {
    throw new Error('Use metadataScope for metadata ownership');
  }
}

export function metadataScopeField<T extends MetadataScope>(raw: Record<string, unknown>, allowed: readonly T[]): T {
  requireCurrentMetadataFields(raw);
  if (typeof raw.metadataScope !== 'string' || !allowed.includes(raw.metadataScope as T)) {
    throw new Error('Invalid metadata ownership scope');
  }
  return raw.metadataScope as T;
}
