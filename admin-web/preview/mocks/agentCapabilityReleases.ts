import type {
  ArtifactRef,
  EnvironmentBindingCandidate,
  ReleaseRootInput
} from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import { canonicalJsonSource } from '../../../packages/platform-console/src/shared/utils/canonicalJsonValue';
import { now, type AgentCatalog } from './agentCatalog';
import type { createAgentCapabilities } from './agentCapabilities';
import { capabilityBindingsAvailable } from './agentDependencies';
import { capabilitySnapshot } from './agentHistory';
import { releasePermissions } from './releasePermissions';
import type { PermissionCatalog } from './security';
import type { PlannedWithdrawal, ReleasePort, ReleaseSnapshot } from './portableResources';
import { canonicalChecksum, MockFailure, nextRevision, record, type Fields } from './runtime';

const type = 'AGENT_CAPABILITY';
const toolKey = 'x-saasforge-mcp';
const canonical = (value: unknown) => canonicalJsonSource(JSON.stringify(value));
const numberOf = (row: Fields) => Number(row.capabilityVersion);
const newest = (a: Fields, b: Fields) => numberOf(b) - numberOf(a);

// Keep only definition fields, in their original wire types. Discovery and owner IDs are target-local.
function definition(row: Fields) {
  const fields: Fields = { name: row.name };
  for (const key of Object.keys(capabilitySnapshot(row))) fields[key] = row[key];
  fields.requiredPermissions = [...(row.requiredPermissions as string[])].sort();
  return fields;
}

export function createCapabilityReleases(
  catalog: AgentCatalog,
  resources: ReturnType<typeof createAgentCapabilities>,
  permissions: PermissionCatalog,
  referenced: (version: Fields, withdraws?: PlannedWithdrawal) => boolean
): ReleasePort {
  const iam = releasePermissions(permissions, catalog.app.appId);
  const executors = new Map<string, string>();
  const visible = (permission: string) => catalog.canPublish('agent:capability:' + permission, true);
  function versions(scope: string, code: string) {
    return catalog
      .owned(scope)
      .capabilities.filter((row) => row.capabilityCode === code)
      .sort(newest);
  }
  function sources(_type: string, scope: string) {
    if (!visible('read') || !visible('manage')) return [];
    return catalog
      .owned(scope)
      .groups.filter((group) => group.status === 'ACTIVE')
      .map((group) => {
        const code = String(group.code);
        const rows = versions(scope, code).filter(
          (row) =>
            (row.status === 'ACTIVE' || row.status === 'RETIRED') &&
            (row.executionTarget === 'LOCAL_TRUSTED' || row.executionTarget === 'MCP')
        );
        return {
          id: String(group.resourceId),
          code,
          label: String(group.name),
          versions: rows.map((row) => ({
            id: String(row.capabilityVersionId),
            revision: String(row.capabilityVersion),
            lifecycle: String(row.status)
          }))
        };
      });
  }

  async function exportVersion(root: ReleaseRootInput): Promise<ReleaseSnapshot> {
    const { resourceCode: code, localVersionId, metadataScope: scope } = root;
    const row = record(versions(scope, code), (row) => row.capabilityVersionId === localVersionId);
    if (!visible('read') || !visible('manage')) throw new MockFailure('缺少能力目录读取或管理权限', 403);
    // A previously published version can be selected as a root. Compensation must still resolve to an active version.
    const required = row.status === 'RETIRED' ? row.compensationCapabilityVersionId : localVersionId;
    if (
      (row.status !== 'ACTIVE' && row.status !== 'RETIRED') ||
      row.disabled ||
      (required != null && !capabilityBindingsAvailable(catalog, scope, [{ capabilityVersionId: required }]))
    )
      throw new MockFailure('能力或补偿版本已不可用，请重新选择', 409);
    const { requiredPermissions, compensationCapabilityVersionId, ...content } = definition(row);
    const dependencies: ReleaseRootInput[] = [];
    const requirements: NonNullable<ReleaseSnapshot['requirements']> = [];
    if (compensationCapabilityVersionId != null) {
      const compensation = record(
        catalog.capabilities,
        (entry) => entry.capabilityVersionId === compensationCapabilityVersionId
      );
      dependencies.push({
        ...root,
        resourceCode: String(compensation.capabilityCode),
        metadataScope: compensation.metadataScope === 'APP' ? 'APP' : 'TENANT',
        tenantCode: compensation.metadataScope === 'APP' ? undefined : root.tenantCode,
        localVersionId: String(compensationCapabilityVersionId)
      });
      content.compensationVersion = String(compensation.capabilityVersion);
      content.compensationCode = compensation.capabilityCode;
    }
    if (row.executionTarget === 'LOCAL_TRUSTED') {
      resources.validate(scope, code, row);
      const contract = {
        schemaVersion: 1,
        capabilityCode: code,
        inputSchemaDigest: await canonicalChecksum(row.inputSchema),
        outputSchemaDigest: await canonicalChecksum(row.outputSchema)
      };
      executors.set(canonical(contract), await canonicalChecksum(contract));
      requirements.push({ kind: 'CODE_EXECUTOR', slot: 'agent.capability.executor', contract });
    } else if (row.executionTarget === 'MCP' && scope === 'TENANT') {
      const { [toolKey]: binding, ...schema } = row.inputSchema as Fields;
      content.inputSchema = schema;
      requirements.push({
        kind: 'MCP_TOOL',
        slot: 'agent.capability.mcp.tool',
        contract: { schemaVersion: 1, memberSchemaDigest: (binding as Fields).toolSchemaDigest }
      });
    } else throw new MockFailure('此执行目标不支持跨环境发布', 409);
    (requiredPermissions as string[]).forEach((permission, index) =>
      requirements.push(iam.requirement(permission, 'agent.capability.permission.' + index))
    );
    return {
      version: String(row.capabilityVersion),
      payloadJson: JSON.stringify({ code, enabled: true, content }),
      requirements,
      dependencies
    };
  }
  const bindingCandidates: NonNullable<ReleasePort['bindingCandidates']> = (requirement) => {
    const { kind, contractJson } = requirement;
    if (kind === 'PERMISSION') return iam.candidates(requirement);
    if (kind !== 'CODE_EXECUTOR' && kind !== 'MCP_TOOL') return;
    if (!visible('read')) return [];
    const contract = JSON.parse(contractJson);
    if (kind === 'MCP_TOOL') {
      if (!catalog.canPublish('agent:mcp:read', true)) return [];
      return resources.toolCandidates(contract.memberSchemaDigest).map(
        (tool): EnvironmentBindingCandidate => ({
          label: tool.connectionCode + ' / ' + tool.toolName,
          targetConfigRevision: [tool.connectionVersionNo, tool.snapshotId, tool.schemaDigest].join(':'),
          value: {
            kind,
            connectionId: String(tool.connectionId),
            discoveryRevision: String(tool.snapshotId),
            memberCode: String(tool.toolName),
            schemaDigest: tool.toolSchemaDigest
          }
        })
      );
    }
    const version = executors.get(canonical(contract));
    const code = contract.capabilityCode;
    return version
      ? [
          {
            value: { kind, code, version, owner: { scope: 'GLOBAL', appId: null, tenantId: null } },
            label: code,
            targetConfigRevision: version
          }
        ]
      : [];
  };
  function inspect({ key }: ArtifactRef) {
    const { metadataScope: scope, resourceCode: code } = key;
    const owner = catalog.owned(scope);
    const group = record(owner.groups, (item) => item.code === code);
    const rows = versions(scope, code);
    const current = rows.find((row) => row.status === 'ACTIVE');
    return { code, scope, owner, group, rows, current };
  }
  function local(ref: ArtifactRef) {
    const { group, rows, current } = inspect(ref);
    return {
      id: String(group.resourceId),
      versionId: current && String(current.capabilityVersionId),
      state: JSON.stringify({
        enabled: !!current && group.status === 'ACTIVE',
        revision: group.versionNo,
        versions: rows.map((row) => [row.capabilityVersionId, row.versionNo, row.status])
      })
    };
  }
  const publication: ReleasePort['publication'] = (ref, input, bindings, reuseDependencies) => {
    const { code, scope, group, current, owner } = inspect(ref);
    if (!visible('manage') || !visible('publish')) throw new MockFailure('缺少能力发布权限', 403);
    if (group.status !== 'ACTIVE') throw new MockFailure('能力目录已停用', 409);
    const { content, code: selected } = JSON.parse(input);
    if (selected !== code) throw new MockFailure('能力编码已变化，请重新选择', 409);
    const { compensationVersion, compensationCode, ...target } = content;
    target.requiredPermissions = bindings
      .filter((binding) => binding.kind === 'PERMISSION')
      .map((binding) => binding.code)
      .sort();
    if (target.executionTarget === 'MCP') {
      if (!catalog.canPublish('agent:mcp:publish', true)) throw new MockFailure('缺少 MCP 工具发布权限', 403);
      const selection = record(bindings, (binding) => binding.kind === 'MCP_TOOL');
      const tool = record(
        resources.toolCandidates(String(selection.schemaDigest)),
        (item) =>
          item.connectionId === selection.connectionId &&
          item.snapshotId === selection.discoveryRevision &&
          item.toolName === selection.memberCode
      );
      target.inputSchema = { ...target.inputSchema, [toolKey]: tool };
    } else if (!bindings.some((item) => item.kind === 'CODE_EXECUTOR' && item.code === code))
      throw new MockFailure('请先绑定对应的本地处理器', 409);
    const previous = current && definition(current);
    if (previous && compensationVersion && reuseDependencies) {
      const prior = catalog.capabilities.find(
        (row) => row.capabilityVersionId === previous.compensationCapabilityVersionId
      );
      if (prior && prior.capabilityCode === compensationCode && String(prior.capabilityVersion) === compensationVersion)
        target.compensationCapabilityVersionId = prior.capabilityVersionId;
    }
    if (previous && reuseDependencies && canonical(previous) === canonical(target)) return;
    const append = (fields: Fields) => {
      const row: Fields = {
        ...fields,
        metadataScope: scope,
        capabilityId: group.resourceId,
        capabilityCode: code,
        capabilityVersionId: catalog.next(),
        capabilityVersion: numberOf(versions(scope, code)[0]) + 1,
        status: 'STAGED',
        versionNo: '0',
        createdAt: now(),
        createdBy: '1001'
      };
      if (row.executionTarget === 'MCP') {
        const tool = (row.inputSchema as Fields)[toolKey] as Fields;
        Object.assign(row, { connectionId: tool.connectionId, snapshotId: tool.snapshotId, toolName: tool.toolName });
      }
      catalog.publish(row);
      owner.capabilities.unshift(row);
      Object.assign(group, { name: row.name, versionNo: nextRevision(String(group.versionNo)) });
      return row;
    };
    return (resolve) => {
      if (compensationVersion) target.compensationCapabilityVersionId = resolve(type, compensationVersion);
      const installed = append(target);
      return {
        versionId: String(installed.capabilityVersionId),
        verifyRestore(withdraws) {
          if (!visible('publish') || !visible('manage')) throw new MockFailure('缺少能力发布权限', 403);
          if (previous?.executionTarget === 'MCP') {
            const original = (previous.inputSchema as Fields)[toolKey] as Fields;
            if (
              !catalog.canPublish('agent:mcp:publish', true) ||
              !resources
                .toolCandidates(String(original.toolSchemaDigest))
                .some((item) => canonical(item) === canonical(original))
            )
              throw new MockFailure(
                '原 MCP 工具发现结果已变化，请先核对目标配置',
                409,
                'METADATA_APPLICATION_PREPARATION_NOT_READY'
              );
          }
          if (
            referenced(installed, withdraws) ||
            (scope === 'APP' &&
              [...catalog.app.impacts].some(
                ([tenantId, impact]) => tenantId !== catalog.tenantId && impact.version(installed).blocked
              ))
          )
            throw new MockFailure('该版本仍被引用，请先处理引用后再撤回', 409, 'AGENT_NATIVE_RESTORATION_REFERENCED');
        },
        restore() {
          Object.assign(installed, {
            status: 'RETIRED',
            retiredAt: now(),
            retiredBy: '1001',
            versionNo: nextRevision(String(installed.versionNo))
          });
          if (previous) append(previous);
        }
      };
    };
  };
  return { types: [type], sources, exportVersion, bindingCandidates, local, publication };
}
