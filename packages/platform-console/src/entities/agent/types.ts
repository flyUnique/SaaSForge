import type { MetadataScope } from '../../shared/api/metadataScopeContract';
export type AgentMetadataScope = Extract<MetadataScope, 'APP' | 'TENANT'>;

export type AgentDefinitionStatus = 'ACTIVE' | 'DISABLED';
export type AgentReleaseStatus = 'STAGED' | 'ACTIVE' | 'RETIRED' | 'ABANDONED';
export type AgentAliasStatus = 'ACTIVE' | 'DISABLED';
export type AgentDataClassification = 'PUBLIC' | 'INTERNAL' | 'CONFIDENTIAL' | 'RESTRICTED';
export type AgentPrincipalType = 'SYS_USER' | 'CUSTOMER' | 'GRANT' | 'ANONYMOUS' | 'SYSTEM';
export type AgentAuthenticationMethod = 'BEARER' | 'API_KEY';
export type AgentCapabilityRiskLevel = 'READ_ONLY' | 'REVERSIBLE_WRITE' | 'BUSINESS_MUTATION' | 'IRREVERSIBLE_HIGH_RISK';
export type AgentApprovalMode = 'NONE' | 'SINGLE' | 'DUAL';

export type AgentCapabilityExecutionTarget = 'LOCAL_TRUSTED' | 'MCP' | 'MANAGED_FUNCTION' | 'SANDBOX' | 'WORKFLOW';
export type AgentCapabilityVersionStatus = 'STAGED' | 'ACTIVE' | 'RETIRED' | 'ABANDONED';
export type AgentCapabilityIdempotencyMode = 'IDEMPOTENT' | 'IDEMPOTENCY_KEY_REQUIRED' | 'NON_IDEMPOTENT';

export type AgentRunStatus = 'QUEUED' | 'RUNNING' | 'WAITING_APPROVAL' | 'CANCEL_REQUESTED' | 'CANCELLED' | 'SUCCEEDED' | 'FAILED' | 'EXPIRED';
export type AgentRunStepType = 'CONTEXT' | 'MODEL' | 'TOOL';
export type AgentRunStepStatus = 'PENDING' | 'RUNNING' | 'WAITING' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED';
export type AgentToolCallStatus = 'PROPOSED' | 'WAITING_APPROVAL' | 'APPROVED' | 'EXECUTING' | 'SUCCEEDED' | 'FAILED' | 'UNKNOWN' | 'REJECTED' | 'EXPIRED' | 'CANCELLED';
export type AgentMessageRole = 'USER' | 'ASSISTANT';
export type AgentApprovalStatus = 'PENDING' | 'APPROVED' | 'REJECTED' | 'EXPIRED' | 'CONSUMED' | 'CANCELLED';
export type AgentPolicyScope = 'APP' | 'TENANT' | 'AGENT_RELEASE' | 'CAPABILITY';
export type AgentPolicyStatus = 'ACTIVE' | 'RETIRED';
export type AgentBudgetUnit = 'MODEL_TURN' | 'INPUT_TOKEN' | 'OUTPUT_TOKEN' | 'TOOL_CALL' | 'WRITE_ACTION' | 'WALL_CLOCK_MILLISECOND' | 'OUTPUT_BYTE';
export type AgentMcpTransport = 'STREAMABLE_HTTP';
export type AgentMcpConnectionStatus = 'ACTIVE' | 'DISABLED';
export type AgentMcpDiscoveryStatus = 'SUCCEEDED' | 'FAILED';

export type AgentDefinitionSummary = {
  definitionId: string;
  metadataScope: AgentMetadataScope;
  code: string;
  name: string;
  description?: string;
  status: AgentDefinitionStatus;
  lastReleaseNo: number;
  studioAvailable: boolean;
  previewAvailable: boolean;
  versionNo: string;
  createdAt: string;
  updatedAt: string;
};

export type AgentDefinitionDetail = {
  definition: AgentDefinitionSummary;
  releases: AgentReleaseDetail[];
  aliases: AgentAlias[];
};

export type AgentReleaseDetail = {
  releaseId: string;
  definitionId: string;
  metadataScope: AgentMetadataScope;
  releaseNo: number;
  status: AgentReleaseStatus;
  content: AgentReleaseContent;
  capabilityBindings: AgentCapabilityBinding[];
  skillBindings: AgentSkillBinding[];
  idempotencyKey?: string;
  requestHash?: string;
  contentHash?: string;
  createdBy?: string;
  createdAt: string;
  publishedBy?: string;
  publishedAt?: string;
  retiredBy?: string;
  retiredAt?: string;
  versionNo: string;
};

export type AgentReleaseContent = {
  modelProfileCode: string;
  requiredProviderCapabilities: string[];
  inputMessageClassification: AgentDataClassification;
  outputMessageClassification: AgentDataClassification;
  outputSchemaDigest?: string;
  retentionPolicy: AgentRetentionPolicy;
  timingPolicy: AgentTimingPolicy;
  audiences: string[];
  allowedPrincipalTypes: AgentPrincipalType[];
  allowedAuthenticationMethods: AgentAuthenticationMethod[];
  maxModelTurns: number;
  maxToolCalls: number;
  maxWriteActions: number;
  maxWallClockMillis: string;
  maxInputTokens: string;
  maxOutputTokens: string;
  maxOutputBytes: string;
  minimumRiskLevel: AgentCapabilityRiskLevel;
  minimumApprovalMode: AgentApprovalMode;
  systemInstructionPresent: boolean;
  systemInstructionBytes: number;
  systemInstructionDigest?: string;
};

export type AgentRetentionPolicy = {
  messageContent: string;
  toolArguments: string;
  toolResult: string;
  approvalFrozenArguments: string;
};

export type AgentTimingPolicy = {
  approvalTtl: string;
};

export type AgentCapabilityBinding = {
  capabilityVersionId: string;
  capabilityCode: string;
  capabilityVersion: number;
  riskLevel: AgentCapabilityRiskLevel;
  minimumApprovalMode: AgentApprovalMode;
};

export type AgentSkillBinding = {
  skillReleaseId: string;
  skillCode: string;
  releaseNo: number;
  contentHash?: string;
};

export type AgentAlias = {
  aliasId: string;
  definitionId: string;
  aliasCode: string;
  releaseId: string;
  status: AgentAliasStatus;
  createdBy?: string;
  createdAt: string;
  updatedBy?: string;
  updatedAt?: string;
  versionNo: string;
};

export type AgentDefinitionPage = {
  items: AgentDefinitionSummary[];
  nextDefinitionId?: string;
};

export type AgentCapability = {
  capabilityVersionId: string;
  metadataScope: AgentMetadataScope;
  capabilityCode: string;
  capabilityVersion: number;
  executionTarget: AgentCapabilityExecutionTarget;
  status: AgentCapabilityVersionStatus;
  dataClassification: AgentDataClassification;
  requiredPermissions: string[];
  allowedPrincipalTypes: AgentPrincipalType[];
  allowedAuthenticationMethods: AgentAuthenticationMethod[];
  audiences: string[];
  riskLevel: AgentCapabilityRiskLevel;
  minimumApprovalMode: AgentApprovalMode;
  idempotencyMode: AgentCapabilityIdempotencyMode;
  timeoutMillis: string;
  maxInputBytes: string;
  maxOutputBytes: string;
  contentHash?: string;
  publishedAt?: string;
};

export type AgentCapabilityPage = {
  items: AgentCapability[];
  nextCapabilityVersionId?: string;
};

export type AgentModelProfile = {
  code: string;
  maxInputTokens: number;
  maxOutputTokens: number;
};

export type AgentSkillSummary = {
  definitionId: string;
  metadataScope: AgentMetadataScope;
  skillCode: string;
  skillName: string;
  description?: string;
  status: 'ACTIVE' | 'DISABLED';
  lastReleaseNo: number;
  versionNo: string;
  createdAt: string;
  updatedAt: string;
};

export type AgentSkillDetail = {
  definition: AgentSkillSummary;
  releases: AgentSkillRelease[];
};

export type AgentSkillContentPreview = {
  definitionId: string;
  releaseId: string;
  releaseNo: number;
  contentHash: string;
  body: string;
  resourceRefs: unknown[];
  applicability: Record<string, unknown>;
};

export type AgentSkillRelease = {
  releaseId: string;
  definitionId: string;
  metadataScope: AgentMetadataScope;
  releaseNo: number;
  status: 'STAGED' | 'ACTIVE' | 'RETIRED' | 'ABANDONED';
  bodyAvailable: boolean;
  bodyBytes: number;
  bodyDigest?: string;
  resourcesDigest?: string;
  applicabilityDigest?: string;
  skillDependencies: AgentSkillDependency[];
  capabilityDependencies: AgentCapabilityDependency[];
  idempotencyKey?: string;
  requestHash?: string;
  contentHash?: string;
  createdByType?: AgentPrincipalType;
  createdById?: string;
  createdAt: string;
  publishedByType?: AgentPrincipalType;
  publishedById?: string;
  publishedAt?: string;
  retiredByType?: AgentPrincipalType;
  retiredById?: string;
  retiredAt?: string;
  versionNo: string;
};

export const skillImpactTypes = [
  'AGENT_RELEASE', 'AGENT_SKILL_RELEASE', 'AGENT_ALIAS', 'AGENT_DRAFT', 'AGENT_RUN', 'AGENT_APPROVAL',
  'AGENT_SESSION', 'METADATA_INSTALLATION', 'AGENT_POLICY', 'AGENT_TOOL_CALL'
] as const;

export type AgentSkillRetirementImpact = Pick<
  AgentSkillRelease, 'definitionId' | 'releaseId' | 'metadataScope' | 'versionNo' | 'status'
> & {
  canRetire: boolean;
  canAbandon: boolean;
  hasOtherBlockers: boolean;
  blockingTotal: string;
  inFlightTotal: string;
  pageNo: number;
  pageSize: number;
  total: string;
  hasNext: boolean;
  references: Array<{
    resourceType: typeof skillImpactTypes[number];
    metadataScope: AgentMetadataScope;
    resourceCode: string;
    versionId: string;
    status: string;
    depth: number;
    blocking: boolean;
    inFlight: boolean;
  }>;
};

export type SkillLifecycleTarget = {
  action: 'ABANDON' | 'RETIRE' | 'SECURITY_RETIRE' | 'DELETE_EMPTY';
  metadataScope: AgentMetadataScope;
  definitionId: string;
  releaseId?: string;
  expectedVersionNo: string;
};
export type SkillOperationIntent = SkillLifecycleTarget & { idempotencyKey: string };
export type SkillOperationRequest = SkillOperationIntent & { reason: string };
export type SkillOperationReceipt = Omit<SkillOperationIntent, 'expectedVersionNo'> & {
  operationId: string;
  versionNo: string;
  status: 'ABANDONED' | 'RETIRED' | 'DELETED';
  occurredAt: string;
};

export type AgentSkillDependency = {
  skillReleaseId: string;
  skillCode: string;
  releaseNo: number;
};

export type AgentCapabilityDependency = {
  capabilityVersionId: string;
  capabilityCode: string;
  capabilityVersion: number;
};

export type AgentSkillPage = {
  items: AgentSkillSummary[];
  nextDefinitionId?: string;
};

export type AgentMcpAuthenticationScheme = 'API_KEY' | 'BEARER';

export type AgentMcpCredentialBinding = {
  header: string;
  scheme: AgentMcpAuthenticationScheme;
  credentialId?: string;
};

export type AgentMcpCredentialSelection = AgentMcpCredentialBinding & { credentialId: string };

export type AgentMcpConnection = {
  connectionId: string;
  appId?: string;
  tenantId?: string;
  connectionCode: string;
  connectionName: string;
  description?: string;
  transport: AgentMcpTransport;
  endpointUri: string;
  credentialBindings: AgentMcpCredentialBinding[];
  egressPolicy?: Record<string, unknown>;
  recentDiscovery?: AgentMcpDiscoverySnapshot;
  discoveryCurrent: boolean;
  unavailableReason?: string;
  status: AgentMcpConnectionStatus;
  createdByType?: AgentPrincipalType;
  createdById?: string;
  createdAt: string;
  updatedByType?: AgentPrincipalType;
  updatedById?: string;
  updatedAt?: string;
  versionNo: string;
};

export type AgentMcpConnectionPage = {
  items: AgentMcpConnection[];
  nextConnectionId?: string;
};

export type AgentMcpDiscoverySnapshot = {
  snapshotId: string;
  appId?: string;
  tenantId?: string;
  connectionId: string;
  connectionVersionNo?: string;
  toolsPayload?: unknown[];
  resourcesPayload?: unknown[];
  promptsPayload?: unknown[];
  resourceTemplatesPayload?: unknown[];
  snapshotNo: number;
  discoveryStatus: AgentMcpDiscoveryStatus;
  schemaDigest?: string;
  failureCode?: string;
  failureMessage?: string;
  discoveredByType?: AgentPrincipalType;
  discoveredById?: string;
  discoveredAt: string;
};

export type AgentThread = {
  threadId: string;
  latestRunId?: string;
  continuationBlockCode?: string;
  agentDefinitionId: string;
  agentReleaseId: string;
  creatorPrincipalType: AgentPrincipalType;
  creatorPrincipalId?: string;
  authenticationMethod: AgentAuthenticationMethod;
  lastMessageSequence: string;
  createdAt: string;
  versionNo: string;
  idempotentReplay: boolean;
};

export type AgentThreadPage = {
  items: AgentThread[];
  nextBeforeThreadId?: string;
};

export type AgentRunSubmission = {
  threadId: string;
  inputMessageId: string;
  runId: string;
  asyncJobId?: string;
  messageSequence: string;
  status: AgentRunStatus;
  threadCreated: boolean;
  idempotentReplay: boolean;
};

export type AgentRunReplay = {
  replayId: string;
  sourceRunId: string;
  replayRunId: string;
  mode: 'REPLAY' | 'FORK';
  requestedByType: AgentPrincipalType;
  requestedById: string;
  createdAt: string;
  submission?: AgentRunSubmission;
};

export type AgentMessageSummary = {
  messageId: string;
  threadId: string;
  runId?: string;
  messageSequence: string;
  role: AgentMessageRole;
  dataClassification: AgentDataClassification;
  safeSummary: string;
  contentAvailable: boolean;
  retentionExpiresAt?: string;
  redactedAt?: string;
  createdByType?: AgentPrincipalType;
  createdById?: string;
  createdAt: string;
};

export type AgentMessageDetail = AgentMessageSummary & {
  content?: unknown;
};

export type AgentMessagePage = {
  items: AgentMessageSummary[];
  nextBeforeSequenceExclusive?: string;
};

export type AgentConversationRun = {
  runId: string;
  inputMessageId: string;
  finalMessageId?: string;
  status: AgentRunStatus;
  phase?: AgentRunStepType;
  safeErrorCode?: string;
  approvalIds: string[];
};

export type AgentConversationHead = {
  threadId: string;
  executionPurpose: 'PRODUCTION' | 'PREVIEW' | 'EVALUATION';
  lastMessageSequence: string;
  cursor: string;
  continuationBlockCode?: string;
  assistantSourceUnavailable: boolean;
  approvalReadAllowed: boolean;
  latestRun?: AgentConversationRun;
};

export type AgentConversationSnapshot = {
  head: AgentConversationHead;
  messages: AgentMessageDetail[];
  runs: AgentConversationRun[];
  nextBeforeSequenceExclusive?: string;
  assistantContentUnavailable: boolean;
};

export type AgentConversationEvent =
  | { type: 'conversation'; head: AgentConversationHead }
  | { type: 'unavailable' };

export type AgentRunSummary = {
  runId: string;
  threadId: string;
  agentReleaseId: string;
  inputMessageId: string;
  asyncJobId?: string;
  status: AgentRunStatus;
  currentStepId?: string;
  approvalNeeded: boolean;
  lastEventSequence?: string;
  finalMessageId?: string;
  safeErrorCode?: string;
  createdAt: string;
  deadlineAt?: string;
  startedAt?: string;
  terminalAt?: string;
  traceId?: string;
  versionNo: string;
};

export type AgentRunStep = {
  stepId: string;
  runId: string;
  stepNo: string;
  type: AgentRunStepType;
  status: AgentRunStepStatus;
  safeErrorCode?: string;
  createdAt: string;
  startedAt?: string;
  terminalAt?: string;
  versionNo: string;
};

export type AgentToolCall = {
  toolCallId: string;
  runId: string;
  stepId: string;
  capabilityVersionId: string;
  capabilityCode: string;
  capabilityVersion: number;
  riskLevel: AgentCapabilityRiskLevel;
  minimumApprovalMode: AgentApprovalMode;
  status: AgentToolCallStatus;
  approvalId?: string;
  safeErrorCode?: string;
  createdAt: string;
  startedAt?: string;
  terminalAt?: string;
  versionNo: string;
};

export type AgentAcceptedRunResult = {
  resultId: string;
  runId: string;
  finalMessageId: string;
  modelObservationId: string;
  stateRevision: string;
  finalDigest: string;
  acceptedAt: string;
};

export type AgentRunDetail = {
  run: AgentRunSummary;
  steps: AgentRunStep[];
  toolCalls: AgentToolCall[];
  result?: AgentAcceptedRunResult;
  events?: AgentRunEvent[];
};

export type AgentRunPage = {
  items: AgentRunSummary[];
  nextRunId?: string;
};

export type AgentRunCancellation = {
  run: AgentRunSummary;
  changed: boolean;
};

export type AgentRunEvent = {
  eventId: string;
  runId: string;
  sequence: string;
  eventType: string;
  safePayload: unknown;
  createdAt: string;
};

export type AgentRunEventPage = {
  items: AgentRunEvent[];
  nextAfterSequence?: string;
};

export type AgentApprovalSummary = {
  approvalId: string;
  runId: string;
  stepId: string;
  toolCallId: string;
  asyncJobId?: string;
  mode: AgentApprovalMode;
  riskLevel: AgentCapabilityRiskLevel;
  frozenArgumentDigest?: string;
  status: AgentApprovalStatus;
  requiredDecisionCount: number;
  acceptedDecisionCount: number;
  expiresAt?: string;
  createdAt: string;
  consumedAt?: string;
  terminalAt?: string;
  versionNo: string;
};

export type AgentApprovalDecision = {
  decisionId: string;
  approvalId: string;
  decisionEventId: string;
  decisionSlot: number;
  decision: 'APPROVE' | 'REJECT';
  actorType: AgentPrincipalType;
  actorId?: string;
  safeReason: string;
  decidedAt: string;
};

export type AgentApprovalDetail = {
  approval: AgentApprovalSummary;
  decisions: AgentApprovalDecision[];
};

export type AgentApprovalPreview = {
  detail: AgentApprovalDetail;
  capabilityCode: string;
  capabilityVersion: string;
  requesterType: AgentPrincipalType;
  requesterId?: string;
  arguments: unknown;
  argumentsAvailable: boolean;
  previewTruncated: boolean;
  canDecide: boolean;
  decisionUnavailableReason?: string;
};

export type AgentApprovalPage = {
  items: AgentApprovalSummary[];
  nextApprovalId?: string;
};

export type AgentApprovalDecisionResult = {
  detail: AgentApprovalDetail;
  changed: boolean;
  idempotentReplay: boolean;
};

export type AgentUsageSummary = {
  rows: AgentUsageRow[];
};

export type AgentUsageRow = {
  definitionId?: string;
  capability?: {
    code: string;
    version: number;
  };
  usageCode: string;
  budgetUnit: AgentBudgetUnit;
  totalAmount: string;
  entryCount: string;
};

export type AgentPolicy = {
  policyId?: string;
  platform: boolean;
  targetScope?: AgentPolicyScope;
  scopeRefId?: string;
  policyCode: string;
  policyVersion: number;
  status: AgentPolicyStatus;
  content: AgentPolicyContent;
  createdBy?: string;
  createdAt?: string;
  activatedBy?: string;
  activatedAt?: string;
  retiredBy?: string;
  retiredAt?: string;
  versionNo: string;
};

export type AgentPolicyContent = {
  executionEnabled: boolean;
  maxModelTurns: string;
  maxToolCalls: string;
  maxWriteActions: string;
  maxWallClockMillis: string;
  maxInputTokens: string;
  maxOutputTokens: string;
  maxOutputBytes: string;
  minimumRiskLevel: AgentCapabilityRiskLevel;
  minimumApprovalMode: AgentApprovalMode;
};

export type AgentPolicyPage = {
  items: AgentPolicy[];
  nextPolicyId?: string;
};

export type CreateAgentDefinitionRequest = {
  metadataScope: AgentMetadataScope;
  code: string;
  name: string;
  description?: string;
};

export type CreateAgentReleaseRequest = {
  metadataScope: AgentMetadataScope;
  systemInstruction: string;
  modelProfileCode: string;
  inputMessageClassification: AgentDataClassification;
  outputMessageClassification: AgentDataClassification;
  outputSchema: unknown;
  retentionPolicy: AgentRetentionPolicy;
  timingPolicy: AgentTimingPolicy;
  capabilityRefs: Array<{ capabilityCode: string; capabilityVersion: number }>;
  skillRefs: Array<{ skillCode: string; releaseNo: number }>;
  audiences: string[];
  allowedPrincipalTypes: AgentPrincipalType[];
  allowedAuthenticationMethods: AgentAuthenticationMethod[];
  maxModelTurns: number;
  maxToolCalls: number;
  maxWriteActions: number;
  maxWallClockMillis: string;
  maxInputTokens: string;
  maxOutputTokens: string;
  maxOutputBytes: string;
  minimumRiskLevel: AgentCapabilityRiskLevel;
  minimumApprovalMode: AgentApprovalMode;
  idempotencyKey: string;
};

export type PublishAgentReleaseRequest = {
  metadataScope: AgentMetadataScope;
  expectedVersionNo: string;
};

export type PutAgentAliasRequest = {
  metadataScope: AgentMetadataScope;
  releaseId: string;
  expectedVersionNo: string;
};

export type CreateAgentSkillDefinitionRequest = {
  metadataScope: AgentMetadataScope;
  code: string;
  name: string;
  description?: string;
};

export type CreateAgentSkillReleaseRequest = {
  metadataScope: AgentMetadataScope;
  body: string;
  resourceRefs: unknown;
  applicability: unknown;
  skillRefs: Array<{ skillCode: string; releaseNo: number }>;
  capabilityRefs: Array<{ capabilityCode: string; capabilityVersion: number }>;
  idempotencyKey: string;
};

export type ChangeAgentSkillReleaseStatusRequest = {
  metadataScope: AgentMetadataScope;
  expectedVersionNo: string;
};

export type CreateAgentMcpConnectionRequest = {
  code: string;
  name: string;
  description?: string;
  transport: AgentMcpTransport;
  endpointUri: string;
  credentialBindings: AgentMcpCredentialSelection[];
  egressPolicy: unknown;
};

export type UpdateAgentMcpConnectionRequest = {
  name: string;
  description?: string;
  transport: AgentMcpTransport;
  endpointUri: string;
  credentialBindings?: AgentMcpCredentialSelection[];
  egressPolicy?: unknown;
  expectedVersionNo: string;
};

export type StageAgentMcpToolRequest = {
  snapshotId: string; toolName: string; capabilityCode: string; capabilityName: string; capabilityVersion: number;
  requiredPermissions: string[]; riskLevel: AgentCapabilityRiskLevel; minimumApprovalMode: AgentApprovalMode;
  idempotencyMode: AgentCapabilityIdempotencyMode; dataClassification: AgentDataClassification;
  timeoutMillis: string; maxInputBytes: string; maxOutputBytes: string;
};
export type AgentMcpToolCandidate = {
  capabilityVersionId: string; capabilityId: string; capabilityCode: string; capabilityVersion: number;
  status: 'STAGED'; contentHash: string;
};

export type CreateAgentThreadRequest = {
  definitionId: string;
  aliasCode?: string;
  idempotencyKey: string;
};

export type CreateAgentThreadRunRequest = {
  content: unknown;
  idempotencyKey: string;
};

export type DecideAgentApprovalRequest = {
  decisionEventId: string;
  safeReason: string;
};

export type PutAgentPolicyRequest = {
  executionEnabled: boolean;
  maxModelTurns: number;
  maxToolCalls: number;
  maxWriteActions: number;
  maxWallClockMillis: string;
  maxInputTokens: string;
  maxOutputTokens: string;
  maxOutputBytes: string;
  minimumRiskLevel: AgentCapabilityRiskLevel;
  minimumApprovalMode: AgentApprovalMode;
  expectedVersion: string;
};
