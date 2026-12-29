import { studioFieldError } from '../../../packages/platform-console/src/entities/agent-studio/studioJson';
import { cronError, parseScheduleCron } from '../../../packages/platform-console/src/shared/utils/scheduleCron';
import { capabilityBindingsAvailable, skillBindingsAvailable } from './agentDependencies';
import type { AgentStudioDraftContent } from '../../../packages/platform-console/src/entities/agent-studio/types';
import {
  canPersistAgentDraft,
  validateAgentStudioDraft
} from '../../../packages/platform-console/src/entities/agent-studio/validation';
import {
  agentOperationKey,
  draftDefaults,
  now,
  readAliasCode,
  requireAgentReceipt,
  type AgentCatalog,
  type AgentItem
} from './agentCatalog';
import type { createScheduledTasks } from './scheduledTasks';
import type { createAi } from './ai';
import { advance, contentDigest, MockFailure, record, type DemoRequest, type Fields } from './runtime';

export function createAgentStudio(
  catalog: AgentCatalog,
  ai: ReturnType<typeof createAi>,
  scheduler: ReturnType<typeof createScheduledTasks>
) {
  const { next } = catalog;
  const draftConflict = 'AGENT_DRAFT_VERSION_CONFLICT';
  const receipts = new Map<string, Fields>();
  const optimizations = new Map<string, { currentPrompt: string; optimizationGoal: string; result: Fields }>();
  const schedules: { bindingId: string; definitionId: string; aliasName: unknown; input: unknown; plan: Fields }[] = [];
  function view({ bindingId, definitionId, aliasName, input, plan }: (typeof schedules)[number]) {
    const { id: scheduleId, scheduleName: name, cronExpression, timezone, status, nextTriggerAt, lastTriggerAt } = plan;
    const inputSummary = {
      kind: input === null ? 'NULL' : Array.isArray(input) ? 'ARRAY' : (typeof input).toUpperCase(),
      bytes: new TextEncoder().encode(JSON.stringify(input)).length
    };
    return {
      bindingId,
      definitionId,
      aliasName,
      inputSummary,
      scheduleId,
      name,
      cronExpression,
      timezone,
      status,
      nextTriggerAt,
      lastTriggerAt
    };
  }
  function shell(agent: AgentItem) {
    const { definition, draft, aliases } = agent;
    const online = definition.status === 'ACTIVE';
    const alias =
      aliases.find((a) => a.status === 'ACTIVE' && a.aliasCode === 'prod') ??
      aliases.find((a) => a.status === 'ACTIVE');
    const published = alias ? { ...alias, aliasVersionNo: alias.versionNo } : null;
    const {
      persisted,
      draftId,
      baseReleaseId,
      versionNo,
      updatedAt,
      materializedReleaseId,
      materializedDraftVersionNo,
      materializedContentHash
    } = draft;
    return {
      definition,
      published,
      permissions: { canManage: online, canPreview: online, canPublish: online },
      studioAvailable: online,
      previewAvailable: online,
      draft: {
        persisted,
        draftId,
        baseReleaseId,
        versionNo,
        updatedAt,
        materializedReleaseId,
        materializedDraftVersionNo,
        materializedContentHash,
        safeSummary: {}
      }
    };
  }
  function resources(agent: AgentItem, params: URLSearchParams) {
    const page =
      params.has('afterSkillDefinitionId') || params.has('skillKeyword') || params.has('afterCapabilityVersionId');
    return { models: page ? [] : ai.profiles(), ...catalog.studioResources(agent.definition.metadataScope, params) };
  }
  function validation(agent: AgentItem, value: unknown) {
    const content = value as AgentStudioDraftContent;
    const issues = validateAgentStudioDraft(content);
    const scope = agent.definition.metadataScope;
    if (content.modelProfileCode && !ai.profiles().some((m) => m.code === content.modelProfileCode))
      issues.push({
        section: 'model',
        code: 'MODEL_PROFILE_UNAVAILABLE',
        path: '/modelProfileCode',
        message: '所选模型未启用，请重新选择'
      });
    if (!capabilityBindingsAvailable(catalog, scope, content.capabilityBindings))
      issues.push({
        section: 'capabilities',
        code: 'CAPABILITY_UNAVAILABLE',
        path: '/capabilityBindings',
        message: '已绑定能力不可用，请移除后重试'
      });
    if (!skillBindingsAvailable(catalog, scope, content.skillBindings))
      issues.push({
        section: 'skills',
        code: 'SKILL_UNAVAILABLE',
        path: '/skillBindings',
        message: '已绑定 Skill 不可用，请移除后重试'
      });
    return { valid: issues.length === 0, issues };
  }
  function save(agent: AgentItem, content: Fields, version: unknown, baseReleaseId = agent.draft.baseReleaseId) {
    if (!canPersistAgentDraft(content as AgentStudioDraftContent))
      throw new MockFailure('请检查工作室文本长度和运行限制');
    const { definition, draft } = agent;
    agent.draft = {
      definitionId: definition.definitionId,
      metadataScope: definition.metadataScope,
      draftId: draft.draftId ?? next(),
      versionNo: advance(String(draft.versionNo), version, draftConflict),
      content: structuredClone(content),
      persisted: true,
      baseReleaseId,
      updatedAt: now()
    };
    return agent.draft;
  }
  function activeBinding(agent: AgentItem, code: string, releaseId: unknown) {
    return agent.aliases.find(
      (alias) => alias.aliasCode === code && alias.status === 'ACTIVE' && alias.releaseId === releaseId
    );
  }
  async function materialize(agent: AgentItem, expected: unknown, binding?: { code: string; expected: unknown }) {
    const { draft } = agent;
    advance(String(draft.versionNo), expected, draftConflict);
    const { issues } = validation(agent, draft.content);
    if (issues.length) throw new MockFailure(issues[0].message);
    const hash = await contentDigest(draft.content);
    if (agent.draft !== draft) throw new MockFailure('草稿已更新，请重新校验', 409, draftConflict);
    const cached = agent.releases.find(
      (r) => r.contentHash === hash && ['ACTIVE', 'STAGED'].includes(String(r.status))
    );
    // Check the alias before staging anything. Publishing the same active
    // target again is a replay, even if the first response was lost.
    if (binding && !activeBinding(agent, binding.code, cached?.releaseId)) {
      const current = agent.aliases.find((alias) => alias.aliasCode === binding.code);
      advance(String(current?.versionNo ?? '0'), binding.expected);
    }
    const release = cached ?? catalog.stage(agent, draft.content as Fields, hash);
    Object.assign(draft, {
      materializedReleaseId: release.releaseId,
      materializedDraftVersionNo: draft.versionNo,
      materializedContentHash: hash
    });
    return {
      releaseId: release.releaseId,
      releaseNo: release.releaseNo,
      draftVersionNo: draft.versionNo,
      contentHash: hash,
      reused: !!cached
    };
  }
  async function publish(agent: AgentItem, body: Fields) {
    const aliasCode = readAliasCode(body.aliasCode);
    const { expectedAliasVersionNo } = body;
    const result = await materialize(agent, body.expectedDraftVersionNo, {
      code: aliasCode,
      expected: expectedAliasVersionNo
    });
    const release = catalog.fixed(agent, result.releaseId);
    if (release.status === 'STAGED') catalog.publish(release);
    const alias =
      activeBinding(agent, aliasCode, result.releaseId) ??
      catalog.bind(agent, aliasCode, result.releaseId, expectedAliasVersionNo);
    return { ...result, aliasId: alias.aliasId, aliasCode, aliasVersionNo: alias.versionNo };
  }
  function schedule(agent: AgentItem, { method, body }: DemoRequest, bindingId: string, action: string) {
    const { definitionId } = agent.definition;
    const rows = schedules.filter((r) => r.definitionId === definitionId);
    const requireRoute = (alias: unknown) => {
      if (!catalog.routes().some((route) => route.definitionId === definitionId && route.alias === alias))
        throw new MockFailure('运行别名未绑定已发布版本', 409, 'AGENT_SCHEDULE_ALIAS_UNAVAILABLE');
    };
    if (method === 'GET') return rows.map(view);
    if (bindingId) {
      const row = record(rows, (r) => r.bindingId === bindingId);
      if (action === 'enable') requireRoute(row.aliasName);
      scheduler.setEnabled(row.plan, action === 'enable');
      return view(row);
    }
    const { cronExpression } = body;
    const aliasName = typeof body.aliasName === 'string' ? body.aliasName.trim() : '';
    if (!aliasName) throw new MockFailure('请填写运行别名');
    if (body.enabled) requireRoute(aliasName);
    if (!parseScheduleCron(String(cronExpression))) throw new MockFailure(cronError);
    const id = next();
    const plan = scheduler.agentPlan(String(definitionId), id, body);
    const row = { bindingId: id, definitionId: String(definitionId), aliasName, input: body.input, plan };
    schedules.unshift(row);
    agent.scheduledAliases.add(aliasName);
    return view(row);
  }
  function remove(agent: AgentItem, body: Fields) {
    const { draft, definition } = agent;
    if (!draft.persisted || body.draftId !== draft.draftId)
      throw new MockFailure('草稿已变化，请刷新后重试', 409, 'AGENT_DRAFT_VERSION_CONFLICT');
    const versionNo = advance(String(draft.versionNo), body.expectedVersionNo, draftConflict);
    if (draft.baseReleaseId || draft.materializedReleaseId || agent.releases.length || agent.scheduledAliases.size)
      throw new MockFailure('草稿已冻结或存在关联历史，无法删除。', 409, 'AGENT_DRAFT_DELETE_BLOCKED');
    const result = {
      definitionId: definition.definitionId,
      metadataScope: definition.metadataScope,
      draftId: draft.draftId,
      idempotencyKey: body.idempotencyKey,
      versionNo,
      actionId: next(),
      occurredAt: now()
    };
    agent.draft = {
      definitionId: definition.definitionId,
      metadataScope: definition.metadataScope,
      persisted: false,
      versionNo: '0',
      content: draftDefaults()
    };
    receipts.set(
      agentOperationKey(definition.metadataScope, body.idempotencyKey, String(definition.definitionId)),
      result
    );
    return result;
  }
  function handle(request: DemoRequest) {
    const { method, path, params, body } = request;
    const [, resource, id, area, part, action, detail, key] = path.split('/');
    if (resource !== 'agent-definitions') return;
    const agent = catalog.get(id);
    const { definition, releases, aliases, draft, contents } = agent;
    if (area === 'copies') {
      const source =
        body.sourceType === 'DRAFT' ? (draft.content as Fields) : contents.get(String(body.sourceReleaseId));
      if (!source) throw new MockFailure('来源版本不存在');
      const copy = catalog.create({ ...body, metadataScope: definition.metadataScope });
      const result = save(copy, source, '0');
      return { definitionId: copy.definition.definitionId, draftId: result.draftId, draftVersionNo: result.versionNo };
    }
    if (area !== 'studio') return;
    if (
      (part === 'schedules' && !action && method === 'POST') ||
      (part === 'draft' && ((!action && method === 'PUT') || action === 'validate'))
    ) {
      const error = studioFieldError(body);
      if (error) throw new MockFailure(error);
    }
    if (!part) return shell(agent);
    if (part === 'resources') return resources(agent, params);
    if (part === 'versions') {
      if (action === 'rollback') {
        const aliasCode = readAliasCode(body.aliasCode);
        return (
          activeBinding(agent, aliasCode, body.releaseId) ??
          catalog.bind(agent, aliasCode, body.releaseId, body.expectedAliasVersionNo)
        );
      }
      return { definitionId: id, releases, aliases };
    }
    if (part === 'schedules') return schedule(agent, request, action, detail);
    if (part !== 'draft') return;
    if (!action && method === 'GET') return draft;
    if (!action && method === 'PUT') return save(agent, body.content as Fields, body.expectedVersionNo);
    if (action === 'reset') {
      catalog.fixed(agent, body.releaseId);
      return save(agent, contents.get(String(body.releaseId))!, body.expectedVersionNo, body.releaseId);
    }
    if (action === 'delete') {
      if (detail === 'operations') {
        const receipt = receipts.get(agentOperationKey(params.get('metadataScope'), decodeURIComponent(key), id));
        return requireAgentReceipt(receipt, 'AGENT_DRAFT_DELETE_NOT_FOUND');
      }
      return receipts.get(agentOperationKey(body.metadataScope, body.idempotencyKey, id)) ?? remove(agent, body);
    }
    if (action === 'validate') return validation(agent, body.content);
    if (action === 'materialize') return materialize(agent, body.expectedDraftVersionNo);
    if (action === 'publish') return publish(agent, body);
    if (action === 'prompt-optimizations') {
      const currentPrompt = String(body.instruction ?? '').trim();
      const optimizationGoal = String(body.goal ?? '').trim();
      const requestId = String(body.idempotencyKey ?? '').trim();
      if (!currentPrompt || !optimizationGoal || !requestId) throw new MockFailure('请提供指令、优化目标和请求标识');
      const operation = agentOperationKey(definition.metadataScope, requestId, id);
      const previous = optimizations.get(operation);
      if (previous) {
        if (previous.currentPrompt !== currentPrompt || previous.optimizationGoal !== optimizationGoal)
          throw new MockFailure('同一请求标识不能用于不同的指令或目标', 400, 'AI_IDEMPOTENCY_CONFLICT');
        return { ...previous.result, idempotent: true };
      }
      const optimizedPrompt =
        currentPrompt +
        '\n\n请按以下目标组织答复。\n' +
        optimizationGoal +
        '\n逐项列出依据和待确认的问题，避免猜测缺失信息。';
      const result = { optimizedPrompt, explanation: '补充目标、依据和不确定信息的处理方式。' };
      const invocationId = ai.trace(
        id,
        { variables: { currentPrompt, optimizationGoal } },
        result,
        'agent-prompt-optimizer'
      );
      const response = { invocationId, ...result, idempotent: false };
      optimizations.set(operation, { currentPrompt, optimizationGoal, result: response });
      return response;
    }
  }
  return { handle, materialize };
}
