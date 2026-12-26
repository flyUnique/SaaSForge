import type { Directory } from './directory';
import type { TenantContext } from '../../src/shared/api/authTypes';
import { requestUrl } from './runtime';

// Only a window opened by an internal console link can join its originating
// mock session. Nothing is persisted or placed in the URL. An independent tab
// (including a reload of a linked window) still starts at the login screen.
export type LinkedIdentity = { tenant: TenantContext; profile: ReturnType<Directory['profile']> };
type Source = { identity: LinkedIdentity; request: typeof fetch; signal: AbortSignal };
type Claim = { view: Window; source?: Source };
const joinEvent = 'saasforge:preview-tab';
const pending = new WeakMap<Window, Source>();
let lifetime = new AbortController();
let ownTransport: typeof fetch;

export function openConsoleTab(path: string, identity?: LinkedIdentity) {
  const tab = window.open(location.pathname + '#' + path, '_blank');
  if (tab && identity) pending.set(tab, { identity, request: window.fetch, signal: lifetime.signal });
}

export function disconnectTabs() {
  lifetime.abort();
  lifetime = new AbortController();
  window.fetch = ownTransport;
}

export function installLinkedTabs() {
  ownTransport = window.fetch;
  window.addEventListener('pagehide', disconnectTabs);
  window.addEventListener(joinEvent, (event) => {
    const claim = (event as CustomEvent<Claim>).detail;
    if (!claim?.view) return;
    const source = pending.get(claim.view);
    if (source && pending.delete(claim.view) && !source.signal.aborted) claim.source = source;
  });
  const parent = window.opener as Window | null;
  if (!parent) return;
  window.opener = null;
  const claim: Claim = { view: window };
  try {
    if (parent.location.origin !== location.origin || parent.location.pathname !== location.pathname) return;
    parent.dispatchEvent(new CustomEvent(joinEvent, { detail: claim }));
  } catch {
    // The opener may have closed or navigated away before this page loaded.
    return;
  }
  const source = claim.source;
  if (!source) return;
  source.signal.addEventListener(
    'abort',
    () => {
      disconnectTabs();
      location.reload();
    },
    { signal: lifetime.signal, once: true }
  );
  window.fetch = async (input, init) => {
    const url = requestUrl(input);
    if (
      url.origin !== location.origin ||
      !url.pathname.startsWith('/api/v1/') ||
      (url.pathname.startsWith('/api/v1/auth/') && url.pathname !== '/api/v1/auth/tenants')
    )
      return ownTransport(input, init);
    const signal = init?.signal ?? (input instanceof Request ? input.signal : null);
    if (!signal) return source.request(input, { ...init, signal: source.signal });
    source.signal.throwIfAborted();
    signal.throwIfAborted();
    const controller = new AbortController();
    const cancel = () => controller.abort();
    source.signal.addEventListener('abort', cancel);
    signal.addEventListener('abort', cancel);
    try {
      return await source.request(input, { ...init, signal: controller.signal });
    } finally {
      source.signal.removeEventListener('abort', cancel);
      signal.removeEventListener('abort', cancel);
    }
  };
  return source.identity;
}
