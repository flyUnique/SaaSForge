import type { PlannedWithdrawal } from './portableResources';
import { releaseHistory } from './agentHistory';
import { dependencyDepths } from './agentDependencies';
import type { createAgentRuns } from './agentRuns';
import type { createAgentPolicies } from './agentPolicies';
import { agentOperationKey, now, requireAgentReceipt, type AgentCatalog, type AgentSkill } from './agentCatalog';
import {
  advance,
  contentDigest,
  MockFailure,
  pageOf,
  record,
  rowsAfterId,
  type DemoRequest,
  type Fields
} from './runtime';

export function impactPage<T extends { blocking: boolean; inFlight: boolean }>(values: T[], params: URLSearchParams) {
  return {
    ...pageOf(values, params),
    blockingTotal: String(values.filter((x) => x.blocking).length),
    inFlightTotal: String(values.filter((x) => x.inFlight).length)
  };
}
export function createAgentSkills(
  catalog: AgentCatalog,
  runs: ReturnType<typeof createAgentRuns>,
  policies: ReturnType<typeof createAgentPolicies>
) {
  const { owned, next } = catalog;
  const receipts = new Map<string, Fields>();
  function create({ code, name, description, metadataScope }: Fields) {
    const { skills } = owned(metadataScope);
    if (skills.some((s) => s.definition.skillCode === code))
      throw new MockFailure('同一范围内已存在此 Skill 编码', 409);
    const item: AgentSkill = {
      definition: {
        definitionId: next(),
        skillCode: code,
        skillName: name,
        description,
        metadataScope,
        status: 'ACTIVE',
        lastReleaseNo: 0,
        versionNo: '1',
        createdAt: now(),
        updatedAt: now()
      },
      releases: [],
      contents: new Map()
    };
    skills.unshift(item);
    return item;
  }
  function stage(item: AgentSkill, input: Fields, contentHash: string) {
    const { definition: d } = item;
    const { definitionId, metadataScope } = d;
    const { skillRefs, capabilityRefs, idempotencyKey } = input;
    const prior = item.releases.find((r) => r.idempotencyKey === idempotencyKey);
    if (prior) return prior;
    const skillDependencies = (skillRefs as Fields[]).map((ref) => {
      const s = record(
        catalog.publishedSkills(metadataScope),
        (s) => s.skillCode === ref.skillCode && s.releaseNo === ref.releaseNo && s.definitionId !== definitionId
      );
      return { ...ref, skillReleaseId: s.releaseId };
    });
    const capabilityDependencies = (capabilityRefs as Fields[]).map((ref) => {
      const c = record(
        catalog.available(metadataScope),
        (c) => c.capabilityCode === ref.capabilityCode && c.capabilityVersion === ref.capabilityVersion
      );
      return { ...ref, capabilityVersionId: c.capabilityVersionId };
    });
    return append(item, input, contentHash, skillDependencies, capabilityDependencies);
  }
  function append(
    item: AgentSkill,
    input: Fields,
    contentHash: string,
    skillDependencies: Fields[],
    capabilityDependencies: Fields[]
  ) {
    const { definition: d } = item;
    const { definitionId, metadataScope } = d;
    const { body, resourceRefs, applicability, idempotencyKey } = input;
    const releaseId = next(),
      releaseNo = Number(d.lastReleaseNo) + 1;
    const release: Fields = {
      releaseId,
      definitionId,
      metadataScope,
      releaseNo,
      status: 'STAGED',
      bodyAvailable: true,
      bodyBytes: new TextEncoder().encode(String(body)).length,
      skillDependencies,
      capabilityDependencies,
      idempotencyKey,
      contentHash,
      versionNo: '0',
      createdAt: now(),
      createdByType: 'SYS_USER',
      createdById: '1001'
    };
    item.releases.unshift(release);
    item.contents.set(releaseId, {
      releaseId,
      releaseNo,
      definitionId,
      contentHash,
      body,
      resourceRefs,
      applicability
    });
    Object.assign(d, { lastReleaseNo: releaseNo, versionNo: String(Number(d.versionNo) + 1), updatedAt: now() });
    return release;
  }
  function publish(row: Fields, expected: unknown = row.versionNo) {
    return Object.assign(catalog.publish(row, expected), { publishedByType: 'SYS_USER', publishedById: '1001' });
  }
  catalog.app.seedShared('skills', () => {
    const seed = create({
      metadataScope: 'APP',
      code: 'review-checklist',
      name: '资料核对清单',
      description: '检查资料的提交要素'
    });
    publish(
      stage(
        seed,
        {
          body: '先核对名称、来源和生效日期，再列出需要补充的材料。',
          resourceRefs: [],
          applicability: {},
          skillRefs: [],
          capabilityRefs: [],
          idempotencyKey: 'demo-checklist'
        },
        '01'.repeat(32)
      )
    );
  });
  const examples = [
    '会议纪要',
    '工单分类',
    '排期提醒',
    '文档校对',
    '周报整理',
    '团队通知',
    '反馈归纳',
    '发票核验',
    '名录整理',
    '报表摘要',
    '指标释义',
    '导入检查',
    '知识检索',
    '合同清点',
    '表单复核',
    '流程跟踪',
    '邮件草拟',
    '事件复盘',
    '清单比对',
    '附件检查',
    '记录归档'
  ];
  examples.forEach((name, index) => {
    const code = 'office-' + (index + 1);
    const item = create({ code, name, description: '按任务材料完成' + name, metadataScope: 'TENANT' });
    if (index === examples.length - 1) return;
    const release = stage(
      item,
      {
        body: '根据已提供的资料完成' + name + '，保留出处并标记待核实的内容。',
        resourceRefs: [],
        applicability: {},
        skillRefs: [],
        capabilityRefs: [],
        idempotencyKey: code
      },
      String(index + 10).repeat(32)
    );
    if (index < examples.length - 2) publish(release);
  });
  function references(releaseId: unknown, abandon = false) {
    const affected = dependencyDepths(catalog, [releaseId]);
    const result: {
      resourceType: string;
      metadataScope: unknown;
      resourceCode: unknown;
      versionId: unknown;
      status: unknown;
      blocking: boolean;
      depth: number;
      inFlight: boolean;
    }[] = [];
    function add(
      resourceType: string,
      metadataScope: unknown,
      resourceCode: unknown,
      versionId: unknown,
      status: unknown,
      depth: number,
      blocking: boolean,
      inFlight = false
    ) {
      result.push({
        resourceType,
        metadataScope,
        resourceCode,
        versionId,
        status,
        depth,
        blocking: abandon || blocking,
        inFlight
      });
    }
    for (const { definition, releases } of catalog.skills) {
      for (const release of releases) {
        const depth = affected.skills.get(release.releaseId);
        if (depth)
          add(
            'AGENT_SKILL_RELEASE',
            definition.metadataScope,
            definition.skillCode,
            release.releaseId,
            release.status,
            depth,
            release.status === 'ACTIVE'
          );
      }
    }
    const byRelease = new Map(
      policies
        .active()
        .filter((p) => p.targetScope === 'AGENT_RELEASE')
        .map((p) => [p.scopeRefId, p])
    );
    for (const { definition, draft, releases, aliases } of catalog.definitions) {
      const { metadataScope, code } = definition;
      const draftDepth = affected.drafts.get(draft.draftId);
      if (draftDepth) add('AGENT_DRAFT', metadataScope, code, draft.draftId, 'DRAFT', draftDepth, false);
      for (const { releaseId, status } of releases) {
        const depth = affected.agents.get(releaseId);
        if (!depth) continue;
        add('AGENT_RELEASE', metadataScope, code, releaseId, status, depth, status === 'ACTIVE');
        const policy = byRelease.get(releaseId);
        if (policy)
          add('AGENT_POLICY', metadataScope, policy.policyCode, policy.policyId, policy.status, depth + 1, true);
      }
      for (const { releaseId, aliasCode, aliasId, status } of aliases) {
        const depth = affected.agents.get(releaseId);
        if (depth) add('AGENT_ALIAS', metadataScope, aliasCode, aliasId, status, depth + 1, status === 'ACTIVE');
      }
    }
    for (const { run, purpose, approval, toolCalls, inFlight } of runs.references(new Set(affected.agents.keys()))) {
      const depth = affected.agents.get(run.agentReleaseId)! + 1;
      add('AGENT_RUN', 'TENANT', purpose, run.runId, run.status, depth, inFlight, inFlight);
      if (approval) {
        const pending = inFlight && ['PENDING', 'APPROVED'].includes(String(approval.status));
        add('AGENT_APPROVAL', 'TENANT', 'APPROVAL', approval.approvalId, approval.status, depth + 1, pending, pending);
      }
      for (const tool of toolCalls) {
        const pending =
          inFlight && ['PROPOSED', 'WAITING_APPROVAL', 'APPROVED', 'EXECUTING'].includes(String(tool.status));
        add('AGENT_TOOL_CALL', 'TENANT', 'TOOL_CALL', tool.toolCallId, tool.status, depth + 1, pending, pending);
      }
    }
    return result.sort(
      (a, b) =>
        a.depth - b.depth ||
        a.resourceType.localeCompare(b.resourceType) ||
        String(a.versionId).localeCompare(String(b.versionId), 'en', { numeric: true })
    );
  }
  function otherBlockers(row: Fields, abandon: boolean) {
    if (row.metadataScope !== 'APP') return false;
    for (const [tenantId, impact] of catalog.app.impacts)
      if (tenantId !== catalog.tenantId && impact.skill(row.releaseId, abandon)) return true;
    return false;
  }
  function change(item: AgentSkill, row: Fields, action: string, body: Fields) {
    const { definitionId, metadataScope, releaseId } = row;
    const { idempotencyKey, expectedVersionNo } = body;
    const versionNo = advance(String(row.versionNo), expectedVersionNo);
    const status = action === 'ABANDON' ? 'ABANDONED' : action === 'DELETE_EMPTY' ? 'DELETED' : 'RETIRED';
    if (action === 'DELETE_EMPTY') {
      if (item.releases.length) throw new MockFailure('请先处理目录中的版本', 409);
      const { skills } = owned(metadataScope);
      skills.splice(skills.indexOf(item), 1);
    } else {
      if ((action === 'ABANDON' ? 'STAGED' : 'ACTIVE') !== row.status) throw new MockFailure('版本状态已变化', 409);
      if (
        action !== 'SECURITY_RETIRE' &&
        (references(releaseId, action === 'ABANDON').some((r) => r.blocking) ||
          otherBlockers(row, action === 'ABANDON'))
      )
        throw new MockFailure('仍有引用，请先处理', 409);
      Object.assign(row, { versionNo, status, retiredAt: now(), retiredByType: 'SYS_USER', retiredById: '1001' });
    }
    const result = {
      operationId: next(),
      definitionId,
      metadataScope,
      releaseId,
      action,
      idempotencyKey,
      versionNo,
      status,
      occurredAt: now()
    };
    receipts.set(agentOperationKey(metadataScope, idempotencyKey), result);
    return result;
  }
  function handle(request: DemoRequest) {
    const { path, params, method, body } = request;
    const [, resource, id, op, key, action] = path.split('/');
    if (resource === 'metadata-changes' && id === 'AGENT_SKILL_RELEASE') {
      const item = record(catalog.skills, (s) => s.definition.definitionId === op);
      return releaseHistory(request, catalog, item, publish, (row) => {
        change(item, row, 'RETIRE', {
          expectedVersionNo: row.versionNo,
          idempotencyKey: ['publication', row.releaseId, row.versionNo].join(':')
        });
      });
    }
    if (resource !== 'agent-skills') return;
    if (id === 'operations') {
      const receipt = receipts.get(agentOperationKey(params.get('metadataScope'), decodeURIComponent(op)));
      return requireAgentReceipt(receipt, 'AGENT_SKILL_OPERATION_NOT_FOUND');
    }
    const applied = receipts.get(agentOperationKey(body.metadataScope, body.idempotencyKey));
    if (applied) return applied;
    if (!id && method === 'GET') {
      const rows = catalog.visibleSkills(params.get('metadataScope') ?? 'TENANT').map((s) => s.definition);
      const pageSize = Number(params.get('pageSize') ?? 20);
      const sorted = rowsAfterId(rows, 'definitionId', params.get('afterDefinitionId'));
      const items = sorted.slice(0, pageSize);
      return { items, nextDefinitionId: sorted.length > pageSize ? items.at(-1)?.definitionId : null };
    }
    const item = id ? record(catalog.skills, (s) => s.definition.definitionId === id) : create(body);
    const { definition, releases, contents } = item;
    if (!op) return { definition, releases };
    if (method === 'POST' && body.metadataScope !== definition.metadataScope) throw new MockFailure('Skill 归属不匹配');
    if (op === 'delete-empty') return change(item, definition, 'DELETE_EMPTY', body);
    if (op !== 'releases') return;
    if (!key) return contentDigest(body).then((hash) => stage(item, body, hash.slice(7)));
    const row = record(releases, (r) => r.releaseId === key);
    if (action === 'content') return contents.get(key);
    if (action === 'publish') return publish(row, body.expectedVersionNo);
    if (action.endsWith('-impact')) {
      const abandon = action === 'abandonment-impact';
      const page = impactPage(references(key, abandon), params);
      const hasOtherBlockers = otherBlockers(row, abandon);
      const blocked = hasOtherBlockers || page.blockingTotal !== '0';
      return {
        ...row,
        ...page,
        references: page.items,
        hasOtherBlockers,
        canAbandon: action === 'abandonment-impact' && row.status === 'STAGED' && !blocked,
        canRetire:
          action !== 'abandonment-impact' &&
          row.status === 'ACTIVE' &&
          (!blocked || action === 'security-retirement-impact')
      };
    }
    if (['abandon', 'retire', 'security-retire'].includes(action))
      return change(item, row, action.replace('-', '_').toUpperCase(), body);
  }
  return {
    handle,
    append,
    publish,
    referenced: (row: Fields, withdraws?: PlannedWithdrawal) =>
      references(row.releaseId, false).some((ref) => ref.blocking && !withdraws?.(ref.resourceType, ref.versionId)) ||
      otherBlockers(row, false),
    blocks: (id: unknown, abandon: boolean) =>
      references(id, abandon).some((row) => row.metadataScope === 'TENANT' && row.blocking)
  };
}
