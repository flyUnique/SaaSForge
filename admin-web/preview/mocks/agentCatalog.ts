import { governanceList } from './agentCapabilityValidation';
import { agentAliasError } from '../../../packages/platform-console/src/entities/agent/alias';
import type { PublicationAccess } from './intelligencePublication';
import { releaseHistory } from './agentHistory';
import {
  advance,
  contentDigest,
  keywordMatches,
  MockFailure,
  record,
  rowsAfterId,
  type DemoRequest,
  type Fields
} from './runtime';

// Directory actions, release operations and draft deletion report a missing
// receipt as a typed 404. Run and thread lookups use a nullable result instead.
export function agentOperationKey(scope: unknown, idempotencyKey: unknown, ...target: string[]) {
  return JSON.stringify([scope, ...target, idempotencyKey]);
}

export function requireAgentReceipt(receipt: Fields | undefined, code: string) {
  if (!receipt) throw new MockFailure('暂未查到操作回执', 404, code);
  return receipt;
}

export function readAliasCode(input: unknown) {
  const code = typeof input === 'string' ? input.trim() : '';
  const error = agentAliasError(code);
  if (error) throw new MockFailure(error);
  return code;
}

export function cursorPage(items: Fields[], params: URLSearchParams, field: string) {
  const key = field[0].toUpperCase() + field.slice(1);
  const cursor = params.get('after' + key);
  const first = cursor ? items.findIndex((item) => item[field] === cursor) + 1 : 0;
  const page = items.slice(first, first + Number(params.get('pageSize') ?? params.get('limit') ?? 20));
  return { items: page, ['next' + key]: first + page.length < items.length ? page.at(-1)?.[field] : null };
}
export const now = () => new Date().toISOString();
export function draftDefaults(): Fields {
  return {
    modelProfileCode: 'balanced',
    modelParameterOverrides: {},
    inputMessageClassification: 'INTERNAL',
    outputMessageClassification: 'INTERNAL',
    systemInstruction: '',
    outputSchema: {},
    conversationExperience: { prologue: '', suggestedQuestions: [], suggestReplies: false },
    retentionPolicy: { messageContent: 'P7D', toolArguments: 'P7D', toolResult: 'P7D', approvalFrozenArguments: 'P7D' },
    timingPolicy: { approvalTtl: 'PT1H' },
    audiences: ['platform'],
    allowedPrincipalTypes: ['SYS_USER'],
    allowedAuthenticationMethods: ['BEARER'],
    maxModelTurns: 8,
    maxToolCalls: 12,
    maxWriteActions: 3,
    maxWallClockMillis: '3600000',
    maxInputTokens: '16000',
    maxOutputTokens: '4000',
    maxOutputBytes: '1048576',
    minimumRiskLevel: 'READ_ONLY',
    minimumApprovalMode: 'NONE',
    capabilityBindings: [],
    skillBindings: []
  };
}
export type AgentItem = {
  definition: Fields;
  releases: Fields[];
  aliases: Fields[];
  // 计划绑定不会因停用而解除。定义上只记录占用的别名，计划数据仍由各租户维护。
  scheduledAliases: Set<string>;
  draft: Fields;
  contents: Map<string, Fields>;
};
export type AgentSkill = { definition: Fields; releases: Fields[]; contents: Map<string, Fields> };

function policy(input: Fields) {
  const { systemInstruction, ...limits } = input;
  for (const key of [
    'outputSchema',
    'skillBindings',
    'capabilityBindings',
    'conversationExperience',
    'modelParameterOverrides'
  ])
    delete limits[key];
  const bytes = new TextEncoder().encode(String(systemInstruction)).length;
  return {
    ...limits,
    requiredProviderCapabilities: [],
    systemInstructionPresent: bytes > 0,
    systemInstructionBytes: bytes
  };
}
export const demoTodoReader = {
  capabilityVersionId: '9103',
  metadataScope: 'APP',
  capabilityCode: 'platform.todo.list-own-open',
  name: '查询本人未完成待办',
  requiredPermissions: ['agent:tool-todo:read-open']
};

function metadata(scope: 'APP' | 'TENANT') {
  const definitions: AgentItem[] = [];
  const skills: AgentSkill[] = [];
  const capabilities: Fields[] = [
    {
      capabilityVersionId: '9101',
      metadataScope: 'APP',
      capabilityCode: 'document.lookup',
      name: '资料检索',
      requiredPermissions: ['document:template:read']
    },
    {
      capabilityVersionId: '9102',
      metadataScope: 'TENANT',
      capabilityCode: 'tenant.task.lookup',
      name: '待办查询',
      requiredPermissions: ['todo:item:read']
    },
    demoTodoReader
  ]
    .filter((capability) => capability.metadataScope === scope)
    .map((capability) => ({
      ...capability,
      capabilityVersion: 1,
      executionTarget: 'LOCAL_TRUSTED',
      kind: 'TOOL',
      inputSchema: { type: 'object' },
      outputSchema: { type: 'object' },
      retryPolicyPayload: {},
      costModelPayload: {},
      status: 'ACTIVE',
      dataClassification: 'INTERNAL',
      allowedPrincipalTypes: ['SYS_USER'],
      allowedAuthenticationMethods: ['BEARER'],
      audiences: ['platform'],
      riskLevel: 'READ_ONLY',
      minimumApprovalMode: 'NONE',
      idempotencyMode: 'IDEMPOTENT',
      timeoutMillis: '30000',
      maxInputBytes: '65536',
      maxOutputBytes: '262144',
      publishedAt: now(),
      createdAt: now(),
      versionNo: '1'
    }));
  return { definitions, skills, capabilities, groups: [] as Fields[] };
}
export function createAgentApplication(appId: string) {
  let sequence = 9200;
  const initialized = new Set<'definitions' | 'skills'>();
  function seedShared(key: 'definitions' | 'skills', populate: () => void) {
    if (initialized.has(key)) return;
    populate();
    initialized.add(key);
  }
  // Cross-tenant checks only report that a shared resource is referenced, never the tenant rows.
  const impacts = new Map<
    string,
    {
      version: (version: Fields) => { hidden: boolean; blocked: boolean };
      directory: (item: Fields, versions: Fields[]) => boolean;
      skill: (id: unknown, abandon: boolean) => boolean;
    }
  >();
  return {
    appId,
    next: () => String(++sequence),
    policies: [] as Fields[],
    shared: metadata('APP'),
    seedShared,
    impacts
  };
}

export type AgentContext = {
  app: ReturnType<typeof createAgentApplication>;
  tenantId: string;
  canPublish: PublicationAccess;
  isPlatformAdmin: () => boolean;
};

export function createAgentCatalog(context: AgentContext) {
  const { next, shared } = context.app;
  const tenant = metadata('TENANT');
  function owned(scope: unknown) {
    if (scope === 'APP') return shared;
    if (scope === 'TENANT') return tenant;
    throw new MockFailure('请指定 Agent 资源归属');
  }
  // 合并视图每次读取，其他租户新增或移除应用资源后，已打开的租户也能看到变更。
  const definitions = () => [...shared.definitions, ...tenant.definitions];
  const skills = () => [...tenant.skills, ...shared.skills];
  const capabilities = () => [...shared.capabilities, ...tenant.capabilities];
  function create(body: Fields, definitionId = next()) {
    const { metadataScope, code, name, description } = body;
    const { definitions } = owned(metadataScope);
    if (definitions.some((d) => d.definition.code === code)) throw new MockFailure('Agent 编码已存在', 409);
    const definition = {
      definitionId,
      code,
      name,
      description,
      metadataScope,
      status: 'ACTIVE',
      lastReleaseNo: 0,
      versionNo: '1',
      studioAvailable: true,
      previewAvailable: true,
      createdAt: now(),
      updatedAt: now()
    };
    const draft = {
      definitionId,
      metadataScope,
      persisted: false,
      versionNo: '0',
      safeSummary: {},
      content: draftDefaults()
    };
    const entry: AgentItem = {
      definition,
      draft,
      releases: [],
      aliases: [],
      scheduledAliases: new Set(),
      contents: new Map()
    };
    definitions.push(entry);
    return entry;
  }
  const get = (id: string) => record(definitions(), (a) => a.definition.definitionId === id);
  const fixed = (agent: AgentItem, releaseId: unknown) => record(agent.releases, (r) => r.releaseId === releaseId);
  function stage(agent: AgentItem, content: Fields, contentHash: string, releaseId = next()) {
    const { definition } = agent;
    const { definitionId, metadataScope } = definition;
    const releaseNo = Number(definition.lastReleaseNo) + 1;
    const capabilityBindings = (content.capabilityBindings as Fields[]).map((binding) => ({
      ...binding,
      ...(binding.capabilityRef as Fields)
    }));
    const skillBindings = (content.skillBindings as Fields[]).map((binding) => ({
      ...binding,
      ...(binding.skillRef as Fields)
    }));
    const release: Fields = {
      definitionId,
      metadataScope,
      releaseId,
      releaseNo,
      contentHash,
      content: policy(content),
      capabilityBindings,
      skillBindings,
      createdAt: now(),
      createdBy: '1001',
      status: 'STAGED',
      versionNo: '0'
    };
    agent.contents.set(releaseId, structuredClone(content));
    agent.releases.unshift(release);
    Object.assign(definition, {
      lastReleaseNo: releaseNo,
      versionNo: String(Number(definition.versionNo) + 1),
      updatedAt: now()
    });
    return release;
  }
  function publish(release: Fields, version: unknown = release.versionNo) {
    if (release.status !== 'STAGED') throw new MockFailure('只能发布待发布版本', 409);
    return Object.assign(release, {
      versionNo: advance(String(release.versionNo), version),
      status: 'ACTIVE',
      publishedBy: '1001',
      publishedAt: now()
    });
  }
  function bind(agent: AgentItem, aliasCode: string, releaseId: unknown, expected: unknown, aliasId = next()) {
    const release = fixed(agent, releaseId);
    if (release.status !== 'ACTIVE') throw new MockFailure('只能绑定已发布的版本', 409);
    const previous = agent.aliases.find((a) => a.aliasCode === aliasCode);
    const versionNo = advance(String(previous?.versionNo ?? '0'), expected);
    if (previous) return Object.assign(previous, { versionNo, releaseId, updatedAt: now() });
    const row = {
      definitionId: agent.definition.definitionId,
      aliasId,
      aliasCode,
      releaseId,
      status: 'ACTIVE',
      versionNo,
      createdBy: '1001',
      createdAt: now()
    };
    agent.aliases.push(row);
    return row;
  }
  function seed(id: string, code: string, name: string, metadataScope: string) {
    const description = id === '1' ? '核对资料版本、提交日期和复核人，列出缺失项。' : '汇总待办事项，按截止日期排序。';
    const entry = create({ code, name, metadataScope, description }, id);
    const content = {
      ...draftDefaults(),
      systemInstruction: '你是' + name + '。' + description + '信息不足时先向用户确认。',
      conversationExperience: {
        prologue: '你好，我是' + name + '。' + description,
        suggestedQuestions: id === '1' ? ['核对提交清单', '帮我查找缺失项'] : ['整理今天的待办'],
        suggestReplies: true
      }
    };
    const release = publish(stage(entry, content, 'demo-' + id, id + '01'));
    bind(entry, 'main', release.releaseId, '0', id + '02');
    Object.assign(entry.draft, {
      content,
      persisted: true,
      draftId: id + '03',
      baseReleaseId: release.releaseId,
      versionNo: '1',
      updatedAt: now()
    });
  }
  context.app.seedShared('definitions', () => seed('1', 'document-reviewer', '资料核对助手', 'APP'));
  seed('2', 'task-assistant', '待办助手', 'TENANT');

  // The development tenant keeps enough real release records for cursor navigation.
  if (context.tenantId === '102') {
    const review = create(
      {
        metadataScope: 'TENANT',
        code: 'release-review',
        name: '发布复核助手',
        description: '按发布范围复核变更并整理回归清单。'
      },
      '73'
    );
    for (let version = 1; version <= 22; version++) {
      const content = { ...draftDefaults(), systemInstruction: `按第 ${version} 版发布规范整理变更和回归清单。` };
      const release = stage(review, content, `demo-review-${version}`, String(7300 + version));
      if (version < 22) publish(release);
      if (version <= 20)
        Object.assign(release, { status: 'RETIRED', versionNo: '2', retiredAt: now(), retiredBy: '1001' });
    }
  }

  function visibleSkills(scope: unknown) {
    if (scope === 'APP') return shared.skills;
    if (scope !== 'TENANT') throw new MockFailure('请指定 Skill 资源归属');
    const codes = new Set(tenant.skills.map(({ definition }) => definition.skillCode));
    return [...tenant.skills, ...shared.skills.filter(({ definition }) => !codes.has(definition.skillCode))];
  }
  function skillVersions(rows: AgentSkill[]) {
    return rows.flatMap(({ definition: d, releases }) =>
      releases.map((r) => ({
        definitionId: d.definitionId,
        releaseId: r.releaseId,
        skillCode: d.skillCode,
        skillName: d.skillName,
        releaseNo: r.releaseNo,
        metadataScope: d.metadataScope,
        contentHash: r.contentHash,
        available: d.status === 'ACTIVE' && r.status === 'ACTIVE'
      }))
    );
  }
  function publishedSkills(scope: unknown) {
    return skillVersions(visibleSkills(scope)).filter((version) => version.available);
  }
  function studioResources(scope: unknown, params: URLSearchParams) {
    const limit = 100;
    const skillPage = params.has('afterSkillDefinitionId') || params.has('skillKeyword');
    const capabilityPage = params.has('afterCapabilityVersionId');
    const tools = skillPage
      ? []
      : rowsAfterId(available(scope), 'capabilityVersionId', params.get('afterCapabilityVersionId'));
    const versions = capabilityPage ? [] : skillVersions(scope === 'TENANT' ? skills() : shared.skills);
    const ids = new Set(params.getAll('skillReleaseIds'));
    // An exact binding stays visible after retirement. The picker only offers the current active release.
    const boundSkills = versions.filter((item) => ids.has(String(item.releaseId)));
    const visible = new Set(visibleSkills(scope).map(({ definition }) => definition.definitionId));
    const latest = new Map<unknown, (typeof versions)[number]>();
    for (const item of versions) {
      if (!item.available || latest.has(item.definitionId)) continue;
      if (!visible.has(item.definitionId)) continue;
      if (keywordMatches(params, [String(item.skillCode), String(item.skillName)], 'skillKeyword'))
        latest.set(item.definitionId, item);
    }
    const choices = rowsAfterId([...latest.values()], 'definitionId', params.get('afterSkillDefinitionId'));
    return {
      capabilities: tools.slice(0, limit),
      nextCapabilityVersionId: tools.length > limit ? tools[limit - 1].capabilityVersionId : null,
      skills: choices.slice(0, limit),
      nextSkillDefinitionId: choices.length > limit ? choices[limit - 1].definitionId : null,
      boundSkills
    };
  }
  function available(scope: unknown) {
    return capabilities().filter(
      (c) => !c.disabled && c.status === 'ACTIVE' && (scope === 'TENANT' || c.metadataScope === 'APP')
    );
  }
  async function manualRelease(agent: AgentItem, body: Fields) {
    const { metadataScope, capabilityRefs, skillRefs, idempotencyKey, ...config } = body;
    const existing = agent.releases.find((r) => r.idempotencyKey === idempotencyKey);
    if (existing) return existing;
    const capabilityBindings = (capabilityRefs as Fields[]).map((capabilityRef) => {
      const c = record(
        available(metadataScope),
        (c) =>
          c.capabilityCode === capabilityRef.capabilityCode && c.capabilityVersion === capabilityRef.capabilityVersion
      );
      return {
        capabilityRef,
        capabilityVersionId: c.capabilityVersionId,
        riskLevel: c.riskLevel,
        minimumApprovalMode: c.minimumApprovalMode
      };
    });
    const skillBindings = (skillRefs as Fields[]).map((skillRef) => {
      const s = record(
        publishedSkills(metadataScope),
        (s) => s.skillCode === skillRef.skillCode && s.releaseNo === skillRef.releaseNo
      );
      return { skillRef, skillReleaseId: s.releaseId, contentHash: s.contentHash };
    });
    const content = {
      ...draftDefaults(),
      ...config,
      audiences: governanceList(config.audiences, '受众'),
      capabilityBindings,
      skillBindings
    };
    const release = stage(agent, content, await contentDigest(content));
    return Object.assign(release, { idempotencyKey });
  }
  function handle(request: DemoRequest) {
    const { method, path, params, body } = request;
    const [, resource, id, op, key, action] = path.split('/');
    if (resource === 'metadata-changes' && id === 'AGENT_RELEASE') {
      const agent = get(op);
      return releaseHistory(request, context, agent, publish);
    }
    if (resource !== 'agents') return;
    if (!id && method === 'GET')
      return cursorPage(
        definitions().map((item) => item.definition),
        params,
        'definitionId'
      );
    const agent = id ? get(id) : create(body);
    const { definition, releases, aliases } = agent;
    if (!op) return { definition, releases, aliases };
    if (body.metadataScope !== definition.metadataScope) throw new MockFailure('范围与 Agent 不一致', 409);
    if (op === 'releases' && !key) return manualRelease(agent, body);
    if (op === 'releases' && action === 'publish') return publish(fixed(agent, key), body.expectedVersionNo);
    if (op === 'aliases')
      return bind(agent, readAliasCode(decodeURIComponent(key)), body.releaseId, body.expectedVersionNo);
  }
  const routes = () =>
    definitions().flatMap(({ definition, releases, aliases }) =>
      definition.status !== 'ACTIVE'
        ? []
        : aliases.flatMap((alias) => {
            const release = releases.find((r) => r.releaseId === alias.releaseId && r.status === 'ACTIVE');
            return release && alias.status === 'ACTIVE'
              ? [
                  {
                    aliasId: String(alias.aliasId),
                    definitionId: String(definition.definitionId),
                    definitionName: String(definition.name),
                    alias: String(alias.aliasCode),
                    releaseId: String(alias.releaseId),
                    releaseNo: Number(release.releaseNo)
                  }
                ]
              : [];
          })
    );
  return {
    ...context,
    connections: [] as Fields[],
    next,
    owned,
    get definitions() {
      return definitions();
    },
    get,
    create,
    get skills() {
      return skills();
    },
    get capabilities() {
      return capabilities();
    },
    stage,
    publish,
    bind,
    fixed,
    available,
    visibleSkills,
    publishedSkills,
    studioResources,
    handle,
    routes
  };
}
export type AgentCatalog = ReturnType<typeof createAgentCatalog>;
