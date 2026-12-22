import { getAuthSessionVersion } from './authSessionStorage';
import { requestJson, StaleAuthSessionError } from './httpClient';
import * as w from './wire';

export const pathId = (value: string) => encodeURIComponent(w.id(value));
export const operationKey = (value: unknown) => { const key = w.text(value); if (!/^[A-Za-z0-9_.:-]{1,128}$/.test(key)) throw new w.WireContractError('operation key'); return key; };
export function query(values: Record<string, string | number | undefined>) {
  const p = new URLSearchParams();
  for (const [key, value] of Object.entries(values)) if (value !== undefined) {
    if (key === 'limit') { if (w.positiveInteger(value) > 100) throw new w.WireContractError('limit'); }
    else if (key === 'beforeVersionNo') w.positiveInteger(value);
    else w.long(value);
    p.set(key, String(value));
  }
  const encoded = p.toString(); return encoded ? '?' + encoded : '';
}
export const get = async <T>(path: string, parser: w.Parser<T>, signal?: AbortSignal) => parser(await requestJson<unknown>(path, { cache: 'no-store', signal }));
export const post = async <T>(path: string, body: unknown, parser: w.Parser<T>, signal?: AbortSignal) => parser(await requestJson<unknown>(path, { method: 'POST', body: body === undefined ? undefined : JSON.stringify(body), signal }));
/** Serializable exact request, never a credential. UI stores protected drafts only under its explicit retention policy. */
export type OperationSnapshot = Readonly<{ sessionVersion: string | null; body: string }>;
export function snapshot(body: unknown): OperationSnapshot { return Object.freeze({ sessionVersion: getAuthSessionVersion(), body: JSON.stringify(body) }); }
export function resume<T>(stored: OperationSnapshot, path: string, parser: w.Parser<T>) {
  const frozen = Object.freeze({ sessionVersion: w.nullable(w.text)(stored.sessionVersion), body: w.text(stored.body) });
  return Object.freeze({ snapshot: frozen, execute: async (signal?: AbortSignal) => {
    if (frozen.sessionVersion !== getAuthSessionVersion()) throw new StaleAuthSessionError();
    return parser(await requestJson<unknown>(path, { method: 'POST', body: frozen.body, signal }));
  } });
}
/** Reject extra protected fields instead of silently retaining them in an exact-body retry. */
export function strict<S extends Record<string, w.Parser<unknown>>>(shape: S) {
  const parse = w.record(shape);
  return (v: unknown) => { if (Object.keys(w.object(v)).some(key => !(key in shape))) throw new w.WireContractError('unknown request field'); return parse(v); };
}
export const utf8Text = (max: number) => (v: unknown) => { const text = w.text(v); if (new TextEncoder().encode(text).length > max) throw new w.WireContractError('text byte limit'); return text; };
