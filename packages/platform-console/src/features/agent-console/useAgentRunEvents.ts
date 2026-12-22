import { useEffect, useRef, useState } from 'react';
import type { AgentRunEvent } from '../../entities/agent/types';
import { listAgentRunEvents, streamAgentRunEvents } from '../../shared/api/agentApi';
import { stopAgentRunReads } from './useAgentRunPolling';

function bySequence(left: AgentRunEvent, right: AgentRunEvent) {
  return left.sequence.length - right.sequence.length || left.sequence.localeCompare(right.sequence);
}

const labels = { loading: '正在读取', connected: 'SSE 已连接', polling: '增量刷新', stopped: '已停止', complete: '已结束' };

/** The event cursor belongs to the selected run. Supplementary reads never block this stream. */
export function useAgentRunEvents(runId: string | undefined, active: boolean) {
  const [events, setEvents] = useState<AgentRunEvent[]>([]);
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);
  const [more, setMore] = useState(false);
  const [mode, setMode] = useState<keyof typeof labels>('loading');
  const last = useRef<AgentRunEvent>();
  const next = useRef<string>();
  const load = useRef<() => void>();

  useEffect(() => {
    setEvents([]);
    setError(undefined);
    last.current = undefined;
    next.current = undefined;
    setMore(false);
  }, [runId]);

  useEffect(() => {
    if (!runId) return;
    const id = runId;
    const controller = new AbortController();
    const { signal } = controller;
    let timer: ReturnType<typeof setTimeout> | undefined;
    let reading = false;
    let fallback = false;
    let connected = false;
    let stopped = false;

    function merge(items: AgentRunEvent[]) {
      if (signal.aborted || !items.length) return;
      for (const item of items) {
        if (!last.current || bySequence(last.current, item) < 0) last.current = item;
      }
      setEvents(current => {
        const merged = new Map(current.map(item => [item.eventId, item]));
        items.forEach(item => merged.set(item.eventId, item));
        return [...merged.values()].sort(bySequence);
      });
    }

    function failure(caught: unknown) {
      setError(caught instanceof Error ? caught.message : '运行事件读取失败');
      if (stopAgentRunReads(caught)) {
        stopped = true;
        setMode('stopped');
        controller.abort();
        setBusy(false);
        setEvents([]);
        setMore(false);
        last.current = undefined;
        next.current = undefined;
      }
    }

    async function connect() {
      if (signal.aborted || connected) return;
      connected = true;
      setMode('loading');
      try {
        await streamAgentRunEvents(id, item => merge([item]), {
          signal, lastEventId: last.current?.sequence,
          onOpen: () => { if (!signal.aborted) setMode('connected'); }
        });
        if (!signal.aborted) {
          setMode('loading');
          timer = setTimeout(() => void connect(), 1200);
        }
      } catch (caught) {
        if (signal.aborted) return;
        failure(caught);
        if (stopped) return;
        fallback = true;
        setMode('polling');
        void read();
      } finally {
        connected = false;
      }
    }

    async function read() {
      if (signal.aborted || reading) return;
      if (timer) clearTimeout(timer);
      reading = true;
      setBusy(true);
      try {
        const page = await listAgentRunEvents(id, { afterSequence: next.current ?? last.current?.sequence, limit: 50 }, signal);
        if (signal.aborted) return;
        merge(page.items);
        next.current = page.nextAfterSequence;
        setMore(!!page.nextAfterSequence);
        setError(undefined);
        if (!active) setMode('complete');
        else if (!fallback && !connected) void connect();
      } catch (caught) {
        if (signal.aborted) return;
        failure(caught);
        if (!stopped && active && !connected) {
          fallback = true;
          setMode('polling');
        }
      } finally {
        reading = false;
        if (!signal.aborted) {
          setBusy(false);
          if (active && fallback) timer = setTimeout(() => void read(), 5000);
        }
      }
    }

    load.current = () => void read();
    setMode('loading');
    void read();
    return () => {
      controller.abort();
      if (timer) clearTimeout(timer);
      load.current = undefined;
    };
  }, [runId, active]);

  return {
    events, error, busy, more, mode, label: labels[mode],
    loadMore: () => load.current?.()
  };
}
