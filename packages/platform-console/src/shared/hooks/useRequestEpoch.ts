import { useEffect, useMemo, useRef } from 'react';

/** Independent query channels. A closed/unmounted owner or newer query invalidates all late phases. */
export function useRequestEpoch() {
  const epochs = useRef(new Map<string, number>());
  const mounted = useRef(true);
  const sequence = useRef(0);
  useEffect(() => { mounted.current = true; const current = epochs.current; return () => { mounted.current = false; current.clear(); }; }, []);
  return useMemo(() => ({
    begin(key: string) {
      const epoch = ++sequence.current;
      epochs.current.set(key, epoch);
      return () => mounted.current && epochs.current.get(key) === epoch;
    },
    invalidate(key: string) { epochs.current.set(key, ++sequence.current); }
  }), []);
}
