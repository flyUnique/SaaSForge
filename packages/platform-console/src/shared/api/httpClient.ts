import { apiBasePath, authClientCode } from '../config/runtime';
import {
  acquireAuthRefreshLock,
  clearAuthSession,
  getAccessToken,
  getAuthRefreshLock,
  getAuthSession,
  getAuthSessionVersion,
  refreshAuthSessionToken,
  subscribeAuthSession
} from './authSessionStorage';
import type { StoredAuthSession } from './authSessionStorage';
import type { AuthRefreshPayload } from './authTypes';
import { parseIssuedSession } from './authContract';
import { parseJsonSource, type JsonSourceNode } from '../utils/jsonSource';

const publicAuthPaths = new Set(['/auth/login', '/auth/tenant-selection', '/auth/refresh', '/auth/logout', '/auth/bootstrap']);
const publicAuthPathPrefixes = ['/public/share-links/', '/report-shares/'];
const authRefreshPath = '/auth/refresh';
const TOKEN_REFRESH_WINDOW_MS = 5 * 60 * 1000;
const AUTH_REFRESH_LOCK_TTL_MS = 15 * 1000;
const AUTH_REFRESH_LOCK_POLL_MS = 50;
const REMOVED_TENANT_HEADER = ['X', 'Tenant-Id'].join('-');

let authenticatedRequestGate: Promise<void> | null = null;
let authenticatedRequestPauseCount = 0;
let releaseAuthenticatedRequests: (() => void) | null = null;
let tokenRefreshRequest: Promise<void> | null = null;

// UI-facing error buckets derived from backend ErrorType -> HTTP status mapping.
export type ApiErrorKind = 'auth' | 'permission' | 'validation' | 'server' | 'network';

export class ApiError extends Error {
  readonly kind: ApiErrorKind;
  readonly status?: number;
  readonly code?: string;
  readonly details?: unknown;

  constructor(kind: ApiErrorKind, message: string, status?: number, code?: string, details?: unknown) {
    super(message);
    this.name = 'ApiError';
    this.kind = kind;
    this.status = status;
    this.code = code;
    this.details = details;
  }
}

export class StaleAuthSessionError extends Error {
  constructor() {
    super('认证会话已更新，旧请求结果已丢弃');
    this.name = 'StaleAuthSessionError';
  }
}

export type BlobResponse = {
  blob: Blob;
  filename?: string;
  contentType?: string;
};

export function pauseAuthenticatedRequests() {
  authenticatedRequestPauseCount += 1;
  if (!authenticatedRequestGate) {
    authenticatedRequestGate = new Promise<void>((resolve) => {
      releaseAuthenticatedRequests = resolve;
    });
  }
  let resumed = false;
  return () => {
    if (resumed) {
      return;
    }
    resumed = true;
    authenticatedRequestPauseCount -= 1;
    if (authenticatedRequestPauseCount > 0) return;
    releaseAuthenticatedRequests?.();
    authenticatedRequestGate = null;
    releaseAuthenticatedRequests = null;
  };
}

type WebResponse<T> = {
  success: boolean;
  code?: string;
  message?: string;
  data?: T;
  details?: unknown;
};

function resolveErrorKind(status: number): ApiErrorKind {
  // 401/403 need dedicated UI handling; other 4xx statuses are user-correctable request or business errors.
  if (status === 401) {
    return 'auth';
  }

  if (status === 403) {
    return 'permission';
  }

  if (status >= 400 && status < 500) {
    return 'validation';
  }

  return 'server';
}

export type AuthenticatedRequestOptions = {
  bypassAuthenticatedRequestPause?: boolean;
  retryOnUnauthorized?: boolean;
};

export function requestJson<TResponse>(
  path: string,
  init?: RequestInit,
  options?: AuthenticatedRequestOptions
): Promise<TResponse> {
  return executeAuthenticated(path, init, options, (token) => executeJson<TResponse>(path, init, token));
}

/** Same authentication/refresh/epoch contract; arbitrary JSON data retains its numeric source tokens. */
export function requestJsonSource(
  path: string,
  init?: RequestInit,
  options?: AuthenticatedRequestOptions
): Promise<JsonSourceNode> {
  return executeAuthenticated(path, init, options, (token) => executeJson<JsonSourceNode>(path, init, token, true));
}

/** API-origin multipart request; the browser owns the FormData boundary. */
export function requestMultipart<TResponse>(
  path: string,
  body: FormData,
  init?: Omit<RequestInit, 'body'>,
  options?: AuthenticatedRequestOptions
): Promise<TResponse> {
  return requestJson<TResponse>(path, { ...init, method: init?.method ?? 'POST', body }, options);
}

export function requestBlob(
  path: string,
  init?: RequestInit,
  options?: AuthenticatedRequestOptions
): Promise<BlobResponse> {
  return executeAuthenticated(path, init, options, (token) => executeBlob(path, init, token));
}

export type ServerSentEvent = { id: string; event: string; data: string };
export type EventStreamOptions = { signal?: AbortSignal; lastEventId?: string; postBody?: string; onOpen?: () => void };

/** One authenticated SSE connection. The caller owns the applied cursor and reconnect timing. */
export async function requestEventStream(
  path: string,
  onEvent: (event: ServerSentEvent) => void | boolean,
  options: EventStreamOptions = {}
): Promise<void> {
  const version = getAuthSessionVersion();
  const controller = new AbortController();
  const abort = () => controller.abort();
  options.signal?.addEventListener('abort', abort, { once: true });
  if (options.signal?.aborted) controller.abort();
  let unsubscribe = () => {};
  const assertCurrent = () => assertRequestCurrent(true, version, controller.signal);
  let reader: ReadableStreamDefaultReader<Uint8Array> | undefined;
  let acceptedBody: ReadableStream<Uint8Array> | null = null;
  try {
    assertCurrent();
    const response = await executeAuthenticated(path, { signal: controller.signal }, undefined, async (token) => {
      const response = await fetch(`${apiBasePath}${path}`, {
        signal: controller.signal,
        ...(options.postBody === undefined ? {} : { method: 'POST', body: options.postBody }),
        headers: {
          Accept: 'text/event-stream',
          ...(options.postBody === undefined ? {} : { 'Content-Type': 'application/json' }),
          ...(options.lastEventId !== undefined ? { 'Last-Event-ID': options.lastEventId } : {}),
          ...(token ? { Authorization: `Bearer ${token}` } : {})
        }
      });
      if (!response.ok) {
        const payload = await parseBlobError(response);
        throw new ApiError(resolveErrorKind(response.status), payload?.message ?? '流连接失败',
          response.status, payload?.code, payload?.details);
      }
      if (response.headers.get('Content-Type')?.split(';')[0].trim().toLowerCase() !== 'text/event-stream' || !response.body) {
        await response.body?.cancel();
        throw new ApiError('server', '无效的事件流响应', response.status, 'INVALID_EVENT_STREAM');
      }
      acceptedBody = response.body;
      return response;
    });
    assertCurrent();
    // Handshake refresh owns its auth failure/clear result. Once accepted, close
    // the live reader immediately on a session replacement or logout.
    unsubscribe = subscribeAuthSession(() => {
      if (version !== getAuthSessionVersion()) controller.abort();
    });
    reader = response.body!.getReader();
    options.onOpen?.();
    assertCurrent();
    const decoder = new TextDecoder('utf-8', { fatal: true });
    let buffer = '';
    let id = options.lastEventId ?? '';
    let event = '';
    let data: string[] = [];
    let frameSize = 0;
    const line = (value: string) => {
      assertCurrent();
      if (value === '') {
        if (data.length) {
          const proceed = onEvent({ id, event: event || 'message', data: data.join('\n') });
          assertCurrent();
          if (proceed === false) return false;
        }
        event = ''; data = []; frameSize = 0;
        return;
      }
      frameSize += value.length;
      if (frameSize > 1024 * 1024) throw new ApiError('server', '事件帧过大', undefined, 'EVENT_STREAM_FRAME_TOO_LARGE');
      const colon = value.indexOf(':');
      const field = colon < 0 ? value : value.slice(0, colon);
      const content = colon < 0 ? '' : value.slice(colon + 1).replace(/^ /, '');
      if (field === 'data') data.push(content);
      if (field === 'event') event = content;
      if (field === 'id' && !content.includes('\0')) id = content;
    };
    for (;;) {
      const chunk = await waitWithAbort(reader.read(), controller.signal);
      assertCurrent();
      if (chunk.done) break; // A partial final frame is never applied or acknowledged.
      buffer += decoder.decode(chunk.value, { stream: true });
      let end: number;
      while ((end = buffer.search(/[\r\n]/)) >= 0) {
        if (buffer[end] === '\r' && end === buffer.length - 1) break;
        const width = buffer[end] === '\r' && buffer[end + 1] === '\n' ? 2 : 1;
        if (line(buffer.slice(0, end)) === false) return;
        buffer = buffer.slice(end + width);
      }
      if (buffer.length + frameSize > 1024 * 1024) throw new ApiError('server', '事件帧过大', undefined, 'EVENT_STREAM_FRAME_TOO_LARGE');
    }
    decoder.decode();
  } catch (error) {
    // A failed refresh may deliberately clear the session; preserve its auth diagnosis.
    if (error instanceof ApiError) throw error;
    assertCurrent();
    if (error instanceof StaleAuthSessionError ||
      (error instanceof DOMException && error.name === 'AbortError')) throw error;
    throw new ApiError('network', '事件流连接中断');
  } finally {
    controller.abort();
    if (reader) {
      await reader.cancel().catch(() => undefined);
      reader.releaseLock();
    } else if (acceptedBody) {
      await (acceptedBody as ReadableStream<Uint8Array>).cancel().catch(() => undefined);
    }
    unsubscribe();
    options.signal?.removeEventListener('abort', abort);
  }
}

function assertRequestCurrent(authenticated: boolean, version: string | null, signal?: AbortSignal | null) {
  if (authenticated && version !== getAuthSessionVersion()) throw new StaleAuthSessionError();
  if (signal?.aborted) throw new DOMException('请求已取消', 'AbortError');
}

function waitWithAbort<T>(pending: Promise<T>, signal?: AbortSignal | null): Promise<T> {
  if (!signal) return pending;
  if (signal.aborted) return Promise.reject(new DOMException('请求已取消', 'AbortError'));
  return new Promise((resolve, reject) => {
    const abort = () => { reject(new DOMException('请求已取消', 'AbortError')); };
    signal.addEventListener('abort', abort, { once: true });
    pending.then(resolve, reject).finally(() => signal.removeEventListener('abort', abort));
  });
}

// Capture the operation's session before any pause or refresh. Token rotation retains
// this version; tenant/login replacement cannot inherit an earlier operation.
async function executeAuthenticated<T>(
  path: string,
  init: RequestInit | undefined,
  options: AuthenticatedRequestOptions | undefined,
  execute: (token: string | null) => Promise<T>
): Promise<T> {
  const authenticated = shouldSendAuthentication(path);
  const version = getAuthSessionVersion();
  const assertCurrent = () => assertRequestCurrent(authenticated, version, init?.signal);
  try {
    assertCurrent();
    if (authenticated && !options?.bypassAuthenticatedRequestPause && authenticatedRequestGate) {
      await waitWithAbort(authenticatedRequestGate, init?.signal);
      assertCurrent();
    }
    if (authenticated) {
      const pending = prepareAuthenticationForRequest(path);
      if (pending) await waitWithAbort(pending, init?.signal);
      assertCurrent();
    }
    for (let attempt = 0; attempt < 2; attempt += 1) {
      assertCurrent();
      const startedSession = getAuthSession();
      try {
        const result = await execute(authenticated ? getAccessToken() : null);
        assertCurrent();
        return result;
      } catch (error) {
        assertCurrent();
        if (!authenticated || options?.retryOnUnauthorized === false || attempt > 0 ||
          !(error instanceof ApiError) || error.status !== 401) throw error;
        const refreshed = await waitWithAbort(refreshAuthenticationBlocking(startedSession), init?.signal);
        assertCurrent();
        if (!refreshed) throw error;
      }
    }
    throw new Error('Unreachable authenticated retry');
  } catch (error) {
    if (error instanceof ApiError || error instanceof StaleAuthSessionError ||
      (error instanceof DOMException && error.name === 'AbortError')) throw error;
    throw new ApiError('network', '网络异常');
  }
}

async function executeJson<TResponse>(
  path: string,
  init: RequestInit | undefined,
  accessToken: string | null,
  preserveSource = false
): Promise<TResponse> {
  const callerHeaders = new Headers(init?.headers);
  callerHeaders.delete('Authorization');
  callerHeaders.delete('Content-Type');
  callerHeaders.delete(REMOVED_TENANT_HEADER);
  const headers = Object.fromEntries(callerHeaders.entries());
  const response = await fetch(`${apiBasePath}${path}`, {
    ...init,
    headers: {
      Accept: 'application/json',
      ...(init?.body instanceof FormData ? {} : { 'Content-Type': 'application/json' }),
      ...headers,
      ...(accessToken ? { Authorization: `Bearer ${accessToken}` } : {})
    }
  });

  const serviceError = response.status >= 500 && response.status < 600;
  const fallbackErrorMessage = serviceError ? '服务暂时不可用，请稍后重试' : '请求失败';
  let payload: WebResponse<TResponse> | TResponse;
  try {
    payload = (preserveSource ? await sourceEnvelope(response) : await response.json()) as WebResponse<TResponse> | TResponse;
  } catch (error) {
    if (serviceError) {
      throw new ApiError('server', fallbackErrorMessage, response.status);
    }
    throw error;
  }
  if (!response.ok) {
    const errorPayload = isWebResponse<TResponse>(payload) ? payload : undefined;
    throw new ApiError(
      resolveErrorKind(response.status),
      errorPayload?.message ?? fallbackErrorMessage,
      response.status,
      errorPayload?.code,
      errorPayload?.details
    );
  }

  if (isWebResponse<TResponse>(payload)) {
    if (payload.success === false) {
      throw new ApiError(
        resolveErrorKind(response.status),
        payload.message ?? '请求失败',
        response.status,
        payload.code,
        payload.details
      );
    }

    if (!Object.prototype.hasOwnProperty.call(payload, 'data')) {
      throw new ApiError('server', '响应数据不符合当前 API 契约', response.status, 'API_RESPONSE_INVALID');
    }
    return payload.data as TResponse;
  }

  throw new ApiError('server', '响应数据不符合当前 API 契约', response.status, 'API_RESPONSE_INVALID');
}

async function sourceEnvelope(response: Response): Promise<WebResponse<JsonSourceNode>> {
  try {
    const root = parseJsonSource(await response.text());
    if (!root.literal.startsWith('{') || !['true', 'false'].includes(root.children.success?.literal)) throw new Error('Invalid envelope');
    const scalar = (key: string) => {
      const node = root.children[key];
      return node ? JSON.parse(node.literal) as unknown : undefined;
    };
    const code = scalar('code'), message = scalar('message');
    const envelope: WebResponse<JsonSourceNode> = {
      success: root.children.success.literal === 'true',
      code: typeof code === 'string' ? code : undefined,
      message: typeof message === 'string' ? message : undefined,
      details: scalar('details')
    };
    if (Object.prototype.hasOwnProperty.call(root.children, 'data')) envelope.data = root.children.data;
    return envelope;
  } catch {
    throw new ApiError('server', '响应数据不符合当前 API 契约', response.status, 'API_RESPONSE_INVALID');
  }
}

async function executeBlob(
  path: string,
  init: RequestInit | undefined,
  accessToken: string | null
): Promise<BlobResponse> {
  const callerHeaders = new Headers(init?.headers);
  callerHeaders.delete('Authorization');
  callerHeaders.delete(REMOVED_TENANT_HEADER);
  const headers = Object.fromEntries(callerHeaders.entries());
  const response = await fetch(`${apiBasePath}${path}`, {
    ...init,
    headers: {
      Accept: 'application/pdf,application/octet-stream,application/json',
      ...headers,
      ...(accessToken ? { Authorization: `Bearer ${accessToken}` } : {})
    }
  });

  if (!response.ok) {
    const errorPayload = await parseBlobError(response);
    throw new ApiError(
      resolveErrorKind(response.status),
      errorPayload?.message ?? '请求失败',
      response.status,
      errorPayload?.code,
      errorPayload?.details
    );
  }

  return {
    blob: await response.blob(),
    filename: filenameFromContentDisposition(response.headers.get('Content-Disposition')),
    contentType: response.headers.get('Content-Type') ?? undefined
  };
}

async function parseBlobError(response: Response): Promise<WebResponse<unknown> | undefined> {
  const text = await response.text();
  if (!text) {
    return undefined;
  }
  try {
    const payload = JSON.parse(text) as WebResponse<unknown>;
    return isWebResponse(payload) ? payload : undefined;
  } catch {
    return undefined;
  }
}

function filenameFromContentDisposition(value: string | null): string | undefined {
  if (!value) {
    return undefined;
  }
  const encoded = /filename\*=UTF-8''([^;]+)/i.exec(value);
  if (encoded?.[1]) {
    return decodeURIComponent(encoded[1]);
  }
  const plain = /filename="?([^";]+)"?/i.exec(value);
  return plain?.[1];
}

function prepareAuthenticationForRequest(path: string) {
  if (path === authRefreshPath) {
    return null;
  }
  const session = getAuthSession();
  if (!session || !session.refreshToken) {
    return null;
  }
  const refreshState = resolveRefreshState(session);
  if (refreshState === 'expired') {
    return refreshAuthenticationBlocking(session);
  }
  if (refreshState === 'refresh-window') {
    refreshAuthenticationInBackground(session);
  }
  return null;
}

async function refreshAuthenticationSession(startedSession: StoredAuthSession) {
  if (!startedSession.refreshToken) {
    throw new ApiError('auth', '登录刷新失败', 401, 'AUTH_REFRESH_FAILED');
  }
  let releaseRefreshLock: (() => void) | null = null;
  try {
    releaseRefreshLock = await acquireRefreshLockOrWait(startedSession);
    if (!releaseRefreshLock) {
      return;
    }
    const currentBeforeRefresh = getAuthSession();
    if (
      !currentBeforeRefresh ||
      currentBeforeRefresh.version !== startedSession.version ||
      currentBeforeRefresh.refreshToken !== startedSession.refreshToken
    ) {
      return;
    }

    await rotateRefreshToken(startedSession);
  } catch (error) {
    if (shouldClearSessionAfterRefreshFailure(error, startedSession)) {
      clearAuthSession();
    }
    throw error;
  } finally {
    releaseRefreshLock?.();
  }
}

async function rotateRefreshToken(startedSession: StoredAuthSession) {
  if (!startedSession.refreshToken) {
    throw new ApiError('auth', '登录刷新失败', 401, 'AUTH_REFRESH_FAILED');
  }
  const payload: AuthRefreshPayload = {
    refreshToken: startedSession.refreshToken,
    clientCode: authClientCode
  };
  const response = await executeJson<unknown>(
    authRefreshPath,
    {
      method: 'POST',
      body: JSON.stringify(payload)
    },
    null
  );
  let nextSession;
  try { nextSession = parseIssuedSession(response); }
  catch { throw new ApiError('auth', '登录刷新失败', 401, 'AUTH_REFRESH_FAILED'); }
  const currentSession = getAuthSession();
  if (
    !currentSession ||
    currentSession.version !== startedSession.version ||
    currentSession.refreshToken !== startedSession.refreshToken
  ) {
    return;
  }
  refreshAuthSessionToken(nextSession);
}

function refreshAuthenticationInBackground(session: StoredAuthSession) {
  void startRefreshAuthentication(session).catch(() => undefined);
}

async function refreshAuthenticationBlocking(session: StoredAuthSession | null) {
  if (!session?.refreshToken) {
    return false;
  }
  await startRefreshAuthentication(session);
  const currentSession = getAuthSession();
  return Boolean(
    currentSession &&
      currentSession.version === session.version &&
      currentSession.refreshToken !== session.refreshToken
  );
}

function startRefreshAuthentication(session: StoredAuthSession) {
  if (!tokenRefreshRequest) {
    tokenRefreshRequest = refreshAuthenticationSession(session)
      .finally(() => {
        tokenRefreshRequest = null;
      });
  }
  return tokenRefreshRequest;
}

async function acquireRefreshLockOrWait(startedSession: StoredAuthSession) {
  for (let attempt = 0; attempt < 2; attempt += 1) {
    const releaseLock = acquireAuthRefreshLock(startedSession.version, AUTH_REFRESH_LOCK_TTL_MS);
    if (releaseLock) {
      return releaseLock;
    }
    await waitForExternalRefresh(startedSession);
    const currentSession = getAuthSession();
    if (
      !currentSession ||
      currentSession.version !== startedSession.version ||
      currentSession.refreshToken !== startedSession.refreshToken
    ) {
      return null;
    }
  }
  throw new ApiError('auth', '登录刷新失败', 401, 'AUTH_REFRESH_LOCKED');
}

async function waitForExternalRefresh(startedSession: StoredAuthSession) {
  const deadline = Date.now() + AUTH_REFRESH_LOCK_TTL_MS + AUTH_REFRESH_LOCK_POLL_MS;
  while (Date.now() < deadline) {
    const currentSession = getAuthSession();
    if (
      !currentSession ||
      currentSession.version !== startedSession.version ||
      currentSession.refreshToken !== startedSession.refreshToken
    ) {
      return;
    }
    if (!getAuthRefreshLock()) {
      return;
    }
    await delay(AUTH_REFRESH_LOCK_POLL_MS);
  }
}

function isWebResponse<TResponse>(payload: WebResponse<TResponse> | TResponse): payload is WebResponse<TResponse> {
  return Boolean(
    payload &&
      typeof payload === 'object' &&
      'success' in payload && typeof payload.success === 'boolean'
  );
}

function shouldSendAuthentication(path: string) {
  const normalized = path.split('?')[0];
  const externalLogin = /^\/auth\/external\/[a-z0-9][a-z0-9_-]{0,63}\/(start|exchange)$/.test(normalized);
  return !publicAuthPaths.has(normalized) && !externalLogin && !publicAuthPathPrefixes.some((prefix) => normalized.startsWith(prefix));
}

function shouldClearSessionAfterRefreshFailure(error: unknown, startedSession: StoredAuthSession) {
  if (!(error instanceof ApiError) || error.kind !== 'auth' || error.code === 'AUTH_REFRESH_LOCKED') {
    return false;
  }
  const currentSession = getAuthSession();
  return Boolean(
    currentSession &&
      currentSession.version === startedSession.version &&
      currentSession.refreshToken === startedSession.refreshToken
  );
}

function resolveRefreshState(session: StoredAuthSession) {
  const expiresAt = resolveExpiresAt(session);
  if (expiresAt === null) {
    return 'fresh';
  }
  const timeToExpiry = expiresAt.getTime() - Date.now();
  if (timeToExpiry <= 0) {
    return 'expired';
  }
  if (timeToExpiry <= TOKEN_REFRESH_WINDOW_MS) {
    return 'refresh-window';
  }
  return 'fresh';
}

function resolveExpiresAt(session: StoredAuthSession) {
  return parseExpiresAt(session.accessTokenExpiresAt);
}

function parseExpiresAt(value: string | undefined) {
  if (!value) {
    return null;
  }
  const normalized = /^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}$/.test(value)
    ? value.replace(' ', 'T')
    : value;
  const timestamp = Date.parse(normalized);
  return Number.isNaN(timestamp) ? null : new Date(timestamp);
}

function delay(ms: number) {
  return new Promise((resolve) => {
    setTimeout(resolve, ms);
  });
}
