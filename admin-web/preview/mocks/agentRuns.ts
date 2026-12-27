import { skillBindingsAvailable } from './agentDependencies';
import { agentContentText } from '../../../packages/platform-console/src/features/agent-console/agentMessageText';
import { pendingApproval } from './agentApproval';
import { cursorPage, now, type AgentCatalog } from './agentCatalog';
import { agentRunEvents, threadEvents } from './agentEvents';
import type { createAgentPolicies } from './agentPolicies';
import type { createAgentStudio } from './agentStudio';
import type { createAi } from './ai';
import type { createOperationsDemo } from './operations';
import {
  contentDigest,
  MockFailure,
  nextRevision,
  record,
  withinRange,
  type DemoRequest,
  type Fields
} from './runtime';

type Entry = { summary: Fields; content: unknown };
type Conversation = {
  thread: Fields;
  purpose: string;
  messages: Entry[];
  events: ReturnType<typeof threadEvents>;
  jobs: Run[];
};
type Approval = ReturnType<typeof pendingApproval>;
type Job = ReturnType<ReturnType<typeof createOperationsDemo>['enqueue']>;
type Run = {
  run: Fields;
  steps: Fields[];
  toolCalls: Fields[];
  room: Conversation;
  events: ReturnType<typeof agentRunEvents>;
  input: Entry;
  approval?: Approval;
  result?: Fields;
  timer?: number;
  job?: Job;
};
const active = (r: Run) => ['QUEUED', 'RUNNING', 'WAITING_APPROVAL', 'CANCEL_REQUESTED'].includes(String(r.run.status));

function recent(items: Fields[], params: URLSearchParams, field: string) {
  const kind = field === 'runId' ? 'RunId' : 'ThreadId';
  const before = params.get('before' + kind);
  const list = items.filter((x) => !before || BigInt(String(x[field])) < BigInt(before));
  const rows = list.slice(0, Number(params.get('limit') || 50));
  return {
    items: rows,
    [field === 'runId' ? 'nextRunId' : 'nextBeforeThreadId']: list.length > rows.length ? rows.at(-1)?.[field] : null
  };
}

export function createAgentRuns(
  catalog: AgentCatalog,
  studio: ReturnType<typeof createAgentStudio>,
  ai: ReturnType<typeof createAi>,
  policies: ReturnType<typeof createAgentPolicies>,
  operations: ReturnType<typeof createOperationsDemo>
) {
  const { next } = catalog;
  const rooms: Conversation[] = [],
    runs: Run[] = [],
    replays: Fields[] = [];
  const receipts = new Map<string, Fields>();
  const findRoom = (threadId: unknown) => record(rooms, (c) => c.thread.threadId === threadId);
  function open(definitionId: string, releaseId: string, purpose = 'PRODUCTION', createdAt = now()) {
    const threadId = next();
    const thread: Fields = {
      threadId,
      agentDefinitionId: definitionId,
      agentReleaseId: releaseId,
      creatorPrincipalType: 'SYS_USER',
      creatorPrincipalId: '1001',
      authenticationMethod: 'BEARER',
      lastMessageSequence: '0',
      createdAt,
      versionNo: '0',
      idempotentReplay: false
    };
    const jobs: Run[] = [];
    const events = threadEvents(threadId, () => ({
      executionPurpose: purpose,
      lastMessageSequence: thread.lastMessageSequence,
      latestRun: jobs.at(-1)?.run,
      continuationBlockCode: thread.continuationBlockCode
    }));
    const room: Conversation = { thread, purpose, jobs, events, messages: [] };
    rooms.unshift(room);
    return room;
  }
  function append(room: Conversation, role: string, content: unknown, runId: string, createdAt: string) {
    const messageSequence = String(room.messages.length + 1);
    const agent = catalog.get(String(room.thread.agentDefinitionId));
    const policy = catalog.fixed(agent, room.thread.agentReleaseId).content as Fields;
    const summary = {
      messageId: next(),
      threadId: room.thread.threadId,
      runId,
      messageSequence,
      role,
      dataClassification: role === 'USER' ? policy.inputMessageClassification : policy.outputMessageClassification,
      safeSummary: role === 'USER' ? '用户输入' : '助手回答',
      contentAvailable: true,
      createdAt,
      createdByType: role === 'USER' ? 'SYS_USER' : 'SYSTEM',
      createdById: role === 'USER' ? '1001' : null
    };
    const item = { summary, content };
    room.messages.push(item);
    Object.assign(room.thread, { lastMessageSequence: messageSequence, versionNo: messageSequence });
    return item;
  }
  function start(room: Conversation, content: unknown, status = 'RUNNING', createdAt = now(), metadata?: Fields) {
    const { thread } = room;
    const runId = next();
    const input = append(room, 'USER', content, runId, createdAt);
    const approval =
      status === 'WAITING_APPROVAL'
        ? pendingApproval(next(), runId, 'task.create', { title: '确认资料清单', assignee: '周宁' })
        : undefined;
    const stepId = approval?.detail.approval.stepId ?? next();
    const job = metadata
      ? operations.enqueue('agent_run', 'AGENT_RUN', runId, {}, 'RUNNING', { runId, metadata })
      : undefined;
    if (job) Object.assign(job, { triggerMode: 'THREAD', idempotencyKey: 'agent-run:' + runId });
    const run: Fields = {
      runId,
      threadId: thread.threadId,
      agentReleaseId: thread.agentReleaseId,
      inputMessageId: input.summary.messageId,
      status,
      asyncJobId: job?.jobId,
      currentStepId: stepId,
      approvalNeeded: !!approval,
      approvalIds: approval ? [approval.detail.approval.approvalId] : [],
      phase: approval ? 'TOOL' : 'MODEL',
      traceId: 'trace-' + runId,
      createdAt,
      startedAt: createdAt,
      versionNo: '1'
    };
    const steps: Fields[] = [
      {
        runId,
        stepId,
        stepNo: '1',
        type: run.phase,
        status: approval ? 'WAITING' : 'RUNNING',
        createdAt,
        startedAt: createdAt,
        versionNo: '1'
      }
    ];
    const toolCalls: Fields[] = approval
      ? [
          {
            runId,
            stepId,
            toolCallId: approval.detail.approval.toolCallId,
            capabilityVersionId: '9103',
            capabilityCode: 'task.create',
            capabilityVersion: 1,
            riskLevel: 'BUSINESS_MUTATION',
            minimumApprovalMode: 'SINGLE',
            status: 'WAITING_APPROVAL',
            approvalId: approval.detail.approval.approvalId,
            createdAt,
            versionNo: '1'
          }
        ]
      : [];
    const events = agentRunEvents(run, next);
    const entry: Run = { run, steps, toolCalls, events, input, approval, room, job };
    room.jobs.push(entry);
    runs.unshift(entry);
    thread.latestRunId = runId;
    events.add('RUN_CREATED', { status: 'QUEUED' });
    if (status !== 'QUEUED') events.add('RUN_STARTED', { status });
    if (approval) events.add('APPROVAL_REQUESTED', { approvalId: approval.detail.approval.approvalId });
    room.events.refresh();
    return entry;
  }

  function finish(entry: Run, status: string, text?: string, errorCode?: string, at = now()) {
    window.clearTimeout(entry.timer);
    const { room, run, job, approval, events, steps, toolCalls } = entry;
    const runId = String(run.runId),
      definitionId = String(room.thread.agentDefinitionId);
    if (approval) {
      const decision = approval.detail.approval;
      if (decision.status === 'PENDING') Object.assign(decision, { status: 'CANCELLED', terminalAt: at });
      Object.assign(toolCalls[0], {
        terminalAt: at,
        status: decision.status === 'REJECTED' ? 'REJECTED' : status,
        versionNo: '2'
      });
      if (status === 'SUCCEEDED')
        policies.log(definitionId, runId, 1, 'TOOL_CALL', { code: 'task.create', version: 1 });
    }
    if (status === 'SUCCEEDED') {
      const answer = append(room, 'ASSISTANT', { text }, runId, at);
      const modelObservationId = next();
      const finalMessageId = answer.summary.messageId;
      entry.result = {
        resultId: next(),
        runId,
        modelObservationId,
        finalMessageId,
        stateRevision: '1',
        acceptedAt: at
      };
      run.finalMessageId = finalMessageId;
      if (job || approval) {
        const fixed = catalog.get(definitionId).contents.get(String(run.agentReleaseId));
        const model = ai.profiles().find((m) => m.code === fixed?.modelProfileCode);
        const invocationId = ai.trace(
          runId,
          { input: entry.input.content },
          answer.content,
          undefined,
          model?.modelName
        );
        events.add('MODEL_TURN_ACCEPTED', { invocationId, modelObservationId });
      }
      policies.log(definitionId, runId, 1);
      policies.log(definitionId, runId, 128, 'INPUT_TOKEN');
      policies.log(definitionId, runId, 58, 'OUTPUT_TOKEN');
    }
    Object.assign(steps[0], { status, terminalAt: at, safeErrorCode: errorCode, versionNo: '2' });
    Object.assign(run, { status, approvalNeeded: false, terminalAt: at, safeErrorCode: errorCode, versionNo: '2' });
    events.add('RUN_' + status, { status, safeErrorCode: errorCode });
    if (job)
      Object.assign(job, {
        status,
        finishedAt: at,
        updatedAt: at,
        progressPercent: 100,
        versionNo: nextRevision(job.versionNo),
        lastError: errorCode,
        resultPayload: {
          runId,
          runStatus: status,
          safeCode: errorCode,
          ...(status === 'SUCCEEDED'
            ? { finalMessageId: run.finalMessageId, eventSequence: run.lastEventSequence }
            : {})
        },
        steps: job.steps.map((step, i) =>
          i ? { ...step, status: status === 'SUCCEEDED' ? 'SUCCEEDED' : 'FAILED' } : step
        )
      });
    room.events.refresh();
  }
  function execute(room: Conversation, content: unknown, created: boolean, metadata: Fields) {
    const { thread } = room;
    if (room.jobs.some(active)) throw new MockFailure('当前会话仍有运行中的任务', 409, 'AGENT_THREAD_BUSY');
    const agent = catalog.get(String(thread.agentDefinitionId));
    const release = catalog.fixed(agent, thread.agentReleaseId);
    if (
      agent.definition.status !== 'ACTIVE' ||
      (release.status !== 'ACTIVE' && !(room.purpose === 'PREVIEW' && release.status === 'STAGED'))
    )
      throw new MockFailure('Agent 或版本已不可用', 409);
    const entry = start(room, content, 'RUNNING', now(), metadata);
    const { run, input } = entry;
    const { runId, threadId, inputMessageId, asyncJobId, status } = run;
    entry.timer = window.setTimeout(() => {
      if (entry.job?.status === 'CANCELLED' || entry.job?.cancellationRequestedAt) return finish(entry, 'CANCELLED');
      // The worker enforces the current execution policy before the first model call.
      if (!policies.enabled(String(thread.agentReleaseId)))
        return finish(entry, 'FAILED', undefined, 'AGENT_EXECUTION_DISABLED');
      if (!skillBindingsAvailable(catalog, agent.definition.metadataScope, release.skillBindings))
        return finish(entry, 'FAILED', undefined, 'AGENT_NATIVE_EXECUTION_FAILED');
      const subject = agentContentText(content).slice(0, 80);
      const text =
        agent.definition.code === 'task-assistant'
          ? '已整理待办。请确认负责人和截止日期。'
          : '已收到，请提供需要核对的文件及版本。我会按资料清单逐项说明检查结果。';
      finish(entry, 'SUCCEEDED', text + '\n\n本次输入：' + subject);
    }, 2600);
    return {
      threadId,
      inputMessageId,
      runId,
      asyncJobId,
      status,
      messageSequence: input.summary.messageSequence,
      threadCreated: created,
      idempotentReplay: false
    };
  }
  function replay(entry: Run, content: unknown) {
    if (active(entry)) throw new MockFailure('运行结束后可以重放', 409);
    const { thread, purpose } = entry.room;
    const room = open(String(thread.agentDefinitionId), String(thread.agentReleaseId), purpose);
    const submission = execute(room, content ?? entry.input.content, true, {
      source: 'AGENT_DEBUG_REPLAY',
      sourceRunId: entry.run.runId
    });
    const row = {
      replayId: next(),
      sourceRunId: entry.run.runId,
      replayRunId: submission.runId,
      mode: content === undefined ? 'REPLAY' : 'FORK',
      requestedByType: 'SYS_USER',
      requestedById: '1001',
      createdAt: now(),
      submission
    };
    replays.unshift(row);
    return row;
  }

  function approve({ body }: DemoRequest, id: string, op: string) {
    const entry = record(runs, (r) => r.approval?.detail.approval.approvalId === id);
    const approval = entry.approval!;
    if (!op) return approval.detail;
    if (op === 'preview') return { ...approval.preview(), capabilityVersion: '1' };
    if (op === 'approve' || op === 'reject') {
      const result = approval.decide(op === 'approve' ? 'APPROVE' : 'REJECT', body.safeReason);
      if (result.changed) {
        entry.events.add('APPROVAL_DECIDED', { status: result.detail.approval.status });
        if (op === 'approve') finish(entry, 'SUCCEEDED', '审批已通过，已登记复核待办。');
        else finish(entry, 'FAILED', undefined, 'APPROVAL_REJECTED');
      }
      return result;
    }
  }
  function snapshot(room: Conversation, params: URLSearchParams, conversation: boolean) {
    const before = params.get('beforeSequence');
    const entries = room.messages.filter((m) => !before || Number(m.summary.messageSequence) < Number(before));
    const items = entries.slice(-Number(params.get('limit') ?? 20));
    const nextBeforeSequenceExclusive = items.length < entries.length ? items[0].summary.messageSequence : null;
    if (!conversation) return { items: items.map((item) => item.summary).reverse(), nextBeforeSequenceExclusive };
    const ids = new Set(items.map((item) => item.summary.runId));
    return {
      head: room.events.head(),
      messages: items,
      runs: room.jobs.filter((r) => ids.has(r.run.runId)).map((r) => r.run),
      nextBeforeSequenceExclusive,
      assistantContentUnavailable: false
    };
  }

  function remember(key: string, result: Fields) {
    receipts.set(key, result);
    return result;
  }
  async function preview(id: string, body: Fields, key: string) {
    const agent = catalog.get(id);
    const release = await studio.materialize(agent, body.expectedDraftVersionNo);
    const room = body.threadId ? findRoom(body.threadId) : open(id, String(release.releaseId), 'PREVIEW');
    if (
      room.thread.agentDefinitionId !== id ||
      room.purpose !== 'PREVIEW' ||
      room.thread.agentReleaseId !== release.releaseId
    )
      throw new MockFailure('预览已切换到新草稿，请重新开始会话', 409);
    return remember(
      key,
      execute(room, body.content, !body.threadId, {
        source: 'AGENT_STUDIO_PREVIEW',
        draftVersion: body.expectedDraftVersionNo
      })
    );
  }

  function handle(request: DemoRequest) {
    const { path, method, params, body } = request;
    const [, resource, id, action, key, operation] = path.split('/');
    if (!['agent-runs', 'agent-threads', 'agent-approvals', 'agent-definitions'].includes(resource)) return;
    const receiptKey = path.replace(/\/receipt$/, '') + ':' + (params.get('idempotencyKey') ?? body.idempotencyKey);
    if (path.endsWith('/receipt')) return receipts.get(receiptKey) ?? null;
    if (method === 'POST' && body.idempotencyKey && receipts.has(receiptKey))
      return { ...receipts.get(receiptKey), idempotentReplay: true };
    if (resource === 'agent-definitions') {
      if (action === 'studio' && key === 'draft' && operation === 'preview-runs') return preview(id, body, receiptKey);
      return;
    }
    if (resource === 'agent-approvals') {
      if (id) return approve(request, id, action);
      return cursorPage(
        runs.flatMap((r) => (r.approval ? [r.approval.detail.approval] : [])),
        params,
        'approvalId'
      );
    }
    if (resource === 'agent-threads') {
      if (!id) {
        if (method === 'GET')
          return recent(
            rooms.filter((r) => r.purpose === 'PRODUCTION').map((r) => r.thread),
            params,
            'threadId'
          );
        const route = record(
          catalog.routes(),
          (r) => r.definitionId === body.definitionId && r.alias === body.aliasCode
        );
        return remember(receiptKey, open(route.definitionId, route.releaseId).thread);
      }
      const room = findRoom(id);
      if (!action) return room.thread;
      if (action === 'runs')
        return remember(receiptKey, execute(room, body.content, false, { source: 'AGENT_RUNTIME_API' }));
      if (action === 'conversation')
        return key === 'stream' ? room.events.stream(request) : snapshot(room, params, true);
      if (action === 'messages') {
        if (!key) return snapshot(room, params, false);
        const entry = record(room.messages, (m) => m.summary.messageId === key);
        return { ...entry.summary, content: entry.content };
      }
      return;
    }
    if (!id) {
      const statuses = params.getAll('status');
      const list = runs
        .map((r) => r.run)
        .filter(
          (r) => (!statuses.length || statuses.includes(String(r.status))) && withinRange(params, String(r.createdAt))
        );
      return recent(list, params, 'runId');
    }
    const entry = record(runs, (r) => r.run.runId === id);
    const { run, steps, toolCalls, events, result } = entry;
    if (!action) {
      if (!result) return { run, steps, toolCalls };
      const output = record(entry.room.messages, (m) => m.summary.messageId === result.finalMessageId);
      return contentDigest(output.content).then((hash) => ({
        run,
        steps,
        toolCalls,
        result: { ...result, finalDigest: hash.slice(7) }
      }));
    }
    if (action === 'events' || action === 'stream') {
      if (!policies.enabled(String(run.agentReleaseId)))
        throw new MockFailure('当前执行策略不允许查看运行事件', 403, 'AGENT_RUNTIME_POLICY_DENIED');
      return action === 'events' ? events.page(request) : events.stream(request);
    }
    if (action === 'cancel') {
      const changed = active(entry);
      if (changed) finish(entry, 'CANCELLED');
      return { run, changed };
    }
    if (action === 'replays')
      return method === 'GET'
        ? replays.filter((item) => item.sourceRunId === id || item.replayRunId === id)
        : remember(receiptKey, replay(entry, body.content));
  }

  function seed() {
    const ask = ['核对资料的版本号', '整理待办和负责人', '查找缺失字段', '生成提交清单', '归纳变更记录'];
    for (let i = 54; i > 0; i--) {
      const at = new Date(Date.now() - i * 300000).toISOString();
      const room = open(i % 2 ? '1' : '2', i % 2 ? '101' : '201', 'PRODUCTION', at);
      for (let step = 1; step <= (i === 1 ? 12 : 1); step++) {
        const job = start(room, { text: ask[i % ask.length] + ' · 第 ' + step + ' 轮' }, 'RUNNING', at);
        if (i % 11 === 0) finish(job, 'FAILED', undefined, 'MODEL_TIMEOUT', at);
        else finish(job, 'SUCCEEDED', '第 ' + step + ' 轮已核对，请确认清单中的资料版本和负责人。', undefined, at);
      }
    }
    for (const status of ['WAITING_APPROVAL', 'WAITING_APPROVAL', 'QUEUED', 'RUNNING']) {
      const room = open('1', '101');
      start(room, { text: status === 'WAITING_APPROVAL' ? '请登记一条资料复核待办。' : '核对新提交的资料。' }, status);
    }
  }
  seed();
  function close() {
    for (const r of runs) window.clearTimeout(r.timer);
  }
  function references(releaseIds: Set<unknown>) {
    return runs
      .filter((r) => releaseIds.has(r.run.agentReleaseId))
      .map((r) => ({
        run: r.run,
        purpose: r.room.purpose,
        approval: r.approval?.detail.approval,
        toolCalls: r.toolCalls,
        inFlight: active(r)
      }));
  }
  return { handle, close, references };
}
