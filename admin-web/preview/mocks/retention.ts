import type {
  CreateRetentionHold,
  RetentionHold
} from '../../../packages/platform-console/src/shared/api/dataRetentionApi';
import type { Enqueue } from './operations';
import { retentionTargets } from './retentionCatalog';
import { matchesFields, MockFailure, pageOf, record, type DemoRequest } from './runtime';
import { apps, demoAdminUserId, isDevelopmentTenant } from './tenants';

export function createRetention(tenantId: string, enqueue: Enqueue) {
  let sequence = 5900;
  const next = () => String(++sequence);
  const { appId } = record(apps, (app) => app.appCode === 'demo');
  const holds: RetentionHold[] = [];
  const target = (code: unknown) => record(retentionTargets, (item) => item.targetCode === code);

  function store(
    { targetCode, reason, resourceId, holdUntil }: Omit<CreateRetentionHold, 'tenantId'>,
    createdAt = new Date().toISOString()
  ) {
    const row: RetentionHold = {
      id: next(),
      appId,
      tenantId,
      targetCode,
      resourceId,
      reason: reason.trim(),
      holdUntil,
      status: 'ACTIVE',
      createdAt,
      createdBy: demoAdminUserId,
      versionNo: '0'
    };
    holds.unshift(row);
    return row;
  }

  function release(row: RetentionHold, releasedAt = new Date().toISOString()) {
    if (row.status === 'RELEASED') return row;
    row.releasedBy = demoAdminUserId;
    row.releasedAt = releasedAt;
    row.status = 'RELEASED';
    row.versionNo = '1';
    return row;
  }

  if (isDevelopmentTenant(tenantId)) {
    const now = Date.now();
    const daysAgo = (days: number) => new Date(now - days * 86400000).toISOString();
    store({ targetCode: 'async-job', reason: '历史任务复核', holdUntil: daysAgo(1) }, daysAgo(24));
    release(store({ targetCode: 'async-job', reason: '任务抽检完成' }, daysAgo(23)), daysAgo(2));
    for (let i = 1; i < 20; i++) {
      store(
        {
          targetCode: i % 2 ? 'report-runtime' : 'file-parse-request',
          resourceId: String(9500 + i),
          reason: (i % 2 ? '报表运行复核 ' : '解析请求复核 ') + i
        },
        daysAgo(22 - i)
      );
    }
    store({ targetCode: 'async-job', resourceId: '8001', reason: '任务执行复核' }, daysAgo(1));
  }

  return ({ path, method, body, params }: DemoRequest) => {
    const [, domain, resource, id, op] = path.split('/');
    if (domain !== 'data-retention') return;
    if (resource === 'targets') return pageOf(retentionTargets, params);
    if (resource === 'runs' && method === 'POST') {
      const targets = (body.targetCodes as string[]).map(target);
      const now = Date.now();
      const at = new Date(now).toISOString();
      const counts = { candidateCount: 0, deletedCount: 0, blockedCount: 0 };
      const outcomes = targets.map(({ targetCode }) => {
        const heldCount = holds.filter(
          (row) =>
            row.targetCode === targetCode &&
            row.status === 'ACTIVE' &&
            (!row.holdUntil || Date.parse(row.holdUntil) > now)
        ).length;
        return [targetCode, { ...counts, heldCount, failed: false }] as const;
      });
      const { jobId } = enqueue(
        'data_retention_cleanup',
        'data_retention',
        'platform',
        {
          ...counts,
          dryRun: body.dryRun,
          startedAt: at,
          finishedAt: at,
          tenantCount: 1,
          heldCount: outcomes.reduce((sum, [, result]) => sum + result.heldCount, 0),
          failedTargetCount: 0,
          truncated: false,
          targets: Object.fromEntries(outcomes)
        },
        'SUCCEEDED',
        { dryRun: body.dryRun, targetCodes: targets.map((item) => item.targetCode).sort() }
      );
      return { jobId };
    }
    if (resource !== 'holds') return;
    if (!id && method === 'GET')
      return pageOf(
        holds.filter((row) => matchesFields(params, row, ['targetCode', 'tenantId', 'status'])),
        params
      );
    if (!id && method === 'POST') {
      if (body.tenantId !== tenantId || !target(body.targetCode).holdsSupported)
        throw new MockFailure('当前目标不支持该租户创建法律保留');
      if (body.holdUntil != null && !(Date.parse(String(body.holdUntil)) > Date.now()))
        throw new MockFailure('保留至必须晚于当前时间');
      return store(body as CreateRetentionHold);
    }
    if (op === 'release' && method === 'POST') return release(record(holds, (item) => item.id === id));
  };
}
