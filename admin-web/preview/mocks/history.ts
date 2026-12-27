import { canonicalJsonSource } from '../../../packages/platform-console/src/shared/utils/canonicalJsonValue';
import { isRawNumber, MockFailure, pageOf, record, textChecksum, type DemoRequest, type Fields } from './runtime';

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
  changedBy?: string | null;
  operation?: 'CREATE' | 'UPDATE' | 'RESTORE' | 'DELETE';
  snapshot: Fields;
  schemaVersion?: number;
  actions?: { action: string; label: string; available: boolean; reason?: string }[];
  apply?: (action: string) => unknown;
};

// A resource can retain its published version while disabled.
export function isEffectiveVersion(
  parent: { enabled: boolean; currentPublishedVersionId?: unknown },
  versionId: string,
  status: string
) {
  return parent.enabled && parent.currentPublishedVersionId === versionId && status === 'PUBLISHED';
}

function objectNode(value: unknown): value is Fields {
  return value !== null && typeof value === 'object' && !Array.isArray(value) && !isRawNumber(value);
}

function canonicalJson(value: unknown) {
  return value === undefined ? undefined : canonicalJsonSource(JSON.stringify(value));
}

// MetadataSnapshotCodec descends into matching objects. Arrays are one ordered value,
// and an absent property has no JSON text, unlike an explicit null.
function differences(left: Fields, right: Fields) {
  const changes: { path: string; beforeJson?: string; afterJson?: string }[] = [];
  function compare(path: string, before: unknown, after: unknown) {
    if (before === after) return;
    if (objectNode(before) && objectNode(after)) {
      const fields = new Set([...Object.keys(before), ...Object.keys(after)]);
      for (const field of [...fields].sort()) {
        const key = field.replace(/~/g, '~0').replace(/\//g, '~1');
        compare(
          path + '/' + key,
          Object.prototype.hasOwnProperty.call(before, field) ? before[field] : undefined,
          Object.prototype.hasOwnProperty.call(after, field) ? after[field] : undefined
        );
      }
      return;
    }
    const beforeJson = canonicalJson(before);
    const afterJson = canonicalJson(after);
    if (beforeJson !== afterJson) changes.push({ path, beforeJson, afterJson });
  }
  compare('', left, right);
  return changes;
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
    const left = find(leftId);
    const right = find(rightId);
    return {
      leftId,
      rightId,
      compatible: (left.schemaVersion ?? 1) === (right.schemaVersion ?? 1),
      differences: differences(left.snapshot, right.snapshot)
    };
  }
  if (publication === 'publication') {
    const selected = find(revisionId);
    const state = (row: Revision) => ({ revisionId, contentRevision: row.versionNo, actions: row.actions ?? [] });
    if (method === 'POST') {
      if (body.expectedContentRevision !== selected.versionNo) throw new MockFailure('版本已变更，请刷新重试', 409);
      const capability = selected.actions?.find((item) => item.action === body.action);
      if (!capability?.available || !selected.apply)
        throw new MockFailure(capability?.reason ?? '当前版本不能执行此操作');
      if (!String(body.reason ?? '').trim()) throw new MockFailure('请填写操作原因');
      const result = selected.apply(capability.action);
      const refreshed = () => state(record(source(), (row) => row.id === revisionId));
      return result instanceof Promise ? result.then(refreshed) : refreshed();
    }
    return state(selected);
  }
  if (method !== 'GET') return undefined;
  const items = revisions
    .map((item, index) => ({
      id: item.id,
      versionNo: String(item.revisionNo),
      predecessorId: item.native ? undefined : revisions[index - 1]?.id,
      identity: { ...scope, resourceType, resourceKey: decodeURIComponent(resourceKey) },
      changedBy: item.changedBy === null ? undefined : (item.changedBy ?? '1001'),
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
        canonicalJson: canonicalJsonSource(JSON.stringify(item.snapshot))
      }
    }))
    .reverse();
  // MetadataSnapshotCodec hashes the schema version, a newline and canonical UTF-8 JSON.
  // Only calculate checksums for the requested revision or visible page.
  async function withDigest(item: (typeof items)[number]) {
    const { schemaVersion, canonicalJson } = item.snapshot;
    const digest = await textChecksum(schemaVersion + '\n' + canonicalJson);
    return { ...item, snapshot: { schemaVersion, canonicalJson, digest } };
  }
  if (revisionId) return withDigest(record(items, (row) => row.id === revisionId));
  const page = pageOf(items, params);
  return Promise.all(page.items.map(withDigest)).then((items) => ({ ...page, items }));
}

export function publicationActions(draft: boolean, valid: boolean) {
  return draft
    ? [{ action: 'PUBLISH', label: '发布', available: valid, reason: valid ? undefined : '请先在编辑器中完成校验' }]
    : [];
}
