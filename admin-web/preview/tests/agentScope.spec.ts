import { expect } from '@playwright/test';
import { createAgentStudio } from '../mocks/agentStudio';
import { createAi, createAiCatalog } from '../mocks/ai';
import { createOperationsDemo } from '../mocks/operations';
import type { Fields } from '../mocks/runtime';
import { test, openMenu, choose, switchTenant, expectReadyButton } from './console';
import { holdRead, interrupt } from './mockTransport';
import { createAgentApplication, createAgentCatalog } from '../mocks/agentCatalog';
import {
  agentBindingsAvailable,
  capabilityBindingsAvailable,
  skillBindingsAvailable
} from '../mocks/agentDependencies';
import { versionReferences } from '../mocks/agentVersionImpacts';
import { resources, addCapabilityPermission, adminCatalog } from './agentResourceFixture';

test('应用共享别名在两租户联动运行和 IM 入口，租户别名单独停用', async ({ consolePage: page }) => {
  const { main, find, pick, confirm, section, action } = await resources(page, '资源与版本');
  const appAlias = find('资料核对助手');
  const tenantAlias = find('待办助手');
  const aliases = async () => {
    await pick('资源类型', 'Agent 别名');
    await expect(tenantAlias).toContainText('main');
    await pick('资源归属', '应用共享');
    await expect(appAlias).toContainText('main');
  };
  await aliases();
  await appAlias.getByText('检查停用').click();
  await confirm('停用');
  await expect(appAlias).toContainText('已停用');
  await switchTenant(page, '研发租户');
  await main.getByRole('tab', { name: '资源与版本' }).click();
  await aliases();
  await expect(appAlias).toContainText('已停用');
  await expect(appAlias.getByRole('cell', { name: '2', exact: true })).toBeVisible();
  await main.getByRole('tab', { name: '运行调试' }).click();
  await main.getByText('发起 Agent Run').click();
  await expect(section).toContainText('没有可运行的已发布入口');
  await expect(action('提交运行')).toBeDisabled();
  await page.keyboard.press('Escape');
  await expect(section).toBeHidden();
  await openMenu(page, '/platform/im/channels');
  await main.getByText('新增渠道', { exact: true }).click();
  const route = main.getByRole('combobox', { name: 'Agent 路由' });
  await expect(route).toBeEnabled();
  await route.press('ArrowDown');
  const choices = page.locator('.ant-select-dropdown:visible');
  await expect(choices).toContainText('待办助手');
  await expect(choices).not.toContainText('资料核对助手');
  await route.press('Escape');
  await openMenu(page, '/platform/agents');
  await main.getByRole('tab', { name: '资源与版本' }).click();
  await aliases();
  await appAlias.getByText('检查启用').click();
  await confirm('启用');
  await pick('资源归属', '当前租户');
  await tenantAlias.getByText('检查停用').click();
  await confirm('停用');
  await expect(tenantAlias).toContainText('已停用');
  await switchTenant(page, '演示租户');
  await main.getByRole('tab', { name: '资源与版本' }).click();
  await pick('资源类型', 'Agent 别名');
  await expect(tenantAlias).toContainText('已启用');
  await pick('资源归属', '应用共享');
  await expect(appAlias).toContainText('已启用');
  await expect(appAlias.getByRole('cell', { name: '3', exact: true })).toBeVisible();
});

test('已打开租户可以接续另一租户的应用能力发布和 Skill 变更', async ({ consolePage: page }) => {
  const { main, section, find, pick, action, select, field, confirm } = await resources(page, '资源与版本');
  const go = async (name: string) => main.getByRole('tab', { name, exact: true }).click();
  const inspect = async (kind: string) => {
    await go('资源与版本');
    await pick('资源归属', '应用共享');
    await pick('资源类型', kind);
  };
  const skill = find('review-checklist');
  await inspect('Skill 目录');
  await skill.getByText('检查停用').click();
  await confirm('停用');
  await expect(skill).toContainText('已停用');
  await switchTenant(page, '研发租户');
  await inspect('Skill 目录');
  await expect(skill).toContainText('已停用');
  await skill.getByText('检查启用').click();
  await confirm('启用');
  await go('能力与模型');
  await pick('能力范围', 'APP');
  await main.getByText('暂存能力版本').click();
  await expect(section).toContainText('App 共享');
  await field('code').fill('review.lookup');
  await field('name').fill('应用清单');
  await select('executionTarget', '本地已注册处理器');
  await addCapabilityPermission(page);
  await action('暂存版本').click();
  await expect(section).toContainText('尚未发布');
  await action('关闭').first().click();
  await expect(section).toBeHidden();
  await switchTenant(page, '演示租户');
  await inspect('Skill 目录');
  await expect(skill).toContainText('已启用');
  await pick('资源类型', '能力目录');
  const shared = find('review.lookup');
  await shared.getByText('版本历史', { exact: true }).click();
  await expect(section).toContainText('review.lookup');
  await expect(section).toContainText('待准入');
  await action('发布版本').click();
  await section.locator('textarea').fill('核对应用共享处理器');
  await action('确认发布版本').click();
  await expect(section.locator('button[aria-current="true"]')).toContainText('已启用');
  await action('关闭').first().click();
  await expect(section).toBeHidden();
  await switchTenant(page, '研发租户');
  await go('能力与模型');
  await pick('能力范围', 'APP');
  await expect(shared).toContainText('agent:definition:read');
  await expect(find('tenant.task.lookup')).toHaveCount(0);
});

test('同一 App 的共享定义、版本与别名同步，跨 App 同码资源和租户私有运行入口独立', () => {
  const appA = createAgentApplication('10');
  const appB = createAgentApplication('20');
  const catalog = (app: typeof appA, tenantId: string) =>
    createAgentCatalog({ app, tenantId, canPublish: () => true, isPlatformAdmin: () => true });
  const author = catalog(appA, '101');
  const peer = catalog(appA, '102');
  const other = catalog(appB, '101');
  const publish = (target: typeof author, scope: string, name: string) => {
    const entry = target.create({ metadataScope: scope, code: 'qa-review', name });
    const release = target.publish(target.stage(entry, entry.draft.content as Fields, 'example-digest'));
    target.bind(entry, 'main', release.releaseId, '0');
    return entry;
  };
  const shared = publish(author, 'APP', '共享资料');
  publish(author, 'TENANT', '专用资料');
  publish(other, 'APP', '其他应用资料');
  const routes = (target: typeof author) => target.routes().map((row) => row.definitionName);
  expect(routes(author)).toEqual(expect.arrayContaining(['专用资料', '共享资料']));
  expect(routes(peer)).toContain('共享资料');
  expect(routes(peer)).not.toContain('专用资料');
  expect(routes(other)).toContain('其他应用资料');
  expect(routes(other)).not.toContain('共享资料');
  expect(() => publish(peer, 'APP', '重复')).toThrow('Agent 编码已存在');
  const updated = peer.get(String(shared.definition.definitionId));
  const next = peer.publish(peer.stage(updated, updated.draft.content as Fields, 'updated-digest'));
  peer.bind(updated, 'main', next.releaseId, updated.aliases[0].versionNo);
  const version = (target: typeof author) =>
    target.routes().find((route) => route.definitionId === shared.definition.definitionId)?.releaseNo;
  expect(version(author)).toBe(2);
  expect(version(other)).toBe(1);
  expect(() => author.create({ code: 'missing-scope' })).toThrow('资源归属');
});

test('发布可逆写入能力后，补偿版本的退役检查显示本租户引用并隐藏跨租户明细', async ({ consolePage: page }) => {
  const { main, section, field, pick, select, action, find } = await resources(page, '能力与模型');
  await main.getByText('暂存能力版本').click();
  await field('code').fill('review.lookup');
  await field('name').fill('资料变更');
  await select('executionTarget', '本地已注册处理器');
  await addCapabilityPermission(page);
  await select('riskLevel', '可逆写入');
  await select('minimumApprovalMode', '双人审批');
  await select('idempotencyMode', 'IDEMPOTENCY_KEY_REQUIRED');
  await select('compensationCapabilityVersionId', 'document.lookup v1 · APP');
  await action('暂存版本').click();
  await expect(section).toContainText('已暂存 review.lookup v1');
  await action('关闭').first().click();
  await expect(section).toBeHidden();
  const inspect = async () => {
    await main.getByRole('tab', { name: '资源与版本' }).click();
    await pick('资源归属', '应用共享');
    await pick('资源类型', '能力目录');
    await find('document.lookup').getByText('版本管理').click();
    await action('检查退役 v1').click();
  };
  await inspect();
  await expect(section).toContainText('可见引用 1 · 阻塞 0 · 进行中 0');
  await expect(section).toContainText('直接引用');
  await expect(section).toContainText('能力版本 · ID');
  await page.keyboard.press('Escape');
  await expect(section).toBeHidden();
  await pick('资源归属', '当前租户');
  const staged = find('review.lookup');
  await staged.getByText('版本历史', { exact: true }).click();
  for (const content of ['REVERSIBLE_WRITE', 'DUAL', 'IDEMPOTENCY_KEY_REQUIRED', '9101'])
    await expect(section).toContainText(content);
  await action('发布版本').click();
  await section.locator('textarea').fill('可逆写入能力和补偿版本已核对');
  await action('确认发布版本').click();
  await expect(section.locator('button[aria-current="true"]')).toContainText('已启用');
  await action('关闭').first().click();
  await expect(section).toBeHidden();
  await find('review.lookup').getByText('版本管理').click();
  await expect(section).toContainText('已发布');
  await page.keyboard.press('Escape');
  await expect(section).toBeHidden();
  await inspect();
  await expect(section).toContainText('可见引用 1 · 阻塞 1 · 进行中 0');
  await expect(section).toContainText('有引用阻止此操作');
  await expect(action('提交退役')).toBeDisabled();
  await page.keyboard.press('Escape');
  await expect(section).toBeHidden();
  await switchTenant(page, '研发租户');
  await inspect();
  await expect(section).toContainText('可见引用 0 · 阻塞 0 · 进行中 0');
  await expect(section).toContainText('有引用阻止此操作');
  await expect(section).toContainText('还有当前范围外的影响');
  await expect(section).not.toContainText('能力版本 · ID');
  await expect(action('提交退役')).toBeDisabled();
  await action('返回版本列表').click();
  await action('检查安全退役 v1').click();
  await expect(section).toContainText('还有当前范围外的影响');
  await section.locator('textarea').fill('仅核查紧急停用按钮的可用性');
  await expect(action('提交安全退役')).toBeEnabled();
});

test('补偿依赖按冻结 ID 追溯，重复路径只保留最短引用，不跨 App 影响同 ID 版本', () => {
  const create = (appId: string) =>
    createAgentCatalog({
      app: createAgentApplication(appId),
      tenantId: '101',
      canPublish: () => true,
      isPlatformAdmin: () => true
    });
  const owner = create('10');
  const other = create('20');
  const tenant = owner.owned('TENANT');
  const capability = (capabilityVersionId: string, target: string) => ({
    capabilityVersionId,
    metadataScope: 'TENANT',
    status: 'ACTIVE',
    compensationCapabilityVersionId: target
  });
  tenant.capabilities.push(capability('310', '9101'), capability('311', '310'));
  tenant.skills.push({
    definition: { metadataScope: 'TENANT', status: 'ACTIVE' },
    releases: [{ releaseId: '400', status: 'ACTIVE', capabilityDependencies: [{ capabilityVersionId: '311' }] }],
    contents: new Map()
  });
  const agent = owner.get('2');
  agent.releases[0].skillBindings = [{ skillReleaseId: '400' }];
  agent.releases[0].capabilityBindings = [{ capabilityVersionId: '9101' }];
  const impacts = (catalog: typeof owner) =>
    versionReferences(
      catalog,
      { references: () => [] },
      { active: () => [] },
      catalog.available('APP').find((row) => row.capabilityVersionId === '9101')!
    );
  const refs = impacts(owner);
  expect(refs.map((r) => r.id)).toEqual(['310', '201', '202', '311', '203', '400']);
  expect(refs).toEqual(
    expect.arrayContaining([
      expect.objectContaining({ type: 'AGENT_CAPABILITY', id: '310', direct: true, blocking: true }),
      expect.objectContaining({ type: 'AGENT_CAPABILITY', id: '311', direct: false }),
      expect.objectContaining({ type: 'AGENT_SKILL_RELEASE', id: '400', direct: false }),
      expect.objectContaining({ type: 'AGENT_RELEASE', id: '201', direct: true }),
      expect.objectContaining({ type: 'AGENT_ALIAS', id: '202', direct: false }),
      expect.objectContaining({ type: 'AGENT_DRAFT', id: '203', direct: false, blocking: false })
    ])
  );
  expect(impacts(other)).toEqual([]);
  agent.releases[0].capabilityBindings = [];
  expect(impacts(owner).find((row) => row.id === '201')?.direct).toBe(false);
});

test('停用补偿目录时阻止启用依赖它的能力，恢复补偿目录后可以再次启用', async ({ consolePage: page }) => {
  const { main, section, field, select, pick, find, publish, action, confirm } = await resources(page, '能力与模型');
  await main.getByText('暂存能力版本').click();
  await field('code').fill('review.lookup');
  await field('name').fill('核对记录');
  await select('executionTarget', '本地已注册处理器');
  await addCapabilityPermission(page);
  await select('compensationCapabilityVersionId', 'document.lookup v1 · APP');
  await action('暂存版本').click();
  await publish();
  await action('关闭').first().click();
  await expect(section).toBeHidden();
  await main.getByRole('tab', { name: '资源与版本' }).click();
  await pick('资源类型', '能力目录');
  const local = find('review.lookup');
  const app = find('document.lookup');
  await local.getByText('检查停用').click();
  await confirm('停用');
  await pick('资源归属', '应用共享');
  await app.getByText('检查停用').click();
  await confirm('停用');
  await pick('资源归属', '当前租户');
  await local.getByText('检查启用').click();
  await expect(section).toContainText('关联版本或依赖不可用');
  await section.locator('textarea').fill('依赖未恢复');
  await expect(action('提交启用')).toBeDisabled();
  await action('重新检查影响').click();
  await expect(section).toContainText('关联版本或依赖不可用');
  await section.locator('textarea').clear();
  await page.keyboard.press('Escape');
  await expect(section).toBeHidden();
  await expect(local).toContainText('已停用');
  await pick('资源归属', '应用共享');
  await app.getByText('检查启用').click();
  await confirm('启用');
  await pick('资源归属', '当前租户');
  await local.getByText('检查启用').click();
  await confirm('启用');
  await expect(local).toContainText('已启用');
});

test('启用目录不能绕过间接 Skill、补偿链及绑定的 MCP，恢复准确版本后重新放行', () => {
  const catalog = adminCatalog('101');
  const tenant = catalog.owned('TENANT');
  const mcp = { connectionId: '901', connectionCode: 'review-tools', status: 'ACTIVE' };
  catalog.connections.push(mcp);
  const original = {
    capabilityVersionId: '311',
    capabilityId: '301',
    metadataScope: 'TENANT',
    status: 'ACTIVE',
    executionTarget: 'MCP',
    inputSchema: { 'x-saasforge-mcp': { connectionId: '901', connectionCode: 'review-tools' } }
  };
  tenant.capabilities.push(
    original,
    { ...original, capabilityVersionId: '312' },
    { capabilityVersionId: '313', metadataScope: 'TENANT', status: 'ACTIVE', compensationCapabilityVersionId: '311' }
  );
  const skill = {
    definition: { definitionId: '401', metadataScope: 'TENANT', status: 'ACTIVE' },
    releases: [
      { releaseId: '411', status: 'ACTIVE', capabilityDependencies: [{ capabilityVersionId: '313' }] },
      { releaseId: '412', status: 'ACTIVE', skillDependencies: [{ skillReleaseId: '411' }] }
    ],
    contents: new Map()
  };
  tenant.skills.push(skill);
  const release = { skillBindings: [{ skillReleaseId: '412' }] };
  const ready = () => agentBindingsAvailable(catalog, 'TENANT', release);
  expect(ready()).toBe(true);
  expect(agentBindingsAvailable(catalog, 'APP', release)).toBe(false);
  expect(capabilityBindingsAvailable(catalog, 'APP', [{ capabilityVersionId: '313' }])).toBe(false);
  mcp.status = 'DISABLED';
  expect(ready()).toBe(false);
  mcp.status = 'ACTIVE';
  mcp.connectionId = '902';
  expect(ready()).toBe(false);
  mcp.connectionId = '901';
  original.status = 'RETIRED';
  expect(ready()).toBe(false);
  original.status = 'ACTIVE';
  expect(ready()).toBe(true);
  skill.definition.status = 'DISABLED';
  expect(ready()).toBe(false);
  expect(skillBindingsAvailable(catalog, 'TENANT', release.skillBindings, '401')).toBe(true);
});

test('共享 Skill 被私有版本引用，普通停用和历史退役须受保护，安全退役不泄露其他租户', async ({ consolePage: page }) => {
  const { main, section, field, action, find } = await resources(page);
  const privateCode = 'dev-notes';
  await main.getByText('创建 Skill', { exact: true }).click();
  await field('code').fill(privateCode);
  await field('name').fill('部门复核清单');
  await action('下一步').click();
  await field('body').fill('使用已核准的清单核对提交内容');
  await action('添加 Skill').click();
  await choose(
    page,
    section.getByRole('combobox', { name: 'Skill 1', exact: true }),
    'review-checklist',
    'review-checklist'
  );
  await choose(page, section.getByRole('combobox', { name: 'Skill 版本 1', exact: true }), 'r1');
  await action('完成').click();
  await expect(section).toBeHidden();
  await find(privateCode).getByText('版本与正文').click();
  await action('发布所选版本').click();
  await expect(section).toContainText('r1 · 已发布');
  await action('关闭').first().click();
  await expect(section).toBeHidden();
  const view = async () => {
    const skill = find('review-checklist');
    await skill.getByText('版本与正文').click();
    await action('停用所选版本').click();
  };
  await view();
  await expect(section).toContainText('暂时无法停用');
  await expect(section).toContainText(privateCode);
  await expect(section).not.toContainText('还有其他阻断项');
  await action('取消操作').click();
  await action('关闭').first().click();
  await expect(section).toBeHidden();
  await switchTenant(page, '研发租户');
  await main.getByRole('tab', { name: 'Skill 与 MCP' }).click();
  await expect(find('office-21')).toBeVisible();
  await view();
  await expect(section).toContainText('暂时无法停用');
  await expect(section).toContainText('还有其他阻断项，部分详情不可见。');
  await expect(section).toContainText('未发现可见关联');
  await expect(section).not.toContainText(privateCode);
  await expect(action('继续停用')).toBeDisabled();
  await action('取消操作').click();
  await action('安全退役').click();
  await expect(section).toContainText('还有其他阻断项');
  await section.getByLabel('操作原因', { exact: true }).fill('检查紧急退役告警');
  await expect(action('继续安全退役')).toBeEnabled();
  await action('取消操作').click();
  await action('版本历史').click();
  await action('退役版本').click();
  await section.getByLabel('操作原因').fill('复核退役保护');
  await action('确认退役版本').click();
  await expect(section).toContainText('仍有引用，请先处理');
  await expect(section).not.toContainText(privateCode);
});

test('租户创建同码 Skill 后，列表使用私有定义，应用目录及另一租户仍可查看原定义', async ({ consolePage: page }) => {
  const { main, field, find, section, action, pick } = await resources(page);
  const item = find('review-checklist');
  await expect(item).toHaveCount(1);
  await expect(item).toContainText('资料核对清单');
  await main.getByText('创建 Skill', { exact: true }).click();
  await field('code').fill('review-checklist');
  await field('name').fill('演示部核对清单');
  await action('下一步').click();
  await field('body').fill('按部门规范复核资料');
  await action('完成').click();
  await expect(section).toBeHidden();
  await expect(item).toHaveCount(1);
  await expect(item).toContainText('演示部核对清单');
  await main.getByRole('tab', { name: '资源与版本' }).click();
  await pick('资源归属', '应用共享');
  await pick('资源类型', 'Skill 目录');
  await expect(item).toContainText('资料核对清单');
  await switchTenant(page, '研发租户');
  await main.getByRole('tab', { name: 'Skill 与 MCP' }).click();
  await expect(item).toHaveCount(1);
  await expect(item).toContainText('资料核对清单');
});

test('同码私有 Skill 未发布时不回退共享版本，已绑定的共享版本仍按发布 ID 可查', () => {
  const catalog = adminCatalog('102');
  const seed = (scope: string, id: string) => {
    const row = {
      definition: { definitionId: id, metadataScope: scope, status: 'ACTIVE', skillName: scope, skillCode: 'review' },
      releases: [{ releaseId: id + '1', releaseNo: 1, status: 'ACTIVE' }],
      contents: new Map()
    };
    catalog.owned(scope).skills.push(row);
    return row;
  };
  seed('APP', '84');
  seed('TENANT', '85').releases[0].status = 'STAGED';
  expect(catalog.publishedSkills('TENANT')).toEqual([]);
  const data = catalog.studioResources('TENANT', new URLSearchParams('skillReleaseIds=841'));
  expect(data.skills).toEqual([]);
  expect(data.boundSkills).toMatchObject([{ releaseId: '841', available: true, metadataScope: 'APP' }]);
  expect(catalog.publishedSkills('APP')).toMatchObject([{ releaseId: '841' }]);
});

test('工作室计划和草稿拒绝嵌套的归属字段，计划摘要只返回 JSON 类型与 UTF-8 字节数', async () => {
  const catalog = adminCatalog('101');
  const ai = createAi('101', createAiCatalog('10', []), () => true);
  const studio = createAgentStudio(catalog, ai, createOperationsDemo('101', '10').schedules);
  const call = (method: string, endpoint: string, body: Fields = {}) =>
    studio.handle({
      method,
      path: '/agent-definitions/1/studio/' + endpoint,
      body,
      params: new URLSearchParams(),
      headers: new Headers(),
      signal: new AbortController().signal
    });
  const draft = catalog.get('1').draft;
  const revision = draft.versionNo;
  const override = { properties: { items: [{ tenantId: '102' }] } };
  const content = { ...(draft.content as Fields), outputSchema: override };
  expect(() => call('PUT', 'draft', { content, expectedVersionNo: revision })).toThrow(/tenantId/);
  expect(() => call('POST', 'draft/validate', { content })).toThrow(/tenantId/);
  expect(draft.versionNo).toBe(revision);
  const plan = {
    name: '周期复核',
    aliasName: 'main',
    cronExpression: '0 0 9 * * ?',
    timezone: 'Asia/Shanghai',
    enabled: false
  };
  expect(() => call('POST', 'schedules', { ...plan, input: override })).toThrow(/tenantId/);
  expect(call('GET', 'schedules')).toHaveLength(0);
  for (const [kind, input] of [
    ['STRING', '周报'],
    ['NUMBER', 101],
    ['BOOLEAN', true],
    ['ARRAY', [1, 2]],
    ['OBJECT', { avatarFileId: null }]
  ] as const) {
    const result = call('POST', 'schedules', { ...plan, input });
    expect(result).not.toHaveProperty('input');
    expect(result).toMatchObject({
      inputSummary: { kind, bytes: new TextEncoder().encode(JSON.stringify(input)).length }
    });
  }
});

test('版本管理翻页、返回和放弃操作原因时保留原版本与按钮', async ({ consolePage: page }) => {
  await switchTenant(page, '研发租户');
  const { find, section, action } = await resources(page, '资源与版本');
  const versions = find('release-review').getByRole('button', { name: '版本管理 release-review ID 73' });
  await versions.click();
  const prev = action('上一页版本'),
    next = action('下一页版本');
  await expect(next).toBeEnabled();
  await next.click();
  const retire = action('检查退役 v21');
  await expect(retire).toBeVisible();
  await expect(prev).toBeFocused();
  await expect(prev).toBeInViewport();
  await expect(next).toBeDisabled();
  await retire.click();
  const feedback = section.getByRole('group', { name: '引用检查' });
  await expect(feedback).toBeFocused();
  await expect(section).toContainText('版本 ID 7321');
  await action('返回版本列表').click();
  await expect(retire).toBeFocused();
  await expect(section).toContainText('第 2 页');
  const discard = action('检查废弃 v22');
  await discard.click();
  const reason = section.locator('textarea');
  await reason.fill('核对发布范围');
  await action('返回版本列表').click();
  await action('继续编辑').click();
  await expect(reason).toHaveValue('核对发布范围');
  await action('返回版本列表').click();
  await action('放弃输入').click();
  await expect(discard).toBeFocused();
  await expect(section).toContainText('第 2 页');
  await prev.press('Enter');
  await expect(next).toBeFocused();
  await expect(next).toBeInViewport();
  await expect(section).toContainText('第 1 页');
  await section.getByText('关闭', { exact: true }).click();
  await expectReadyButton(versions);
});

test('版本管理第二页读取失败原页重试，慢请求结束后保留手动切走的焦点', async ({ consolePage: page }) => {
  await switchTenant(page, '研发租户');
  const { find, section, action } = await resources(page, '资源与版本');
  const versions = find('release-review').getByRole('button', { name: '版本管理 release-review ID 73' });
  await versions.click();
  const endpoint = /\/agent-lifecycle\/definitions\/73\/versions$/;
  await expect(action('下一页版本')).toBeEnabled();
  await interrupt(page, endpoint, 'send', 'GET');
  await action('下一页版本').click();
  await expectReadyButton(action('重新查询'));
  await action('重新查询').press('Enter');
  await expectReadyButton(action('上一页版本'));
  await expect(action('检查退役 v21')).toBeVisible();
  const resume = await holdRead(page, endpoint);
  await action('上一页版本').click();
  await expect(section).toContainText('正在读取版本');
  const close = section.getByLabel('关闭', { exact: true });
  await close.focus();
  await resume();
  await expect(action('下一页版本')).toBeEnabled();
  await expect(close).toBeFocused();
  await close.press('Escape');
  await expectReadyButton(versions);
});
