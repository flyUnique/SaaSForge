import {
  applicationResourceIdentity,
  type ApplicationResourceKey
} from '../../../packages/platform-console/src/shared/api/metadataApplicationApi';
import type { PlannedWithdrawal, Publication } from './portableResources';
import { sandboxKind } from './sandboxReleases';
import type { Installation } from './releaseInstallation';
import { digest, type createReleaseCatalog } from './releaseCatalog';
import { MockFailure, pageOf, record, type DemoRequest, type Fields } from './runtime';

function enabledImpact(current: string, proposed: string) {
  const value = (state: string) => ({ kind: 'BOOLEAN', value: JSON.parse(state).enabled });
  return { status: 'KNOWN', effects: [{ field: 'ENABLED', before: value(current), proposed: value(proposed) }] };
}
const showsEnabled = (type: string) =>
  Boolean(sandboxKind(type)) ||
  type === 'AGENT_CAPABILITY' ||
  type === 'MESSAGE_EVENT_RULE' ||
  type === 'AGENT_POLICY' ||
  type === 'AGENT_SKILL_RELEASE' ||
  type === 'AGENT_RELEASE' ||
  type === 'AI_PROMPT';
const noImpact = { status: 'NOT_APPLICABLE', effects: [] };
type Catalog = ReturnType<typeof createReleaseCatalog>;
type Prepared = Installation['prepared'][number];
type Local = ReturnType<Catalog['local']>;
type Write = ReturnType<Publication> & { resourceType: string };

async function head(entry: Prepared, local: Local) {
  const { resourceType, resourceCode, owner } = entry;
  const key = { resourceType, resourceCode, owner };
  if (!local) return { kind: 'ABSENT', key };
  const stateDigest = await digest(local.state);
  return {
    kind: 'EXISTING',
    key,
    resourceId: local.id,
    rowRevision: { kind: 'STATE_DIGEST', value: stateDigest },
    stateJson: local.state,
    stateDigest
  };
}

function boundValues(entry: Prepared, bindings: Fields[]) {
  return entry.bindingKeys.map((key) => record(bindings, (b) => b.logicalKey === key).value as Fields);
}

// Validate every target first. Generate versions only after the operator confirms the whole plan.
async function prepare(catalog: Catalog, prepared: Prepared[], bindings: Fields[]) {
  const byDigest = new Map(prepared.map((item) => [item.source.portableDigest, item]));
  const changing = new Set<string>();
  const visited = new Set<string>();
  const changes = [];
  function visit(entry: Prepared) {
    const key = entry.source.portableDigest;
    if (visited.has(key)) return;
    visited.add(key);
    for (const dependency of entry.dependencies) {
      const child = byDigest.get(dependency.portableDigest);
      if (!child) throw new MockFailure('依赖版本不在当前安装包中', 409);
      visit(child);
    }
    ordered.push(entry);
  }
  const ordered: Prepared[] = [];
  prepared.forEach(visit);
  for (const entry of ordered) {
    const { source, versionId, contentDigest, bindingDigest } = entry;
    const targets = boundValues(entry, bindings);
    const current = catalog.local(source, targets);
    const reuseDependencies = !entry.dependencies.some((dep) => changing.has(dep.portableDigest));
    const publish = catalog.publication(source, reuseDependencies, targets, entry.inputJson);
    if (publish) changing.add(source.portableDigest);
    const expectedHead = await head(entry, current);
    const plan = {
      ...expectedHead.key,
      installedVersionId: versionId,
      action: !current?.versionId ? 'PUBLISH' : publish ? 'REPLACE' : 'REUSE',
      expectedHead,
      semanticDigest: contentDigest,
      dependenciesDigest: await digest(entry.dependencies),
      bindingDigest,
      findings: [],
      runtimeImpact:
        current && showsEnabled(entry.resourceType) ? enabledImpact(current.state, entry.inputJson) : noImpact
    };
    changes.push({ entry, plan, current, publish });
  }
  return changes;
}

type Change = Awaited<ReturnType<typeof prepare>>[number];
async function applied({ entry, plan }: Change, versionId: string, local: Local) {
  const { source, resourceId, contentDigest, bindingDigest } = entry;
  const before = plan.expectedHead;
  const after = await head(entry, local ?? { id: resourceId, versionId, state: JSON.stringify({ versionId }) });
  return {
    plan,
    before,
    after,
    nativeVersion: {
      key: before.key,
      resourceId,
      source,
      versionId,
      revision: { kind: 'COUNTER', value: '1' },
      contentDigest,
      dependenciesDigest: plan.dependenciesDigest,
      bindingDigest
    }
  };
}

type ReceiptItem = Awaited<ReturnType<typeof applied>>;

export function createApplications(installations: Installation[], catalog: Catalog) {
  const { local } = catalog;
  const restorations = new Map<string, Write[]>();
  const decisions = new Map<string, { applicationId: string; operation: string; state?: string; targets: Fields[] }>();
  const keyFor = (item: Prepared) => applicationResourceIdentity(item);
  function status(item: Prepared) {
    const last = decisions.get(keyFor(item));
    if (!last) return {};
    const applicationStatus =
      last.state !== local(item.source, last.targets)?.state
        ? 'LOCAL_CHANGED'
        : last.operation === 'APPLY'
          ? 'APPLIED'
          : 'REVERTED';
    return { applicationId: last.applicationId, applicationStatus };
  }
  let seq = 4200;
  const history: {
    schemaVersion: number;
    applicationId: string;
    installationId: string;
    current: Fields & { items: ReceiptItem[] };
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
    const { installation, context, prepared, bindings, routes, verifyBindings } = record(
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
    if (installation.state !== 'READY')
      throw new MockFailure('请先完成安装', 409, 'METADATA_APPLICATION_INSTALLATION_NOT_READY');
    if (revertsApplicationId) {
      if (
        entries.some((entry) => entry.current.revertsApplicationId === id) ||
        entries.find((entry) => entry.applicationId === id)?.current.operation !== 'APPLY'
      )
        throw new MockFailure('该记录已撤回', 409, 'METADATA_APPLICATION_ALREADY_REVERTED');
      if (entries[0]?.applicationId !== id)
        throw new MockFailure('存在后续发布记录', 409, 'METADATA_APPLICATION_SUPERSEDED');
    } else if (entries[0]?.current.operation === 'APPLY') throw new MockFailure('该记录已更新，请重新选择', 409);
    if (
      revertsApplicationId &&
      prepared.some((item) => {
        const current = status(item);
        return current.applicationId !== revertsApplicationId || current.applicationStatus !== 'APPLIED';
      })
    )
      throw new MockFailure('本地资源已变化，请重新核对版本', 409, 'METADATA_APPLICATION_HEAD_CHANGED');
    const scope = { installationId, operation, revertsApplicationId };
    if (!revertsApplicationId) verifyBindings();
    else {
      // Only versions this receipt actually wrote are withdrawn, in reverse dependency order.
      const writes = restorations.get(revertsApplicationId) ?? [];
      const withdraws: PlannedWithdrawal = (type, id) =>
        writes.some((write) => write.resourceType === type && write.versionId === id);
      for (const write of writes) write.verifyRestore?.(withdraws);
    }
    const changes = revertsApplicationId ? [] : await prepare(catalog, prepared, bindings);
    const original = revertsApplicationId ? entries[0].current.items : [];
    const plans = changes.map((change) => change.plan);
    const routeVersions = routes.map((r) => r.revision());
    const boundLocal = (item: Prepared) => local(item.source, boundValues(item, bindings));
    const currentHeads = () => prepared.map((item) => boundLocal(item)?.state);
    const heads = currentHeads();
    const previewDigest = (previewId: string, expiresAt: string) =>
      digest({ scope, plans, original, routeVersions, heads, previewId, expiresAt });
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
        items: plans,
        reverts: [...original].reverse().map((item) => ({
          applied: item,
          expectedCurrent: item.after,
          restoreTarget: item.before,
          withdrawsCurrent: item.plan.action !== 'REUSE',
          restorationDigest: hash,
          findings: [],
          runtimeImpact:
            showsEnabled(item.plan.resourceType) && item.after.stateJson && item.before.stateJson
              ? enabledImpact(item.after.stateJson, item.before.stateJson)
              : noImpact,
          restoredDependencies: []
        }))
      };
    }
    const previewId = String(body.previewId);
    const preview = previews.get(previewId);
    if (
      !preview ||
      body.digest !== preview.digest ||
      preview.digest !== (await previewDigest(previewId, preview.expiresAt)) ||
      preview.versionNo !== installation.versionNo ||
      JSON.stringify(heads) !== JSON.stringify(currentHeads()) ||
      JSON.stringify(routeVersions) !== JSON.stringify(routes.map((r) => r.revision())) ||
      Date.parse(preview.expiresAt) <= Date.now()
    )
      throw new MockFailure('应用预览已失效，请重新预览', 409, 'METADATA_APPLICATION_PREVIEW_EXPIRED');

    if (!revertsApplicationId) verifyBindings();
    const replacements = plans
      .filter((plan) => plan.action === 'REPLACE')
      .map(applicationResourceIdentity)
      .sort();
    const confirmed = (body.confirmedReplacements as ApplicationResourceKey[]).map(applicationResourceIdentity).sort();
    if (JSON.stringify(replacements) !== JSON.stringify(confirmed)) throw new MockFailure('请逐项确认需要替换的资源');

    const applicationId = String(++seq);
    let items: ReceiptItem[];
    if (revertsApplicationId) {
      const writes = restorations.get(revertsApplicationId) ?? [];
      for (const write of [...writes].reverse()) write.restore();
      restorations.delete(revertsApplicationId);
      items = [...original].reverse().map((item) => ({ ...item, before: item.after, after: item.before }));
    } else {
      const writes = new Map<string, Write>();
      const versions = new Map<string, string>();
      const pending = changes.map((change) => {
        const { entry, current, publish } = change;
        const write = publish?.((resourceType, version, code, scope) => {
          const ref = record(
            entry.dependencies,
            (item) =>
              item.key.resourceType === resourceType &&
              item.version === version &&
              (!code || item.key.resourceCode === code) &&
              (!scope || item.key.metadataScope === scope)
          );
          const selected = versions.get(ref.portableDigest);
          if (!selected) throw new MockFailure('依赖发布版本不可用', 409);
          return selected;
        });
        if (write) writes.set(entry.source.portableDigest, { ...write, resourceType: entry.resourceType });
        const versionId = write?.versionId ?? current?.versionId ?? entry.versionId;
        versions.set(entry.source.portableDigest, versionId);
        return applied(change, versionId, boundLocal(entry));
      });
      restorations.set(applicationId, [...writes.values()]);
      items = await Promise.all(pending);
    }
    const current = {
      ...scope,
      applicationId,
      requestDigest: preview.digest,
      appliedAt: new Date().toISOString(),
      appliedBy: '1001',
      reason: body.reason,
      items
    };
    routes.forEach((route) => route.nativeCurrent(current));
    history.unshift({ ...current, current, schemaVersion: 2, key: body.idempotencyKey });
    prepared.forEach((item) =>
      decisions.set(keyFor(item), {
        applicationId,
        operation,
        state: boundLocal(item)?.state,
        targets: boundValues(item, bindings)
      })
    );
    context.releaseCompleted = true;
    installation.versionNo = String(Number(installation.versionNo) + 1);
    installation.publicationStatus = revertsApplicationId ? 'FORMAL_REVERTED' : 'FORMAL_APPLIED';
    installation.pendingPublicationRevision = false;
    return current;
  }
  return { handle, status };
}
