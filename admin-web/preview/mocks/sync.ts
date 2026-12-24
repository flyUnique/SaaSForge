import type { Directory } from './directory';
import type { Enqueue } from './operations';
import { keywordMatches, MockFailure, pageOf, record, type DemoRequest, type Fields } from './runtime';

export function createSync({ users }: Directory, enqueue: Enqueue) {
  let sequence = 6600;
  const next = () => String(++sequence);
  const sources = [
    { sourceCode: 'staff', displayName: '内部通讯录' },
    { sourceCode: 'partners', displayName: '协作通讯录' }
  ];
  const identities = sources.flatMap(({ sourceCode }) =>
    users.map((user, index) => {
      const userId = index % 3 === 0 ? undefined : user.userId;
      return {
        identityId: next(),
        externalUuid: String(30100 + index),
        dingUserId: 'demo-' + (index + 1),
        sourceCode,
        status: 'ACTIVE',
        userId,
        maintenanceMode: index % 2 ? 'DIRECTORY_MANAGED' : 'AUTHENTICATION_ONLY'
      };
    })
  );
  const runs: Fields[] = [];
  const receipts = new Map<string, Fields>();
  const items = new Map<string, Fields[]>();
  function sync(sourceCode: string, initial = false) {
    record(sources, (item) => item.sourceCode === sourceCode);
    const runId = next();
    const records = identities.filter((identity) => identity.sourceCode === sourceCode);
    const requestedAt = new Date(Date.now() - (initial ? 3600000 : 0)).toISOString();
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
      errorCode: identity.userId ? null : 'UNBOUND_IDENTITY',
      occurredAt: requestedAt
    }));
    const count = (status: string) => String(results.filter((item) => item.outcome === status).length);
    const jobId = initial ? '6600' : enqueue('directory.sync', 'directory', runId, { runId, sourceCode }).jobId;
    const run = {
      errorCode: null,
      sourceCode,
      runId,
      jobId,
      requestedAt,
      completedAt: requestedAt,
      attempt: 1,
      scanComplete: true,
      status: count('CONFLICT') === '0' ? 'COMPLETED' : 'COMPLETED_WITH_ISSUES',
      sourceTotal: String(records.length),
      processedCount: String(results.length),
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
  sync(sources[0].sourceCode, true);
  return ({ path, params, body, method }: DemoRequest) => {
    if (!path.startsWith('/iam/identity-sync/')) return;
    const [, , , resource, id, op] = path.split('/');
    if (resource === 'sources') return sources;
    if (resource === 'runs') {
      if (method === 'POST') {
        const key = String(body.requestId);
        if (!receipts.has(key)) receipts.set(key, sync(String(body.sourceCode)));
        return receipts.get(key);
      }
      if (!id) return pageOf(runs, params);
      if (op === 'items') return pageOf(items.get(id) ?? [], params);
      return record(runs, (run) => run.runId === id);
    }
    if (resource === 'identities') {
      const rows = identities
        .filter((identity) => identity.sourceCode === params.get('sourceCode'))
        .map((identity) => {
          const user = users.find((user) => user.userId === identity.userId);
          return {
            ...identity,
            userId: user?.userId ?? null,
            bindingStatus: user ? 'BOUND' : 'UNBOUND',
            username: user?.username ?? null,
            displayName: user?.displayName ?? null
          };
        });
      return pageOf(
        rows.filter((row) =>
          keywordMatches(params, [row.externalUuid, row.dingUserId, row.username ?? '', row.displayName ?? ''])
        ),
        params
      );
    }
    if (resource === 'user-candidates')
      return pageOf(
        users.filter((user) => keywordMatches(params, [user.username, user.displayName, user.userId])),
        params
      );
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
        const user = record(users, (item) => item.userId === body.localUserId);
        if (
          identities.some(
            (item) => item.sourceCode === identity.sourceCode && item.userId === user.userId && item !== identity
          )
        )
          throw new MockFailure('该账号已绑定此来源的其他身份');
        identity.userId = user.userId;
        return identity.identityId;
      }
    }
  };
}
