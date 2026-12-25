import {
  contentDigest,
  matchesFields,
  pageOf,
  record,
  withinRange,
  MockFailure,
  type DemoRequest,
  type Fields
} from './runtime';
import type { Template } from './workflowFixtures';
import { startFields, workflowFields, endOutput, mapInput, requireSample } from './workflowData';
import { conditionPorts } from './workflowCondition';
import { demoTenants } from './tenants';

const now = () => new Date().toISOString();

function counts(rows: Fields[]) {
  const result: Record<string, string> = {};
  for (const row of rows) {
    const key = String(row.status);
    result[key] = String(Number(result[key] ?? 0) + 1);
  }
  return result;
}

function execution(tenantId: string, runId: string, template: Template, input: Fields, createdAt: string) {
  const run = {
    tenantId,
    runId,
    sourceAppId: '10',
    flowCode: template.flowCode,
    flowVersion: template.version,
    flowMode: template.flowMode,
    status: 'ACTIVE',
    startedAt: createdAt,
    createdAt,
    updatedAt: createdAt,
    versionNo: '1'
  };
  const events: Fields[] = [],
    nodeRuns: Fields[] = [],
    attempts: Fields[] = [],
    approvalTasks: Fields[] = [],
    approvalDecisions: Fields[] = [];
  const facts = {
    run,
    nodeRuns,
    attempts,
    approvalTasks,
    approvalDecisions,
    events,
    nodeRunsTruncated: false,
    tokens: [],
    signalSubscriptions: [],
    joinSnapshots: [],
    branchSnapshots: []
  };
  function event(eventType: string, payload: Fields, at = now()) {
    events.push({ sequence: String(events.length + 1), eventType, payload, occurredAt: at });
    run.updatedAt = at;
    run.versionNo = String(events.length);
  }
  function finish(at: string) {
    Object.assign(run, { status: 'COMPLETED', completedAt: at });
    event('RUN_COMPLETED', {}, at);
  }
  const fields = workflowFields(template);
  const { edges } = template.graphDefinition;
  type Entry = { nodeKey: string; inputRefs: Fields };
  function destinations(key: unknown, ports: string[], output: Fields): Entry[] {
    return edges
      .filter((edge) => edge.sourceNodeKey === key && ports.includes(edge.sourcePort))
      .map((edge) => ({
        nodeKey: edge.targetNodeKey,
        inputRefs: mapInput(edge, output, fields.source(edge) ?? [])
      }));
  }
  function step(queue: Entry[], at = now()) {
    // Only simulate graph transitions locally. No tool, network, or sandbox code is invoked.
    while (queue.length && nodeRuns.length < 100) {
      const { nodeKey, inputRefs } = queue.shift()!;
      const definition = record(template.nodes, (row) => row.nodeKey === nodeKey);
      const { nodeType, config } = definition;
      const nodeRunId = runId + String(nodeRuns.length + 1).padStart(3, '0');
      const attemptId = nodeRunId + '1';
      const outgoing = edges.filter((edge) => edge.sourceNodeKey === nodeKey);
      let status = nodeType === 'FORM' ? 'WAITING_SIGNAL' : nodeType === 'APPROVAL' ? 'WAITING_APPROVAL' : 'SUCCEEDED';
      let selectedPorts: string[] = [];
      let outputRefs: Fields = {};
      let error: Fields = {};
      if (status === 'SUCCEEDED') {
        try {
          const inputs = fields.input(nodeKey) ?? [];
          outputRefs = nodeType === 'END' ? endOutput(config, inputRefs, inputs) : inputRefs;
          if (nodeType === 'CONDITION' || nodeType === 'LOOP') {
            selectedPorts = conditionPorts(definition, inputRefs, inputs, template);
            if (nodeType === 'LOOP' && selectedPorts.includes('body')) {
              requireSample(
                nodeRuns.filter((item) => item.nodeKey === nodeKey).length < Number(config.maxIterations),
                '循环已达到最大次数'
              );
            }
          } else if (nodeType === 'FORK') selectedPorts = outgoing.map((edge) => edge.sourcePort);
          else if (outgoing.length)
            selectedPorts = [
              outgoing.find((edge) => edge.sourcePort === 'success')?.sourcePort ?? outgoing[0].sourcePort
            ];
          const next = destinations(nodeKey, selectedPorts, outputRefs);
          requireSample(nodeType === 'END' || next.length > 0, '未找到对应的输出连线');
          requireSample(
            !next.length || nodeRuns.length + queue.length + next.length < 100,
            '本地运行已达到节点执行上限'
          );
          queue.push(...next);
        } catch (failure) {
          if (!(failure instanceof MockFailure)) throw failure;
          status = 'FAILED';
          error = {
            message: failure.message,
            code: failure.code ?? 'WORKFLOW_NODE_EXECUTION_FAILED'
          };
          outputRefs = {};
          selectedPorts = [];
        }
      }
      const base = {
        runId,
        nodeRunId,
        nodeKey,
        nodeType,
        status,
        versionNo: 1,
        startedAt: at,
        createdAt: at,
        updatedAt: at,
        completedAt: status === 'SUCCEEDED' || status === 'FAILED' ? at : undefined,
        error
      };
      nodeRuns.push({
        ...base,
        iterationNo: 0,
        iterationPath: '/',
        inputRefs,
        outputRefs,
        selectedPorts
      });
      attempts.push({
        ...base,
        status: status === 'FAILED' ? 'TERMINAL_FAILED' : status,
        attemptId,
        attemptNo: 1,
        executorType: nodeType,
        inputDigest: 'input-' + attemptId,
        idempotencyKey: 'run-' + nodeRunId,
        deliveryKey: 'delivery-' + attemptId,
        receipt: {},
        result: outputRefs,
        usage: {}
      });
      event(
        'NODE_' + status,
        {
          nodeKey,
          nodeRunId,
          selectedPorts,
          ...(status === 'FAILED' ? { error } : {})
        },
        at
      );
      if (nodeType === 'APPROVAL') {
        approvalTasks.push({
          runId,
          nodeRunId,
          attemptId,
          taskId: attemptId + '1',
          status: 'ACTIVE',
          policyMode: 'FIRST_DECISION',
          requiredApprovals: 1,
          allowedActions: ['approved', 'rejected'],
          candidateKeys: ['SYS_USER:1001'],
          policy: definition.config.policy ?? {},
          assigneePolicy: definition.config.assigneePolicy ?? {},
          decisionSchema: {},
          deadlineAt: new Date(Date.parse(at) + 86400000).toISOString(),
          createdAt: at,
          updatedAt: at,
          versionNo: 1
        });
      }
    }
    if (!queue.length && nodeRuns.every((node) => node.status === 'SUCCEEDED')) finish(at);
  }
  function complete(row: Fields, data: Fields, port: string, at = now()) {
    const next = destinations(row.nodeKey, [port], data);
    const task = approvalTasks.find((item) => item.nodeRunId === row.nodeRunId);
    if (task) {
      Object.assign(task, { status: 'COMPLETED', completedAt: at, updatedAt: at, allowedActions: [], versionNo: 2 });
      approvalDecisions.push({
        decisionId: task.taskId + '1',
        runId,
        approvalTaskId: task.taskId,
        nodeRunId: row.nodeRunId,
        attemptId: task.attemptId,
        deciderType: 'SYS_USER',
        deciderId: '1001',
        decision: port,
        outputRefs: data,
        selectedPorts: [port],
        decidedAt: at,
        createdAt: at
      });
    }
    const ended = { status: 'SUCCEEDED', updatedAt: at, completedAt: at, versionNo: Number(row.versionNo) + 1 };
    Object.assign(row, ended, { outputRefs: data, selectedPorts: [port] });
    Object.assign(
      record(attempts, (item) => item.nodeRunId === row.nodeRunId),
      ended,
      { result: data }
    );
    event('NODE_SUCCEEDED', { nodeKey: row.nodeKey, selectedPorts: [port] }, at);
    step(next, at);
    return run;
  }
  event('RUN_STARTED', { input }, createdAt);
  const start = record(template.nodes, (node) => node.nodeType === 'START');
  step([{ nodeKey: start.nodeKey, inputRefs: input }], createdAt);
  function handle({ path, params, body }: DemoRequest) {
    const [, , , , section, resource, id] = path.split('/');
    if (!section) return run;
    if (section === 'template') return template;
    if (section === 'runtime') {
      if (resource === 'nodes') {
        const forNode = (row: Fields) => row.nodeRunId === id;
        return {
          ...facts,
          nodeRun: record(nodeRuns, forNode),
          attempts: attempts.filter(forNode),
          approvalTasks: approvalTasks.filter(forNode),
          approvalDecisions: approvalDecisions.filter(forNode),
          attemptsTruncated: false,
          tokensTruncated: false,
          approvalDecisionsTruncated: false
        };
      }
      if (resource === 'events') {
        const after = Number(params.get('afterSequence') ?? 0);
        const page = events.slice(after, after + Number(params.get('limit') ?? 50));
        return {
          events: page,
          nextSequence: String(after + page.length),
          hasMore: after + page.length < events.length
        };
      }
      return {
        ...facts,
        summary: {
          nodeRunStatusCounts: counts(nodeRuns),
          attemptStatusCounts: counts(attempts),
          tokenStatusCounts: {},
          signalSubscriptionStatusCounts: {},
          hasReadyNode: false,
          hasRunningNode: false,
          hasWaitingNode: nodeRuns.some((row) => String(row.status).startsWith('WAITING')),
          hasRetryScheduledNode: false
        }
      };
    }
    if (section === 'attempts') return resource ? record(attempts, (row) => row.attemptId === resource) : attempts;
    if (section === 'dispatch') {
      if (run.status !== 'ACTIVE') throw new MockFailure('运行已结束');
      event('RUN_DISPATCHED', {});
      return run;
    }
    if (section !== 'nodes') return;
    if (!resource) return nodeRuns;
    const row = record(nodeRuns, (item) => item.nodeRunId === resource);
    const node = record(template.nodes, (item) => item.nodeKey === row.nodeKey);
    const writable = run.status === 'ACTIVE' && row.status === 'WAITING_SIGNAL';
    if (id === 'approval') {
      if (row.status !== 'WAITING_APPROVAL') throw new MockFailure('审批已处理');
      return complete(row, body.outputRefs as Fields, (body.selectedPorts as string[])[0]);
    }
    if (id === 'draft' || id === 'submit') {
      if (!writable || body.expectedVersionNo !== row.versionNo) throw new MockFailure('表单已更新', 409);
      row.draftPayload = body.data;
      if (id === 'submit') return complete(row, body.data as Fields, (body.selectedPorts as string[])[0] ?? 'success');
      row.versionNo = Number(row.versionNo) + 1;
      row.draftClientRevision = body.clientRevision;
      event('FORM_DRAFT_SAVED', { nodeKey: row.nodeKey });
    } else if (id !== 'form') return;
    return {
      ...row,
      viewCode: node.viewCode,
      nodeName: node.nodeName,
      formConfig: node.config.form ?? {},
      actionSchema: node.actionSchema,
      draftPayload: row.draftPayload ?? {},
      allowedActions: writable ? ['VIEW', 'SAVE_DRAFT', 'SUBMIT'] : ['VIEW'],
      allowedPorts: ['success']
    };
  }
  return { run, templateId: template.id, handle, complete, nodeRuns };
}
export function createWorkflowRuns(tenantId: string, templates: Template[]) {
  const tenant = demoTenants.find((row) => row.tenantId === tenantId);
  const receipts = new Map<string, Fields>();
  const runs = Array.from({ length: 26 }, (_, i) => {
    const at = new Date(Date.now() - i * 3600000).toISOString();
    const state = execution(
      tenantId,
      String(i + 1),
      structuredClone(templates[i % 5 === 4 ? 2 : 0]),
      { title: '申请 ' + (i + 1) },
      at
    );
    if (i % 3) state.complete(state.nodeRuns[1], { reason: '资料已核对', verified: true }, 'success', at);
    if (i % 3 === 2) state.complete(state.nodeRuns[2], { opinion: '同意' }, 'approved', at);
    return state;
  });
  async function manual({ params, body, path }: DemoRequest) {
    const [, , , , action, id] = path.split('/');
    if (action === 'receipts') {
      const receipt = receipts.get(decodeURIComponent(id));
      if (!receipt) throw new MockFailure('未找到启动记录', 404);
      return receipt;
    }
    const flowCode = params.get('flowCode') ?? body.flowCode;
    const template = record(templates, (item) => item.flowCode === flowCode && item.status === 'PUBLISHED');
    const { version, metadataScope, flowName } = template;
    const confirmationDigest = await contentDigest(template);
    if (action === 'preview') {
      const fields = startFields(template);
      return {
        ...tenant,
        appId: '10',
        appName: '管理后台',
        flowCode,
        flowName,
        metadataScope,
        version,
        confirmationDigest,
        inputMode: fields.length ? 'DECLARED' : 'EMPTY',
        fields,
        effects: template.nodes
          .map((node) => node.nodeType)
          .filter((type) => ['AGENT', 'TOOL', 'SANDBOX', 'HTTP', 'SUB_WORKFLOW', 'FORM', 'APPROVAL'].includes(type))
      };
    }
    const requestId = String(body.requestId);
    if (receipts.has(requestId)) return receipts.get(requestId);
    if (version !== body.version || body.confirmationDigest !== confirmationDigest)
      throw new MockFailure('工作流版本已变更', 409);
    const startedAt = now(),
      runId = String(1 + runs.length);
    runs.unshift(execution(tenantId, runId, structuredClone(template), body.input as Fields, startedAt));
    const receipt = { requestId, runId, flowCode, version, startedAt };
    receipts.set(requestId, receipt);
    return receipt;
  }
  function handle(request: DemoRequest) {
    const { path, params } = request;
    const id = path.split('/')[3];
    if (!id)
      return pageOf(
        runs
          .map((row) => row.run)
          .filter((row) => matchesFields(params, row, ['flowCode', 'status']) && withinRange(params, row.createdAt)),
        params
      );
    if (id === 'manual') return manual(request);
    return record(runs, (row) => row.run.runId === id).handle(request);
  }
  return {
    handle,
    hasActive: (templateId: string) => runs.some((row) => row.templateId === templateId && row.run.status === 'ACTIVE')
  };
}
