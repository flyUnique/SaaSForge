import { parseJsonSchemaSource } from '../utils/jsonSchemaSource';
import { safeContentUrl } from '../utils/safeContentUrl';
import { attachProfileFlowSources, serializeProfileWithFlows } from './fileParsingToolFlowApi';
import type { JsonSourceNode } from '../utils/jsonSource';
import { canonicalJsonSource } from '../utils/canonicalJsonValue';
import { internalId as validateInternalId } from './strictValues';
import { internalId as id, optionalInternalId as optionalId, versionString, longNumber } from './strictValues';
import type {
  AcceptFileParseCandidateItemPayload,
  BulkDeleteFileParseCandidateItemsPayload,
  ConfirmFileParseCheckpointPayload,
  ConfirmFileParseRoutePayload,
  CreateFileParseProfilePayload,
  DeleteFileParseCandidateItemPayload,
  DeleteFileParseCandidateItemsResult,
  FileParseArtifact,
  FileParseBusinessHandlerOption,
  FileParseCandidateItem,
  FileParseCandidateItemDetail,
  FileParseCapabilityCatalog,
  FileParseCheckpoint,
  FileParseDebugDemoProfile,
  FileParseDebugSubmissionResult,
  FileParseGroup,
  FileParseInputPolicy,
  FileParseIssue,
  FileParseJsonObject,
  FileParseOperationResult,
  FileParseProcessorOption,
  FileParseProfileDefinitionPayload,
  FileParseProfileDetail,
  FileParseProfileSummary,
  FileParseProfileValidationResult,
  FileParseProfileVersion,
  FileParseQualityPolicy,
  FileParseRequestRecord,
  FileParseRequestStatus,
  FileParseRetentionPolicy,
  FileParseRouteChoice,
  FileParseReviewDecision,
  FileParseReviewPolicy,
  FileParseRoutePolicyOption,
  FileParseStageDefinition,
  FileParseStageCode,
  FileParseStageOperationResult,
  FileParseStageTimelineItem,
  FileParseTimingAnalysis,
  RejectFileParseCandidateItemPayload,
  RejectFileParseCheckpointPayload,
  SaveFileParseProfileDraftPayload,
  SubmitFileParseDebugRequestPayload
} from '../../entities/file-parsing/types';
import {
  deleteFileParseCandidateItemBlockedReasons,
  fileParseCandidateItemStates,
  fileParseCheckpointStates,
  fileParseCheckpointTypes,
  fileParseExecutionTargets,
  fileParseProfileStatuses,
  fileParseProfileVersionStatuses,
  fileParseRequestStatuses,
  fileParseStageReceiptStatuses,
  fileParseStageCodes
} from '../../entities/file-parsing/types';
import { requestBlob, requestJson, requestJsonSource } from './httpClient';
import { setOptionalTextParam } from './queryParams';
import type {
  AppendFileParseDebugRevision, FileParseDebugCaseInput, FileParseDebugSide, FileParseDebugMode,
  FileParseDiagnosticQuery, FileParseOffsetQuery, SubmitFileParseDebugRun
} from '../../entities/file-parsing/debugTypes';
import {
  parseFileParseDebugSourceRoots, parseFileParseDebugSourceItems, parseFileParseDebugRevisionLifecycle,
  parseDebugList, parseFileParseDebugCase, parseFileParseDebugRevision, parseFileParseDebugRun, parseFileParseDebugRunSnapshot,
  parseFileParseDebugRunCase, parseFileParseDebugSourceList, parseFileParseDebugDiff, parseFileParseDebugOutput,
  parseFileParseDiagnosticPage, parseFileParseDiagnosticTimeline, parseFileParseFailureHistory,
  serializeFileParseDebugRevision, serializeFileParseDebugRun, parseFileParseDemoReference
} from './fileParsingDebugContract';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import type { PageQuery, PageResult } from './pageTypes';

export type ListFileParseRequestsQuery = PageQuery & {
  profileCode: string;
  keyword?: string;
};

export type FileParseArtifactPreviewUrl = {
  requestId: string; artifactId: string; fileCode: string; url: string;
  filename: string; contentType: string; expiresAt: string;
};

export async function getFileParseCapabilityCatalog(): Promise<FileParseCapabilityCatalog> {
  const source = await requestJsonSource('/file-parsing/catalog');
  const catalog = parseCapabilityCatalog(JSON.parse(source.literal));
  return {
    ...catalog,
    processors: catalog.processors.map((processor, index) => ({
      ...processor,
      safeParameterSchema: jsonObject(parseJsonSchemaSource(source.children.processors.entries[index]!.value.children.safeParameterSchema!),
        'Invalid file parse processor parameter Schema')
    }))
  };
}

export async function listFileParseProfiles(signal?: AbortSignal): Promise<FileParseProfileSummary[]> {
  return array(await requestJson<unknown>('/file-parsing/profiles', { signal }), 'Invalid file parse profile list')
    .map(parseProfileSummary);
}

export async function ensureFileParseDemoProfile(): Promise<FileParseDebugDemoProfile> {
  return parseDebugDemoProfile(await requestJson<unknown>('/file-parsing/debug/demo-profile', {
    method: 'POST'
  }));
}

export async function getFileParseDemoReference(signal?: AbortSignal) {
  return parseFileParseDemoReference(await requestJsonSource('/file-parsing/debug/demo-profile/reference', debugRead(signal)));
}

export function getFileParseDemoReferenceFile(signal?: AbortSignal) {
  return requestBlob('/file-parsing/debug/demo-profile/reference/file', debugRead(signal));
}

export async function getFileParseProfile(profileCode: string, signal?: AbortSignal): Promise<FileParseProfileDetail> {
  return parseProfileDetailSource(await requestJsonSource(profilePath(profileCode), { signal }));
}

export async function createFileParseProfile(
  payload: CreateFileParseProfilePayload
): Promise<FileParseProfileDetail> {
  return parseProfileDetailSource(await requestJsonSource('/file-parsing/profiles', {
    method: 'POST',
    body: serializeProfileWithFlows(profileDefinitionPayload(payload, {
      profileCode: payload.profileCode,
      displayName: payload.displayName
    }))
  }));
}

export async function createFileParseProfileDraft(profileCode: string): Promise<FileParseProfileDetail> {
  return parseProfileDetailSource(await requestJsonSource(`${profilePath(profileCode)}/draft`, {
    method: 'POST'
  }));
}

export async function saveFileParseProfileDraft(
  profileCode: string,
  payload: SaveFileParseProfileDraftPayload
): Promise<FileParseProfileVersion> {
  return parseProfileVersionSource(await requestJsonSource(`${profilePath(profileCode)}/draft`, {
    method: 'PUT',
    body: serializeProfileWithFlows(profileDefinitionPayload(payload, {
      expectedVersionNo: payload.expectedVersionNo
    }))
  }));
}

export async function validateFileParseProfileDraft(
  profileCode: string
): Promise<FileParseProfileValidationResult> {
  return parseValidationResult(await requestJson<unknown>(`${profilePath(profileCode)}/draft/validate`, {
    method: 'POST'
  }));
}

export async function publishFileParseProfileDraft(
  profileCode: string,
  expectedVersionNo: string
): Promise<FileParseProfileDetail> {
  return parseProfileDetailSource(await requestJsonSource(`${profilePath(profileCode)}/draft/publish`, {
    method: 'POST',
    body: JSON.stringify({ expectedVersionNo })
  }));
}

export async function enableFileParseProfile(
  profileCode: string,
  expectedVersionNo: string
): Promise<FileParseProfileDetail> {
  return parseProfileDetailSource(await requestJsonSource(`${profilePath(profileCode)}/enable`, {
    method: 'POST',
    body: JSON.stringify({ expectedVersionNo })
  }));
}

export async function disableFileParseProfile(
  profileCode: string,
  expectedVersionNo: string
): Promise<FileParseProfileDetail> {
  return parseProfileDetailSource(await requestJsonSource(`${profilePath(profileCode)}/disable`, {
    method: 'POST',
    body: JSON.stringify({ expectedVersionNo })
  }));
}

export async function listFileParseRequests(
  query: ListFileParseRequestsQuery,
  signal?: AbortSignal
): Promise<PageResult<FileParseRequestRecord>> {
  const params = toPageQuerySearchParams(query);
  params.set('profileCode', query.profileCode.trim());
  setOptionalTextParam(params, 'keyword', query.keyword);
  return parsePageResult(
    await requestJson<unknown>(`/file-parsing/requests?${params}`, { signal }),
    parseRequestRecord
  );
}

export async function submitFileParseDebugRequest(
  payload: SubmitFileParseDebugRequestPayload
): Promise<FileParseDebugSubmissionResult> {
  return parseDebugSubmissionResult(await requestJson<unknown>('/file-parsing/debug/requests', {
    method: 'POST',
    body: JSON.stringify({
      profileCode: payload.profileCode,
      bizType: payload.bizType,
      bizId: payload.bizId,
      files: payload.files,
      idempotencyKey: payload.idempotencyKey,
      priority: payload.priority
    })
  }));
}

export async function getFileParseRequest(requestId: string, signal?: AbortSignal): Promise<FileParseRequestRecord> {
  return parseRequestRecord(await requestJson<unknown>(requestPath(requestId), { signal }));
}

export async function createFileParseArtifactPreviewUrl(requestId: string, artifactId: string, signal?: AbortSignal): Promise<FileParseArtifactPreviewUrl> {
  const path = `${requestPath(requestId)}/artifacts/${encodeURIComponent(validateInternalId(artifactId))}/preview-url`;
  const message = 'Invalid file parse artifact preview';
  const raw = object(await requestJson<unknown>(path, { method: 'POST', cache: 'no-store', signal }), message);
  const grant = {
    requestId: id(raw.requestId, message), artifactId: id(raw.artifactId, message), fileCode: text(raw.fileCode, message),
    url: text(raw.url, message), filename: text(raw.filename, message), contentType: text(raw.contentType, message),
    expiresAt: text(raw.expiresAt, message)
  };
  if (grant.requestId !== requestId || grant.artifactId !== artifactId || !safeContentUrl(grant.url)) throw new Error(message);
  const url = new URL(grant.url);
  if (url.username || url.password) throw new Error(message);
  return grant;
}

export async function listFileParseCandidateItems(requestId: string): Promise<FileParseCandidateItem[]> {
  return array(
    await requestJson<unknown>(`${requestPath(requestId)}/candidate-items`),
    'Invalid file parse candidate item list'
  ).map(parseCandidateItem);
}

export async function getFileParseCandidateItem(
  requestId: string,
  candidateItemId: string
): Promise<FileParseCandidateItemDetail> {
  return parseCandidateItemDetail(await requestJson<unknown>(
    `${requestPath(requestId)}/candidate-items/${encodeURIComponent(validateInternalId(candidateItemId))}`,
    { headers: noStoreHeaders() }
  ));
}

export async function acceptFileParseCandidateItem(
  requestId: string,
  candidateItemId: string,
  payload: AcceptFileParseCandidateItemPayload
): Promise<FileParseReviewDecision> {
  return parseReviewDecision(await requestJson<unknown>(
    `${requestPath(requestId)}/candidate-items/${encodeURIComponent(validateInternalId(candidateItemId))}/reviews/accept`,
    {
      method: 'POST',
      body: JSON.stringify(payload)
    }
  ));
}

export async function rejectFileParseCandidateItem(
  requestId: string,
  candidateItemId: string,
  payload: RejectFileParseCandidateItemPayload
): Promise<FileParseReviewDecision> {
  return parseReviewDecision(await requestJson<unknown>(
    `${requestPath(requestId)}/candidate-items/${encodeURIComponent(validateInternalId(candidateItemId))}/reviews/reject`,
    {
      method: 'POST',
      body: JSON.stringify(payload)
    }
  ));
}

export async function deleteFileParseCandidateItem(
  requestId: string,
  candidateItemId: string,
  payload: DeleteFileParseCandidateItemPayload
): Promise<DeleteFileParseCandidateItemsResult> {
  return parseDeleteCandidateItemsResult(await requestJson<unknown>(
    `${requestPath(requestId)}/candidate-items/${encodeURIComponent(validateInternalId(candidateItemId))}`,
    {
      method: 'DELETE',
      body: JSON.stringify(payload)
    }
  ));
}

export async function bulkDeleteFileParseCandidateItems(
  requestId: string,
  payload: BulkDeleteFileParseCandidateItemsPayload
): Promise<DeleteFileParseCandidateItemsResult> {
  return parseDeleteCandidateItemsResult(await requestJson<unknown>(
    `${requestPath(requestId)}/candidate-items/bulk-delete`,
    {
      method: 'POST',
      body: JSON.stringify(payload)
    }
  ));
}

export async function getFileParseCheckpoint(requestId: string): Promise<FileParseCheckpoint | null> {
  const value = await requestJson<unknown>(`${requestPath(requestId)}/checkpoint`);
  return value == null ? null : parseCheckpoint(value);
}

export async function confirmFileParseCheckpoint(
  requestId: string,
  payload: ConfirmFileParseCheckpointPayload
): Promise<FileParseCheckpoint> {
  return parseCheckpoint(await requestJson<unknown>(`${requestPath(requestId)}/checkpoint/confirm`, {
    method: 'POST',
    body: JSON.stringify(payload)
  }));
}

export async function confirmFileParseRoute(
  requestId: string,
  { checkpointId, checkpointVersionNo, selectedRoutes, reason }: ConfirmFileParseRoutePayload
): Promise<FileParseCheckpoint> {
  const confirmed = parseCheckpoint(await requestJson<unknown>(`${requestPath(requestId)}/checkpoint/confirm-route`, {
    method: 'POST',
    body: JSON.stringify({ checkpointId, checkpointVersionNo, selectedRoutes, reason })
  }));
  if (confirmed.checkpointType !== 'ROUTE_CONFIRMATION' || confirmed.state !== 'CONFIRMED'
      || confirmed.requestId !== requestId || confirmed.checkpointId !== checkpointId) {
    throw new Error('Invalid file parse route confirmation result');
  }
  return confirmed;
}

export async function rejectFileParseCheckpoint(
  requestId: string,
  payload: RejectFileParseCheckpointPayload
): Promise<FileParseCheckpoint> {
  return parseCheckpoint(await requestJson<unknown>(`${requestPath(requestId)}/checkpoint/reject`, {
    method: 'POST',
    body: JSON.stringify(payload)
  }));
}

export async function retryFileParseRequest(requestId: string): Promise<FileParseOperationResult> {
  return parseOperationResult(await requestJson<unknown>(`${requestPath(requestId)}/retry`, {
    method: 'POST'
  }));
}

export async function retryFileParseStage(
  requestId: string,
  stageCode: FileParseStageCode
): Promise<FileParseStageOperationResult> {
  return parseStageOperationResult(await requestJson<unknown>(
    `${requestPath(requestId)}/stages/${encodeURIComponent(stageCode)}/retry`,
    { method: 'POST' }
  ));
}

export async function cancelFileParseRequest(requestId: string): Promise<FileParseOperationResult> {
  return parseOperationResult(await requestJson<unknown>(`${requestPath(requestId)}/cancel`, {
    method: 'POST'
  }));
}

function profilePath(profileCode: string) {
  return `/file-parsing/profiles/${encodeURIComponent(profileCode)}`;
}

function requestPath(requestId: string) {
  return `/file-parsing/requests/${encodeURIComponent(validateInternalId(requestId))}`;
}

function noStoreHeaders(): HeadersInit {
  return { 'Cache-Control': 'no-store' };
}

function profileDefinitionPayload<T extends Record<string, unknown>>(
  payload: FileParseProfileDefinitionPayload,
  extra: T
) {
  return {
    ...extra,
    businessHandlerCode: payload.businessHandlerCode,
    inputPolicy: payload.inputPolicy,
    stageConfig: payload.stageConfig,
    outputSchema: payload.outputSchema,
    qualityPolicy: payload.qualityPolicy,
    reviewPolicy: payload.reviewPolicy,
    retentionPolicy: payload.retentionPolicy
  };
}

function parseProfileIdentity(value: unknown): Omit<FileParseProfileSummary, 'summaryColumns'> {
  const raw = object(value, 'Invalid file parse profile identity');
  const profileId = id(raw.profileId, 'Invalid file parse profile identity');
  return {
    id: profileId,
    profileId,
    profileCode: text(raw.profileCode, 'Invalid file parse profile summary'),
    displayName: text(raw.displayName, 'Invalid file parse profile summary'),
    businessHandlerCode: text(raw.businessHandlerCode, 'Invalid file parse profile summary'),
    currentVersionId: optionalId(raw.currentVersionId, 'Invalid file parse profile summary'),
    status: enumValue(raw.status, fileParseProfileStatuses, 'Invalid file parse profile summary'),
    rowVersionNo: versionString(raw.rowVersionNo, 'Invalid file parse profile summary')
  };
}

/** Use the wire representation so comparison preserves raw Flow numbers and ignores response metadata. */
export function canonicalProfileDefinition(definition: FileParseProfileDefinitionPayload) {
  const payload = profileDefinitionPayload(definition, {});
  const inputPolicy = {
    ...payload.inputPolicy, allowedContentTypes: [...payload.inputPolicy.allowedContentTypes].sort()
  };
  return canonicalJsonSource(serializeProfileWithFlows({ ...payload, inputPolicy }));
}

function parseProfileSummary(value: unknown): FileParseProfileSummary {
  const raw = object(value, 'Invalid file parse profile summary');
  return {
    ...parseProfileIdentity(raw),
    summaryColumns: array(raw.summaryColumns, 'Invalid summary columns').map((value) => {
      const column = object(value, 'Invalid summary column');
      return {
        key: text(column.key, 'Invalid summary column key'),
        title: text(column.title, 'Invalid summary column title'),
        width: positiveInteger(column.width, 'Invalid summary column width')
      };
    })
  };
}

function parseProfileVersionSource(source: JsonSourceNode): FileParseProfileVersion {
  return attachProfileFlowSources(parseProfileVersion(JSON.parse(source.literal)), source);
}
function parseProfileDetailSource(source: JsonSourceNode): FileParseProfileDetail {
  const result = parseProfileDetail(JSON.parse(source.literal));
  return { ...result,
    currentVersion: result.currentVersion ? attachProfileFlowSources(result.currentVersion, source.children.currentVersion) : undefined,
    draftVersion: result.draftVersion ? attachProfileFlowSources(result.draftVersion, source.children.draftVersion) : undefined,
    versions: result.versions.map((version,index) => attachProfileFlowSources(version,source.children.versions.entries[index].value))
  };
}

function parseProfileDetail(value: unknown): FileParseProfileDetail {
  const raw = object(value, 'Invalid file parse profile detail');
  return {
    ...parseProfileIdentity(raw),
    currentVersion: optionalProfileVersion(raw.currentVersion),
    draftVersion: optionalProfileVersion(raw.draftVersion),
    versions: array(raw.versions, 'Invalid file parse profile detail').map(parseProfileVersion)
  };
}

function optionalProfileVersion(value: unknown): FileParseProfileVersion | undefined {
  if (value == null) {
    return undefined;
  }
  return parseProfileVersion(value);
}

function parseProfileVersion(value: unknown): FileParseProfileVersion {
  const raw = object(value, 'Invalid file parse profile version');
  const profileVersionId = id(raw.profileVersionId, 'Invalid file parse profile version');
  return {
    id: profileVersionId,
    profileVersionId,
    profileId: id(raw.profileId, 'Invalid file parse profile version'),
    profileCode: text(raw.profileCode, 'Invalid file parse profile version'),
    versionNo: integer(raw.versionNo, 'Invalid file parse profile version'),
    businessHandlerCode: text(raw.businessHandlerCode, 'Invalid file parse profile version'),
    status: enumValue(raw.status, fileParseProfileVersionStatuses, 'Invalid file parse profile version'),
    inputPolicy: parseInputPolicy(raw.inputPolicy),
    stageConfig: array(raw.stageConfig, 'Invalid file parse profile version').map(parseStageDefinition),
    outputSchema: jsonObject(raw.outputSchema, 'Invalid file parse profile version'),
    qualityPolicy: parseQualityPolicy(raw.qualityPolicy),
    reviewPolicy: parseReviewPolicy(raw.reviewPolicy),
    retentionPolicy: parseRetentionPolicy(raw.retentionPolicy),
    contentHash: text(raw.contentHash, 'Invalid file parse profile version'),
    rowVersionNo: versionString(raw.rowVersionNo, 'Invalid file parse profile version')
  };
}

function parseInputPolicy(value: unknown): FileParseInputPolicy {
  const raw = object(value, 'Invalid file parse input policy');
  return {
    allowedContentTypes: array(raw.allowedContentTypes, 'Invalid file parse input policy')
      .map((item) => text(item, 'Invalid file parse input policy')),
    maxBytes: positiveInteger(longNumber(raw.maxBytes), 'Invalid file parse input policy'),
    maxPages: positiveInteger(raw.maxPages, 'Invalid file parse input policy'),
    maxPixelsPerPage: positiveInteger(longNumber(raw.maxPixelsPerPage), 'Invalid file parse input policy')
  };
}

function parseStageDefinition(value: unknown): FileParseStageDefinition {
  const raw = object(value, 'Invalid file parse stage definition');
  return {
    stageCode: enumValue<FileParseStageCode>(
      raw.stageCode,
      fileParseStageCodes,
      'Invalid file parse stage definition'
    ),
    processorCode: text(raw.processorCode, 'Invalid file parse stage definition'),
    processorVersion: text(raw.processorVersion, 'Invalid file parse stage definition'),
    routePolicyCode: text(raw.routePolicyCode, 'Invalid file parse stage definition'),
    weight: integer(raw.weight, 'Invalid file parse stage definition'),
    skipped: booleanValue(raw.skipped, 'Invalid file parse stage definition'),
    safeParameters: jsonObject(raw.safeParameters, 'Invalid file parse stage definition')
  };
}

function parseQualityPolicy(value: unknown): FileParseQualityPolicy {
  const raw = object(value, 'Invalid file parse quality policy');
  return {
    minQualityScore: integer(raw.minQualityScore, 'Invalid file parse quality policy')
  };
}

function parseReviewPolicy(value: unknown): FileParseReviewPolicy {
  const raw = object(value, 'Invalid file parse review policy');
  return {
    required: booleanValue(raw.required, 'Invalid file parse review policy')
  };
}

function parseRetentionPolicy(value: unknown): FileParseRetentionPolicy {
  const raw = object(value, 'Invalid file parse retention policy');
  return {
    intermediateDays: positiveInteger(raw.intermediateDays, 'Invalid file parse retention policy')
  };
}

function parseValidationResult(value: unknown): FileParseProfileValidationResult {
  const raw = object(value, 'Invalid file parse validation result');
  return {
    valid: booleanValue(raw.valid, 'Invalid file parse validation result'),
    errors: array(raw.errors, 'Invalid file parse validation result')
      .map((item) => text(item, 'Invalid file parse validation result'))
  };
}

function parseDebugDemoProfile(value: unknown): FileParseDebugDemoProfile {
  const raw = object(value, 'Invalid file parse debug demo profile');
  return {
    profileCode: text(raw.profileCode, 'Invalid file parse debug demo profile'),
    displayName: text(raw.displayName, 'Invalid file parse debug demo profile'),
    businessHandlerCode: text(raw.businessHandlerCode, 'Invalid file parse debug demo profile'),
    versionNo: positiveInteger(raw.versionNo, 'Invalid file parse debug demo profile'),
    profileVersionId: optionalId(raw.profileVersionId, 'Invalid file parse debug demo profile'),
    status: text(raw.status, 'Invalid file parse debug demo profile')
  };
}

function parseCapabilityCatalog(value: unknown): FileParseCapabilityCatalog {
  const raw = object(value, 'Invalid file parse capability catalog');
  return {
    businessHandlers: array(raw.businessHandlers, 'Invalid file parse capability catalog')
      .map(parseBusinessHandlerOption),
    processors: array(raw.processors, 'Invalid file parse capability catalog')
      .map(parseProcessorOption),
    routePolicies: array(raw.routePolicies, 'Invalid file parse capability catalog')
      .map(parseRoutePolicyOption),
    contentTypes: array(raw.contentTypes, 'Invalid file parse capability catalog')
      .map((item) => text(item, 'Invalid file parse capability catalog'))
  };
}

function parseBusinessHandlerOption(value: unknown): FileParseBusinessHandlerOption {
  const raw = object(value, 'Invalid file parse business handler option');
  return {
    handlerCode: text(raw.handlerCode, 'Invalid file parse business handler option')
  };
}

function parseProcessorOption(value: unknown): FileParseProcessorOption {
  const raw = object(value, 'Invalid file parse processor option');
  return {
    processorCode: text(raw.processorCode, 'Invalid file parse processor option'),
    processorVersion: text(raw.processorVersion, 'Invalid file parse processor option'),
    stageCode: enumValue(raw.stageCode, fileParseStageCodes, 'Invalid file parse processor option'),
    allowedTargets: array(raw.allowedTargets, 'Invalid file parse processor option')
      .map((item) => enumValue(item, fileParseExecutionTargets, 'Invalid file parse processor option')),
    skippable: booleanValue(raw.skippable, 'Invalid file parse processor option'),
    safeParameterSchema: jsonObject(raw.safeParameterSchema, 'Invalid file parse processor parameter Schema')
  };
}

function parseRoutePolicyOption(value: unknown): FileParseRoutePolicyOption {
  const raw = object(value, 'Invalid file parse route policy option');
  return {
    policyCode: text(raw.policyCode, 'Invalid file parse route policy option')
  };
}

function parseDebugSubmissionResult(value: unknown): FileParseDebugSubmissionResult {
  const raw = object(value, 'Invalid file parse debug submission result');
  return {
    requestId: id(raw.requestId, 'Invalid file parse debug submission result'),
    asyncJobId: id(raw.asyncJobId, 'Invalid file parse debug submission result'),
    profileVersionId: id(raw.profileVersionId, 'Invalid file parse debug submission result'),
    status: enumValue(raw.status, fileParseRequestStatuses, 'Invalid file parse debug submission result'),
    reusedExisting: booleanValue(raw.reusedExisting, 'Invalid file parse debug submission result')
  };
}

function parseRequestRecord(value: unknown): FileParseRequestRecord {
  const raw = object(value, 'Invalid file parse request');
  const requestId = id(raw.requestId, 'Invalid file parse request');
  return {
    id: requestId,
    requestId,
    profileCode: text(raw.profileCode, 'Invalid file parse request'),
    bizType: text(raw.bizType, 'Invalid file parse request'),
    bizId: text(raw.bizId, 'Invalid file parse request'),
    inputFileCode: optionalText(raw.inputFileCode, 'Invalid file parse request'),
    status: enumValue<FileParseRequestStatus>(
      raw.status,
      fileParseRequestStatuses,
      'Invalid file parse request'
    ),
    inputItemCount: integer(raw.inputItemCount, 'Invalid file parse request'),
    artifactCount: integer(raw.artifactCount, 'Invalid file parse request'),
    groupCount: integer(raw.groupCount, 'Invalid file parse request'),
    candidateItemCount: integer(raw.candidateItemCount, 'Invalid file parse request'),
    blockingIssueCount: integer(raw.blockingIssueCount, 'Invalid file parse request'),
    warningIssueCount: integer(raw.warningIssueCount, 'Invalid file parse request'),
    qualityScore: optionalInteger(raw.qualityScore, 'Invalid file parse request'),
    issueCount: optionalInteger(raw.issueCount, 'Invalid file parse request'),
    safeSummary: jsonObject(raw.safeSummary, 'Invalid file parse request'),
    artifacts: array(raw.artifacts, 'Invalid file parse request').map(parseArtifact),
    groups: array(raw.groups, 'Invalid file parse request').map(parseGroup),
    issues: array(raw.issues, 'Invalid file parse request').map(parseIssue),
    stageTimeline: array(raw.stageTimeline, 'Invalid file parse request').map(parseStageTimelineItem),
    timingAnalysis: raw.timingAnalysis == null
      ? undefined
      : parseTimingAnalysis(raw.timingAnalysis),
    activeCheckpointId: optionalId(raw.activeCheckpointId, 'Invalid file parse request'),
    retryEligible: booleanValue(raw.retryEligible, 'Invalid file parse request'),
    cancelEligible: booleanValue(raw.cancelEligible, 'Invalid file parse request'),
    detailStatusRevealed: booleanValue(raw.detailStatusRevealed, 'Invalid file parse request'),
    asyncJobId: id(raw.asyncJobId, 'Invalid file parse request'),
    createdAt: text(raw.createdAt, 'Invalid file parse request'),
    candidateReadyAt: optionalText(raw.candidateReadyAt, 'Invalid file parse request'),
    terminalAt: optionalText(raw.terminalAt, 'Invalid file parse request'),
    versionNo: versionString(raw.versionNo, 'Invalid file parse request')
  };
}

function parseArtifact(value: unknown): FileParseArtifact {
  const raw = object(value, 'Invalid file parse artifact');
  return {
    artifactId: id(raw.artifactId, 'Invalid file parse artifact'),
    inputItemId: optionalId(raw.inputItemId, 'Invalid file parse artifact'),
    stageReceiptId: optionalId(raw.stageReceiptId, 'Invalid file parse artifact'),
    artifactRole: text(raw.artifactRole, 'Invalid file parse artifact'),
    fileCode: text(raw.fileCode, 'Invalid file parse artifact'),
    contentType: text(raw.contentType, 'Invalid file parse artifact'),
    sizeBytes: longNumber(raw.sizeBytes),
    checksumSha256: text(raw.checksumSha256, 'Invalid file parse artifact'),
    pageIndex: optionalInteger(raw.pageIndex, 'Invalid file parse artifact'),
    pageLabel: optionalText(raw.pageLabel, 'Invalid file parse artifact'),
    width: optionalInteger(raw.width, 'Invalid file parse artifact'),
    height: optionalInteger(raw.height, 'Invalid file parse artifact'),
    groupable: booleanValue(raw.groupable, 'Invalid file parse artifact'),
    restricted: booleanValue(raw.restricted, 'Invalid file parse artifact'),
    safeSummary: jsonObject(raw.safeSummary, 'Invalid file parse artifact'),
    createdAt: text(raw.createdAt, 'Invalid file parse artifact')
  };
}

function parseGroup(value: unknown): FileParseGroup {
  const raw = object(value, 'Invalid file parse group');
  return {
    groupId: id(raw.groupId, 'Invalid file parse group'),
    groupCode: text(raw.groupCode, 'Invalid file parse group'),
    groupType: text(raw.groupType, 'Invalid file parse group'),
    groupOrder: integer(raw.groupOrder, 'Invalid file parse group'),
    state: text(raw.state, 'Invalid file parse group'),
    confidence: optionalNumber(raw.confidence, 'Invalid file parse group'),
    safeSummary: jsonObject(raw.safeSummary, 'Invalid file parse group'),
    createdAt: text(raw.createdAt, 'Invalid file parse group'),
    updatedAt: text(raw.updatedAt, 'Invalid file parse group')
  };
}

function parseIssue(value: unknown): FileParseIssue {
  const raw = object(value, 'Invalid file parse issue');
  return {
    issueId: id(raw.issueId, 'Invalid file parse issue'),
    stageReceiptId: optionalId(raw.stageReceiptId, 'Invalid file parse issue'),
    groupId: optionalId(raw.groupId, 'Invalid file parse issue'),
    candidateItemId: optionalId(raw.candidateItemId, 'Invalid file parse issue'),
    artifactId: optionalId(raw.artifactId, 'Invalid file parse issue'),
    issueCode: text(raw.issueCode, 'Invalid file parse issue'),
    severity: text(raw.severity, 'Invalid file parse issue'),
    blocking: booleanValue(raw.blocking, 'Invalid file parse issue'),
    retryable: booleanValue(raw.retryable, 'Invalid file parse issue'),
    safeMessage: text(raw.safeMessage, 'Invalid file parse issue'),
    raisedAt: text(raw.raisedAt, 'Invalid file parse issue')
  };
}

function parseStageTimelineItem(value: unknown): FileParseStageTimelineItem {
  const raw = object(value, 'Invalid file parse stage timeline item');
  return {
    receiptId: id(raw.receiptId, 'Invalid file parse stage timeline item'),
    stageCode: enumValue(raw.stageCode, fileParseStageCodes, 'Invalid file parse stage timeline item'),
    stageOrder: integer(raw.stageOrder, 'Invalid file parse stage timeline item'),
    processorCode: text(raw.processorCode, 'Invalid file parse stage timeline item'),
    processorVersion: text(raw.processorVersion, 'Invalid file parse stage timeline item'),
    stageAttempt: integer(raw.stageAttempt, 'Invalid file parse stage timeline item'),
    jobAttempt: integer(raw.jobAttempt, 'Invalid file parse stage timeline item'),
    executionTarget: enumValue(raw.executionTarget, fileParseExecutionTargets, 'Invalid file parse stage timeline item'),
    invocationCode: text(raw.invocationCode, 'Invalid file parse stage timeline item'),
    status: enumValue(raw.status, fileParseStageReceiptStatuses, 'Invalid file parse stage timeline item'),
    errorCode: optionalText(raw.errorCode, 'Invalid file parse stage timeline item'),
    retryable: booleanValue(raw.retryable, 'Invalid file parse stage timeline item'),
    callbackDeadline: optionalText(raw.callbackDeadline, 'Invalid file parse stage timeline item'),
    createdAt: text(raw.createdAt, 'Invalid file parse stage timeline item'),
    dispatchedAt: optionalText(raw.dispatchedAt, 'Invalid file parse stage timeline item'),
    completedAt: optionalText(raw.completedAt, 'Invalid file parse stage timeline item'),
    safeMetrics: jsonObject(raw.safeMetrics, 'Invalid file parse stage timeline item'),
    durationMs: longNumber(raw.durationMs)
  };
}

function parseTimingAnalysis(value: unknown): FileParseTimingAnalysis {
  const raw = object(value, 'Invalid file parse timing analysis');
  return {
    calculatedAt: text(raw.calculatedAt, 'Invalid file parse timing analysis'),
    parseElapsedMs: longNumber(raw.parseElapsedMs),
    lifecycleElapsedMs: longNumber(raw.lifecycleElapsedMs),
    stageElapsedMs: longNumber(raw.stageElapsedMs),
    interStageWaitMs: longNumber(raw.interStageWaitMs),
    slowestStageCode: raw.slowestStageCode == null
      ? undefined
      : enumValue(raw.slowestStageCode, fileParseStageCodes, 'Invalid file parse timing analysis'),
    slowestStageElapsedMs: longNumber(raw.slowestStageElapsedMs),
    stages: array(raw.stages, 'Invalid file parse timing analysis').map((stage) => {
      const item = object(stage, 'Invalid file parse stage timing');
      return {
        stageCode: enumValue(item.stageCode, fileParseStageCodes, 'Invalid file parse stage timing'),
        attemptCount: integer(item.attemptCount, 'Invalid file parse stage timing'),
        elapsedMs: longNumber(item.elapsedMs),
        latestStatus: enumValue(
          item.latestStatus,
          fileParseStageReceiptStatuses,
          'Invalid file parse stage timing'
        )
      };
    })
  };
}

function parseCandidateItem(value: unknown): FileParseCandidateItem {
  const raw = object(value, 'Invalid file parse candidate item');
  return {
    candidateItemId: id(raw.candidateItemId, 'Invalid file parse candidate item'),
    requestId: id(raw.requestId, 'Invalid file parse candidate item'),
    resultId: optionalId(raw.resultId, 'Invalid file parse candidate item'),
    groupId: optionalId(raw.groupId, 'Invalid file parse candidate item'),
    itemCode: text(raw.itemCode, 'Invalid file parse candidate item'),
    schemaVersion: text(raw.schemaVersion, 'Invalid file parse candidate item'),
    state: enumValue(raw.state, fileParseCandidateItemStates, 'Invalid file parse candidate item'),
    candidateDigest: text(raw.candidateDigest, 'Invalid file parse candidate item'),
    qualityScore: optionalInteger(raw.qualityScore, 'Invalid file parse candidate item'),
    issueCount: integer(raw.issueCount, 'Invalid file parse candidate item'),
    blockingIssueCount: integer(raw.blockingIssueCount, 'Invalid file parse candidate item'),
    safeSummary: jsonObject(raw.safeSummary, 'Invalid file parse candidate item'),
    versionNo: versionString(raw.versionNo, 'Invalid file parse candidate item'),
    createdAt: text(raw.createdAt, 'Invalid file parse candidate item'),
    updatedAt: text(raw.updatedAt, 'Invalid file parse candidate item')
  };
}

function parseCandidateItemDetail(value: unknown): FileParseCandidateItemDetail {
  const raw = object(value, 'Invalid file parse candidate item detail');
  return {
    ...parseCandidateItem(raw),
    candidate: raw.candidate
  };
}

function parseReviewDecision(value: unknown): FileParseReviewDecision {
  const raw = object(value, 'Invalid file parse review decision');
  return {
    reviewId: id(raw.reviewId, 'Invalid file parse review decision'),
    requestId: id(raw.requestId, 'Invalid file parse review decision'),
    resultId: optionalId(raw.resultId, 'Invalid file parse review decision'),
    candidateItemId: optionalId(raw.candidateItemId, 'Invalid file parse review decision'),
    decision: enumValue(raw.decision, ['ACCEPTED', 'REJECTED'] as const, 'Invalid file parse review decision'),
    reviewerId: id(raw.reviewerId, 'Invalid file parse review decision'),
    businessResultType: optionalText(raw.businessResultType, 'Invalid file parse review decision'),
    businessResultId: optionalText(raw.businessResultId, 'Invalid file parse review decision'),
    businessResultCode: optionalText(raw.businessResultCode, 'Invalid file parse review decision'),
    reviewedAt: text(raw.reviewedAt, 'Invalid file parse review decision')
  };
}

function parseDeleteCandidateItemsResult(value: unknown): DeleteFileParseCandidateItemsResult {
  const raw = object(value, 'Invalid file parse candidate item delete result');
  return {
    deletedIds: array(raw.deletedIds, 'Invalid file parse candidate item delete result')
      .map((item) => id(item, 'Invalid file parse candidate item delete result')),
    skippedIds: array(raw.skippedIds, 'Invalid file parse candidate item delete result')
      .map((item) => id(item, 'Invalid file parse candidate item delete result')),
    blockedItems: array(raw.blockedItems, 'Invalid file parse candidate item delete result').map((item) => {
      const blocked = object(item, 'Invalid file parse candidate item delete result');
      return {
        candidateItemId: id(blocked.candidateItemId, 'Invalid file parse candidate item delete result'),
        reason: enumValue(
          blocked.reason,
          deleteFileParseCandidateItemBlockedReasons,
          'Invalid file parse candidate item delete result'
        )
      };
    })
  };
}

function parseCheckpoint(value: unknown): FileParseCheckpoint {
  const message = 'Invalid file parse checkpoint';
  const raw = object(value, message);
  const stageCode = enumValue(raw.stageCode, fileParseStageCodes, message);
  const checkpointType = enumValue(raw.checkpointType, fileParseCheckpointTypes, message);
  const data = {
    checkpointId: id(raw.checkpointId, message),
    requestId: id(raw.requestId, message),
    asyncJobId: id(raw.asyncJobId, message),
    stageOrder: integer(raw.stageOrder, message),
    stageAttempt: integer(raw.stageAttempt, message),
    state: enumValue(raw.state, fileParseCheckpointStates, message),
    safeSummary: jsonObject(raw.safeSummary, message),
    versionNo: versionString(raw.versionNo, message),
    deadlineAt: optionalText(raw.deadlineAt, message),
    createdAt: text(raw.createdAt, message),
    resolvedByType: optionalText(raw.resolvedByType, message),
    resolvedById: optionalId(raw.resolvedById, message),
    resolvedByRef: optionalText(raw.resolvedByRef, message),
    resolvedAt: optionalText(raw.resolvedAt, message)
  };
  if (checkpointType === 'ROUTE_CONFIRMATION') {
    if (stageCode !== 'ROUTE') {
      throw new Error(message);
    }
    return { ...data, checkpointType, stageCode, routeChoices: parseRouteChoices(data.safeSummary.choices) };
  }
  return { ...data, checkpointType, stageCode };
}

function parseRouteChoices(value: unknown): FileParseRouteChoice[] {
  const message = 'Invalid file parse route choices';
  const choices = Object.entries(object(value, message));
  if (choices.length === 0) {
    throw new Error(message);
  }
  return choices.map(([groupId, value]) => {
    const routeCodes = array(value, message).map(code => {
      const routeCode = text(code, message);
      if (routeCode.length > 128 || /[^A-Za-z0-9_.:-]/u.test(routeCode)) {
        throw new Error(message);
      }
      return routeCode;
    });
    if (routeCodes.length === 0 || new Set(routeCodes).size !== routeCodes.length) {
      throw new Error(message);
    }
    return { groupId: id(groupId, message), routeCodes };
  });
}

function parseOperationResult(value: unknown): FileParseOperationResult {
  const raw = object(value, 'Invalid file parse operation result');
  return {
    requestId: id(raw.requestId, 'Invalid file parse operation result'),
    status: enumValue<FileParseRequestStatus>(
      raw.status,
      fileParseRequestStatuses,
      'Invalid file parse operation result'
    ),
    asyncJobId: id(raw.asyncJobId, 'Invalid file parse operation result'),
    asyncJobStatus: text(raw.asyncJobStatus, 'Invalid file parse operation result'),
    retryEligible: booleanValue(raw.retryEligible, 'Invalid file parse operation result'),
    cancelEligible: booleanValue(raw.cancelEligible, 'Invalid file parse operation result')
  };
}

function parseStageOperationResult(value: unknown): FileParseStageOperationResult {
  const raw = object(value, 'Invalid file parse stage operation result');
  return {
    requestId: id(raw.requestId, 'Invalid file parse stage operation result'),
    stageCode: enumValue(raw.stageCode, fileParseStageCodes, 'Invalid file parse stage operation result'),
    asyncJobId: id(raw.asyncJobId, 'Invalid file parse stage operation result'),
    asyncJobStatus: text(raw.asyncJobStatus, 'Invalid file parse stage operation result'),
    accepted: booleanValue(raw.accepted, 'Invalid file parse stage operation result')
  };
}

function object(value: unknown, message: string): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error(message);
  }
  return value as Record<string, unknown>;
}

function jsonObject(value: unknown, message: string): FileParseJsonObject {
  if (value == null) {
    return {};
  }
  return object(value, message);
}

function array(value: unknown, message: string): unknown[] {
  if (!Array.isArray(value)) {
    throw new Error(message);
  }
  return value;
}


function text(value: unknown, message: string): string {
  if (typeof value !== 'string' || value.trim() === '') {
    throw new Error(message);
  }
  return value;
}

function optionalText(value: unknown, message: string): string | undefined {
  if (value == null || value === '') {
    return undefined;
  }
  return text(value, message);
}





function numberValue(value: unknown, message: string): number {
  const parsed = typeof value === 'number' ? value : Number.NaN;
  if (!Number.isFinite(parsed)) {
    throw new Error(message);
  }
  return parsed;
}

function optionalNumber(value: unknown, message: string): number | undefined {
  if (value == null || value === '') {
    return undefined;
  }
  return numberValue(value, message);
}

function integer(value: unknown, message: string): number {
  const parsed = numberValue(value, message);
  if (!Number.isInteger(parsed) || !Number.isSafeInteger(parsed)) {
    throw new Error(message);
  }
  return parsed;
}

function optionalInteger(value: unknown, message: string): number | undefined {
  if (value == null || value === '') {
    return undefined;
  }
  return integer(value, message);
}

function positiveInteger(value: unknown, message: string): number {
  const parsed = integer(value, message);
  if (parsed < 1) {
    throw new Error(message);
  }
  return parsed;
}

function booleanValue(value: unknown, message: string): boolean {
  if (typeof value !== 'boolean') {
    throw new Error(message);
  }
  return value;
}

function enumValue<T extends string>(
  value: unknown,
  candidates: readonly T[],
  message: string
): T {
  if (typeof value !== 'string' || !candidates.includes(value as T)) {
    throw new Error(message);
  }
  return value as T;
}

// Golden uses independent Case/Run APIs. It never submits production candidates or adoption requests.
const goldenPath = '/file-parsing/debug';
const goldenCasePath = (caseId: string) => `${goldenPath}/cases/${id(caseId)}`;
const goldenRevisionPath = (revisionId: string) => `${goldenPath}/revisions/${id(revisionId)}`;
const goldenRunPath = (runId: string) => `${goldenPath}/runs/${id(runId)}`;
const goldenRunCasePath = (runId: string, runCaseId: string) => `${goldenRunPath(runId)}/cases/${id(runCaseId)}`;
const debugRead = (signal?: AbortSignal): RequestInit => ({ signal, cache: 'no-store' });
const debugWrite = (method: 'POST' | 'PUT', body?: string, signal?: AbortSignal): RequestInit => ({ method, body, signal, cache: 'no-store' });

/** Empty/short pages may be authorization-filtered. There is deliberately no inferred hasMore. */
export async function listFileParseDebugCases(query: FileParseOffsetQuery = {}, signal?: AbortSignal) {
  return parseDebugList(await requestJson<unknown>(`${goldenPath}/cases?${debugPageQuery(query)}`, debugRead(signal)), parseFileParseDebugCase);
}
export async function createFileParseDebugCase(payload: FileParseDebugCaseInput, signal?: AbortSignal) {
  return parseFileParseDebugCase(await requestJson<unknown>(`${goldenPath}/cases`, debugWrite('POST', JSON.stringify(debugCaseInput(payload)), signal)));
}
export async function getFileParseDebugCase(caseId: string, signal?: AbortSignal) {
  const result = parseFileParseDebugCase(await requestJson<unknown>(goldenCasePath(caseId), debugRead(signal)));
  requireSameDebugId(result.caseId, caseId);
  return result;
}
export async function updateFileParseDebugCase(caseId: string, payload: FileParseDebugCaseInput & { expectedVersion: string }, signal?: AbortSignal) {
  const result = parseFileParseDebugCase(await requestJson<unknown>(goldenCasePath(caseId), debugWrite('PUT', JSON.stringify({ ...debugCaseInput(payload), expectedVersion: versionString(payload.expectedVersion) }), signal)));
  requireSameDebugId(result.caseId, caseId);
  return result;
}
export async function archiveFileParseDebugCase(caseId: string, expectedVersion: string, signal?: AbortSignal) {
  const result = parseFileParseDebugCase(await requestJson<unknown>(`${goldenCasePath(caseId)}/archive`, debugWrite('POST', JSON.stringify({ expectedVersion: versionString(expectedVersion) }), signal)));
  requireSameDebugId(result.caseId, caseId);
  return result;
}
export async function listFileParseDebugRevisions(caseId: string, signal?: AbortSignal) {
  const result = parseFileParseDebugSourceList(await requestJsonSource(`${goldenCasePath(caseId)}/revisions`, debugRead(signal)), parseFileParseDebugRevision);
  result.forEach(revision => requireSameDebugId(revision.caseId, caseId));
  return result;
}
export async function getFileParseDebugRevision(revisionId: string, signal?: AbortSignal) {
  const result = parseFileParseDebugRevision(await requestJsonSource(goldenRevisionPath(revisionId), debugRead(signal)));
  requireSameDebugId(result.revisionId, revisionId);
  return result;
}
export async function appendFileParseDebugRevision(caseId: string, payload: AppendFileParseDebugRevision, signal?: AbortSignal) {
  const result = parseFileParseDebugRevision(await requestJsonSource(`${goldenCasePath(caseId)}/revisions`, debugWrite('POST', serializeFileParseDebugRevision(payload), signal)));
  requireSameDebugId(result.caseId, caseId);
  return result;
}
export async function retireFileParseDebugRevision(revisionId: string, expectedVersion: string, signal?: AbortSignal) {
  return booleanValue(await requestJson<unknown>(`${goldenRevisionPath(revisionId)}/retire`, debugWrite('POST', JSON.stringify({ expectedVersion: versionString(expectedVersion) }), signal)), 'Invalid revision retirement');
}
export function getFileParseDebugExpected(revisionId: string, signal?: AbortSignal) {
  return requestJsonSource(`${goldenRevisionPath(revisionId)}/expected`, debugRead(signal));
}
export async function listFileParseDebugRuns(query: FileParseOffsetQuery = {}, signal?: AbortSignal) {
  return parseDebugList(await requestJson<unknown>(`${goldenPath}/runs?${debugPageQuery(query)}`, debugRead(signal)), parseFileParseDebugRun);
}
/** Callers own idempotency keys and retain the exact command/key after ambiguous network failure. */
export async function submitFileParseDebugRun(payload: SubmitFileParseDebugRun, signal?: AbortSignal) {
  return parseFileParseDebugRun(await requestJson<unknown>(`${goldenPath}/runs`, debugWrite('POST', serializeFileParseDebugRun(payload), signal)));
}
export async function getFileParseDebugRun(runId: string, signal?: AbortSignal) {
  const result = parseFileParseDebugRun(await requestJson<unknown>(goldenRunPath(runId), debugRead(signal)));
  requireSameDebugId(result.runId, runId);
  return result;
}
export async function getFileParseDebugRunSnapshot(runId: string, signal?: AbortSignal) {
  const result = parseFileParseDebugRunSnapshot(await requestJson<unknown>(`${goldenRunPath(runId)}/snapshot`, debugRead(signal)));
  requireSameDebugId(result.run.runId, runId);
  return result;
}
export async function listFileParseDebugRunCases(runId: string, signal?: AbortSignal) {
  return parseDebugList(await requestJson<unknown>(`${goldenRunPath(runId)}/cases`, debugRead(signal)), parseFileParseDebugRunCase);
}
export async function getFileParseDebugOutput(runId: string, runCaseId: string, signal?: AbortSignal) {
  return parseFileParseDebugOutput(await requestJsonSource(`${goldenRunCasePath(runId, runCaseId)}/output`, debugRead(signal)));
}
export async function getFileParseDebugDiff(runId: string, runCaseId: string, signal?: AbortSignal) {
  return parseFileParseDebugDiff(await requestJsonSource(`${goldenRunCasePath(runId, runCaseId)}/diff`, debugRead(signal)));
}
export async function cancelFileParseDebugRun(runId: string, signal?: AbortSignal) {
  const result = parseFileParseDebugRun(await requestJson<unknown>(`${goldenRunPath(runId)}/cancel`, debugWrite('POST', undefined, signal)));
  requireSameDebugId(result.runId, runId);
  return result;
}
export async function resumeFileParseDebugRun(runId: string, idempotencyKey: string, signal?: AbortSignal) {
  return parseFileParseDebugRun(await requestJson<unknown>(`${goldenRunPath(runId)}/resume`, debugWrite('POST', JSON.stringify({ idempotencyKey: text(idempotencyKey, 'Idempotency key required') }), signal)));
}

export async function getFileParseRequestDiagnostics(requestId: string, evidenceArtifactId: string, query: FileParseDiagnosticQuery = {}, signal?: AbortSignal) {
  return parseFileParseDiagnosticPage(await requestJson<unknown>(`/file-parsing/requests/${id(requestId)}/diagnostics/${id(evidenceArtifactId)}?${diagnosticQuery(query)}`, debugRead(signal)));
}
export async function getFileParseDebugDiagnostics(runId: string, runCaseId: string, query: FileParseDiagnosticQuery & { side?: FileParseDebugSide } = {}, signal?: AbortSignal) {
  const params = diagnosticQuery(query);
  params.set('side', enumValue(query.side ?? 'CANDIDATE', ['CANDIDATE', 'BASELINE'] as const, 'Invalid debug side'));
  return parseFileParseDiagnosticPage(await requestJson<unknown>(`${goldenRunCasePath(runId, runCaseId)}/diagnostics?${params}`, debugRead(signal)));
}
export async function getFileParseRequestDiagnosticTimeline(requestId: string, query: FileParseOffsetQuery & { rootCode?: string } = {}, signal?: AbortSignal) {
  const params = debugPageQuery(query, 1000);
  if (query.rootCode !== undefined) params.set('rootCode', diagnosticFilterText(query.rootCode));
  return parseFileParseDiagnosticTimeline(await requestJson<unknown>(`/file-parsing/requests/${id(requestId)}/timeline?${params}`, debugRead(signal)));
}
export async function getFileParseDebugTimeline(runId: string, runCaseId: string, query: FileParseOffsetQuery = {}, signal?: AbortSignal) {
  return parseFileParseDiagnosticTimeline(await requestJson<unknown>(`${goldenRunCasePath(runId, runCaseId)}/timeline?${debugPageQuery(query, 1000)}`, debugRead(signal)));
}
export async function getFileParseFailedDiagnostics(requestId: string, query: { rootCode: string; afterId?: string; limit?: number }, signal?: AbortSignal) {
  const params = new URLSearchParams({ rootCode: diagnosticFilterText(query.rootCode), afterId: versionString(query.afterId ?? '0'), limit: String(debugLimit(query.limit ?? 100)) });
  return parseFileParseFailureHistory(await requestJson<unknown>(`/file-parsing/requests/${id(requestId)}/failed-diagnostics?${params}`, debugRead(signal)));
}
export function getFileParseDebugSourceBody(runId: string, runCaseId: string, artifactId: string, signal?: AbortSignal) {
  return requestBlob(`${goldenRunCasePath(runId, runCaseId)}/sources/${id(artifactId)}/content`, debugRead(signal));
}
/** fileId is the native File ID from actual diagnostics/timeline, never the technical row ID. */
export function getFileParseDebugTechnicalBody(runId: string, runCaseId: string, fileId: string, signal?: AbortSignal) {
  return requestBlob(`${goldenRunCasePath(runId, runCaseId)}/technical-files/${id(fileId)}/content`, debugRead(signal));
}

function debugLimit(value: number) {
  const result = positiveInteger(value, 'Invalid debug page limit');
  if (result > 100) throw new Error('Debug page limit exceeds 100');
  return result;
}
function debugPageQuery(query: FileParseOffsetQuery, maximumOffset = Number.MAX_SAFE_INTEGER) {
  const offset = integer(query.offset ?? 0, 'Invalid debug offset');
  if (offset < 0 || offset > maximumOffset) throw new Error('Invalid debug offset');
  return new URLSearchParams({ offset: String(offset), limit: String(debugLimit(query.limit ?? 20)) });
}
function diagnosticFilterText(value: string) {
  if (!value.trim() || value.length > 256 || hasDiagnosticControlCharacter(value)) throw new Error('Invalid diagnostic filter');
  return value;
}
function diagnosticQuery(query: FileParseDiagnosticQuery) {
  const params = debugPageQuery({ ...query, limit: query.limit ?? 100 }, 1000);
  for (const key of ['rootCode', 'location'] as const) if (query[key] !== undefined) params.set(key, diagnosticFilterText(query[key]!));
  if (query.pageId !== undefined) {
    if (query.pageId.length > 200 || hasDiagnosticControlCharacter(query.pageId)) throw new Error('Invalid native page filter');
    params.set('pageId', query.pageId);
  }
  if (query.rulePath !== undefined) {
    if (!/^\/(fields|tables)\/[0-9]{1,3}$/.test(query.rulePath)) throw new Error('Invalid rule path');
    params.set('rulePath', query.rulePath);
  }
  if (query.ruleDigest !== undefined) {
    if (!/^[0-9a-f]{64}$/.test(query.ruleDigest)) throw new Error('Invalid rule digest');
    params.set('ruleDigest', query.ruleDigest);
  }
  if (query.layer !== undefined) params.set('layer', enumValue(query.layer, ['VALUE', 'ANCHOR', 'TITLE', 'SCOPE', 'EXCLUDED'] as const, 'Invalid diagnostic layer'));
  if (query.originalArtifactId !== undefined) params.set('originalArtifactId', id(query.originalArtifactId));
  if (query.originalPageIndex !== undefined) {
    const page = integer(query.originalPageIndex, 'Invalid original page index');
    if (page < 0 || page > 20000) throw new Error('Invalid original page index');
    params.set('originalPageIndex', String(page));
  }
  return params;
}
function debugCaseInput(payload: FileParseDebugCaseInput) {
  if (typeof payload.description !== 'string') throw new Error('Case description required');
  return { code: text(payload.code, 'Case code required'), description: payload.description,
    tags: array(payload.tags, 'Case tags required').map(value => text(value, 'Invalid case tag')) };
}
function hasDiagnosticControlCharacter(value: string) {
  return Array.from(value).some(character => { const code = character.charCodeAt(0); return code < 32 || code >= 127 && code <= 159; });
}
function requireSameDebugId(actual: string, expected: string) {
  if (actual !== expected) throw new Error('Debug response belongs to a different selection');
}


export async function listFileParseDebugSourceRoots(requestId: string, query: { mode: FileParseDebugMode; afterId?: string; limit?: number }, signal?: AbortSignal) {
  const params = new URLSearchParams({ mode: enumValue(query.mode, ['RULE_REPLAY', 'PARSE_COMPARE'] as const, 'Invalid source mode'), afterId: versionString(query.afterId ?? '0'), limit: String(debugLimit(query.limit ?? 20)) });
  const result = parseFileParseDebugSourceRoots(await requestJson<unknown>(`${goldenPath}/sources/${id(requestId)}/roots?${params}`, debugRead(signal)));
  requireSameDebugId(result.requestId, requestId);
  result.entries.forEach(root => requireSameDebugId(root.requestId, requestId));
  if (result.mode !== query.mode || result.hasMore !== (result.nextAfterId !== null)) throw new Error('Invalid source cursor or mode');
  return result;
}
export async function listFileParseDebugSourceItems(requestId: string, rootCode: string, query: { mode: FileParseDebugMode; pageOffset?: number; replayAfterId?: string; limit?: number }, signal?: AbortSignal) {
  if (!/^[A-Za-z0-9_.:-]{1,160}$/.test(rootCode)) throw new Error('Invalid ROOT code');
  const pageOffset = integer(query.pageOffset ?? 0, 'Invalid source page offset');
  if (pageOffset < 0 || pageOffset > 20000) throw new Error('Invalid source page offset');
  const params = new URLSearchParams({ mode: enumValue(query.mode, ['RULE_REPLAY', 'PARSE_COMPARE'] as const, 'Invalid source mode'), pageOffset: String(pageOffset), replayAfterId: versionString(query.replayAfterId ?? '0'), limit: String(debugLimit(query.limit ?? 100)) });
  const result = parseFileParseDebugSourceItems(await requestJson<unknown>(`${goldenPath}/sources/${id(requestId)}/roots/${encodeURIComponent(rootCode)}/items?${params}`, debugRead(signal)));
  requireSameDebugId(result.root.requestId, requestId);
  if (result.root.rootCode !== rootCode || result.mode !== query.mode
    || result.hasMorePages !== (result.nextPageOffset !== null) || result.hasMoreReplay !== (result.nextReplayAfterId !== null)) throw new Error('Source response belongs to a different selection or invalid cursor');
  return result;
}
export async function getFileParseDebugRevisionLifecycle(revisionId: string, signal?: AbortSignal) {
  const result = parseFileParseDebugRevisionLifecycle(await requestJson<unknown>(`${goldenRevisionPath(revisionId)}/lifecycle`, debugRead(signal)));
  requireSameDebugId(result.revisionId, revisionId);
  return result;
}
