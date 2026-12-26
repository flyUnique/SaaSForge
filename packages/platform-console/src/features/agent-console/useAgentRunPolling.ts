import { useCallback, useEffect, useRef, useState } from 'react';
import type { AgentRunDetail, AgentRunStatus } from '../../entities/agent/types';
import { getAgentRun } from '../../shared/api/agentApi';
import { ApiError, StaleAuthSessionError } from '../../shared/api/httpClient';

export function stopAgentRunReads(error: unknown) {
  return error instanceof StaleAuthSessionError || (error instanceof ApiError &&
    (error.kind === 'auth' || error.kind === 'permission' || [400, 404, 410, 422].includes(error.status ?? 0)));
}

export function isAgentRunActive(status: AgentRunStatus) {
  return status === 'QUEUED' || status === 'RUNNING' || status === 'WAITING_APPROVAL' || status === 'CANCEL_REQUESTED';
}

export type RunStatusObserver = (runId: string, status: AgentRunStatus) => void;

/** Forward transitions from either drawer without reloading on every poll or parent render. */
export function useObservedRun(
  run: { runId: string; status: AgentRunStatus } | undefined,
  onStatus?: RunStatusObserver
) {
  const last = useRef<{ runId: string; status: AgentRunStatus }>();
  const runId = run?.runId;
  const status = run?.status;
  useEffect(() => {
    if (!runId || !status || !onStatus) {
      last.current = undefined;
      return;
    }
    if (last.current?.runId === runId && last.current.status === status) return;
    last.current = { runId, status };
    onStatus(runId, status);
  }, [onStatus, runId, status]);
}

/** Poll only an open selection; ignore responses from closed or replaced selections. */
export function useAgentRunPolling(open: boolean, runId?: string) {
  const [detail, setDetail] = useState<AgentRunDetail>();
  const [error, setError] = useState<string>();
  const [loading, setLoading] = useState(false);
  const [revision, setRevision] = useState(0);
  const refresh = useCallback(() => setRevision((value) => value + 1), []);
  useEffect(() => {
    let timer: ReturnType<typeof setTimeout> | undefined;
    setDetail(undefined);
    setError(undefined);
    setLoading(open && !!runId);
    if (!open || !runId) return;
    const selectedRunId = runId;
    const controller = new AbortController();
    const { signal } = controller;
    async function poll() {
      try {
        const result = await getAgentRun(selectedRunId, signal);
        if (signal.aborted) return;
        setDetail(result);
        setError(undefined);
        if (isAgentRunActive(result.run.status)) timer = setTimeout(() => void poll(), 2000);
      } catch (caught) {
        if (signal.aborted) return;
        setError(caught instanceof Error ? caught.message : '运行状态读取失败');
        if (stopAgentRunReads(caught)) {
          setDetail(undefined);
          return;
        }
        timer = setTimeout(() => void poll(), 10000);
      } finally {
        if (!signal.aborted) setLoading(false);
      }
    }
    void poll();
    return () => {
      controller.abort();
      if (timer) clearTimeout(timer);
    };
  }, [open, runId, revision]);
  return { detail, error, loading, refresh };
}
