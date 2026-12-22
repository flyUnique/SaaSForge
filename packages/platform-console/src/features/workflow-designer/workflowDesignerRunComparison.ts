import type { WorkflowTemplateDetail } from '../../entities/workflow/types';
import type { WorkflowDesignerDocument } from './workflowDesignerModel';
import { fromTemplateDetail, toTemplateDraft } from './workflowGraphMapper';

export type WorkflowDesignerRunComparison = 'MATCH' | 'FLOW_MISMATCH' | 'VERSION_MISMATCH' | 'CONTENT_MISMATCH';

export function compareWorkflowRunTemplate(
  document: WorkflowDesignerDocument,
  template: WorkflowTemplateDetail
): WorkflowDesignerRunComparison {
  if (document.flowCode !== template.flowCode || document.flowMode !== template.flowMode) return 'FLOW_MISMATCH';
  if (document.version !== template.version) return 'VERSION_MISMATCH';
  return definitionFingerprint(document) === definitionFingerprint(fromTemplateDetail(template)) ? 'MATCH' : 'CONTENT_MISMATCH';
}

function definitionFingerprint(document: WorkflowDesignerDocument): string {
  // Compare both sides through the existing mapper so defaults and persisted ports agree.
  // designerPayload contains presentation metadata only; node positions and sizes are written there.
  const draft = toTemplateDraft(document);
  return JSON.stringify(canonicalValue({
    flowName: draft.flowName, flowMode: draft.flowMode, nodes: draft.nodes,
    graphDefinition: { edges: draft.graphDefinition.edges, limits: draft.graphDefinition.limits }
  }));
}

function canonicalValue(value: unknown): unknown {
  if (Array.isArray(value)) return value.map(canonicalValue);
  if (value !== null && typeof value === 'object') {
    return Object.fromEntries(Object.entries(value).sort(([left], [right]) => left.localeCompare(right))
      .map(([key, child]) => [key, canonicalValue(child)]));
  }
  return value;
}

export function formatWorkflowAttemptDuration(startedAt?: string, completedAt?: string): string {
  if (!startedAt || !completedAt) return completedAt ? '未记录开始时间' : '尚未结束';
  const duration = Date.parse(completedAt) - Date.parse(startedAt);
  if (!Number.isFinite(duration) || duration < 0) return '未记录有效耗时';
  if (duration < 1000) return `${duration} 毫秒`;
  return `${Number((duration / 1000).toFixed(3))} 秒`;
}
