import { id as wireId, long as wireLong } from './wire';
/** Lossless parsing shared by configuration APIs; internal IDs are never coerced through Number. */
export function objectValue(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw new Error('Invalid API object');
  return value as Record<string, unknown>;
}
export function textValue(value: unknown): string {
  if (typeof value !== 'string') throw new Error('Invalid API text');
  return value;
}
export function optionalText(value: unknown): string | undefined { return value == null ? undefined : textValue(value); }
export function longString(value: unknown, zero = false): string {
  try { return zero ? wireLong(value) : wireId(value); } catch { throw new Error('Invalid string ID or version'); }
}
export function internalId(value: unknown, message?: string): string {
  try { return wireId(value); } catch (error) { if (message) throw new Error(message); throw error; }
}
export function optionalInternalId(value: unknown, message?: string): string | undefined {
  return value == null ? undefined : internalId(value, message);
}
export function versionString(value: unknown, message?: string): string {
  try { return wireLong(value); } catch (error) { if (message) throw new Error(message); throw error; }
}
export function optionalId(value: unknown): string | undefined { return value == null ? undefined : longString(value); }
export function integerValue(value: unknown, minimum = 0): number {
  if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < minimum) throw new Error('Invalid API integer');
  return value;
}
export function booleanValue(value: unknown): boolean {
  if (typeof value !== 'boolean') throw new Error('Invalid API boolean');
  return value;
}
export function enumValue<T extends string>(value: unknown, values: readonly T[]): T {
  if (typeof value !== 'string' || !values.includes(value as T)) throw new Error('Invalid API enum');
  return value as T;
}
export function arrayValue<T>(value: unknown, parse: (item: unknown) => T): T[] {
  if (!Array.isArray(value)) throw new Error('Invalid API array');
  return value.map(parse);
}

/** Long-sized display counters remain lossless until an explicitly safe UI conversion. */
export function longNumber(value: unknown): number {
  const number = Number(versionString(value));
  if (!Number.isSafeInteger(number)) throw new Error('Invalid API integer');
  return number;
}
