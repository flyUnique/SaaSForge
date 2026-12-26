import { checksum, MockFailure } from './runtime';

// Direct and scheduled callbacks return the same local 202 with an empty body.
export async function mockCallbackResult() {
  return { statusCode: 202, durationMillis: 35, responseDigest: await checksum(new ArrayBuffer(0)) };
}

export function httpEndpoint(value: string) {
  const invalid = () => new MockFailure('目标地址无效');
  if (value.length > 2048 || !/^https?:\/\/[^/\\?#@]+(?:[/?]|$)/i.test(value) || /[\s\\#]|%(?![\da-f]{2})/i.test(value))
    throw invalid();
  let url: URL;
  try {
    url = new URL(value);
  } catch {
    throw invalid();
  }
  if (url.port === '0' || url.hostname.endsWith('.') || url.href.length > 2048) throw invalid();
  return url;
}

export function httpsOrigin(url: URL) {
  if (url.protocol !== 'https:') throw new MockFailure('目标需要 HTTPS');
  return url.origin + (url.port ? '' : ':443');
}

function isPrivateHost(host: string) {
  if (host === 'localhost' || host.endsWith('.localhost')) return true;
  if (host.startsWith('[')) {
    const [prefix, second = '0'] = host.slice(1, -1).split(':');
    const block = Number.parseInt(prefix, 16);
    return (
      !(block >= 0x2000 && block < 0x4000) ||
      block === 0x2002 ||
      block === 0x3fff ||
      (block === 0x2001 && (Number.parseInt(second || '0', 16) < 0x200 || second === 'db8'))
    );
  }
  if (!/^\d+(\.\d+){3}$/.test(host)) return false;
  const [a, b, c] = host.split('.').map(Number);
  return (
    a === 0 ||
    a === 10 ||
    a === 127 ||
    a >= 224 ||
    (a === 169 && b === 254) ||
    (a === 100 && b >= 64 && b <= 127) ||
    (a === 172 && b >= 16 && b <= 31) ||
    (a === 192 && (b === 168 || (b === 0 && (c === 0 || c === 2)) || (b === 88 && c === 99))) ||
    (a === 198 && (b === 18 || b === 19 || (b === 51 && c === 100))) ||
    (a === 203 && b === 0 && c === 113)
  );
}

// Check the raw path before URL can normalize away dot segments.
export function targetPath(value: string) {
  const raw = value.trim().split('?')[0];
  const invalid = () => new MockFailure('请求路径无效');
  if (!/^\/(?!\/)/.test(raw) || /[\\#\s]|%(?![0-9a-f]{2})/i.test(value) || /%25|%2f|%5c/i.test(raw)) throw invalid();
  let path: string;
  try {
    path = decodeURIComponent(raw);
  } catch {
    throw invalid();
  }
  if (
    Array.from(path).some((char) => char.charCodeAt(0) < 32 || char.charCodeAt(0) === 127) ||
    path.split('/').some((segment) => /^\.\.?(;|$)/.test(segment))
  )
    throw invalid();
  return path;
}

export function profileOrigin(baseUrl: string, allowPrivateNetwork: boolean) {
  const url = httpEndpoint(baseUrl);
  if (baseUrl.length > 512 || baseUrl.includes('?') || (!allowPrivateNetwork && isPrivateHost(url.hostname)))
    throw new MockFailure('端点地址不符合配置要求');
  const path = baseUrl.replace(/^https?:\/\/[^/]+/i, '');
  if (path) targetPath(path);
  return httpsOrigin(url);
}
