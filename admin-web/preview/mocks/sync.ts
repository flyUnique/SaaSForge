import type { TenantAccounts } from './tenantAccounts';
import type { Enqueue } from './operations';
import { MockFailure, pageOf, record, rowsAfterId, type DemoRequest, type Fields } from './runtime';
import { isDevelopmentTenant } from './tenants';

export function createSync(
  tenantId: string,
  sourceUsers: TenantAccounts['accounts'],
  accounts: TenantAccounts['accounts'],
  enqueue: Enqueue
) {
  const development = isDevelopmentTenant(tenantId);
  let sequence = 6600;
  const next = () => String(++sequence);
  const sources = [
    { sourceCode: 'staff', displayName: '内部通讯录' },
    { sourceCode: 'partners', displayName: '协作通讯录' }
  ];
  const identities = sources.flatMap(({ sourceCode }) =>
    // Only the demo source roster comes from the tenant. Login assignments use the internal account directory.
    sourceUsers.map((user, index) => {
      const userId = index % 3 === 0 ? undefined : user.userId;
      return {
        identityId: next(),
        externalUuid: String(30100 + index),
        dingUserId: 'demo-' + (index + 1),
        sourceCode,
        status: development && sourceCode === 'staff' && index === 27 ? 'INACTIVE' : 'ACTIVE',
        userId,
        maintenanceMode: userId && sourceCode === 'staff' && index % 2 ? 'DIRECTORY_MANAGED' : 'AUTHENTICATION_ONLY'
      };
    })
  );
  const runs: Fields[] = [];
  const receipts = new Map<string, Fields>();
  const items = new Map<string, Fields[]>();
  function sync(sourceCode: string, hoursAgo = 0) {
    const initial = !runs.some((run) => run.sourceCode === sourceCode);
    record(sources, (item) => item.sourceCode === sourceCode);
    const runId = next();
    const records = identities.filter((identity) => identity.sourceCode === sourceCode);
    const requestedAt = new Date(Date.now() - hoursAgo * 3600000).toISOString();
    const results = records.map((identity, index) => ({
      itemId: next(),
      runId,
      attempt: 1,
      pageNo: 1,
      itemPosition: index + 1,
      externalUuid: identity.externalUuid,
      externalIdentityId: identity.identityId,
      userId: identity.userId ?? null,
      outcome: identity.userId ? (initial ? 'CREATED' : 'UNCHANGED') : 'CONFLICT',
      errorCode: identity.userId ? null : 'IAM_ACCOUNT_CONFLICT',
      occurredAt: requestedAt
    }));
    const count = (status: string) => String(results.filter((item) => item.outcome === status).length);
    const status = count('CONFLICT') === '0' ? 'COMPLETED' : 'COMPLETED_WITH_ISSUES';
    const processedCount = String(results.length);
    const jobId = hoursAgo
      ? next()
      : enqueue(
          'iam-directory-sync',
          'iam-directory-sync',
          runId,
          { runId, scanComplete: true, status, processedCount },
          'SUCCEEDED',
          { runId }
        ).jobId;
    const run = {
      errorCode: null,
      sourceCode,
      runId,
      jobId,
      requestedAt,
      completedAt: requestedAt,
      attempt: 1,
      scanComplete: true,
      status,
      sourceTotal: String(records.length),
      processedCount,
      createdCount: count('CREATED'),
      updatedCount: '0',
      unchangedCount: count('UNCHANGED'),
      departedCount: '0',
      conflictCount: count('CONFLICT'),
      failedCount: '0'
    };
    items.set(runId, results);
    runs.unshift(run);
    return run;
  }
  for (let hoursAgo = development ? 22 : 1; hoursAgo > 0; hoursAgo--) {
    sync(sources[(hoursAgo - 1) % sources.length].sourceCode, hoursAgo);
  }
  return ({ path, params, body, method }: DemoRequest) => {
    if (!path.startsWith('/iam/identity-sync/')) return;
    const [, , , resource, id, op] = path.split('/');
    if (resource === 'sources') return sources;
    if (resource === 'runs') {
      if (method === 'POST') {
        const key = JSON.stringify([body.sourceCode, body.requestId]);
        if (!receipts.has(key)) receipts.set(key, sync(String(body.sourceCode)));
        return receipts.get(key);
      }
      if (!id) return pageOf(runs, params);
      if (op === 'items') return pageOf(items.get(id) ?? [], params);
      return record(runs, (run) => run.runId === id);
    }
    const keyword = params.get('keyword')?.trim() ?? '';
    if (keyword.length > 100) throw new MockFailure('搜索词不能超过 100 个字符');
    if (resource === 'identities') {
      const rows = identities
        .filter((identity) => identity.sourceCode === params.get('sourceCode'))
        .map((identity) => {
          const user = accounts.find((user) => user.userId === identity.userId);
          return {
            ...identity,
            userId: user?.userId ?? null,
            bindingStatus: user ? 'BOUND' : 'UNBOUND',
            username: user?.username ?? null,
            displayName: user?.displayName ?? null
          };
        });
      return pageOf(
        rows.filter((row) => row.externalUuid.includes(keyword)),
        params
      );
    }
    if (resource === 'user-candidates') {
      const available = accounts.filter(
        (user) =>
          user.status === 'ACTIVE' &&
          user.userType === 'INTERNAL' &&
          (user.username.includes(keyword) || user.displayName.includes(keyword))
      );
      return pageOf(
        rowsAfterId(available, 'userId', null).map(({ userId, username, displayName }) => ({
          userId,
          username,
          displayName
        })),
        params
      );
    }
    if (resource === 'bindings') {
      if (method === 'DELETE') {
        const identity = record(identities, (item) => item.identityId === id);
        identity.userId = undefined;
        return null;
      }
      if (method === 'POST') {
        const identity = record(
          identities,
          (item) => item.sourceCode === body.sourceCode && item.externalUuid === body.externalUuid
        );
        if (identity.userId || identity.status !== 'ACTIVE')
          throw new MockFailure('只能绑定在职且未关联的来源身份', 409);
        const user = record(accounts, (item) => item.userId === body.localUserId);
        if (user.status !== 'ACTIVE' || user.userType !== 'INTERNAL')
          throw new MockFailure('请选择有效的内部用户', 409);
        identity.userId = user.userId;
        identity.maintenanceMode = 'AUTHENTICATION_ONLY';
        return identity.identityId;
      }
    }
  };
}
