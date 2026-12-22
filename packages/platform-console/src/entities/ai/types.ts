export type AiInvocationType = 'STRUCTURED_USE_CASE' | 'AGENT_MODEL_TURN';

export type AiInvocationStatus = 'PENDING' | 'RUNNING' | 'SUCCEEDED' | 'FAILED';

export type AiExecutionMode = 'SYNC' | 'ASYNC';

export type AiUseCaseScope = 'APP_SHARED' | 'TENANT_OVERRIDE';

export type AiPromptTemplateStatus = 'DRAFT' | 'ACTIVE' | 'RETIRED';

export type AiUseCaseSummary = {
  useCaseCode: string;
  executionMode: AiExecutionMode;
  modelProfileCode: string;
  activeTemplateVersion: number;
  enabled: boolean;
  scope: AiUseCaseScope;
  hasTenantOverride: boolean;
};

export type AiUseCaseSnapshot = {
  useCaseCode: string;
  executionMode: AiExecutionMode;
  allowRawInput: boolean;
  requiredSensitivePermission?: string;
  modelProfileCode: string;
  activeTemplateVersion: number;
  enabled: boolean;
  versionNo: string;
  createdAt: string;
  updatedAt: string;
};

export type AiPromptTemplateSnapshot = {
  templateVersion: number;
  systemPromptTemplate: string;
  userPromptTemplate: string;
  variableSchemaJson: string;
  outputJsonSchema: string;
  temperature: string;
  maxOutputTokens: number;
  status: AiPromptTemplateStatus;
  versionNo: string;
  createdAt: string;
  updatedAt: string;
};

export type AiUseCaseDetail = {
  useCaseCode: string;
  sharedUseCase?: AiUseCaseSnapshot;
  tenantUseCase?: AiUseCaseSnapshot;
  sharedTemplates: AiPromptTemplateSnapshot[];
  tenantTemplates: AiPromptTemplateSnapshot[];
};

export type AiModelProfileSummary = {
  code: string;
  providerCode: string;
  modelName: string;
  inputModalities: Array<'TEXT' | 'IMAGE' | 'AUDIO'>;
  maxInputTokens: number;
  maxOutputTokens: number;
};

export type AiUseCaseOwnerScope = 'APP' | 'TENANT';

export type CreateAiUseCasePayload = Omit<SaveAiUseCaseDraftPayload,
  'expectedUseCaseVersionNo' | 'expectedTemplateVersionNo'> & {
  ownerScope: AiUseCaseOwnerScope;
  useCaseCode: string;
};

export type SaveAiUseCaseDraftPayload = {
  executionMode: AiExecutionMode;
  allowRawInput: boolean;
  requiredSensitivePermission?: string;
  modelProfileCode: string;
  systemPromptTemplate: string;
  userPromptTemplate: string;
  variableSchemaJson: string;
  outputJsonSchema: string;
  temperature: string;
  maxOutputTokens: number;
  expectedUseCaseVersionNo: string;
  expectedTemplateVersionNo: string;
};

export type AiInvocation = {
  invocationId: string;
  invocationType: AiInvocationType;
  useCaseCode?: string;
  bizType?: string;
  bizId?: string;
  templateVersion?: number;
  providerCode: string;
  modelName: string;
  asyncJobId?: string;
  providerRequestId?: string;
  providerErrorCode?: string;
  resultSummaryPayload: string;
  result?: string;
  request?: string;
  requestStatus?: 'AVAILABLE' | 'REDACTED' | 'EXPIRED' | 'UNAVAILABLE';
  status: AiInvocationStatus;
  attemptCount: number;
  leaseExpiresAt?: string;
  nextAttemptAt?: string;
  lastAttemptAt?: string;
  retentionExpiresAt?: string;
  createdAt: string;
  completedAt?: string;
  updatedAt?: string;
};

export type AiInvocationAttempt = {
  attemptId: string;
  attemptNo: number;
  status: 'RUNNING' | 'SUCCEEDED' | 'RETRYABLE_FAILED' | 'FAILED' | 'OUTCOME_UNKNOWN';
  providerRequestId?: string;
  safeErrorCode?: string;
  summaryPayload: string;
  startedAt: string;
  finishedAt?: string;
  durationMillis?: number;
};

export type AiInvocationDebug = {
  invocation: AiInvocation;
  contextSnapshotPayload?: string;
  attempts: AiInvocationAttempt[];
};
