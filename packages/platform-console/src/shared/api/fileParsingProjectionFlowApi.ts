import { requestJson, requestJsonSource } from './httpClient';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import type { PageQuery } from './pageTypes';
import {
  parseFlowReadBody,
  parseFlowStructure
} from './fileParsingToolFlowRuntimeContract';
import * as w from './wire';
function closed<S extends Record<string, w.Parser<unknown>>>(shape: S) {
  const parse = w.record(shape),
    keys = new Set(Object.keys(shape));
  return (value: unknown) => {
    if (Object.keys(w.object(value)).some((key) => !keys.has(key)))
      throw new w.WireContractError('closed projection record');
    return parse(value);
  };
}
const hash: w.Parser<string> = (value) => {
  const result = w.text(value);
  if (!/^[a-f0-9]{64}$/.test(result))
    throw new w.WireContractError('projection digest');
  return result;
};
const count =
  (maximum: number, minimum = 0): w.Parser<number> =>
  (value) => {
    const result = w.integer(value);
    if (result < minimum || result > maximum)
      throw new w.WireContractError('projection count');
    return result;
  };
const parseOwner = closed({
  requestId: w.id,
  receiptId: w.id,
  groupId: w.id,
  stage: w.oneOf(['CLEAN', 'MAP', 'AGGREGATE'] as const)
});
export const parseFileParseProjectionSummary = closed({
  owner: parseOwner,
  purpose: w.oneOf(['PURE_REPLAY'] as const),
  qualityRoundCode: w.text,
  planDigest: hash,
  proofDigest: hash,
  inputDigest: hash,
  outputDigest: hash,
  selectedCount: count(4096, 1),
  evaluationCount: count(100000),
  decisionCount: count(100000),
  invocationCount: count(100000)
});
export type FileParseProjectionSummary = ReturnType<
  typeof parseFileParseProjectionSummary
>;
export type FileParseProjectionOwner = FileParseProjectionSummary['owner'];
export type FileParseProjectionTarget = Pick<
  FileParseProjectionOwner,
  'requestId' | 'receiptId'
>;
function base(target: FileParseProjectionTarget) {
  return `/file-parsing/requests/${w.id(target.requestId)}/stages/${w.id(target.receiptId)}/projections`;
}
function path(owner: FileParseProjectionOwner) {
  const parsed = parseOwner(owner);
  return `${base(parsed)}/${parsed.groupId}/${parsed.stage}`;
}
export async function listFileParseProjections(
  target: FileParseProjectionTarget,
  page: PageQuery,
  signal?: AbortSignal
) {
  w.positiveInteger(page.pageNo);
  count(100, 1)(page.pageSize);
  const value = await requestJson<unknown>(
    `${base(target)}?${toPageQuerySearchParams(page)}`,
    { signal }
  );
  const parsed = parsePageResult(value, parseFileParseProjectionSummary);
  if (
    parsed.pageSize > 100 ||
    parsed.items.length > parsed.pageSize ||
    parsed.items.some(
      (row) =>
        row.owner.requestId !== target.requestId ||
        row.owner.receiptId !== target.receiptId
    )
  )
    throw new w.WireContractError('projection page owner or size');
  return parsed;
}
export async function getFileParseProjectionStructure(
  projection: FileParseProjectionSummary,
  signal?: AbortSignal
) {
  const value = parseFlowStructure(
    await requestJson<unknown>(`${path(projection.owner)}/structure`, {
      signal
    })
  );
  if (
    value.planDigest !== projection.planDigest ||
    value.nodes.length < 1 ||
    value.nodes.length > 256
  )
    throw new w.WireContractError('frozen projection structure');
  return value;
}
export async function getFileParseProjectionOutput(
  projection: FileParseProjectionSummary,
  signal?: AbortSignal
) {
  const value = parseFlowReadBody(
    await requestJsonSource(`${path(projection.owner)}/output`, { signal })
  );
  if (value.digest !== projection.outputDigest)
    throw new w.WireContractError('immutable projection output');
  return value;
}

const parseEvidenceKind = w.oneOf([
  'EVALUATION',
  'DECISION',
  'INVOCATION'
] as const);
export type FileParseProjectionEvidenceKind = ReturnType<
  typeof parseEvidenceKind
>;
const parseEvidence = closed({
  kind: parseEvidenceKind,
  index: count(99999),
  key: hash,
  digest: hash,
  byteSize: count(20971520, 1),
  readable: w.boolean
});
export type FileParseProjectionEvidence = ReturnType<typeof parseEvidence>;
export async function listFileParseProjectionEvidence(
  projection: FileParseProjectionSummary,
  kind: FileParseProjectionEvidenceKind,
  page: PageQuery,
  signal?: AbortSignal
) {
  parseEvidenceKind(kind);
  w.positiveInteger(page.pageNo);
  count(100, 1)(page.pageSize);
  const result = parsePageResult(
    await requestJson<unknown>(
      `${path(projection.owner)}/evidence/${kind}?${toPageQuerySearchParams(page)}`,
      { signal }
    ),
    parseEvidence
  );
  if (
    result.pageNo !== page.pageNo ||
    result.pageSize !== page.pageSize ||
    result.items.length > page.pageSize ||
    result.items.some(
      (row, index) =>
        row.kind !== kind ||
        row.index !== (page.pageNo - 1) * page.pageSize + index ||
        row.readable !== row.byteSize <= 262144
    )
  )
    throw new w.WireContractError('projection evidence page');
  return result;
}
export async function getFileParseProjectionEvidenceBody(
  projection: FileParseProjectionSummary,
  evidence: FileParseProjectionEvidence,
  signal?: AbortSignal
) {
  const selected = parseEvidence(evidence);
  if (!selected.readable || selected.byteSize > 262144)
    throw new w.WireContractError('projection evidence exceeds body limit');
  const result = parseFlowReadBody(
    await requestJsonSource(
      `${path(projection.owner)}/evidence/${selected.kind}/${selected.index}/body`,
      { signal }
    )
  );
  if (result.digest !== selected.digest)
    throw new w.WireContractError('immutable projection evidence');
  return result;
}
