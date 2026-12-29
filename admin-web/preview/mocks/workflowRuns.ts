import { matchesFields, pageOf, record, withinRange, MockFailure, type DemoRequest, type Fields } from './runtime';
import type {
  WorkflowApprovalDecision,
  WorkflowApprovalTask,
  WorkflowGraphEdge,
  WorkflowSignalSubscription
} from '../../../packages/platform-console/src/entities/workflow/types';
import { recordValue } from '../../../packages/platform-console/src/features/workflow-designer/inspectors/WorkflowInspectorFields';
import { createManualStart } from './workflowManualStart';
import { approvalTask, recordDecision, waitState, waitSummary } from './workflowWait';
import type { Template } from './workflowFixtures';
import { workflowFields, endOutput, mapInput, requireSample } from './workflowData';
import { branchHistory, nextIteration } from './workflowBranches';
import { conditionPorts } from './workflowCondition';
import type { WorkflowRuntimeContext } from './workflowApplication';

const now = () => new Date().toISOString();

function counts(rows: Fields[]) {
  const result: Record<string, string> = {};
  for (const row of rows) {
    const key = String(row.status);
    result[key] = String(Number(result[key] ?? 0) + 1);
  }
  return result;
}

function execution(
  sourceAppId: string,
  tenantId: string,
  runId: string,
  template: Template,
  input: Fields,
  createdAt: string
) {
  const run = {
    tenantId,
    runId,
    sourceAppId,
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
    approvalTasks: WorkflowApprovalTask[] = [],
    approvalDecisions: WorkflowApprovalDecision[] = [],
    signalSubscriptions: WorkflowSignalSubscription[] = [];
  const { edges } = template.graphDefinition;
  const branches = branchHistory(runId, edges, event);
  const facts = {
    run,
    nodeRuns,
    attempts,
    approvalTasks,
    approvalDecisions,
    events,
    nodeRunsTruncated: false,
    tokens: [],
    signalSubscriptions,
    joinSnapshots: branches.joinSnapshots,
    branchSnapshots: branches.branchSnapshots
  };
  function summaryFacts() {
    // selectSummary places unfinished nodes first, then the newest creation time and ID.
    const latest = nodeRuns
      .slice()
      .reverse()
      .sort(
        (a, b) =>
          Number(Boolean(a.completedAt)) - Number(Boolean(b.completedAt)) ||
          Date.parse(String(b.createdAt)) - Date.parse(String(a.createdAt))
      )
      .slice(0, 200);
    const included = new Set(latest.map((node) => node.nodeRunId));
    return {
      run,
      nodeRuns: latest,
      nodeRunsTruncated: nodeRuns.length > latest.length,
      approvalTasks: approvalTasks.filter((task) => included.has(task.nodeRunId)),
      attempts: [],
      tokens: [],
      approvalDecisions: [],
      signalSubscriptions: [],
      events: [],
      joinSnapshots: [],
      branchSnapshots: []
    };
  }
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
  type Entry = { nodeKey: string; inputRefs: Fields; via?: WorkflowGraphEdge; iterationPath: string };
  function destinations(key: unknown, ports: string[], output: Fields, iterationPath: string): Entry[] {
    return edges
      .filter((edge) => edge.sourceNodeKey === key && ports.includes(edge.sourcePort))
      .map((edge) => ({
        nodeKey: edge.targetNodeKey,
        via: edge,
        iterationPath,
        inputRefs: mapInput(edge, output, fields.source(edge) ?? [])
      }));
  }
  function step(queue: Entry[], at = now()) {
    // Only simulate graph transitions locally. No tool, network, or sandbox code is invoked.
    while (queue.length && nodeRuns.length < 100) {
      const entry = queue.shift()!;
      const { nodeKey, via, iterationPath } = entry;
      const definition = record(template.nodes, (row) => row.nodeKey === nodeKey);
      const { nodeType, config } = definition;
      const inputRefs = nodeType === 'JOIN' && via ? branches.arrive(via, config, iterationPath, at) : entry.inputRefs;
      if (!inputRefs) continue;
      const nodeRunId = runId + String(nodeRuns.length + 1).padStart(3, '0');
      const attemptId = nodeRunId + '1';
      const outgoing = edges.filter((edge) => edge.sourceNodeKey === nodeKey);
      const waiting = waitState(definition, at);
      let status = waiting.status;
      const { deadlineAt } = waiting;
      let selectedPorts: string[] = [];
      let outputRefs: Fields = {};
      let error: Fields = {};
      if (status === 'SUCCEEDED') {
        try {
          const inputs = fields.input(nodeKey) ?? [];
          outputRefs = nodeType === 'END' ? endOutput(config, inputRefs, inputs) : inputRefs;
          if (nodeType === 'CONDITION' || nodeType === 'LOOP') {
            selectedPorts = conditionPorts(definition, inputRefs, inputs, template);
          } else if (nodeType === 'FORK') selectedPorts = outgoing.map((edge) => edge.sourcePort);
          else if (outgoing.length)
            selectedPorts = [
              outgoing.find((edge) => edge.sourcePort === 'success')?.sourcePort ?? outgoing[0].sourcePort
            ];
          const nextPath =
            nodeType === 'LOOP' ? nextIteration(iterationPath, nodeKey, selectedPorts[0]) : iterationPath;
          if (nodeType === 'LOOP' && selectedPorts[0] === 'body')
            requireSample(Number(nextPath.split('/').pop()) <= Number(config.maxIterations), '循环已达到最大次数');
          const next = destinations(nodeKey, selectedPorts, outputRefs, nextPath);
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
        deadlineAt,
        versionNo: 1,
        readyAt: at,
        startedAt: status === 'READY' ? undefined : at,
        createdAt: at,
        updatedAt: at,
        completedAt: status === 'SUCCEEDED' || status === 'FAILED' ? at : undefined,
        error
      };
      nodeRuns.push({
        ...base,
        iterationNo: iterationPath === 'root' ? 0 : Number(iterationPath.split('/').pop()),
        iterationPath,
        inputRefs,
        outputRefs,
        selectedPorts
      });
      if (nodeType !== 'FORM')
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
          result: status === 'WAITING_TIMER' ? { resumeAt: deadlineAt } : outputRefs,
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
      if ((nodeType === 'FORK' || nodeType === 'CONDITION') && selectedPorts.length)
        branches.freeze(nodeKey, nodeRunId, iterationPath, selectedPorts, at);
      if (nodeType === 'APPROVAL' && deadlineAt) {
        approvalTasks.push(approvalTask(config, runId, nodeRunId, attemptId, at, deadlineAt));
      }
      if (nodeType === 'WAIT' && status === 'WAITING_SIGNAL') {
        signalSubscriptions.push({
          subscriptionId: attemptId + '2',
          runId,
          nodeRunId,
          signalType: String(recordValue(config.wait).signalType),
          correlationKey: 'signal-' + nodeRunId,
          successPort: 'success',
          status: 'WAITING',
          createdAt: at,
          updatedAt: at,
          versionNo: 1
        });
      }
    }
    if (!queue.length && branches.allJoined() && nodeRuns.every((node) => node.status === 'SUCCEEDED')) finish(at);
  }
  function settle(
    row: Fields,
    data: Fields,
    port: string | undefined,
    at: string,
    timeoutCode?: 'APPROVAL_TIMEOUT' | 'WAIT_TIMEOUT'
  ) {
    const selectedPorts = port ? [port] : [];
    const next = destinations(row.nodeKey, selectedPorts, data, String(row.iterationPath));
    const status = port ? 'SUCCEEDED' : 'FAILED';
    const error = port
      ? {}
      : {
          errorCode: timeoutCode,
          safeSummary: timeoutCode === 'APPROVAL_TIMEOUT' ? 'Approval task timed out' : 'Workflow signal wait expired',
          ...data
        };
    const ended = { status, updatedAt: at, completedAt: at, versionNo: Number(row.versionNo) + 1, error };
    Object.assign(row, ended, { outputRefs: port ? data : {}, selectedPorts });
    if (row.nodeType === 'FORM')
      Object.assign(row, { draftPayload: {}, draftClientRevision: undefined, startedAt: at });
    else
      Object.assign(
        record(attempts, (item) => item.nodeRunId === row.nodeRunId),
        ended,
        {
          status: timeoutCode === 'APPROVAL_TIMEOUT' ? 'TIMED_OUT' : port ? 'SUCCEEDED' : 'TERMINAL_FAILED',
          result: data
        }
      );
    event(
      'NODE_' + status,
      { nodeKey: row.nodeKey, nodeRunId: row.nodeRunId, selectedPorts, ...(port ? {} : { error }) },
      at
    );
    if (port) step(next, at);
    return run;
  }
  function complete(row: Fields, data: Fields, port: string, at = now()) {
    const task = approvalTasks.find((item) => item.nodeRunId === row.nodeRunId);
    if (!task) return settle(row, data, port, at);
    const result = recordDecision(task, approvalDecisions, data, port, at);
    event(
      result ? 'APPROVAL_DECIDED' : 'APPROVAL_DECISION_RECORDED',
      {
        nodeKey: row.nodeKey,
        nodeRunId: row.nodeRunId,
        approvalTaskId: task.taskId,
        requiredApprovals: task.requiredApprovals
      },
      at
    );
    return result ? settle(row, result, result.decision, at) : run;
  }
  // The mock has no worker. Advance expired waits on the next read or user action.
  function refresh() {
    if (run.status !== 'ACTIVE') return;
    const at = now();
    for (const row of [...nodeRuns]) {
      if (typeof row.deadlineAt !== 'string' || row.completedAt || Date.parse(row.deadlineAt) > Date.parse(at))
        continue;
      const { nodeRunId } = row;
      const { config } = record(template.nodes, (node) => node.nodeKey === row.nodeKey);
      if (row.status === 'WAITING_TIMER') {
        event('WAIT_RESUMED', { nodeRunId }, at);
        settle(row, row.inputRefs as Fields, 'success', at);
      } else if (row.status === 'WAITING_SIGNAL') {
        const subscription = record(signalSubscriptions, (item) => item.nodeRunId === nodeRunId);
        Object.assign(subscription, {
          status: 'TIMED_OUT',
          consumedAt: at,
          updatedAt: at,
          versionNo: subscription.versionNo + 1
        });
        event('WAIT_TIMED_OUT', { nodeRunId }, at);
        const { timeoutPort } = recordValue(config.wait);
        const port = typeof timeoutPort === 'string' ? timeoutPort : undefined;
        settle(row, port ? { outcome: 'TIMED_OUT' } : {}, port, at, 'WAIT_TIMEOUT');
      } else if (row.status === 'WAITING_APPROVAL') {
        const task = record(approvalTasks, (item) => item.nodeRunId === nodeRunId);
        Object.assign(task, {
          status: 'TIMED_OUT',
          allowedActions: [],
          updatedAt: at,
          completedAt: at,
          versionNo: task.versionNo + 1
        });
        event('APPROVAL_TIMED_OUT', { nodeRunId, approvalTaskId: task.taskId }, at);
        const port = typeof config.timeoutPort === 'string' ? config.timeoutPort : undefined;
        settle(row, { approvalTaskStatus: 'TIMED_OUT', approvalTaskId: task.taskId }, port, at, 'APPROVAL_TIMEOUT');
      }
    }
  }
  event('RUN_STARTED', { input }, createdAt);
  const start = record(template.nodes, (node) => node.nodeType === 'START');
  step([{ nodeKey: start.nodeKey, inputRefs: input, iterationPath: 'root' }], createdAt);
  function handle({ path, params, body }: DemoRequest) {
    refresh();
    const [, , , , section, resource, id] = path.split('/');
    if (!section) return run;
    if (section === 'template') return template;
    if (section === 'runtime') {
      if (resource === 'nodes') {
        const forNode = (row: Fields) => row.nodeRunId === id;
        const nodeRun = record(nodeRuns, forNode);
        const history = attempts.filter(forNode);
        const decisions = approvalDecisions.filter(forNode);
        return {
          nodeRun,
          attempts: history.slice(-100),
          tokens: [],
          approvalTasks: approvalTasks.filter(forNode),
          approvalDecisions: decisions.slice(-100),
          attemptsTruncated: history.length > 100,
          tokensTruncated: false,
          approvalDecisionsTruncated: decisions.length > 100,
          branchSnapshots: branches.branchSnapshots.filter((row) => row.sourceNodeRunId === id),
          joinSnapshots: branches.joinSnapshots.filter(
            (row) =>
              row.joinNodeKey === nodeRun.nodeKey &&
              row.joinActivationKey === nodeRun.nodeKey + ':' + nodeRun.iterationPath
          )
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
        ...(resource === 'summary' ? summaryFacts() : facts),
        summary: {
          ...waitSummary(run.status, nodeRuns),
          nodeRunStatusCounts: counts(nodeRuns),
          attemptStatusCounts: counts(attempts),
          tokenStatusCounts: {},
          signalSubscriptionStatusCounts: counts(signalSubscriptions),
          hasReadyNode: nodeRuns.some((row) => row.status === 'READY'),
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
    if (id === 'approval') {
      if (row.status !== 'WAITING_APPROVAL') throw new MockFailure('审批已处理');
      return complete(row, body.outputRefs as Fields, (body.selectedPorts as string[])[0]);
    }
    if (node.nodeType !== 'FORM') throw new MockFailure('该节点不是表单', 404);
    const writable = run.status === 'ACTIVE' && row.status === 'READY';
    const { actions } = node.actionSchema;
    const configured = Array.isArray(actions)
      ? actions.map((action) => String(action).trim().toUpperCase().replace(/-/g, '_'))
      : [];
    const allowedActions = [
      'VIEW',
      ...['SAVE_DRAFT', 'SUBMIT'].filter((action) => writable && configured.includes(action))
    ];
    const allowedPorts = [
      ...new Set(edges.filter((edge) => edge.sourceNodeKey === row.nodeKey).map((edge) => edge.sourcePort))
    ];
    if (id === 'draft' || id === 'submit') {
      if (!writable || body.expectedVersionNo !== row.versionNo) throw new MockFailure('表单已更新', 409);
      if (!allowedActions.includes(id === 'draft' ? 'SAVE_DRAFT' : 'SUBMIT'))
        throw new MockFailure('此表单不允许该操作', 403);
      if (id === 'submit') {
        const port = (body.selectedPorts as string[])[0];
        if (!allowedPorts.includes(port)) throw new MockFailure('请选择有效的提交后流向');
        return complete(row, body.data as Fields, port);
      }
      row.draftPayload = body.data;
      row.versionNo = Number(row.versionNo) + 1;
      row.draftClientRevision = body.clientRevision;
      row.updatedAt = now();
      event('FORM_DRAFT_SAVED', { nodeKey: row.nodeKey, nodeRunId: row.nodeRunId });
    } else if (id !== 'form') return;
    return {
      ...row,
      viewCode: node.viewCode,
      nodeName: node.nodeName,
      formConfig: node.config.form ?? {},
      actionSchema: { ...node.actionSchema, allowedActions, allowedPorts },
      draftPayload: row.draftPayload ?? {},
      allowedActions,
      allowedPorts
    };
  }
  return { run, templateId: template.id, handle, complete, nodeRuns, refresh };
}
export function createWorkflowRuns(context: WorkflowRuntimeContext, samples: { review: Template; team: Template }) {
  const { appId } = context.app;
  const { tenantId } = context.tenant();
  const runs = Array.from({ length: 26 }, (_, i) => {
    const at = new Date(Date.now() - i * 3600000).toISOString();
    const state = execution(
      appId,
      tenantId,
      String(i + 1),
      structuredClone(i % 5 === 4 ? samples.team : samples.review),
      { title: '申请 ' + (i + 1) },
      at
    );
    if (i % 3) state.complete(state.nodeRuns[1], { reason: '资料已核对', verified: true }, 'success', at);
    if (i % 3 === 2) state.complete(state.nodeRuns[2], { opinion: '同意' }, 'approved', at);
    return state;
  });
  const manual = createManualStart(context, (template, input) => {
    const startedAt = now();
    const runId = String(1 + runs.length);
    runs.unshift(execution(appId, tenantId, runId, structuredClone(template), input, startedAt));
    return { runId, startedAt };
  });
  function handle(request: DemoRequest) {
    const { path, params } = request;
    const id = path.split('/')[3];
    if (!id) {
      runs.forEach((row) => row.refresh());
      return pageOf(
        runs
          .map((row) => row.run)
          .filter((row) => matchesFields(params, row, ['flowCode', 'status']) && withinRange(params, row.createdAt)),
        params
      );
    }
    if (id === 'manual') return manual(request);
    return record(runs, (row) => row.run.runId === id).handle(request);
  }
  return {
    handle,
    hasActive(templateId: string) {
      return runs.some((row) => {
        if (row.templateId !== templateId) return false;
        row.refresh();
        return row.run.status === 'ACTIVE';
      });
    }
  };
}
