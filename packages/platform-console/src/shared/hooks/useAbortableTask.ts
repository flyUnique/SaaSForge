import { useEffect, useRef, useState } from 'react';
import { ApiError, StaleAuthSessionError } from '../api/httpClient';
export function useAbortableTask() {
  const live = useRef(true); const controller = useRef<AbortController>();
  const [busy, setBusy] = useState(false); const [error, setError] = useState('');
  useEffect(() => { live.current = true; return () => { live.current = false; controller.current?.abort(); }; }, []);
  async function run<T>(work: (signal: AbortSignal) => Promise<T>, done: (value: T) => void, failed?: (e: unknown) => void) {
    controller.current?.abort(); const next = new AbortController(); controller.current = next; setBusy(true); setError('');
    try { const value = await work(next.signal); if (live.current && !next.signal.aborted) done(value); }
    catch (e) { if (live.current && !next.signal.aborted && !(e instanceof StaleAuthSessionError)) { setError(e instanceof ApiError ? `${e.message} (${e.code ?? e.status})` : e instanceof Error ? e.message : '请求失败'); failed?.(e); } }
    finally { if (live.current && !next.signal.aborted) setBusy(false); }
  }
  function cancel() { controller.current?.abort(); setBusy(false); setError(''); }
  return { run, cancel, busy, error, setError };
}
