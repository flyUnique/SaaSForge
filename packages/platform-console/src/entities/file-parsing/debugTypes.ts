import type { JsonSourceNode } from '../../shared/utils/jsonSource';

/** FileParseDebugReuseService accepts a predecessor only below this depth. */
export const fileParseDebugMaxReuseDepth = 8;

export type FileParseDebugMode = 'RULE_REPLAY' | 'PARSE_COMPARE';
export type FileParseDebugSide = 'CANDIDATE' | 'BASELINE';
export type FileParseDebugTargetKind = 'PUBLISHED' | 'DRAFT_SNAPSHOT';
export type FileParseDebugRunState = 'PENDING' | 'RUNNING' | 'WAITING_NODES' | 'WAITING_RESOURCE' | 'COMPLETED' | 'CANCELLED' | 'ERROR';
export type FileParseDebugCaseState = 'PENDING' | 'RUNNING' | 'WAITING_NODES' | 'WAITING_RESOURCE' | 'PASS' | 'FAIL' | 'ERROR' | 'CANCELLED';
export type FileParseDebugCase = {
  caseId: string; code: string; description: string; tags: string[]; currentRevisionId: string | null;
  archived: boolean; versionNo: string; createdAt: string; updatedAt: string;
};
export type FileParseDebugCaseInput = { code: string; description: string; tags: string[] };
export type FileParseDebugSourceSelection = {
  sourceRequestId: string;
  roots: Array<{ groupId: string | null; rootCode: string | null; pageArtifactIds: string[]; replayArtifactIds: string[] }>;
};
export type FileParseGoldenAssertions = {
  ignoredPaths: string[];
  /** Exact nonnegative JSON number tokens, serialized as numbers, NEVER as JSON strings. */
  decimalTolerances: Record<string, string>;
  arrayKeys: Record<string, string>; requiredPaths: string[]; absentPaths: string[]; canonicalDatePaths: string[];
  expectedErrorCode: string | null; maximumDifferences: number;
  expectedPageCount: number | null; expectedCandidateCount: number | null;
};
export type FileParseDebugRevision = {
  revisionId: string; caseId: string; revisionNo: number; previousRevisionId: string | null;
  source: FileParseDebugSourceSelection; sourceDigest: string; expectedDigest: string;
  assertions: FileParseGoldenAssertions; actionAt: string;
};
export type AppendFileParseDebugRevision = {
  expectedVersion: string; source: FileParseDebugSourceSelection; captureMode: FileParseDebugMode;
  /** Any legal JSON root as source text. Keep this separate from metadata serialization. */
  expected: string; assertions: FileParseGoldenAssertions;
};
export type FileParseDebugTemplate = { useCaseCode: string; templateId: string; metadataScope: 'APP' | 'TENANT' };
export type FileParseDebugTargetSelection = {
  side: FileParseDebugSide; kind: FileParseDebugTargetKind; versionId: string;
  rowVersion: string; contentHash: string; templates: FileParseDebugTemplate[];
};
export type SubmitFileParseDebugRun = {
  idempotencyKey: string; mode: FileParseDebugMode;
  cases: Array<{ revisionId: string; targets: FileParseDebugTargetSelection[] }>;
};
export type FileParseDebugFrozenTarget = {
  side: FileParseDebugSide; kind: FileParseDebugTargetKind; profileId: string;
  versionId: string; rowVersion: string; contentHash: string; planDigest: string;
};
export type FileParseDebugRun = {
  runId: string; asyncJobId: string; mode: FileParseDebugMode; state: FileParseDebugRunState; frozenDigest: string;
  resumeFromRunId: string | null; reuseDepth: number; caseCount: number; passCount: number; failCount: number;
  errorCount: number; cancelledCount: number; outputBytes: string;
  createdAt: string; deadline: string; completedAt: string | null;
  selections: Array<{ caseOrder: number; revisionId: string; sourceRequestId: string; targets: FileParseDebugFrozenTarget[] }>;
};
export type FileParseDebugRunCase = {
  runCaseId: string; revisionId: string; caseOrder: number; state: FileParseDebugCaseState; attempt: number;
  nextRunAt: string | null; reusedFromRunCaseId: string | null; outputBytes: string; resultAvailable: boolean; errorCode: string | null;
};
export type FileParseDebugRunSnapshot = { run: FileParseDebugRun; cases: FileParseDebugRunCase[] };
export type FileParseGoldenValueKind = 'MISSING' | 'NULL' | 'STRING' | 'NUMBER' | 'BOOLEAN' | 'OBJECT' | 'ARRAY';
/** UNRECORDED is a read-only interpretation of a versionless historical document, never a wire kind. */
export type FileParseGoldenDifferenceValueKind = FileParseGoldenValueKind | 'UNRECORDED';
export type FileParseGoldenDifference = {
  path: string; reason: string; expected: JsonSourceNode; actual: JsonSourceNode;
  expectedKind: FileParseGoldenDifferenceValueKind; actualKind: FileParseGoldenDifferenceValueKind;
};
export type FileParseGoldenComparison = {
  status: 'PASS' | 'FAIL' | 'ERROR'; truncated: boolean; errorCode: string | null;
  differences: FileParseGoldenDifference[];
};
export type FileParseDebugDiff = {
  schemaVersion?: 'file-parse-debug-diff/v2';
  candidateGolden: FileParseGoldenComparison;
  baselineGolden?: FileParseGoldenComparison; baselineCandidate?: FileParseGoldenComparison;
};
export type FileParseDebugOutcome = {
  completeness: 'PARTIAL_DEBUG' | 'COMPLETE_SELECTED_ROOTS';
  candidates: Array<{ rootCode: string; sourceGroupId: string | null; sourceRefs: string[]; value: JsonSourceNode; evidence: JsonSourceNode }>;
  issues: Array<{ rootCode: string | null; code: string; path: string | null; message: string; blocking: boolean }>;
  transformations: JsonSourceNode; diagnostics: JsonSourceNode;
  decisions: Array<{ rootCode: string; location: string; callLocations: string[]; strategyCode: string | null; state: string; errorCode: string | null }>;
  counts: { pageCount: number; candidateCount: number };
};
export type FileParseDebugOutput = {
  candidate: FileParseDebugOutcome; candidateValue: JsonSourceNode;
  baseline?: FileParseDebugOutcome; baselineValue?: JsonSourceNode;
};

export type FileParseDiagnosticLayer = 'VALUE' | 'ANCHOR' | 'TITLE' | 'SCOPE' | 'EXCLUDED';
export type FileParseDiagnosticBounds = { left: number; top: number; right: number; bottom: number };
export type FileParseDiagnosticAffine = {
  sourceWidth: number; sourceHeight: number; outputWidth: number; outputHeight: number;
  a: number; b: number; c: number; d: number; tx: number; ty: number;
};
export type FileParseDiagnosticStep = {
  kind: 'PREPROCESS' | 'DEBUG_RECIPE'; sourceArtifactId: string; artifactId: string | null; technicalFileId: string | null;
  sourceDigest: string; outputDigest: string; recipeDigest: string; pageIndex: number | null;
  outputToSource: FileParseDiagnosticAffine;
};
export type FileParseDiagnosticGeometry = {
  space: 'SOURCE_NORMALIZED_TOP_LEFT'; artifactId: string; pageIndex: number | null;
  width: number | null; height: number | null; polygon: Array<{ x: number; y: number }>;
  chain: FileParseDiagnosticStep[]; unlocatableReason: string | null;
};
export type FileParseDiagnosticEntry = {
  evidenceArtifactId: string | null; sourceArtifactId: string; rawArtifactId: string | null; debugRawFileId: string | null;
  rulePath: string; ruleDigest: string; target: string; layer: FileParseDiagnosticLayer; reason: string;
  pageId: string | null; frameIndex: number | null; blockId: string | null; providerPath: string | null;
  inputBounds: FileParseDiagnosticBounds | null; geometry: FileParseDiagnosticGeometry;
  rootCode: string | null; location: string; state: string; errorCode: string | null;
};
export type FileParseDiagnosticPage = {
  version: 2; schema: 'layout-diagnostics-v2'; entries: FileParseDiagnosticEntry[];
  offset: number; limit: number; hasMore: boolean; truncated: boolean; truncatedRules: string[];
  contexts: Array<{ rootCode: string | null; location: string; state: string; errorCode: string | null; unitId: string | null; generation: string | null; attempt: number }>;
};
export type FileParseOffsetQuery = { offset?: number; limit?: number };
export type FileParseDiagnosticQuery = FileParseOffsetQuery & {
  rulePath?: string; pageId?: string; layer?: FileParseDiagnosticLayer; ruleDigest?: string;
  originalArtifactId?: string; originalPageIndex?: number; rootCode?: string; location?: string;
};
export type FileParseDiagnosticTimeline = {
  kind: string; id: string | null; code: string | null; state: string; attempt: number;
  classification: string | null; errorCode: string | null; at: string | null; nextRunAt: string | null;
  relatedId: string | null; inputDigest: string | null; strategyCode: string | null; nativeFileId: string | null;
};
export type FileParseDiagnosticTimelinePage = {
  entries: FileParseDiagnosticTimeline[]; offset: number; limit: number; hasMore: boolean; truncated: boolean;
};
export type FileParseFailedDiagnosticEvidence = {
  id: string; tenantId: string; sourceAppId: string; requestId: string; unitId: string; rootUnitCode: string;
  generation: string; attempt: number; planDigest: string; stageReceiptId: string; rawStageReceiptId: string;
  sourceArtifactId: string; rawArtifactId: string; evidenceArtifactId: string;
  sourceDigest: string; rawDigest: string; evidenceDigest: string; failedAt: string; errorCode: string;
  retryable: boolean; failureKind: string; executionReference: string;
};
export type FileParseFailureHistory = { entries: FileParseFailedDiagnosticEvidence[]; nextAfterId: string | null; hasMore: boolean };

/** Current metadata candidates; successful selection still requires server admission. */
export type FileParseDebugSourceRoot = {
  requestId: string; rootUnitId: string; rootCode: string; groupId: string | null;
  groupCode: string | null; groupType: string | null; groupOrder: number; groupState: string | null;
  profileId: string; profileVersionId: string; profileCode: string; profileVersion: number;
  profileContentHash: string; businessHandlerCode: string; unitState: string; generation: string;
  attempt: number; pageCount: number; availability: string;
};
export type FileParseDebugSourcePage = {
  artifactId: string; role: string; inputItemId: string | null; pageIndex: number | null;
  rootOrder: number; groupItemOrder: number; groupItemRole: string | null; contentType: string;
  checksumSha256: string; width: number | null; height: number | null; selectable: boolean; availability: string;
};
export type FileParseDebugSourceReplay = {
  artifactId: string; role: string; pageIndex: number | null; contentType: string; checksumSha256: string;
  producerUnitId: string | null; producerCode: string | null; producerState: string | null;
  pageArtifactIds: string[]; coverageTruncated: boolean; selectable: boolean; availability: string;
};
export type FileParseDebugSourceRoots = {
  requestId: string; mode: FileParseDebugMode; entries: FileParseDebugSourceRoot[];
  nextAfterId: string | null; hasMore: boolean; requiresAdmission: boolean; availability: string;
};
export type FileParseDebugSourceItems = {
  root: FileParseDebugSourceRoot; mode: FileParseDebugMode; pages: FileParseDebugSourcePage[];
  nextPageOffset: number | null; hasMorePages: boolean; replay: FileParseDebugSourceReplay[];
  nextReplayAfterId: string | null; hasMoreReplay: boolean; requiresAdmission: boolean; availability: string;
};
export type FileParseDebugRevisionLifecycle = {
  revisionId: string; caseId: string; isRetired: boolean; retiredAt: string | null;
  caseVersion: string; caseArchived: boolean; currentRevisionId: string | null; isCurrent: boolean;
};
