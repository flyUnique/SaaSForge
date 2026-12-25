import type { MetadataScope } from '../../shared/api/metadataScopeContract';
export type WorkflowFlowMode = 'GRAPH';
export type WorkflowTemplateStatus = 'DRAFT' | 'PUBLISHED' | 'ARCHIVED';
export type WorkflowOwnerType =
  | 'CUSTOMER'
  | 'PLATFORM'
  | 'EXTERNAL'
  | (string & { readonly __workflowOwnerTypeBrand?: never });
export type WorkflowNodeType =
  | 'START'
  | 'END'
  | 'FORM'
  | 'CONDITION'
  | 'FORK'
  | 'JOIN'
  | 'LOOP'
  | 'WAIT'
  | 'APPROVAL'
  | 'TOOL'
  | 'AGENT'
  | 'SANDBOX'
  | 'HTTP'
  | 'SUB_WORKFLOW';

export type WorkflowGraphEdge = {
  edgeKey: string;
  sourceNodeKey: string;
  sourcePort: string;
  targetNodeKey: string;
  inputMapping: Record<string, unknown>;
};

export type WorkflowGraphDefinition = {
  edges: WorkflowGraphEdge[];
  limits: Record<string, unknown>;
  designerPayload: Record<string, unknown>;
};

export type WorkflowTemplateNode = {
  nodeType: WorkflowNodeType;
  nodeKey: string;
  nodeName: string;
  ownerType: WorkflowOwnerType;
  viewCode: string;
  sortNo: number;
  required: boolean;
  nextRules: Record<string, unknown>;
  actionSchema: Record<string, unknown>;
  config: Record<string, unknown>;
  extension: Record<string, unknown>;
};

export type WorkflowTemplateScope = Extract<MetadataScope, 'APP' | 'TENANT'>;

export type WorkflowTemplateSummary = {
  metadataScope: WorkflowTemplateScope;
  flowCode: string;
  flowName: string;
  flowMode: WorkflowFlowMode;
  latestVersion: number;
  latestStatus: WorkflowTemplateStatus;
  publishedVersion?: number;
  publishedAt?: string;
  updatedAt?: string;
};

export type WorkflowTemplateVersion = {
  metadataScope: WorkflowTemplateScope;
  flowCode: string;
  version: number;
  flowMode: WorkflowFlowMode;
  status: WorkflowTemplateStatus;
  publishedAt?: string;
  updatedAt?: string;
};

export type WorkflowTemplateDetail = {
  metadataScope: WorkflowTemplateScope;
  authoringDigest?: string;
  revisionDigest?: string;
  flowCode: string;
  flowName: string;
  flowMode: WorkflowFlowMode;
  version: number;
  status: WorkflowTemplateStatus;
  nodes: WorkflowTemplateNode[];
  graphDefinition: WorkflowGraphDefinition;
  publishedAt?: string;
};

export type WorkflowTemplateDraftInput = {
  metadataScope: WorkflowTemplateScope;
  expectedAuthoringDigest?: string;
  expectedRevisionDigest?: string;
  flowName: string;
  flowMode: WorkflowFlowMode;
  nodes: WorkflowTemplateNode[];
  graphDefinition: WorkflowGraphDefinition;
};

export type WorkflowTemplateValidationError = {
  code: string;
  message: string;
  nodeKey?: string;
  edgeKey?: string;
  field?: string;
  ruleKey?: string;
  jsonPointer?: string;
  line?: number;
  column?: number;
};

export type WorkflowTemplateValidationResult = {
  valid: boolean;
  errors: WorkflowTemplateValidationError[];
};

export type WorkflowInstanceStatus = 'ACTIVE' | 'COMPLETED' | 'CANCELLED';
export type WorkflowNodeRunStatus =
  | 'BLOCKED'
  | 'READY'
  | 'RUNNING'
  | 'SKIPPED'
  | 'SUCCEEDED'
  | 'WAITING_SIGNAL'
  | 'WAITING_APPROVAL'
  | 'WAITING_TIMER'
  | 'RETRY_SCHEDULED'
  | 'HANDLED_FAILURE'
  | 'FAILED'
  | 'RECONCILIATION_REQUIRED'
  | 'CANCELLED';
export type WorkflowNodeAttemptStatus =
  | 'QUEUED'
  | 'CLAIMED'
  | 'RUNNING'
  | 'SUCCEEDED'
  | 'WAITING_SIGNAL'
  | 'WAITING_APPROVAL'
  | 'WAITING_TIMER'
  | 'RETRYABLE_FAILED'
  | 'TERMINAL_FAILED'
  | 'TIMED_OUT'
  | 'CANCELLED'
  | 'UNKNOWN';

export type WorkflowRun = {
  runId: string;
  tenantId: string;
  sourceAppId: string;
  flowCode: string;
  flowMode: WorkflowFlowMode;
  flowVersion: number;
  status: WorkflowInstanceStatus;
  startedAt?: string;
  completedAt?: string;
  cancelledAt?: string;
  createdAt: string;
  updatedAt: string;
  versionNo: number;
};

export type WorkflowHttpNodeResult = {
  outcome: 'SUCCEEDED' | 'HTTP_REJECTED' | 'NOT_SENT' | 'UNKNOWN';
  statusCode?: number;
  durationMillis?: number;
  responseDigest?: string;
};

export type WorkflowNodeRun = {
  deadlineAt?: string;
  nodeRunId: string;
  runId: string;
  nodeKey: string;
  nodeType: WorkflowNodeType;
  status: WorkflowNodeRunStatus;
  iterationNo: number;
  iterationPath: string;
  inputRefs: Record<string, unknown>;
  outputRefs: Record<string, unknown>;
  selectedPorts: string[];
  error: Record<string, unknown>;
  readyAt?: string;
  startedAt?: string;
  completedAt?: string;
  createdAt: string;
  updatedAt: string;
  versionNo: number;
};

export type WorkflowNodeAttempt = {
  attemptId: string;
  runId: string;
  nodeRunId: string;
  nodeKey: string;
  nodeType: WorkflowNodeType;
  attemptNo: number;
  status: WorkflowNodeAttemptStatus;
  executorType: string;
  executorRef?: string;
  inputDigest: string;
  idempotencyKey: string;
  deliveryKey: string;
  asyncJobId?: string;
  fencingToken?: string;
  leaseUntil?: string;
  startedAt?: string;
  completedAt?: string;
  receipt: Record<string, unknown>;
  result: Record<string, unknown>;
  usage: Record<string, unknown>;
  error: Record<string, unknown>;
  createdAt: string;
  updatedAt: string;
  versionNo: number;
};

export type WorkflowToken = {
  tokenId: string;
  runId: string;
  tokenKey: string;
  sourceNodeRunId?: string;
  sourceNodeKey: string;
  sourcePort: string;
  targetNodeKey: string;
  branchGroupKey?: string;
  joinEpoch?: number;
  iterationNo: number;
  iterationPath: string;
  status: string;
  payloadRefs: Record<string, unknown>;
  createdAt: string;
  consumedAt?: string;
};

export type WorkflowSignalSubscription = {
  subscriptionId: string;
  runId: string;
  nodeRunId: string;
  signalType: string;
  correlationKey: string;
  successPort: string;
  status: string;
  consumedMessageId?: string;
  createdAt: string;
  consumedAt?: string;
  updatedAt: string;
  versionNo: number;
};

export type WorkflowRunEvent = {
  sequence: number;
  eventType: string;
  payload: Record<string, unknown>;
  occurredAt: string;
};

export type WorkflowApprovalTaskStatus = 'ACTIVE' | 'COMPLETED' | 'TIMED_OUT' | 'CANCELLED';

export type WorkflowApprovalPolicyMode = 'FIRST_DECISION' | 'ALL_APPROVE' | 'APPROVE_QUORUM';

export type WorkflowApprovalTask = {
  allowedActions?: string[];
  taskId: string;
  runId: string;
  nodeRunId: string;
  attemptId: string;
  status: WorkflowApprovalTaskStatus;
  policyMode: WorkflowApprovalPolicyMode;
  requiredApprovals: number;
  candidateKeys: string[];
  policy: Record<string, unknown>;
  assigneePolicy: Record<string, unknown>;
  decisionSchema: Record<string, unknown>;
  deadlineAt: string;
  createdAt: string;
  completedAt?: string;
  updatedAt: string;
  versionNo: number;
};

export type WorkflowApprovalDecision = {
  decisionId: string;
  runId: string;
  approvalTaskId: string;
  nodeRunId: string;
  attemptId: string;
  deciderType: string;
  deciderId: string;
  decision: string;
  outputRefs: Record<string, unknown>;
  selectedPorts: string[];
  decidedAt: string;
  createdAt: string;
};

export type WorkflowJoinSnapshot = {
  snapshotId: string;
  runId: string;
  joinNodeKey: string;
  joinActivationKey: string;
  joinMode: string;
  requiredArrivals: number;
  expectedEdgeKeys: string[];
  frozenAt: string;
};

export type WorkflowBranchSnapshot = {
  snapshotId: string;
  runId: string;
  branchActivationKey: string;
  sourceNodeRunId: string;
  sourceNodeKey: string;
  selectedEdgeKeys: string[];
  selectedTargetNodeKeys: string[];
  createdAt: string;
};

export type WorkflowRunRuntimeSummary = {
  waitReason?: string;
  nextWakeupAt?: string;
  nodeRunStatusCounts: Record<string, number>;
  attemptStatusCounts: Record<string, number>;
  tokenStatusCounts: Record<string, number>;
  signalSubscriptionStatusCounts: Record<string, number>;
  hasReadyNode: boolean;
  hasRunningNode: boolean;
  hasWaitingNode: boolean;
  hasRetryScheduledNode: boolean;
};

export type WorkflowRunRuntime = {
  nodeRunsTruncated: boolean;
  run: WorkflowRun;
  summary: WorkflowRunRuntimeSummary;
  nodeRuns: WorkflowNodeRun[];
  attempts: WorkflowNodeAttempt[];
  tokens: WorkflowToken[];
  signalSubscriptions: WorkflowSignalSubscription[];
  approvalTasks: WorkflowApprovalTask[];
  approvalDecisions: WorkflowApprovalDecision[];
  joinSnapshots: WorkflowJoinSnapshot[];
  branchSnapshots: WorkflowBranchSnapshot[];
  events: WorkflowRunEvent[];
};

export type WorkflowRunNodeDetail = {
  nodeRun: WorkflowNodeRun;
  attempts: WorkflowNodeAttempt[];
  tokens: WorkflowToken[];
  approvalTasks: WorkflowApprovalTask[];
  approvalDecisions: WorkflowApprovalDecision[];
  attemptsTruncated: boolean;
  tokensTruncated: boolean;
  approvalDecisionsTruncated: boolean;
  joinSnapshots?: WorkflowJoinSnapshot[];
  branchSnapshots?: WorkflowBranchSnapshot[];
};

export type WorkflowRunEventPage = {
  events: WorkflowRunEvent[];
  nextSequence: number;
  hasMore: boolean;
};

export type WorkflowRunForm = {
  runId: string;
  nodeRunId: string;
  nodeKey: string;
  nodeName: string;
  nodeType: WorkflowNodeType;
  status: WorkflowNodeRunStatus;
  viewCode: string;
  actionSchema: Record<string, unknown>;
  formConfig: Record<string, unknown>;
  inputRefs: Record<string, unknown>;
  draftPayload: Record<string, unknown>;
  draftClientRevision?: string;
  versionNo: number;
  allowedActions: string[];
  allowedPorts: string[];
};
