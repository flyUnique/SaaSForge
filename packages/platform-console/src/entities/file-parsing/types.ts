import type { FileParseFlowDefinition } from './toolFlowTypes';
export const fileParseRequestStatuses = [
  'CREATED',
  'PROCESSING',
  'WAITING_CALLBACK',
  'WAITING_CONFIRMATION',
  'CANDIDATE_READY',
  'PARTIALLY_READY',
  'ACCEPTED',
  'PARTIALLY_ACCEPTED',
  'REJECTED',
  'CANCELLED',
  'FAILED'
] as const;

export type FileParseRequestStatus = (typeof fileParseRequestStatuses)[number];

export const fileParseProfileStatuses = [
  'DRAFT',
  'ACTIVE',
  'DISABLED'
] as const;

export type FileParseProfileStatus = (typeof fileParseProfileStatuses)[number];

export const fileParseProfileVersionStatuses = [
  'DRAFT',
  'PUBLISHED',
  'RETIRED'
] as const;

export type FileParseProfileVersionStatus = (typeof fileParseProfileVersionStatuses)[number];

export const fileParseStageCodes = [
  'INPUT_VALIDATE',
  'PREPROCESS',
  'INITIALIZE',
  'PREPARSE',
  'ROUTE',
  'EXTRACT',
  'CLEAN',
  'NORMALIZE',
  'MAP',
  'AGGREGATE',
  'BUSINESS_MATCH',
  'BUSINESS_VALIDATE',
  'BUILD_CANDIDATE'
] as const;

export type FileParseStageCode = (typeof fileParseStageCodes)[number];

export type FileParseJsonObject = Record<string, unknown>;

export const fileParseCandidateItemStates = [
  'DRAFT',
  'READY',
  'ACCEPTED',
  'REJECTED',
  'FAILED'
] as const;

export type FileParseCandidateItemState = (typeof fileParseCandidateItemStates)[number];

export const fileParseCheckpointStates = [
  'OPEN',
  'CONFIRMED',
  'REJECTED',
  'EXPIRED',
  'CANCELLED'
] as const;

export type FileParseCheckpointState = (typeof fileParseCheckpointStates)[number];

export const fileParseCheckpointTypes = [
  'GROUP_CONFIRMATION',
  'RISK_CONFIRMATION',
  'INPUT_FIX_REQUIRED',
  'MANUAL_CONTINUE',
  'ROUTE_CONFIRMATION'
] as const;

export type FileParseCheckpointType = (typeof fileParseCheckpointTypes)[number];

export const fileParseStageReceiptStatuses = [
  'PREPARED',
  'DEFERRED',
  'DISPATCH_PENDING',
  'WAITING_CALLBACK',
  'WAITING_NODES',
  'WAITING_CONFIRMATION',
  'SUCCEEDED',
  'FAILED',
  'CANCELLED'
] as const;

export type FileParseStageReceiptStatus = (typeof fileParseStageReceiptStatuses)[number];

export type FileParseInputPolicy = {
  allowedContentTypes: string[];
  maxBytes: number;
  maxPages: number;
  maxPixelsPerPage: number;
};

export type FileParseStageDefinition = {
  stageCode: FileParseStageCode;
  processorCode: string;
  processorVersion: string;
  routePolicyCode: string;
  weight: number;
  skipped: boolean;
  safeParameters: FileParseJsonObject;
  /** Exact source-backed logical Flow; excluded from ordinary JSON serialization. */
  flowDefinition?: FileParseFlowDefinition;
};

export type FileParseQualityPolicy = {
  minQualityScore: number;
};

export type FileParseReviewPolicy = {
  required: boolean;
};

export type FileParseRetentionPolicy = {
  intermediateDays: number;
};

export type FileParseProfileDefinitionPayload = {
  businessHandlerCode: string;
  inputPolicy: FileParseInputPolicy;
  stageConfig: FileParseStageDefinition[];
  outputSchema: FileParseJsonObject;
  qualityPolicy: FileParseQualityPolicy;
  reviewPolicy: FileParseReviewPolicy;
  retentionPolicy: FileParseRetentionPolicy;
};

export type FileParseSummaryColumn = {
  key: string;
  title: string;
  width: number;
};

export type FileParseProfileSummary = {
  id: string;
  profileId: string;
  profileCode: string;
  displayName: string;
  businessHandlerCode: string;
  currentVersionId?: string;
  summaryColumns?: FileParseSummaryColumn[];
  status: FileParseProfileStatus;
  rowVersionNo: string;
};

export type FileParseProfileVersion = {
  id: string;
  profileVersionId: string;
  profileId: string;
  profileCode: string;
  versionNo: number;
  businessHandlerCode: string;
  status: FileParseProfileVersionStatus;
  inputPolicy: FileParseInputPolicy;
  stageConfig: FileParseStageDefinition[];
  outputSchema: FileParseJsonObject;
  qualityPolicy: FileParseQualityPolicy;
  reviewPolicy: FileParseReviewPolicy;
  retentionPolicy: FileParseRetentionPolicy;
  contentHash: string;
  rowVersionNo: string;
};

export type FileParseProfileDetail = FileParseProfileSummary & {
  currentVersion?: FileParseProfileVersion;
  draftVersion?: FileParseProfileVersion;
  versions: FileParseProfileVersion[];
};

export type CreateFileParseProfilePayload = {
  profileCode: string;
  displayName: string;
} & FileParseProfileDefinitionPayload;

export type SaveFileParseProfileDraftPayload = FileParseProfileDefinitionPayload & {
  expectedVersionNo: string;
};

export type FileParseProfileValidationResult = {
  valid: boolean;
  errors: string[];
};

export type FileParseDebugDemoProfile = {
  profileCode: string;
  displayName: string;
  businessHandlerCode: string;
  versionNo: number;
  profileVersionId?: string;
  status: string;
};

export type SubmitFileParseDebugRequestPayload = {
  profileCode: string;
  bizType: string;
  bizId: string;
  files: Array<{
    fileCode: string;
    clientFileId?: string;
    bizRole: string;
  }>;
  idempotencyKey: string;
  priority?: number;
};

export type FileParseDebugSubmissionResult = {
  requestId: string;
  asyncJobId: string;
  profileVersionId: string;
  status: FileParseRequestStatus;
  reusedExisting: boolean;
};

export type FileParseRequestRecord = {
  id: string;
  requestId: string;
  profileCode: string;
  bizType: string;
  bizId: string;
  inputFileCode?: string;
  status: FileParseRequestStatus;
  inputItemCount: number;
  artifactCount: number;
  groupCount: number;
  candidateItemCount: number;
  blockingIssueCount: number;
  warningIssueCount: number;
  qualityScore?: number;
  issueCount?: number;
  safeSummary: FileParseJsonObject;
  artifacts: FileParseArtifact[];
  groups: FileParseGroup[];
  issues: FileParseIssue[];
  stageTimeline: FileParseStageTimelineItem[];
  timingAnalysis?: FileParseTimingAnalysis;
  activeCheckpointId?: string;
  retryEligible: boolean;
  cancelEligible: boolean;
  detailStatusRevealed: boolean;
  asyncJobId: string;
  createdAt: string;
  candidateReadyAt?: string;
  terminalAt?: string;
  versionNo: string;
};

export type FileParseArtifact = {
  artifactId: string;
  inputItemId?: string;
  stageReceiptId?: string;
  artifactRole: string;
  fileCode: string;
  contentType: string;
  sizeBytes: number;
  checksumSha256: string;
  pageIndex?: number;
  pageLabel?: string;
  width?: number;
  height?: number;
  groupable: boolean;
  restricted: boolean;
  safeSummary: FileParseJsonObject;
  createdAt: string;
};

export type FileParseGroup = {
  groupId: string;
  groupCode: string;
  groupType: string;
  groupOrder: number;
  state: string;
  confidence?: number;
  safeSummary: FileParseJsonObject;
  createdAt: string;
  updatedAt: string;
};

export type FileParseIssue = {
  issueId: string;
  stageReceiptId?: string;
  groupId?: string;
  candidateItemId?: string;
  artifactId?: string;
  issueCode: string;
  severity: string;
  blocking: boolean;
  retryable: boolean;
  safeMessage: string;
  raisedAt: string;
};

export type FileParseStageTimelineItem = {
  receiptId: string;
  stageCode: FileParseStageCode;
  stageOrder: number;
  processorCode: string;
  processorVersion: string;
  stageAttempt: number;
  jobAttempt: number;
  executionTarget: FileParseExecutionTarget;
  invocationCode: string;
  status: FileParseStageReceiptStatus;
  errorCode?: string;
  retryable: boolean;
  callbackDeadline?: string;
  createdAt: string;
  dispatchedAt?: string;
  completedAt?: string;
  safeMetrics: FileParseJsonObject;
  durationMs: number;
};

export type FileParseStageTiming = {
  stageCode: FileParseStageCode;
  attemptCount: number;
  elapsedMs: number;
  latestStatus: FileParseStageReceiptStatus;
};

export type FileParseTimingAnalysis = {
  calculatedAt: string;
  parseElapsedMs: number;
  lifecycleElapsedMs: number;
  stageElapsedMs: number;
  interStageWaitMs: number;
  slowestStageCode?: FileParseStageCode;
  slowestStageElapsedMs: number;
  stages: FileParseStageTiming[];
};

export type FileParseCandidateItem = {
  candidateItemId: string;
  requestId: string;
  resultId?: string;
  groupId?: string;
  itemCode: string;
  schemaVersion: string;
  state: FileParseCandidateItemState;
  candidateDigest: string;
  qualityScore?: number;
  issueCount: number;
  blockingIssueCount: number;
  safeSummary: FileParseJsonObject;
  versionNo: string;
  createdAt: string;
  updatedAt: string;
};

export type FileParseCandidateItemDetail = FileParseCandidateItem & {
  candidate: unknown;
};

export type FileParseReviewDecision = {
  reviewId: string;
  requestId: string;
  resultId?: string;
  candidateItemId?: string;
  decision: 'ACCEPTED' | 'REJECTED';
  reviewerId: string;
  businessResultType?: string;
  businessResultId?: string;
  businessResultCode?: string;
  reviewedAt: string;
};

export type FileParseOperationResult = {
  requestId: string;
  status: FileParseRequestStatus;
  asyncJobId: string;
  asyncJobStatus: string;
  retryEligible: boolean;
  cancelEligible: boolean;
};

export type FileParseStageOperationResult = {
  requestId: string;
  stageCode: FileParseStageCode;
  asyncJobId: string;
  asyncJobStatus: string;
  accepted: boolean;
};

export type FileParseCheckpoint = {
  checkpointId: string;
  requestId: string;
  asyncJobId: string;
  stageCode: FileParseStageCode;
  stageOrder: number;
  stageAttempt: number;
  state: FileParseCheckpointState;
  safeSummary: FileParseJsonObject;
  versionNo: string;
  deadlineAt?: string;
  createdAt: string;
  resolvedByType?: string;
  resolvedById?: string;
  resolvedByRef?: string;
  resolvedAt?: string;
} & ({
  checkpointType: 'ROUTE_CONFIRMATION';
  stageCode: 'ROUTE';
  routeChoices: FileParseRouteChoice[];
} | {
  checkpointType: Exclude<FileParseCheckpointType, 'ROUTE_CONFIRMATION'>;
});

export type FileParseRouteChoice = {
  groupId: string;
  routeCodes: string[];
};

export type ConfirmFileParseRoutePayload = {
  checkpointId: string;
  checkpointVersionNo: string;
  selectedRoutes: Record<string, string>;
  reason: string;
};

export type ConfirmFileParseCheckpointPayload = {
  checkpointId: string;
  checkpointVersionNo: string;
  confirmedGroups: Array<{
    groupCode: string;
    artifactIds: string[];
  }>;
  confirmedArtifactOrder?: string[];
  riskAcknowledgements?: string[];
  comment?: string;
};

export type RejectFileParseCheckpointPayload = {
  checkpointId: string;
  checkpointVersionNo: string;
  reasonCode: string;
  reason: string;
};

export type AcceptFileParseCandidateItemPayload = {
  candidateItemVersionNo: string;
  candidateDigest: string;
  reviewedCandidate: unknown;
};

export type RejectFileParseCandidateItemPayload = {
  candidateItemVersionNo: string;
  candidateDigest: string;
  reasonCode: string;
  reason: string;
};

export type DeleteFileParseCandidateItemPayload = {
  candidateItemVersionNo: string;
  candidateDigest: string;
};

export type BulkDeleteFileParseCandidateItemsPayload = {
  items: Array<{
    candidateItemId: string;
    candidateItemVersionNo: string;
    candidateDigest: string;
  }>;
};

export const deleteFileParseCandidateItemBlockedReasons = [
  'NOT_FOUND',
  'REQUEST_NOT_OPEN',
  'VERSION_CHANGED',
  'DIGEST_CHANGED',
  'ALREADY_REVIEWED',
  'UPDATE_CONFLICT'
] as const;

export type DeleteFileParseCandidateItemBlockedReason =
  (typeof deleteFileParseCandidateItemBlockedReasons)[number];

export type DeleteFileParseCandidateItemsResult = {
  deletedIds: string[];
  skippedIds: string[];
  blockedItems: Array<{
    candidateItemId: string;
    reason: DeleteFileParseCandidateItemBlockedReason;
  }>;
};

export const fileParseExecutionTargets = [
  'IN_PROCESS',
  'MANAGED_FUNCTION',
  'SANDBOX'
] as const;

export type FileParseExecutionTarget = (typeof fileParseExecutionTargets)[number];

export type FileParseBusinessHandlerOption = {
  handlerCode: string;
};

export type FileParseProcessorOption = {
  processorCode: string;
  processorVersion: string;
  stageCode: FileParseStageCode;
  allowedTargets: FileParseExecutionTarget[];
  skippable: boolean;
  safeParameterSchema: FileParseJsonObject;
};

export type FileParseRoutePolicyOption = {
  policyCode: string;
};

export type FileParseCapabilityCatalog = {
  businessHandlers: FileParseBusinessHandlerOption[];
  processors: FileParseProcessorOption[];
  routePolicies: FileParseRoutePolicyOption[];
  contentTypes: string[];
};
export type * from './debugTypes';
