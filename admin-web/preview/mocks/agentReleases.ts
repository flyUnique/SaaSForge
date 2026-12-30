import type { ArtifactRef } from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import { canonicalJsonSource } from '../../../packages/platform-console/src/shared/utils/canonicalJsonValue';
import { now, type AgentCatalog, type AgentItem } from './agentCatalog';
import { capabilityBindingsAvailable, skillBindingsAvailable } from './agentDependencies';
import type { createAgentPolicies } from './agentPolicies';
import { agentReleaseReferences, type AgentReferences } from './agentReleaseReferences';
import type { createAgentRuns } from './agentRuns';
import { versionReferences } from './agentVersionImpacts';
import type { createModelBindings } from './modelBindings';
import type { ReleasePort, ResolveVersion } from './portableResources';
import { contentDigest, MockFailure, nextRevision, record, type Fields } from './runtime';

const type = 'AGENT_RELEASE';
const canonical = (value: unknown) => canonicalJsonSource(JSON.stringify(value));
type Material = {
  name: unknown;
  description: unknown;
  content: Fields;
  dependencies: AgentReferences;
  limits: Fields[];
};

export function createAgentReleases(
  catalog: AgentCatalog,
  models: ReturnType<typeof createModelBindings>,
  runs: ReturnType<typeof createAgentRuns>,
  policies: ReturnType<typeof createAgentPolicies>
): ReleasePort {
  const graph = agentReleaseReferences(catalog);
  function allowed(scope: string, action: string) {
    return (scope !== 'APP' || catalog.isPlatformAdmin()) && catalog.canPublish('agent:definition:' + action, false);
  }
  function requireAccess(scope: string, publishing = false) {
    if (!allowed(scope, 'read') || !allowed(scope, 'manage') || (publishing && !allowed(scope, 'publish')))
      throw new MockFailure('缺少 Agent 定义管理或发布权限', 403);
  }
  function find(scope: string, code: string) {
    return record(catalog.owned(scope).definitions, (entry) => entry.definition.code === code);
  }
  const sources: ReleasePort['sources'] = (_, scope) => {
    if (!allowed(scope, 'read')) return [];
    return catalog.owned(scope).definitions.map(({ definition, releases }) => ({
      id: String(definition.definitionId),
      code: String(definition.code),
      label: String(definition.name),
      versions: releases.map((row) => ({
        id: String(row.releaseId),
        revision: String(row.releaseNo),
        lifecycle: String(row.status)
      }))
    }));
  };
  function validate(row: Fields) {
    if (
      !capabilityBindingsAvailable(catalog, row.metadataScope, row.capabilityBindings) ||
      !skillBindingsAvailable(catalog, row.metadataScope, row.skillBindings)
    )
      throw new MockFailure('Agent 引用的 Skill 或能力已不可用', 409);
  }
  function material(item: AgentItem, row: Fields): Material {
    const value = item.contents.get(String(row.releaseId));
    if (!value) throw new MockFailure('Agent 发布内容已不可用', 409);
    const { skillBindings, capabilityBindings, ...content } = value;
    const capabilities = capabilityBindings as Fields[];
    return {
      name: item.definition.name,
      description: item.definition.description ?? null,
      content,
      dependencies: graph.references(skillBindings as Fields[], capabilities),
      limits: capabilities.map(({ riskLevel, minimumApprovalMode }) => ({ riskLevel, minimumApprovalMode }))
    };
  }
  const exportVersion: ReleasePort['exportVersion'] = async (root) => {
    requireAccess(root.metadataScope);
    const item = find(root.metadataScope, root.resourceCode);
    const row = record(
      item.releases,
      (entry) => entry.releaseId === root.localVersionId && ['ACTIVE', 'RETIRED'].includes(String(entry.status))
    );
    validate(row);
    const source = material(item, row);
    const { modelProfileCode, ...content } = source.content;
    const required = [
      'MULTI_MESSAGE',
      'NATIVE_TOOL_CALLING',
      'STRUCTURED_OUTPUT',
      ...((content.requiredProviderCapabilities ?? []) as string[])
    ];
    const portable = { ...source, content };
    return {
      version: String(row.releaseNo),
      dependencies: graph.dependencies(root, source.dependencies),
      requirements: [models.requirement('agent.release.model', modelProfileCode, required)],
      payloadJson: JSON.stringify({
        code: root.resourceCode,
        enabled: true,
        portable,
        contentHash: await contentDigest(portable)
      })
    };
  };
  function inspect({ key }: ArtifactRef) {
    const item = find(key.metadataScope, key.resourceCode);
    const current = item.releases.find((row) => row.status === 'ACTIVE');
    return { item, current, definition: item.definition };
  }
  function local(ref: ArtifactRef) {
    const { item, current, definition } = inspect(ref);
    return {
      id: String(definition.definitionId),
      versionId: current && String(current.releaseId),
      state: JSON.stringify({
        enabled: !!current && definition.status === 'ACTIVE',
        revision: definition.versionNo,
        selected: current?.releaseId,
        versions: item.releases.map((row) => [row.releaseId, row.versionNo, row.status])
      })
    };
  }
  function native(data: Material, resolve: ResolveVersion) {
    const { skills, capabilities } = graph.native(data.dependencies, resolve);
    const skillBindings = skills.map(({ skillReleaseId, skillCode, releaseNo }) => {
      const { contentHash } = record(
        catalog.skills.flatMap((entry) => entry.releases),
        (row) => row.releaseId === skillReleaseId
      );
      return { skillReleaseId, skillRef: { skillCode, releaseNo }, contentHash };
    });
    const capabilityBindings = capabilities.map(
      ({ capabilityVersionId, capabilityCode, capabilityVersion }, index) => ({
        capabilityVersionId,
        capabilityRef: { capabilityCode, capabilityVersion },
        ...data.limits[index]
      })
    );
    return { ...data.content, skillBindings, capabilityBindings };
  }
  const publication: ReleasePort['publication'] = (ref, input, bindings, reuseDependencies) => {
    const scope = ref.key.metadataScope;
    requireAccess(scope, true);
    const { item, current, definition } = inspect(ref);
    const { code, portable, contentHash } = JSON.parse(input);
    if (code !== definition.code || definition.status !== 'ACTIVE')
      throw new MockFailure('Agent 定义已变化或停用', 409);
    const model = record(bindings, (b) => b.kind === 'MODEL_PROFILE' && (b.owner as Fields).scope === 'GLOBAL');
    const proposed: Material = portable;
    proposed.content.modelProfileCode = models.profileFor(model.code).code;
    const before = current && material(item, current);
    if (before && reuseDependencies && canonical(before) === canonical(proposed)) return;
    function append(data: Material, content: Fields, hash: string) {
      Object.assign(definition, { name: data.name, description: data.description });
      // Native publication creates a release. Studio drafts and alias pointers stay independent.
      return catalog.publish(catalog.stage(item, content, hash));
    }
    return (resolve) => {
      const installed = append(proposed, native(proposed, resolve), contentHash);
      return {
        versionId: String(installed.releaseId),
        verifyRestore() {
          requireAccess(scope, true);
          if (
            versionReferences(catalog, runs, policies, installed).some((ref) => ref.blocking) ||
            (scope === 'APP' &&
              [...catalog.app.impacts].some(
                ([tenant, impact]) => tenant !== catalog.tenantId && impact.version(installed).blocked
              ))
          )
            throw new MockFailure('该 Agent 发布版本仍被引用', 409, 'AGENT_NATIVE_RESTORATION_REFERENCED');
          if (current && before) {
            validate(current);
            models.profileFor(before.content.modelProfileCode);
          }
        },
        restore() {
          Object.assign(installed, {
            status: 'RETIRED',
            retiredAt: now(),
            retiredBy: '1001',
            versionNo: nextRevision(String(installed.versionNo))
          });
          if (current && before)
            append(before, item.contents.get(String(current.releaseId))!, String(current.contentHash));
        }
      };
    };
  };
  return { types: [type], sources, exportVersion, bindingCandidates: models.bindingCandidates, local, publication };
}
