import { MockFailure, pageOf, record, type DemoRequest, type Fields } from './runtime';

type Revision = {
  id: string;
  revisionNo: number;
  versionNo: string;
  status: string;
  effective?: boolean;
  native?: boolean;
  canRestore?: boolean;
  restoredFromRevisionId?: string;
  changedAt?: string;
  operation?: 'CREATE' | 'UPDATE' | 'RESTORE' | 'DELETE';
  snapshot: Fields;
  schemaVersion?: number;
  actions?: { action: string; label: string; available: boolean; reason?: string }[];
  apply?: (action: string) => void;
};

// A resource can retain its published version while disabled.
export function isEffectiveVersion(
  parent: { enabled: boolean; currentPublishedVersionId?: unknown },
  versionId: string,
  status: string
) {
  return parent.enabled && parent.currentPublishedVersionId === versionId && status === 'PUBLISHED';
}

// The history, comparison and publication drawers read the same records as their owning editors.
export function historyResult(
  { path, method, params, body }: DemoRequest,
  source: () => Revision[],
  scope: { scope: 'APP' | 'TENANT' | 'GLOBAL'; appId?: string; tenantId?: string } = { scope: 'APP', appId: '10' }
) {
  const [, , resourceType, resourceKey, , revisionId, publication] = path.split('/');
  const revisions = source().sort((a, b) => a.revisionNo - b.revisionNo);
  const find = (id: string | null) => record(revisions, (row) => row.id === id);
  if (revisionId === 'compare' && method === 'GET') {
    const leftId = params.get('leftId'),
      rightId = params.get('rightId');
    const left = find(leftId).snapshot,
      right = find(rightId).snapshot;
    const keys = new Set([...Object.keys(left), ...Object.keys(right)]);
    return {
      leftId,
      rightId,
      compatible: true,
      differences: [...keys]
        .map((key) => ({
          path: '/' + key,
          beforeJson: JSON.stringify(left[key]),
          afterJson: JSON.stringify(right[key])
        }))
        .filter((item) => item.beforeJson !== item.afterJson)
    };
  }
  if (publication === 'publication') {
    let selected = find(revisionId);
    if (method === 'POST') {
      if (body.expectedContentRevision !== selected.versionNo) throw new MockFailure('版本已变更，请刷新重试', 409);
      const capability = selected.actions?.find((item) => item.action === body.action);
      if (!capability?.available || !selected.apply)
        throw new MockFailure(capability?.reason ?? '当前版本不能执行此操作');
      if (!String(body.reason ?? '').trim()) throw new MockFailure('请填写操作原因');
      selected.apply(capability.action);
      selected = record(source(), (row) => row.id === revisionId);
    }
    return { revisionId, contentRevision: selected.versionNo, actions: selected.actions ?? [] };
  }
  if (method !== 'GET') return undefined;
  const items = revisions
    .map((item, index) => ({
      id: item.id,
      versionNo: String(item.revisionNo),
      predecessorId: item.native ? undefined : revisions[index - 1]?.id,
      identity: { ...scope, resourceType, resourceKey: decodeURIComponent(resourceKey) },
      changedBy: '1001',
      changedAt: item.changedAt ?? item.snapshot.updatedAt ?? item.snapshot.createdAt,
      operation: item.native ? undefined : (item.operation ?? (index ? 'UPDATE' : 'CREATE')),
      lifecycle: item.status,
      effective: item.effective,
      current: index === revisions.length - 1,
      canRestore: item.canRestore ?? false,
      restoredFromRevisionId: item.restoredFromRevisionId,
      contentRevision: item.versionNo,
      snapshot: {
        schemaVersion: item.schemaVersion ?? 1,
        canonicalJson: JSON.stringify(item.snapshot),
        digest: 'demo-' + item.id
      }
    }))
    .reverse();
  return revisionId ? record(items, (row) => row.id === revisionId) : pageOf(items, params);
}

export function publicationActions(draft: boolean, valid: boolean) {
  return draft
    ? [{ action: 'PUBLISH', label: '发布', available: valid, reason: valid ? undefined : '请先在编辑器中完成校验' }]
    : [];
}
