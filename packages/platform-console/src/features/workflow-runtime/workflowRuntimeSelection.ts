import type { WorkflowNodeRun, WorkflowRunEvent } from '../../entities/workflow/types';

export function mergeWorkflowRunEvents(current: WorkflowRunEvent[], incoming: WorkflowRunEvent[]) {
  const bySequence = new Map([...current, ...incoming].map(event => [event.sequence, event]));
  return [...bySequence.values()].sort((left, right) => left.sequence - right.sequence);
}

const closedStatuses = new Set(['SUCCEEDED', 'SKIPPED', 'CANCELLED', 'HANDLED_FAILURE']);

export function selectWorkflowNodeRun(runs: WorkflowNodeRun[], nodeKey?: string, explicitNodeRunId?: string) {
  const candidates = runs.filter(node => node.nodeKey === nodeKey);
  const explicit = explicitNodeRunId ? candidates.find(node => node.nodeRunId === explicitNodeRunId) : undefined;
  if (explicit) return explicit;
  return candidates.sort((left, right) => Number(closedStatuses.has(left.status)) - Number(closedStatuses.has(right.status))
    || Date.parse(right.createdAt) - Date.parse(left.createdAt) || right.iterationNo - left.iterationNo)[0];
}
