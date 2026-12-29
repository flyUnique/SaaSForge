import type { FileParseDemoReference } from '../../entities/file-parsing/demoTypes';
import type {
  AppendFileParseDebugRevision, FileParseDebugCase, FileParseDebugCaseInput, FileParseDebugDiff, FileParseDebugOutput,
  FileParseDebugOutcome, FileParseDebugRevision, FileParseDebugRun, FileParseDebugRunCase, FileParseDebugRunSnapshot,
  FileParseDiagnosticPage, FileParseDiagnosticGeometry, FileParseDiagnosticTimelinePage,
  FileParseFailureHistory, FileParseGoldenAssertions, FileParseGoldenComparison,
  FileParseGoldenDifferenceValueKind, SubmitFileParseDebugRun
} from '../../entities/file-parsing/debugTypes';
import { parseJsonSource, type JsonSourceNode } from '../utils/jsonSource';
import * as w from './wire';

const mode = w.oneOf(['RULE_REPLAY', 'PARSE_COMPARE'] as const);
const side = w.oneOf(['CANDIDATE', 'BASELINE'] as const);
const targetKind = w.oneOf(['PUBLISHED', 'DRAFT_SNAPSHOT'] as const);
const digest: w.Parser<string> = value => { const text = w.string(value); if (!/^[a-f0-9]{64}$/.test(text)) throw new w.WireContractError('digest'); return text; };
const finite: w.Parser<number> = value => { if (typeof value !== 'number' || !Number.isFinite(value)) throw new w.WireContractError('finite number'); return value; };
const normalized: w.Parser<number> = value => { const result = finite(value); if (result < 0 || result > 1) throw new w.WireContractError('normalized coordinate'); return result; };
const nilText = w.nullable(w.string), nilId = w.nullable(w.id), nilInteger = w.nullable(w.integer);
const bounded = (maximum: number, minimum = 0): w.Parser<number> => value => {
  const parsed = w.integer(value); if (parsed < minimum || parsed > maximum) throw new w.WireContractError('bounded integer'); return parsed;
};
const limited = <T>(parser: w.Parser<T>, maximum: number): w.Parser<T[]> => value => {
  const result = w.list(parser)(value); if (result.length > maximum) throw new w.WireContractError('bounded list'); return result;
};

const caseFields = w.record({ code: w.string, description: w.string, tags: w.list(w.string) });
export function goldenCaseInputErrors({ code, description, tags }: FileParseDebugCaseInput) {
  const invalidTag = tags.findIndex(tag => !tag.trim() || tag.length > 80 || /\p{Cc}/u.test(tag));
  return {
    code: /^[A-Za-z0-9_.:-]{1,100}$/.test(code) ? undefined : '样本编码限 1 至 100 位，可用英文字母、数字、点、下划线、冒号和连字符。',
    description: description.length > 4000 ? '样本说明最多 4000 个字符。' : undefined,
    tags: tags.length > 20 ? '最多可添加 20 个样本标签。'
      : invalidTag >= 0 ? `第 ${invalidTag + 1} 个标签不能为空、超过 80 个字符或包含控制字符。` : undefined
  };
}

export function debugCaseInput(payload: unknown): FileParseDebugCaseInput {
  const fields = caseFields(payload);
  const issue = Object.values(goldenCaseInputErrors(fields)).find(Boolean);
  if (issue) throw new Error(issue);
  return fields;
}

export const parseFileParseDebugCase: w.Parser<FileParseDebugCase> = w.record({
  caseId: w.id, code: w.text, description: w.string, tags: limited(w.text, 20), currentRevisionId: nilId,
  archived: w.boolean, versionNo: w.long, createdAt: w.webTime, updatedAt: w.webTime
});
const sourceSelection = w.record({ sourceRequestId: w.id, roots: w.list(w.record({
  groupId: nilId, rootCode: nilText, pageArtifactIds: w.list(w.id), replayArtifactIds: w.list(w.id)
})) });
const frozenTarget = w.record({ side, kind: targetKind, profileId: w.id, versionId: w.id, rowVersion: w.long, contentHash: digest, planDigest: digest });
export const parseFileParseDebugRun: w.Parser<FileParseDebugRun> = w.record({
  runId: w.id, asyncJobId: w.id, mode, state: w.oneOf(['PENDING', 'RUNNING', 'WAITING_NODES', 'WAITING_RESOURCE', 'COMPLETED', 'CANCELLED', 'ERROR'] as const),
  frozenDigest: digest, resumeFromRunId: nilId, reuseDepth: bounded(8), caseCount: bounded(100), passCount: bounded(100), failCount: bounded(100),
  errorCount: bounded(100), cancelledCount: bounded(100), outputBytes: w.long, createdAt: w.webTime, deadline: w.webTime, completedAt: w.nullable(w.webTime),
  selections: limited(w.record({ caseOrder: w.integer, revisionId: w.id, sourceRequestId: w.id, targets: limited(frozenTarget, 2) }), 100)
});
export const parseFileParseDebugRunCase: w.Parser<FileParseDebugRunCase> = w.record({
  runCaseId: w.id, revisionId: w.id, caseOrder: w.integer, state: w.oneOf(['PENDING', 'RUNNING', 'WAITING_NODES', 'WAITING_RESOURCE', 'PASS', 'FAIL', 'ERROR', 'CANCELLED'] as const),
  attempt: w.integer, nextRunAt: w.nullable(w.webTime), reusedFromRunCaseId: nilId, outputBytes: w.long, resultAvailable: w.boolean, errorCode: nilText
});
export const parseFileParseDebugRunSnapshot: w.Parser<FileParseDebugRunSnapshot> = w.record({
  run: parseFileParseDebugRun, cases: limited(parseFileParseDebugRunCase, 100)
});
export const parseDebugList = <T>(value: unknown, parser: w.Parser<T>) => limited(parser, 100)(value);

function sourceObject(node: JsonSourceNode) {
  if (!node.literal.startsWith('{')) throw new w.WireContractError('JSON source object');
  return node.children;
}
function required(node: JsonSourceNode, key: string): JsonSourceNode {
  const fields = sourceObject(node);
  if (!Object.prototype.hasOwnProperty.call(fields, key)) throw new w.WireContractError(key);
  return fields[key];
}
function metadata<T>(node: JsonSourceNode, key: string, parse: w.Parser<T>): T {
  return parse(JSON.parse(required(node, key).literal) as unknown);
}
export function parseFileParseDebugSourceList<T>(node: JsonSourceNode, parse: (node: JsonSourceNode) => T): T[] {
  if (!node.literal.startsWith('[')) throw new w.WireContractError('JSON source array');
  return node.entries.map(entry => parse(entry.value));
}
export function isGoldenPointer(text: string) {
  return text.length <= 4096 && (text === '' || (text.startsWith('/') && !/~(?![01])/.test(text)));
}
const pointer: w.Parser<string> = value => {
  const text = w.string(value);
  if (!isGoldenPointer(text)) throw new w.WireContractError('JSON pointer');
  return text;
};
const pointers = w.list(pointer);
export function isGoldenTolerance(value: string) {
  return /^-?(?:0|[1-9]\d*)(?:\.\d+)?(?:[eE][+-]?\d+)?$/.test(value)
    && !(value.startsWith('-') && /[1-9]/.test(value.split(/[eE]/)[0]));
}
function decimalToken(value: string) {
  if (!isGoldenTolerance(value)) throw new w.WireContractError('nonnegative decimal token');
  return value;
}
type GoldenLimits = Pick<FileParseGoldenAssertions, 'expectedErrorCode' | 'expectedPageCount' | 'expectedCandidateCount'>
  & { maximumDifferences: number | null };
export function goldenAssertionLimitErrors(value: GoldenLimits) {
  const invalidCount = (count: number | null) =>
    count !== null && (!Number.isInteger(count) || count < 0 || count > 2_147_483_647);
  const limit = value.maximumDifferences;
  return {
    expectedErrorCode: value.expectedErrorCode !== null && !/^[A-Z][A-Z0-9_]{0,127}$/.test(value.expectedErrorCode),
    expectedPageCount: invalidCount(value.expectedPageCount),
    expectedCandidateCount: invalidCount(value.expectedCandidateCount),
    maximumDifferences: limit === null || !Number.isInteger(limit) || limit < 1 || limit > 1000
  };
}
export function parseFileParseGoldenAssertions(node: JsonSourceNode): FileParseGoldenAssertions {
  const decimals = required(node, 'decimalTolerances'), keys = required(node, 'arrayKeys');
  sourceObject(decimals); sourceObject(keys);
  const result: FileParseGoldenAssertions = {
    ignoredPaths: metadata(node, 'ignoredPaths', pointers),
    decimalTolerances: Object.fromEntries(decimals.entries.map(({ key, value }) => [pointer(key), decimalToken(value.literal)])),
    arrayKeys: Object.fromEntries(keys.entries.map(({ key, value }) => [pointer(key), pointer(JSON.parse(value.literal) as unknown)])),
    requiredPaths: metadata(node, 'requiredPaths', pointers), absentPaths: metadata(node, 'absentPaths', pointers),
    canonicalDatePaths: metadata(node, 'canonicalDatePaths', pointers), expectedErrorCode: metadata(node, 'expectedErrorCode', nilText),
    maximumDifferences: metadata(node, 'maximumDifferences', w.integer),
    expectedPageCount: metadata(node, 'expectedPageCount', nilInteger), expectedCandidateCount: metadata(node, 'expectedCandidateCount', nilInteger)
  };
  if (Object.values(goldenAssertionLimitErrors(result)).some(Boolean)) throw new w.WireContractError('Golden assertion limits or error code');
  return result;
}
export function parseFileParseDemoReference(node: JsonSourceNode): FileParseDemoReference {
  return {
    profileCode: metadata(node, 'profileCode', w.string),
    profileVersionNo: metadata(node, 'profileVersionNo', w.positiveInteger),
    sampleFilename: metadata(node, 'sampleFilename', w.string),
    sampleContentType: metadata(node, 'sampleContentType', w.oneOf(['application/zip'] as const)),
    sampleSizeBytes: metadata(node, 'sampleSizeBytes', bounded(20971520, 1)),
    sampleChecksumSha256: metadata(node, 'sampleChecksumSha256', digest),
    description: metadata(node, 'description', w.string),
    instructions: metadata(node, 'instructions', limited(w.string, 20)),
    expected: required(node, 'expected').literal,
    assertions: parseFileParseGoldenAssertions(required(node, 'assertions'))
  };
}

export function parseFileParseDebugRevision(node: JsonSourceNode): FileParseDebugRevision {
  return {
    revisionId: metadata(node, 'revisionId', w.id), caseId: metadata(node, 'caseId', w.id), revisionNo: metadata(node, 'revisionNo', w.positiveInteger),
    previousRevisionId: metadata(node, 'previousRevisionId', nilId), source: metadata(node, 'source', sourceSelection),
    sourceDigest: metadata(node, 'sourceDigest', digest), expectedDigest: metadata(node, 'expectedDigest', digest),
    assertions: parseFileParseGoldenAssertions(required(node, 'assertions')), actionAt: metadata(node, 'actionAt', w.webTime)
  };
}
const differenceValueKind = w.oneOf(['MISSING', 'NULL', 'STRING', 'NUMBER', 'BOOLEAN', 'OBJECT', 'ARRAY'] as const);
function parseDifferenceKind(node: JsonSourceNode, field: 'expectedKind' | 'actualKind', snapshot: JsonSourceNode, versioned: boolean): FileParseGoldenDifferenceValueKind {
  if (!versioned) {
    if (Object.prototype.hasOwnProperty.call(sourceObject(node), field)) throw new w.WireContractError('versionless difference kind');
    return 'UNRECORDED';
  }
  const kind = metadata(node, field, differenceValueKind);
  if (snapshot.literal === 'null') return kind;
  const consistent = kind === 'STRING' ? snapshot.literal.startsWith('"')
    : kind === 'NUMBER' ? /^-?\d/.test(snapshot.literal)
    : kind === 'BOOLEAN' && (snapshot.literal === 'true' || snapshot.literal === 'false');
  if (!consistent) throw new w.WireContractError(`${field} snapshot`);
  return kind;
}
function comparison(node: JsonSourceNode, versioned: boolean): FileParseGoldenComparison {
  const differences = parseFileParseDebugSourceList(required(node, 'differences'), value => {
    const expected = required(value, 'expected'), actual = required(value, 'actual');
    return {
      path: metadata(value, 'path', pointer), reason: metadata(value, 'reason', w.text), expected, actual,
      expectedKind: parseDifferenceKind(value, 'expectedKind', expected, versioned),
      actualKind: parseDifferenceKind(value, 'actualKind', actual, versioned)
    };
  });
  if (differences.length > 1000) throw new w.WireContractError('difference limit');
  return { status: metadata(node, 'status', w.oneOf(['PASS', 'FAIL', 'ERROR'] as const)), differences,
    truncated: metadata(node, 'truncated', w.boolean), errorCode: metadata(node, 'errorCode', nilText) };
}
export function parseFileParseDebugDiff(node: JsonSourceNode): FileParseDebugDiff {
  const versioned = Object.prototype.hasOwnProperty.call(sourceObject(node), 'schemaVersion');
  const schemaVersion = versioned ? metadata(node, 'schemaVersion', w.oneOf(['file-parse-debug-diff/v2'] as const)) : undefined;
  return { ...(schemaVersion ? { schemaVersion } : {}), candidateGolden: comparison(required(node, 'candidateGolden'), versioned),
    ...(node.children.baselineGolden ? { baselineGolden: comparison(node.children.baselineGolden, versioned) } : {}),
    ...(node.children.baselineCandidate ? { baselineCandidate: comparison(node.children.baselineCandidate, versioned) } : {}) };
}
function outcome(node: JsonSourceNode): FileParseDebugOutcome {
  return {
    completeness: metadata(node, 'completeness', w.oneOf(['PARTIAL_DEBUG', 'COMPLETE_SELECTED_ROOTS'] as const)),
    candidates: parseFileParseDebugSourceList(required(node, 'candidates'), value => ({
      rootCode: metadata(value, 'rootCode', w.text), sourceGroupId: metadata(value, 'sourceGroupId', nilId),
      sourceRefs: metadata(value, 'sourceRefs', w.list(w.string)), value: required(value, 'value'), evidence: required(value, 'evidence')
    })),
    issues: metadata(node, 'issues', w.list(w.record({ rootCode: nilText, code: w.text, path: nilText, message: w.string, blocking: w.boolean }))),
    transformations: required(node, 'transformations'), diagnostics: required(node, 'diagnostics'),
    decisions: metadata(node, 'decisions', w.list(w.record({ rootCode: w.text, location: w.text, callLocations: w.list(w.text), strategyCode: nilText, state: w.text, errorCode: nilText }))),
    counts: metadata(node, 'counts', w.record({ pageCount: w.integer, candidateCount: w.integer }))
  };
}
export function parseFileParseDebugOutput(node: JsonSourceNode): FileParseDebugOutput {
  const baseline = node.children.baseline, baselineValue = node.children.baselineValue;
  if (Boolean(baseline) !== Boolean(baselineValue)) throw new w.WireContractError('baseline pair');
  return { candidate: outcome(required(node, 'candidate')), candidateValue: required(node, 'candidateValue'),
    ...(baseline && baselineValue ? { baseline: outcome(baseline), baselineValue } : {}) };
}

/** Only validated JSON numeric tokens are interpolated; all property names/metadata use JSON.stringify. */
export function serializeFileParseGoldenAssertions(assertions: FileParseGoldenAssertions): string {
  const decimals = `{${Object.entries(assertions.decimalTolerances).map(([key, value]) => `${JSON.stringify(pointer(key))}:${decimalToken(value)}`).join(',')}}`;
  const rest = {
    ignoredPaths: assertions.ignoredPaths, arrayKeys: assertions.arrayKeys, requiredPaths: assertions.requiredPaths,
    absentPaths: assertions.absentPaths, canonicalDatePaths: assertions.canonicalDatePaths,
    expectedErrorCode: assertions.expectedErrorCode, maximumDifferences: assertions.maximumDifferences,
    expectedPageCount: assertions.expectedPageCount, expectedCandidateCount: assertions.expectedCandidateCount
  };
  const source = `${JSON.stringify(rest).slice(0, -1)},"decimalTolerances":${decimals}}`;
  parseFileParseGoldenAssertions(parseJsonSource(source));
  return source;
}
export function serializeFileParseDebugRevision(payload: AppendFileParseDebugRevision): string {
  const expected = parseJsonSource(payload.expected).literal;
  const metadata = { expectedVersion: w.long(payload.expectedVersion), source: sourceSelection(payload.source), captureMode: mode(payload.captureMode) };
  return `${JSON.stringify(metadata).slice(0, -1)},"expected":${expected},"assertions":${serializeFileParseGoldenAssertions(payload.assertions)}}`;
}
export function serializeFileParseDebugRun(payload: SubmitFileParseDebugRun): string {
  const target = w.record({ side, kind: targetKind, versionId: w.id, rowVersion: w.long, contentHash: digest,
    templates: w.list(w.record({ useCaseCode: w.text, templateId: w.id, metadataScope: w.oneOf(['APP', 'TENANT'] as const) })) });
  const result = w.record({ idempotencyKey: w.text, mode, cases: limited(w.record({ revisionId: w.id, targets: limited(target, 2) }), 100) })(payload);
  if (!result.cases.length || result.cases.some(value => value.targets.filter(target => target.side === 'CANDIDATE').length !== 1
    || value.targets.filter(target => target.side === 'BASELINE').length > 1
    || result.mode === 'PARSE_COMPARE' && value.targets.length !== 2)) throw new w.WireContractError('run selections');
  return JSON.stringify(result);
}

const affine = w.record({ sourceWidth: w.positiveInteger, sourceHeight: w.positiveInteger, outputWidth: w.positiveInteger, outputHeight: w.positiveInteger,
  a: finite, b: finite, c: finite, d: finite, tx: finite, ty: finite });
const validatedAffine: typeof affine = value => {
  const result = affine(value);
  if (Math.abs(result.a * result.d - result.b * result.c) < 1e-12) throw new w.WireContractError('singular affine');
  for (const x of [0, result.outputWidth]) for (const y of [0, result.outputHeight]) {
    const sx = result.a * x + result.c * y + result.tx, sy = result.b * x + result.d * y + result.ty;
    if (!Number.isFinite(sx) || !Number.isFinite(sy) || sx < -1e-6 || sy < -1e-6 || sx > result.sourceWidth + 1e-6 || sy > result.sourceHeight + 1e-6) throw new w.WireContractError('affine bounds');
  }
  return result;
};
const geometryShape = w.record({
  space: w.oneOf(['SOURCE_NORMALIZED_TOP_LEFT'] as const), artifactId: w.id, pageIndex: nilInteger,
  width: w.nullable(w.positiveInteger), height: w.nullable(w.positiveInteger), polygon: w.list(w.record({ x: normalized, y: normalized })),
  chain: w.list(w.record({ kind: w.oneOf(['PREPROCESS', 'DEBUG_RECIPE'] as const), sourceArtifactId: w.id, artifactId: nilId, technicalFileId: nilId,
    sourceDigest: digest, outputDigest: digest, recipeDigest: digest, pageIndex: nilInteger, outputToSource: validatedAffine })), unlocatableReason: nilText
});
const geometry: w.Parser<FileParseDiagnosticGeometry> = value => {
  const result = geometryShape(value);
  if (result.unlocatableReason === null ? (!result.width || !result.height || result.polygon.length < 3) : result.polygon.length !== 0) throw new w.WireContractError('locatable geometry');
  return result;
};
const boundsShape = w.record({ left: normalized, top: normalized, right: normalized, bottom: normalized });
const bounds: typeof boundsShape = value => {
  const result = boundsShape(value);
  if (result.left > result.right || result.top > result.bottom) throw new w.WireContractError('input bounds');
  return result;
};
const diagnosticEntry = w.record({
  evidenceArtifactId: nilId, sourceArtifactId: w.id, rawArtifactId: nilId, debugRawFileId: nilId,
  rulePath: w.text, ruleDigest: digest, target: w.string, layer: w.oneOf(['VALUE', 'ANCHOR', 'TITLE', 'SCOPE', 'EXCLUDED'] as const), reason: w.text,
  pageId: nilText, frameIndex: nilInteger, blockId: nilText, providerPath: nilText, inputBounds: w.nullable(bounds), geometry,
  rootCode: w.nullable(w.text), location: w.text, state: w.text, errorCode: nilText
});
const pagination = { offset: bounded(1000), limit: bounded(100, 1), hasMore: w.boolean, truncated: w.boolean };
export const parseFileParseDiagnosticPage: w.Parser<FileParseDiagnosticPage> = w.record({
  version: value => { if (value !== 2) throw new w.WireContractError('diagnostic version'); return 2 as const; }, schema: w.oneOf(['layout-diagnostics-v2'] as const),
  entries: limited(diagnosticEntry, 100), ...pagination, truncatedRules: w.list(w.text),
  contexts: w.list(w.record({ rootCode: w.nullable(w.text), location: w.text, state: w.text, errorCode: nilText, unitId: nilId, generation: w.nullable(w.long), attempt: w.integer }))
});
export const parseFileParseDiagnosticTimeline: w.Parser<FileParseDiagnosticTimelinePage> = w.record({
  entries: limited(w.record({ kind: w.text, id: nilId, code: nilText, state: w.text, attempt: w.integer, classification: nilText, errorCode: nilText,
    at: w.nullable(w.webTime), nextRunAt: w.nullable(w.webTime), relatedId: nilId, inputDigest: w.nullable(digest), strategyCode: nilText, nativeFileId: nilId }), 100), ...pagination
});
export const parseFileParseFailureHistory: w.Parser<FileParseFailureHistory> = w.record({ entries: limited(w.record({
  id: w.id, tenantId: w.id, sourceAppId: w.id, requestId: w.id, unitId: w.id, rootUnitCode: w.text,
  generation: w.long, attempt: w.integer, planDigest: digest, stageReceiptId: w.id, rawStageReceiptId: w.id,
  sourceArtifactId: w.id, rawArtifactId: w.id, evidenceArtifactId: w.id, sourceDigest: digest, rawDigest: digest, evidenceDigest: digest,
  failedAt: w.webTime, errorCode: w.text, retryable: w.boolean, failureKind: w.text, executionReference: w.text
}), 100), nextAfterId: nilId, hasMore: w.boolean });

const membershipOrder: w.Parser<number> = value => value === -1 ? -1 : w.integer(value);
const sourceRoot = w.record({
  requestId: w.id, rootUnitId: w.id, rootCode: w.text, groupId: nilId,
  groupCode: nilText, groupType: nilText, groupOrder: w.integer, groupState: nilText,
  profileId: w.id, profileVersionId: w.id, profileCode: w.text, profileVersion: w.positiveInteger,
  profileContentHash: digest, businessHandlerCode: w.text, unitState: w.text, generation: w.long,
  attempt: bounded(2147483647), pageCount: bounded(20000), availability: w.text
});
const admission: w.Parser<boolean> = value => { if (value !== true) throw new w.WireContractError('source requires admission'); return true; };
export const parseFileParseDebugSourceRoots = w.record({
  requestId: w.id, mode, entries: limited(sourceRoot, 100), nextAfterId: nilId, hasMore: w.boolean,
  requiresAdmission: admission, availability: w.text
});
const replayShape = w.record({ artifactId: w.id, role: w.oneOf(['OCR_RAW', 'AI_RAW', 'EXTRACTED_JSON', 'NATIVE_TEXT'] as const),
  pageIndex: nilInteger, contentType: w.text, checksumSha256: digest, producerUnitId: nilId,
  producerCode: nilText, producerState: nilText, pageArtifactIds: limited(w.id, 100),
  coverageTruncated: w.boolean, selectable: w.boolean, availability: w.text });
const sourceReplay: typeof replayShape = value => {
  const result = replayShape(value);
  if (result.coverageTruncated && result.selectable) throw new w.WireContractError('incomplete replay coverage');
  return result;
};
export const parseFileParseDebugSourceItems = w.record({
  root: sourceRoot, mode, pages: limited(w.record({ artifactId: w.id, role: w.text, inputItemId: nilId,
    pageIndex: nilInteger, rootOrder: bounded(20000), groupItemOrder: membershipOrder, groupItemRole: nilText,
    contentType: w.text, checksumSha256: digest, width: w.nullable(w.positiveInteger), height: w.nullable(w.positiveInteger),
    selectable: w.boolean, availability: w.text }), 100),
  nextPageOffset: w.nullable(bounded(20000)), hasMorePages: w.boolean, replay: limited(sourceReplay, 100),
  nextReplayAfterId: nilId, hasMoreReplay: w.boolean, requiresAdmission: admission, availability: w.text
});
export const parseFileParseDebugRevisionLifecycle = w.record({ revisionId: w.id, caseId: w.id, isRetired: w.boolean,
  retiredAt: w.nullable(w.webTime), caseVersion: w.long, caseArchived: w.boolean, currentRevisionId: nilId, isCurrent: w.boolean });
