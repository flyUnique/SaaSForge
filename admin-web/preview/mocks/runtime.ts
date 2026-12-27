import { canonicalJsonSource } from '../../../packages/platform-console/src/shared/utils/canonicalJsonValue';
import { parseJsonForSubmission } from '../../../packages/platform-console/src/shared/utils/jsonSource';
import {
  canSerializeJsonNumber,
  isRawNumber,
  JsonNumberPrecisionError
} from '../../../packages/platform-console/src/shared/utils/jsonNumber';

export type Fields = Record<string, unknown>;

export class MockFailure extends Error {
  readonly status: number;
  readonly code?: string;
  constructor(message: string, status = 400, code?: string) {
    super(message);
    this.status = status;
    this.code = code;
  }
}

// Preserve numeric tokens across Golden revisions, the candidate editor, transformations
// and artifact download. Older browsers must reject lossy conversions explicitly.
const json = JSON as JSON & { rawJSON?: (source: string) => unknown };
export function parseExactCommand(source: string): Fields {
  const raw = json.rawJSON;
  if (raw)
    return JSON.parse(source, (_key, value, context?: { source: string }) =>
      typeof value === 'number' && context && !canSerializeJsonNumber(context.source, value)
        ? raw(context.source)
        : value
    );
  try {
    return parseJsonForSubmission(source) as Fields;
  } catch (error) {
    if (error instanceof JsonNumberPrecisionError) throw new MockFailure(error.message);
    throw error;
  }
}

// The history service projects the domain values, not the API's string-encoded longs.
export function domainLong(value: unknown) {
  return typeof value === 'string' && /^\d+$/.test(value) ? parseExactCommand(`{"v":${BigInt(value)}}`).v : value;
}

export { isRawNumber };

export function objectValue(value: unknown, label: string) {
  if (!value || typeof value !== 'object' || Array.isArray(value) || isRawNumber(value))
    throw new MockFailure('请提供 ' + label + ' 对象');
  return value as Fields;
}

export function recentlyUpdatedFirst(a: Fields, b: Fields) {
  return (
    Date.parse(String(b.updatedAt)) - Date.parse(String(a.updatedAt)) ||
    String(b.id).localeCompare(String(a.id), 'en', { numeric: true })
  );
}

export function pageOf<T>(items: T[], params: URLSearchParams) {
  const pageNo = Math.max(1, Number(params.get('pageNo')) || 1);
  const pageSize = Math.max(1, Number(params.get('pageSize')) || 20);
  const first = (pageNo - 1) * pageSize;
  return {
    items: items.slice(first, first + pageSize),
    pageNo,
    pageSize,
    total: String(items.length),
    totalPages: String(Math.ceil(items.length / pageSize)),
    hasNext: first + pageSize < items.length
  };
}

// Cursor order follows the numeric id, independently of insertion order in the owning list.
export function rowsAfterId<T extends Fields>(items: T[], field: string, cursor: string | null) {
  const after = BigInt(cursor || '0');
  const id = (row: T) => BigInt(String(row[field]));
  return items
    .filter((item) => id(item) > after)
    .sort((a, b) => {
      const left = id(a);
      const right = id(b);
      return left < right ? -1 : left > right ? 1 : 0;
    });
}

export function record<T>(list: T[], match: (item: T) => boolean) {
  const item = list.find(match);
  if (!item) throw new MockFailure('记录不存在，请刷新列表', 404);
  return item;
}

export function nextRevision(current: string) {
  return String(BigInt(current) + 1n);
}

export function advance(current: string, expected: unknown, code?: string) {
  if (current !== expected) throw new MockFailure('记录已变更，请刷新后重试', 409, code);
  return nextRevision(current);
}

export function keywordMatches(params: URLSearchParams, values: string[], name = 'keyword') {
  const keyword = params.get(name)?.trim().toLowerCase();
  return !keyword || values.some((value) => value.toLowerCase().includes(keyword));
}

export function matchesFields(params: URLSearchParams, item: Fields, keys: string[]) {
  return keys.every((key) => !params.get(key) || params.get(key) === String(item[key]));
}

export function withinRange(params: URLSearchParams, date: string, start = 'createdFrom', end = 'createdTo') {
  const from = params.get(start);
  const to = params.get(end);
  return (!from || Date.parse(date) >= Date.parse(from)) && (!to || Date.parse(date) <= Date.parse(to));
}

export type DemoRequest = {
  path: string;
  method: string;
  params: URLSearchParams;
  body: Fields;
  bodySource?: string;
  headers: Headers;
  signal: AbortSignal;
};
type Handler = (request: DemoRequest) => unknown;

// Request instances from a linked window have a different constructor.
export function requestUrl(input: RequestInfo | URL) {
  return new URL(typeof input === 'object' && 'url' in input ? input.url : String(input), document.baseURI);
}

// The prototype owns this document. Never forward any business or auth request,
// including operations added to a shared UI component after this demo was written.
export function installMockTransport(handle: Handler) {
  const assets = window.fetch.bind(window);
  window.fetch = async (input, init) => {
    const url = requestUrl(input);
    if (url.origin === location.origin && !url.pathname.startsWith('/api/')) return assets(input, init);
    const request = new Request(input, init);
    const { method, signal } = request;
    const path = url.pathname.replace(/^\/api\/v1(?=\/)/, '');
    try {
      if (url.origin !== location.origin || !url.pathname.startsWith('/api/v1/')) {
        throw new MockFailure('原型仅支持本地演示数据', 403);
      }
      const multipart = request.headers.get('Content-Type')?.startsWith('multipart/form-data');
      const bodySource = request.body && !multipart ? await request.text() : undefined;
      const body =
        bodySource !== undefined
          ? JSON.parse(bodySource)
          : multipart
            ? Object.fromEntries(await request.formData())
            : {};
      signal.throwIfAborted();
      const data = await handle({
        path,
        method,
        params: url.searchParams,
        body,
        bodySource,
        headers: request.headers,
        signal
      });
      signal.throwIfAborted();
      if (data === undefined) {
        console.error('未实现的原型操作', method, path);
        throw new MockFailure('当前演示数据没有这项操作', 404);
      }
      return data instanceof Response ? data : Response.json({ success: true, data });
    } catch (error) {
      if (!(error instanceof MockFailure)) throw error;
      return Response.json(
        { success: false, code: error.code, message: error.message, data: null },
        { status: error.status }
      );
    }
  };
}
export async function checksum(bytes: ArrayBuffer) {
  const hash = await crypto.subtle.digest('SHA-256', bytes);
  return Array.from(new Uint8Array(hash), (n) => n.toString(16).padStart(2, '0')).join('');
}

export function textChecksum(source: string) {
  return checksum(new TextEncoder().encode(source).buffer);
}

export function canonicalChecksum(data: unknown) {
  return textChecksum(canonicalJsonSource(JSON.stringify(data)));
}

export async function contentDigest(data: unknown) {
  return 'sha256:' + (await textChecksum(JSON.stringify(data)));
}
