import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError } from '../../../shared/api/httpClient';
import { getAuthSessionVersion } from '../../../shared/api/authSessionStorage';
import { useSubmissionLock } from '../../../shared/hooks/useSubmissionLock';
import { goldenError } from './useGoldenQuery';

/** Mount per selected identity. Writes never replay automatically, including aborted or unknown submissions. */
export function useGoldenMutation(onForbidden?: () => void) {
  const { run, pending } = useSubmissionLock();
  const current = useRef<AbortController>();
  const mounted = useRef(true);
  const [error, setError] = useState<{ message: string; status?: number; code?: string }>();
  useEffect(() => { mounted.current = true; return () => { mounted.current = false; current.current?.abort(); }; }, []);
  const clearError = useCallback(() => setError(undefined), []);
  const execute = useCallback(<T,>(
    action: (signal: AbortSignal) => Promise<T>,
    success: (result: T) => void,
    onRejected?: (cause: ApiError) => string | undefined
  ) => run(async () => {
    const controller = new AbortController(); current.current = controller;
    const session = getAuthSessionVersion();
    const valid = () => mounted.current && !controller.signal.aborted && session === getAuthSessionVersion();
    if (!valid()) return;
    setError(undefined);
    try { const result = await action(controller.signal); if (valid()) success(result); }
    catch (cause) {
      if (!valid()) return;
      if (cause instanceof ApiError) {
        setError({ message: onRejected?.(cause) ?? cause.message, status: cause.status, code: cause.code });
      } else setError({ message: goldenError(cause) });
      if (cause instanceof ApiError && cause.status === 403) onForbidden?.();
    }
  }), [run, onForbidden]);
  return { execute, pending, error, clearError };
}
