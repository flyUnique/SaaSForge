import { getAuthSessionVersion } from '../../shared/api/authSessionStorage';

/** Only authority reads have this deadline. Do not apply it to a write that may already have reached the server. */
export async function readImAuthority<T>(owner: AbortSignal, read: (signal: AbortSignal) => Promise<T>, timeoutMessage: string) {
  if (owner.aborted || document.visibilityState === 'hidden') throw new DOMException('Cancelled', 'AbortError');
  const request = new AbortController();
  const cancel = () => request.abort();
  const hidden = () => { if (document.visibilityState === 'hidden') cancel(); };
  owner.addEventListener('abort', cancel, { once: true });
  document.addEventListener('visibilitychange', hidden);
  const timeout = setTimeout(() => request.abort(new Error(timeoutMessage)), 5000);
  const aborted = new Promise<never>((_, reject) => {
    request.signal.addEventListener('abort', () => reject(request.signal.reason), { once: true });
  });
  try { return await Promise.race([read(request.signal), aborted]); }
  finally {
    clearTimeout(timeout);
    owner.removeEventListener('abort', cancel);
    document.removeEventListener('visibilitychange', hidden);
  }
}

type AuthorityCheck<T> = {
  read: (signal: AbortSignal) => Promise<T>;
  accept?: (value: T) => void;
  fail: (error: unknown) => void;
  timeoutMessage: string;
  withdraw?: () => void;
  immediate?: boolean;
};

/** A hidden tab, replaced session or expired request cannot restore a cached grant. */
export function watchImAuthority<T>(check: AuthorityCheck<T>) {
  const session = getAuthSessionVersion();
  let stopped = false;
  let active: AbortController | undefined;
  const current = () => !stopped && getAuthSessionVersion() === session;
  function cancel() {
    active?.abort();
    active = undefined;
  }
  async function refresh() {
    if (active || !current() || document.visibilityState === 'hidden') return;
    const request = new AbortController();
    active = request;
    try {
      const result = await readImAuthority(request.signal, check.read, check.timeoutMessage);
      if (current() && active === request) check.accept?.(result);
    } catch (error) {
      if (current() && active === request) check.fail(error);
    } finally {
      if (active === request) active = undefined;
    }
  }
  function visibility() {
    cancel();
    if (current()) check.withdraw?.();
    if (document.visibilityState !== 'hidden') void refresh();
  }
  const timer = setInterval(() => { void refresh(); }, 10000);
  document.addEventListener('visibilitychange', visibility);
  if (document.visibilityState === 'hidden') check.withdraw?.();
  else if (check.immediate) void refresh();
  function stop() {
    stopped = true;
    clearInterval(timer);
    document.removeEventListener('visibilitychange', visibility);
    cancel();
  }
  return { refresh, stop };
}
