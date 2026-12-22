/** Correlation key for one intentional request; retain the complete command when retrying it. */
export function createReportRequestKey(prefix: string): string {
  // The server accepts at most 128 UTF-8 bytes; the nonce alone carries uniqueness.
  // Keep the optional diagnostic prefix ASCII so it is also valid in HTTP headers.
  const safePrefix = prefix.replace(/[^A-Za-z0-9_-]/g, '_').slice(0, 91);
  if (globalThis.crypto?.randomUUID) return `${safePrefix}-${globalThis.crypto.randomUUID()}`;
  const bytes = new Uint8Array(16);
  if (globalThis.crypto?.getRandomValues) globalThis.crypto.getRandomValues(bytes);
  else for (let index = 0; index < bytes.length; index += 1) bytes[index] = Math.floor(Math.random() * 256);
  bytes[6] = (bytes[6] & 15) | 64;
  bytes[8] = (bytes[8] & 63) | 128;
  const hex = Array.from(bytes, (value) => value.toString(16).padStart(2, '0')).join('');
  return `${safePrefix}-${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}
