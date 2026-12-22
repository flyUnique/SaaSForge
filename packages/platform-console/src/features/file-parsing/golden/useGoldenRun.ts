import { useCallback, useEffect, useRef, useState } from 'react';
import type {
  FileParseDebugRun,
  FileParseDebugRunSnapshot
} from '../../../entities/file-parsing/debugTypes';
import { getFileParseDebugRunSnapshot } from '../../../shared/api/fileParsingApi';
import { getAuthSessionVersion } from '../../../shared/api/authSessionStorage';
import { ApiError } from '../../../shared/api/httpClient';
import { goldenError } from './useGoldenQuery';

export const isGoldenRunActive = (run: FileParseDebugRun) =>
  ['PENDING', 'RUNNING', 'WAITING_NODES', 'WAITING_RESOURCE'].includes(
    run.state
  );
/** One request at a time. Hidden tabs abort work; terminal cancellation fences every late completion. */
export function useGoldenRun(
  runId: string,
  onForbidden?: () => void,
  enabled = true
) {
  const [state, setState] = useState<{
    key: string;
    data?: FileParseDebugRunSnapshot;
    error?: string;
    loading: boolean;
  }>({ key: runId, loading: true });
  const [revision, setRevision] = useState(0);
  const cancelled = useRef<FileParseDebugRun>();
  const epoch = useRef(0);
  const controller = useRef<AbortController>();
  const timer = useRef<ReturnType<typeof setTimeout>>();
  const reload = useCallback(() => setRevision((value) => value + 1), []);
  const acceptCancelled = useCallback(
    (run: FileParseDebugRun) => {
      if (run.runId !== runId || run.state !== 'CANCELLED') return;
      cancelled.current = run;
      epoch.current++;
      controller.current?.abort();
      clearTimeout(timer.current);
      setState((previous) => ({
        key: runId,
        loading: false,
        data: { run, cases: previous.data?.cases ?? [] }
      }));
    },
    [runId]
  );
  useEffect(() => {
    if (!enabled) return;
    if (cancelled.current?.runId !== runId) cancelled.current = undefined;
    const session = getAuthSessionVersion();
    let alive = true;
    let attempt = 0;
    const abort = () => {
      epoch.current++;
      controller.current?.abort();
      clearTimeout(timer.current);
    };
    const load = async () => {
      abort();
      if (!alive || document.visibilityState === 'hidden') return;
      const current = epoch.current;
      const request = new AbortController();
      controller.current = request;
      const valid = () =>
        alive &&
        current === epoch.current &&
        !request.signal.aborted &&
        session === getAuthSessionVersion();
      setState((previous) => ({
        key: runId,
        data: previous.key === runId ? previous.data : undefined,
        loading: true
      }));
      try {
        const { run, cases } = await getFileParseDebugRunSnapshot(
          runId,
          request.signal
        );
        if (!valid()) return;
        const actual = cancelled.current ?? run;
        setState({ key: runId, loading: false, data: { run: actual, cases } });
        if (isGoldenRunActive(actual))
          timer.current = setTimeout(() => {
            void load();
          }, [1000, 2000, 5000, 10000, 20000, 30000][Math.min(attempt++, 5)]);
      } catch (error) {
        if (!valid()) return;
        setState({ key: runId, loading: false, error: goldenError(error) });
        if (error instanceof ApiError && error.status === 403) onForbidden?.();
      }
    };
    const visibility = () => {
      abort();
      if (document.visibilityState !== 'hidden') void load();
    };
    document.addEventListener('visibilitychange', visibility);
    void load();
    return () => {
      alive = false;
      abort();
      document.removeEventListener('visibilitychange', visibility);
    };
  }, [runId, onForbidden, revision, enabled]);
  return {
    ...(state.key === runId
      ? state
      : { data: undefined, error: undefined, loading: true }),
    reload,
    acceptCancelled
  };
}
