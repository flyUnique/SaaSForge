import type { WorkflowDesignerNodeTestRequest, WorkflowDesignerTestMode } from '../../entities/workflow/designerAnalysisTypes';
import type { WorkflowDesignerDocument, WorkflowDesignerSelection } from './workflowDesignerModel';
import { jsonSubmissionError, parseJsonForSubmission } from '../../shared/utils/jsonSource';
import { toTemplateDraft } from './workflowGraphMapper';

export function parseWorkflowSampleInput(text: string): { value: Record<string, unknown>; error?: never } | { value?: never; error: string } {
  const invalid = '样例输入必须是有效的 JSON 对象，例如 {"value": 1}';
  try {
    const value = parseJsonForSubmission(text);
    if (value !== null && typeof value === 'object' && !Array.isArray(value)) return { value: value as Record<string, unknown> };
  } catch (error) {
    return { error: jsonSubmissionError(error, invalid) };
  }
  return { error: invalid };
}

export function workflowSampleFingerprint(value: unknown): string {
  return JSON.stringify(canonicalValue(value));
}

function canonicalValue(value: unknown): unknown {
  if (Array.isArray(value)) return value.map(canonicalValue);
  if (value !== null && typeof value === 'object') return Object.fromEntries(Object.entries(value)
    .sort(([left], [right]) => left.localeCompare(right)).map(([key, child]) => [key, canonicalValue(child)]));
  return value;
}

export function workflowSampleRequest(document: WorkflowDesignerDocument, selection: WorkflowDesignerSelection,
  mode: WorkflowDesignerTestMode, sampleInput: Record<string, unknown>): WorkflowDesignerNodeTestRequest {
  return structuredClone({
    flowCode: document.flowCode, version: document.version, draft: toTemplateDraft(document), mode, sampleInput,
    ...(selection.type === 'node' ? { nodeKey: selection.nodeKey } : {}),
    ...(selection.type === 'edge' ? { edgeKey: selection.edgeKey } : {})
  });
}

export function workflowSampleIdempotencyKey(): string {
  return `workflow-sample-${globalThis.crypto?.randomUUID?.() ?? `${Date.now()}-${Math.random().toString(36).slice(2)}`}`;
}
