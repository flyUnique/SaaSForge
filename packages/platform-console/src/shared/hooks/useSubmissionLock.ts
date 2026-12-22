import { useCallback, useEffect, useRef, useState } from 'react';

/** A component-owned operation lock. Duplicate calls share the in-flight promise; writes never replay. */
export function useSubmissionLock() {
  const inFlight = useRef<Promise<void> | null>(null);
  const mounted = useRef(true);
  const [pending, setPending] = useState(false);
  useEffect(() => {
    mounted.current = true;
    return () => { mounted.current = false; };
  }, []);
  const isLocked = useCallback(() => inFlight.current !== null, []);
  const run = useCallback((action: () => Promise<void>): Promise<void> => {
    if (inFlight.current) return inFlight.current;
    setPending(true);
    const promise = Promise.resolve().then(action).finally(() => {
      inFlight.current = null;
      if (mounted.current) setPending(false);
    });
    inFlight.current = promise;
    return promise;
  }, []);
  return { pending, isLocked, run };
}
