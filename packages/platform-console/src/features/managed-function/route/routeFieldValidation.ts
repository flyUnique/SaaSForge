import type { ManagedFunctionSessionRoutingType } from '../../../entities/managed-function/types';

const reservedHeaders = new Set([
  'authorization', 'cookie', 'host', 'content-length', 'connection', 'transfer-encoding', 'forwarded'
]);

export function sessionKeyError(type: ManagedFunctionSessionRoutingType | undefined, key?: string) {
  if (!type || type === 'NONE') return;
  if (!key) return '请输入实例 Session 路由键名';
  if (!/^[!#$%&'*+.^_`|~0-9A-Za-z-]+$/.test(key)) return '必须是合法的 Header/Cookie 键名';
  const normalized = key.toLowerCase();
  if (type === 'HEADER' && (reservedHeaders.has(normalized) || normalized.startsWith('x-forwarded-'))) {
    return '不能使用保留的 Header 名称';
  }
}

/**
 * Client-side structural checks aligned with ManagedFunctionTargetSnapshot.validateEndpoint.
 * DNS / private-network policy remains server-side.
 */
export function validateDirectHttpEndpoint(value?: string): Promise<void> {
  const message = directHttpEndpointError(value);
  if (message) {
    return Promise.reject(new Error(message));
  }
  return Promise.resolve();
}

export function directHttpEndpointError(value?: string): string | undefined {
  if (value == null || !String(value).trim()) {
    return 'DIRECT_HTTP 需要填写 endpoint';
  }
  const endpoint = String(value);
  if (endpoint !== endpoint.trim()) {
    return 'endpoint 两端不能有空格';
  }
  let uri: URL;
  try {
    uri = new URL(endpoint);
  } catch {
    return 'endpoint 必须是绝对 http/https URI，且不能含 userinfo、query 或 fragment';
  }
  if (uri.protocol !== 'http:' && uri.protocol !== 'https:') {
    return 'endpoint 必须是绝对 http/https URI，且不能含 userinfo、query 或 fragment';
  }
  if (!uri.hostname) {
    return 'endpoint 必须是绝对 http/https URI，且不能含 userinfo、query 或 fragment';
  }
  if (uri.username || uri.password) {
    return 'endpoint 必须是绝对 http/https URI，且不能含 userinfo、query 或 fragment';
  }
  if (uri.search || uri.hash) {
    return 'endpoint 必须是绝对 http/https URI，且不能含 userinfo、query 或 fragment';
  }
  return undefined;
}
