import type {
  IamTenantAppInitializationExecution as Execution,
  IamTenantAppInitializationTemplateVersion as Version
} from '../../../packages/platform-console/src/shared/api/iamApi';
import type { Directory } from './directory';
import type { EnqueueForApp } from './operations';
import { MockFailure } from './runtime';

type Target = { directory: Directory; enqueueForApp: EnqueueForApp };
type Scheduled = { execution: Execution; version: Version; directory: Directory; job: ReturnType<EnqueueForApp> };

// The worker and the execution drawer share the frozen template selected at submission.
export function createTenantExecutions(targetFor: (tenantId: string) => Target) {
  const records = new Map<string, Execution>();
  const pending = new Map<string, Scheduled>();
  let sequence = 6000;

  function submit(tenantId: string, version: Version, triggerMode: string, actorId: string) {
    const { appId, templateId, versionId: templateVersionId } = version;
    const idempotencyKey = ['iam', 'tenant-app-init', tenantId, appId, templateVersionId].join(':');
    const previous = records.get(idempotencyKey);
    if (previous) return previous;

    const executionId = String(++sequence);
    const { directory, enqueueForApp } = targetFor(tenantId);
    const payload = { executionId, tenantId, appId, templateVersionId };
    const job = enqueueForApp(
      appId,
      'IAM_TENANT_APP_INITIALIZATION',
      'iam-tenant-app-initialization',
      executionId,
      {},
      'PENDING',
      payload
    );
    Object.assign(job, {
      idempotencyKey,
      attempts: 0,
      startedAt: undefined,
      progressPercent: 0,
      payload
    });
    const execution: Execution = {
      ...payload,
      templateId,
      triggerMode,
      triggeredByType: 'SYS_USER',
      triggeredById: actorId,
      asyncJobId: job.jobId,
      idempotencyKey,
      status: 'PENDING',
      createdAt: job.createdAt,
      updatedAt: job.createdAt,
      summary: {},
      versionNo: 1
    };
    records.set(idempotencyKey, execution);
    pending.set(executionId, { execution, job, version, directory });
    return execution;
  }

  function advance() {
    for (const [id, { execution, job, version, directory }] of pending) {
      const created = Date.parse(execution.createdAt);
      const elapsed = Date.now() - created;
      if (elapsed < 500) continue;
      if (execution.status === 'PENDING') {
        const startedAt = new Date(created + 500).toISOString();
        Object.assign(execution, { status: 'RUNNING', startedAt, updatedAt: startedAt });
        execution.versionNo++;
        Object.assign(job, { status: 'RUNNING', startedAt, updatedAt: startedAt, attempts: 1, progressPercent: 35 });
        job.steps[1].status = 'RUNNING';
      }
      if (elapsed < 3500) continue;
      try {
        execution.summary = directory.applyInitialization(version);
        execution.status = 'SUCCEEDED';
      } catch (error) {
        if (!(error instanceof MockFailure)) throw error;
        execution.status = 'FAILED';
        execution.errorSummary = error.message;
      }
      pending.delete(id);
      execution.finishedAt = new Date(created + 3500).toISOString();
      execution.updatedAt = execution.finishedAt;
      execution.versionNo++;
      Object.assign(job, {
        status: execution.status,
        lastError: execution.errorSummary,
        updatedAt: execution.finishedAt,
        progressPercent: execution.status === 'SUCCEEDED' ? 100 : 0,
        resultPayload: { ...execution.summary, executionId: id, status: execution.status }
      });
      job.steps[1].status = execution.status;
    }
  }

  function get(id: string) {
    const result = [...records.values()].find((item) => item.executionId === id);
    if (!result) throw new MockFailure('初始化执行记录不存在', 404, 'IAM_TENANT_APP_INIT_EXECUTION_NOT_FOUND');
    return result;
  }

  return { submit, advance, get };
}

export type TenantExecutions = ReturnType<typeof createTenantExecutions>;
