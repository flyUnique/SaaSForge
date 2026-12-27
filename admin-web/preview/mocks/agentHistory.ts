import { canonicalJsonSource } from '../../../packages/platform-console/src/shared/utils/canonicalJsonValue';
import type { AgentContext, AgentItem, AgentSkill } from './agentCatalog';
import { historyResult } from './history';
import { intelligenceAction } from './intelligencePublication';
import { checksum, MockFailure, parseExactCommand, type DemoRequest, type Fields } from './runtime';

function ownership({ app, tenantId }: AgentContext, scope: unknown, request: DemoRequest) {
  if (scope !== request.params.get('metadataScope') || (scope !== 'TENANT' && scope !== 'APP'))
    throw new MockFailure('版本不存在', 404);
  return scope === 'TENANT' ? ({ scope, appId: app.appId, tenantId } as const) : ({ scope, appId: app.appId } as const);
}

const digest = (source: string) => checksum(new TextEncoder().encode(source).buffer);
const jsonDigest = (value: unknown) => digest(canonicalJsonSource(JSON.stringify(value)));

// The history service projects the domain values, not the API's string-encoded longs.
function limit(value: unknown) {
  return typeof value === 'string' && /^\d+$/.test(value) ? parseExactCommand(`{"v":${BigInt(value)}}`).v : value;
}

async function agentSnapshot(row: Fields, original: Fields) {
  const policy = row.content as Fields;
  const [systemInstructionDigest, outputSchemaDigest] = await Promise.all([
    digest(String(original.systemInstruction)),
    jsonDigest(original.outputSchema)
  ]);
  return {
    modelProfileCode: policy.modelProfileCode,
    requiredProviderCapabilities: policy.requiredProviderCapabilities,
    inputMessageClassification: policy.inputMessageClassification,
    outputMessageClassification: policy.outputMessageClassification,
    audiences: policy.audiences,
    allowedPrincipalTypes: policy.allowedPrincipalTypes,
    allowedAuthenticationMethods: policy.allowedAuthenticationMethods,
    maxModelTurns: policy.maxModelTurns,
    maxToolCalls: policy.maxToolCalls,
    maxWriteActions: policy.maxWriteActions,
    maxWallClockMillis: limit(policy.maxWallClockMillis),
    maxInputTokens: limit(policy.maxInputTokens),
    maxOutputTokens: limit(policy.maxOutputTokens),
    maxOutputBytes: limit(policy.maxOutputBytes),
    minimumRiskLevel: policy.minimumRiskLevel,
    minimumApprovalMode: policy.minimumApprovalMode,
    retentionPolicy: policy.retentionPolicy,
    timingPolicy: policy.timingPolicy,
    systemInstructionBytes: policy.systemInstructionBytes,
    systemInstructionDigest,
    outputSchemaDigest,
    capabilityBindings: original.capabilityBindings,
    skillBindings: original.skillBindings
  };
}

async function skillSnapshot(row: Fields, original: Fields) {
  const [bodyDigest, resourceRefsDigest, applicabilityDigest] = await Promise.all([
    digest(String(original.body)),
    jsonDigest(original.resourceRefs),
    jsonDigest(original.applicability)
  ]);
  return {
    bodyBytes: row.bodyBytes,
    bodyDigest,
    resourceRefsDigest,
    applicabilityDigest,
    skillDependencies: row.skillDependencies,
    capabilityDependencies: row.capabilityDependencies
  };
}

export async function releaseHistory(
  request: DemoRequest,
  context: AgentContext,
  parent: AgentItem | AgentSkill,
  publish: (row: Fields) => void,
  retire?: (row: Fields) => void
) {
  const owner = ownership(context, parent.definition.metadataScope, request);
  const skill = 'skillCode' in parent.definition;
  const versions = await Promise.all(
    parent.releases.map(async (row) => {
      const id = String(row.releaseId);
      const original = parent.contents.get(id);
      if (!original) throw new MockFailure('版本内容不可用', 404);
      const snapshot = skill ? await skillSnapshot(row, original) : await agentSnapshot(row, original);
      return { row, id, snapshot };
    })
  );
  return historyResult(
    request,
    () =>
      versions.map(({ row, id, snapshot }) => {
        const retiring = skill && row.status === 'ACTIVE';
        const permission = skill ? 'agent:skill:publish' : 'agent:definition:publish';
        const authorized =
          context.canPublish(permission, true) &&
          (!skill || owner.scope !== 'APP' || context.isPlatformAdmin()) &&
          (!retiring || context.canPublish('agent:skill:read', false));
        return {
          id,
          native: true,
          revisionNo: Number(row.releaseNo),
          versionNo: id + ':' + row.contentHash,
          status: String(row.status),
          changedAt: String(row.abandonedAt ?? row.retiredAt ?? row.publishedAt ?? row.createdAt),
          changedBy: String(
            row.abandonedById ??
              row.retiredById ??
              row.retiredBy ??
              row.publishedById ??
              row.publishedBy ??
              row.createdById ??
              row.createdBy
          ),
          snapshot,
          actions: retiring
            ? intelligenceAction('RETIRE', '退役版本', authorized, true)
            : intelligenceAction('PUBLISH', '发布版本', authorized, row.status === 'STAGED'),
          apply: retiring ? retire && (() => retire(row)) : () => publish(row)
        };
      }),
    owner
  );
}

function capabilitySnapshot(row: Fields) {
  return {
    kind: row.kind,
    executionTarget: row.executionTarget,
    inputSchema: row.inputSchema,
    outputSchema: row.outputSchema,
    dataClassification: row.dataClassification,
    requiredPermissions: row.requiredPermissions,
    allowedPrincipalTypes: row.allowedPrincipalTypes,
    allowedAuthenticationMethods: row.allowedAuthenticationMethods,
    audiences: row.audiences,
    riskLevel: row.riskLevel,
    minimumApprovalMode: row.minimumApprovalMode,
    idempotencyMode: row.idempotencyMode,
    retryPolicyPayload: row.retryPolicyPayload,
    costModelPayload: row.costModelPayload,
    timeoutMillis: limit(row.timeoutMillis),
    maxInputBytes: limit(row.maxInputBytes),
    maxOutputBytes: limit(row.maxOutputBytes),
    compensationCapabilityVersionId: row.compensationCapabilityVersionId ?? null
  };
}

export function capabilityHistory(
  request: DemoRequest,
  context: AgentContext,
  versions: Fields[],
  publish: (row: Fields) => void
) {
  const owner = ownership(context, versions[0]?.metadataScope, request);
  return historyResult(
    request,
    () =>
      versions.map((row) => {
        const id = String(row.capabilityVersionId);
        const actions = intelligenceAction(
          'PUBLISH',
          '发布版本',
          context.canPublish('agent:capability:publish', true),
          row.status === 'STAGED'
        );
        if (actions[0].available && row.executionTarget === 'MCP' && !context.canPublish('agent:mcp:publish', true)) {
          actions[0] = { ...actions[0], available: false, reason: '缺少 MCP 工具发布权限或全部数据范围' };
        }
        return {
          id,
          native: true,
          revisionNo: Number(row.capabilityVersion),
          versionNo: id + ':' + (row.contentHash ?? row.versionNo),
          status: String(row.status),
          changedBy: null,
          changedAt: String(row.updatedAt ?? row.publishedAt ?? row.createdAt),
          snapshot: capabilitySnapshot(row),
          actions,
          apply: () => publish(row)
        };
      }),
    owner
  );
}
