import { advance, matchesFields, MockFailure, pageOf, record, type DemoRequest, type Fields } from './runtime';
import type { Enqueue } from './operations';
import { mockCallbackResult } from './httpTarget';
import { nextOccurrence } from './scheduling';

const execution = { executionScope: 'APP', sourceAppId: '10' };
const now = () => new Date().toISOString();

function nextTrigger(plan: Fields) {
  if (plan.status !== 'ENABLED') return null;
  if (plan.triggerType === 'CRON') return nextOccurrence(String(plan.cronExpression), String(plan.timezone));
  const seconds = Number(plan.fixedDelaySeconds || plan.fixedRateSeconds);
  return seconds ? new Date(Date.now() + seconds * 1000).toISOString() : null;
}

export function createScheduledTasks(enqueue: Enqueue) {
  let sequence = 200;
  const definitions = [
    ['report.refresh', '刷新报表快照', 'CODE', 'ASYNC_JOB'],
    ['http.callback', '调用 HTTP 端点', 'HTTP_CALLBACK', 'ASYNC_JOB'],
    ['message.cleanup', '清理历史通知', 'CODE', 'DIRECT'],
    ['agent-run', 'Agent 定时运行', 'CODE', 'ASYNC_JOB']
  ].map(([definitionCode, definitionName, taskKind, defaultExecutionMode], index) => ({
    id: String(index + 1),
    definitionCode,
    definitionName,
    defaultExecutionMode,
    taskKind,
    metadataScope: index % 2 ? 'GLOBAL' : 'APP',
    appId: index % 2 ? null : '10',
    versionNo: '1',
    allowTenantSchedule: true,
    enabled: index !== 2,
    updatedAt: now()
  }));

  function schedule(values: Fields, id: string, existing = false): Fields {
    const definition = record(definitions, (item) => item.id === values.definitionId);
    if (!existing && !definition.enabled) throw new MockFailure('模板已停用');
    const { definitionCode, definitionName, taskKind } = definition;
    const plan: Fields = {
      ...execution,
      id,
      schedulerType: 'SPRING',
      clusterPolicy: 'SINGLETON',
      timezone: 'Asia/Shanghai',
      executionMode: definition.defaultExecutionMode,
      status: 'DISABLED',
      externalSchedulerSyncStatus: 'NOT_SYNCED',
      ...values,
      taskKind,
      definitionCode,
      definitionName,
      updatedAt: now()
    };
    for (const key of ['fixedDelaySeconds', 'fixedRateSeconds']) {
      if (plan[key] != null) plan[key] = String(plan[key]);
    }
    plan.nextTriggerAt = nextTrigger(plan);
    return plan;
  }

  const plans = Array.from({ length: 24 }, (_, i) => {
    const report = i % 2 === 0;
    const name = report ? '更新经营日报' : '核对账单回调';
    return schedule(
      {
        definitionId: report ? '1' : '2',
        scheduleName: i < 2 ? name : name + ' ' + i,
        scheduleCode: (report ? 'report-' : 'billing-') + (i + 1),
        httpEndpointProfileId: report ? null : '1',
        schedulerType: report ? 'SPRING' : 'ELASTIC_JOB',
        status: i % 3 === 1 ? 'DISABLED' : 'ENABLED',
        triggerType: 'FIXED_DELAY',
        fixedDelaySeconds: '3600',
        parameters: {}
      },
      String(i + 1)
    );
  });
  function trigger(plan: Fields, status: string, manual: boolean, result: Fields = {}) {
    const { id: scheduleId, definitionId, scheduleCode, executionMode } = plan;
    const id = String(++sequence);
    const startedAt = new Date(Date.now() - 128).toISOString();
    const nodeId = 'demo-worker';
    const fireInstanceKey = scheduleCode + '-' + id;
    let asyncJobId: string | null = null;
    if (manual && executionMode === 'ASYNC_JOB') {
      const callback = plan.taskKind === 'HTTP_CALLBACK';
      const handler = callback
        ? 'scheduled-http-callback'
        : plan.definitionCode === 'agent-run'
          ? 'agent-schedule-dispatch'
          : String(plan.definitionCode);
      const parameters = plan.parameters as Fields;
      const payload = {
        scheduleId,
        triggerRecordId: id,
        scheduledFireAt: startedAt,
        clusterPolicy: plan.clusterPolicy,
        nodeId,
        fireInstanceKey,
        ...(callback ? { profileId: plan.httpEndpointProfileId } : {}),
        ...(parameters?.agentScheduleBindingId ? { agentScheduleBindingId: parameters.agentScheduleBindingId } : {})
      };
      const task = enqueue(handler, 'scheduled_task', String(scheduleId), result, 'SUCCEEDED', payload);
      if (callback) Object.assign(task, { ownerManaged: true, triggerMode: 'THREAD' });
      asyncJobId = task.jobId;
    }
    return {
      ...execution,
      id,
      scheduleId,
      definitionId,
      executionMode,
      triggerType: manual ? 'MANUAL' : plan.triggerType,
      status,
      traceId: 'schedule-' + id,
      startedAt,
      finishedAt: now(),
      durationMs: '128',
      nodeId,
      fireInstanceKey,
      asyncJobId,
      resultSummary: { scheduleCode, status },
      message: status === 'FAILED' ? '端点响应超时' : '触发成功'
    };
  }
  const triggers = plans.map((plan, i) => trigger(plan, i % 4 === 3 ? 'FAILED' : 'SUCCEEDED', false));

  // The studio holds a reference to the same plan. Reorder it without replacing the record.
  function touch(plan: Fields) {
    const index = plans.indexOf(plan);
    if (index >= 0) plans.splice(index, 1);
    plan.updatedAt = now();
    plans.unshift(plan);
    return plan;
  }
  function setEnabled(plan: Fields, enabled: boolean) {
    const status = enabled ? 'ENABLED' : 'DISABLED';
    plan.nextTriggerAt = nextTrigger({ ...plan, status });
    plan.status = status;
    touch(plan);
  }
  function agentPlan(definitionId: string, bindingId: string, input: Fields) {
    const row = schedule(
      {
        definitionId: '4',
        scheduleName: input.name,
        scheduleCode: 'agent-' + definitionId + '-' + bindingId,
        parameters: { agentScheduleBindingId: bindingId },
        triggerType: 'CRON',
        timezone: input.timezone,
        cronExpression: input.cronExpression,
        status: input.enabled ? 'ENABLED' : 'DISABLED',
        concurrencyPolicy: 'SKIP_IF_RUNNING',
        misfirePolicy: 'FIRE_ONCE',
        maxRetries: 3,
        retryIntervalSeconds: '30'
      },
      String(++sequence)
    );
    plans.unshift(row);
    return row;
  }
  async function triggerNow(item: Fields) {
    const payload = item.taskKind === 'HTTP_CALLBACK' ? await mockCallbackResult() : {};
    const result = trigger(item, 'SUCCEEDED', true, payload);
    item.lastTriggerAt = result.startedAt;
    touch(item);
    triggers.unshift(result);
    return result;
  }
  function handle(
    { path, method, params, body }: DemoRequest,
    requireProfile: (id: unknown, previous?: unknown) => string
  ) {
    if (!path.startsWith('/scheduled-tasks/')) return;
    const [, , resource, id, action] = path.split('/');
    if (resource === 'triggers' && method === 'GET') {
      return pageOf(
        triggers.filter((item) => matchesFields(params, item, ['scheduleId', 'status'])),
        params
      );
    }
    if (resource === 'definitions') {
      if (!id && method === 'GET') return definitions;
      const item = record(definitions, (row) => row.id === id);
      if (action === 'scope' && method === 'PUT') {
        item.versionNo = advance(item.versionNo, body.versionNo);
        item.metadataScope = String(body.metadataScope);
        item.appId = item.metadataScope === 'APP' ? '10' : null;
      } else if (method === 'POST' && (action === 'disable' || action === 'activate')) {
        item.enabled = action === 'activate';
        item.versionNo = String(Number(item.versionNo) + 1);
      } else return;
      item.updatedAt = now();
      return item;
    }
    if (resource !== 'schedules') return;
    if (!id && method === 'GET') {
      const keyword = params.get('keyword')?.trim() ?? '';
      return pageOf(
        plans.filter(
          (item) =>
            matchesFields(params, { ...item, enabled: item.status === 'ENABLED' }, [
              'enabled',
              'schedulerType',
              'definitionCode'
            ]) &&
            (String(item.scheduleName).includes(keyword) || String(item.scheduleCode).includes(keyword))
        ),
        params
      );
    }
    if ((!id && method === 'POST') || (id && method === 'PUT')) {
      const current = id ? record(plans, (row) => row.id === id) : undefined;
      const definitionId = current?.definitionId ?? body.definitionId;
      const definition = record(definitions, (row) => row.id === definitionId);
      if (!current && plans.some((row) => row.scheduleCode === body.scheduleCode))
        throw new MockFailure('计划编码已存在');
      const httpEndpointProfileId =
        definition.taskKind === 'HTTP_CALLBACK'
          ? requireProfile(body.httpEndpointProfileId, current?.httpEndpointProfileId)
          : null;
      const values = {
        ...current,
        fixedDelaySeconds: null,
        fixedRateSeconds: null,
        cronExpression: null,
        ...body,
        definitionId,
        scheduleCode: current?.scheduleCode ?? body.scheduleCode,
        httpEndpointProfileId,
        parameters: httpEndpointProfileId
          ? { ...(body.parameters as Fields), profileId: httpEndpointProfileId }
          : body.parameters
      };
      const saved = schedule(values, id || String(++sequence), Boolean(current));
      return touch(current ? Object.assign(current, saved) : saved);
    }
    if (method !== 'POST') return;
    const item = record(plans, (row) => row.id === id);
    if (action === 'trigger') return triggerNow(item);
    if (action === 'sync') {
      item.externalSchedulerSyncStatus = 'SYNCED';
      item.externalSchedulerJobId = id;
      item.externalSchedulerSyncedAt = now();
      touch(item);
    } else if (action === 'enable' || action === 'disable') {
      setEnabled(item, action === 'enable');
    } else return;
    return item;
  }
  return { handle, agentPlan, setEnabled };
}
