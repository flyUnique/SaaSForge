import type {
  ArtifactRef,
  EnvironmentBindingCandidate,
  ReleaseRootInput
} from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import { canonicalJsonSource } from '../../../packages/platform-console/src/shared/utils/canonicalJsonValue';
import type { createAgentCapabilities } from './agentCapabilities';
import { now, type AgentCatalog, type AgentSkill } from './agentCatalog';
import { capabilityBindingsAvailable, skillBindingsAvailable } from './agentDependencies';
import { agentReleaseReferences } from './agentReleaseReferences';
import type { createAgentSkills } from './agentSkills';
import type { ReleasePort, ReleaseSnapshot } from './portableResources';
import { releasePermissions } from './releasePermissions';
import type { PermissionCatalog } from './security';
import { canonicalChecksum, MockFailure, nextRevision, record, type Fields } from './runtime';

const type = 'AGENT_SKILL_RELEASE';
const canonical = (value: unknown) => canonicalJsonSource(JSON.stringify(value));
const memberTypes: Record<string, [string, string]> = {
  MCP_RESOURCE: ['resourcesPayload', 'uri'],
  MCP_RESOURCE_TEMPLATE: ['resourceTemplatesPayload', 'uriTemplate'],
  MCP_PROMPT: ['promptsPayload', 'name']
};

export function createSkillReleases(
  catalog: AgentCatalog,
  skills: ReturnType<typeof createAgentSkills>,
  resources: ReturnType<typeof createAgentCapabilities>,
  permissions: PermissionCatalog
): ReleasePort {
  const iam = releasePermissions(permissions, catalog.app.appId);
  const graph = agentReleaseReferences(catalog);
  const can = (action: string) => catalog.canPublish('agent:skill:' + action, true);
  const canReadMcp = () => catalog.canPublish('agent:mcp:read', true);
  function requireManage() {
    if (!can('manage') || !can('publish') || !can('read')) throw new MockFailure('缺少 Skill 管理或发布权限', 403);
  }
  function find(scope: string, code: string) {
    return record(catalog.owned(scope).skills, (item) => item.definition.skillCode === code);
  }
  const sources: ReleasePort['sources'] = (_, scope) => {
    if (!can('read')) return [];
    return catalog.owned(scope).skills.map(({ definition, releases }) => ({
      id: String(definition.definitionId),
      code: String(definition.skillCode),
      label: String(definition.skillName),
      versions: releases.map((row) => ({
        id: String(row.releaseId),
        revision: String(row.releaseNo),
        lifecycle: String(row.status)
      }))
    }));
  };
  function content(item: AgentSkill, row: Fields) {
    const value = item.contents.get(String(row.releaseId));
    if (!value || !row.bodyAvailable) throw new MockFailure('Skill 正文已不可用', 409);
    return {
      name: item.definition.skillName,
      description: item.definition.description ?? null,
      body: value.body,
      applicability: value.applicability as Fields,
      resourceRefs: value.resourceRefs as Fields[],
      dependencies: graph.references(row.skillDependencies as Fields[], row.capabilityDependencies as Fields[])
    };
  }
  const schemaByDigest = new Map<string, string>();
  function members(kind: string) {
    const [collection, field] = memberTypes[kind];
    return resources.activeDiscoveries().flatMap(({ connection, snapshot }) =>
      ((snapshot[collection] ?? []) as Fields[]).map((member) => {
        const { [field]: memberCode, ...schema } = member;
        return { connection, snapshot, memberCode: String(memberCode), schema, field };
      })
    );
  }
  const bindingCandidates: NonNullable<ReleasePort['bindingCandidates']> = (requirement) => {
    const { kind, contractJson } = requirement;
    if (!(kind in memberTypes)) return;
    if (!canReadMcp() || !can('read')) return [];
    const { memberSchemaDigest } = JSON.parse(contractJson);
    return members(kind)
      .filter((member) => schemaByDigest.get(memberSchemaDigest) === canonical(member.schema))
      .map(
        ({ connection, snapshot, memberCode }): EnvironmentBindingCandidate => ({
          value: {
            kind: kind as 'MCP_PROMPT' | 'MCP_RESOURCE' | 'MCP_RESOURCE_TEMPLATE',
            connectionId: String(connection.connectionId),
            discoveryRevision: String(snapshot.snapshotId),
            memberCode,
            schemaDigest: memberSchemaDigest
          },
          label: connection.connectionCode + ' / ' + memberCode,
          targetConfigRevision: [connection.versionNo, snapshot.snapshotId, snapshot.schemaDigest].join(':')
        })
      );
  };
  function validateDependencies(row: Fields) {
    if (
      !capabilityBindingsAvailable(catalog, row.metadataScope, row.capabilityDependencies) ||
      !skillBindingsAvailable(catalog, row.metadataScope, row.skillDependencies)
    )
      throw new MockFailure('Skill 引用的版本已不可用', 409);
  }
  async function exportVersion(root: ReleaseRootInput) {
    if (!can('read')) throw new MockFailure('缺少 Skill 读取权限', 403);
    const item = find(root.metadataScope, root.resourceCode);
    const row = record(
      item.releases,
      (entry) => entry.releaseId === root.localVersionId && ['ACTIVE', 'RETIRED'].includes(String(entry.status))
    );
    validateDependencies(row);
    const material = content(item, row);
    const dependencies = graph.dependencies(root, material.dependencies);
    const requirements: NonNullable<ReleaseSnapshot['requirements']> = [];
    const external: Fields[] = [];
    for (const [index, ref] of material.resourceRefs.entries()) {
      const kind = String(ref.type);
      if (!canReadMcp() || root.metadataScope !== 'TENANT' || !(kind in memberTypes))
        throw new MockFailure('Skill 的 MCP 引用不可用', 409);
      const member = record(
        members(kind),
        (m) => m.connection.connectionCode === ref.connectionCode && m.memberCode === ref[m.field]
      );
      const memberSchemaDigest = await canonicalChecksum(member.schema);
      schemaByDigest.set(memberSchemaDigest, canonical(member.schema));
      requirements.push({ kind, slot: 'agent.skill.mcp.' + index, contract: { schemaVersion: 1, memberSchemaDigest } });
      external.push({ type: kind, arguments: ref.arguments, required: ref.required });
    }
    const { requiredPermissions, ...rules } = material.applicability;
    for (const [index, permission] of ((requiredPermissions ?? []) as string[]).entries()) {
      requirements.push(iam.requirement(permission, 'agent.skill.permission.' + index));
    }
    const portable = {
      ...material,
      resourceRefs: external,
      applicability: rules,
      hasPermissions: requiredPermissions != null
    };
    return {
      version: String(row.releaseNo),
      dependencies,
      requirements,
      payloadJson: JSON.stringify({
        code: root.resourceCode,
        enabled: true,
        content: portable,
        contentHash: await canonicalChecksum(portable)
      })
    };
  }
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
        versions: item.releases.map((row) => [row.releaseId, row.status, row.versionNo])
      })
    };
  }
  const publication: ReleasePort['publication'] = (ref, input, bindings, reuseDependencies) => {
    requireManage();
    const { item, current, definition } = inspect(ref);
    if (definition.status !== 'ACTIVE') throw new MockFailure('Skill 目录已停用', 409);
    const { code, content: portable, contentHash } = JSON.parse(input);
    if (code !== definition.skillCode) throw new MockFailure('Skill 编码已变化', 409);
    const { hasPermissions, ...proposed } = portable;
    if (hasPermissions)
      proposed.applicability.requiredPermissions = bindings
        .filter((row) => row.kind === 'PERMISSION')
        .map((row) => row.code);
    const external = bindings.filter((binding) => String(binding.kind) in memberTypes);
    proposed.resourceRefs = proposed.resourceRefs.map((placeholder: Fields, index: number) => {
      const kind = String(placeholder.type),
        binding = external[index];
      if (!binding || !canReadMcp() || binding.kind !== kind) throw new MockFailure('请先绑定对应的 MCP 成员', 409);
      const { connection, memberCode, field } = record(
        members(kind),
        (candidate) =>
          candidate.connection.connectionId === binding.connectionId &&
          candidate.snapshot.snapshotId === binding.discoveryRevision &&
          candidate.memberCode === binding.memberCode
      );
      return { ...placeholder, connectionCode: connection.connectionCode, [field]: memberCode };
    });
    const before = current && content(item, current);
    if (before && reuseDependencies && canonical(before) === canonical(proposed)) return;
    function append(data: ReturnType<typeof content>, hash: string, skillRefs: Fields[], capabilityRefs: Fields[]) {
      const release = skills.append(
        item,
        { ...data, idempotencyKey: 'installed-' + catalog.next() },
        hash,
        skillRefs,
        capabilityRefs
      );
      Object.assign(definition, { skillName: data.name, description: data.description });
      return skills.publish(release);
    }
    return (resolve) => {
      const native = graph.native(proposed.dependencies, resolve);
      const installed = append(proposed, contentHash, native.skills, native.capabilities);
      return {
        versionId: String(installed.releaseId),
        verifyRestore(withdraws) {
          requireManage();
          if (skills.referenced(installed, withdraws))
            throw new MockFailure('Skill 安装版本仍被引用，请先解除引用', 409, 'AGENT_NATIVE_RESTORATION_REFERENCED');
          if (current) validateDependencies(current);
        },
        restore() {
          Object.assign(installed, {
            status: 'RETIRED',
            retiredAt: now(),
            retiredByType: 'SYS_USER',
            retiredById: '1001',
            versionNo: nextRevision(String(installed.versionNo))
          });
          if (before && current)
            append(
              before,
              String(current.contentHash),
              current.skillDependencies as Fields[],
              current.capabilityDependencies as Fields[]
            );
        }
      };
    };
  };
  return { types: [type], sources, exportVersion, bindingCandidates, local, publication };
}
