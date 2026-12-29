import { expect, type Page } from '@playwright/test';
import { test, openMenu, choose, selectMenu, switchTenant } from './console';
import { bindMcpCredential, rotateMcpCredential } from './agentMcp';
import { createAgentPolicies } from '../mocks/agentPolicies';
import { createAgentCapabilities } from '../mocks/agentCapabilities';
import { createCredentialCatalog, createCredentialsDemo } from '../mocks/credentials';
import { createSandboxCatalog, createSandboxConfig } from '../mocks/sandboxConfig';
import type { Fields } from '../mocks/runtime';
import { createAgentApplication, createAgentCatalog } from '../mocks/agentCatalog';
import { versionReferences } from '../mocks/agentVersionImpacts';
import {
  agentBindingsAvailable,
  capabilityBindingsAvailable,
  dependencyDepths,
  skillBindingsAvailable
} from '../mocks/agentDependencies';

async function resources(page: Page, tab = 'Skill 与 MCP') {
  await openMenu(page, '/platform/agents');
  const main = page.locator('main');
  await main.getByRole('tab', { name: tab }).click();
  const section = page.getByRole('dialog').last();
  const find = (key: string) => main.locator('tr[data-row-key]:visible').filter({ hasText: key });
  const action = (name: string) => section.getByRole('button', { name, exact: true });
  const field = (id: string) => section.locator('#' + id);
  const select = (id: string, label: string) => choose(page, field(id), label);
  const pick = (name: string, label: string) => choose(page, main.getByRole('combobox', { name, exact: true }), label);
  const confirm = async (verb: string) => {
    await section.locator('textarea').fill('已核对演示引用');
    await action('提交' + verb).click();
    await action('确认' + verb).click();
    await expect(section).toBeHidden();
  };
  const publish = async () => {
    await section.getByText('查看并发布暂存版本').click();
    await action('发布版本').click();
    await expect(action('确认发布版本')).toBeDisabled();
    await section.locator('textarea').fill('已完成能力核验');
    await action('确认发布版本').click();
    await expect(section.locator('button[aria-current="true"]')).toContainText('已启用');
    await expect(section.locator('button[aria-current="true"]')).not.toContainText('当前生效');
    await expect(action('发布版本')).toBeDisabled();
    await action('关闭').first().click();
  };
  return { main, section, find, field, select, pick, action, confirm, publish };
}

test('Skill 目录翻页与关键字重查，停用后再启用', async ({ consolePage: page }) => {
  const { main, section, find, pick, action, confirm } = await resources(page, '资源与版本');
  await pick('资源类型', 'Skill 目录');
  await expect(main).toContainText('本页 20 条');
  await main.getByText('下一页', { exact: true }).click();
  await expect(main).toContainText('第 2 页 · 本页 1 条');
  await expect(find('office-21')).toBeVisible();
  await main.getByText('上一页', { exact: true }).click();
  await expect(find('office-21')).toHaveCount(0);
  await main.getByLabel('名称或编码').fill('会议纪要');
  await main.getByText('查询', { exact: true }).click();
  await expect(main).toContainText('第 1 页 · 本页 1 条');
  const skill = find('会议纪要');
  await skill.getByText('检查停用').click();
  await action('重新检查影响').click();
  await expect(section).toContainText('有效版本 1');
  await confirm('停用');
  await skill.getByText('检查启用').click();
  await confirm('启用');
  await expect(skill).toContainText('已启用');
});

test('版本检查识别别名和草稿引用，取消后可安全退役并复核历史', async ({ consolePage: page }) => {
  const { find, section, action, confirm } = await resources(page, '资源与版本');
  const item = find('task-assistant');
  await item.getByText('版本管理').click();
  await action('检查退役 v1').click();
  await expect(section).toContainText('有引用阻止此操作');
  await expect(section).toContainText('Agent 别名');
  await expect(section).toContainText('Agent 草稿');
  await expect(action('提交退役')).toBeDisabled();
  await action('返回版本列表').click();
  await action('检查安全退役 v1').click();
  await confirm('安全退役');
  await item.getByText('版本管理').click();
  await expect(section).toContainText('已退役');
  await expect(action('检查安全退役 v1')).toHaveCount(0);
});

test('别名停用后解绑，IM 新建渠道排除已解绑的路由', async ({ consolePage: page }) => {
  const { main, find, pick, confirm } = await resources(page, '资源与版本');
  await pick('资源类型', 'Agent 别名');
  const target = find('main');
  await target.getByText('检查停用').click();
  await confirm('停用');
  await target.getByText('检查解绑').click();
  await confirm('解绑');
  await expect(target).toHaveCount(0);
  await openMenu(page, '/platform/im/channels');
  await main.getByText('新增渠道', { exact: true }).click();
  await main.getByRole('combobox', { name: 'Agent 路由' }).press('ArrowDown');
  const choices = page.locator('.ant-select-dropdown:visible');
  await expect(choices).toContainText('资料核对助手');
  await expect(choices).not.toContainText('待办助手');
});

async function pickCapabilityOption(page: Page, id: string, label: string, search = false) {
  const field = page
    .getByRole('dialog')
    .last()
    .locator('#' + id);
  await field.press('ArrowDown');
  if (search) await field.fill(label);
  const list = await selectMenu(page, field);
  await list.getByTitle(label, { exact: true }).click();
  await field.press('Escape');
}

const addCapabilityPermission = (page: Page) =>
  pickCapabilityOption(page, 'requiredPermissions', 'agent:definition:read', true);

test('新增能力、填写输入输出、从版本历史发布，切换范围后独立可见', async ({ consolePage: page }) => {
  const { main, section, field, find, select, publish, action } = await resources(page, '能力与模型');
  await expect(find('tenant.task.lookup')).toBeVisible();
  await expect(find('document.lookup')).toBeVisible();
  await main.getByText('暂存能力版本').click();
  await field('code').fill('review.lookup');
  await field('name').fill('查询清单');
  await field('executionTarget').press('ArrowDown');
  const options = page.locator('.ant-select-dropdown:visible .ant-select-item-option');
  await expect(options).toHaveText(['本地已注册处理器', 'Sandbox']);
  await options.first().click();
  await addCapabilityPermission(page);
  const schema = (label: string) => section.getByLabel('能力' + label, { exact: true });
  await action('新增参数').first().click();
  await schema('输入Schema键 2').fill('type');
  await schema('输入Schema值 2').fill('清单编号');
  await action('暂存版本').click();
  await expect(section).toContainText('配置 key 不能重复');
  await schema('输入Schema键 2').fill('description');
  await schema('输出Schema值 1').fill('string');
  await action('新增参数').nth(1).click();
  await action('删除能力输出Schema 2').click();
  await expect(schema('输出Schema键 2')).toHaveCount(0);
  await schema('输出Schema键 1').fill('$ref');
  await schema('输出Schema值 1').fill('https://example.invalid/schema');
  await action('暂存版本').click();
  await expect(section).toContainText('不允许外部引用');
  await expect(schema('输入Schema值 2')).toHaveValue('清单编号');
  await schema('输出Schema键 1').fill('type');
  await schema('输出Schema值 1').fill('string');
  await select('executionTarget', 'Sandbox');
  await action('暂存版本').click();
  await expect(section).toContainText('x-saasforge-sandbox');
  await select('executionTarget', '本地已注册处理器');
  await field('code').fill('unregistered.lookup');
  await action('暂存版本').click();
  await expect(section).toContainText('未注册本地处理器');
  await field('code').fill('review.lookup');
  await action('暂存版本').click();
  await expect(section).toContainText('尚未发布');
  await publish();
  await action('关闭').first().click();
  await expect(find('review.lookup')).toBeVisible();
  await main.getByRole('combobox', { name: '能力范围' }).press('ArrowDown');
  await page
    .locator('.ant-select-dropdown:visible .ant-select-item-option')
    .filter({ hasText: /APP|应用/ })
    .first()
    .click();
  await expect(find('document.lookup')).toBeVisible();
  await expect(find('review.lookup')).toHaveCount(0);
});

test('暂存后关闭抽屉，可从能力目录找回首版并发布，停用和启用同步更新可引用列表', async ({ consolePage: page }) => {
  const { main, section, field, find, select, action, pick, confirm } = await resources(page, '能力与模型');
  const tab = (name: string) => main.getByRole('tab', { name, exact: true }).click();
  const staged = find('review.lookup');
  await main.getByText('暂存能力版本').click();
  await field('code').fill('review.lookup');
  await field('name').fill('待发布清单');
  await select('executionTarget', '本地已注册处理器');
  await addCapabilityPermission(page);
  await action('暂存版本').click();
  await expect(section).toContainText('尚未发布');
  await action('关闭').first().click();
  await expect(section).toBeHidden();
  await pick('能力范围', 'APP');
  await expect(find('tenant.task.lookup')).toHaveCount(0);
  await pick('能力范围', 'TENANT');
  await expect(find('tenant.task.lookup')).toBeVisible();
  await expect(staged).toHaveCount(0);
  await tab('资源与版本');
  await pick('资源类型', '能力目录');
  await expect(staged).toHaveCount(1);
  await staged.getByText('版本历史', { exact: true }).click();
  await expect(section).toContainText('能力类型');
  await expect(section).toContainText('TOOL');
  await expect(section).not.toContainText('操作人：1001');
  await action('发布版本').click();
  await section.locator('textarea').fill('核对原暂存版本');
  await action('确认发布版本').click();
  await expect(section.locator('button[aria-current="true"]')).toContainText('已启用');
  await expect(section.locator('button[aria-current="true"]')).not.toContainText('当前生效');
  await expect(action('发布版本')).toBeDisabled();
  await action('关闭').first().click();
  await tab('能力与模型');
  await expect(staged).toHaveCount(1);
  for (const verb of ['停用', '启用']) {
    await tab('资源与版本');
    await pick('资源类型', '能力目录');
    await staged.getByText('检查' + verb).click();
    await confirm(verb);
    await expect(staged).toContainText('已' + verb);
    await tab('能力与模型');
    await expect(find('tenant.task.lookup')).toBeVisible();
    await expect(staged).toHaveCount(verb === '启用' ? 1 : 0);
  }
});

test('Sandbox 能力按范围解析资源，暂存后停用规格会阻止发布，恢复后可重试同一版本', async () => {
  const catalog = adminCatalog('21');
  const credentials = createCredentialsDemo(
    () => {
      throw new Error('不应发起异步任务');
    },
    createCredentialCatalog([catalog.app.appId]).forApp(catalog.app.appId)
  );
  const sandbox = createSandboxConfig(credentials, catalog.app.appId, createSandboxCatalog(), catalog.canPublish);
  await sandbox.ready;
  const { handle } = createAgentCapabilities(catalog, credentials, sandbox);
  const request = (method: string, path: string, body: Fields) => ({
    path,
    method,
    params: new URLSearchParams({ metadataScope: 'TENANT' }),
    headers: new Headers(),
    body,
    signal: new AbortController().signal
  });
  const ref = (code: string) => ({ code, scope: 'APP', version: 1 });
  const config = {
    template: ref('base'),
    profile: ref('standard'),
    providerRoute: ref('local'),
    waitTimeoutMillis: 5000,
    process: {
      executable: 'demo',
      args: [],
      limits: { cpuCount: 1, memoryBytes: 1048576, outputBytes: 1024, wallClockTimeoutMillis: 3000 }
    }
  };
  const code = 'review.sandbox';
  const stage = (overrides: Fields = {}) =>
    handle(
      request('POST', '/agent-capabilities/versions/stage', {
        code,
        name: '模拟工具',
        version: 1,
        metadataScope: 'TENANT',
        specification: {
          executionTarget: 'SANDBOX',
          requiredPermissions: ['agent:definition:read'],
          audiences: ['agent-runtime'],
          allowedPrincipalTypes: ['SYS_USER'],
          allowedAuthenticationMethods: ['BEARER'],
          maxInputBytes: '1048576',
          maxOutputBytes: '1048576',
          inputSchema: { 'x-saasforge-sandbox': config },
          outputSchema: {},
          timeoutMillis: '5000',
          ...overrides
        }
      })
    );
  expect(() => stage({ requiredPermissions: [] })).toThrow('所需权限');
  expect(() => stage({ allowedPrincipalTypes: [] })).toThrow('允许主体');
  expect(() => stage({ allowedAuthenticationMethods: [] })).toThrow('允许认证方式');
  expect(() => stage({ audiences: ['  '] })).toThrow('受众');
  expect(() => stage({ maxInputBytes: '9223372036854775808' })).toThrow('正整数');
  config.template.scope = 'GLOBAL';
  expect(stage).toThrow('所选配置不可用');
  config.template.scope = 'APP';
  config.waitTimeoutMillis = 6000;
  expect(stage).toThrow('等待时间不能超过能力超时');
  config.waitTimeoutMillis = 5000;
  expect(catalog.capabilities.some((c) => c.capabilityCode === code)).toBe(false);
  await stage();
  const row = catalog.capabilities.find((c) => c.capabilityCode === code)!;
  const publish = () =>
    handle(
      request(
        'POST',
        '/metadata-changes/AGENT_CAPABILITY/' + code + '/revisions/' + row.capabilityVersionId + '/publication',
        {
          action: 'PUBLISH',
          expectedContentRevision: row.capabilityVersionId + ':' + row.contentHash,
          reason: '资源核验'
        }
      )
    );
  const updateProfile = (enabled: boolean, expectedVersionNo: string) =>
    sandbox.handle(
      request('PUT', '/sandbox/config/profiles/standard/versions/1', {
        enabled,
        expectedVersionNo,
        metadataScope: 'APP',
        ttlSeconds: '3600',
        networkAllowed: false,
        backgroundProcessAllowed: true
      })
    );
  await updateProfile(false, '1');
  expect(publish).toThrow('所选配置不可用');
  expect(row).toMatchObject({ status: 'STAGED', versionNo: '0' });
  await updateProfile(true, '2');
  publish();
  expect(row).toMatchObject({ status: 'ACTIVE', versionNo: '1' });
  await expect(stage()).rejects.toThrow('版本号已存在');
});

test('新建 Skill、发布、停用，废弃另一项待发布版本并删除空目录', async ({ consolePage: page }) => {
  const { main, section, find, field, action } = await resources(page);
  await main.getByText('创建 Skill', { exact: true }).click();
  await field('code').fill('check-skill');
  await field('name').fill('记录核对');
  await action('下一步').click();
  await field('body').fill('检查数据的格式，列出缺失的字段。');
  await action('添加 Skill').click();
  await choose(page, section.getByRole('combobox', { name: 'Skill 1', exact: true }), 'office-8', 'office-8');
  await action('完成').click();
  await expect(section.getByRole('combobox', { name: 'Skill 版本 1', exact: true })).toBeFocused();
  await expect(section).toContainText('请选择 Skill 版本');
  await action('移除 Skill 1').click();
  await expect(section).not.toContainText('请选择 Skill 版本');
  await expect(field('body')).toHaveValue('检查数据的格式，列出缺失的字段。');
  await action('完成').click();
  await expect(section).toBeHidden();
  const view = (name: string) => find(name).getByText('版本与正文').click();
  const change = async (verb: string) => {
    await expect(action('继续' + verb)).toBeDisabled();
    await section.getByLabel('操作原因', { exact: true }).fill('本地版本测试');
    await action('继续' + verb).click();
    await action('确认' + verb).click();
  };
  await view('check-skill');
  await expect(section).toContainText('检查数据的格式');
  await action('发布所选版本').click();
  await expect(section).toContainText('r1 · 已发布');
  await action('停用所选版本').click();
  await action('取消操作').click();
  await action('停用所选版本').click();
  await change('停用');
  await expect(section).toContainText('已退役');
  await action('关闭').first().click();
  await view('office-20');
  await action('废弃所选版本').click();
  await change('废弃');
  await expect(section).toContainText('已废弃');
  await action('关闭').first().click();
  await view('office-21');
  await action('删除空目录').click();
  await change('删除');
  await expect(find('office-21')).toHaveCount(0);
});

test('MCP 连接、认证和出站规则、模拟工具发现、暂存和单独发布', async ({ consolePage: page }) => {
  const { main, section, find, field, select, action, publish } = await resources(page);
  await main.getByText('新建 MCP').click();
  await field('code').fill('local-tools');
  await field('name').fill('演示工具');
  await field('endpointUri').fill('https://tools.example.invalid/mcp');
  await action('下一步').click();
  await action('新增认证 Header').click();
  await section.getByLabel('认证 Header 1').fill('X-Api-Key');
  await choose(page, section.getByRole('combobox', { name: '通用凭据 1' }), '演示 API_KEY · API_KEY');
  await action('新增出站规则').click();
  await section.getByLabel('Egress Policy键 1').fill('allowHosts');
  await section.getByLabel('Egress Policy值 1').fill('tools.example.invalid');
  await action('完成').click();
  const item = find('local-tools');
  await item.getByText('编辑').click();
  await field('name').fill('本地复核工具');
  await action('下一步').click();
  await expect(section).toContainText('x-api-key');
  await action('完成').click();
  await expect(item).toContainText('本地复核工具');
  await item.getByText('发现与暂存').click();
  await action('执行发现').click();
  await expect(section).toContainText('发现结果与当前连接配置一致');
  await select('toolName', 'lookup_document');
  await field('capabilityCode').fill('review.document');
  await field('capabilityName').fill('审核资料');
  await field('capabilityVersion').fill('1');
  await field('requiredPermissions').fill('agent:definition:read');
  await field('requiredPermissions').press('Enter');
  await field('requiredPermissions').press('Escape');
  await select('riskLevel', '只读');
  await select('minimumApprovalMode', '无需审批');
  await select('idempotencyMode', 'IDEMPOTENT');
  await select('dataClassification', '内部');
  await field('timeoutMillis').fill('10000');
  await field('maxInputBytes').fill('65536');
  await field('maxOutputBytes').fill('65536');
  await action('暂存所选工具').click();
  await expect(section).toContainText('已暂存 review.document v1');
  await publish();
  await expect(section).toContainText('已发布 review.document v1');
  await action('关闭').first().click();
  await main.getByRole('tab', { name: '能力与模型' }).click();
  await expect(find('review.document')).toContainText('MCP');
});

test('MCP 替换认证凭据时可取消、改选和移除，凭据抽屉保留每次的解绑记录', async ({ consolePage: page }) => {
  const { section, find, field, action } = await resources(page);
  const item = find('review-tools');
  const edit = async () => {
    await item.getByText('编辑').click();
    await expect(field('endpointUri')).toHaveValue('https://review.example.invalid/mcp');
    await action('下一步').click();
    await section.getByRole('checkbox', { name: /替换认证凭据/ }).check();
  };
  const credential = section.getByRole('combobox', { name: '通用凭据 1' });
  const finish = async () => {
    await action('完成').click();
    await expect(section).toBeHidden();
  };
  await edit();
  await action('新增认证 Header').click();
  await section.getByLabel('认证 Header 1').fill('X-Review');
  await choose(page, credential, '消息回调 · API_KEY');
  await finish();
  await edit();
  await expect(section).toContainText('消息回调');
  await action('移除认证 Header').click();
  await action('关闭').first().click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(section).toBeHidden();
  await edit();
  await expect(section).toContainText('消息回调');
  await choose(page, credential, '备用连接 · API_KEY');
  await finish();
  await edit();
  await expect(section).toContainText('备用连接');
  await action('移除认证 Header').click();
  await finish();
  await edit();
  await expect(credential).toHaveCount(0);
  await action('关闭').first().click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(section).toBeHidden();
  await openMenu(page, '/platform/credentials');
  for (const name of ['消息回调', '备用连接']) {
    await page.locator('main').getByText(name, { exact: true }).click();
    await section.getByRole('tab', { name: '资源绑定' }).click();
    const history = section.locator('tr[data-row-key]:visible').filter({ hasText: 'AGENT_MCP_CONNECTION' });
    await expect(history).toHaveCount(1);
    await expect(history).toContainText('https://review.example.invalid:443');
    await expect(history).toContainText('已解绑');
    await page.keyboard.press('Escape');
    await expect(section).toBeHidden();
  }
});

test('MCP 认证 Header 与出站规则校验，主机不匹配发现失败，改正后重新发现', async ({ consolePage: page }) => {
  const { main, section, find, field, action } = await resources(page);
  await main.getByText('新建 MCP').click();
  await field('code').fill('egress-demo');
  await field('name').fill('资料服务');
  await field('endpointUri').fill('https://review.example.invalid/mcp');
  await action('下一步').click();
  await action('新增认证 Header').click();
  const header = section.getByLabel('认证 Header 1');
  await header.fill('Host');
  await choose(page, section.getByRole('combobox', { name: '通用凭据 1' }), '演示 API_KEY · API_KEY');
  await action('完成').click();
  await expect(section.locator('.ant-alert-error')).toBeVisible();
  await expect(header).toHaveValue('Host');
  await header.fill('X-Review');
  await action('新增出站规则').click();
  const key = section.getByLabel('Egress Policy键 1');
  const value = section.getByLabel('Egress Policy值 1');
  await key.fill('allowedHosts');
  await value.fill('docs.example.invalid');
  await action('完成').click();
  await expect(section.locator('.ant-alert-error')).toBeVisible();
  await expect(value).toHaveValue('docs.example.invalid');
  await key.fill('allowHosts');
  await action('完成').click();
  await expect(section).toBeHidden();
  const item = find('egress-demo');
  await item.getByText('发现与暂存').click();
  await action('执行发现').click();
  await expect(section).toContainText('发现状态：FAILED');
  await expect(section).not.toContainText('lookup_document');
  await action('关闭').first().click();
  await item.getByText('编辑').click();
  await action('下一步').click();
  await section.getByRole('checkbox', { name: '替换出站规则' }).check();
  await value.fill('review.example.invalid');
  await action('完成').click();
  await expect(section).toBeHidden();
  await item.getByText('发现与暂存').click();
  await expect(section).toContainText('发现结果已失效');
  await action('执行发现').click();
  await expect(section).toContainText('发现状态：SUCCEEDED');
  await expect(section).toContainText('lookup_document');
});

test('MCP 发现后轮换已绑定材料，原发现失效，重新发现才可暂存', async ({ consolePage: page }) => {
  const { section, find, action } = await resources(page);
  const item = find('review-tools');
  await bindMcpCredential(page, item);
  await item.getByText('发现与暂存').click();
  await action('执行发现').click();
  await expect(section).toContainText('发现结果与当前连接配置一致');
  await action('关闭').first().click();
  await rotateMcpCredential(page);
  await resources(page);
  await item.getByText('发现与暂存').click();
  await expect(section).toContainText('发现结果已失效');
  await action('执行发现').click();
  await expect(section).toContainText('发现结果与当前连接配置一致');
});

test('工作室已绑定技能时检查引用，普通停用受阻，安全退役可取消和重新检查，退役后校验草稿', async ({
  consolePage: page
}) => {
  await openMenu(page, '/platform/agents');
  const main = page.locator('main');
  test.slow();
  const assistant = main.locator('tr[data-row-key]').filter({ hasText: 'task-assistant' });
  const studio = () => assistant.getByText('打开工作室').click();
  await studio();
  await main.getByLabel('人设与回复逻辑', { exact: true }).fill('请核对资料后整理今天的待办');
  await main.getByText('技能', { exact: true }).first().click();
  const keyword = main.getByLabel('搜索技能');
  await keyword.fill('发票核验');
  await keyword.press('Enter');
  await expect(main.getByRole('checkbox')).toHaveCount(1);
  await main.getByRole('checkbox', { name: /发票核验/ }).check();
  const unbind = main.getByRole('button', { name: '移除 office-8 v1' });
  await expect(main.getByRole('checkbox', { name: /发票核验/ })).toBeChecked();
  await keyword.fill('没有匹配的技能');
  await keyword.press('Enter');
  await expect(unbind).toBeVisible();
  await expect(main).toContainText('已保存');
  await main.getByText('校验', { exact: true }).first().click();
  await expect(page.getByText('草稿校验通过')).toBeVisible();
  const drawer = page.getByRole('dialog').last();
  const act = (name: string) => drawer.getByRole('button', { name, exact: true });
  const publishAndLeave = async () => {
    await main.getByRole('button', { name: '发布', exact: true }).click();
    await act('确认发布').click();
    await expect(drawer).toBeHidden();
    await main.getByRole('button', { name: '返回 Agent 管理' }).click();
  };
  await publishAndLeave();
  await main.getByRole('tab', { name: 'Skill 与 MCP' }).click();
  const skill = main.locator('tr[data-row-key]').filter({ hasText: '发票核验' });
  await skill.getByText('版本与正文').click();
  await act('版本历史').click();
  await act('退役版本').click();
  await drawer.getByLabel('操作原因').fill('检查引用保护');
  await act('确认退役版本').click();
  await expect(drawer).toContainText('仍有引用，请先处理');
  await expect(drawer.getByLabel('操作原因')).toHaveValue('检查引用保护');
  await act('取消').click();
  await act('放弃').click();
  await expect(drawer.getByRole('button', { name: '查看版本 1' })).toContainText('已启用');
  await act('关闭').last().click();
  await expect(act('版本历史')).toBeFocused();
  await act('停用所选版本').click();
  await expect(drawer).toContainText('暂时无法停用');
  await expect(drawer).toContainText('草稿');
  await expect(drawer).toContainText('Agent 版本');
  await expect(drawer).toContainText('别名 · 租户 · main');
  await act('重新检查').click();
  await expect(drawer).toContainText('暂时无法停用');
  await expect(act('继续停用')).toBeDisabled();
  await act('取消操作').click();
  await act('安全退役').click();
  await expect(drawer).toContainText('可见关联 3 项，阻断普通停用 2 项，在途 0 项');
  const reason = drawer.getByLabel('操作原因', { exact: true });
  await reason.fill('   ');
  await expect(act('继续安全退役')).toBeDisabled();
  await reason.fill('模拟资源不可用，复核所有引用');
  await act('继续安全退役').click();
  await act('取消').click();
  await expect(reason).toHaveValue('模拟资源不可用，复核所有引用');
  await act('继续安全退役').click();
  await act('确认安全退役').click();
  await expect(drawer).toContainText('已退役');
  await expect(act('安全退役')).toHaveCount(0);
  await act('关闭').first().click();
  await expect(drawer).toBeHidden();
  const submit = async (message: string) => {
    await main.getByRole('tab', { name: '运行调试' }).click();
    await main.getByText('发起 Agent Run').click();
    await choose(page, drawer.getByRole('combobox', { name: 'Agent Definition' }), '待办助手 (task-assistant)');
    await expect(drawer).toContainText('main');
    await drawer.getByLabel('用户消息').fill(message);
    await act('提交运行').click();
    await expect(act('取消运行')).toBeVisible();
  };
  await submit('核对一份退役后的单据');
  await expect(drawer).toContainText('AGENT_NATIVE_EXECUTION_FAILED');
  await expect(drawer).not.toContainText('已整理待办');
  const openTrace = drawer.getByRole('button', { name: /^查看运行轨迹 / });
  await openTrace.click();
  const trace = page.getByRole('dialog', { name: 'Agent Run 详情' });
  await expect(trace).toContainText('AGENT_NATIVE_EXECUTION_FAILED');
  await page.keyboard.press('Escape');
  await expect(trace).toBeHidden();
  await expect(openTrace).toBeFocused();
  await act('关闭').first().click();
  await expect(drawer).toBeHidden();
  await openMenu(page, '/platform/async-jobs');
  const job = main.locator('tr[data-row-key]').filter({ hasText: 'agent_run' });
  await expect(job).toContainText('失败');
  await job.getByRole('button', { name: '查看' }).click();
  await expect(drawer).toContainText('"runStatus": "FAILED"');
  await expect(drawer).toContainText('AGENT_NATIVE_EXECUTION_FAILED');
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await openMenu(page, '/platform/agents');
  await main.getByRole('tab', { name: '定义与发布' }).click();
  await studio();
  await main.getByText('校验', { exact: true }).first().click();
  await expect(main).toContainText('已绑定 Skill 不可用，请移除后重试');
  await main.getByText('技能 1', { exact: true }).click();
  await expect(main).toContainText('该版本不可用或内容已变化');
  await unbind.click();
  await expect(unbind).toBeHidden();
  await expect(main).toContainText('已保存');
  await main.getByText('校验', { exact: true }).first().click();
  await expect(page.getByText('草稿校验通过')).toBeVisible();
  await publishAndLeave();
  await submit('改用不依赖该技能的新版本');
  await expect(drawer).toContainText('已整理待办');
  await expect(drawer).not.toContainText('AGENT_NATIVE_EXECUTION_FAILED');
});

test('工作室目录按编号分页，检索排除不可用版本，已绑定版本保留状态和作用域', () => {
  const catalog = adminCatalog('101');
  for (let index = 0; index < 103; index++) {
    const definitionId = String(2000 + index);
    catalog.owned(index === 0 ? 'APP' : 'TENANT').skills.unshift({
      definition: {
        definitionId,
        skillCode: 'demo-' + index,
        skillName: '演示技能 ' + index,
        metadataScope: index === 0 ? 'APP' : 'TENANT',
        status: 'ACTIVE'
      },
      releases: [{ releaseId: String(5000 + index), releaseNo: 1, status: index === 1 ? 'RETIRED' : 'ACTIVE' }],
      contents: new Map()
    });
  }
  const read = (query: string, scope = 'TENANT') => catalog.studioResources(scope, new URLSearchParams(query));
  const first = read('skillReleaseIds=5001');
  expect(first.skills).toHaveLength(100);
  expect(first.skills[0].definitionId).toBe('2000');
  expect(first.nextSkillDefinitionId).toBe('2100');
  expect(first.boundSkills).toMatchObject([{ releaseId: '5001', available: false }]);
  const next = read('afterSkillDefinitionId=2100');
  expect(next.skills.map((item) => item.definitionId)).toEqual(['2101', '2102']);
  expect(next.nextSkillDefinitionId).toBeNull();
  expect(next.capabilities).toEqual([]);
  expect(read('skillKeyword=demo-101').skills).toMatchObject([{ definitionId: '2101' }]);
  expect(read('skillKeyword=demo-1').skills.some((item) => item.releaseId === '5001')).toBe(false);
  const app = read('skillReleaseIds=5001&skillReleaseIds=5000', 'APP');
  expect(app.skills).toMatchObject([{ definitionId: '2000' }]);
  expect(app.boundSkills).toMatchObject([{ releaseId: '5000', available: true }]);
  expect(read('afterCapabilityVersionId=9101').capabilities).toMatchObject([
    { capabilityVersionId: '9102', capabilityCode: 'tenant.task.lookup' },
    { capabilityVersionId: '9103', capabilityCode: 'platform.todo.list-own-open' }
  ]);
  expect(read('afterCapabilityVersionId=9101', 'APP').capabilities).toMatchObject([
    { capabilityVersionId: '9103', capabilityCode: 'platform.todo.list-own-open' }
  ]);
  expect(read('afterCapabilityVersionId=9103').capabilities).toEqual([]);
  expect(read('afterCapabilityVersionId=9101').skills).toEqual([]);
});

test('技能仅有草稿引用时可停用，重新检查及取消操作均保留版本状态', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/agents');
  const main = page.locator('main');
  await main.locator('tr[data-row-key]').filter({ hasText: 'task-assistant' }).getByText('打开工作室').click();
  await main.getByText('技能', { exact: true }).first().click();
  await main.getByRole('checkbox', { name: /周报整理/ }).check();
  await expect(main).toContainText('已保存');
  await main.getByRole('button', { name: '返回 Agent 管理' }).click();
  await main.getByRole('tab', { name: 'Skill 与 MCP' }).click();
  await main.locator('tr[data-row-key]').filter({ hasText: '周报整理' }).getByText('版本与正文').click();
  const drawer = page.getByRole('dialog').last();
  const act = (name: string) => drawer.getByRole('button', { name, exact: true });
  await act('停用所选版本').click();
  await expect(drawer).toContainText('可见关联 1 项，阻断普通停用 0 项，在途 0 项');
  await expect(drawer).toContainText('草稿 · 租户 · task-assistant');
  await act('重新检查').click();
  await drawer.getByLabel('操作原因', { exact: true }).fill('草稿尚未发布');
  await expect(act('继续停用')).toBeEnabled();
  await act('取消操作').click();
  await expect(drawer).toContainText('r1 · 已发布');
  await act('停用所选版本').click();
  const reason = drawer.getByLabel('操作原因', { exact: true });
  await expect(reason).toHaveValue('');
  await reason.fill('草稿将更换技能');
  await act('继续停用').click();
  await act('确认停用').click();
  await expect(drawer).toContainText('r1 · 已退役');
});

test('间接技能引用只计最短路径，退役旧版本后不能用同名新版本代替运行', () => {
  const catalog = adminCatalog('101');
  const skill = (id: string, dependencies: string[]) => ({
    releaseId: id,
    status: 'ACTIVE',
    contentHash: 'hash-' + id,
    skillDependencies: dependencies.map((skillReleaseId) => ({ skillReleaseId }))
  });
  const original = skill('301', []);
  const wrap = (code: string, ...releases: ReturnType<typeof skill>[]) => ({
    definition: { metadataScope: 'TENANT', status: 'ACTIVE', skillCode: code },
    releases,
    contents: new Map()
  });
  catalog
    .owned('TENANT')
    .skills.push(
      wrap('summary', skill('303', ['302', '301'])),
      wrap('check', skill('302', ['301'])),
      wrap('source', skill('304', []), original)
    );
  const agent = catalog.get('2');
  const bindings = [{ skillReleaseId: '303', contentHash: 'hash-303' }];
  agent.releases[0].skillBindings = bindings;
  agent.draft.content = { skillBindings: bindings };
  const depths = dependencyDepths(catalog, ['301']);
  expect(depths.skills.get('302')).toBe(1);
  expect(depths.skills.get('303')).toBe(1);
  expect(depths.agents.get(agent.releases[0].releaseId)).toBe(2);
  expect(depths.drafts.get(agent.draft.draftId)).toBe(2);
  expect(skillBindingsAvailable(catalog, 'APP', bindings)).toBe(false);
  expect(skillBindingsAvailable(catalog, 'TENANT', bindings)).toBe(true);
  expect(skillBindingsAvailable(catalog, 'TENANT', [{ skillReleaseId: '303', contentHash: 'changed' }])).toBe(false);
  original.status = 'RETIRED';
  expect(skillBindingsAvailable(catalog, 'TENANT', bindings)).toBe(false);
  expect(skillBindingsAvailable(catalog, 'TENANT', [{ skillReleaseId: '304' }])).toBe(true);
});

async function taskStudio(page: Page) {
  await openMenu(page, '/platform/agents');
  const main = page.locator('main');
  const open = () =>
    main.locator('tr[data-row-key]').filter({ hasText: 'task-assistant' }).getByText('打开工作室').click();
  const close = () => main.getByRole('button', { name: '返回 Agent 管理' }).click();
  const input = (name: string) => main.getByLabel(name, { exact: true });
  await open();
  return { main, open, close, input };
}

test('工作室模型上限保留长整数字符，非法输入不自动保存且阻止发布和预览', async ({ consolePage: page }) => {
  const { main, open, close, input } = await taskStudio(page);
  const budget = input('最大输出 Token');
  const publish = main.getByRole('button', { name: '发布', exact: true });
  const send = main.getByRole('button', { name: '发送消息', exact: true });
  const exact = '9007199254740993';
  await expect(budget).toHaveValue('4000');
  await budget.fill('000' + exact);
  await budget.press('Tab');
  await expect(budget).toHaveValue(exact);
  await expect(main).toContainText('已保存');
  await close();
  await open();
  await expect(budget).toHaveValue(exact);
  for (const bad of ['', '0', '2.5', '1e3', '9223372036854775808']) {
    await budget.fill(bad);
    await budget.press('Tab');
    await expect(budget).toHaveValue(bad);
    await expect(budget).toHaveAttribute('aria-invalid', 'true');
    await expect(main).toContainText('9223372036854775807');
    await expect(publish).toBeDisabled();
    await expect(send).toBeDisabled();
  }
  await budget.fill('2048');
  await expect(publish).toBeEnabled();
  await expect(main).toContainText('已保存');
  await close();
  await open();
  await expect(budget).toHaveValue('2048');
  await expect(main).not.toContainText('9223372036854775807');
});

test('工作室开场白与预设问题按 UTF-8 校验，改正后保存，重新进入显示整理后的问题', async ({ consolePage: page }) => {
  const { main, open, close, input } = await taskStudio(page);
  const start = input('开场白');
  const questions = input('预设问题');
  const publish = main.getByRole('button', { name: '发布', exact: true });
  await start.fill('文'.repeat(1365) + 'ab');
  await questions.fill(Array.from({ length: 9 }, (_, i) => '预设问题' + (i + 1)).join('\n'));
  await expect(main).toContainText('4097 字节');
  await expect(main).toContainText('最多 8 条');
  await expect(start).toHaveAttribute('aria-invalid', 'true');
  await start.fill('欢迎使用演示工作室');
  await questions.fill('核对清单\n' + '文'.repeat(167));
  await expect(main).toContainText('第 2 条问题超过 500 字节');
  await expect(publish).toBeDisabled();
  await questions.fill('  核对清单  \n\n整理待办 ');
  await expect(publish).toBeEnabled();
  await expect(main).toContainText('已保存');
  await close();
  await open();
  await expect(start).toHaveValue('欢迎使用演示工作室');
  await expect(questions).toHaveValue('核对清单\n整理待办');
});

test('工作室策略中的三个次数分别校验，切换页签仍拦截未修正的错误，长耗时重新打开不丢位', async ({
  consolePage: page
}) => {
  const { main, input, open, close } = await taskStudio(page);
  const policy = main.getByRole('tab', { name: '策略', exact: true });
  const publish = main.getByRole('button', { name: '发布', exact: true });
  const send = main.getByRole('button', { name: '发送消息', exact: true });
  const time = input('最长运行（毫秒）');
  await policy.click();
  const cases = [
    ['模型轮次', '0', '8'],
    ['工具调用', '2.5', '9'],
    ['写操作', '2147483648', '2']
  ] as const;
  for (const [name, invalid] of cases) {
    await input(name).fill(invalid);
    await input(name).press('Tab');
    await expect(input(name)).toHaveValue(invalid);
    await expect(input(name)).toHaveAttribute('aria-invalid', 'true');
  }
  await time.fill('9223372036854775808');
  await expect(time).toHaveAttribute('aria-invalid', 'true');
  await main.getByRole('tab', { name: '模型', exact: true }).click();
  await expect(publish).toBeDisabled();
  await expect(send).toBeDisabled();
  await policy.click();
  for (const [name, , valid] of cases) await input(name).fill(valid);
  await expect(publish).toBeDisabled();
  await time.fill('9007199254740993');
  await expect(publish).toBeEnabled();
  await expect(main).toContainText('已保存');
  await close();
  await open();
  await policy.click();
  await expect(time).toHaveValue('9007199254740993');
  for (const [name, , valid] of cases) await expect(input(name)).toHaveValue(valid);
});

test('暂存能力必须明确权限、主体、认证和受众，修正执行上限后保留治理选择', async ({ consolePage: page }) => {
  const { main, section, field, action, select } = await resources(page, '能力与模型');
  await main.getByText('暂存能力版本').click();
  await field('code').fill('review.lookup');
  await field('name').fill('资料核对治理');
  await select('executionTarget', '本地已注册处理器');
  await action('暂存版本').click();
  await expect(section).toContainText('请至少选择一项所需权限');
  await expect(field('requiredPermissions')).toBeFocused();
  await addCapabilityPermission(page);
  await select('dataClassification', '机密');
  for (const id of ['allowedPrincipalTypes', 'allowedAuthenticationMethods', 'audiences']) {
    await field(id).press('Backspace');
    await field(id).press('Tab');
  }
  await action('暂存版本').click();
  await expect(field('allowedPrincipalTypes')).toBeFocused();
  await expect(field('allowedAuthenticationMethods')).toHaveAttribute('aria-invalid', 'true');
  await expect(field('audiences')).toHaveAttribute('aria-invalid', 'true');
  await pickCapabilityOption(page, 'allowedPrincipalTypes', 'CUSTOMER');
  await pickCapabilityOption(page, 'allowedAuthenticationMethods', 'API_KEY');
  await pickCapabilityOption(page, 'audiences', 'review-team', true);
  await expect(section).toContainText('review-team');
  await field('version').fill('2147483648');
  for (const key of ['timeoutMillis', 'maxInputBytes', 'maxOutputBytes']) await field(key).fill('9223372036854775808');
  await action('暂存版本').click();
  await expect(field('version')).toBeFocused();
  await expect(section.getByText('请输入 1 到 9223372036854775807 之间的整数')).toHaveCount(3);
  await field('version').fill('2');
  for (const key of ['timeoutMillis', 'maxInputBytes', 'maxOutputBytes']) await field(key).fill('0009007199254740993');
  for (const label of ['机密', 'CUSTOMER', 'API_KEY', 'review-team', 'agent:definition:read'])
    await expect(section).toContainText(label);
  await action('暂存版本').click();
  await expect(section).toContainText('已暂存 review.lookup v2，尚未发布');
});

function adminCatalog(tenantId: string) {
  return createAgentCatalog({
    app: createAgentApplication('10'),
    tenantId,
    canPublish: () => true,
    isPlatformAdmin: () => true
  });
}

test('同名 Agent 应用策略及历史按 App 隔离，非平台管理员不能查看或覆盖应用策略', async () => {
  const appA = createAgentApplication('10');
  const appB = createAgentApplication('20');
  const open = (app: typeof appA, admin: boolean) => {
    const policies = createAgentPolicies(
      createAgentCatalog({ app, tenantId: '101', isPlatformAdmin: () => admin, canPublish: () => admin })
    );
    return (path: string, body?: Fields) =>
      policies.handle({
        path,
        method: body ? 'PUT' : 'GET',
        body: body ?? {},
        headers: new Headers(),
        params: new URLSearchParams(),
        signal: new AbortController().signal
      });
  };
  const a = open(appA, true);
  const b = open(appB, true);
  const restricted = open(appA, false);
  const appPolicy = '/agent-policies/APP';
  const history = '/metadata-changes/AGENT_POLICY/APP%3Adefault/revisions';
  const first = a(appPolicy) as Fields;
  const change = { ...(first.content as Fields), expectedVersion: '1', maxToolCalls: '16' };
  expect(restricted('/agent-policies')).toMatchObject({ items: [] });
  for (const path of [history, appPolicy]) expect(() => restricted(path)).toThrow('应用策略需要平台管理员权限');
  expect(() => restricted(appPolicy, change)).toThrow('应用策略需要平台管理员权限');
  a(appPolicy, change);
  expect(() => a(appPolicy, change)).toThrow();
  expect(a(appPolicy)).toMatchObject({ content: { maxToolCalls: '16' } });
  expect(b(appPolicy)).toMatchObject({ content: { maxToolCalls: '24' } });
  expect(await a(history)).toMatchObject({
    items: [
      { identity: { appId: '10' }, lifecycle: 'ACTIVE' },
      { identity: { appId: '10' }, lifecycle: 'RETIRED' }
    ]
  });
  expect(await b(history)).toMatchObject({ items: [{ identity: { appId: '20' }, lifecycle: 'ACTIVE' }] });
});

test('Skill 历史只显示摘要，发布和退役后同步正文抽屉，取消不带走操作原因', async ({ consolePage: page }) => {
  const { find, section, action } = await resources(page);
  await find('office-20').getByText('版本与正文').click();
  await expect(section).toContainText('根据已提供的资料完成附件检查');
  const details = page.getByRole('dialog').first();
  const history = details.getByRole('button', { name: '版本历史' });
  const revision = section.getByRole('button', { name: '查看版本 1' });
  const publish = action('发布版本');
  await history.click();
  await expect(revision).toContainText('待准入');
  await expect(section).toContainText('正文内容指纹');
  await section.getByText('查看原始 JSON').click();
  const raw = section.locator('details pre');
  await expect(raw).not.toContainText('附件检查');
  const fields = JSON.parse(await raw.innerText());
  expect(Object.keys(fields).sort()).toEqual([
    'applicabilityDigest',
    'bodyBytes',
    'bodyDigest',
    'capabilityDependencies',
    'resourceRefsDigest',
    'skillDependencies'
  ]);
  expect(fields.bodyDigest).toMatch(/^[a-f0-9]{64}$/);
  await publish.click();
  await expect(action('确认发布版本')).toBeDisabled();
  await section.getByLabel('操作原因').fill('通过技能核对');
  await action('确认发布版本').click();
  await expect(revision).toContainText('已启用');
  await expect(revision).not.toContainText('当前生效');
  await expect(details).toContainText('r1 · 已发布');
  await action('退役版本').click();
  await expect(section).toContainText(/租户范围 · 技能版本 · \d+ · 版本 1/);
  await section.getByLabel('操作原因').fill('取消测试');
  await action('取消').click();
  await expect(section).toContainText('尚未执行“退役版本”。');
  await action('放弃').click();
  await expect(revision).toContainText('已启用');
  await action('退役版本').click();
  await expect(section.getByLabel('操作原因')).toHaveValue('');
  await section.getByLabel('操作原因').fill('归档旧技能');
  await action('确认退役版本').click();
  await expect(revision).toContainText('已退役');
  await expect(publish).toBeDisabled();
  await action('关闭').last().click();
  await expect(history).toBeFocused();
  await expect(details).toContainText('已退役');
  await expect(action('停用所选版本')).toBeDisabled();
  await expect(action('发布所选版本')).toBeDisabled();
  await action('关闭').first().click();
  await expect(section).toBeHidden();
});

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
