import { boundValues, dependencyOrder } from './portableResources';
import type { Enqueue } from './operations';
import { digest, type ReleaseBundle, type createReleaseCatalog } from './releaseCatalog';
import { advance, MockFailure, pageOf, record, type DemoRequest, type Fields } from './runtime';
import type { ArtifactRef } from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import { canonicalJsonSource } from '../../../packages/platform-console/src/shared/utils/canonicalJsonValue';
import { parseMetadataOwner } from '../../../packages/platform-console/src/shared/api/metadataOwnerContract';
import { createReleaseRouting } from './releaseRouting';

export function metadataOwner(source: ArtifactRef, tenantId: string, appId: string) {
  const scope = source.key.metadataScope;
  return parseMetadataOwner({
    scope,
    appId: scope === 'GLOBAL' ? null : appId,
    tenantId: scope === 'TENANT' ? tenantId : null
  });
}

export function receive(
  bundle: ReleaseBundle,
  installationId: string,
  tenantId: string,
  enqueue: Enqueue,
  catalog: ReturnType<typeof createReleaseCatalog>
) {
  const { local, bindingCandidates } = catalog;
  const roots = bundle.roots.map(({ key, originDomain, version }) => ({ ...key, originDomain, version }));
  const installation = {
    installationId,
    bundleId: bundle.bundleId,
    roots,
    planRevision: '0',
    planDigest: null as string | null,
    contentDigest: bundle.bundleDigest,
    bindingSetDigest: bundle.bundleDigest,
    versionNo: '1',
    state: 'RECEIVED',
    publicationStatus: 'NOT_INSTALLED',
    pendingPublicationRevision: false
  };
  const requirements = bundle.bundle.artifacts.flatMap((a) => a.environmentRequirements);
  const environmentRequirements = [...new Map(requirements.map((item) => [item.logicalKey, item])).values()];
  const bindings: Fields[] = [];
  const context = { installation, environmentRequirements, roots, releaseCompleted: false };
  const candidateFor = (requirement: (typeof environmentRequirements)[number], value: unknown) => {
    const expected = canonicalJsonSource(JSON.stringify(value));
    return bindingCandidates(requirement).find(
      (candidate) => canonicalJsonSource(JSON.stringify(candidate.value)) === expected
    );
  };
  function bindingIssue(requirement: (typeof environmentRequirements)[number]) {
    const binding = bindings.find((row) => row.logicalKey === requirement.logicalKey);
    if (!binding) return 'BINDING_REQUIRED';
    // A data source uses a sealed configuration revision, checked by its own candidate review.
    if (requirement.kind === 'EXCHANGE_DATA_SOURCE') return;
    const selected = candidateFor(requirement, binding.value);
    if (selected?.targetConfigRevision === binding.targetConfigRevision) return;
    if (requirement.kind.startsWith('SIGNING_'))
      return selected ? 'RELEASE_TARGET_SIGNING_CHANGED' : 'RELEASE_TARGET_SIGNING_UNAVAILABLE';
    if (requirement.kind === 'MODEL_PROFILE') return 'RELEASE_TARGET_MODEL_CHANGED';
    return requirement.kind === 'SANDBOX_ROUTE'
      ? 'SANDBOX_ROUTE_BINDING_UNAVAILABLE'
      : 'RELEASE_TARGET_BINDING_CHANGED';
  }
  // The directory includes managed profiles, but both native publication contracts
  // accept deployment models only. A package with dependencies is checked at preparation.
  function invalidModelTargets(withDependencies: boolean) {
    const managed = new Set(
      bindings
        .filter(({ value }) => {
          const model = value as Fields;
          return model.kind === 'MODEL_PROFILE' && (model.owner as Fields).scope !== 'GLOBAL';
        })
        .map((row) => row.logicalKey)
    );
    return prepared.filter(
      (item) =>
        Boolean(item.dependencies.length) === withDependencies && item.bindingKeys.some((key) => managed.has(key))
    );
  }
  function verifyBindings() {
    for (const requirement of environmentRequirements) {
      const issue = bindingIssue(requirement);
      if (issue)
        throw new MockFailure(
          issue === 'SANDBOX_ROUTE_BINDING_UNAVAILABLE'
            ? '沙箱执行路由已变化，请重新绑定并预检'
            : '目标资源已变化，请重新绑定并预检',
          409,
          issue
        );
    }
  }
  const prepared = bundle.bundle.artifacts.map(
    ({ ref, payloadJson, dependencies, environmentRequirements: required }, i) => {
      const { resourceType, resourceCode } = ref.key;
      const owner = metadataOwner(ref, tenantId, catalog.appId);
      const resourceId = local(ref)?.id ?? String(7000 + i),
        versionId =
          resourceType === 'REPORT_VERSION' ? catalog.reserveReportVersion() : installationId + String(100 + i);
      const review = { state: 'NOT_SUBMITTED' };
      return {
        resourceType,
        resourceCode,
        resourceId,
        versionId,
        owner,
        source: ref,
        dependencies,
        bindingKeys: required.map((requirement) => requirement.logicalKey),
        review,
        inputJson: payloadJson,
        createdBy: '1002',
        lastEditedBy: '1002',
        createdAt: new Date().toISOString(),
        subjectDigest: ref.portableDigest,
        contentDigest: ref.portableDigest,
        bindingDigest: installation.bindingSetDigest,
        validationExpiresAt: ''
      };
    }
  );
  const rootDigests = new Set(bundle.roots.map((ref) => ref.portableDigest));
  const rootItems = prepared.filter((item) => rootDigests.has(item.source.portableDigest));
  const routes = rootItems
    .filter((item) => item.resourceType === 'REPORT_VERSION')
    .map((entry) => createReleaseRouting(installation, entry, tenantId, catalog));
  const candidates = rootItems.filter((item) => item.resourceType.startsWith('EXCHANGE_'));
  function candidateView(candidate: (typeof candidates)[number]) {
    const valid = Date.parse(candidate.validationExpiresAt) > Date.now();
    return {
      ...candidate,
      validationState: valid ? 'VALID' : 'EXPIRED',
      canSubmit: valid && candidate.review.state === 'NOT_SUBMITTED',
      canReview: false,
      canOverride: candidate.review.state === 'PENDING'
    };
  }
  const jobs = new Map<unknown, Fields>();
  let hasSuccessfulSteps = false;
  function transition(state: string) {
    installation.state = state;
    installation.versionNo = String(Number(installation.versionNo) + 1);
  }
  async function handle({ path, params, body, method }: DemoRequest) {
    const [, , , , action, id, operation] = path.split('/');
    if (!action) return installation;
    if (action === 'activation-context')
      return { ...context, routes: installation.state === 'READY' ? routes.map((route) => route.target()) : [] };
    if (action === 'binding-candidates') {
      const search = params.get('search')?.trim().toLowerCase() ?? '';
      const requirement = record(environmentRequirements, (row) => row.logicalKey === params.get('logicalKey'));
      const items = bindingCandidates(requirement).filter((c) => c.label.toLowerCase().includes(search));
      const offset = Number(params.get('offset') ?? 0);
      const end = offset + Number(params.get('limit') ?? 20);
      return { items: items.slice(offset, end), nextOffset: end < items.length ? end : null };
    }
    if (action === 'bindings') {
      if (method === 'GET') return bindings;
      const requirement = record(environmentRequirements, (row) => row.logicalKey === body.logicalKey);
      const selected = candidateFor(requirement, body.value);
      if (!selected) {
        if (requirement.kind === 'SANDBOX_ROUTE')
          throw new MockFailure('执行路由不可用，请重新选择', 409, 'SANDBOX_ROUTE_BINDING_UNAVAILABLE');
        if (requirement.kind !== 'EXCHANGE_DATA_SOURCE')
          throw new MockFailure('目标资源不可用，请刷新候选后重新选择', 409, 'RELEASE_TARGET_BINDING_CHANGED');
        throw new MockFailure('数据源修订不可用，请重新匹配', 409, 'DATA_SOURCE_CONFIG_REVISION_INVALID');
      }
      const existing = bindings.find((row) => row.logicalKey === body.logicalKey);
      const revision = advance(String(existing?.revision ?? '0'), body.expectedRevision);
      const binding = {
        installationId,
        logicalKey: body.logicalKey,
        bindingId: existing?.bindingId ?? String(bindings.length + 1),
        revision,
        newVariant: false,
        value: selected.value,
        targetConfigRevision: selected.targetConfigRevision,
        bindingDigest: bundle.bundleDigest,
        targetEvidenceDigest: bundle.bundleDigest
      };

      if (existing) Object.assign(existing, binding);
      else bindings.push(binding);
      transition('RECEIVED');
      return digest(bindings).then((hash) => {
        installation.bindingSetDigest = hash;
        return binding;
      });
    }
    if (action === 'preflight') {
      if (['INSTALLING', 'READY'].includes(installation.state)) throw new MockFailure('此安装计划已锁定', 409);
      const issues = environmentRequirements.flatMap((requirement) => {
        const code = bindingIssue(requirement);
        return code ? [{ code, resourceKey: requirement.logicalKey, fieldPath: 'value' }] : [];
      });
      if (!issues.length)
        for (const { resourceType } of invalidModelTargets(false)) {
          issues.push({ code: resourceType + '_TARGET_INVALID', resourceKey: resourceType, fieldPath: '$.payload' });
        }
      installation.planRevision = advance(installation.planRevision, installation.planRevision);
      // A new plan owns new candidates. Continuing the same plan keeps its review.
      for (const item of prepared) item.bindingDigest = installation.bindingSetDigest;
      for (const [index, candidate] of candidates.entries()) {
        candidate.versionId = installationId + String(100 + index) + installation.planRevision;
        candidate.review = { state: 'NOT_SUBMITTED' };
        candidate.validationExpiresAt = '';
        if (!issues.length) {
          const artifact = record(
            bundle.bundle.artifacts,
            ({ ref }) => ref.portableDigest === candidate.source.portableDigest
          );
          const binding = bindings.find((item) => item.logicalKey === candidate.bindingKeys[0])?.value as
            | Fields
            | undefined;
          candidate.inputJson = await catalog.exchangeReview(
            candidate.resourceType,
            candidate.source.version,
            artifact.payloadJson,
            binding
          );
        }
        candidate.subjectDigest = await digest([
          candidate.versionId,
          candidate.contentDigest,
          candidate.bindingDigest,
          candidate.inputJson
        ]);
      }
      transition(
        !issues.length
          ? 'READY_TO_INSTALL'
          : issues.some((issue) => issue.code.includes('BINDING'))
            ? 'BINDING_REQUIRED'
            : 'BLOCKED'
      );
      return digest([installation.planRevision, installation.bindingSetDigest]).then((hash) => {
        installation.planDigest = hash;
        return { ...installation, validationReport: { issues, evidenceDigest: hash } };
      });
    }
    if (action === 'exchange-candidates') {
      const installed = candidates.filter((candidate) => candidate.validationExpiresAt);
      if (!id) return { installationId, ...pageOf(installed.map(candidateView), params) };
      const candidate = record(installed, (c) => c.versionId === id);
      if (candidate.subjectDigest !== body.subjectDigest) throw new MockFailure('审核内容已变化');
      const submit = operation === 'submissions',
        now = new Date().toISOString();
      if (submit ? candidate.review.state !== 'NOT_SUBMITTED' : candidate.review.state !== 'PENDING')
        throw new MockFailure('审核状态已变化', 409);
      if ((submit || body.outcome === 'APPROVED') && candidateView(candidate).validationState !== 'VALID')
        throw new MockFailure('目标校验已过期，请重新校验并继续安装', 409);
      if (!submit && (!body.superAdministratorOverride || !String(body.reason ?? '').trim()))
        throw new MockFailure('提交人必须使用超级管理员审核例外并填写原因');
      Object.assign(
        candidate.review,
        submit
          ? { state: 'PENDING', submittedBy: '1001', submittedAt: now }
          : {
              state: body.outcome,
              reviewedBy: '1001',
              reviewedAt: now,
              authority: body.superAdministratorOverride ? 'SUPER_ADMIN_OVERRIDE' : 'ORDINARY',
              reason: body.reason
            }
      );
      return candidateView(candidate);
    }
    if (action === 'install') {
      if (jobs.has(body.idempotencyKey)) return jobs.get(body.idempotencyKey);
      verifyBindings();
      if (
        !['READY_TO_INSTALL', 'APPROVAL_REQUIRED'].includes(installation.state) ||
        installation.planRevision !== body.planRevision
      )
        throw new MockFailure('请重新检查安装计划', 409);
      const invalid = invalidModelTargets(true);
      const failed = invalid.length > 0;
      if (!failed && !hasSuccessfulSteps) {
        for (const item of dependencyOrder(prepared)) {
          const id = await catalog.sealCandidate(item.source, item.inputJson, {
            bindings: boundValues(item, bindings),
            dependencies: item.dependencies.map((ref) =>
              record(prepared, (child) => child.source.portableDigest === ref.portableDigest)
            )
          });
          if (id) item.versionId = id;
        }
      }
      const completedResources = failed
        ? prepared.filter((entry) => !entry.dependencies.length).length
        : prepared.length;
      if (completedResources > 0) hasSuccessfulSteps = true;
      const expiresAt = new Date(Date.now() + 600_000).toISOString();
      for (const candidate of candidates) candidate.validationExpiresAt = expiresAt;
      const rejected = candidates.some((c) => c.review.state === 'REJECTED');
      const pending = candidates.some((c) => c.review.state !== 'APPROVED');
      if (!failed && !pending && !rejected) routes.forEach((route) => route.seal());
      transition(failed ? 'FAILED' : rejected ? 'BLOCKED' : pending ? 'APPROVAL_REQUIRED' : 'READY');
      if (!failed && !pending)
        installation.publicationStatus = routes.length ? 'PENDING_ACTIVATION' : 'PENDING_APPLICATION';
      const { planRevision, state } = installation;
      const job = enqueue(
        'METADATA_RELEASE_INSTALL',
        'METADATA_RELEASE_INSTALLATION',
        installationId,
        {
          installationId,
          planRevision,
          state,
          completedResources,
          totalResources: prepared.length,
          ...(failed ? { issues: invalid.map(({ resourceType }) => resourceType + '_TARGET_INVALID') } : {})
        },
        failed ? 'FAILED' : 'SUCCEEDED',
        { planRevision }
      );
      const receipt = { installationId, jobId: job.jobId, status: job.status };
      jobs.set(body.idempotencyKey, receipt);
      return receipt;
    }
  }
  const requiresVariant = () =>
    installation.state === 'INSTALLING' || installation.state === 'READY' || hasSuccessfulSteps;
  return { handle, installation, context, prepared, routes, bindings, verifyBindings, requiresVariant };
}
export type Installation = ReturnType<typeof receive>;
