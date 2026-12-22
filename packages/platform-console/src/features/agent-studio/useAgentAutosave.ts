import { useCallback, useEffect, useRef, useState } from 'react';

import type { AgentStudioSaveState } from '../../entities/agent-studio/types';
import { ApiError } from '../../shared/api/httpClient';

type Options<T> = {
  value?: T;
  enabled: boolean;
  delay?: number;
  equals: (left: T, right: T) => boolean;
  canSave?: (value: T) => boolean;
  save: (value: T, mutationId: string) => Promise<void>;
};

export function useAgentAutosave<T>({ value, enabled, delay = 600, equals, canSave, save }: Options<T>) {
  const [state, setState] = useState<AgentStudioSaveState>('idle');
  const [error, setError] = useState<string>();
  const saved = useRef<T>();
  const current = useRef<T>();
  const pending = useRef<{ value: T; mutationId: string }>();
  const conflictStopped = useRef(false);
  const lastFailure = useRef<unknown>();
  const generation = useRef(0);
  const queue = useRef<Promise<void>>(Promise.resolve());

  current.current = value;

  const commit = useCallback((requireSaved = false) => {
    const stop = (failure: unknown) => { if (requireSaved) throw failure; };
    const requestedGeneration = generation.current;
    const task = queue.current.then(async () => {
      if (requestedGeneration !== generation.current) return stop(new Error('草稿已切换，请重新操作'));
      if (conflictStopped.current) return stop(lastFailure.current ?? new Error('草稿版本冲突，请重新加载'));
      while (requestedGeneration === generation.current) {
        const latest = current.current;
        if (!enabled || latest === undefined) return stop(new Error('草稿尚未就绪，无法保存'));
        if (!pending.current && saved.current !== undefined && equals(saved.current, latest)) return;
        if (canSave && !canSave(latest)) return stop(new Error('草稿校验失败，请检查当前输入'));
        const attempt = pending.current ?? { value: latest, mutationId: createMutationId() };
        pending.current = attempt;
        setState('saving');
        setError(undefined);
        try {
          await save(attempt.value, attempt.mutationId);
          if (requestedGeneration !== generation.current) return stop(new Error('草稿已切换，请重新操作'));
          lastFailure.current = undefined;
          saved.current = attempt.value;
          pending.current = undefined;
          if (equals(attempt.value, current.current as T)) {
            setState('saved');
            return;
          }
          setState('dirty');
        } catch (caught) {
          if (requestedGeneration !== generation.current) return stop(caught);
          lastFailure.current = caught;
          const conflict = caught instanceof ApiError && caught.code === 'AGENT_DRAFT_VERSION_CONFLICT';
          // Only a definitive rejection frees the old payload. Timeouts may have committed.
          if (caught instanceof ApiError && (caught.status === 400 || caught.status === 422)) pending.current = undefined;
          conflictStopped.current = conflict;
          setState(conflict ? 'conflict' : 'failed');
          setError(caught instanceof Error ? caught.message : '草稿保存失败');
          return stop(caught);
        }
      }
    });
    queue.current = task.catch(() => undefined);
    return task;
  }, [enabled, equals, canSave, save]);

  useEffect(() => {
    if (!enabled || value === undefined) return;
    if (saved.current === undefined) {
      saved.current = value;
      setState('idle');
      return;
    }
    if (conflictStopped.current) return;
    if (equals(saved.current, value)) {
      if (!pending.current) {
        setError(undefined);
        setState(currentState => currentState === 'dirty' || currentState === 'failed' ? 'saved' : currentState);
      }
      return;
    }
    if (!pending.current) setError(undefined);
    setState(previous => previous === 'saving' ? previous : 'dirty');
    if (canSave && !canSave(value)) return;
    const timer = window.setTimeout(() => void commit(), delay);
    return () => window.clearTimeout(timer);
  }, [commit, delay, enabled, equals, canSave, value]);

  const reset = useCallback((next?: T) => {
    generation.current += 1;
    saved.current = next;
    current.current = next;
    pending.current = undefined;
    conflictStopped.current = false;
    lastFailure.current = undefined;
    setError(undefined);
    setState('idle');
  }, []);

  const saveNow = useCallback(() => commit(true), [commit]);
  return { state, error, saveNow, retry: commit, reset };
}

function createMutationId() {
  return `agent-studio-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}
