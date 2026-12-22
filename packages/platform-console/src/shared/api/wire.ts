/** Small response-boundary validators. Null is distinct from a missing field. */
export type Parser<T> = (value: unknown) => T;
export class WireContractError extends Error {
  constructor(field: string) { super(`Invalid API response: ${field}`); this.name = 'WireContractError'; }
}
export const string: Parser<string> = (v) => { if (typeof v !== 'string') throw new WireContractError('string'); return v; };
export const text: Parser<string> = (v) => { const s = string(v); if (!s.trim()) throw new WireContractError('text'); return s; };
export const boolean: Parser<boolean> = (v) => { if (typeof v !== 'boolean') throw new WireContractError('boolean'); return v; };
export const integer: Parser<number> = (v) => { if (typeof v !== 'number' || !Number.isSafeInteger(v) || v < 0) throw new WireContractError('integer'); return v; };
export const positiveInteger: Parser<number> = (v) => { const n = integer(v); if (!n) throw new WireContractError('positive integer'); return n; };
export const decimal: Parser<number> = (v) => { if (typeof v !== 'number' || !Number.isFinite(v) || v < 0) throw new WireContractError('decimal'); return v; };
export const long: Parser<string> = (v) => { const s = string(v); if (!/^(0|[1-9][0-9]*)$/.test(s) || s.length > 19 || (s.length === 19 && s > '9223372036854775807')) throw new WireContractError('Long string'); return s; };
/** Signed milliseconds only; identifiers, counts and cursors keep the nonnegative Long contract. */
export const signedLong: Parser<string> = (v) => { const s = string(v); const magnitude = s.startsWith('-') ? s.slice(1) : s; const maximum = s.startsWith('-') ? '9223372036854775808' : '9223372036854775807'; if (!/^(0|-?[1-9][0-9]*)$/.test(s) || magnitude.length > 19 || (magnitude.length === 19 && magnitude > maximum)) throw new WireContractError('signed Long string'); return s; };
export const id: Parser<string> = (v) => { const s = long(v); if (s === '0') throw new WireContractError('positive ID'); return s; };
export const nil: Parser<null> = (v) => { if (v !== null) throw new WireContractError('null'); return null; };
export const nullable = <T>(parse: Parser<T>): Parser<T | null> => (v) => v === null ? null : parse(v);
export const list = <T>(parse: Parser<T>): Parser<T[]> => (v) => { if (!Array.isArray(v)) throw new WireContractError('array'); return v.map(parse); };
export const oneOf = <T extends string>(values: readonly T[]): Parser<T> => (v) => { if (typeof v !== 'string' || !values.includes(v as T)) throw new WireContractError('enum'); return v as T; };
export const object: Parser<Record<string, unknown>> = (v) => { if (!v || typeof v !== 'object' || Array.isArray(v)) throw new WireContractError('object'); return v as Record<string, unknown>; };
export function record<S extends Record<string, Parser<unknown>>>(shape: S): Parser<{ [K in keyof S]: ReturnType<S[K]> }> {
  return (v) => {
    const raw = object(v);
    const result: Record<string, unknown> = {};
    for (const [key, parse] of Object.entries(shape)) {
      if (!Object.prototype.hasOwnProperty.call(raw, key)) throw new WireContractError(key);
      try { result[key] = parse(raw[key]); } catch (error) {
        if (error instanceof WireContractError) throw new WireContractError(`${key}: ${error.message}`);
        throw error;
      }
    }
    return result as { [K in keyof S]: ReturnType<S[K]> };
  };
}
// Web time format/time zone are configurable. Keep the wire display value; do not infer browser-local time.
export const webTime = text;

export type JsonValue = null | string | boolean | number | JsonValue[] | { [key: string]: JsonValue };
/** For documented JSON payload boundaries such as an already-redacted approval preview. */
export const jsonValue: Parser<JsonValue> = (v) => {
  if (v === null || typeof v === 'string' || typeof v === 'boolean') return v;
  if (typeof v === 'number' && Number.isFinite(v)) return v;
  if (Array.isArray(v)) return v.map(jsonValue);
  return Object.fromEntries(Object.entries(object(v)).map(([key, value]) => [key, jsonValue(value)]));
};
