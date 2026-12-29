import { useCallback, useEffect, useRef, useState } from 'react';

import type { WorkflowRunNodeDetail, WorkflowRunRuntime, WorkflowTemplateDetail } from '../../entities/workflow/types';
import { getWorkflowRunEvents, getWorkflowRunNodeDetail, getWorkflowRunSummary, getWorkflowRunTemplate } from '../../shared/api/workflowRunApi';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { mergeWorkflowRunEvents } from './workflowRuntimeSelection';

export type WorkflowEventStatus = 'idle' | 'loading' | 'ready' | 'error';

export function useWorkflowRuntime(runId: string | undefined, eventsVisible: boolean) {
  const [runtime, setRuntime] = useState<WorkflowRunRuntime>();
  const [template, setTemplate] = useState<WorkflowTemplateDetail>();
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(false);
  const [nodeDetail, setNodeDetail] = useState<WorkflowRunNodeDetail>();
  const [detailLoading, setDetailLoading] = useState(false);
  const [detailError, setDetailError] = useState(false);
  const [eventStatus, setEventStatus] = useState<WorkflowEventStatus>('idle');
  const [hasMoreEvents, setHasMoreEvents] = useState(false);
  const cursorRef = useRef(0);
  const loadingRef = useRef(false);
  const eventsLoadingRef = useRef(false);
  const templateRef = useRef<WorkflowTemplateDetail>();
  const generationRef = useRef(0);
  const detailRequestRef = useRef(0);

  const requests = useRequestEpoch();
  const loadRuntime = useCallback(async (source: 'refresh' | 'after-action' = 'refresh') => {
    // A poll started before a successful decision or submission can only show the old state.
    if (!runId || (loadingRef.current && source === 'refresh')) return;
    const current = requests.begin('summary');
    loadingRef.current = true;
    setLoading(true);
    try {
      const next = await getWorkflowRunSummary(runId);
      if (!current()) return;
      if (next.run.runId !== runId) {
        setError(true);
        return;
      }
      const nextTemplate = templateRef.current ?? await getWorkflowRunTemplate(runId);
      if (!current()) return;
      templateRef.current = nextTemplate;
      setTemplate(nextTemplate);
      setRuntime(current => ({ ...next, events: current?.events ?? next.events }));
      setError(false);
    } catch {
      if (current()) setError(true);
    } finally {
      if (current()) { loadingRef.current = false; setLoading(false); }
    }
  }, [requests, runId]);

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
      setRuntime(current => current ? { ...current, events: mergeWorkflowRunEvents(current.events, page.events) } : current);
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
    setDetailLoading(false);
    setDetailError(false);
    setLoading(false);
    setError(false);
    setHasMoreEvents(false);
    setEventStatus('idle');
    void loadRuntime();
    return () => { generationRef.current += 1; requests.invalidate('summary'); };
  }, [loadRuntime, requests]);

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
    setDetailLoading(Boolean(runId && nodeRunId));
    setDetailError(false);
    setNodeDetail(current => current?.nodeRun.nodeRunId === nodeRunId ? current : undefined);
    if (!runId || !nodeRunId) return;
    const generation = generationRef.current;
    const current = () => generation === generationRef.current && request === detailRequestRef.current;
    try {
      const detail = await getWorkflowRunNodeDetail(runId, nodeRunId);
      if (!current()) return;
      if (detail.nodeRun.runId !== runId || detail.nodeRun.nodeRunId !== nodeRunId) {
        setDetailError(true);
        return;
      }
      setNodeDetail(detail);
    } catch {
      if (current()) setDetailError(true);
    } finally {
      if (current()) setDetailLoading(false);
    }
  }, [runId]);

  return { runtime, template, loading, error, loadRuntime, nodeDetail, detailLoading, detailError, loadNodeDetail, loadEvents, eventStatus, hasMoreEvents };
}
