import type { ArtifactRef } from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import type { PublicationAccess } from './intelligencePublication';
import type { ReleasePort, ReleaseSource } from './portableResources';
import { canonicalChecksum, MockFailure, record } from './runtime';
import type { WorkflowCatalog } from './workflowApplication';
import { validation } from './workflowDesigner';
import type { Template } from './workflowFixtures';
import { archiveWorkflow, publishWorkflow } from './workflows';

const type = 'WORKFLOW_TEMPLATE';

function owner(scope: string): Template['metadataScope'] {
  if (scope !== 'APP' && scope !== 'TENANT') throw new MockFailure('请选择模板范围');
  return scope;
}

function content({ flowCode, flowName, nodes, graphDefinition }: Template) {
  return { flowCode, flowName, serviceScope: null, nodes, templateConfig: {}, graphDefinition, description: null };
}

export function createWorkflowReleases(catalog: WorkflowCatalog, canPublish: PublicationAccess): ReleasePort {
  const sealed = new Map<string, { candidate: Template; baseline: string; source: string }>();
  const canRead = (scope: string) => canPublish('workflow:template:edit', owner(scope) === 'APP');
  const requirePublish = (scope: string) => {
    if (!canPublish('workflow:template:publish', owner(scope) === 'APP'))
      throw new MockFailure('缺少工作流模板发布权限', 403);
  };
  const templates = (scope: string) => (owner(scope) === 'APP' ? catalog.shared : catalog.owned);
  function sources(_: string, scope: string) {
    if (!canRead(scope)) return [];
    const result = new Map<string, ReleaseSource>();
    for (const item of templates(scope)) {
      const { id, flowCode: code, flowName: label, status: lifecycle, version } = item;
      if (!result.has(code)) result.set(code, { id, code, label, versions: [] });
      if (item.publishedAt && lifecycle !== 'DRAFT')
        result.get(code)!.versions.push({ id, revision: String(version), lifecycle });
    }
    return [...result.values()];
  }
  const exportVersion: ReleasePort['exportVersion'] = async ({
    metadataScope: scope,
    resourceCode,
    localVersionId
  }) => {
    if (!canRead(scope)) throw new MockFailure('缺少工作流模板读取权限', 403);
    const item = record(templates(scope), (row) => row.flowCode === resourceCode && row.id === localVersionId);
    if (!item.publishedAt || item.status === 'DRAFT') throw new MockFailure('未发布的工作流模板不能打包', 409);
    return {
      version: String(item.version),
      payloadJson: JSON.stringify(content(item)),
      capabilities: [
        {
          kind: 'WORKFLOW_RUNTIME',
          code: 'GRAPH',
          contractVersion: '1',
          contractDigest: await canonicalChecksum({
            schemaVersion: 1,
            execution: 'GRAPH',
            compilation: 'TARGET_NATIVE',
            candidate: 'SEALED'
          })
        }
      ]
    };
  };
  function local({ key }: ArtifactRef) {
    const scope = owner(key.metadataScope);
    const rows = templates(scope).filter((row) => row.flowCode === key.resourceCode);
    const first = rows.at(-1);
    if (!first) return;
    const current = rows.find((row) => row.status === 'PUBLISHED');
    return {
      id: first.id,
      versionId: current?.id,
      state: JSON.stringify({
        enabled: !!current,
        latest: catalog.latestVersion(scope, key.resourceCode),
        rows: rows.map(({ id, revision, status }) => ({ id, revision, status }))
      })
    };
  }
  // WorkflowTemplateInstallationService seals and compiles a private candidate during install.
  // A later edit consumes a different number and invalidates this baseline.
  function sealCandidate(ref: ArtifactRef, input: string) {
    const metadataScope = owner(ref.key.metadataScope);
    requirePublish(metadataScope);
    const { flowCode, flowName, nodes, graphDefinition } = JSON.parse(input) as ReturnType<typeof content>;
    if (flowCode !== ref.key.resourceCode) throw new MockFailure('工作流模板编码不匹配');
    const draft = { metadataScope, flowCode, flowName, nodes, graphDefinition, flowMode: 'GRAPH' as const };
    const { errors } = validation(draft);
    if (errors.length) throw new MockFailure(errors[0].message);
    const id = catalog.next(),
      version = catalog.reserveVersion(metadataScope, flowCode);
    const candidate: Template = {
      ...draft,
      id,
      version,
      revision: '1',
      status: 'DRAFT',
      updatedAt: new Date().toISOString()
    };
    sealed.set(id, { candidate, baseline: local(ref)?.state ?? '', source: ref.portableDigest });
    return id;
  }
  const publication: ReleasePort['publication'] = (ref, input, _bindings, _reuse, candidateId) => {
    requirePublish(ref.key.metadataScope);
    const entry = candidateId && sealed.get(candidateId);
    if (
      !entry ||
      entry.source !== ref.portableDigest ||
      entry.baseline !== local(ref)?.state ||
      JSON.stringify(content(entry.candidate)) !== input
    )
      throw new MockFailure('工作流模板在安装后已变化', 409, 'WORKFLOW_INSTALLATION_CHANGED');
    const { candidate } = entry;
    return () => {
      publishWorkflow(candidate);
      templates(candidate.metadataScope).unshift(candidate);
      sealed.delete(candidate.id);
      return {
        versionId: candidate.id,
        verifyRestore(_withdraws, committing) {
          requirePublish(candidate.metadataScope);
          if (committing && catalog.hasActive(candidate))
            throw new MockFailure('该版本仍有运行中的工作流', 409, 'WORKFLOW_TEMPLATE_IN_USE');
        },
        restore: () => archiveWorkflow(catalog, candidate)
      };
    };
  };
  return { types: [type], canRead, sources, exportVersion, local, sealCandidate, publication };
}
