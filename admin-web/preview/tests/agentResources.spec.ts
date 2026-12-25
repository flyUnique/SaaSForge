import { expect, type Page } from '@playwright/test';
import { test, openMenu, choose } from './console';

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
    await action('发布').click();
    await expect(action('确认发布')).toBeDisabled();
    await section.locator('textarea').fill('已完成能力核验');
    await action('确认发布').click();
    await expect(section).toContainText('当前生效');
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

test('新增能力、填写输入输出、从版本历史发布，切换范围后独立可见', async ({ consolePage: page }) => {
  const { main, section, field, find, select, publish, action } = await resources(page, '能力与模型');
  await main.getByText('暂存能力版本').click();
  await field('code').fill('review.lookup');
  await field('name').fill('查询清单');
  await select('executionTarget', '本地已注册处理器');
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

test('新建 Skill、发布、停用，废弃另一项待发布版本并删除空目录', async ({ consolePage: page }) => {
  const { main, section, find, field, action } = await resources(page);
  await main.getByText('创建 Skill', { exact: true }).click();
  await field('code').fill('check-skill');
  await field('name').fill('记录核对');
  await action('下一步').click();
  await field('body').fill('检查数据的格式，列出缺失的字段。');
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
  const { main, section, find, action } = await resources(page);
  const item = find('review-tools');
  await item.getByText('编辑').click();
  await action('下一步').click();
  await section.getByRole('checkbox', { name: /替换认证凭据/ }).check();
  await action('新增认证 Header').click();
  await section.getByLabel('认证 Header 1').fill('X-Review');
  await choose(page, section.getByRole('combobox', { name: '通用凭据 1' }), '消息回调 · API_KEY');
  await action('完成').click();
  await expect(section).toBeHidden();
  await item.getByText('发现与暂存').click();
  await action('执行发现').click();
  await expect(section).toContainText('发现结果与当前连接配置一致');
  await action('关闭').first().click();
  await openMenu(page, '/platform/credentials');
  const row = main.locator('tr[data-row-key]:visible').filter({ hasText: 'im-callback' });
  await row.getByText('替换材料').click();
  await section.getByLabel('API Key', { exact: true }).fill('prototype-only-material');
  await section.getByRole('button', { name: /保\s*存/ }).click();
  await expect(section).toBeHidden();
  await resources(page);
  await item.getByText('发现与暂存').click();
  await expect(section).toContainText('发现结果已失效');
  await action('执行发现').click();
  await expect(section).toContainText('发现结果与当前连接配置一致');
});
