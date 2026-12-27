import { useCallback, useEffect, useRef, useState } from 'react';

import type { WorkflowRunNodeDetail, WorkflowRunRuntime, WorkflowTemplateDetail } from '../../entities/workflow/types';
import { getWorkflowRunEvents, getWorkflowRunNodeDetail, getWorkflowRunSummary, getWorkflowRunTemplate } from '../../shared/api/workflowRunApi';

export type WorkflowEventStatus = 'idle' | 'loading' | 'ready' | 'error';

export function useWorkflowRuntime(runId: string | undefined, eventsVisible: boolean) {
  const [runtime, setRuntime] = useState<WorkflowRunRuntime>();
  const [template, setTemplate] = useState<WorkflowTemplateDetail>();
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(false);
  const [nodeDetail, setNodeDetail] = useState<WorkflowRunNodeDetail>();
  const [detailError, setDetailError] = useState(false);
  const [eventStatus, setEventStatus] = useState<WorkflowEventStatus>('idle');
  const [hasMoreEvents, setHasMoreEvents] = useState(false);
  const cursorRef = useRef(0);
  const loadingRef = useRef(false);
  const eventsLoadingRef = useRef(false);
  const templateRef = useRef<WorkflowTemplateDetail>();
  const generationRef = useRef(0);
  const detailRequestRef = useRef(0);

  const loadRuntime = useCallback(async () => {
    if (!runId || loadingRef.current) return;
    const generation = generationRef.current;
    loadingRef.current = true;
    setLoading(true);
    try {
      const next = await getWorkflowRunSummary(runId);
      if (generation !== generationRef.current) return;
      if (next.run.runId !== runId) {
        setError(true);
        return;
      }
      const nextTemplate = templateRef.current ?? await getWorkflowRunTemplate(runId);
      if (generation !== generationRef.current) return;
      templateRef.current = nextTemplate;
      setTemplate(nextTemplate);
      setRuntime(current => ({ ...next, events: current?.events ?? next.events }));
      setError(false);
    } catch {
      if (generation === generationRef.current) setError(true);
    } finally {
      if (generation === generationRef.current) { loadingRef.current = false; setLoading(false); }
    }
  }, [runId]);

  const loadedRunId = runtime?.run.runId;
  const loadEvents = useCallback(async () => {
    if (!runId || runId !== loadedRunId || eventsLoadingRef.current) return;
    const generation = generationRef.current;
    eventsLoadingRef.current = true;
    setEventStatus('loading');
    try {
      const page = await getWorkflowRunEvents(runId, cursorRef.current, 50);
      if (generation !== generationRef.current) return;
      cursorRef.current = page.nextSequence;
      setRuntime(current => current ? { ...current, events: [...new Map([...current.events, ...page.events].map(event => [event.sequence, event])).values()].sort((a, b) => a.sequence - b.sequence) } : current);
      setHasMoreEvents(page.hasMore);
      setEventStatus('ready');
    } catch {
      if (generation === generationRef.current) setEventStatus('error');
    } finally {
      if (generation === generationRef.current) eventsLoadingRef.current = false;
    }
  }, [loadedRunId, runId]);

  useEffect(() => {
    generationRef.current += 1;
    loadingRef.current = false;
    eventsLoadingRef.current = false;
    templateRef.current = undefined;
    cursorRef.current = 0;
    setRuntime(undefined);
    setTemplate(undefined);
    setNodeDetail(undefined);
    setDetailError(false);
    setLoading(false);
    setError(false);
    setHasMoreEvents(false);
    setEventStatus('idle');
    void loadRuntime();
    return () => { generationRef.current += 1; };
  }, [loadRuntime]);

  // Start the first page only after its owner has loaded. Polling never advances the event cursor.
  useEffect(() => {
    if (eventsVisible && eventStatus === 'idle') void loadEvents();
  }, [eventStatus, eventsVisible, loadEvents]);

  useEffect(() => {
    if (runtime?.run.status !== 'ACTIVE') return;
    const refresh = () => {
      if (document.visibilityState === 'visible') void loadRuntime();
    };
    const timer = window.setInterval(refresh, 15_000);
    document.addEventListener('visibilitychange', refresh);
    return () => { window.clearInterval(timer); document.removeEventListener('visibilitychange', refresh); };
  }, [loadRuntime, runtime?.run.status]);

  const loadNodeDetail = useCallback(async (nodeRunId?: string) => {
    const request = ++detailRequestRef.current;
    setDetailError(false);
    setNodeDetail(current => current?.nodeRun.nodeRunId === nodeRunId ? current : undefined);
    if (!runId || !nodeRunId) return;
    const generation = generationRef.current;
    try {
      const detail = await getWorkflowRunNodeDetail(runId, nodeRunId);
      if (generation !== generationRef.current || request !== detailRequestRef.current) return;
      if (detail.nodeRun.runId !== runId || detail.nodeRun.nodeRunId !== nodeRunId) {
        setDetailError(true);
        return;
      }
      setNodeDetail(detail);
    } catch {
      if (generation === generationRef.current && request === detailRequestRef.current) setDetailError(true);
    }
  }, [runId]);

  return { runtime, template, loading, error, loadRuntime, nodeDetail, detailError, loadNodeDetail, loadEvents, eventStatus, hasMoreEvents };
}
