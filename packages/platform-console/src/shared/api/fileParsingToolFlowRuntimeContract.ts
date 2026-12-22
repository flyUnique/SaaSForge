import { fileParseStageCodes } from '../../entities/file-parsing/types';
import { parseJsonSource, type JsonSourceNode } from '../utils/jsonSource';
import * as w from './wire';
export type FileParseFlowReadTarget =
  | { kind: 'PRODUCTION'; requestId: string; receiptId: string }
  | {
      kind: 'DEBUG';
      runId: string;
      runCaseId: string;
      side: 'BASELINE' | 'CANDIDATE';
      rootCode?: string;
    };
export const flowNodeStates = [
  'PENDING',
  'READY',
  'RUNNING',
  'WAITING_RESOURCE',
  'WAITING_RETRY',
  'WAITING_CALLBACK',
  'BLOCKED_UNKNOWN',
  'SUCCEEDED',
  'FAILED',
  'CANCELLED',
  'NOT_SELECTED'
] as const;
const kind = w.oneOf([
    'TOOL',
    'SEQUENCE',
    'SWITCH',
    'PARALLEL',
    'FOREACH',
    'FALLBACK'
  ] as const),
  state = w.oneOf(flowNodeStates);
const nilId = w.nullable(w.id),
  nilText = w.nullable(w.string),
  nilInt = w.nullable(w.integer),
  nilTime = w.nullable(w.webTime);
const scope = w.record({ tenantId: w.id, sourceAppId: w.id }),
  stage = w.oneOf(fileParseStageCodes);
function owner(value: unknown) {
  const raw = w.object(value);
  const kind = w.oneOf([
    'PRODUCTION_STAGE',
    'PRODUCTION_UNIT',
    'DEBUG_CASE'
  ] as const)(raw.ownerKind);
  if (kind === 'PRODUCTION_STAGE') {
    const parsed = w.record({ scope, requestId: w.id, owningStage: stage })(
      raw
    );
    if (raw.projectionGroupId !== undefined)
      w.oneOf(['CLEAN', 'MAP', 'AGGREGATE', 'NORMALIZE'] as const)(
        parsed.owningStage
      );
    return {
      ...parsed,
      ...(raw.projectionGroupId !== undefined
        ? { projectionGroupId: w.id(raw.projectionGroupId) }
        : {}),
      ownerKind: kind
    };
  }
  if (kind === 'PRODUCTION_UNIT')
    return {
      ...w.record({
        scope,
        requestId: w.id,
        unitId: w.id,
        originalRootUnitId: w.id,
        purpose: w.oneOf(['INITIAL_EXTRACT', 'REPAIR'] as const),
        repairRoundCode: nilText,
        repairSourceDigest: nilText,
        owningStage: stage
      })(raw),
      ownerKind: kind
    };
  return {
    ...w.record({
      scope,
      runId: w.id,
      runCaseId: w.id,
      side: w.oneOf(['BASELINE', 'CANDIDATE'] as const),
      rootCode: w.text,
      owningStage: stage,
      purpose: w.oneOf([
        'STAGE',
        'INITIAL_EXTRACT',
        'REPAIR',
        'RULE_REPLAY'
      ] as const),
      repairRoundCode: nilText,
      sidePlanDigest: w.text,
      repairSourceDigest: nilText
    })(raw),
    ownerKind: kind
  };
}
export const parseFlowSummary = w.record({
  flowId: w.id,
  owner,
  stageReceiptId: nilId,
  state: w.oneOf([
    'RUNNING',
    'WAITING',
    'BLOCKED_UNKNOWN',
    'SUCCEEDED',
    'FAILED',
    'CANCELLED'
  ] as const),
  generation: w.long,
  ownerGeneration: w.long,
  executionWindowNo: w.positiveInteger,
  deadline: w.webTime,
  planDigest: w.text,
  resultDigest: nilText,
  errorCode: nilText,
  waitReason: nilText,
  createdAt: w.webTime,
  updatedAt: w.webTime
});
export const parseFlowNode = w.record({
  nodeId: w.id,
  parentNodeId: nilId,
  nodePath: w.text,
  itemOrder: nilInt,
  kind,
  state,
  currentAttempt: w.integer,
  currentJobId: nilId,
  acceptedAttemptId: nilId,
  reuseDecisionId: nilId,
  resultDigest: nilText,
  errorType: nilText,
  errorCode: nilText,
  nextRunAt: nilTime,
  createdAt: w.webTime,
  updatedAt: w.webTime
});
export const parseFlowStructure = w.record({
  planDigest: w.text,
  nodes: w.list(
    w.record({
      logicalId: w.text,
      nodePath: w.text,
      parentPath: nilText,
      kind,
      toolCode: nilText,
      toolVersion: nilText
    })
  )
});
const native = w.record({
  kind: w.text,
  id: w.id,
  use: w.oneOf(['DISPATCH', 'REUSE'] as const),
  slot: w.text,
  targetBindingDigest: w.text
});
export const parseFlowAttempt = w.record({
  attemptId: w.id,
  nodeId: w.id,
  attemptNo: w.positiveInteger,
  outcome: w.oneOf([
    'RUNNING',
    'SUCCEEDED',
    'KNOWN_FAILED',
    'UNKNOWN',
    'CANCELLED_BEFORE_DISPATCH'
  ] as const),
  jobId: w.id,
  jobAttempt: w.positiveInteger,
  ownerGeneration: w.long,
  flowGeneration: w.long,
  executionWindowNo: w.positiveInteger,
  stageReceiptId: nilId,
  nativeReference: w.nullable(native),
  inputDigest: w.text,
  toolDigest: w.text,
  outputDigest: nilText,
  errorType: nilText,
  errorCode: nilText,
  reusedFromAttemptId: nilId,
  deadline: w.webTime,
  startedAt: w.webTime,
  completedAt: nilTime
});
export const parseFlowDecision = w.record({
  decisionId: w.id,
  nodeId: w.id,
  attemptId: nilId,
  flowGeneration: w.long,
  type: w.oneOf([
    'SWITCH',
    'FOREACH_MANIFEST',
    'FALLBACK_PREFIX',
    'FALLBACK_ACCEPTANCE',
    'QUALITY_REJECTED',
    'CONTENT_FAILURE',
    'REUSE',
    'EXECUTION_WINDOW',
    'EXPRESSION_EVAL',
    'STRATEGY_CANDIDATE',
    'JOIN',
    'BRANCH_ACTIVATION',
    'NATIVE_PREPARATION',
    'NATIVE_CONFIRMATION'
  ] as const),
  selectedCode: nilText,
  inputDigest: w.text,
  ruleDigest: w.text,
  evidenceDigest: w.text,
  originalAttemptId: nilId,
  reuseSourceDecisionId: nilId,
  occurredAt: w.webTime
});
export const parseFlowItem = w.record({
  itemId: w.id,
  foreachNodeId: w.id,
  stableOrder: w.integer,
  sourceKind: w.oneOf([
    'ARTIFACT',
    'INPUT_ITEM',
    'GROUP',
    'DEBUG_SOURCE',
    'DEBUG_TECHNICAL_FILE'
  ] as const),
  sourceId: w.id,
  sourceDigest: w.text,
  collectionDigest: w.text,
  frozenAt: w.webTime
});
export const parseFlowDependency = w.record({
  dependencyId: w.id,
  attemptId: w.id,
  referenceKind: w.text,
  referenceId: w.id,
  referenceRole: w.text,
  contentDigest: w.text,
  boundAt: w.webTime
});
export type FileParseFlowSummary = ReturnType<typeof parseFlowSummary>;
export type FileParseFlowNodeView = ReturnType<typeof parseFlowNode>;
export type FileParseFlowStructure = ReturnType<typeof parseFlowStructure>;
export type FileParseFlowAttemptView = ReturnType<typeof parseFlowAttempt>;
export type FileParseFlowDecisionView = ReturnType<typeof parseFlowDecision>;
export type FileParseFlowItemView = ReturnType<typeof parseFlowItem>;
export type FileParseFlowDependencyView = ReturnType<
  typeof parseFlowDependency
>;
export type FileParseFlowReadBody = {
  contentType: 'application/json';
  valueSource: string;
  digest: string;
};
export function parseFlowReadBody(
  source: JsonSourceNode
): FileParseFlowReadBody {
  const raw = w.object(JSON.parse(source.literal));
  if (
    !source.children.value ||
    new Blob([source.children.value.literal]).size > 262144
  )
    throw new w.WireContractError('Flow body');
  w.oneOf(['application/json'] as const)(raw.contentType);
  parseJsonSource(source.children.value.literal);
  return {
    contentType: 'application/json',
    valueSource: source.children.value.literal,
    digest: w.text(raw.digest)
  };
}
export const isFlowNodePending = (node: FileParseFlowNodeView) =>
  !['SUCCEEDED', 'FAILED', 'CANCELLED', 'NOT_SELECTED'].includes(node.state);
