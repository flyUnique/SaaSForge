export const runtimeNow = '2026-10-31T00:00:00Z';
export const runtimeFlow = {
  flowId: '20',
  owner: {
    ownerKind: 'DEBUG_CASE' as const,
    scope: { tenantId: '7', sourceAppId: '10' },
    runId: '7',
    runCaseId: '8',
    side: 'CANDIDATE' as const,
    rootCode: 'root',
    owningStage: 'EXTRACT' as const,
    purpose: 'INITIAL_EXTRACT' as const,
    repairRoundCode: null,
    sidePlanDigest: 'a'.repeat(64),
    repairSourceDigest: null
  },
  stageReceiptId: null,
  state: 'WAITING' as const,
  generation: '1',
  ownerGeneration: '1',
  executionWindowNo: 1,
  deadline: runtimeNow,
  planDigest: 'a'.repeat(64),
  resultDigest: null,
  errorCode: null,
  waitReason: 'WAITING_CHILDREN',
  createdAt: runtimeNow,
  updatedAt: runtimeNow
};
export const runtimeNode = {
  nodeId: '30',
  parentNodeId: null,
  nodePath: 'body',
  itemOrder: null,
  kind: 'FOREACH' as const,
  state: 'RUNNING' as const,
  currentAttempt: 0,
  currentJobId: null,
  acceptedAttemptId: null,
  reuseDecisionId: null,
  resultDigest: null,
  errorType: null,
  errorCode: null,
  nextRunAt: null,
  createdAt: runtimeNow,
  updatedAt: runtimeNow
};
export const runtimeItem = {
  itemId: '40',
  foreachNodeId: '30',
  stableOrder: 0,
  sourceKind: 'ARTIFACT' as const,
  sourceId: '501',
  sourceDigest: 'a'.repeat(64),
  collectionDigest: 'a'.repeat(64),
  frozenAt: runtimeNow
};
export function runtimePage<T>(items: T[], total = items.length) {
  return {
    items,
    total,
    pageNo: 1,
    pageSize: 100,
    totalPages: Math.ceil(total / 100),
    hasNext: total > 100
  };
}
export const runtimeStructure = {
  planDigest: 'a'.repeat(64),
  nodes: [
    {
      logicalId: 'pages',
      nodePath: 'body',
      parentPath: null,
      kind: 'FOREACH' as const,
      toolCode: null,
      toolVersion: null
    },
    {
      logicalId: 'read',
      nodePath: 'body/body',
      parentPath: 'body',
      kind: 'TOOL' as const,
      toolCode: 'test.read',
      toolVersion: '1'
    }
  ]
};
