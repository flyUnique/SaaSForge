import type {
  WorkflowApprovalDecision,
  WorkflowApprovalTask,
  WorkflowTemplateNode
} from '../../../packages/platform-console/src/entities/workflow/types';
import { recordValue } from '../../../packages/platform-console/src/features/workflow-designer/inspectors/WorkflowInspectorFields';
import { demoAdminUserId } from './tenants';
import { type Fields, MockFailure } from './runtime';

export function waitState({ nodeType, config }: WorkflowTemplateNode, at: string) {
  const after = (seconds: unknown) => new Date(Date.parse(at) + Number(seconds) * 1000).toISOString();
  if (nodeType === 'APPROVAL') {
    const deadline = recordValue(config.deadline);
    return {
      status: 'WAITING_APPROVAL',
      deadlineAt: deadline.mode === 'ABSOLUTE' ? String(deadline.at) : after(deadline.seconds)
    };
  }
  if (nodeType === 'WAIT') {
    const wait = recordValue(config.wait);
    if (wait.mode === 'SIGNAL')
      return { status: 'WAITING_SIGNAL', deadlineAt: wait.timeoutSeconds ? after(wait.timeoutSeconds) : undefined };
    return {
      status: 'WAITING_TIMER',
      deadlineAt: wait.mode === 'UNTIL' ? String(wait.until) : after(wait.delaySeconds)
    };
  }
  return { status: nodeType === 'FORM' ? 'READY' : 'SUCCEEDED' };
}

export function approvalTask(
  config: Fields,
  runId: string,
  nodeRunId: string,
  attemptId: string,
  at: string,
  deadlineAt: string
): WorkflowApprovalTask {
  const assigneePolicy = recordValue(config.assigneePolicy);
  const policy = recordValue(config.policy);
  const policyMode = policy.mode as WorkflowApprovalTask['policyMode'];
  const ids = Array.isArray(assigneePolicy.userIds) ? assigneePolicy.userIds : [];
  const candidateKeys = [...new Set(ids.map((id) => 'SYS_USER:' + id))];
  const requiredApprovals =
    policyMode === 'FIRST_DECISION'
      ? 1
      : policyMode === 'ALL_APPROVE'
        ? candidateKeys.length
        : Number(policy.requiredApprovals);
  return {
    runId,
    nodeRunId,
    attemptId,
    taskId: attemptId + '1',
    status: 'ACTIVE',
    policyMode,
    requiredApprovals,
    allowedActions: candidateKeys.includes('SYS_USER:' + demoAdminUserId) ? ['approved', 'rejected'] : [],
    candidateKeys,
    policy,
    assigneePolicy,
    decisionSchema: recordValue(config.decisionSchema),
    deadlineAt,
    createdAt: at,
    updatedAt: at,
    versionNo: 1
  };
}

export function recordDecision(
  task: WorkflowApprovalTask,
  decisions: WorkflowApprovalDecision[],
  data: Fields,
  port: string,
  at: string
) {
  if (task.status !== 'ACTIVE' || !task.allowedActions?.includes(port) || Date.parse(task.deadlineAt) <= Date.parse(at))
    throw new MockFailure('当前账号不可处理该审批，或任务已过期', 409);
  const { taskId, runId, nodeRunId, attemptId, policyMode, requiredApprovals, candidateKeys } = task;
  const outputRefs = { ...data, decidedById: demoAdminUserId, decidedByType: 'SYS_USER', decidedAt: at };
  const votes = decisions.filter((d) => d.approvalTaskId === taskId);
  const decision = {
    decisionId: taskId + String(votes.length + 1),
    runId,
    approvalTaskId: taskId,
    nodeRunId,
    attemptId,
    deciderType: 'SYS_USER',
    deciderId: demoAdminUserId,
    decision: port,
    outputRefs,
    selectedPorts: [port],
    decidedAt: at,
    createdAt: at
  };
  decisions.push(decision);
  votes.push(decision);
  task.allowedActions = [];
  task.updatedAt = at;
  task.versionNo++;
  const approved = votes.filter((vote) => vote.selectedPorts.includes('approved')).length;
  const remaining = candidateKeys.length - votes.length;
  if (policyMode !== 'FIRST_DECISION' && approved < requiredApprovals && approved + remaining >= requiredApprovals)
    return;
  const outcome = approved >= requiredApprovals ? 'approved' : 'rejected';
  task.status = 'COMPLETED';
  task.completedAt = at;
  return {
    ...outputRefs,
    decision: outcome,
    approvalTaskId: taskId,
    approvalPolicyMode: policyMode,
    approvalRequiredApprovals: requiredApprovals,
    approvalCandidateCount: candidateKeys.length,
    approvalDecisionCount: votes.length
  };
}

export function waitSummary(status: string, nodeRuns: Fields[]) {
  if (status !== 'ACTIVE') return { waitReason: status };
  const reasons = new Set(
    nodeRuns.map((node) => (node.nodeType === 'FORM' && node.status === 'READY' ? 'WAITING_FORM' : node.status))
  );
  const waitReason =
    [
      'FAILED',
      'WAITING_APPROVAL',
      'WAITING_TIMER',
      'WAITING_SIGNAL',
      'RETRY_SCHEDULED',
      'WAITING_FORM',
      'RUNNING',
      'READY'
    ].find((value) => reasons.has(value)) ?? 'WAITING_BRANCH';
  const deadlines = nodeRuns.flatMap((node) =>
    !node.completedAt && typeof node.deadlineAt === 'string' ? [node.deadlineAt] : []
  );
  const nextWakeupAt = waitReason === 'FAILED' ? undefined : deadlines.sort((a, b) => Date.parse(a) - Date.parse(b))[0];
  return { waitReason, nextWakeupAt };
}
