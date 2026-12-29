import type {
  FileParseDebugSide,
  FileParseDebugOutcome,
  FileParseDiagnosticTimeline as Timeline
} from '../../../packages/platform-console/src/entities/file-parsing/debugTypes';
import type { createParseRequests } from './parseRequests';
import { checksum, record } from './runtime';
import { sampleOcrInput } from './parseImages';

type Row = ReturnType<ReturnType<typeof createParseRequests>['find']>['row'];
type Stage = Row['stageTimeline'][number];
export const rootCode = 'document-1';
export const selectedDecision: FileParseDebugOutcome['decisions'][number] = {
  rootCode,
  location: 'body',
  callLocations: ['body'],
  state: 'SELECTED',
  strategyCode: null,
  errorCode: null
};
export type DebugExecution = {
  files: ReturnType<typeof technicalFiles>;
  detail: {
    runCaseId: string;
    state: string;
    attempt: number;
    errorCode: string | null;
    nextRunAt: string | null;
    reusedFromRunCaseId: string | null;
    resultAvailable: boolean;
  };
  receipt: { asyncJobId: string };
  owner: { runCaseId: string; attempt: number; createdAt: string; completedAt: string | null };
  sides: FileParseDebugSide[];
  pageIds: string[];
};

export function extractionPages(row: Row) {
  const { artifactIds } = row.groups[0].safeSummary as { artifactIds?: string[] };
  return (
    artifactIds?.map((id) => record(row.artifacts, (page) => page.artifactId === id)) ??
    row.artifacts.filter((page) => page.artifactRole === 'PREPROCESS_PAGE')
  );
}

// Each terminal extraction owns its evidence. A retry never changes the failed receipt.
export function extractions(row: Row) {
  return row.stageTimeline.filter(
    (stage) => stage.stageCode === 'EXTRACT' && ['SUCCEEDED', 'FAILED'].includes(stage.status)
  );
}
export const evidenceId = (row: Row, stage: Stage) => row.requestId + String(7 + stage.stageAttempt).padStart(2, '0');

export async function evidenceArtifact(row: Row, stage: Stage) {
  const artifactId = evidenceId(row, stage);
  const safeSummary = {
    schema: 'layout-diagnostics-v2',
    executionUnitCode: rootCode,
    sourceArtifactId: extractionPages(row)[0].artifactId,
    rawArtifactId: row.requestId + '07'
  };
  const bytes = new TextEncoder().encode(
    JSON.stringify({
      ...safeSummary,
      stageReceiptId: stage.receiptId,
      attempt: stage.stageAttempt,
      errorCode: stage.errorCode
    })
  );
  return {
    artifactId,
    fileCode: 'parse-evidence-' + artifactId,
    stageReceiptId: stage.receiptId,
    artifactRole: 'EVIDENCE',
    contentType: 'application/json',
    groupable: false,
    restricted: true,
    createdAt: stage.completedAt,
    safeSummary,
    sizeBytes: String(bytes.length),
    checksumSha256: await checksum(bytes.buffer)
  };
}

const blank = {
  id: null,
  code: null,
  classification: null,
  errorCode: null,
  at: null,
  nextRunAt: null,
  relatedId: null,
  inputDigest: null,
  strategyCode: null,
  nativeFileId: null
};

export function productionTimeline(row: Row) {
  const entries: Timeline[] = [];
  const inputDigest = extractionPages(row)[0].checksumSha256;
  const root = extractions(row).at(-1);
  if (root)
    entries.push({
      ...blank,
      kind: 'ROOT',
      id: row.requestId + '15',
      code: rootCode,
      state: root.status,
      attempt: root.stageAttempt,
      classification: root.status === 'FAILED' ? 'CONTENT_FAILURE' : null,
      errorCode: root.errorCode,
      inputDigest
    });
  for (const stage of row.stageTimeline)
    entries.push({
      ...blank,
      kind: 'RECEIPT',
      id: stage.receiptId,
      code: stage.stageCode,
      state: stage.status,
      attempt: stage.stageAttempt,
      errorCode: stage.errorCode,
      at: stage.createdAt,
      relatedId: row.asyncJobId,
      inputDigest
    });
  return entries;
}

export function technicalFiles(row: Row, runCaseId: string, sides: FileParseDebugSide[], pageIds: string[]) {
  return sides.flatMap((side, sideIndex) =>
    pageIds.map((id, i) => {
      // Technical records and native files have distinct IDs even for identical source bytes.
      const prefix = runCaseId + String(sideIndex + 1) + String(i + 1).padStart(3, '0');
      const page = record(row.artifacts, (artifact) => artifact.artifactId === id);
      const input =
        page.artifactRole === 'PREPROCESS_PAGE' && (page.pageIndex === 0 || page.pageIndex === 1)
          ? { id: prefix + '4', fileId: prefix + '5', pageIndex: page.pageIndex }
          : undefined;
      return { callId: prefix + '1', id: prefix + '2', fileId: prefix + '3', side, page, input };
    })
  );
}
export async function debugTimeline({ detail, receipt, owner, files, sides }: DebugExecution) {
  const { runCaseId: id, attempt, state, nextRunAt, errorCode, reusedFromRunCaseId } = detail;
  const entries: Timeline[] = [
    { ...blank, kind: 'RUN_CASE', id, state, attempt, nextRunAt, errorCode, relatedId: receipt.asyncJobId }
  ];
  if (reusedFromRunCaseId)
    entries.push({ ...blank, kind: 'REUSED_FROM', id, state: 'REUSED', attempt, relatedId: owner.runCaseId });
  for (const file of files)
    entries.push({
      ...blank,
      kind: 'OCR_CALL',
      id: file.callId,
      state: 'SUCCEEDED',
      attempt: owner.attempt,
      classification: 'TECHNICAL_CALL',
      at: owner.createdAt,
      relatedId: file.id
    });
  for (const file of files) {
    const technical = {
      ...blank,
      kind: 'TECHNICAL_FILE' as const,
      state: 'SUCCEEDED',
      attempt: 0,
      classification: file.side,
      at: owner.completedAt,
      relatedId: file.page.artifactId
    };
    let inputDigest = file.page.checksumSha256;
    if (file.input) {
      const { geometry } = await sampleOcrInput(file.input.pageIndex);
      entries.push({
        ...technical,
        id: file.input.id,
        code: 'INPUT_PNG',
        inputDigest: geometry.sourceDigest,
        nativeFileId: file.input.fileId
      });
      inputDigest = geometry.outputDigest;
    }
    entries.push({ ...technical, id: file.id, code: 'OCR_RAW', inputDigest, nativeFileId: file.fileId });
  }
  if (detail.resultAvailable)
    for (const side of sides) {
      entries.push({
        ...blank,
        kind: 'STRATEGY',
        code: selectedDecision.location,
        state: selectedDecision.state,
        attempt: owner.attempt,
        classification: side
      });
    }
  return entries;
}
