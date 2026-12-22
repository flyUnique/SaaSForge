import type {
  AgentApprovalMode,
  AgentAuthenticationMethod,
  AgentCapabilityRiskLevel,
  AgentCapability,
  AgentDataClassification,
  AgentMetadataScope,
  AgentPrincipalType,
  AgentReleaseDetail,
  AgentRunStatus,
  AgentModelProfile
} from '../agent/types';

export type AgentStudioSaveState = 'idle' | 'dirty' | 'saving' | 'saved' | 'failed' | 'conflict';

export type AgentStudioCapabilityBinding = {
  capabilityVersionId: string;
  capabilityRef: { capabilityCode: string; capabilityVersion: number };
  riskLevel: AgentCapabilityRiskLevel;
  minimumApprovalMode: AgentApprovalMode;
};

export type AgentStudioSkillBinding = {
  skillReleaseId: string;
  skillRef: { skillCode: string; releaseNo: number };
  contentHash: string;
};

export type AgentStudioDraftContent = {
  modelProfileCode?: string;
  modelParameterOverrides: Record<string, string | number | boolean>;
  systemInstruction: string;
  inputMessageClassification: AgentDataClassification;
  outputMessageClassification: AgentDataClassification;
  outputSchema: Record<string, unknown>;
  retentionPolicy: {
    messageContent: string;
    toolArguments: string;
    toolResult: string;
    approvalFrozenArguments: string;
  };
  timingPolicy: { approvalTtl: string };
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
  conversationExperience: {
    avatarFileId?: string;
    prologue: string;
    suggestedQuestions: string[];
    suggestReplies: boolean;
  };
  capabilityBindings: AgentStudioCapabilityBinding[];
  skillBindings: AgentStudioSkillBinding[];
};

export type AgentStudioDraft = {
  draftId?: string;
  definitionId: string;
  metadataScope: AgentMetadataScope;
  persisted: boolean;
  baseReleaseId?: string;
  content: AgentStudioDraftContent;
  materializedReleaseId?: string;
  materializedDraftVersionNo?: string;
  materializedContentHash?: string;
  versionNo: string;
  updatedAt?: string;
};

export type AgentStudioShell = {
  studioAvailable: boolean;
  previewAvailable: boolean;
  definition: {
    definitionId: string;
    code: string;
    name: string;
    description?: string;
    metadataScope: AgentMetadataScope;
    status: string;
    lastReleaseNo: number;
    versionNo: string;
  };
  draft: {
    persisted: boolean;
    draftId?: string;
    baseReleaseId?: string;
    safeSummary: Record<string, unknown>;
    materializedReleaseId?: string;
    materializedDraftVersionNo?: string;
    materializedContentHash?: string;
    versionNo: string;
    updatedAt?: string;
  };
  published?: {
    aliasId: string;
    aliasCode: string;
    releaseId: string;
    aliasVersionNo: string;
  };
  permissions: {
    canManage: boolean;
    canPreview: boolean;
    canPublish: boolean;
  };
};

export type AgentStudioValidationIssue = {
  section: string;
  path: string;
  code: string;
  message: string;
};

export type AgentStudioValidation = {
  valid: boolean;
  issues: AgentStudioValidationIssue[];
};

export type AgentStudioMaterializedRelease = {
  releaseId: string;
  releaseNo: number;
  contentHash: string;
  draftVersionNo: string;
  reused: boolean;
};

export type AgentStudioPublishResult = {
  releaseId: string;
  releaseNo: number;
  contentHash: string;
  aliasCode: string;
  aliasId: string;
  aliasVersionNo: string;
};

export type AgentStudioCopyResult = {
  definitionId: string;
  draftId: string;
  draftVersionNo: string;
};

export type AgentStudioSkillResource = {
  definitionId: string;
  releaseId: string;
  skillCode: string;
  skillName: string;
  releaseNo: number;
  contentHash: string;
  metadataScope: AgentMetadataScope;
  available: boolean;
};

export type AgentStudioResourceCatalog = {
  models: AgentModelProfile[];
  capabilities: AgentCapability[];
  skills: AgentStudioSkillResource[];
  boundSkills: AgentStudioSkillResource[];
  nextCapabilityVersionId?: string;
  nextSkillDefinitionId?: string;
};

export type AgentStudioVersionHistory = {
  definitionId: string;
  releases: AgentReleaseDetail[];
  aliases: Array<{
    aliasId: string;
    definitionId: string;
    aliasCode: string;
    releaseId: string;
    status: string;
    versionNo: string;
    createdAt?: string;
    updatedAt?: string;
  }>;
};

export type AgentStudioPreviewRun = {
  threadId: string;
  inputMessageId: string;
  runId: string;
  asyncJobId?: string;
  messageSequence: string;
  status: AgentRunStatus;
  threadCreated: boolean;
  idempotentReplay: boolean;
};

export type AgentStudioSchedule = {
  bindingId: string;
  scheduleId: string;
  definitionId: string;
  name: string;
  aliasName: string;
  cronExpression: string;
  timezone: string;
  status: 'ENABLED' | 'DISABLED';
  nextTriggerAt?: string;
  lastTriggerAt?: string;
  inputSummary: Record<string, unknown>;
};

export type AgentPromptOptimization = {
  invocationId: string;
  optimizedPrompt: string;
  explanation?: unknown;
  idempotent: boolean;
};

export type SaveAgentStudioDraftRequest = {
  expectedVersionNo: string;
  mutationId: string;
  avatarFileCode?: string;
  clearAvatar?: boolean;
  content: AgentStudioDraftContent;
};
