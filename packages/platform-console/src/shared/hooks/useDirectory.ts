import { useCallback, useEffect, useState } from 'react';
import { useRequestEpoch } from './useRequestEpoch';

/** A complete, bounded list. Use a stable loader, scoped to its owning screen. */
export function useDirectory<T>(load: () => Promise<T[]>, errorText: (reason: unknown) => string) {
  const [items, setItems] = useState<T[]>([]);
  const [error, setError] = useState<string>();
  const [loading, setLoading] = useState(true);
  const requests = useRequestEpoch();
  const refresh = useCallback(async () => {
    const current = requests.begin('list');
    setError(undefined);
    setLoading(true);
    setItems([]);
    try {
      const next = await load();
      if (current()) setItems(next);
    } catch (reason) {
      if (current()) setError(errorText(reason));
    } finally {
      if (current()) setLoading(false);
    }
  }, [load, errorText, requests]);
  useEffect(() => { void refresh(); }, [refresh]);
  return { items, setItems, error, loading, refresh };
}
