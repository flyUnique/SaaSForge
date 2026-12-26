import { contentDigest, matchesFields, MockFailure, pageOf, record, type DemoRequest, type Fields } from './runtime';

type Source = {
  artifactId: string;
  checksumSha256: string;
  pageIndex?: number;
  pageLabel?: string;
};
type Flow = {
  flowId: string;
  owner: Fields;
  sources: Source[];
  value: Fields;
};
type Execution = {
  receiptId: string | null;
  jobId: string;
  jobAttempt: number;
  state: string;
  at: string;
  flows: Flow[];
};

const digest = async (value: unknown) => (await contentDigest(value)).slice(7);

async function describe({ flowId, owner, sources, value }: Flow, { receiptId, state, at }: Execution) {
  const eachPage = sources.length > 1 && state === 'SUCCEEDED';
  const extract = {
    logicalId: 'extract',
    nodePath: eachPage ? 'body/body' : 'body',
    parentPath: eachPage ? 'body' : null,
    kind: 'TOOL',
    toolCode: 'document.layout-extract',
    toolVersion: '1'
  };
  const nodes = eachPage
    ? [
        { logicalId: 'pages', nodePath: 'body', parentPath: null, kind: 'FOREACH', toolCode: null, toolVersion: null },
        extract
      ]
    : [extract];
  const summary = {
    flowId,
    owner,
    stageReceiptId: receiptId,
    state,
    generation: '1',
    ownerGeneration: '1',
    executionWindowNo: 1,
    deadline: new Date(Date.parse(at) + 3600000).toISOString(),
    planDigest: await digest(nodes),
    resultDigest: state === 'SUCCEEDED' ? await digest(value) : null,
    errorCode: state === 'FAILED' ? 'FORMAT_UNSUPPORTED' : null,
    waitReason: null,
    createdAt: at,
    updatedAt: at
  };
  return { summary, sources, value, structure: { planDigest: summary.planDigest, nodes } };
}

export async function parseFlowFacts({ path, params }: DemoRequest, execution: Execution) {
  const { flows, jobId, jobAttempt, state, at, receiptId } = execution;
  const [, suffix] = path.split('/flows');
  const runs = await Promise.all(flows.map((flow) => describe(flow, execution)));
  if (!suffix)
    return pageOf(
      runs.map((run) => run.summary),
      params
    );
  const [, flowId, op, id, action] = suffix.split('/');
  const { summary, sources, value, structure } = record(runs, (run) => run.summary.flowId === flowId);
  if (op === 'structure') return structure;

  const rootId = flowId + '1';
  const { planDigest, deadline, errorCode } = summary;
  const errorType = errorCode ? 'CONTENT' : null;
  const eachPage = structure.nodes[0].kind === 'FOREACH';
  async function instance(source?: Source, order?: number) {
    const root = order === undefined;
    const nodeId = root ? rootId : flowId + String(order + 2);
    const attemptId = nodeId + '1';
    const output = source
      ? {
          sourceArtifactId: source.artifactId,
          pageIndex: source.pageIndex,
          pageLabel: source.pageLabel,
          fields: value.fields ?? value
        }
      : value;
    const resultDigest = source ? await digest(output) : summary.resultDigest;
    const node = {
      nodeId,
      parentNodeId: root ? null : rootId,
      nodePath: root ? 'body' : 'body/body',
      itemOrder: order ?? null,
      kind: root && eachPage ? 'FOREACH' : 'TOOL',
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
    return { node, attemptId, output, inputs: source ? [source] : sources };
  }

  const instances = [await instance(), ...(eachPage ? await Promise.all(sources.map(instance)) : [])];
  if (op === 'nodes' && !id) {
    return pageOf(
      instances
        .map((entry) => entry.node)
        .filter(
          (node) =>
            (params.get('rootsOnly') !== 'true' || node.parentNodeId === null) &&
            matchesFields(params, node, ['nodePath', 'state', 'parentNodeId', 'itemOrder'])
        ),
      params
    );
  }
  const manifest = sources.map(({ artifactId, checksumSha256 }, stableOrder) => ({
    stableOrder,
    sourceKind: 'ARTIFACT',
    sourceId: artifactId,
    sourceDigest: checksumSha256
  }));
  const collectionDigest = await digest(manifest);
  const { node, attemptId, output, inputs } = record(
    instances,
    (entry) => entry.node.nodeId === (op === 'nodes' ? id : op === 'decisions' && id ? rootId : params.get('nodeId'))
  );
  const { nodeId, resultDigest } = node;
  const inputDigest = inputs.length === 1 ? inputs[0].checksumSha256 : collectionDigest;
  if (op === 'nodes' && action === 'attempts') {
    const outcome = state === 'FAILED' ? 'KNOWN_FAILED' : state === 'CANCELLED' ? 'CANCELLED_BEFORE_DISPATCH' : state;
    return pageOf(
      [
        {
          attemptId,
          nodeId,
          attemptNo: 1,
          outcome,
          jobId,
          jobAttempt,
          ownerGeneration: '1',
          flowGeneration: '1',
          executionWindowNo: 1,
          stageReceiptId: receiptId,
          nativeReference: null,
          inputDigest,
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
  }
  if (op === 'nodes' && action === 'items')
    return pageOf(
      node.kind === 'FOREACH'
        ? manifest.map((item) => ({
            ...item,
            itemId: nodeId + String(item.stableOrder + 1),
            foreachNodeId: nodeId,
            collectionDigest,
            frozenAt: at
          }))
        : [],
      params
    );
  if (op === 'dependencies')
    return pageOf(
      inputs.map((input, index) => ({
        dependencyId: attemptId + String(index + 1),
        attemptId,
        referenceKind: 'ARTIFACT',
        referenceId: input.artifactId,
        referenceRole: 'INPUT',
        contentDigest: input.checksumSha256,
        boundAt: at
      })),
      params
    );
  if (op === 'decisions') {
    const evidence =
      node.kind === 'FOREACH'
        ? { collectionDigest, items: manifest }
        : errorCode
          ? { errorType, errorCode, inputDigest }
          : null;
    const decisions = evidence
      ? [
          {
            decisionId: nodeId + '1',
            nodeId,
            attemptId,
            flowGeneration: '1',
            type: errorCode ? 'CONTENT_FAILURE' : 'FOREACH_MANIFEST',
            selectedCode: null,
            inputDigest,
            ruleDigest: planDigest,
            evidenceDigest: await digest(evidence),
            originalAttemptId: null,
            reuseSourceDecisionId: null,
            occurredAt: at
          }
        ]
      : [];
    if (!id) return pageOf(decisions, params);
    if (action === 'evidence') {
      const decision = record(decisions, (row) => row.decisionId === id);
      return { contentType: 'application/json', value: evidence, digest: decision.evidenceDigest };
    }
  }
  if (op === 'nodes' && action === 'output') {
    if (!resultDigest) throw new MockFailure('节点尚无可读取的结果', 409);
    return { contentType: 'application/json', value: output, digest: resultDigest };
  }
}
