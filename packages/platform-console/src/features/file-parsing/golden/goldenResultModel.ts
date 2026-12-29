import type { FileParseDebugOutcome, FileParseDiagnosticEntry } from '../../../entities/file-parsing/debugTypes';
import type { FileParseFlowItemView } from '../../../shared/api/fileParsingToolFlowApi';
import { isJsonPointer, type JsonSourceNode } from '../../../shared/utils/jsonSource';

export type GoldenField = { pointer: string; label: string; depth: number; node: JsonSourceNode; container: boolean };
const escapePointer = (key: string) => key.replace(/~/g, '~0').replace(/\//g, '~1');
function* walkFields(node: JsonSourceNode): Generator<GoldenField> {
  const stack = [{ pointer: '', label: '整体输出', depth: 0, node }];
  while (stack.length) {
    const next = stack.pop()!;
    const first = next.node.literal.trimStart()[0];
    yield { ...next, container: first === '[' || first === '{' };
    for (let index = next.node.entries.length - 1; index >= 0; index--) {
      const child = next.node.entries[index];
      stack.push({ pointer: `${next.pointer}/${escapePointer(child.key)}`, label: child.key, depth: next.depth + 1, node: child.value });
    }
  }
}
function checkFieldLimit(limit: number) {
  if (!Number.isSafeInteger(limit) || limit < 1 || limit > 100) throw new Error('Invalid field window');
}
function fieldOffset(ordinal: number, limit: number) {
  return Math.floor(ordinal / limit) * limit;
}
/** Window the token tree; arbitrary numbers are never converted to JS Number. */
export function goldenFields(node: JsonSourceNode, offset = 0, limit = 100): { fields: GoldenField[]; hasMore: boolean } {
  checkFieldLimit(limit);
  if (!Number.isSafeInteger(offset) || offset < 0) throw new Error('Invalid field page');
  const fields: GoldenField[] = [];
  let count = 0;
  for (const field of walkFields(node)) {
    if (count++ < offset) continue;
    if (fields.length === limit) return { fields, hasMore: true };
    fields.push(field);
  }
  return { fields, hasMore: false };
}
/** FileParseDebugEvaluation.value returns one candidate value or an ordered array of values. */
export function findDifferenceField(outcome: FileParseDebugOutcome, path: string, limit = 100): { candidateIndex: number; pointer: string; offset: number } | null {
  checkFieldLimit(limit);
  if (!isJsonPointer(path)) return null;
  let candidateIndex = 0, pointer = path;
  if (outcome.candidates.length !== 1) {
    const match = /^\/(0|[1-9]\d*)(\/.*)?$/.exec(path);
    if (!match) return null;
    candidateIndex = Number(match[1]); pointer = match[2] ?? '';
    if (!Number.isSafeInteger(candidateIndex)) return null;
  }
  const candidate = outcome.candidates[candidateIndex];
  if (!candidate) return null;
  let ordinal = 0;
  for (const field of walkFields(candidate.value)) {
    if (field.pointer === pointer) return { candidateIndex, pointer, offset: fieldOffset(ordinal, limit) };
    ordinal++;
  }
  return null;
}
export function diagnosticRuleIdentity(entry: FileParseDiagnosticEntry): string {
  return JSON.stringify([entry.rootCode, entry.location, entry.rulePath, entry.ruleDigest, entry.target, entry.state, entry.errorCode,
    entry.sourceArtifactId, entry.rawArtifactId, entry.debugRawFileId, entry.geometry.artifactId, entry.geometry.pageIndex]);
}
export type DiagnosticSource = Pick<FileParseFlowItemView, 'sourceKind' | 'sourceId'>;

// Collection order is independent of diagnostic pagination. IDs belong to separate namespaces.
export function matchingSourceEntries(entries: FileParseDiagnosticEntry[], { sourceKind, sourceId }: DiagnosticSource) {
  if (sourceKind === 'DEBUG_TECHNICAL_FILE') {
    return entries.filter(entry => entry.debugRawFileId === sourceId ||
      entry.geometry.chain.some(step => step.technicalFileId === sourceId));
  }
  if (sourceKind === 'ARTIFACT' || sourceKind === 'DEBUG_SOURCE') {
    return entries.filter(entry => entry.geometry.artifactId === sourceId || entry.sourceArtifactId === sourceId);
  }
  return [];
}

export function diagnosticIdentity(entry: FileParseDiagnosticEntry): string {
  return JSON.stringify([entry.rootCode, entry.location, entry.rulePath, entry.ruleDigest, entry.target, entry.layer, entry.reason, entry.state, entry.errorCode,
    entry.evidenceArtifactId, entry.sourceArtifactId, entry.rawArtifactId, entry.debugRawFileId, entry.pageId, entry.frameIndex, entry.blockId, entry.providerPath, entry.geometry.artifactId, entry.geometry.pageIndex]);
}
function text(node?: JsonSourceNode): string | undefined {
  if (!node?.literal.startsWith('"')) return undefined;
  return JSON.parse(node.literal) as string;
}
/** Layers from one rule and source may be combined. Distinct source pages require an explicit choice. */
export function automaticDiagnostic(linked: FileParseDiagnosticEntry[]) {
  if (new Set(linked.map(diagnosticRuleIdentity)).size !== 1) return undefined;
  return linked.find(entry => entry.layer === 'VALUE') ?? linked[0];
}

/** Direct layout output has an owned evidence envelope. Transformed output requires an explicit association; leaf-name matching is never enough. */
export function goldenFieldDiagnostics(outcome: FileParseDebugOutcome, candidate: FileParseDebugOutcome['candidates'][number], field: Pick<GoldenField, 'pointer'>, entries: FileParseDiagnosticEntry[]): FileParseDiagnosticEntry[] {
  if (outcome.transformations.entries.length) return [];
  const segments = field.pointer.slice(1).split('/').map(segment => segment.replace(/~1/g, '/').replace(/~0/g, '~'));
  let envelope = candidate.value;
  let target: string | undefined;
  for (let index = 0; index < segments.length; index++) {
    if (segments[index] === 'fields' && envelope.children.fieldEvidence?.literal.startsWith('[')) {
      target = '/' + segments.slice(index + 1).map(escapePointer).join('/'); break;
    }
    const next = envelope.children[segments[index]];
    if (!next) return [];
    envelope = next;
  }
  if (!target || target === '/') return [];
  const inline = envelope.children.fieldEvidence.entries.map(item => item.value);
  const owned = candidate.evidence.entries.map(item => item.value).filter(item => text(item.children.target) === target && inline.some(value => value.literal === item.literal));
  return entries.filter(entry => entry.rootCode === candidate.rootCode && entry.target === target && ['SELECTED', 'SUCCEEDED'].includes(entry.state)
    && candidate.sourceRefs.includes(`artifact:${entry.sourceArtifactId}`) && owned.some(item => {
      if (text(item.children.sourceArtifactId) !== entry.sourceArtifactId) return false;
      const raw = text(item.children.rawArtifactId), debugRaw = text(item.children.debugRawFileId);
      if (!(raw && raw === entry.rawArtifactId) && !(debugRaw && debugRaw === entry.debugRawFileId)) return false;
      return [...(item.children.sources?.entries ?? []), ...(item.children.anchors?.entries ?? [])].some(block =>
        text(block.value.children.providerPath) === entry.providerPath && text(block.value.children.blockId) === entry.blockId);
    }));
}

/** Reverse lookup uses the same evidence checks as forward navigation, across the entire candidate. */
export function findDiagnosticField(
  outcome: FileParseDebugOutcome,
  candidate: FileParseDebugOutcome['candidates'][number],
  entry: FileParseDiagnosticEntry,
  { root, prefix, limit }: { root: JsonSourceNode; prefix: string; limit: number }
) {
  checkFieldLimit(limit);
  if (outcome.transformations.entries.length || candidate.rootCode !== entry.rootCode) return null;
  let matched: { pointer: string; offset: number } | null = null;
  let ordinal = 0;
  for (const row of walkFields(root)) {
    const pointer = prefix + row.pointer;
    if (pointer.endsWith('/fields' + entry.target) && goldenFieldDiagnostics(outcome, candidate, { pointer }, [entry]).length) {
      if (matched) return null;
      matched = { pointer, offset: fieldOffset(ordinal, limit) };
    }
    ordinal++;
  }
  return matched;
}
