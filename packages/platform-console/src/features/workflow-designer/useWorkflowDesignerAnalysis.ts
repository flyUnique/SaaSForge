import { useEffect, useMemo, useState } from 'react';
import type { WorkflowDesignerAnalysis } from '../../entities/workflow/designerAnalysisTypes';
import { analyzeWorkflowDesigner } from '../../shared/api/workflowDesignerAnalysisApi';
import type { WorkflowDesignerDocument } from './workflowDesignerModel';
import { toTemplateDraft } from './workflowGraphMapper';

export function useWorkflowDesignerAnalysis(
  document: WorkflowDesignerDocument | undefined,
  metadataScope: string | undefined,
  enabled: boolean,
  delay = 350
) {
  const requestText = useMemo(() => {
    if (!document || document.flowMode !== 'GRAPH') return undefined;
    const draft = toTemplateDraft(document);
    return JSON.stringify({
      flowCode: document.flowCode,
      version: document.version,
      draft: { ...draft, graphDefinition: { ...draft.graphDefinition, designerPayload: {} } }
    });
  }, [document]);
  const contractKey = useMemo(() => {
    if (!requestText) return undefined;
    const request = JSON.parse(requestText);
    for (const node of request.draft.nodes) {
      delete node.config.arguments;
      delete node.config.argumentRefs;
    }
    return JSON.stringify(request);
  }, [requestText]);
  const [revision, setRevision] = useState(0);
  const [state, setState] = useState<{
    requestText?: string;
    contractKey?: string;
    metadataScope?: string;
    data?: WorkflowDesignerAnalysis;
    error?: string;
    loading: boolean;
  }>({ loading: false });
  useEffect(() => {
    if (!enabled || !requestText || !metadataScope) {
      setState({ loading: false });
      return;
    }
    let cancelled = false;
    const timer = window.setTimeout(() => {
      setState((old) => ({ ...old, loading: true, error: undefined }));
      void analyzeWorkflowDesigner(JSON.parse(requestText))
        .then((data) => {
          if (!cancelled) setState({ requestText, contractKey, metadataScope, data, loading: false });
        })
        .catch(() => {
          if (!cancelled)
            setState((old) => ({
              requestText,
              contractKey,
              metadataScope,
              data: old.metadataScope === metadataScope && old.contractKey === contractKey ? old.data : undefined,
              error: '字段契约检查失败，已有配置已保留。请重试。',
              loading: false
            }));
        });
    }, delay);
    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [requestText, contractKey, metadataScope, enabled, revision, delay]);
  const sameScope = enabled && Boolean(metadataScope) && state.metadataScope === metadataScope;
  return {
    analysis:
      sameScope && !state.loading && !state.error && state.requestText === requestText
        ? state.data
        : undefined,
    // Parameter edits do not alter the registered capability schema or reachable inputs.
    contracts: sameScope && state.contractKey === contractKey ? state.data : undefined,
    error: sameScope && state.requestText === requestText ? state.error : undefined,
    loading:
      enabled &&
      Boolean(requestText && metadataScope) &&
      (state.loading || state.requestText !== requestText || !sameScope),
    retry: () => setRevision((value) => value + 1)
  };
}
