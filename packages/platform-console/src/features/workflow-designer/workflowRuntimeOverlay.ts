import type {
  WorkflowNodeAttempt,
  WorkflowNodeRun,
  WorkflowNodeRunStatus,
  WorkflowRunRuntime
} from '../../entities/workflow/types';

export type WorkflowRuntimeOverlayModel = {
  activeNodeKeys: string[];
  waitingNodeKeys: string[];
  warningNodeKeys: string[];
  failedNodeKeys: string[];
  completedNodeKeys: string[];
  nodeRunCounts: Record<string, number>;
  nodeRunsByNodeKey: Record<string, WorkflowNodeRun[]>;
  attemptsByNodeRunId: Record<string, WorkflowNodeAttempt[]>;
};

const completedStatuses = new Set<WorkflowNodeRunStatus>(['SUCCEEDED']);
const activeStatuses = new Set<WorkflowNodeRunStatus>(['READY', 'RUNNING']);
const waitingStatuses = new Set<WorkflowNodeRunStatus>(['WAITING_SIGNAL', 'WAITING_TIMER', 'WAITING_APPROVAL']);
const warningStatuses = new Set<WorkflowNodeRunStatus>(['RETRY_SCHEDULED', 'HANDLED_FAILURE']);
const failedStatuses = new Set<WorkflowNodeRunStatus>(['FAILED', 'RECONCILIATION_REQUIRED']);

export function buildWorkflowRuntimeOverlay(runtime: WorkflowRunRuntime): WorkflowRuntimeOverlayModel {
  const overlay: WorkflowRuntimeOverlayModel = {
    activeNodeKeys: [],
    waitingNodeKeys: [],
    warningNodeKeys: [],
    failedNodeKeys: [],
    completedNodeKeys: [],
    nodeRunCounts: {},
    nodeRunsByNodeKey: {},
    attemptsByNodeRunId: {}
  };

  for (const nodeRun of runtime.nodeRuns) {
    overlay.nodeRunCounts[nodeRun.nodeKey] = (overlay.nodeRunCounts[nodeRun.nodeKey] ?? 0) + 1;
    overlay.nodeRunsByNodeKey[nodeRun.nodeKey] = [
      ...(overlay.nodeRunsByNodeKey[nodeRun.nodeKey] ?? []),
      nodeRun
    ];
    pushStatusBucket(overlay, nodeRun);
  }

  for (const attempt of runtime.attempts) {
    overlay.attemptsByNodeRunId[attempt.nodeRunId] = [
      ...(overlay.attemptsByNodeRunId[attempt.nodeRunId] ?? []),
      attempt
    ];
  }

  return overlay;
}

function pushStatusBucket(overlay: WorkflowRuntimeOverlayModel, nodeRun: WorkflowNodeRun) {
  if (completedStatuses.has(nodeRun.status)) {
    pushUnique(overlay.completedNodeKeys, nodeRun.nodeKey);
    return;
  }
  if (activeStatuses.has(nodeRun.status)) {
    pushUnique(overlay.activeNodeKeys, nodeRun.nodeKey);
    return;
  }
  if (waitingStatuses.has(nodeRun.status)) {
    pushUnique(overlay.waitingNodeKeys, nodeRun.nodeKey);
    return;
  }
  if (warningStatuses.has(nodeRun.status)) {
    pushUnique(overlay.warningNodeKeys, nodeRun.nodeKey);
    return;
  }
  if (failedStatuses.has(nodeRun.status)) {
    pushUnique(overlay.failedNodeKeys, nodeRun.nodeKey);
  }
}

function pushUnique(values: string[], value: string) {
  if (!values.includes(value)) {
    values.push(value);
  }
}
