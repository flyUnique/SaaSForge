import type { AgentStudioDraftContent } from '../../../packages/platform-console/src/entities/agent-studio/types';
import { validateAgentStudioDraft } from '../../../packages/platform-console/src/entities/agent-studio/validation';
import { draftDefaults, now, type AgentCatalog, type AgentItem } from './agentCatalog';
import type { createScheduledTasks } from './scheduledTasks';
import type { createAi } from './ai';
import { advance, contentDigest, keywordMatches, MockFailure, record, type DemoRequest, type Fields } from './runtime';

export function createAgentStudio(
  catalog: AgentCatalog,
  ai: ReturnType<typeof createAi>,
  scheduler: ReturnType<typeof createScheduledTasks>
) {
  const { next } = catalog;
  const receipts = new Map<string, Fields>();
  const schedules: { bindingId: string; definitionId: string; aliasName: unknown; input: unknown; plan: Fields }[] = [];
  function view({ bindingId, definitionId, aliasName, input, plan }: (typeof schedules)[number]) {
    const { id: scheduleId, scheduleName: name, cronExpression, timezone, status, nextTriggerAt, lastTriggerAt } = plan;
    const inputSummary = {
      kind: Array.isArray(input) ? 'ARRAY' : typeof input === 'object' ? 'OBJECT' : typeof input,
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
    const scope = agent.definition.metadataScope;
    const published = catalog.publishedSkills(scope);
    const ids = params.getAll('skillReleaseIds');
    const skills = published.filter((s) =>
      keywordMatches(params, [String(s.skillCode), String(s.skillName)], 'skillKeyword')
    );
    const unique = new Map(
      skills
        .slice()
        .reverse()
        .map((s) => [s.definitionId, s])
    );
    return {
      models: ai.profiles(),
      capabilities: catalog.available(scope),
      skills: [...unique.values()],
      boundSkills: published.filter((s) => ids.includes(String(s.releaseId)))
    };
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
    if (
      content.capabilityBindings.some(
        (b) => !catalog.available(scope).some((c) => c.capabilityVersionId === b.capabilityVersionId)
      )
    )
      issues.push({
        section: 'capabilities',
        code: 'CAPABILITY_UNAVAILABLE',
        path: '/capabilityBindings',
        message: '已绑定能力不可用，请移除后重试'
      });
    if (
      content.skillBindings.some((b) => !catalog.publishedSkills(scope).some((s) => s.releaseId === b.skillReleaseId))
    )
      issues.push({
        section: 'skills',
        code: 'SKILL_UNAVAILABLE',
        path: '/skillBindings',
        message: '已绑定 Skill 不可用，请移除后重试'
      });
    return { valid: issues.length === 0, issues };
  }
  function save(agent: AgentItem, content: Fields, version: unknown, baseReleaseId = agent.draft.baseReleaseId) {
    const { definition, draft } = agent;
    agent.draft = {
      definitionId: definition.definitionId,
      metadataScope: definition.metadataScope,
      draftId: draft.draftId ?? next(),
      versionNo: advance(String(draft.versionNo), version),
      content: structuredClone(content),
      persisted: true,
      baseReleaseId,
      updatedAt: now()
    };
    return agent.draft;
  }
  async function materialize(agent: AgentItem, expected: unknown) {
    const { draft } = agent;
    advance(String(draft.versionNo), expected);
    const { issues } = validation(agent, draft.content);
    if (issues.length) throw new MockFailure(issues[0].message);
    const hash = await contentDigest(draft.content);
    if (agent.draft !== draft) throw new MockFailure('草稿已更新，请重新校验', 409);
    const cached = agent.releases.find(
      (r) => r.contentHash === hash && ['ACTIVE', 'STAGED'].includes(String(r.status))
    );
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
    const { aliasCode, expectedAliasVersionNo } = body;
    const current = agent.aliases.find((a) => a.aliasCode === aliasCode);
    advance(String(current?.versionNo ?? '0'), expectedAliasVersionNo);
    const result = await materialize(agent, body.expectedDraftVersionNo);
    const release = catalog.fixed(agent, result.releaseId);
    if (release.status === 'STAGED') catalog.publish(release);
    const alias = catalog.bind(agent, String(aliasCode), result.releaseId, expectedAliasVersionNo);
    return { ...result, aliasId: alias.aliasId, aliasCode, aliasVersionNo: alias.versionNo };
  }
  function schedule(agent: AgentItem, { method, body }: DemoRequest, bindingId: string, action: string) {
    const { definitionId } = agent.definition;
    const rows = schedules.filter((r) => r.definitionId === definitionId);
    if (method === 'GET') return rows.map(view);
    if (bindingId) {
      const row = record(rows, (r) => r.bindingId === bindingId);
      scheduler.setEnabled(row.plan, action === 'enable');
      return view(row);
    }
    const { aliasName, cronExpression } = body;
    if (!agent.aliases.some((a) => a.aliasCode === aliasName && a.status === 'ACTIVE'))
      throw new MockFailure('运行别名未绑定已发布版本');
    const parts = String(cronExpression).trim().split(/\s+/);
    if (parts.length !== 6 || parts.some((p) => !/^[0-9*?/#,A-Z-]+$/i.test(p)))
      throw new MockFailure('请填写有效的六段 Cron 表达式');
    const id = next();
    const plan = scheduler.agentPlan(String(definitionId), id, body);
    const row = { bindingId: id, definitionId: String(definitionId), aliasName, input: body.input, plan };
    schedules.unshift(row);
    return view(row);
  }
  function remove(agent: AgentItem, body: Fields) {
    const { draft, definition } = agent;
    if (
      !draft.persisted ||
      body.draftId !== draft.draftId ||
      draft.baseReleaseId ||
      draft.materializedReleaseId ||
      agent.releases.length
    )
      throw new MockFailure('只有从未发布或生成版本的独立草稿能删除', 409);
    const versionNo = advance(String(draft.versionNo), body.expectedVersionNo);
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
    receipts.set(String(body.idempotencyKey), result);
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
    if (!part) return shell(agent);
    if (part === 'resources') return resources(agent, params);
    if (part === 'versions') {
      if (action === 'rollback')
        return catalog.bind(agent, String(body.aliasCode), body.releaseId, body.expectedAliasVersionNo);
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
      if (detail === 'operations') return receipts.get(key) ?? null;
      return receipts.get(String(body.idempotencyKey)) ?? remove(agent, body);
    }
    if (action === 'validate') return validation(agent, body.content);
    if (action === 'materialize') return materialize(agent, body.expectedDraftVersionNo);
    if (action === 'publish') return publish(agent, body);
    if (action === 'prompt-optimizations') {
      const optimizedPrompt =
        String(body.instruction).trim() +
        '\n\n请按以下目标组织答复。\n' +
        String(body.goal).trim() +
        '\n逐项列出依据和待确认的问题，避免猜测缺失信息。';
      const result = { optimizedPrompt, explanation: '补充目标、依据和不确定信息的处理方式。' };
      const invocationId = ai.trace(
        id,
        { instruction: body.instruction, goal: body.goal },
        result,
        'agent-prompt-optimizer'
      );
      return { invocationId, ...result, idempotent: false };
    }
  }
  return { handle, materialize, schedules };
}
