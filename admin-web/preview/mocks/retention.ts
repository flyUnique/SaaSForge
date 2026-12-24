import type { Enqueue } from './operations';
import { matchesFields, MockFailure, pageOf, record, type DemoRequest, type Fields } from './runtime';

export function createRetention(tenantId: string, enqueue: Enqueue) {
  let sequence = 5900;
  const next = () => String(++sequence);
  const targets = [
    ['async-job', 'TENANT', 'async-job', 'async-job-failed'],
    ['scheduled-task-trigger', 'TENANT', 'scheduled-task-trigger', 'scheduled-task-trigger-failed'],
    ['messaging-outbox', 'APP', 'messaging-outbox', 'messaging-outbox-failed'],
    ['messaging-consume', 'TENANT', 'messaging-consume', 'messaging-consume-failed'],
    ['audit-log', 'TENANT', 'audit-log-operational', 'audit-log-security', 'audit-log-regulated'],
    ['notification', 'TENANT', 'notification-operational', 'notification-security', 'notification-regulated'],
    ['file-parse-artifact', 'TENANT', 'file-parse-artifact'],
    ['credential-platform-secret-material', 'PLATFORM', 'credential-platform-secret-material']
  ].map(([targetCode, resourceScope, ...stages]) => ({
    targetCode,
    resourceScope,
    holdsSupported: resourceScope !== 'PLATFORM',
    stages: stages.map((code, index) => ({
      targetCode: code,
      order: index + 1,
      action: 'DELETE',
      recordDeadline: code === 'file-parse-artifact',
      defaultAge: 'P' + (index + 1) * 90 + 'D',
      minimumAge: 'P30D'
    }))
  }));
  const holds: Fields[] = [];
  const target = (code: unknown) => record(targets, (item) => item.targetCode === code);
  return ({ path, method, body, params }: DemoRequest) => {
    const [, domain, resource, id, op] = path.split('/');
    if (domain !== 'data-retention') return;
    if (resource === 'targets') return pageOf(targets, params);
    if (resource === 'runs' && method === 'POST') {
      const targets = (body.targetCodes as string[]).map(target);
      const result = targets.map(({ targetCode }) => ({
        targetCode,
        held: holds.filter((row) => row.targetCode === targetCode && row.status === 'ACTIVE').length
      }));
      const { jobId } = enqueue(
        'maintenance.data-retention',
        'data-retention',
        next(),
        { dryRun: body.dryRun, targets: result },
        'SUCCEEDED',
        body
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
      const row = {
        ...body,
        id: next(),
        appId: '10',
        tenantId,
        status: 'ACTIVE',
        createdAt: new Date().toISOString(),
        createdBy: '1001',
        versionNo: '1'
      };
      holds.unshift(row);
      return row;
    }
    if (op === 'release' && method === 'POST') {
      const row = record(holds, (item) => item.id === id && item.status === 'ACTIVE');
      return Object.assign(row, {
        releasedBy: '1001',
        releasedAt: new Date().toISOString(),
        status: 'RELEASED',
        versionNo: '2'
      });
    }
  };
}
