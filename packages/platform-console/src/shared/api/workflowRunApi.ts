import { internalId as validateInternalId } from './strictValues';
import { longNumber, versionString } from './strictValues';
import type {
  WorkflowApprovalDecision,
  WorkflowApprovalPolicyMode,
  WorkflowApprovalTask,
  WorkflowApprovalTaskStatus,
  WorkflowBranchSnapshot,
  WorkflowFlowMode,
  WorkflowInstanceStatus,
  WorkflowJoinSnapshot,
  WorkflowNodeAttempt,
  WorkflowNodeAttemptStatus,
  WorkflowNodeRun,
  WorkflowNodeRunStatus,
  WorkflowNodeType,
  WorkflowRun,
  WorkflowRunEvent,
  WorkflowRunRuntime,
  WorkflowRunForm,
  WorkflowRunNodeDetail,
  WorkflowRunEventPage,
  WorkflowTemplateDetail,
  WorkflowRunRuntimeSummary,
  WorkflowSignalSubscription,
  WorkflowToken
} from '../../entities/workflow/types';
import { requestJson } from './httpClient';
import { setOptionalTextParam } from './queryParams';
import { parseWorkflowTemplateDetail } from './workflowTemplateApi';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import type { PageQuery, PageResult } from './pageTypes';
import {
  workflowRunArray,
  workflowRunBoolean,
  workflowRunCountMap,
  workflowRunEnum,
  workflowRunId,
  workflowRunNonNegativeInteger,
  workflowRunObject,
  workflowRunOptionalId,
  workflowRunOptionalPositiveInteger,
  workflowRunOptionalText,
  workflowRunPositiveInteger,
  workflowRunRecord,
  workflowRunText
} from './workflowApiParsing';

const flowModes: WorkflowFlowMode[] = ['GRAPH'];
const runStatuses: WorkflowInstanceStatus[] = ['ACTIVE', 'COMPLETED', 'CANCELLED'];
const nodeTypes: WorkflowNodeType[] = [
  'START',
  'END',
  'FORM',
  'CONDITION',
  'FORK',
  'JOIN',
  'LOOP',
  'WAIT',
  'APPROVAL',
  'TOOL',
  'AGENT',
  'SANDBOX',
  'HTTP',
  'SUB_WORKFLOW'
];
const nodeRunStatuses: WorkflowNodeRunStatus[] = [
  'BLOCKED',
  'READY',
  'RUNNING',
  'SKIPPED',
  'SUCCEEDED',
  'WAITING_SIGNAL',
  'WAITING_APPROVAL',
  'WAITING_TIMER',
  'RETRY_SCHEDULED',
  'HANDLED_FAILURE',
  'FAILED',
  'RECONCILIATION_REQUIRED',
  'CANCELLED'
];
const attemptStatuses: WorkflowNodeAttemptStatus[] = [
  'QUEUED',
  'CLAIMED',
  'RUNNING',
  'SUCCEEDED',
  'WAITING_SIGNAL',
  'WAITING_APPROVAL',
  'WAITING_TIMER',
  'RETRYABLE_FAILED',
  'TERMINAL_FAILED',
  'TIMED_OUT',
  'CANCELLED',
  'UNKNOWN'
];
const approvalTaskStatuses: WorkflowApprovalTaskStatus[] = ['ACTIVE', 'COMPLETED', 'TIMED_OUT', 'CANCELLED'];
const approvalPolicyModes: WorkflowApprovalPolicyMode[] = ['FIRST_DECISION', 'ALL_APPROVE', 'APPROVE_QUORUM'];

export type ListWorkflowRunsQuery = PageQuery & {
  flowCode?: string;
  status?: WorkflowInstanceStatus;
  createdFrom?: string;
  createdTo?: string;
};

export async function listWorkflowRuns(query: ListWorkflowRunsQuery): Promise<PageResult<WorkflowRun>> {
  const params = toPageQuerySearchParams(query);
  setOptionalTextParam(params, 'flowCode', query.flowCode);
  setOptionalTextParam(params, 'status', query.status);
  setOptionalTextParam(params, 'createdFrom', query.createdFrom);
  setOptionalTextParam(params, 'createdTo', query.createdTo);

  return parsePageResult(
    await requestJson<unknown>(`/workflows/runs?${params.toString()}`),
    parseWorkflowRun
  );
}

export async function getWorkflowRun(runId: string): Promise<WorkflowRun> {
  return parseWorkflowRun(await requestJson<unknown>(runPath(runId)));
}

export async function listWorkflowRunNodes(runId: string): Promise<WorkflowNodeRun[]> {
  return workflowRunArray(await requestJson<unknown>(`${runPath(runId)}/nodes`)).map(parseWorkflowNodeRun);
}

export async function getWorkflowRunRuntime(runId: string): Promise<WorkflowRunRuntime> {
  return parseWorkflowRunRuntime(await requestJson<unknown>(`${runPath(runId)}/runtime`));
}

export async function getWorkflowRunSummary(runId: string): Promise<WorkflowRunRuntime> {
  return parseWorkflowRunRuntime(await requestJson<unknown>(`${runPath(runId)}/runtime/summary`));
}

export async function getWorkflowRunTemplate(runId: string): Promise<WorkflowTemplateDetail> {
  return parseWorkflowTemplateDetail(await requestJson<unknown>(`${runPath(runId)}/template`));
}

export async function getWorkflowRunNodeDetail(runId: string, nodeRunId: string): Promise<WorkflowRunNodeDetail> {
  const raw = workflowRunObject(await requestJson<unknown>(`${runPath(runId)}/runtime/nodes/${encodeURIComponent(validateInternalId(nodeRunId))}`));
  return {
    nodeRun: parseWorkflowNodeRun(raw.nodeRun),
    attempts: workflowRunArray(raw.attempts).map(parseWorkflowNodeAttempt),
    tokens: workflowRunArray(raw.tokens).map(parseWorkflowToken),
    approvalTasks: workflowRunArray(raw.approvalTasks).map(parseWorkflowApprovalTask),
    approvalDecisions: workflowRunArray(raw.approvalDecisions).map(parseWorkflowApprovalDecision),
    attemptsTruncated: workflowRunBoolean(raw.attemptsTruncated),
    tokensTruncated: workflowRunBoolean(raw.tokensTruncated),
    approvalDecisionsTruncated: workflowRunBoolean(raw.approvalDecisionsTruncated),
    joinSnapshots: workflowRunArray(raw.joinSnapshots).map(parseWorkflowJoinSnapshot),
    branchSnapshots: workflowRunArray(raw.branchSnapshots).map(parseWorkflowBranchSnapshot)
  };
}

export async function getWorkflowRunEvents(runId: string, afterSequence = 0, limit = 50): Promise<WorkflowRunEventPage> {
  const raw = workflowRunObject(await requestJson<unknown>(`${runPath(runId)}/runtime/events?afterSequence=${afterSequence}&limit=${limit}`));
  return {
    events: workflowRunArray(raw.events).map(parseWorkflowRunEvent),
    nextSequence: longNumber(raw.nextSequence),
    hasMore: workflowRunBoolean(raw.hasMore)
  };
}

export async function getWorkflowRunForm(runId: string, nodeRunId: string): Promise<WorkflowRunForm> {
  return parseWorkflowRunForm(await requestJson<unknown>(`${runPath(runId)}/nodes/${encodeURIComponent(validateInternalId(nodeRunId))}/form`));
}

export async function saveWorkflowRunFormDraft(runId: string, nodeRunId: string, input: {
  data: Record<string, unknown>; clientRevision: string; expectedVersionNo: number;
}): Promise<WorkflowRunForm> {
  workflowRunNonNegativeInteger(input.expectedVersionNo);
  return parseWorkflowRunForm(await requestJson<unknown>(`${runPath(runId)}/nodes/${encodeURIComponent(validateInternalId(nodeRunId))}/draft`, {
    method: 'PUT', body: JSON.stringify(input)
  }));
}

export async function submitWorkflowRunForm(runId: string, nodeRunId: string, input: {
  data: Record<string, unknown>; selectedPorts: string[]; expectedVersionNo: number;
}): Promise<WorkflowRun> {
  workflowRunNonNegativeInteger(input.expectedVersionNo);
  return parseWorkflowRun(await requestJson<unknown>(`${runPath(runId)}/nodes/${encodeURIComponent(validateInternalId(nodeRunId))}/submit`, {
    method: 'POST', body: JSON.stringify(input)
  }));
}

function parseWorkflowRunForm(value: unknown): WorkflowRunForm {
  const raw = workflowRunObject(value);
  return {
    runId: workflowRunId(raw.runId), nodeRunId: workflowRunId(raw.nodeRunId), nodeKey: workflowRunText(raw.nodeKey),
    nodeName: workflowRunText(raw.nodeName), nodeType: workflowRunEnum(raw.nodeType, nodeTypes),
    status: workflowRunEnum(raw.status, nodeRunStatuses), viewCode: workflowRunText(raw.viewCode),
    actionSchema: workflowRunRecord(raw.actionSchema), formConfig: workflowRunRecord(raw.formConfig),
    inputRefs: workflowRunRecord(raw.inputRefs), draftPayload: workflowRunRecord(raw.draftPayload),
    draftClientRevision: workflowRunOptionalText(raw.draftClientRevision), versionNo: workflowRunNonNegativeInteger(raw.versionNo),
    allowedActions: workflowRunArray(raw.allowedActions).map(workflowRunText),
    allowedPorts: workflowRunArray(raw.allowedPorts).map(workflowRunText)
  };
}

export async function listWorkflowRunAttempts(runId: string): Promise<WorkflowNodeAttempt[]> {
  return workflowRunArray(await requestJson<unknown>(`${runPath(runId)}/attempts`)).map(parseWorkflowNodeAttempt);
}

export async function getWorkflowRunAttempt(runId: string, attemptId: string): Promise<WorkflowNodeAttempt> {
  return parseWorkflowNodeAttempt(await requestJson<unknown>(
    `${runPath(runId)}/attempts/${encodeURIComponent(validateInternalId(attemptId))}`
  ));
}

export async function dispatchWorkflowRun(runId: string, idempotencyKey: string): Promise<WorkflowRun> {
  return parseWorkflowRun(await requestJson<unknown>(`${runPath(runId)}/dispatch`, {
    method: 'POST',
    body: JSON.stringify({ idempotencyKey })
  }));
}

export type DecideWorkflowApprovalInput = {
  outputRefs: Record<string, unknown>;
  selectedPorts: string[];
  idempotencyKey: string;
};

export async function decideWorkflowApproval(
  runId: string,
  nodeRunId: string,
  input: DecideWorkflowApprovalInput
): Promise<WorkflowRun> {
  return parseWorkflowRun(await requestJson<unknown>(
    `${runPath(runId)}/nodes/${encodeURIComponent(validateInternalId(nodeRunId))}/approval/decision`,
    {
      method: 'POST',
      body: JSON.stringify(input)
    }
  ));
}

function runPath(runId: string) {
  return `/workflows/runs/${encodeURIComponent(validateInternalId(runId))}`;
}

function parseWorkflowRunRuntime(value: unknown): WorkflowRunRuntime {
  const raw = workflowRunObject(value);
  return {
    nodeRunsTruncated: workflowRunBoolean(raw.nodeRunsTruncated),
    run: parseWorkflowRun(raw.run),
    summary: parseWorkflowRunRuntimeSummary(raw.summary),
    nodeRuns: workflowRunArray(raw.nodeRuns).map(parseWorkflowNodeRun),
    attempts: workflowRunArray(raw.attempts).map(parseWorkflowNodeAttempt),
    tokens: workflowRunArray(raw.tokens).map(parseWorkflowToken),
    signalSubscriptions: workflowRunArray(raw.signalSubscriptions).map(parseWorkflowSignalSubscription),
    approvalTasks: workflowRunArray(raw.approvalTasks).map(parseWorkflowApprovalTask),
    approvalDecisions: workflowRunArray(raw.approvalDecisions).map(parseWorkflowApprovalDecision),
    joinSnapshots: workflowRunArray(raw.joinSnapshots).map(parseWorkflowJoinSnapshot),
    branchSnapshots: workflowRunArray(raw.branchSnapshots).map(parseWorkflowBranchSnapshot),
    events: workflowRunArray(raw.events).map(parseWorkflowRunEvent)
  };
}

function parseWorkflowRun(value: unknown): WorkflowRun {
  const raw = workflowRunObject(value);
  return {
    runId: workflowRunId(raw.runId),
    tenantId: workflowRunId(raw.tenantId),
    sourceAppId: workflowRunId(raw.sourceAppId),
    flowCode: workflowRunText(raw.flowCode),
    flowMode: workflowRunEnum(raw.flowMode, flowModes),
    flowVersion: workflowRunPositiveInteger(raw.flowVersion),
    status: workflowRunEnum(raw.status, runStatuses),
    startedAt: workflowRunOptionalText(raw.startedAt),
    completedAt: workflowRunOptionalText(raw.completedAt),
    cancelledAt: workflowRunOptionalText(raw.cancelledAt),
    createdAt: workflowRunText(raw.createdAt),
    updatedAt: workflowRunText(raw.updatedAt),
    versionNo: longNumber(raw.versionNo)
  };
}

function parseWorkflowNodeRun(value: unknown): WorkflowNodeRun {
  const raw = workflowRunObject(value);
  return {
    deadlineAt: workflowRunOptionalText(raw.deadlineAt),
    nodeRunId: workflowRunId(raw.nodeRunId),
    runId: workflowRunId(raw.runId),
    nodeKey: workflowRunText(raw.nodeKey),
    nodeType: workflowRunEnum(raw.nodeType, nodeTypes),
    status: workflowRunEnum(raw.status, nodeRunStatuses),
    iterationNo: workflowRunNonNegativeInteger(raw.iterationNo),
    iterationPath: workflowRunText(raw.iterationPath),
    inputRefs: workflowRunRecord(raw.inputRefs),
    outputRefs: workflowRunRecord(raw.outputRefs),
    selectedPorts: workflowRunArray(raw.selectedPorts).map(workflowRunText),
    error: workflowRunRecord(raw.error),
    readyAt: workflowRunOptionalText(raw.readyAt),
    startedAt: workflowRunOptionalText(raw.startedAt),
    completedAt: workflowRunOptionalText(raw.completedAt),
    createdAt: workflowRunText(raw.createdAt),
    updatedAt: workflowRunText(raw.updatedAt),
    versionNo: workflowRunNonNegativeInteger(raw.versionNo)
  };
}

function parseWorkflowNodeAttempt(value: unknown): WorkflowNodeAttempt {
  const raw = workflowRunObject(value);
  return {
    attemptId: workflowRunId(raw.attemptId),
    runId: workflowRunId(raw.runId),
    nodeRunId: workflowRunId(raw.nodeRunId),
    nodeKey: workflowRunText(raw.nodeKey),
    nodeType: workflowRunEnum(raw.nodeType, nodeTypes),
    attemptNo: workflowRunPositiveInteger(raw.attemptNo),
    status: workflowRunEnum(raw.status, attemptStatuses),
    executorType: workflowRunText(raw.executorType),
    executorRef: workflowRunOptionalText(raw.executorRef),
    inputDigest: workflowRunText(raw.inputDigest),
    idempotencyKey: workflowRunText(raw.idempotencyKey),
    deliveryKey: workflowRunText(raw.deliveryKey),
    asyncJobId: workflowRunOptionalId(raw.asyncJobId),
    fencingToken: raw.fencingToken == null ? undefined : versionString(raw.fencingToken),
    leaseUntil: workflowRunOptionalText(raw.leaseUntil),
    startedAt: workflowRunOptionalText(raw.startedAt),
    completedAt: workflowRunOptionalText(raw.completedAt),
    receipt: workflowRunRecord(raw.receipt),
    result: workflowRunRecord(raw.result),
    usage: workflowRunRecord(raw.usage),
    error: workflowRunRecord(raw.error),
    createdAt: workflowRunText(raw.createdAt),
    updatedAt: workflowRunText(raw.updatedAt),
    versionNo: workflowRunNonNegativeInteger(raw.versionNo)
  };
}

function parseWorkflowToken(value: unknown): WorkflowToken {
  const raw = workflowRunObject(value);
  return {
    tokenId: workflowRunId(raw.tokenId),
    runId: workflowRunId(raw.runId),
    tokenKey: workflowRunText(raw.tokenKey),
    sourceNodeRunId: workflowRunOptionalId(raw.sourceNodeRunId),
    sourceNodeKey: workflowRunText(raw.sourceNodeKey),
    sourcePort: workflowRunText(raw.sourcePort),
    targetNodeKey: workflowRunText(raw.targetNodeKey),
    branchGroupKey: workflowRunOptionalText(raw.branchGroupKey),
    joinEpoch: workflowRunOptionalPositiveInteger(raw.joinEpoch),
    iterationNo: workflowRunNonNegativeInteger(raw.iterationNo),
    iterationPath: workflowRunText(raw.iterationPath),
    status: workflowRunText(raw.status),
    payloadRefs: workflowRunRecord(raw.payloadRefs),
    createdAt: workflowRunText(raw.createdAt),
    consumedAt: workflowRunOptionalText(raw.consumedAt)
  };
}

function parseWorkflowSignalSubscription(value: unknown): WorkflowSignalSubscription {
  const raw = workflowRunObject(value);
  return {
    subscriptionId: workflowRunId(raw.subscriptionId),
    runId: workflowRunId(raw.runId),
    nodeRunId: workflowRunId(raw.nodeRunId),
    signalType: workflowRunText(raw.signalType),
    correlationKey: workflowRunText(raw.correlationKey),
    successPort: workflowRunText(raw.successPort),
    status: workflowRunText(raw.status),
    consumedMessageId: workflowRunOptionalText(raw.consumedMessageId),
    createdAt: workflowRunText(raw.createdAt),
    consumedAt: workflowRunOptionalText(raw.consumedAt),
    updatedAt: workflowRunText(raw.updatedAt),
    versionNo: workflowRunNonNegativeInteger(raw.versionNo)
  };
}

function parseWorkflowRunEvent(value: unknown): WorkflowRunEvent {
  const raw = workflowRunObject(value);
  return {
    sequence: longNumber(raw.sequence),
    eventType: workflowRunText(raw.eventType),
    payload: workflowRunRecord(raw.payload),
    occurredAt: workflowRunText(raw.occurredAt)
  };
}

function parseWorkflowApprovalTask(value: unknown): WorkflowApprovalTask {
  const raw = workflowRunObject(value);
  return {
    taskId: workflowRunId(raw.taskId),
    runId: workflowRunId(raw.runId),
    nodeRunId: workflowRunId(raw.nodeRunId),
    attemptId: workflowRunId(raw.attemptId),
    status: workflowRunEnum(raw.status, approvalTaskStatuses),
    policyMode: workflowRunEnum(raw.policyMode, approvalPolicyModes),
    requiredApprovals: workflowRunPositiveInteger(raw.requiredApprovals),
    allowedActions: raw.allowedActions == null ? undefined : workflowRunArray(raw.allowedActions).map(workflowRunText),
    candidateKeys: workflowRunArray(raw.candidateKeys).map(workflowRunText),
    policy: workflowRunRecord(raw.policy),
    assigneePolicy: workflowRunRecord(raw.assigneePolicy),
    decisionSchema: workflowRunRecord(raw.decisionSchema),
    deadlineAt: workflowRunText(raw.deadlineAt),
    createdAt: workflowRunText(raw.createdAt),
    completedAt: workflowRunOptionalText(raw.completedAt),
    updatedAt: workflowRunText(raw.updatedAt),
    versionNo: workflowRunNonNegativeInteger(raw.versionNo)
  };
}

function parseWorkflowApprovalDecision(value: unknown): WorkflowApprovalDecision {
  const raw = workflowRunObject(value);
  return {
    decisionId: workflowRunId(raw.decisionId),
    runId: workflowRunId(raw.runId),
    approvalTaskId: workflowRunId(raw.approvalTaskId),
    nodeRunId: workflowRunId(raw.nodeRunId),
    attemptId: workflowRunId(raw.attemptId),
    deciderType: workflowRunText(raw.deciderType),
    deciderId: workflowRunText(raw.deciderId),
    decision: workflowRunText(raw.decision),
    outputRefs: workflowRunRecord(raw.outputRefs),
    selectedPorts: workflowRunArray(raw.selectedPorts).map(workflowRunText),
    decidedAt: workflowRunText(raw.decidedAt),
    createdAt: workflowRunText(raw.createdAt)
  };
}

function parseWorkflowJoinSnapshot(value: unknown): WorkflowJoinSnapshot {
  const raw = workflowRunObject(value);
  return {
    snapshotId: workflowRunId(raw.snapshotId),
    runId: workflowRunId(raw.runId),
    joinNodeKey: workflowRunText(raw.joinNodeKey),
    joinActivationKey: workflowRunText(raw.joinActivationKey),
    joinMode: workflowRunText(raw.joinMode),
    requiredArrivals: workflowRunPositiveInteger(raw.requiredArrivals),
    expectedEdgeKeys: workflowRunArray(raw.expectedEdgeKeys).map(workflowRunText),
    frozenAt: workflowRunText(raw.frozenAt)
  };
}

function parseWorkflowBranchSnapshot(value: unknown): WorkflowBranchSnapshot {
  const raw = workflowRunObject(value);
  return {
    snapshotId: workflowRunId(raw.snapshotId),
    runId: workflowRunId(raw.runId),
    branchActivationKey: workflowRunText(raw.branchActivationKey),
    sourceNodeRunId: workflowRunId(raw.sourceNodeRunId),
    sourceNodeKey: workflowRunText(raw.sourceNodeKey),
    selectedEdgeKeys: workflowRunArray(raw.selectedEdgeKeys).map(workflowRunText),
    selectedTargetNodeKeys: workflowRunArray(raw.selectedTargetNodeKeys).map(workflowRunText),
    createdAt: workflowRunText(raw.createdAt)
  };
}

function parseWorkflowRunRuntimeSummary(value: unknown): WorkflowRunRuntimeSummary {
  const raw = workflowRunObject(value);
  return {
    waitReason: workflowRunOptionalText(raw.waitReason),
    nextWakeupAt: workflowRunOptionalText(raw.nextWakeupAt),
    nodeRunStatusCounts: workflowRunCountMap(raw.nodeRunStatusCounts),
    attemptStatusCounts: workflowRunCountMap(raw.attemptStatusCounts),
    tokenStatusCounts: workflowRunCountMap(raw.tokenStatusCounts),
    signalSubscriptionStatusCounts: workflowRunCountMap(raw.signalSubscriptionStatusCounts),
    hasReadyNode: workflowRunBoolean(raw.hasReadyNode),
    hasRunningNode: workflowRunBoolean(raw.hasRunningNode),
    hasWaitingNode: workflowRunBoolean(raw.hasWaitingNode),
    hasRetryScheduledNode: workflowRunBoolean(raw.hasRetryScheduledNode)
  };
}
