import { useCallback, useEffect, useRef, useState } from 'react';

import { canPersistAgentDraft } from '../../entities/agent-studio/validation';
import { sameAgentStudioDraft } from '../../entities/agent-studio/draftDiff';
import type { AgentStudioDraft, AgentStudioDraftContent, AgentStudioShell } from '../../entities/agent-studio/types';
import { getAgentStudio, getAgentStudioDraft, saveAgentStudioDraft } from '../../shared/api/agentApi';
import { useAgentAutosave } from './useAgentAutosave';

export function useAgentDraft(definitionId?: string) {
  const [shell, setShell] = useState<AgentStudioShell>();
  const [draft, setDraft] = useState<AgentStudioDraft>();
  const [content, setContent] = useState<AgentStudioDraftContent>();
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState<string>();
  const version = useRef('0');
  const generation = useRef(0);

  const save = useCallback(async (next: AgentStudioDraftContent, mutationId: string) => {
    if (!definitionId) return;
    const saved = await saveAgentStudioDraft(definitionId, {
      expectedVersionNo: version.current,
      mutationId,
      content: next
    });
    version.current = saved.versionNo;
    setDraft(saved);
    setContent((current) => current && sameAgentStudioDraft(current, next) ? saved.content : current);
  }, [definitionId]);

  const autosave = useAgentAutosave({
    value: content,
    enabled: Boolean(definitionId && draft),
    equals: sameAgentStudioDraft,
    canSave: canPersistAgentDraft,
    save
  });

  useEffect(() => {
    if (!definitionId) return;
    const request = ++generation.current;
    const controller = new AbortController();
    setLoading(true);
    setLoadError(undefined);
    setShell(undefined);
    setDraft(undefined);
    setContent(undefined);
    autosave.reset();
    void Promise.all([
      getAgentStudio(definitionId, controller.signal),
      getAgentStudioDraft(definitionId, controller.signal)
    ])
      .then(([result, loadedDraft]) => {
        if (request !== generation.current) return;
        version.current = loadedDraft.versionNo;
        setShell(result);
        setDraft(loadedDraft);
        setContent(loadedDraft.content);
        autosave.reset(loadedDraft.content);
      })
      .catch((caught) => {
        if (controller.signal.aborted || request !== generation.current) return;
        setLoadError(caught instanceof Error ? caught.message : 'Agent Studio 加载失败');
      })
      .finally(() => {
        if (request === generation.current) setLoading(false);
      });
    return () => controller.abort();
    // reset is stable; depending on the full autosave object would restart the request after each state change.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [definitionId, autosave.reset]);

  const updateContent = useCallback((update: (previous: AgentStudioDraftContent) => AgentStudioDraftContent) => {
    setContent((previous) => previous ? update(previous) : previous);
  }, []);

  const replaceDraft = useCallback((next: AgentStudioDraft) => {
    version.current = next.versionNo;
    setDraft(next);
    setContent(next.content);
    autosave.reset(next.content);
  }, [autosave]);

  return {
    shell,
    draft,
    content,
    loading,
    loadError,
    saveState: autosave.state,
    saveError: autosave.error,
    saveNow: autosave.saveNow,
    retrySave: autosave.retry,
    currentVersion: () => version.current,
    updateContent,
    replaceDraft
  };
}
