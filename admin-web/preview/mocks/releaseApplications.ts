import type { Installation } from './releaseInstallation';
import { digest, type createReleaseCatalog } from './releaseCatalog';
import { MockFailure, pageOf, record, type DemoRequest, type Fields } from './runtime';

const noImpact = { status: 'NOT_APPLICABLE', effects: [] };
type Prepared = Installation['prepared'][number];
function applied(entry: Prepared) {
  const { resourceType, resourceCode, owner, resourceId, versionId, source, contentDigest, bindingDigest } = entry;
  const key = { resourceType, resourceCode, owner };
  const before = { kind: 'ABSENT', key };
  const revision = { kind: 'COUNTER', value: '1' };
  const after = {
    kind: 'EXISTING',
    key,
    resourceId,
    rowRevision: revision,
    stateJson: JSON.stringify({ versionId }),
    stateDigest: contentDigest
  };
  const plan = {
    ...key,
    installedVersionId: versionId,
    action: 'PUBLISH',
    expectedHead: before,
    semanticDigest: contentDigest,
    dependenciesDigest: contentDigest,
    bindingDigest,
    findings: [],
    runtimeImpact: noImpact
  };
  return {
    plan,
    before,
    after,
    nativeVersion: {
      key,
      resourceId,
      source,
      versionId,
      revision,
      contentDigest,
      dependenciesDigest: contentDigest,
      bindingDigest
    }
  };
}
export function createApplications(
  installations: Installation[],
  local: ReturnType<typeof createReleaseCatalog>['local']
) {
  const decisions = new Map<string, { applicationId: string; operation: string; state?: string }>();
  const keyFor = (item: Prepared) => item.resourceType + ':' + item.resourceId;
  function status(item: Prepared) {
    const last = decisions.get(keyFor(item));
    if (!last) return {};
    const applicationStatus =
      last.state !== local(item.source)?.state ? 'LOCAL_CHANGED' : last.operation === 'APPLY' ? 'APPLIED' : 'REVERTED';
    return { applicationId: last.applicationId, applicationStatus };
  }
  let seq = 4200;
  const history: {
    schemaVersion: number;
    applicationId: string;
    installationId: string;
    current: Fields;
    key: unknown;
  }[] = [];
  const previews = new Map<
    string,
    { digest: string; installationId: string; versionNo: string; revertsApplicationId?: string; expiresAt: string }
  >();
  async function handle({ path, method, params, body }: DemoRequest) {
    const [, , area, id, action] = path.split('/');
    const revertsApplicationId = area === 'applications' ? id : undefined;
    const installationId = revertsApplicationId ? record(history, (h) => h.applicationId === id).installationId : id;
    const { installation, context, prepared, routes } = record(
      installations,
      (i) => i.installation.installationId === installationId
    );
    const entries = history.filter((h) => h.installationId === installationId);
    if (method === 'GET')
      return pageOf(
        entries.filter((h) => !params.get('idempotencyKey') || params.get('idempotencyKey') === h.key),
        params
      );
    const existing = entries.find((e) => e.key === body.idempotencyKey);
    if (existing) return existing.current;
    const operation = revertsApplicationId ? 'REVERT' : 'APPLY';
    if (installation.state !== 'READY') throw new MockFailure('请先完成安装');
    if (revertsApplicationId ? entries[0]?.applicationId !== id : entries[0]?.current.operation === 'APPLY')
      throw new MockFailure('该记录已更新，请重新选择', 409);
    if (
      revertsApplicationId &&
      prepared.some((item) => {
        const current = status(item);
        return current.applicationId !== revertsApplicationId || current.applicationStatus !== 'APPLIED';
      })
    )
      throw new MockFailure('本地资源已变化，请重新核对版本', 409);
    const scope = { installationId, operation, revertsApplicationId };
    const items = prepared.map(applied);
    const routeVersions = routes.map((r) => r.revision());
    const heads = prepared.map((item) => local(item.source)?.state);
    const previewDigest = (previewId: string, expiresAt: string) =>
      digest({ scope, items, routeVersions, heads, previewId, expiresAt });
    if (action.endsWith('previews')) {
      const previewId = String(++seq),
        expiresAt = new Date(Date.now() + 600_000).toISOString();
      const hash = await previewDigest(previewId, expiresAt);
      previews.set(previewId, { ...scope, digest: hash, versionNo: installation.versionNo, expiresAt });
      return {
        ...scope,
        schemaVersion: 2,
        previewId,
        digest: hash,
        expiresAt,
        routeVersions,
        items: revertsApplicationId ? [] : items.map((i) => i.plan),
        reverts: revertsApplicationId
          ? items.map((item) => ({
              applied: item,
              expectedCurrent: item.after,
              restoreTarget: item.before,
              withdrawsCurrent: true,
              restorationDigest: hash,
              findings: [],
              runtimeImpact: noImpact,
              restoredDependencies: []
            }))
          : []
      };
    }
    const previewId = String(body.previewId);
    const preview = previews.get(previewId);
    if (
      !preview ||
      body.digest !== preview.digest ||
      preview.digest !== (await previewDigest(previewId, preview.expiresAt)) ||
      preview.versionNo !== installation.versionNo ||
      Date.parse(preview.expiresAt) <= Date.now()
    )
      throw new MockFailure('应用预览已失效，请重新预览', 409);
    const applicationId = String(++seq);
    const current = {
      ...scope,
      applicationId,
      requestDigest: preview.digest,
      appliedAt: new Date().toISOString(),
      appliedBy: '1001',
      reason: body.reason,
      items: revertsApplicationId ? items.map((item) => ({ ...item, before: item.after, after: item.before })) : items
    };
    history.unshift({ ...current, current, schemaVersion: 2, key: body.idempotencyKey });
    prepared.forEach((item, i) => decisions.set(keyFor(item), { applicationId, operation, state: heads[i] }));
    context.releaseCompleted = true;
    installation.versionNo = String(Number(installation.versionNo) + 1);
    installation.publicationStatus = revertsApplicationId ? 'FORMAL_REVERTED' : 'FORMAL_APPLIED';
    installation.pendingPublicationRevision = false;
    return current;
  }
  return { handle, status };
}
