import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError } from '../../../shared/api/httpClient';
import { getAuthSessionVersion } from '../../../shared/api/authSessionStorage';

export function goldenError(error: unknown): string {
  return error instanceof ApiError && error.code ? `${error.code} · ${error.message}` : error instanceof Error ? error.message : '请求失败，请重试';
}
/** Each mounted query owns its own abort/epoch. Callers key owners on trusted auth and permission changes. */
export function useGoldenQuery<T>(identity: string | null, load: (signal: AbortSignal) => Promise<T>, onForbidden?: () => void) {
  const [revision, setRevision] = useState(0);
  const [state, setState] = useState<{ key: string | null; revision: number; data?: T; error?: string; temporary?: boolean; loading: boolean }>({ key: identity, revision, loading: identity !== null });
  const epoch = useRef(0);
  const reload = useCallback(() => setRevision(value => value + 1), []);
  useEffect(() => {
    const current = ++epoch.current;
    const controller = new AbortController();
    const session = getAuthSessionVersion();
    const valid = () => epoch.current === current && !controller.signal.aborted && session === getAuthSessionVersion();
    setState({ key: identity, revision, loading: identity !== null });
    if (identity !== null) {
      void load(controller.signal).then(data => {
        if (valid()) setState({ key: identity, revision, data, loading: false });
      }).catch((error: unknown) => {
        if (!valid()) return;
        const temporary = error instanceof ApiError &&
          (error.kind === 'network' || (error.kind === 'server' && (error.status ?? 0) >= 500));
        setState({ key: identity, revision, error: goldenError(error), temporary, loading: false });
        if (error instanceof ApiError && error.status === 403) onForbidden?.();
      });
    }
    return () => { controller.abort(); };
  }, [identity, load, onForbidden, revision]);
  return { ...(state.key === identity && state.revision === revision ? state : { data: undefined, error: undefined, temporary: undefined, loading: identity !== null }), reload };
}
