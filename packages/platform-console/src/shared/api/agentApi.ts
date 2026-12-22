import { operationKey } from './agentDirectoryApi';
import { skillReleasePath } from './agentSkillLifecycleApi';
export { getAgentSkillRetirementImpact, getAgentSkillOperation, submitAgentSkillOperation } from './agentSkillLifecycleApi';
import { loadModelCatalogPages } from './modelCatalogPages';
import { metadataScopeField } from './metadataScopeContract';
import { internalId as validateInternalId } from './strictValues';
import { internalId as id, optionalInternalId as optionalId, versionString } from './strictValues';
import * as wire from './wire';
import type {
  AgentAlias,
  AgentApprovalDecisionResult,
  AgentApprovalMode,
  AgentApprovalPage,
  AgentApprovalPreview,
  AgentApprovalStatus,
  AgentApprovalSummary,
  AgentAuthenticationMethod,
  AgentBudgetUnit,
  AgentCapability,
  AgentCapabilityExecutionTarget,
  AgentCapabilityIdempotencyMode,
  AgentCapabilityPage,
  AgentCapabilityRiskLevel,
  AgentCapabilityVersionStatus,
  AgentAcceptedRunResult,
  AgentConversationEvent,
  AgentConversationHead,
  AgentConversationRun,
  AgentConversationSnapshot,
  AgentDataClassification,
  AgentDefinitionDetail,
  AgentDefinitionPage,
  AgentDefinitionStatus,
  AgentDefinitionSummary,
  AgentMcpConnection,
  AgentMcpConnectionPage,
  AgentMcpConnectionStatus,
  AgentMcpDiscoverySnapshot,
  AgentMcpDiscoveryStatus,
  AgentMcpTransport,
  AgentMessageDetail,
  AgentMessagePage,
  AgentMessageRole,
  AgentMessageSummary,
  AgentMetadataScope,
  AgentModelProfile,
  AgentPolicy,
  AgentPolicyContent,
  AgentPolicyPage,
  AgentPolicyScope,
  AgentPolicyStatus,
  AgentPrincipalType,
  AgentReleaseDetail,
  AgentReleaseStatus,
  AgentRunCancellation,
  AgentRunDetail,
  AgentRunEvent,
  AgentRunEventPage,
  AgentRunPage,
  AgentRunReplay,
  AgentRunSummary,
  AgentRunStatus,
  AgentRunStep,
  AgentRunStepStatus,
  AgentRunStepType,
  AgentRunSubmission,
  AgentSkillDetail,
  AgentSkillContentPreview,
  AgentSkillPage,
  AgentSkillRelease,
  AgentSkillSummary,
  AgentThread,
  AgentThreadPage,
  AgentToolCall,
  AgentToolCallStatus,
  ChangeAgentSkillReleaseStatusRequest,
  CreateAgentDefinitionRequest,
  CreateAgentMcpConnectionRequest,
  CreateAgentReleaseRequest,
  CreateAgentSkillDefinitionRequest,
  CreateAgentSkillReleaseRequest,
  CreateAgentThreadRequest,
  CreateAgentThreadRunRequest,
  DecideAgentApprovalRequest,
  PublishAgentReleaseRequest,
  PutAgentAliasRequest,
  PutAgentPolicyRequest,
  UpdateAgentMcpConnectionRequest
} from '../../entities/agent/types';
import { ApiError, requestEventStream, requestJson, type EventStreamOptions } from './httpClient';
import { setOptionalTextParam } from './queryParams';
import type {
  AgentStudioDraft,
  AgentStudioDraftContent,
  AgentStudioMaterializedRelease,
  AgentStudioPreviewRun,
  AgentStudioPublishResult,
  AgentStudioShell,
  AgentStudioCopyResult,
  AgentStudioResourceCatalog,
  AgentStudioValidation,
  AgentStudioVersionHistory,
  SaveAgentStudioDraftRequest
} from '../../entities/agent-studio/types';

export type AgentCursorQuery = {
  pageSize?: number;
  afterDefinitionId?: string;
};

export type AgentSkillQuery = AgentCursorQuery & { metadataScope?: AgentMetadataScope };

export type AgentCapabilityQuery = {
  metadataScope: AgentMetadataScope;
  pageSize?: number;
  afterCapabilityVersionId?: string;
};

export type AgentMcpConnectionQuery = {
  pageSize?: number;
  afterConnectionId?: string;
};

export type ListAgentRunsQuery = {
  status?: AgentRunStatus[];
  createdFrom?: string;
  createdTo?: string;
  beforeRunId?: string;
  limit?: number;
};

export type ListAgentApprovalsQuery = {
  afterApprovalId?: string;
  limit?: number;
};

export type ListAgentUsageQuery = {
  occurredFromInclusive?: string;
  occurredToExclusive?: string;
  definitionId?: string;
  capabilityCode?: string;
  capabilityVersion?: string;
  limit?: number;
};

export type ListAgentPoliciesQuery = {
  scope?: AgentPolicyScope[];
  afterPolicyId?: string;
  limit?: number;
};

const metadataScopes: AgentMetadataScope[] = ['APP', 'TENANT'];
const skillStatuses = ['STAGED', 'ACTIVE', 'RETIRED', 'ABANDONED'] as const;
const definitionStatuses: AgentDefinitionStatus[] = ['ACTIVE', 'DISABLED'];
const releaseStatuses: AgentReleaseStatus[] = ['STAGED', 'ACTIVE', 'RETIRED', 'ABANDONED'];
const dataClassifications: AgentDataClassification[] = ['PUBLIC', 'INTERNAL', 'CONFIDENTIAL', 'RESTRICTED'];
const principalTypes: AgentPrincipalType[] = ['SYS_USER', 'CUSTOMER', 'GRANT', 'ANONYMOUS', 'SYSTEM'];
const authenticationMethods: AgentAuthenticationMethod[] = ['BEARER', 'API_KEY'];
const riskLevels: AgentCapabilityRiskLevel[] = ['READ_ONLY', 'REVERSIBLE_WRITE', 'BUSINESS_MUTATION', 'IRREVERSIBLE_HIGH_RISK'];
const approvalModes: AgentApprovalMode[] = ['NONE', 'SINGLE', 'DUAL'];
const capabilityExecutionTargets: AgentCapabilityExecutionTarget[] = ['LOCAL_TRUSTED', 'MCP', 'MANAGED_FUNCTION', 'SANDBOX', 'WORKFLOW'];
const capabilityStatuses: AgentCapabilityVersionStatus[] = ['STAGED', 'ACTIVE', 'RETIRED', 'ABANDONED'];
const idempotencyModes: AgentCapabilityIdempotencyMode[] = ['IDEMPOTENT', 'IDEMPOTENCY_KEY_REQUIRED', 'NON_IDEMPOTENT'];
const runStatuses: AgentRunStatus[] = ['QUEUED', 'RUNNING', 'WAITING_APPROVAL', 'CANCEL_REQUESTED', 'CANCELLED', 'SUCCEEDED', 'FAILED', 'EXPIRED'];
const stepTypes: AgentRunStepType[] = ['CONTEXT', 'MODEL', 'TOOL'];
const stepStatuses: AgentRunStepStatus[] = ['PENDING', 'RUNNING', 'WAITING', 'SUCCEEDED', 'FAILED', 'CANCELLED'];
const toolCallStatuses: AgentToolCallStatus[] = ['PROPOSED', 'WAITING_APPROVAL', 'APPROVED', 'EXECUTING', 'SUCCEEDED', 'FAILED', 'UNKNOWN', 'REJECTED', 'EXPIRED', 'CANCELLED'];
const messageRoles: AgentMessageRole[] = ['USER', 'ASSISTANT'];
const approvalStatuses: AgentApprovalStatus[] = ['PENDING', 'APPROVED', 'REJECTED', 'EXPIRED', 'CONSUMED', 'CANCELLED'];
const policyScopes: AgentPolicyScope[] = ['APP', 'TENANT', 'AGENT_RELEASE', 'CAPABILITY'];
const policyStatuses: AgentPolicyStatus[] = ['ACTIVE', 'RETIRED'];
const budgetUnits: AgentBudgetUnit[] = ['MODEL_TURN', 'INPUT_TOKEN', 'OUTPUT_TOKEN', 'TOOL_CALL', 'WRITE_ACTION', 'WALL_CLOCK_MILLISECOND', 'OUTPUT_BYTE'];
const mcpTransports: AgentMcpTransport[] = ['STREAMABLE_HTTP'];
const mcpStatuses: AgentMcpConnectionStatus[] = ['ACTIVE', 'DISABLED'];
const discoveryStatuses: AgentMcpDiscoveryStatus[] = ['SUCCEEDED', 'FAILED'];

export async function listAgentDefinitions(query: AgentCursorQuery = {}): Promise<AgentDefinitionPage> {
  return parseDefinitionPage(await requestJson<unknown>(`/agents?${cursorParams(query).toString()}`));
}

export async function getAgentDefinition(definitionId: string, signal?: AbortSignal): Promise<AgentDefinitionDetail> {
  const detail = parseDefinitionDetail(await requestJson<unknown>(
    `/agents/${encodeURIComponent(validateInternalId(definitionId))}`, { cache: 'no-store', signal }
  ));
  if (detail.definition.definitionId !== definitionId
    || detail.releases.some(release => release.definitionId !== definitionId || release.metadataScope !== detail.definition.metadataScope)
    || detail.aliases.some(alias => alias.definitionId !== definitionId)) {
    throw new Error('Agent 定义与版本或别名归属不一致，请重新加载');
  }
  return detail;
}

export async function getAgentStudio(definitionId: string, signal?: AbortSignal): Promise<AgentStudioShell> {
  return parseAgentStudioShell(await requestJson<unknown>(agentStudioPath(definitionId), {
    cache: 'no-store',
    signal
  }));
}

export async function getAgentStudioDraft(definitionId: string, signal?: AbortSignal): Promise<AgentStudioDraft> {
  return parseAgentStudioDraft(await requestJson<unknown>(`${agentStudioPath(definitionId)}/draft`, {
    cache: 'no-store',
    signal
  }));
}

function parseStudioSkill(value: unknown) {
  const skill = object(value, 'Invalid Agent Studio skill');
  return {
    definitionId: id(skill.definitionId, 'Invalid skill definition id'),
    releaseId: id(skill.releaseId, 'Invalid skill release id'),
    skillCode: text(skill.skillCode, 'Invalid skill code'),
    skillName: text(skill.skillName, 'Invalid skill name'),
    releaseNo: number(skill.releaseNo, 'Invalid skill release no'),
    contentHash: text(skill.contentHash, 'Invalid skill content hash'),
    metadataScope: metadataScopeField(skill, metadataScopes),
    available: booleanValue(skill.available)
  };
}

export async function listAgentStudioResources(
  definitionId: string,
  query: { afterCapabilityVersionId?: string; afterSkillDefinitionId?: string; skillKeyword?: string; skillReleaseIds?: string[] } = {},
  signal?: AbortSignal
): Promise<AgentStudioResourceCatalog> {
  const params = new URLSearchParams();
  if (query.afterCapabilityVersionId) params.set('afterCapabilityVersionId', id(query.afterCapabilityVersionId, 'Invalid capability cursor'));
  if (query.afterSkillDefinitionId) params.set('afterSkillDefinitionId', id(query.afterSkillDefinitionId, 'Invalid skill cursor'));
  if (query.skillKeyword !== undefined) params.set('skillKeyword', query.skillKeyword);
  for (const releaseId of new Set(query.skillReleaseIds)) params.append('skillReleaseIds', id(releaseId, 'Invalid skill release id'));
  const search = params.toString();
  const raw = object(await requestJson<unknown>(`${agentStudioPath(definitionId)}/resources${search ? `?${search}` : ''}`, {
    cache: 'no-store',
    signal
  }), 'Invalid Agent Studio resources');
  return {
    models: array(raw.models, 'Invalid Agent Studio models').map(parseModelProfile),
    capabilities: array(raw.capabilities, 'Invalid Agent Studio capabilities').map(parseCapability),
    skills: array(raw.skills, 'Invalid Agent Studio skills').map(parseStudioSkill),
    boundSkills: array(raw.boundSkills, 'Invalid bound Agent Studio skills').map(parseStudioSkill),
    nextCapabilityVersionId: optionalId(raw.nextCapabilityVersionId),
    nextSkillDefinitionId: optionalId(raw.nextSkillDefinitionId)
  };
}

export type DeleteAgentStudioDraftRequest = {
  metadataScope: AgentMetadataScope;
  draftId: string;
  expectedVersionNo: string;
  reason: string;
  idempotencyKey: string;
};

export const parseDraftDeletionIntent = wire.record({
  definitionId: wire.id, metadataScope: wire.oneOf(metadataScopes), draftId: wire.id,
  expectedVersionNo: wire.long, idempotencyKey: operationKey
});
export type DraftDeletionIntent = ReturnType<typeof parseDraftDeletionIntent>;

function draftDeletionReceipt(value: unknown, intent: DraftDeletionIntent) {
  const receipt = wire.record({
    actionId: wire.id, definitionId: wire.id, draftId: wire.id, metadataScope: wire.oneOf(metadataScopes),
    versionNo: wire.long, idempotencyKey: operationKey, occurredAt: wire.webTime
  })(value);
  if (receipt.definitionId !== intent.definitionId || receipt.draftId !== intent.draftId
    || receipt.metadataScope !== intent.metadataScope || receipt.idempotencyKey !== intent.idempotencyKey
    || BigInt(receipt.versionNo) !== BigInt(intent.expectedVersionNo) + 1n) {
    throw new Error('删除回执与原草稿不一致');
  }
  return receipt;
}

export async function deleteAgentStudioDraft(definitionId: string, request: DeleteAgentStudioDraftRequest) {
  const intent = parseDraftDeletionIntent({ ...request, definitionId });
  const { metadataScope, draftId, expectedVersionNo, idempotencyKey } = intent;
  return draftDeletionReceipt(await postJson(`${agentStudioPath(definitionId)}/draft/delete`, {
    metadataScope, draftId, expectedVersionNo, reason: wire.text(request.reason), idempotencyKey
  }), intent);
}

export async function findAgentDraftDeletion(target: DraftDeletionIntent) {
  const intent = parseDraftDeletionIntent(target);
  const path = `${agentStudioPath(intent.definitionId)}/draft/delete/operations/${encodeURIComponent(intent.idempotencyKey)}`;
  return draftDeletionReceipt(await requestJson<unknown>(`${path}?metadataScope=${intent.metadataScope}`, { cache: 'no-store' }), intent);
}

export async function resetAgentStudioDraft(
  definitionId: string,
  request: { expectedVersionNo: string; releaseId: string; mutationId: string }
): Promise<AgentStudioDraft> {
  return parseAgentStudioDraft(await postJson(`${agentStudioPath(definitionId)}/draft/reset`, request));
}

export async function saveAgentStudioDraft(
  definitionId: string,
  request: SaveAgentStudioDraftRequest
): Promise<AgentStudioDraft> {
  return parseAgentStudioDraft(await requestJson<unknown>(`${agentStudioPath(definitionId)}/draft`, {
    method: 'PUT',
    body: JSON.stringify(request)
  }));
}

export async function validateAgentStudioDraftOnServer(
  definitionId: string,
  content: AgentStudioDraftContent
): Promise<AgentStudioValidation> {
  const raw = object(await postJson(`${agentStudioPath(definitionId)}/draft/validate`, { content }),
    'Invalid Agent Studio validation');
  return {
    valid: booleanValue(raw.valid),
    issues: array(raw.issues, 'Invalid Agent Studio validation issues').map((value) => {
      const issue = object(value, 'Invalid Agent Studio validation issue');
      return {
        section: text(issue.section, 'Invalid Agent Studio validation section'),
        path: text(issue.path, 'Invalid Agent Studio validation path'),
        code: text(issue.code, 'Invalid Agent Studio validation code'),
        message: text(issue.message, 'Invalid Agent Studio validation message')
      };
    })
  };
}

export async function materializeAgentStudioDraft(
  definitionId: string,
  expectedDraftVersionNo: string
): Promise<AgentStudioMaterializedRelease> {
  const raw = object(await postJson(`${agentStudioPath(definitionId)}/draft/materialize`, {
    expectedDraftVersionNo
  }), 'Invalid Agent Studio materialization');
  return {
    releaseId: id(raw.releaseId, 'Invalid materialized release id'),
    releaseNo: number(raw.releaseNo, 'Invalid materialized release no'),
    contentHash: text(raw.contentHash, 'Invalid materialized content hash'),
    draftVersionNo: versionString(raw.draftVersionNo, 'Invalid materialized draft version'),
    reused: booleanValue(raw.reused)
  };
}

export async function publishAgentStudioDraft(
  definitionId: string,
  request: { expectedDraftVersionNo: string; aliasCode: string; expectedAliasVersionNo: string; operationKey: string }
): Promise<AgentStudioPublishResult> {
  const raw = object(await postJson(`${agentStudioPath(definitionId)}/draft/publish`, request),
    'Invalid Agent Studio publish result');
  return {
    releaseId: id(raw.releaseId, 'Invalid published release id'),
    releaseNo: number(raw.releaseNo, 'Invalid published release no'),
    contentHash: text(raw.contentHash, 'Invalid published content hash'),
    aliasCode: text(raw.aliasCode, 'Invalid published alias code'),
    aliasId: id(raw.aliasId, 'Invalid published alias id'),
    aliasVersionNo: versionString(raw.aliasVersionNo, 'Invalid published alias version')
  };
}

export async function listAgentStudioVersions(definitionId: string): Promise<AgentStudioVersionHistory> {
  const raw = object(await requestJson<unknown>(`${agentStudioPath(definitionId)}/versions`, { cache: 'no-store' }),
    'Invalid Agent Studio versions');
  return {
    definitionId: id(raw.definitionId, 'Invalid Agent Studio definition id'),
    releases: array(raw.releases, 'Invalid Agent Studio releases').map(parseReleaseDetail),
    aliases: array(raw.aliases, 'Invalid Agent Studio aliases').map(parseAlias)
  };
}

export async function rollbackAgentStudioAlias(
  definitionId: string,
  request: { releaseId: string; aliasCode: string; expectedAliasVersionNo: string; operationKey: string }
) {
  return parseAlias(await postJson(`${agentStudioPath(definitionId)}/versions/rollback`, request));
}

export async function copyAgentDefinition(
  definitionId: string,
  request: {
    sourceType: 'DRAFT' | 'RELEASE';
    sourceReleaseId?: string;
    code: string;
    name: string;
    description?: string;
    mutationId: string;
  }
): Promise<AgentStudioCopyResult> {
  const raw = object(await postJson(`/agent-definitions/${encodeURIComponent(validateInternalId(definitionId))}/copies`, request),
    'Invalid Agent copy result');
  return {
    definitionId: id(raw.definitionId, 'Invalid copied definition id'),
    draftId: id(raw.draftId, 'Invalid copied draft id'),
    draftVersionNo: versionString(raw.draftVersionNo, 'Invalid copied draft version')
  };
}

export async function previewAgentStudioDraft(
  definitionId: string,
  request: { expectedDraftVersionNo: string; threadId?: string; idempotencyKey: string; content: unknown }
): Promise<AgentStudioPreviewRun> {
  return parseRunSubmission(await postJson(`${agentStudioPath(definitionId)}/draft/preview-runs`, request));
}

export async function getAgentStudioPreviewReceipt(
  definitionId: string, idempotencyKey: string, threadId?: string
): Promise<AgentStudioPreviewRun | null> {
  const params = new URLSearchParams({ idempotencyKey });
  if (threadId !== undefined) params.set('threadId', validateInternalId(threadId));
  const raw = await requestJson<unknown>(`${agentStudioPath(definitionId)}/draft/preview-runs/receipt?${params}`, { cache: 'no-store' });
  return raw === null ? null : parseRunSubmission(raw);
}

export async function listAgentStudioSchedules(definitionId: string) {
  return array(await requestJson<unknown>(`${agentStudioPath(definitionId)}/schedules`, { cache: 'no-store' }),
    'Invalid Agent Studio schedules')
    .map(row => parseStudioSchedule(row, definitionId));
}

export async function createAgentStudioSchedule(definitionId: string, request: {
  name: string; aliasName: string; cronExpression: string; timezone: string; input: unknown; enabled: boolean;
}) {
  const result = parseStudioSchedule(await postJson(`${agentStudioPath(definitionId)}/schedules`, request), definitionId);
  if (result.aliasName !== request.aliasName.trim() || (result.status === 'ENABLED') !== request.enabled) {
    throw new Error('运行计划回执与提交内容不一致，请刷新列表核对后再操作。');
  }
  return result;
}

export async function setAgentStudioScheduleEnabled(
  definitionId: string, bindingId: string, enabled: boolean
) {
  const result = parseStudioSchedule(await postJson(
    `${agentStudioPath(definitionId)}/schedules/${encodeURIComponent(validateInternalId(bindingId))}/${enabled ? 'enable' : 'disable'}`,
    {}
  ), definitionId);
  if (result.bindingId !== bindingId || (result.status === 'ENABLED') !== enabled) {
    throw new Error('运行计划回执与启停请求不一致，请刷新列表核对后再操作。');
  }
  return result;
}

export async function optimizeAgentStudioPrompt(definitionId: string, request: {
  instruction: string; goal: string; idempotencyKey: string;
}) {
  const raw = object(await postJson(`${agentStudioPath(definitionId)}/draft/prompt-optimizations`, request),
    'Invalid prompt optimization');
  return {
    invocationId: id(raw.invocationId, 'Invalid invocation id'),
    optimizedPrompt: text(raw.optimizedPrompt, 'Invalid optimized prompt'),
    explanation: raw.explanation,
    idempotent: booleanValue(raw.idempotent)
  };
}

function parseStudioSchedule(value: unknown, definitionId: string) {
  const raw = object(value, 'Invalid Agent Studio schedule');
  if (id(raw.definitionId, 'Invalid definition id') !== definitionId) {
    throw new Error('运行计划与当前 Agent 归属不一致，请刷新列表核对后再操作。');
  }
  return {
    bindingId: id(raw.bindingId, 'Invalid binding id'),
    scheduleId: id(raw.scheduleId, 'Invalid schedule id'),
    definitionId,
    name: text(raw.name, 'Invalid schedule name'),
    aliasName: text(raw.aliasName, 'Invalid alias name'),
    cronExpression: text(raw.cronExpression, 'Invalid cron expression'),
    timezone: text(raw.timezone, 'Invalid timezone'),
    status: enumValue(raw.status, ['ENABLED', 'DISABLED'] as const, '运行计划状态异常，请刷新列表核对后再操作。'),
    nextTriggerAt: optionalText(raw.nextTriggerAt),
    lastTriggerAt: optionalText(raw.lastTriggerAt),
    inputSummary: object(raw.inputSummary, 'Invalid schedule input summary')
  };
}

function agentStudioPath(definitionId: string) {
  return `/agent-definitions/${encodeURIComponent(validateInternalId(definitionId))}/studio`;
}

export async function createAgentDefinition(request: CreateAgentDefinitionRequest): Promise<AgentDefinitionDetail> {
  return parseDefinitionDetail(await postJson('/agents', request));
}

export async function createAgentDefinitionRelease(
  definitionId: string,
  request: CreateAgentReleaseRequest
): Promise<AgentReleaseDetail> {
  return parseReleaseDetail(await postJson(`/agents/${encodeURIComponent(validateInternalId(definitionId))}/releases`, request));
}

export async function publishAgentDefinitionRelease(
  definitionId: string,
  releaseId: string,
  request: PublishAgentReleaseRequest
): Promise<AgentReleaseDetail> {
  return parseReleaseDetail(await postJson(
    `/agents/${encodeURIComponent(validateInternalId(definitionId))}/releases/${encodeURIComponent(validateInternalId(releaseId))}/publish`,
    request
  ));
}

export async function putAgentReleaseAlias(
  definitionId: string,
  aliasCode: string,
  request: PutAgentAliasRequest
): Promise<AgentAlias> {
  const alias = parseAlias(await requestJson<unknown>(
    `/agents/${encodeURIComponent(validateInternalId(definitionId))}/aliases/${encodeURIComponent(aliasCode)}`,
    {
      method: 'PUT',
      body: JSON.stringify(request)
    }
  ));
  if (alias.definitionId !== definitionId || alias.aliasCode !== aliasCode || alias.releaseId !== request.releaseId) {
    throw new Error('别名回执与原绑定不一致，请核对目标版本');
  }
  return alias;
}

export async function listAgentCapabilities(query: AgentCapabilityQuery): Promise<AgentCapabilityPage> {
  const params = new URLSearchParams();
  params.set('metadataScope', query.metadataScope);
  appendNumber(params, 'pageSize', query.pageSize);
  setOptionalTextParam(params, 'afterCapabilityVersionId', query.afterCapabilityVersionId);
  return parseCapabilityPage(await requestJson<unknown>(`/agent-capabilities?${params.toString()}`));
}

export async function listAgentModelProfiles(): Promise<AgentModelProfile[]> {
  return loadModelCatalogPages('/agent-model-profiles', parseModelProfile);
}

export async function listAgentSkills(query: AgentSkillQuery = {}): Promise<AgentSkillPage> {
  const params = cursorParams(query);
  if (query.metadataScope) params.set('metadataScope', query.metadataScope);
  return parseSkillPage(await requestJson<unknown>(`/agent-skills?${params.toString()}`));
}

export async function getAgentSkill(definitionId: string): Promise<AgentSkillDetail> {
  const detail = parseSkillDetail(await requestJson<unknown>(
    `/agent-skills/${encodeURIComponent(validateInternalId(definitionId))}`, { cache: 'no-store' }
  ));
  if (detail.definition.definitionId !== definitionId) throw new Error('返回的 Skill 目录不匹配，请刷新后重试');
  return detail;
}

export async function getAgentSkillContent(definitionId: string, releaseId: string): Promise<AgentSkillContentPreview> {
  const raw = object(await requestJson<unknown>(
    `${skillReleasePath(definitionId, releaseId)}/content`,
    { cache: 'no-store' }
  ), 'Invalid Skill content preview');
  if (raw.definitionId !== definitionId || raw.releaseId !== releaseId) throw new Error('正文与所选版本不一致，请重新加载。');
  if (typeof raw.body !== 'string') throw new Error('Invalid Skill body');
  return {
    definitionId: id(raw.definitionId, 'Invalid Skill definition id'),
    releaseId: id(raw.releaseId, 'Invalid Skill release id'),
    releaseNo: number(raw.releaseNo, 'Invalid Skill release no'),
    contentHash: text(raw.contentHash, 'Invalid Skill content hash'),
    body: raw.body,
    resourceRefs: array(raw.resourceRefs, 'Invalid Skill resource references'),
    applicability: object(raw.applicability, 'Invalid Skill applicability')
  };
}

export async function createAgentSkillDefinition(request: CreateAgentSkillDefinitionRequest): Promise<AgentSkillDetail> {
  return parseSkillDetail(await postJson('/agent-skills', request));
}

export async function createAgentSkillRelease(
  definitionId: string,
  request: CreateAgentSkillReleaseRequest
): Promise<AgentSkillRelease> {
  return parseSkillRelease(await postJson(`/agent-skills/${encodeURIComponent(validateInternalId(definitionId))}/releases`, request));
}

export async function publishAgentSkillRelease(
  definitionId: string,
  releaseId: string,
  request: ChangeAgentSkillReleaseStatusRequest
): Promise<AgentSkillRelease> {
  const expected = BigInt(versionString(request.expectedVersionNo)) + 1n;
  const release = parseSkillRelease(await postJson(
    `${skillReleasePath(definitionId, releaseId)}/publish`,
    { metadataScope: request.metadataScope, expectedVersionNo: request.expectedVersionNo }
  ));
  if (release.definitionId !== definitionId || release.releaseId !== releaseId || release.metadataScope !== request.metadataScope
    || release.status !== 'ACTIVE' || BigInt(release.versionNo) !== expected) {
    throw new Error('发布结果与当前 Skill 版本不一致，请核对最新状态');
  }
  return release;
}

export async function listAgentMcpConnections(query: AgentMcpConnectionQuery = {}): Promise<AgentMcpConnectionPage> {
  const params = new URLSearchParams();
  appendNumber(params, 'pageSize', query.pageSize);
  setOptionalTextParam(params, 'afterConnectionId', query.afterConnectionId);
  return parseMcpConnectionPage(await requestJson<unknown>(`/agent-mcp-connections?${params.toString()}`));
}

export async function getAgentMcpConnection(connectionId: string): Promise<AgentMcpConnection> {
  return parseMcpConnection(await requestJson<unknown>(`/agent-mcp-connections/${encodeURIComponent(validateInternalId(connectionId))}`));
}

export async function createAgentMcpConnection(request: CreateAgentMcpConnectionRequest): Promise<AgentMcpConnection> {
  const { code, name, description, transport, endpointUri, credentialBindings, egressPolicy } = request;
  return parseMcpConnection(await postJson('/agent-mcp-connections', {
    code, name, description, transport, endpointUri, credentialBindings, egressPolicy
  }));
}

export async function updateAgentMcpConnection(
  connectionId: string,
  request: UpdateAgentMcpConnectionRequest
): Promise<AgentMcpConnection> {
  const { name, description, transport, endpointUri, credentialBindings, egressPolicy, expectedVersionNo } = request;
  return parseMcpConnection(await requestJson<unknown>(
    `/agent-mcp-connections/${encodeURIComponent(validateInternalId(connectionId))}`,
    {
      method: 'PUT',
      body: JSON.stringify({
        name, description, transport, endpointUri, credentialBindings, egressPolicy, expectedVersionNo: wire.long(expectedVersionNo)
      })
    }
  ));
}

export async function discoverAgentMcpConnection(connectionId: string): Promise<AgentMcpDiscoverySnapshot> {
  return parseMcpDiscoverySnapshot(await requestJson(`/agent-mcp-connections/${encodeURIComponent(validateInternalId(connectionId))}/discover`, { method: 'POST' }));
}

export async function stageAgentMcpTool(connectionId: string, request: import('../../entities/agent/types').StageAgentMcpToolRequest): Promise<import('../../entities/agent/types').AgentMcpToolCandidate> {
  const raw = object(await postJson(`/agent-mcp-connections/${encodeURIComponent(validateInternalId(connectionId))}/stage-tool`, request), 'Invalid MCP tool candidate');
  if (raw.capabilityCode !== request.capabilityCode || raw.capabilityVersion !== request.capabilityVersion
    || typeof raw.contentHash !== 'string' || !/^[a-f0-9]{64}$/.test(raw.contentHash)) {
    throw new Error('暂存回执与请求不符，请核对版本历史。');
  }
  return { capabilityVersionId: id(raw.capabilityVersionId, 'Invalid capability version id'), capabilityId: id(raw.capabilityId, 'Invalid capability id'),
    capabilityCode: text(raw.capabilityCode, 'Invalid capability code'), capabilityVersion: number(raw.capabilityVersion, 'Invalid capability version'),
    status: enumValue(raw.status, ['STAGED'] as const, 'Invalid candidate status'), contentHash: text(raw.contentHash, 'Invalid content hash') };
}

export async function listAgentThreads(
  query: { beforeThreadId?: string; limit?: number } = {}
): Promise<AgentThreadPage> {
  const params = new URLSearchParams();
  setOptionalTextParam(params, 'beforeThreadId', query.beforeThreadId);
  appendNumber(params, 'limit', query.limit);
  const raw = object(await requestJson<unknown>(`/agent-threads?${params.toString()}`), 'Invalid thread page');
  return {
    items: array(raw.items, 'Invalid threads').map(parseThread),
    nextBeforeThreadId: optionalId(raw.nextBeforeThreadId)
  };
}

export async function createAgentThread(request: CreateAgentThreadRequest): Promise<AgentThread> {
  const thread = parseThread(await postJson('/agent-threads', request));
  if (thread.agentDefinitionId !== request.definitionId) throw new Error('新建会话与所选 Agent 定义不一致，请核对后重试');
  return thread;
}

export async function getAgentThreadCreationReceipt(
  request: Required<CreateAgentThreadRequest>, signal?: AbortSignal
): Promise<string | null> {
  const params = new URLSearchParams({
    definitionId: validateInternalId(request.definitionId),
    aliasCode: request.aliasCode,
    idempotencyKey: request.idempotencyKey
  });
  const raw = await requestJson<unknown>(`/agent-threads/receipt?${params}`, { cache: 'no-store', signal });
  if (raw === null) return null;
  const receipt = object(raw, '会话创建回执无效');
  if (receipt.agentDefinitionId !== request.definitionId) throw new Error('会话创建回执与原定义不一致');
  return id(receipt.threadId, '会话创建回执缺少有效的会话 ID');
}

export async function getAgentThread(threadId: string): Promise<AgentThread> {
  return parseThread(await requestJson<unknown>(`/agent-threads/${encodeURIComponent(validateInternalId(threadId))}`));
}

export async function listAgentThreadMessages(
  threadId: string,
  query: { beforeSequence?: string; limit?: number } = {}
): Promise<AgentMessagePage> {
  const params = new URLSearchParams();
  setOptionalTextParam(params, 'beforeSequence', query.beforeSequence);
  appendNumber(params, 'limit', query.limit);
  return parseMessagePage(await requestJson<unknown>(`/agent-threads/${encodeURIComponent(validateInternalId(threadId))}/messages?${params.toString()}`));
}

export async function getAgentThreadMessage(threadId: string, messageId: string): Promise<AgentMessageDetail> {
  return parseMessageDetail(await requestJson<unknown>(
    `/agent-threads/${encodeURIComponent(validateInternalId(threadId))}/messages/${encodeURIComponent(validateInternalId(messageId))}`, { cache: 'no-store' }
  ));
}

export async function getAgentConversation(
  threadId: string,
  query: { beforeSequence?: string; limit?: number } = {},
  signal?: AbortSignal
): Promise<AgentConversationSnapshot> {
  const params = new URLSearchParams();
  if (query.beforeSequence !== undefined) params.set('beforeSequence', versionString(query.beforeSequence));
  appendNumber(params, 'limit', query.limit);
  const path = agentConversationPath(threadId);
  const search = params.toString();
  const raw = object(await requestJson<unknown>(search ? `${path}?${search}` : path, { signal, cache: 'no-store' }),
    'Invalid conversation snapshot');
  const head = parseConversationHead(raw.head, threadId);
  const assistantContentUnavailable = wire.boolean(raw.assistantContentUnavailable);
  const assistantUnavailable = assistantContentUnavailable || head.assistantSourceUnavailable;
  const messages = array(raw.messages, 'Invalid conversation messages').map((value) => {
    const message = object(value, 'Invalid conversation message');
    const summary = parseMessageSummary(message.summary);
    if (summary.threadId !== threadId) throw new Error('Invalid conversation message thread id');
    const contentAvailable = summary.contentAvailable && !(assistantUnavailable && summary.role === 'ASSISTANT');
    return { ...summary, contentAvailable, content: contentAvailable ? message.content : undefined };
  });
  return {
    head, messages,
    runs: array(raw.runs, 'Invalid conversation runs').map(parseConversationRun),
    nextBeforeSequenceExclusive: optionalId(raw.nextBeforeSequenceExclusive),
    assistantContentUnavailable
  };
}

export function streamAgentConversation(
  threadId: string,
  onEvent: (event: AgentConversationEvent) => void,
  { signal, lastEventId, onOpen }: Omit<EventStreamOptions, 'postBody'> = {}
): Promise<void> {
  return requestEventStream(`${agentConversationPath(threadId)}/stream`, (event) => {
    if (event.event === 'unavailable') {
      onEvent({ type: 'unavailable' });
      return false;
    }
    let head: AgentConversationHead;
    try {
      if (event.event !== 'conversation') throw new Error('Invalid conversation event');
      head = parseConversationHead(JSON.parse(event.data), threadId);
      if (event.id !== head.cursor) throw new Error('Invalid conversation event cursor');
    } catch {
      throw new ApiError('server', '会话更新格式无效', undefined, 'INVALID_CONVERSATION_EVENT');
    }
    onEvent({ type: 'conversation', head });
  }, { signal, lastEventId, onOpen });
}

function agentConversationPath(threadId: string): string {
  return `/agent-threads/${encodeURIComponent(validateInternalId(threadId))}/conversation`;
}

export async function createAgentThreadRun(
  threadId: string,
  request: CreateAgentThreadRunRequest
): Promise<AgentRunSubmission> {
  return parseRunSubmission(await postJson(`/agent-threads/${encodeURIComponent(validateInternalId(threadId))}/runs`, request));
}

export async function getAgentThreadRunReceipt(threadId: string, idempotencyKey: string): Promise<AgentRunSubmission | null> {
  const params = new URLSearchParams({ idempotencyKey });
  const raw = await requestJson<unknown>(
    `/agent-threads/${encodeURIComponent(validateInternalId(threadId))}/runs/receipt?${params}`, { cache: 'no-store' }
  );
  return raw === null ? null : parseRunSubmission(raw);
}

export async function listAgentRuns(query: ListAgentRunsQuery = {}): Promise<AgentRunPage> {
  const params = new URLSearchParams();
  (query.status ?? []).forEach((status) => params.append('status', status));
  setOptionalTextParam(params, 'createdFrom', query.createdFrom);
  setOptionalTextParam(params, 'createdTo', query.createdTo);
  setOptionalTextParam(params, 'beforeRunId', query.beforeRunId);
  appendNumber(params, 'limit', query.limit);
  return parseRunPage(await requestJson<unknown>(`/agent-runs?${params.toString()}`));
}

export async function getAgentRun(runId: string, signal?: AbortSignal): Promise<AgentRunDetail> {
  const detail = parseRunDetail(await requestJson<unknown>(`/agent-runs/${encodeURIComponent(validateInternalId(runId))}`,
    { signal, cache: 'no-store' }));
  if (detail.run.runId !== runId) throw new Error('返回的运行记录与当前选择不一致');
  return detail;
}

export async function cancelAgentRun(runId: string, idempotencyKey: string): Promise<AgentRunCancellation> {
  return parseRunCancellation(await postJson(`/agent-runs/${encodeURIComponent(validateInternalId(runId))}/cancel`, { idempotencyKey }));
}

export async function listAgentRunEvents(
  runId: string,
  query: { afterSequence?: string; limit?: number } = {},
  signal?: AbortSignal
): Promise<AgentRunEventPage> {
  const params = new URLSearchParams();
  setOptionalTextParam(params, 'afterSequence', query.afterSequence);
  appendNumber(params, 'limit', query.limit);
  const page = parseEventPage(await requestJson<unknown>(
    `/agent-runs/${encodeURIComponent(validateInternalId(runId))}/events?${params.toString()}`, { signal, cache: 'no-store' }
  ));
  if (page.items.some(event => event.runId !== runId)) throw new Error('事件与当前运行不一致');
  return page;
}

export async function streamAgentRunEvents(
  runId: string,
  onEvent: (event: AgentRunEvent) => void,
  options: { signal?: AbortSignal; lastEventId?: string; onOpen?: () => void } = {}
): Promise<void> {
  await requestEventStream(
    `/agent-runs/${encodeURIComponent(validateInternalId(runId))}/stream`,
    event => {
      const item = parseEvent(JSON.parse(event.data));
      if (item.runId !== runId) throw new Error('事件与当前运行不一致');
      onEvent(item);
    },
    options
  );
}

export async function replayAgentRun(
  runId: string,
  request: { idempotencyKey: string; content?: unknown }
): Promise<AgentRunReplay> {
  const replay = replayFrom(runId, await postJson(`/agent-runs/${encodeURIComponent(validateInternalId(runId))}/replays`, request));
  if (replay.mode !== (request.content === undefined ? 'REPLAY' : 'FORK')) {
    throw new Error('回执中的重放方式与请求不一致');
  }
  return replay;
}

export async function getAgentRunReplayReceipt(runId: string, idempotencyKey: string, signal?: AbortSignal) {
  const params = new URLSearchParams({ idempotencyKey });
  const raw = await requestJson<unknown>(
    `/agent-runs/${encodeURIComponent(validateInternalId(runId))}/replays/receipt?${params}`, { signal, cache: 'no-store' }
  );
  return raw === null ? null : replayFrom(runId, raw);
}

function replayFrom(runId: string, raw: unknown) {
  const replay = parseRunReplay(raw);
  if (replay.sourceRunId !== runId) throw new Error('重放结果与原运行不一致');
  return replay;
}

export async function listAgentRunReplays(runId: string, signal?: AbortSignal): Promise<AgentRunReplay[]> {
  const raw = await requestJson<unknown>(`/agent-runs/${encodeURIComponent(validateInternalId(runId))}/replays`,
    { signal, cache: 'no-store' });
  const replays = array(raw, 'Invalid run replay list').map(parseRunReplay);
  if (replays.some(replay => replay.sourceRunId !== runId && replay.replayRunId !== runId)) {
    throw new Error('重放记录与当前运行不一致');
  }
  return replays;
}

export async function listAgentApprovals(query: ListAgentApprovalsQuery = {}): Promise<AgentApprovalPage> {
  const params = new URLSearchParams();
  setOptionalTextParam(params, 'afterApprovalId', query.afterApprovalId);
  appendNumber(params, 'limit', query.limit);
  return parseApprovalPage(await requestJson<unknown>(`/agent-approvals?${params.toString()}`));
}

export async function getAgentApproval(approvalId: string): Promise<AgentApprovalSummary> {
  return parseApprovalDetail(await requestJson<unknown>(`/agent-approvals/${encodeURIComponent(validateInternalId(approvalId))}`)).approval;
}

export async function getAgentApprovalPreview(approvalId: string): Promise<AgentApprovalPreview> {
  const raw = object(await requestJson<unknown>(
    `/agent-approvals/${encodeURIComponent(validateInternalId(approvalId))}/preview`, { cache: 'no-store' }
  ), 'Invalid approval preview');
  return {
    detail: parseApprovalDetail(raw.detail),
    capabilityCode: text(raw.capabilityCode, 'Invalid approval capability'),
    capabilityVersion: versionString(raw.capabilityVersion, 'Invalid approval capability version'),
    requesterType: enumValue(raw.requesterType, principalTypes, 'Invalid approval requester'),
    requesterId: optionalId(raw.requesterId),
    arguments: raw.arguments,
    argumentsAvailable: booleanValue(raw.argumentsAvailable),
    previewTruncated: booleanValue(raw.previewTruncated),
    canDecide: booleanValue(raw.canDecide),
    decisionUnavailableReason: optionalText(raw.decisionUnavailableReason)
  };
}

export async function approveAgentApproval(
  approvalId: string,
  request: DecideAgentApprovalRequest
): Promise<AgentApprovalDecisionResult> {
  return parseApprovalDecisionResult(await postJson(`/agent-approvals/${encodeURIComponent(validateInternalId(approvalId))}/approve`, request));
}

export async function rejectAgentApproval(
  approvalId: string,
  request: DecideAgentApprovalRequest
): Promise<AgentApprovalDecisionResult> {
  return parseApprovalDecisionResult(await postJson(`/agent-approvals/${encodeURIComponent(validateInternalId(approvalId))}/reject`, request));
}

export async function listAgentUsage(query: ListAgentUsageQuery = {}): Promise<import('../../entities/agent/types').AgentUsageSummary> {
  const params = new URLSearchParams();
  setOptionalTextParam(params, 'occurredFromInclusive', query.occurredFromInclusive);
  setOptionalTextParam(params, 'occurredToExclusive', query.occurredToExclusive);
  setOptionalTextParam(params, 'definitionId', query.definitionId);
  setOptionalTextParam(params, 'capabilityCode', query.capabilityCode);
  setOptionalTextParam(params, 'capabilityVersion', query.capabilityVersion);
  appendNumber(params, 'limit', query.limit);
  const raw = object(await requestJson<unknown>(`/agent-usage?${params.toString()}`), 'Invalid agent usage summary');
  return {
    rows: array(raw.rows, 'Invalid agent usage rows').map((item) => {
      const row = object(item, 'Invalid agent usage row');
      const capability = row.capability == null ? undefined : object(row.capability, 'Invalid agent usage capability');
      return {
        definitionId: optionalId(row.definitionId),
        capability: capability
          ? {
              code: text(capability.code, 'Invalid agent usage capability code'),
              version: number(capability.version, 'Invalid agent usage capability version')
            }
          : undefined,
        usageCode: text(row.usageCode, 'Invalid agent usage code'),
        budgetUnit: enumValue(row.budgetUnit, budgetUnits, 'Invalid agent usage unit'),
        totalAmount: textish(row.totalAmount, 'Invalid agent usage total'),
        entryCount: versionString(row.entryCount, 'Invalid agent usage count')
      };
    })
  };
}

export async function listAgentPolicies(query: ListAgentPoliciesQuery = {}): Promise<AgentPolicyPage> {
  const params = new URLSearchParams();
  (query.scope ?? []).forEach((scope) => params.append('scope', scope));
  setOptionalTextParam(params, 'afterPolicyId', query.afterPolicyId);
  appendNumber(params, 'limit', query.limit);
  return parsePolicyPage(await requestJson<unknown>(`/agent-policies?${params.toString()}`));
}

export async function getAgentPlatformPolicy(): Promise<AgentPolicy> {
  return parsePolicy(await requestJson<unknown>('/agent-policies/platform'));
}

export async function getAgentPolicy(scope: AgentPolicyScope, scopeRef?: string): Promise<AgentPolicy> {
  return parsePolicy(await requestJson<unknown>(policyPath(scope, scopeRef)));
}

export async function putAgentPolicy(
  scope: AgentPolicyScope,
  scopeRef: string | undefined,
  request: PutAgentPolicyRequest
): Promise<AgentPolicy> {
  return parsePolicy(await requestJson<unknown>(policyPath(scope, scopeRef), {
    method: 'PUT',
    body: JSON.stringify(request)
  }));
}

function policyPath(scope: AgentPolicyScope, scopeRef?: string) {
  return scopeRef
    ? `/agent-policies/${encodeURIComponent(scope)}/${encodeURIComponent(scopeRef)}`
    : `/agent-policies/${encodeURIComponent(scope)}`;
}

function postJson(path: string, body: unknown) {
  return requestJson<unknown>(path, {
    method: 'POST',
    body: JSON.stringify(body)
  });
}

function cursorParams(query: AgentCursorQuery) {
  const params = new URLSearchParams();
  appendNumber(params, 'pageSize', query.pageSize);
  setOptionalTextParam(params, 'afterDefinitionId', query.afterDefinitionId);
  return params;
}

function parseDefinitionPage(value: unknown): AgentDefinitionPage {
  const raw = object(value, 'Invalid agent definition page');
  return {
    items: array(raw.items, 'Invalid agent definition items').map(parseDefinitionSummary),
    nextDefinitionId: optionalId(raw.nextDefinitionId)
  };
}

function parseDefinitionDetail(value: unknown): AgentDefinitionDetail {
  const raw = object(value, 'Invalid agent definition detail');
  return {
    definition: parseDefinitionSummary(raw.definition),
    releases: array(raw.releases, 'Invalid agent releases').map(parseReleaseDetail),
    aliases: array(raw.aliases, 'Invalid agent aliases').map(parseAlias)
  };
}

function parseDefinitionSummary(value: unknown): AgentDefinitionSummary {
  const raw = object(value, 'Invalid agent definition');
  return {
    definitionId: id(raw.definitionId, 'Invalid agent definition id'),
    metadataScope: metadataScopeField(raw, metadataScopes),
    code: text(raw.code, 'Invalid agent definition code'),
    name: text(raw.name, 'Invalid agent definition name'),
    description: optionalText(raw.description),
    status: enumValue(raw.status, definitionStatuses, 'Invalid agent definition status'),
    lastReleaseNo: number(raw.lastReleaseNo, 'Invalid agent definition release no'),
    studioAvailable: booleanValue(raw.studioAvailable),
    previewAvailable: booleanValue(raw.previewAvailable),
    versionNo: versionString(raw.versionNo, 'Invalid agent definition version'),
    createdAt: text(raw.createdAt, 'Invalid agent definition createdAt'),
    updatedAt: text(raw.updatedAt, 'Invalid agent definition updatedAt')
  };
}

function parseReleaseDetail(value: unknown): AgentReleaseDetail {
  const raw = object(value, 'Invalid agent release');
  const content = object(raw.content, 'Invalid agent release content');
  const retentionPolicy = object(content.retentionPolicy, 'Invalid agent retention policy');
  const timingPolicy = object(content.timingPolicy, 'Invalid agent timing policy');
  return {
    releaseId: id(raw.releaseId, 'Invalid agent release id'),
    definitionId: id(raw.definitionId, 'Invalid agent release definition id'),
    metadataScope: metadataScopeField(raw, metadataScopes),
    releaseNo: number(raw.releaseNo, 'Invalid agent release no'),
    status: enumValue(raw.status, releaseStatuses, 'Invalid agent release status'),
    content: {
      modelProfileCode: text(content.modelProfileCode, 'Invalid agent model profile'),
      requiredProviderCapabilities: stringArray(content.requiredProviderCapabilities),
      inputMessageClassification: enumValue(content.inputMessageClassification, dataClassifications, 'Invalid input classification'),
      outputMessageClassification: enumValue(content.outputMessageClassification, dataClassifications, 'Invalid output classification'),
      outputSchemaDigest: optionalText(content.outputSchemaDigest),
      retentionPolicy: {
        messageContent: text(retentionPolicy.messageContent, 'Invalid retention messageContent'),
        toolArguments: text(retentionPolicy.toolArguments, 'Invalid retention toolArguments'),
        toolResult: text(retentionPolicy.toolResult, 'Invalid retention toolResult'),
        approvalFrozenArguments: text(retentionPolicy.approvalFrozenArguments, 'Invalid retention approval')
      },
      timingPolicy: {
        approvalTtl: text(timingPolicy.approvalTtl, 'Invalid approval ttl')
      },
      audiences: stringArray(content.audiences),
      allowedPrincipalTypes: enumArray(content.allowedPrincipalTypes, principalTypes, 'Invalid principal types'),
      allowedAuthenticationMethods: enumArray(content.allowedAuthenticationMethods, authenticationMethods, 'Invalid auth methods'),
      maxModelTurns: number(content.maxModelTurns, 'Invalid maxModelTurns'),
      maxToolCalls: number(content.maxToolCalls, 'Invalid maxToolCalls'),
      maxWriteActions: number(content.maxWriteActions, 'Invalid maxWriteActions'),
      maxWallClockMillis: versionString(content.maxWallClockMillis, 'Invalid maxWallClockMillis'),
      maxInputTokens: versionString(content.maxInputTokens, 'Invalid maxInputTokens'),
      maxOutputTokens: versionString(content.maxOutputTokens, 'Invalid maxOutputTokens'),
      maxOutputBytes: versionString(content.maxOutputBytes, 'Invalid maxOutputBytes'),
      minimumRiskLevel: enumValue(content.minimumRiskLevel, riskLevels, 'Invalid minimum risk level'),
      minimumApprovalMode: enumValue(content.minimumApprovalMode, approvalModes, 'Invalid approval mode'),
      systemInstructionPresent: booleanValue(content.systemInstructionPresent),
      systemInstructionBytes: number(content.systemInstructionBytes, 'Invalid instruction bytes'),
      systemInstructionDigest: optionalText(content.systemInstructionDigest)
    },
    capabilityBindings: array(raw.capabilityBindings, 'Invalid capability bindings').map(parseCapabilityBinding),
    skillBindings: array(raw.skillBindings, 'Invalid skill bindings').map(parseSkillBinding),
    idempotencyKey: optionalText(raw.idempotencyKey),
    requestHash: optionalText(raw.requestHash),
    contentHash: optionalText(raw.contentHash),
    createdBy: optionalId(raw.createdBy),
    createdAt: text(raw.createdAt, 'Invalid agent release createdAt'),
    publishedBy: optionalId(raw.publishedBy),
    publishedAt: optionalText(raw.publishedAt),
    retiredBy: optionalId(raw.retiredBy),
    retiredAt: optionalText(raw.retiredAt),
    versionNo: versionString(raw.versionNo, 'Invalid agent release version')
  };
}

function parseAlias(value: unknown): AgentAlias {
  const raw = object(value, 'Invalid agent alias');
  return {
    aliasId: id(raw.aliasId, 'Invalid agent alias id'),
    definitionId: id(raw.definitionId, 'Invalid agent alias definition id'),
    aliasCode: text(raw.aliasCode, 'Invalid alias code'),
    releaseId: id(raw.releaseId, 'Invalid alias release id'),
    status: enumValue(raw.status, ['ACTIVE', 'DISABLED'] as const, 'Invalid alias status'),
    createdBy: optionalId(raw.createdBy),
    createdAt: text(raw.createdAt, 'Invalid alias createdAt'),
    updatedBy: optionalId(raw.updatedBy),
    updatedAt: optionalText(raw.updatedAt),
    versionNo: versionString(raw.versionNo, 'Invalid alias version')
  };
}

function parseCapabilityPage(value: unknown): AgentCapabilityPage {
  const raw = object(value, 'Invalid capability page');
  return {
    items: array(raw.items, 'Invalid capabilities').map(parseCapability),
    nextCapabilityVersionId: optionalId(raw.nextCapabilityVersionId)
  };
}

function parseCapability(value: unknown): AgentCapability {
  const raw = object(value, 'Invalid capability');
  return {
    capabilityVersionId: id(raw.capabilityVersionId, 'Invalid capability id'),
    metadataScope: metadataScopeField(raw, metadataScopes),
    capabilityCode: text(raw.capabilityCode, 'Invalid capability code'),
    capabilityVersion: number(raw.capabilityVersion, 'Invalid capability version'),
    executionTarget: enumValue(raw.executionTarget, capabilityExecutionTargets, 'Invalid execution target'),
    status: enumValue(raw.status, capabilityStatuses, 'Invalid capability status'),
    dataClassification: enumValue(raw.dataClassification, dataClassifications, 'Invalid capability classification'),
    requiredPermissions: stringArray(raw.requiredPermissions),
    allowedPrincipalTypes: enumArray(raw.allowedPrincipalTypes, principalTypes, 'Invalid allowed principals'),
    allowedAuthenticationMethods: enumArray(raw.allowedAuthenticationMethods, authenticationMethods, 'Invalid allowed auth methods'),
    audiences: stringArray(raw.audiences),
    riskLevel: enumValue(raw.riskLevel, riskLevels, 'Invalid capability risk'),
    minimumApprovalMode: enumValue(raw.minimumApprovalMode, approvalModes, 'Invalid capability approval mode'),
    idempotencyMode: enumValue(raw.idempotencyMode, idempotencyModes, 'Invalid idempotency mode'),
    timeoutMillis: id(raw.timeoutMillis, 'Invalid timeout'),
    maxInputBytes: versionString(raw.maxInputBytes, 'Invalid max input bytes'),
    maxOutputBytes: versionString(raw.maxOutputBytes, 'Invalid max output bytes'),
    contentHash: optionalText(raw.contentHash),
    publishedAt: optionalText(raw.publishedAt)
  };
}

function parseModelProfile(value: unknown): AgentModelProfile {
  const raw = object(value, 'Invalid model profile');
  return {
    code: text(raw.code, 'Invalid model profile code'),
    maxInputTokens: number(raw.maxInputTokens, 'Invalid max input tokens'),
    maxOutputTokens: number(raw.maxOutputTokens, 'Invalid max output tokens')
  };
}

function parseSkillPage(value: unknown): AgentSkillPage {
  const raw = object(value, 'Invalid skill page');
  return {
    items: array(raw.items, 'Invalid skills').map(parseSkillSummary),
    nextDefinitionId: optionalId(raw.nextDefinitionId)
  };
}

function parseSkillDetail(value: unknown): AgentSkillDetail {
  const raw = object(value, 'Invalid skill detail');
  const definition = parseSkillSummary(raw.definition);
  const releases = array(raw.releases, 'Invalid skill releases').map(parseSkillRelease);
  if (releases.some(item => item.definitionId !== definition.definitionId || item.metadataScope !== definition.metadataScope)
    || new Set(releases.map(item => item.releaseId)).size !== releases.length) {
    throw new Error('Skill 版本与所属目录不一致，请重新加载');
  }
  return { definition, releases };
}

function parseSkillSummary(value: unknown): AgentSkillSummary {
  const raw = object(value, 'Invalid skill');
  return {
    definitionId: id(raw.definitionId, 'Invalid skill id'),
    metadataScope: metadataScopeField(raw, metadataScopes),
    skillCode: text(raw.skillCode, 'Invalid skill code'),
    skillName: text(raw.skillName, 'Invalid skill name'),
    description: optionalText(raw.description),
    status: enumValue(raw.status, ['ACTIVE', 'DISABLED'] as const, 'Invalid skill status'),
    lastReleaseNo: number(raw.lastReleaseNo, 'Invalid skill release no'),
    versionNo: versionString(raw.versionNo, 'Invalid skill version'),
    createdAt: text(raw.createdAt, 'Invalid skill createdAt'),
    updatedAt: text(raw.updatedAt, 'Invalid skill updatedAt')
  };
}

function parseSkillRelease(value: unknown): AgentSkillRelease {
  const raw = object(value, 'Invalid skill release');
  return {
    releaseId: id(raw.releaseId, 'Invalid skill release id'),
    definitionId: id(raw.definitionId, 'Invalid skill release definition id'),
    metadataScope: metadataScopeField(raw, metadataScopes),
    releaseNo: number(raw.releaseNo, 'Invalid skill release no'),
    status: enumValue(raw.status, skillStatuses, 'Invalid skill release status'),
    bodyAvailable: booleanValue(raw.bodyAvailable),
    bodyBytes: number(raw.bodyBytes, 'Invalid body bytes'),
    bodyDigest: optionalText(raw.bodyDigest),
    resourcesDigest: optionalText(raw.resourcesDigest),
    applicabilityDigest: optionalText(raw.applicabilityDigest),
    skillDependencies: array(raw.skillDependencies, 'Invalid skill dependencies').map((item) => {
      const dependency = object(item, 'Invalid skill dependency');
      return {
        skillReleaseId: id(dependency.skillReleaseId, 'Invalid skill dependency id'),
        skillCode: text(dependency.skillCode, 'Invalid skill dependency code'),
        releaseNo: number(dependency.releaseNo, 'Invalid skill dependency release no')
      };
    }),
    capabilityDependencies: array(raw.capabilityDependencies, 'Invalid capability dependencies').map(parseCapabilityDependency),
    idempotencyKey: optionalText(raw.idempotencyKey),
    requestHash: optionalText(raw.requestHash),
    contentHash: optionalText(raw.contentHash),
    createdByType: optionalEnum(raw.createdByType, principalTypes, 'Invalid skill creator type'),
    createdById: optionalId(raw.createdById),
    createdAt: text(raw.createdAt, 'Invalid skill release createdAt'),
    publishedByType: optionalEnum(raw.publishedByType, principalTypes, 'Invalid skill publisher type'),
    publishedById: optionalId(raw.publishedById),
    publishedAt: optionalText(raw.publishedAt),
    retiredByType: optionalEnum(raw.retiredByType, principalTypes, 'Invalid skill retired type'),
    retiredById: optionalId(raw.retiredById),
    retiredAt: optionalText(raw.retiredAt),
    versionNo: versionString(raw.versionNo, 'Invalid skill release version')
  };
}

function parseMcpConnectionPage(value: unknown): AgentMcpConnectionPage {
  const raw = object(value, 'Invalid MCP connection page');
  return {
    items: array(raw.items, 'Invalid MCP connections').map(parseMcpConnection),
    nextConnectionId: optionalId(raw.nextConnectionId)
  };
}

function parseMcpConnection(value: unknown): AgentMcpConnection {
  const raw = object(value, 'Invalid MCP connection');
  return {
    connectionId: id(raw.connectionId, 'Invalid MCP connection id'),
    appId: optionalId(raw.appId),
    tenantId: optionalId(raw.tenantId),
    connectionCode: text(raw.connectionCode, 'Invalid MCP connection code'),
    connectionName: text(raw.connectionName, 'Invalid MCP connection name'),
    description: optionalText(raw.description),
    transport: enumValue(raw.transport, mcpTransports, 'Invalid MCP transport'),
    endpointUri: text(raw.endpointUri, 'Invalid MCP endpoint'),
    credentialBindings: array(raw.credentialBindings, 'Invalid MCP credential bindings').map(value => {
      const binding = object(value, 'Invalid MCP credential binding');
      return {
        header: text(binding.header, 'Invalid MCP credential header'),
        scheme: enumValue(binding.scheme, ['API_KEY', 'BEARER'] as const, 'Invalid MCP credential scheme'),
        credentialId: optionalId(binding.credentialId)
      };
    }),
    egressPolicy: raw.egressPolicy == null ? undefined : object(raw.egressPolicy, 'Invalid egress policy'),
    recentDiscovery: raw.recentDiscovery == null ? undefined : parseMcpDiscoverySnapshot(raw.recentDiscovery),
    discoveryCurrent: booleanValue(raw.discoveryCurrent),
    unavailableReason: optionalText(raw.unavailableReason),
    status: enumValue(raw.status, mcpStatuses, 'Invalid MCP status'),
    createdByType: optionalEnum(raw.createdByType, principalTypes, 'Invalid MCP creator type'),
    createdById: optionalId(raw.createdById),
    createdAt: text(raw.createdAt, 'Invalid MCP createdAt'),
    updatedByType: optionalEnum(raw.updatedByType, principalTypes, 'Invalid MCP updater type'),
    updatedById: optionalId(raw.updatedById),
    updatedAt: optionalText(raw.updatedAt),
    versionNo: versionString(raw.versionNo, 'Invalid MCP version')
  };
}

function parseMcpDiscoverySnapshot(value: unknown): AgentMcpDiscoverySnapshot {
  const raw = object(value, 'Invalid MCP snapshot');
  return {
    snapshotId: id(raw.snapshotId, 'Invalid MCP snapshot id'),
    appId: optionalId(raw.appId),
    tenantId: optionalId(raw.tenantId),
    connectionId: id(raw.connectionId, 'Invalid MCP snapshot connection id'),
    snapshotNo: number(raw.snapshotNo, 'Invalid MCP snapshot no'),
    connectionVersionNo: raw.connectionVersionNo == null ? undefined : versionString(raw.connectionVersionNo),
    toolsPayload: Array.isArray(raw.toolsPayload) ? raw.toolsPayload : [],
    resourcesPayload: Array.isArray(raw.resourcesPayload) ? raw.resourcesPayload : [],
    promptsPayload: Array.isArray(raw.promptsPayload) ? raw.promptsPayload : [],
    resourceTemplatesPayload: Array.isArray(raw.resourceTemplatesPayload) ? raw.resourceTemplatesPayload : [],
    discoveryStatus: enumValue(raw.discoveryStatus, discoveryStatuses, 'Invalid MCP discovery status'),
    schemaDigest: optionalText(raw.schemaDigest),
    failureCode: optionalText(raw.failureCode),
    failureMessage: optionalText(raw.failureMessage),
    discoveredByType: optionalEnum(raw.discoveredByType, principalTypes, 'Invalid MCP discoverer type'),
    discoveredById: optionalId(raw.discoveredById),
    discoveredAt: text(raw.discoveredAt, 'Invalid MCP discoveredAt')
  };
}

function parseThread(value: unknown): AgentThread {
  const raw = object(value, 'Invalid thread');
  return {
    threadId: id(raw.threadId, 'Invalid thread id'),
    latestRunId: optionalId(raw.latestRunId),
    continuationBlockCode: optionalText(raw.continuationBlockCode),
    agentDefinitionId: id(raw.agentDefinitionId, 'Invalid thread definition id'),
    agentReleaseId: id(raw.agentReleaseId, 'Invalid thread release id'),
    creatorPrincipalType: enumValue(raw.creatorPrincipalType, principalTypes, 'Invalid thread creator type'),
    creatorPrincipalId: optionalId(raw.creatorPrincipalId),
    authenticationMethod: enumValue(raw.authenticationMethod, authenticationMethods, 'Invalid thread auth method'),
    lastMessageSequence: versionString(raw.lastMessageSequence, 'Invalid thread message sequence'),
    createdAt: text(raw.createdAt, 'Invalid thread createdAt'),
    versionNo: versionString(raw.versionNo, 'Invalid thread version'),
    idempotentReplay: booleanValue(raw.idempotentReplay)
  };
}

function parseMessagePage(value: unknown): AgentMessagePage {
  const raw = object(value, 'Invalid message page');
  return {
    items: array(raw.items, 'Invalid messages').map(parseMessageSummary),
    nextBeforeSequenceExclusive: optionalId(raw.nextBeforeSequenceExclusive)
  };
}

function parseMessageSummary(value: unknown): AgentMessageSummary {
  const raw = object(value, 'Invalid message');
  return {
    messageId: id(raw.messageId, 'Invalid message id'),
    threadId: id(raw.threadId, 'Invalid message thread id'),
    runId: optionalId(raw.runId),
    messageSequence: versionString(raw.messageSequence, 'Invalid message sequence'),
    role: enumValue(raw.role, messageRoles, 'Invalid message role'),
    dataClassification: enumValue(raw.dataClassification, dataClassifications, 'Invalid message classification'),
    safeSummary: optionalText(raw.safeSummary) ?? '',
    contentAvailable: booleanValue(raw.contentAvailable),
    retentionExpiresAt: optionalText(raw.retentionExpiresAt),
    redactedAt: optionalText(raw.redactedAt),
    createdByType: optionalEnum(raw.createdByType, principalTypes, 'Invalid message creator type'),
    createdById: optionalId(raw.createdById),
    createdAt: text(raw.createdAt, 'Invalid message createdAt')
  };
}

function parseMessageDetail(value: unknown): AgentMessageDetail {
  const summary = parseMessageSummary(value);
  const raw = object(value, 'Invalid message detail');
  return { ...summary, content: raw.content };
}

function parseConversationHead(value: unknown, threadId: string): AgentConversationHead {
  const raw = object(value, 'Invalid conversation head');
  if (id(raw.threadId) !== threadId) throw new Error('Invalid conversation head thread id');
  const cursor = wire.string(raw.cursor);
  if (!/^[0-9a-f]{64}$/.test(cursor)) throw new Error('Invalid conversation cursor');
  return {
    threadId, cursor,
    executionPurpose: wire.oneOf(['PRODUCTION', 'PREVIEW', 'EVALUATION'] as const)(raw.executionPurpose),
    lastMessageSequence: versionString(raw.lastMessageSequence, 'Invalid conversation message sequence'),
    continuationBlockCode: raw.continuationBlockCode == null ? undefined : wire.text(raw.continuationBlockCode),
    assistantSourceUnavailable: wire.boolean(raw.assistantSourceUnavailable),
    approvalReadAllowed: wire.boolean(raw.approvalReadAllowed),
    latestRun: raw.latestRun == null ? undefined : parseConversationRun(raw.latestRun)
  };
}

function parseConversationRun(value: unknown): AgentConversationRun {
  const raw = object(value, 'Invalid conversation run');
  return {
    runId: id(raw.runId),
    inputMessageId: id(raw.inputMessageId),
    finalMessageId: optionalId(raw.finalMessageId),
    status: wire.oneOf(runStatuses)(raw.status),
    phase: raw.phase == null ? undefined : wire.oneOf(stepTypes)(raw.phase),
    safeErrorCode: raw.safeErrorCode == null ? undefined : wire.text(raw.safeErrorCode),
    approvalIds: array(raw.approvalIds, 'Invalid conversation approvals').map((value) => id(value))
  };
}

function parseRunSubmission(value: unknown): AgentRunSubmission {
  const raw = object(value, 'Invalid run submission');
  return {
    threadId: id(raw.threadId, 'Invalid submission thread id'),
    inputMessageId: id(raw.inputMessageId, 'Invalid submission input message id'),
    runId: id(raw.runId, 'Invalid submission run id'),
    asyncJobId: optionalId(raw.asyncJobId),
    messageSequence: versionString(raw.messageSequence, 'Invalid submission message sequence'),
    status: enumValue(raw.status, runStatuses, 'Invalid submission status'),
    threadCreated: booleanValue(raw.threadCreated),
    idempotentReplay: booleanValue(raw.idempotentReplay)
  };
}

function parseRunReplay(value: unknown): AgentRunReplay {
  const raw = object(value, 'Invalid run replay');
  if (raw.sourceRunId === raw.replayRunId) throw new Error('重放运行与原运行不能相同');
  const submission = raw.submission == null ? undefined : parseRunSubmission(raw.submission);
  if (submission && submission.runId !== raw.replayRunId) throw new Error('提交回执与重放运行不一致');
  return {
    replayId: id(raw.replayId, 'Invalid run replay id'),
    sourceRunId: id(raw.sourceRunId, 'Invalid source run id'),
    replayRunId: id(raw.replayRunId, 'Invalid replay run id'),
    mode: enumValue(raw.mode, ['REPLAY', 'FORK'] as const, 'Invalid replay mode'),
    requestedByType: enumValue(raw.requestedByType, principalTypes, 'Invalid replay requester type'),
    requestedById: id(raw.requestedById, 'Invalid replay requester id'),
    createdAt: text(raw.createdAt, 'Invalid replay createdAt'),
    submission
  };
}

function parseRunPage(value: unknown): AgentRunPage {
  const raw = object(value, 'Invalid run page');
  return {
    items: array(raw.items, 'Invalid runs').map(parseRunSummary),
    nextRunId: optionalId(raw.nextRunId)
  };
}

function parseRunDetail(value: unknown): AgentRunDetail {
  const raw = object(value, 'Invalid run detail');
  const run = parseRunSummary(raw.run);
  const result = raw.result == null ? undefined : parseAcceptedResult(raw.result);
  if (result && (run.status !== 'SUCCEEDED' || result.runId !== run.runId
    || (run.finalMessageId && run.finalMessageId !== result.finalMessageId))) {
    throw new Error('Invalid accepted result association');
  }
  const steps = array(raw.steps, 'Invalid run steps').map(parseRunStep);
  const toolCalls = array(raw.toolCalls, 'Invalid tool calls').map(parseToolCall);
  if (steps.some(step => step.runId !== run.runId) || toolCalls.some(call => call.runId !== run.runId)) {
    throw new Error('步骤或工具调用与当前运行不一致');
  }
  return { run, steps, toolCalls, result };
}

function parseRunSummary(value: unknown): AgentRunSummary {
  const raw = object(value, 'Invalid run');
  return {
    runId: id(raw.runId, 'Invalid run id'),
    threadId: id(raw.threadId, 'Invalid run thread id'),
    agentReleaseId: id(raw.agentReleaseId, 'Invalid run release id'),
    inputMessageId: id(raw.inputMessageId, 'Invalid run input message id'),
    asyncJobId: optionalId(raw.asyncJobId),
    status: enumValue(raw.status, runStatuses, 'Invalid run status'),
    currentStepId: optionalId(raw.currentStepId),
    approvalNeeded: booleanValue(raw.approvalNeeded),
    lastEventSequence: optionalId(raw.lastEventSequence),
    finalMessageId: optionalId(raw.finalMessageId),
    safeErrorCode: optionalText(raw.safeErrorCode),
    createdAt: text(raw.createdAt, 'Invalid run createdAt'),
    deadlineAt: optionalText(raw.deadlineAt),
    startedAt: optionalText(raw.startedAt),
    terminalAt: optionalText(raw.terminalAt),
    traceId: optionalText(raw.traceId),
    versionNo: versionString(raw.versionNo, 'Invalid run version')
  };
}

function parseRunStep(value: unknown): AgentRunStep {
  const raw = object(value, 'Invalid run step');
  return {
    stepId: id(raw.stepId, 'Invalid step id'),
    runId: id(raw.runId, 'Invalid step run id'),
    stepNo: versionString(raw.stepNo, 'Invalid step no'),
    type: enumValue(raw.type, stepTypes, 'Invalid step type'),
    status: enumValue(raw.status, stepStatuses, 'Invalid step status'),
    safeErrorCode: optionalText(raw.safeErrorCode),
    createdAt: text(raw.createdAt, 'Invalid step createdAt'),
    startedAt: optionalText(raw.startedAt),
    terminalAt: optionalText(raw.terminalAt),
    versionNo: versionString(raw.versionNo, 'Invalid step version')
  };
}

function parseToolCall(value: unknown): AgentToolCall {
  const raw = object(value, 'Invalid tool call');
  return {
    toolCallId: id(raw.toolCallId, 'Invalid tool call id'),
    runId: id(raw.runId, 'Invalid tool call run id'),
    stepId: id(raw.stepId, 'Invalid tool call step id'),
    capabilityVersionId: id(raw.capabilityVersionId, 'Invalid tool call capability id'),
    capabilityCode: text(raw.capabilityCode, 'Invalid tool call capability code'),
    capabilityVersion: number(raw.capabilityVersion, 'Invalid tool call capability version'),
    riskLevel: enumValue(raw.riskLevel, riskLevels, 'Invalid tool call risk'),
    minimumApprovalMode: enumValue(raw.minimumApprovalMode, approvalModes, 'Invalid tool call approval mode'),
    status: enumValue(raw.status, toolCallStatuses, 'Invalid tool call status'),
    approvalId: optionalId(raw.approvalId),
    safeErrorCode: optionalText(raw.safeErrorCode),
    createdAt: text(raw.createdAt, 'Invalid tool call createdAt'),
    startedAt: optionalText(raw.startedAt),
    terminalAt: optionalText(raw.terminalAt),
    versionNo: versionString(raw.versionNo, 'Invalid tool call version')
  };
}

function parseAcceptedResult(value: unknown): AgentAcceptedRunResult {
  const raw = object(value, 'Invalid accepted result');
  const finalDigest = wire.text(raw.finalDigest);
  if (!/^[a-f0-9]{64}$/.test(finalDigest)) throw new Error('Invalid final digest');
  return {
    resultId: wire.id(raw.resultId),
    runId: wire.id(raw.runId),
    finalMessageId: wire.id(raw.finalMessageId),
    modelObservationId: wire.id(raw.modelObservationId),
    stateRevision: wire.id(raw.stateRevision),
    finalDigest,
    acceptedAt: wire.webTime(raw.acceptedAt)
  };
}

function parseRunCancellation(value: unknown): AgentRunCancellation {
  const raw = object(value, 'Invalid run cancellation');
  return {
    run: parseRunSummary(raw.run),
    changed: booleanValue(raw.changed)
  };
}

function parseEventPage(value: unknown): AgentRunEventPage {
  const raw = object(value, 'Invalid event page');
  return {
    items: array(raw.items, 'Invalid events').map(parseEvent),
    nextAfterSequence: optionalId(raw.nextAfterSequence)
  };
}

function parseEvent(value: unknown): AgentRunEvent {
  const raw = object(value, 'Invalid event');
  return {
    eventId: id(raw.eventId, 'Invalid event id'),
    runId: id(raw.runId, 'Invalid event run id'),
    sequence: versionString(raw.sequence, 'Invalid event sequence'),
    eventType: text(raw.eventType, 'Invalid event type'),
    safePayload: raw.safePayload,
    createdAt: text(raw.createdAt, 'Invalid event createdAt')
  };
}

function parseApprovalPage(value: unknown): AgentApprovalPage {
  const raw = object(value, 'Invalid approval page');
  return {
    items: array(raw.items, 'Invalid approvals').map(parseApprovalSummary),
    nextApprovalId: optionalId(raw.nextApprovalId)
  };
}

function parseApprovalDetail(value: unknown): import('../../entities/agent/types').AgentApprovalDetail {
  const raw = object(value, 'Invalid approval detail');
  return {
    approval: parseApprovalSummary(raw.approval),
    decisions: array(raw.decisions, 'Invalid approval decisions').map((item) => {
      const decision = object(item, 'Invalid approval decision');
      return {
        decisionId: id(decision.decisionId, 'Invalid approval decision id'),
        approvalId: id(decision.approvalId, 'Invalid approval decision approval id'),
        decisionEventId: text(decision.decisionEventId, 'Invalid approval decision event'),
        decisionSlot: number(decision.decisionSlot, 'Invalid approval decision slot'),
        decision: enumValue(decision.decision, ['APPROVE', 'REJECT'] as const, 'Invalid approval decision'),
        actorType: enumValue(decision.actorType, principalTypes, 'Invalid approval actor'),
        actorId: optionalId(decision.actorId),
        safeReason: optionalText(decision.safeReason) ?? '',
        decidedAt: text(decision.decidedAt, 'Invalid approval decidedAt')
      };
    })
  };
}

function parseApprovalSummary(value: unknown): AgentApprovalSummary {
  const raw = object(value, 'Invalid approval');
  return {
    approvalId: id(raw.approvalId, 'Invalid approval id'),
    runId: id(raw.runId, 'Invalid approval run id'),
    stepId: id(raw.stepId, 'Invalid approval step id'),
    toolCallId: id(raw.toolCallId, 'Invalid approval tool call id'),
    asyncJobId: optionalId(raw.asyncJobId),
    mode: enumValue(raw.mode, approvalModes, 'Invalid approval mode'),
    riskLevel: enumValue(raw.riskLevel, riskLevels, 'Invalid approval risk'),
    frozenArgumentDigest: optionalText(raw.frozenArgumentDigest),
    status: enumValue(raw.status, approvalStatuses, 'Invalid approval status'),
    requiredDecisionCount: number(raw.requiredDecisionCount, 'Invalid required decisions'),
    acceptedDecisionCount: number(raw.acceptedDecisionCount, 'Invalid accepted decisions'),
    expiresAt: optionalText(raw.expiresAt),
    createdAt: text(raw.createdAt, 'Invalid approval createdAt'),
    consumedAt: optionalText(raw.consumedAt),
    terminalAt: optionalText(raw.terminalAt),
    versionNo: versionString(raw.versionNo, 'Invalid approval version')
  };
}

function parseApprovalDecisionResult(value: unknown): AgentApprovalDecisionResult {
  const raw = object(value, 'Invalid approval decision result');
  return {
    detail: parseApprovalDetail(raw.detail),
    changed: booleanValue(raw.changed),
    idempotentReplay: booleanValue(raw.idempotentReplay)
  };
}

function parsePolicyPage(value: unknown): AgentPolicyPage {
  const raw = object(value, 'Invalid policy page');
  return {
    items: array(raw.items, 'Invalid policies').map(parsePolicy),
    nextPolicyId: optionalId(raw.nextPolicyId)
  };
}

function parsePolicy(value: unknown): AgentPolicy {
  const raw = object(value, 'Invalid policy');
  const platform = booleanValue(raw.platform);
  return {
    policyId: optionalId(raw.policyId),
    platform,
    targetScope: platform ? undefined : enumValue(raw.targetScope, policyScopes, 'Invalid policy scope'),
    scopeRefId: optionalId(raw.scopeRefId),
    policyCode: text(raw.policyCode, 'Invalid policy code'),
    policyVersion: number(raw.policyVersion, 'Invalid policy version'),
    status: enumValue(raw.status, policyStatuses, 'Invalid policy status'),
    content: parsePolicyContent(raw.content),
    createdBy: optionalId(raw.createdBy),
    createdAt: optionalText(raw.createdAt),
    activatedBy: optionalId(raw.activatedBy),
    activatedAt: optionalText(raw.activatedAt),
    retiredBy: optionalId(raw.retiredBy),
    retiredAt: optionalText(raw.retiredAt),
    versionNo: versionString(raw.versionNo, 'Invalid policy versionNo')
  };
}

function parsePolicyContent(value: unknown): AgentPolicyContent {
  const raw = object(value, 'Invalid policy content');
  return {
    executionEnabled: booleanValue(raw.executionEnabled),
    maxModelTurns: versionString(raw.maxModelTurns, 'Invalid policy maxModelTurns'),
    maxToolCalls: versionString(raw.maxToolCalls, 'Invalid policy maxToolCalls'),
    maxWriteActions: versionString(raw.maxWriteActions, 'Invalid policy maxWriteActions'),
    maxWallClockMillis: versionString(raw.maxWallClockMillis, 'Invalid policy maxWallClockMillis'),
    maxInputTokens: versionString(raw.maxInputTokens, 'Invalid policy maxInputTokens'),
    maxOutputTokens: versionString(raw.maxOutputTokens, 'Invalid policy maxOutputTokens'),
    maxOutputBytes: versionString(raw.maxOutputBytes, 'Invalid policy maxOutputBytes'),
    minimumRiskLevel: enumValue(raw.minimumRiskLevel, riskLevels, 'Invalid policy risk'),
    minimumApprovalMode: enumValue(raw.minimumApprovalMode, approvalModes, 'Invalid policy approval')
  };
}

function parseCapabilityBinding(value: unknown) {
  const raw = object(value, 'Invalid capability binding');
  return {
    capabilityVersionId: id(raw.capabilityVersionId, 'Invalid capability binding id'),
    capabilityCode: text(raw.capabilityCode, 'Invalid capability binding code'),
    capabilityVersion: number(raw.capabilityVersion, 'Invalid capability binding version'),
    riskLevel: enumValue(raw.riskLevel, riskLevels, 'Invalid capability binding risk'),
    minimumApprovalMode: enumValue(raw.minimumApprovalMode, approvalModes, 'Invalid capability binding approval')
  };
}

function parseSkillBinding(value: unknown) {
  const raw = object(value, 'Invalid skill binding');
  return {
    skillReleaseId: id(raw.skillReleaseId, 'Invalid skill binding id'),
    skillCode: text(raw.skillCode, 'Invalid skill binding code'),
    releaseNo: number(raw.releaseNo, 'Invalid skill binding release no'),
    contentHash: optionalText(raw.contentHash)
  };
}

function parseCapabilityDependency(value: unknown) {
  const raw = object(value, 'Invalid capability dependency');
  return {
    capabilityVersionId: id(raw.capabilityVersionId, 'Invalid capability dependency id'),
    capabilityCode: text(raw.capabilityCode, 'Invalid capability dependency code'),
    capabilityVersion: number(raw.capabilityVersion, 'Invalid capability dependency version')
  };
}

function parseAgentStudioShell(value: unknown): AgentStudioShell {
  const raw = object(value, 'Invalid Agent Studio shell');
  const definition = object(raw.definition, 'Invalid Agent Studio definition summary');
  const draft = object(raw.draft, 'Invalid Agent Studio draft summary');
  const permissions = object(raw.permissions, 'Invalid Agent Studio permissions');
  const published = raw.published == null ? undefined : object(raw.published, 'Invalid published summary');
  return {
    studioAvailable: booleanValue(raw.studioAvailable),
    previewAvailable: booleanValue(raw.previewAvailable),
    definition: {
      definitionId: id(definition.definitionId, 'Invalid definition id'),
      code: text(definition.code, 'Invalid definition code'),
      name: text(definition.name, 'Invalid definition name'),
      description: optionalText(definition.description),
      metadataScope: metadataScopeField(definition, metadataScopes),
      status: text(definition.status, 'Invalid definition status'),
      lastReleaseNo: number(definition.lastReleaseNo, 'Invalid last release no'),
      versionNo: versionString(definition.versionNo, 'Invalid definition version')
    },
    draft: {
      persisted: booleanValue(draft.persisted),
      draftId: optionalId(draft.draftId),
      baseReleaseId: optionalId(draft.baseReleaseId),
      safeSummary: object(draft.safeSummary, 'Invalid draft safe summary'),
      materializedReleaseId: optionalId(draft.materializedReleaseId),
      materializedDraftVersionNo: draft.materializedDraftVersionNo == null ? undefined : versionString(draft.materializedDraftVersionNo),
      materializedContentHash: optionalText(draft.materializedContentHash),
      versionNo: versionString(draft.versionNo, 'Invalid draft version'),
      updatedAt: optionalText(draft.updatedAt)
    },
    published: published ? {
      aliasId: id(published.aliasId, 'Invalid published alias id'),
      aliasCode: text(published.aliasCode, 'Invalid published alias code'),
      releaseId: id(published.releaseId, 'Invalid published release id'),
      aliasVersionNo: versionString(published.aliasVersionNo, 'Invalid published alias version')
    } : undefined,
    permissions: {
      canManage: booleanValue(permissions.canManage),
      canPreview: booleanValue(permissions.canPreview),
      canPublish: booleanValue(permissions.canPublish)
    }
  };
}

function parseAgentStudioDraft(value: unknown): AgentStudioDraft {
  const raw = object(value, 'Invalid Agent Studio draft');
  return {
    draftId: optionalId(raw.draftId),
    definitionId: id(raw.definitionId, 'Invalid Agent Studio definition id'),
    metadataScope: metadataScopeField(raw, metadataScopes),
    persisted: booleanValue(raw.persisted),
    baseReleaseId: optionalId(raw.baseReleaseId),
    content: parseAgentStudioDraftContent(raw.content),
    materializedReleaseId: optionalId(raw.materializedReleaseId),
    materializedDraftVersionNo: raw.materializedDraftVersionNo == null ? undefined : versionString(raw.materializedDraftVersionNo),
    materializedContentHash: optionalText(raw.materializedContentHash),
    versionNo: versionString(raw.versionNo, 'Invalid Agent Studio draft version'),
    updatedAt: optionalText(raw.updatedAt)
  };
}

function parseAgentStudioDraftContent(value: unknown): AgentStudioDraftContent {
  const raw = object(value, 'Invalid Agent Studio draft content');
  const experience = object(raw.conversationExperience, 'Invalid conversation experience');
  const retention = object(raw.retentionPolicy, 'Invalid retention policy');
  const timing = object(raw.timingPolicy, 'Invalid timing policy');
  return {
    modelProfileCode: optionalText(raw.modelProfileCode),
    modelParameterOverrides: object(raw.modelParameterOverrides, 'Invalid model parameters') as Record<string, string | number | boolean>,
    systemInstruction: typeof raw.systemInstruction === 'string' ? raw.systemInstruction : '',
    inputMessageClassification: enumValue(raw.inputMessageClassification, dataClassifications, 'Invalid input classification'),
    outputMessageClassification: enumValue(raw.outputMessageClassification, dataClassifications, 'Invalid output classification'),
    outputSchema: object(raw.outputSchema, 'Invalid output schema'),
    retentionPolicy: {
      messageContent: text(retention.messageContent, 'Invalid message retention'),
      toolArguments: text(retention.toolArguments, 'Invalid tool argument retention'),
      toolResult: text(retention.toolResult, 'Invalid tool result retention'),
      approvalFrozenArguments: text(retention.approvalFrozenArguments, 'Invalid approval retention')
    },
    timingPolicy: { approvalTtl: text(timing.approvalTtl, 'Invalid approval TTL') },
    audiences: stringArray(raw.audiences),
    allowedPrincipalTypes: enumArray(raw.allowedPrincipalTypes, principalTypes, 'Invalid principal types'),
    allowedAuthenticationMethods: enumArray(raw.allowedAuthenticationMethods, authenticationMethods, 'Invalid authentication methods'),
    maxModelTurns: number(raw.maxModelTurns, 'Invalid max model turns'),
    maxToolCalls: number(raw.maxToolCalls, 'Invalid max tool calls'),
    maxWriteActions: number(raw.maxWriteActions, 'Invalid max write actions'),
    maxWallClockMillis: versionString(raw.maxWallClockMillis, 'Invalid max wall clock'),
    maxInputTokens: versionString(raw.maxInputTokens, 'Invalid max input tokens'),
    maxOutputTokens: versionString(raw.maxOutputTokens, 'Invalid max output tokens'),
    maxOutputBytes: versionString(raw.maxOutputBytes, 'Invalid max output bytes'),
    minimumRiskLevel: enumValue(raw.minimumRiskLevel, riskLevels, 'Invalid minimum risk'),
    minimumApprovalMode: enumValue(raw.minimumApprovalMode, approvalModes, 'Invalid minimum approval mode'),
    conversationExperience: {
      avatarFileId: optionalId(experience.avatarFileId),
      prologue: wire.string(experience.prologue),
      suggestedQuestions: stringArray(experience.suggestedQuestions),
      suggestReplies: booleanValue(experience.suggestReplies)
    },
    capabilityBindings: array(raw.capabilityBindings, 'Invalid capability bindings').map((value) => {
      const binding = object(value, 'Invalid capability binding');
      const ref = object(binding.capabilityRef, 'Invalid capability reference');
      return {
        capabilityVersionId: id(binding.capabilityVersionId, 'Invalid capability binding id'),
        capabilityRef: {
          capabilityCode: text(ref.capabilityCode, 'Invalid capability code'),
          capabilityVersion: number(ref.capabilityVersion, 'Invalid capability version')
        },
        riskLevel: enumValue(binding.riskLevel, riskLevels, 'Invalid capability risk'),
        minimumApprovalMode: enumValue(binding.minimumApprovalMode, approvalModes, 'Invalid capability approval')
      };
    }),
    skillBindings: array(raw.skillBindings, 'Invalid skill bindings').map((value) => {
      const binding = object(value, 'Invalid skill binding');
      const ref = object(binding.skillRef, 'Invalid skill reference');
      return {
        skillReleaseId: id(binding.skillReleaseId, 'Invalid skill binding id'),
        skillRef: {
          skillCode: text(ref.skillCode, 'Invalid skill code'),
          releaseNo: number(ref.releaseNo, 'Invalid skill release')
        },
        contentHash: text(binding.contentHash, 'Invalid skill content hash')
      };
    })
  };
}

type RawRecord = Record<string, unknown>;

function appendNumber(params: URLSearchParams, key: string, value?: number) {
  if (value !== undefined) {
    params.set(key, String(value));
  }
}

function object(value: unknown, message: string): RawRecord {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error(message);
  }
  return value as RawRecord;
}

function array(value: unknown, message: string): unknown[] {
  if (!Array.isArray(value)) {
    throw new Error(message);
  }
  return value;
}

function stringArray(value: unknown): string[] {
  return array(value, 'Invalid string array')
    .map((item) => text(item, 'Invalid string array item'));
}

function enumArray<T extends string>(value: unknown, candidates: readonly T[], message: string): T[] {
  return array(value, message).map((item) => enumValue(item, candidates, message));
}

function enumValue<T extends string>(value: unknown, candidates: readonly T[], message: string): T {
  const normalized = text(value, message);
  if (!candidates.includes(normalized as T)) {
    throw new Error(message);
  }
  return normalized as T;
}

function optionalEnum<T extends string>(value: unknown, candidates: readonly T[], message: string): T | undefined {
  if (value === null || value === undefined || value === '') {
    return undefined;
  }
  return enumValue(value, candidates, message);
}





function textish(value: unknown, message: string): string {
  if (typeof value === 'number' && Number.isFinite(value)) {
    return String(value);
  }
  return text(value, message);
}

function text(value: unknown, message: string): string {
  if (typeof value !== 'string' || !value.trim()) {
    throw new Error(message);
  }
  return value.trim();
}

function optionalText(value: unknown): string | undefined {
  return typeof value === 'string' && value.trim() ? value.trim() : undefined;
}

function number(value: unknown, message: string): number {
  const parsed = typeof value === 'number' ? value : Number.NaN;
  if (!Number.isSafeInteger(parsed) || parsed < 0) {
    throw new Error(message);
  }
  return parsed;
}

function booleanValue(value: unknown): boolean {
  if (typeof value !== 'boolean') {
    throw new Error('Invalid boolean value');
  }
  return value;
}
