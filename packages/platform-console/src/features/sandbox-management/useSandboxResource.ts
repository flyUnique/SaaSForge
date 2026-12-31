import { useCallback, useEffect, useRef, useState } from 'react';

/** Refreshes the currently selected page; stale responses never replace newer data. */
export function useSandboxResource<T>(load: () => Promise<T>, enabled = true) {
  const [source, setSource] = useState(() => load);
  const [data, setData] = useState<T>();
  const [error, setError] = useState<string>();
  const [loading, setLoading] = useState(false);
  const [refreshing, setRefreshing] = useState(false);
  const hasData = useRef(false);
  const generation = useRef(0);
  const inFlight = useRef(false);
  const active = useRef(false);
  const requestData = useCallback(async (background: boolean) => {
    if (!enabled || !active.current) return;
    const request = ++generation.current;
    inFlight.current = true;
    setLoading(!hasData.current);
    // Only a user refresh needs feedback once a page is visible. Polls stay silent.
    setRefreshing(!background || !hasData.current);
    try {
      const result = await load();
      if (request === generation.current) {
        hasData.current = true;
        setData(result);
        setError(undefined);
      }
    } catch (cause) {
      if (request === generation.current)
        setError(cause instanceof Error ? cause.message : '加载失败，请重试');
    } finally {
      if (request === generation.current) {
        inFlight.current = false;
        setLoading(false);
        setRefreshing(false);
      }
    }
  }, [load, enabled]);
  const refresh = useCallback(() => requestData(false), [requestData]);
  useEffect(() => {
    setSource(() => load);
    hasData.current = false;
    setData(undefined);
    setError(undefined);
  }, [load]);
  useEffect(() => {
    active.current = true;
    void requestData(false);
    const timer = enabled
      ? window.setInterval(() => {
          if (!inFlight.current && document.visibilityState !== 'hidden')
            void requestData(true);
        }, 5000)
      : undefined;
    return () => {
      window.clearInterval(timer);
      generation.current += 1;
      inFlight.current = false;
      active.current = false;
    };
  }, [requestData, enabled]);
  const replaceData = useCallback((value: T) => {
    if (!active.current) return;
    generation.current += 1;
    inFlight.current = false;
    setLoading(false);
    setRefreshing(false);
    hasData.current = true;
    setData(value);
    setError(undefined);
  }, []);
  // A new cursor renders before its effect runs. Never expose the old rows or
  // next cursor under the new page number, even to the pager's layout effect.
  const current = source === load;
  return {
    data: current ? data : undefined,
    setData,
    replaceData,
    error: current ? error : undefined,
    loading: enabled && (!current || loading),
    refreshing: enabled && (!current || refreshing),
    refresh
  };
}
