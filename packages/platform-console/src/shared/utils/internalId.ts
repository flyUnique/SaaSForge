import { id } from '../api/wire';

/** Internal API IDs are canonical positive bigint strings. */
export function isInternalId(value: unknown): value is string {
  try { id(value); return true; } catch { return false; }
}

/** Empty filters mean no restriction. Check a supplied identifier before a detail-only lookup. */
export function optionalInternalIdRule(label: string) {
  return {
    validator: (_rule: unknown, raw?: string) => {
      const value = raw?.trim();
      return !value || isInternalId(value)
        ? Promise.resolve()
        : Promise.reject(new Error(`请输入有效的${label}`));
    }
  };
}
