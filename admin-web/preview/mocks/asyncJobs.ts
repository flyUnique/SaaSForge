import type {
  AsyncJobRecord,
  AsyncJobStatus,
  AsyncJobSummary
} from '../../../packages/platform-console/src/entities/async-job/types';
import type { ExecutionContext } from '../../../packages/platform-console/src/shared/types/executionScope';
import { isDevelopmentTenant } from './tenants';
import { matchesFields, MockFailure, pageOf, record, withinRange, type DemoRequest, type Fields } from './runtime';

type Outcome = { result: Fields; error?: string };
type Attempt = { start?: (at: string) => void; finish: (at: string, jobId: string) => Outcome | Promise<Outcome> };
type DemoJob = AsyncJobRecord & { bizId: string; bizType: string; ownerManaged?: boolean };
const time = (millis: number) => new Date(millis).toISOString();
const initialDelay = 500;
const completionDelay = 3500;

function makeJob(
  tenantId: string,
  scope: ExecutionContext,
  jobId: string,
  jobType: string,
  bizType: string,
  bizId: string,
  status: AsyncJobStatus,
  createdAt: string
): DemoJob {
  const failed = status === 'FAILED' || status === 'TIMEOUT';
  const done = status === 'SUCCEEDED';
  const pending = status === 'PENDING';
  return {
    id: jobId,
    jobId,
    jobType,
    bizType,
    bizId,
    tenantId,
    ...scope,
    status,
    createdAt,
    updatedAt: createdAt,
    startedAt: pending ? undefined : createdAt,
    finishedAt: done || failed ? createdAt : undefined,
    nextRunAt: pending ? createdAt : undefined,
    triggerMode: 'MANUAL',
    priority: 1,
    attempts: pending ? 0 : 1,
    retryAttempts: 0,
    maxAttempts: 3,
    versionNo: '1',
    progressPercent: done ? 100 : failed || pending ? 0 : 35,
    payload: { bizType, bizId },
    resultPayload: {},
    steps: [
      { stepName: '接收任务', status: 'SUCCEEDED', resultPayload: {} },
      {
        stepName: '执行任务',
        status: failed ? 'FAILED' : done ? 'SUCCEEDED' : status === 'RUNNING' ? 'RUNNING' : 'PENDING',
        resultPayload: {}
      }
    ]
  };
}

// The list and write paths both check the current status and module ownership.
function actions(job: DemoJob): Pick<AsyncJobSummary, 'canRetry' | 'canCancel' | 'readOnlyReason'> {
  if (job.executionScope === 'PLATFORM') return { readOnlyReason: 'PLATFORM', canRetry: false, canCancel: false };
  const retry = job.status === 'FAILED' || job.status === 'TIMEOUT';
  const cancel = ['PENDING', 'RUNNING', 'WAITING_RETRY', 'WAITING_INPUT', 'WAITING_CALLBACK'].includes(job.status);
  const readOnlyReason =
    !retry && !cancel
      ? 'FINISHED'
      : job.cancellationRequestedAt
        ? 'CANCELLATION_REQUESTED'
        : job.ownerManaged
          ? 'DEDICATED'
          : undefined;
  return { readOnlyReason, canRetry: !readOnlyReason && retry, canCancel: !readOnlyReason && cancel };
}

function changed(job: DemoJob, at: string) {
  job.updatedAt = at;
  job.versionNo = String(Number(job.versionNo) + 1);
}

function stop(job: DemoJob, at: string) {
  job.status = 'CANCELLED';
  job.finishedAt = at;
  job.nextRunAt = undefined;
  if (job.steps[1].status === 'RUNNING') job.steps[1].status = 'FAILED';
  changed(job, at);
}

// Each owner supplies the work. Only a claimed attempt may apply its result.
async function advanceAttempt(job: DemoJob, now: number, worker: Attempt) {
  if (job.status !== 'PENDING' && job.status !== 'RUNNING') return;
  const submitted = Date.parse(job.nextRunAt ?? job.createdAt);
  if (now < submitted + initialDelay) return;
  if (job.status === 'PENDING') {
    const at = time(submitted + initialDelay);
    job.status = 'RUNNING';
    job.startedAt ??= at;
    job.attempts++;
    job.progressPercent = 35;
    job.steps[1].status = 'RUNNING';
    changed(job, at);
    worker.start?.(at);
  }
  if (now < submitted + completionDelay) return;
  const at = time(submitted + completionDelay);
  const { result, error } = await worker.finish(at, job.jobId);
  if (job.cancellationRequestedAt) return stop(job, at);
  job.status = error ? 'FAILED' : 'SUCCEEDED';
  job.finishedAt = at;
  job.lastError = error;
  job.resultPayload = result;
  job.progressPercent = error ? 0 : 100;
  job.steps[1].status = job.status;
  job.nextRunAt = undefined;
  changed(job, at);
}

export function createAsyncJobs(tenantId: string, appId: string, nextId: () => string) {
  const workers = new Map<DemoJob, Attempt>();
  const app: ExecutionContext = { executionScope: 'APP', sourceAppId: appId };
  const inScope = (job: DemoJob) => job.executionScope === 'PLATFORM' || job.sourceAppId === appId;
  // The development tenant has 21 failed jobs, including one on the last page.
  const jobs = Array.from({ length: isDevelopmentTenant(tenantId) ? 38 : 26 }, (_, i) => {
    const [jobType, bizType, status] = (
      [
        ['notification.delivery', 'message', 'RUNNING'],
        ['report.snapshot', 'report', 'SUCCEEDED'],
        ['file.parse', 'file', 'FAILED']
      ] as const
    )[i >= 26 ? 2 : i % 3];
    const createdAt = time(Date.now() - Math.max(i, 1) * 3600000);
    if (i === 0) {
      const unknown = makeJob(
        tenantId,
        app,
        '1001',
        'notification.send-delivery',
        'message_delivery',
        '5102',
        'FAILED',
        createdAt
      );
      Object.assign(unknown, {
        ownerManaged: true,
        attempts: 1,
        triggerMode: 'THREAD',
        lastError: 'NOTIFICATION_HTTP_UNKNOWN',
        payload: { deliveryId: '5102' }
      });
      return unknown;
    }
    const item = makeJob(tenantId, app, String(1001 + i), jobType, bizType, String(2001 + i), status, createdAt);
    if (status === 'FAILED') {
      Object.assign(item, { attempts: 3, retryAttempts: 2, lastError: 'FILE_PARSE_TIMEOUT' });
      workers.set(item, { finish: () => ({ result: {} }) });
    }
    return item;
  });
  function enqueueForScope(
    scope: ExecutionContext,
    jobType: string,
    bizType: string,
    bizId: string,
    resultPayload: Fields = {},
    status: AsyncJobStatus = 'SUCCEEDED',
    payload: Fields = {},
    worker?: Attempt
  ) {
    const job = makeJob(tenantId, scope, nextId(), jobType, bizType, bizId, status, time(Date.now()));
    job.triggerMode = 'SCHEDULED';
    job.priority = 0;
    job.payload = payload;
    job.resultPayload = resultPayload;
    if (worker) workers.set(job, worker);
    jobs.unshift(job);
    return job;
  }

  let pending: Promise<void> | undefined;
  function advance() {
    // Parallel polls must share the same attempt until its result has been recorded.
    return (pending ??= advanceJobs().finally(() => {
      pending = undefined;
    }));
  }
  async function advanceJobs() {
    const now = Date.now();
    for (const job of [...jobs]) {
      const worker = workers.get(job);
      if (worker) {
        await advanceAttempt(job, now, worker);
        if (job.status === 'SUCCEEDED' || job.status === 'CANCELLED') workers.delete(job);
      } else if (
        job.status === 'RUNNING' &&
        job.cancellationRequestedAt &&
        now - Date.parse(job.cancellationRequestedAt) >= 2000
      ) {
        stop(job, time(Date.parse(job.cancellationRequestedAt) + 2000));
      }
    }
  }

  function handle({ path, method, params }: DemoRequest) {
    if (path === '/async-jobs' && method === 'GET') {
      const visible = jobs.filter(
        (job) =>
          inScope(job) &&
          matchesFields(params, job, ['jobType', 'bizType', 'bizId', 'status']) &&
          withinRange(params, job.createdAt)
      );
      const page = pageOf(visible, params);
      return { ...page, items: page.items.map((job) => ({ ...job, ...actions(job) })) };
    }
    const [, , id, action] = path.split('/');
    const job = record(jobs, (row) => row.jobId === id && inScope(row));
    if (method === 'GET' && !action) return job;
    if (method !== 'POST') return;
    const allowed = actions(job);
    if (job.executionScope === 'PLATFORM' || job.ownerManaged) throw new MockFailure('记录不存在，请刷新列表', 404);
    const at = time(Date.now());
    if (action === 'retry' && allowed.canRetry) {
      // Reuse a registered worker. Otherwise the same invalid input yields the same failure.
      if (!workers.has(job)) {
        const failure = { result: job.resultPayload, error: job.lastError ?? 'TASK_EXECUTION_FAILED' };
        workers.set(job, { finish: () => failure });
      }
      Object.assign(job, {
        status: 'PENDING',
        nextRunAt: at,
        retryAttempts: 0,
        finishedAt: undefined,
        lastError: undefined,
        progressPercent: 0,
        resultPayload: {}
      });
      job.steps[1].status = 'PENDING';
      changed(job, at);
    } else if (action === 'cancel' && allowed.canCancel) {
      job.cancellationRequestedAt = at;
      if (job.status === 'RUNNING') changed(job, at);
      else stop(job, at);
    } else throw new MockFailure('任务状态已变更', 409);
    return job;
  }
  const enqueue = enqueueForScope.bind(undefined, app);
  const enqueuePlatform = enqueueForScope.bind(undefined, { executionScope: 'PLATFORM', sourceAppId: null });
  const enqueueForApp = (sourceAppId: string, ...args: Parameters<typeof enqueue>) =>
    enqueueForScope({ executionScope: 'APP', sourceAppId }, ...args);
  return { advance, handle, enqueueForApp, enqueuePlatform, enqueue };
}
