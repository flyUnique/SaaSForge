import type {
  IamTenantAppInitializationExecution as Execution,
  IamTenantAppInitializationTemplateVersion as Version
} from '../../../packages/platform-console/src/shared/api/iamApi';
import type { Directory } from './directory';
import type { EnqueueForApp } from './operations';
import { MockFailure } from './runtime';

type Target = { directory: Directory; enqueueForApp: EnqueueForApp };

// The worker and the execution drawer share the frozen template selected at submission.
export function createTenantExecutions(targetFor: (tenantId: string) => Target) {
  const records = new Map<string, Execution>();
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
      payload,
      {
        start(at) {
          Object.assign(execution, {
            status: 'RUNNING',
            startedAt: at,
            updatedAt: at,
            finishedAt: undefined,
            errorSummary: undefined,
            summary: {}
          });
          execution.versionNo++;
        },
        finish(at) {
          execution.finishedAt = at;
          execution.updatedAt = at;
          execution.versionNo++;
          try {
            execution.summary = directory.applyInitialization(version);
            execution.status = 'SUCCEEDED';
            return { result: { ...execution.summary, executionId, status: execution.status } };
          } catch (error) {
            if (!(error instanceof MockFailure)) throw error;
            execution.status = 'FAILED';
            execution.errorSummary = error.message;
            const code = error.code ?? 'IAM_TENANT_APP_INIT_EXECUTION_FAILED';
            return { error: code, result: { errorCode: code } };
          }
        }
      }
    );
    Object.assign(job, {
      idempotencyKey,
      triggerMode: 'MANUAL',
      priority: 50,
      timeoutAt: new Date(Date.parse(job.createdAt) + 600000).toISOString(),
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
    return execution;
  }

  function get(id: string) {
    const result = [...records.values()].find((item) => item.executionId === id);
    if (!result) throw new MockFailure('初始化执行记录不存在', 404, 'IAM_TENANT_APP_INIT_EXECUTION_NOT_FOUND');
    return result;
  }

  return { submit, get };
}

export type TenantExecutions = ReturnType<typeof createTenantExecutions>;
