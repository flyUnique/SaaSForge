import { matchesFields, pageOf, type DemoRequest, type Fields } from './runtime';

export function parseFlowFacts(
  { path, params }: DemoRequest,
  owner: Fields,
  receiptId: string | null,
  jobId: string,
  state: string,
  at: string,
  value: Fields
) {
  const flowId = String(receiptId ?? owner.runCaseId) + '01';
  const [, suffix] = path.split('/flows');
  const [, , op, id, action] = suffix.split('/');
  const planDigest = 'a'.repeat(64),
    resultDigest = state === 'SUCCEEDED' ? 'b'.repeat(64) : null;
  const errorCode = state === 'FAILED' ? 'FORMAT_UNSUPPORTED' : null;
  const errorType = errorCode ? 'CONTENT' : null;
  const deadline = new Date(Date.parse(at) + 3600000).toISOString();
  const nodeId = flowId + '1',
    attemptId = nodeId + '1';
  if (!suffix) {
    const item = {
      flowId,
      owner,
      stageReceiptId: receiptId,
      state,
      generation: '1',
      ownerGeneration: '1',
      executionWindowNo: 1,
      deadline,
      planDigest,
      resultDigest,
      errorCode,
      waitReason: null,
      createdAt: at,
      updatedAt: at
    };
    return pageOf([item], params);
  }
  if (op === 'structure')
    return {
      planDigest,
      nodes: [
        {
          logicalId: 'extract',
          nodePath: 'body',
          parentPath: null,
          kind: 'TOOL',
          toolCode: 'builtin.clean',
          toolVersion: '1'
        }
      ]
    };
  if (op === 'decisions' || op === 'dependencies' || action === 'items') return pageOf([], params);
  if (op === 'nodes' && !id) {
    const node = {
      nodeId,
      parentNodeId: null,
      nodePath: 'body',
      itemOrder: null,
      kind: 'TOOL',
      state,
      currentAttempt: 1,
      currentJobId: jobId,
      acceptedAttemptId: resultDigest ? attemptId : null,
      reuseDecisionId: null,
      resultDigest,
      errorType,
      errorCode,
      nextRunAt: null,
      createdAt: at,
      updatedAt: at
    };
    return pageOf(
      [node].filter((row) => matchesFields(params, row, ['nodePath', 'state', 'parentNodeId', 'itemOrder'])),
      params
    );
  }
  if (action === 'attempts')
    return pageOf(
      [
        {
          attemptId,
          nodeId,
          attemptNo: 1,
          outcome: state === 'FAILED' ? 'KNOWN_FAILED' : state === 'CANCELLED' ? 'CANCELLED_BEFORE_DISPATCH' : state,
          jobId,
          jobAttempt: 1,
          ownerGeneration: '1',
          flowGeneration: '1',
          executionWindowNo: 1,
          stageReceiptId: receiptId,
          nativeReference: null,
          inputDigest: planDigest,
          toolDigest: planDigest,
          outputDigest: resultDigest,
          errorType,
          errorCode,
          reusedFromAttemptId: null,
          deadline,
          startedAt: at,
          completedAt: state === 'RUNNING' ? null : at
        }
      ],
      params
    );
  if (action === 'output') return { contentType: 'application/json', value, digest: resultDigest };
}
