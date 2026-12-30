import { useEffect, useRef, useState } from 'react';
import { getAuthSessionVersion } from '../../shared/api/authSessionStorage';
import { imAborted, imDenied, imError } from './imUi';

/** Each mounted control owns its requests; closing or replacing its authority discards private views. */
export function useImControlScope(initiallyBusy = false) {
  const owner = useRef({ controller: new AbortController(), inFlight: 0 });
  const version = useRef(getAuthSessionVersion());
  const [error, setError] = useState(''); const [denied, setDenied] = useState(false); const [busy, setBusy] = useState(initiallyBusy);
  useEffect(() => {
    const controller = new AbortController();
    owner.current = { controller, inFlight: 0 };
    return () => controller.abort();
  }, []);
  const current = () => !owner.current.controller.signal.aborted && version.current === getAuthSessionVersion();
  async function run<T>(request: (signal: AbortSignal) => Promise<T>, accept: (value: T) => void = () => {}, reject?: (error: unknown) => void) {
    const session = owner.current;
    const { signal } = session.controller;
    session.inFlight++;
    setBusy(true);
    setError('');
    try { const value = await request(signal); if (!signal.aborted && current()) accept(value); }
    catch (e) { if (!signal.aborted && current() && !imAborted(e)) { setError(imError(e)); if (imDenied(e)) setDenied(true); reject?.(e); } }
    finally {
      session.inFlight--;
      if (!signal.aborted && current()) setBusy(session.inFlight > 0);
    }
  }
  return { run, current, denied, signal: () => owner.current.controller.signal, error, setError, busy };
}
