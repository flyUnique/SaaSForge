import { expect, type Locator, type Page } from '@playwright/test';
import { openMenu, test, choose, mockClipboard, selectMenu, switchTenant } from './console';
import { addCapabilityPermission, publishMcpTool, resources } from './agentResourceFixture';
import { library, docxFile, pdfFile } from './documentFixture';
import { holdRequest, interrupt } from './mockTransport';

const applicationHistory = /\/metadata-releases\/installations\/1\/applications$/;

async function releases(page: Page, status = '已接收') {
  await openMenu(page, '/platform/metadata-releases');
  const main = page.locator('main');
  const history = main.locator('.ant-card').filter({ hasText: '目标安装记录' }).last();
  await expect(history).toContainText(status);
  return { main, history, dialog: page.getByRole('dialog').last() };
}
async function confirmReplacements(dialog: Locator, root = 'ops-daily') {
  const apply = dialog.getByRole('button', { name: '应用为本地稳定版本' });
  await expect(apply).toBeDisabled();
  await dialog.getByRole('checkbox', { name: '确认替换 sales_daily_query', exact: true }).check();
  await expect(apply).toBeDisabled();
  await dialog.getByRole('checkbox', { name: '确认替换 ' + root, exact: true }).check();
  await expect(apply).toBeEnabled();
}

async function preflightReport(page: Page) {
  const { main, history, dialog } = await releases(page);
  await history.getByText('查看', { exact: true }).click();
  await expect(page).toHaveURL(/installations\/1$/);
  await expect(main.getByRole('button', { name: '开始安装' })).toBeDisabled();
  await main.getByText('保存并检查', { exact: true }).click();
  await expect(main).toContainText('检查通过，可以安装');
  return { main, dialog };
}
async function install(page: Page) {
  const { main, dialog } = await preflightReport(page);
  await main.getByText('开始安装', { exact: true }).click();
  await expect(main.getByRole('tab', { name: '验证与放量' })).toBeVisible({ timeout: 10000 });
  return { main, dialog };
}

test('发布目标按 HTTPS 来源、环境和应用绑定专用凭据，失败时保留表单与原绑定', async ({ consolePage: page }) => {
  const { main, dialog } = await releases(page);
  const code = dialog.getByLabel('目标代码');
  const env = dialog.getByLabel('目标环境 ID');
  const url = dialog.getByLabel('目标服务地址');
  const key = dialog.getByRole('combobox', { name: '目标 App API Key' });
  const submit = dialog.getByText('验证并登记');
  const original = main.getByRole('row').filter({ hasText: 'testing' });
  const verification = main.getByRole('row').filter({ hasText: 'verification' });
  await main.getByText('登记目标环境', { exact: true }).click();
  await code.fill('verification');
  await env.fill('qa');
  await choose(page, key, '演示 API_KEY · API_KEY');
  for (const value of [
    'http://qa.example.invalid',
    'https://qa.example.invalid/check?debug=1',
    'https://qa.example.invalid/check#sample'
  ]) {
    await url.fill(value);
    await submit.click();
    await expect(dialog).toContainText('请输入不含账号、查询参数和片段的 HTTPS 地址');
    await expect(url).toBeFocused();
    await expect(url).toHaveValue(value);
    await expect(verification).toHaveCount(0);
  }
  await url.fill('https://qa.example.invalid/check');
  await expect(dialog).not.toContainText('请输入不含账号、查询参数和片段的 HTTPS 地址');
  await submit.click();
  const mismatch = '此 App 凭据已用于其他发布目标，请为当前目标选择专用凭据';
  await expect(dialog).toContainText(mismatch);
  await expect(key).toBeFocused();
  await expect(code).toHaveValue('verification');
  await expect(env).toHaveValue('qa');
  await choose(page, key, '验收环境 API Key · API_KEY');
  await expect(dialog).not.toContainText(mismatch);
  await submit.click();
  await expect(dialog).toBeHidden();
  await expect(verification).toContainText('验收环境 API Key · v1');
  const replace = verification.getByRole('button', { name: '替换 API Key' });
  await replace.click();
  await dialog.getByRole('button', { name: '取消' }).click();
  await expect(replace).toBeFocused();
  await replace.click();
  await choose(page, dialog.getByRole('combobox', { name: '新 App API Key' }), '演示 API_KEY · API_KEY');
  await dialog.getByText('验证并替换').click();
  await expect(dialog).toContainText(mismatch);
  await expect(dialog.getByRole('combobox', { name: '新 App API Key' })).toBeFocused();
  await dialog.getByText('取消', { exact: true }).click();
  await page.getByText('放弃修改', { exact: true }).click();
  await expect(dialog).toBeHidden();
  await expect(verification).toContainText('验收环境 API Key · v1');
  await expect(replace).toBeFocused();
  await expect(original).toContainText('演示 API_KEY · v1');
});

test('目标环境登记校验、取消、替换凭据并查看发布能力目录', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/credentials');
  await page.getByRole('tab', { name: 'App 凭据' }).click();
  await page.getByText('创建凭据', { exact: true }).click();
  const create = page.getByRole('dialog', { name: '创建凭据' });
  await create.getByLabel('凭据编码').fill('verification-next');
  await create.getByLabel('名称', { exact: true }).fill('验证备用');
  await choose(page, create.getByRole('combobox', { name: '材料类型' }), 'API Key');
  await create.getByLabel('API Key', { exact: true }).fill('preview-only');
  await create.getByText('保存', { exact: true }).click();
  await expect(create).toBeHidden();
  const { main, dialog } = await releases(page);
  await main.getByText('登记目标环境', { exact: true }).click();
  await dialog.getByText('验证并登记').click();
  await expect(dialog).toContainText('请输入目标代码');
  await dialog.getByText('取消', { exact: true }).click();
  await expect(dialog).toBeHidden();
  await main.getByText('登记目标环境', { exact: true }).click();
  await dialog.getByLabel('目标代码').fill('verification');
  await dialog.getByLabel('目标环境 ID').fill('qa');
  await dialog.getByLabel('目标服务地址').fill('https://qa.example.invalid');
  await choose(page, dialog.getByRole('combobox', { name: '目标 App API Key' }), '验收环境 API Key · API_KEY');
  await dialog.getByText('验证并登记').click();
  const row = main.getByRole('row').filter({ hasText: 'verification' });
  await row.getByText('替换 API Key').click();
  await choose(page, dialog.getByRole('combobox', { name: '新 App API Key' }), '验证备用 · API_KEY');
  await dialog.getByText('验证并替换').click();
  await expect(row).toContainText('验证备用 · v1');
  await main.getByText('查看能力与撤销限制').click();
  await expect(main).toContainText('数据集');
});

test('发布包选择精确版本、检查依赖、推送并从历史抽屉再次推送', async ({ consolePage: page }) => {
  const { main, history, dialog } = await releases(page);
  await main.getByText('创建跨环境发布').click();
  await choose(page, dialog.getByRole('combobox', { name: '资源', exact: true }), '风险周报 (risk-weekly)');
  await choose(page, dialog.getByRole('combobox', { name: '已发布版本' }), '修订 1 · 2');
  await dialog.getByText('生成发布包并检查依赖').click();
  await expect(dialog).toContainText('source.current');
  await choose(page, dialog.getByRole('combobox', { name: '已登记目标' }), 'test · demo');
  const push = dialog.getByRole('button', { name: '推送到目标', exact: true });
  await push.press('Enter');
  await expect(push).toBeDisabled();
  await expect(dialog.getByRole('status', { name: /目标已接收，安装 ID：2/ })).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await main.getByRole('row').filter({ hasText: 'risk-weekly' }).getByText('查看并推送').click();
  await expect(dialog).toContainText('不可变摘要');
  const copy = await mockClipboard(page);
  const digest = await dialog
    .locator('.ant-descriptions-item-content')
    .filter({ has: page.getByRole('button', { name: '复制不可变摘要' }) })
    .innerText({ timeout: 3600 });
  expect(digest).toMatch(/^[a-f0-9]{64}$/);
  await copy(dialog, '复制不可变摘要', digest);
  await choose(page, dialog.getByRole('combobox', { name: '已登记目标' }), 'test · demo');
  await dialog.getByText('推送已保存发布包').click();
  await expect(dialog).toContainText('安装 ID：3');
  await dialog.getByText('关闭', { exact: true }).last().click();
  await history.getByText('刷新').click();
  await expect(history.locator('tr[data-row-key]')).toHaveCount(3);
});

test('报表更多菜单带入已发布版本，跳转发布列表后保留草稿包', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/reports');
  await page.locator('tr[data-row-key]').first().getByRole('button', { name: '更多' }).click();
  await page.getByText('跨环境发布', { exact: true }).click();
  const wizard = page.getByRole('dialog').last();
  await expect(wizard).toContainText('修订 1 · 1');
  await wizard.getByText('生成发布包并检查依赖').click();
  await expect(wizard).toContainText('sales_daily_query@401');
  await wizard.getByRole('button', { name: '关闭' }).last().click();
  const { main } = await releases(page);
  await expect(main.getByText('查看并推送')).toHaveCount(2);
});

test('绑定取消、改选配置修订，生成独立安装记录并保留原安装', async ({ consolePage: page }) => {
  const { main } = await install(page);
  await main.getByRole('tab', { name: '安装详情' }).click();
  await main.getByText('高级设置').click();
  await main.getByText('修改环境绑定').click();
  await main.getByText('取消', { exact: true }).click();
  await expect(main.getByLabel('搜索目标候选')).toBeHidden();
  await main.getByText('修改环境绑定').click();
  await main.getByLabel('搜索目标候选').fill('1002');
  await main.getByLabel('搜索目标候选').press('Enter');
  await expect(main.getByRole('radio')).toHaveCount(1);
  await main.getByRole('radio', { name: 'current · 配置修订 1002' }).check();
  await main.getByText('保存绑定修订').click();
  await expect(page).toHaveURL(/installations\/2$/);
  await expect(main).toContainText('1 项已保存');
  await main.getByText('返回发布列表').click();
  await expect(main.getByText('查看', { exact: true })).toHaveCount(2);
  await main.getByText('查看', { exact: true }).last().click();
  await expect(main.getByRole('tab', { name: '验证与放量' })).toBeVisible();
});

test('绑定候选的下一页沿用已提交筛选，失败时不保留上次选择列表，重试可继续修改', async ({ consolePage: page }) => {
  const { main } = await install(page);
  await main.getByRole('tab', { name: '安装详情' }).click();
  await main.getByText('高级设置').click();
  await main.getByText('修改环境绑定').click();
  const input = main.getByLabel('搜索目标候选');
  const choices = main.getByRole('radio');
  const more = main.getByRole('button', { name: '加载更多候选' });
  await expect(choices).toHaveCount(20);
  await input.fill('1002');
  const endpoint = /\/binding-candidates$/;
  await interrupt(page, endpoint, 'send', 'GET');
  await more.click();
  await expect(main).toContainText('网络异常');
  await expect(choices).toHaveCount(20);
  await expect(more).toBeFocused();
  await more.press('Enter');
  await expect(choices).toHaveCount(22);
  await expect(choices.nth(20)).toBeFocused();
  await expect(more).toBeHidden();
  await expect(input).toHaveValue('1002');
  await interrupt(page, endpoint, 'send', 'GET');
  await input.press('Enter');
  await expect(main).toContainText('网络异常');
  await expect(choices).toHaveCount(0);
  await expect(input).toBeFocused();
  const refresh = main.getByRole('button', { name: '刷新候选' });
  await refresh.click();
  await expect(choices).toHaveCount(1);
  await expect(refresh).toBeFocused();
  await expect(main).not.toContainText('网络异常');
  await choices.check();
  await expect(choices).toBeChecked();
  await input.fill('不存在的修订');
  await main.getByRole('button', { name: '搜索', exact: true }).click();
  await expect(main).toContainText('未找到符合要求的目标资源');
  await input.fill('');
  await input.press('Enter');
  await expect(choices).toHaveCount(20);
  const resume = await holdRequest(page, endpoint, 'GET');
  await more.click();
  await expect(more).toBeDisabled();
  await input.focus();
  await resume();
  await expect(main.getByRole('radio', { name: 'current · 配置修订 1002' })).toBeChecked();
  await expect(input).toBeFocused();
  await main.getByText('取消', { exact: true }).click();
  await expect(input).toBeHidden();
  await expect(page).toHaveURL(/installations\/1$/);
});

test('配置灰度条件、健康观测、激活、解释、暂停和修订回滚', async ({ consolePage: page }) => {
  const { main } = await install(page);
  const confirm = async (text: string) => {
    const popup = page.locator('.ant-popconfirm:visible').filter({ hasText: text });
    await popup.getByText('确定', { exact: true }).click();
    await expect(popup).toBeHidden();
  };
  await main.getByText('配置灰度规则', { exact: true }).click();
  await main.getByLabel('稳定版本', { exact: true }).fill('1');
  await main.getByText('添加条件', { exact: true }).last().click();
  const tenant = main.getByRole('combobox', { name: '匹配租户' });
  await tenant.click();
  await tenant.fill('演示租户');
  await page
    .locator('.ant-select-dropdown:visible')
    .getByText(/^演示租户 ·/)
    .click();
  await main.getByText('配置健康观测').click();
  await main.getByLabel('变更说明').fill('灰度验证');
  await main.getByText('保存草稿').click();
  await expect(main).toContainText('已保存修订 1');
  await main.getByText('激活已保存规则').click();
  await confirm('激活已保存规则，');
  await expect(main).toContainText('路由已生效');
  await main.getByText('解释当前上下文', { exact: true }).click();
  await expect(main).toContainText('实际命中版本');
  await main.getByText('查看当前观测').click();
  await expect(main).toContainText('48');
  await main.getByLabel('变更说明').fill('暂停');
  await main.getByText('暂停灰度').click();
  await confirm('暂停候选');
  await expect(main).toContainText('已暂停 · 修订');
  await main.getByLabel('变更说明').fill('恢复验证');
  await main.getByText('策略修订').click();
  await main.locator('tr[data-row-key="1"]').getByText('回滚至此规则').click();
  await confirm('用修订 1 创建');
  await expect(main).toContainText('已激活 · 修订 4');
  await openMenu(page, '/platform/reports');
  await expect(main.locator('tr[data-row-key]').filter({ hasText: 'ops-daily' })).toContainText('路由已启用');
});

test('正式应用预览取消、重新预览、确认应用并从历史撤回', async ({ consolePage: page }) => {
  const { main, dialog } = await install(page);
  await main.getByRole('tab', { name: '正式应用' }).click();
  await main.getByText('预览正式应用').click();
  await expect(dialog.getByRole('button', { name: '应用为本地稳定版本' })).toBeDisabled();
  await dialog.getByRole('button', { name: '关闭' }).click();
  await expect(main).toContainText('应用历史 · 0 次');
  await main.getByText('预览正式应用').click();
  await dialog.getByRole('button', { name: '重新预览', exact: true }).click();
  await expect(dialog).toContainText('REPORT_VERSION:ops-daily');
  await dialog.getByLabel('操作原因').fill('验收本地稳定版本');
  await confirmReplacements(dialog);
  await dialog.getByText('应用为本地稳定版本', { exact: true }).click();
  await expect(main).toContainText('已应用资源 · 2 项');
  await main.getByText('应用历史 · 1 次').click();
  await main.getByText('预览撤回').click();
  await dialog.getByLabel('操作原因').fill('恢复原始配置');
  await dialog.getByText('确认撤回', { exact: true }).click();
  await expect(main).toContainText('正式应用已撤回');
  await expect(main).toContainText('应用历史 · 2 次');
  await openMenu(page, '/platform/reports');
  await expect(main.locator('tr[data-row-key]').filter({ hasText: 'ops-daily' })).toContainText('已撤回正式应用');
});

async function chooseRevision(page: Page, field: Locator, revision: number) {
  await expect(field).toBeEnabled();
  await field.press('ArrowDown');
  const menu = await selectMenu(page, field);
  await menu.getByTitle(new RegExp('^修订 ' + revision + ' · [0-9]+$')).click();
  await expect(field).toHaveAttribute('aria-expanded', 'false');
}
async function submitExchangeCandidate(page: Page, type: string, code: string) {
  const { main, history, dialog } = await releases(page);
  await main.getByText('创建跨环境发布').click();
  const field = (name: string) => dialog.getByRole('combobox', { name, exact: true });
  await choose(page, field('资源类型'), type);
  await choose(page, field('资源'), code + ' (' + code + ')');
  await chooseRevision(page, field('已发布版本'), 1);
  await dialog.getByText('生成发布包并检查依赖').click();
  await choose(page, field('已登记目标'), 'test · demo');
  await dialog.getByText('推送到目标').click();
  await expect(dialog).toContainText('安装 ID：2');
  await dialog.getByText('关闭', { exact: true }).last().click();
  await history.getByText('刷新').click();
  await history.getByRole('row').filter({ hasText: code }).getByText('查看').click();
  await main.getByText('保存并检查', { exact: true }).click();
  await expect(main).toContainText('检查通过，可以安装');
  let configurationRevisionId: string | undefined;
  if (type === '数据源') {
    const saved = main.getByText('查看已保存的依赖（1）', { exact: true });
    await saved.click();
    const source = main.locator('.metadata-installation-saved-dependency');
    await expect(source).toContainText('source.current');
    await expect(source).toContainText('已保存');
    await saved.press('Enter');
    await expect(source).toBeHidden();
    const advanced = main.getByText('高级设置', { exact: true });
    await advanced.click();
    const revision = main
      .getByText('配置修订', { exact: true })
      .locator('..')
      .locator('.ant-descriptions-item-content');
    await expect(revision).toHaveText(/^\d+$/);
    configurationRevisionId = await revision.innerText();
    await advanced.click();
    await expect(revision).toBeHidden();
  }
  await main.getByText('开始安装', { exact: true }).click();
  await expect(main.locator('.metadata-installation-heading').getByText('等待独立审核')).toBeFocused();
  await main.getByText('查看并审核').click();
  await dialog.getByText('提交独立审核').click();
  await expect(dialog.getByRole('button', { name: '审核通过' })).toBeDisabled();
  return { main, history, dialog, configurationRevisionId };
}

function submitQuery(page: Page) {
  return submitExchangeCandidate(page, '平台 Query', 'sales_daily_query');
}

test('平台 Query 驳回意见和抽屉状态可复查，继续安装后展示阻断结果', async ({ consolePage: page }) => {
  const { main, history, dialog } = await submitQuery(page);
  const reject = dialog.getByRole('button', { name: '驳回候选' });
  const review = main.getByRole('button', { name: '查看并审核' });
  const refresh = main.getByRole('button', { name: '刷新候选' });
  const check = dialog.getByRole('checkbox');
  const reason = dialog.getByLabel('审核意见');
  await expect(reject).toBeDisabled();
  await check.check();
  await reason.fill('    ');
  await expect(reject).toBeDisabled();
  await reason.fill('先退出再核实');
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(review).toBeFocused();
  await refresh.click();
  await review.click();
  await expect(check).not.toBeChecked();
  await expect(reason).toHaveValue('');
  await check.check();
  await reason.fill('目标字段缺少授权，请重新核对');
  await reject.click();
  await expect(dialog).toContainText('已驳回');
  await expect(dialog).toContainText('目标字段缺少授权，请重新核对');
  await expect(reject).toBeHidden();
  await expect(dialog.getByRole('button', { name: '审核通过' })).toBeHidden();
  await dialog.getByText('关闭', { exact: true }).last().click();
  await expect(review).toBeFocused();
  await refresh.click();
  await expect(refresh).toBeFocused();
  await expect(main).toContainText('等待独立审核');
  await review.click();
  await expect(dialog).toContainText('目标字段缺少授权，请重新核对');
  await page.keyboard.press('Escape');
  await main.getByText('重新校验并继续安装').click();
  await expect(main.locator('.metadata-installation-heading').getByText('已阻断')).toBeFocused();
  await expect(review).toBeHidden();
  await expect(main.getByRole('tab', { name: '正式应用' })).toBeHidden();
  await main.getByText('返回发布列表').click();
  const row = history.getByRole('row').filter({ hasText: 'sales_daily_query' });
  await expect(row).toContainText('已阻断');
  await row.getByText('查看').click();
  const heading = main.locator('.metadata-installation-heading');
  await expect(heading).toContainText('已阻断');
  await main.getByText('保存并检查', { exact: true }).click();
  await expect(heading).not.toContainText('已阻断');
  await main.getByText('安装详情', { exact: true }).click();
  const details = main.locator('.metadata-installation-details[open]');
  await expect(details).toContainText('计划修订2');
  await expect(details).toContainText('READY_TO_INSTALL');
  await main.getByText('开始安装', { exact: true }).click();
  await expect(heading).toContainText('等待独立审核');
  await review.click();
  await expect(dialog).toContainText('待提交');
  await expect(dialog).not.toContainText('目标字段缺少授权');
  await dialog.getByText('提交独立审核').click();
  await expect(dialog).toContainText('待审核');
});

test('平台 Query 目标校验满十分钟后不能通过审核，继续安装重新校验保留待审记录', async ({ consolePage: page }) => {
  const start = Date.now();
  await page.clock.setFixedTime(start);
  const { main, dialog } = await submitQuery(page);
  const approve = dialog.getByRole('button', { name: '审核通过' });
  const reject = dialog.getByRole('button', { name: '驳回候选' });
  await dialog.getByRole('checkbox').check();
  await dialog.getByLabel('审核意见').fill('确认依赖');
  await page.clock.setFixedTime(start + 599999);
  await expect(approve).toBeEnabled();
  await page.clock.setFixedTime(start + 600000);
  await expect(dialog).toContainText('目标校验尚未通过或已过期');
  await expect(approve).toBeDisabled();
  await expect(reject).toBeEnabled();
  await page.keyboard.press('Escape');
  await main.getByText('重新校验并继续安装').click();
  await expect(main.locator('.metadata-installation-heading')).toContainText('等待独立审核');
  await main.getByText('刷新候选').click();
  await main.getByText('查看并审核').click();
  await expect(dialog).toContainText('待审核');
  await expect(dialog).not.toContainText('目标校验尚未通过或已过期');
  await dialog.getByRole('checkbox').check();
  await dialog.getByLabel('审核意见').fill('重新校验结果有效');
  await approve.click();
  await expect(dialog).toContainText('重新校验结果有效');
  await expect(approve).toBeHidden();
});

test('平台 Query 推送、独立审核、确认审核例外和继续安装', async ({ consolePage: page }) => {
  const { main, dialog } = await submitQuery(page);
  await dialog.getByRole('checkbox').check();
  await dialog.getByLabel('审核意见').fill('已核对查询和目标数据源');
  await dialog.getByText('审核通过', { exact: true }).click();
  await expect(dialog).toContainText('超级管理员例外');
  await dialog.getByText('关闭', { exact: true }).last().click();
  await main.getByText('重新校验并继续安装').click();
  await expect(main.getByRole('tab', { name: '正式应用' })).toBeVisible({ timeout: 10000 });
});

test('安装就绪后报表和依赖查询显示最新安装，可从状态返回同一发布详情', async ({ consolePage: page }) => {
  const { main } = await install(page);
  await openMenu(page, '/platform/reports');
  const report = main.locator('tr[data-row-key]').filter({ hasText: 'ops-daily' });
  await expect(report).toContainText('已安装·待启用');
  await expect(report).toContainText('最近安装：就绪');
  await expect(main.locator('tr[data-row-key]').filter({ hasText: 'risk-weekly' })).not.toContainText('最近安装');
  await report.getByText('详情').click();
  const detail = page.getByRole('dialog');
  await expect(detail).toContainText('已安装·待启用');
  await page.keyboard.press('Escape');
  await expect(detail).toBeHidden();
  await report.getByRole('link', { name: '发布中心' }).click();
  async function expectInstalledReport() {
    await expect(page).toHaveURL(/#\/platform\/metadata-releases\/installations\/1$/);
    await expect(main.getByRole('tab', { name: '验证与放量' })).toBeVisible();
    await expect(main).toContainText('ops-daily');
  }
  await expectInstalledReport();
  await openMenu(page, '/platform/bi/data-exchange');
  const query = main.locator('tr[data-row-key]:visible').filter({ hasText: 'sales_daily_query' });
  await expect(query).toContainText('已安装·随报表使用');
  await query.getByRole('link', { name: '发布中心' }).click();
  await expectInstalledReport();
});

async function chooseReleaseType(page: Page, dialog: Locator, type: string) {
  // 后半段资源类型按需渲染，逐项移动后再点击实际选项。
  const field = dialog.getByRole('combobox', { name: '资源类型' });
  await field.press('ArrowDown');
  const option = (await selectMenu(page, field)).getByTitle(type, { exact: true });
  for (let i = 0; i < 25 && !(await option.count()); i++) await field.press('ArrowDown');
  await option.click();
}

async function pushRelease(
  page: Page,
  type: string,
  name: string,
  code: string,
  revision: number,
  scope: '当前应用' | '当前租户' | '全局'
) {
  const context = await releases(page);
  const { main, dialog } = context;
  await main.getByText('创建跨环境发布').click();
  const select = (name: string, value: string) =>
    choose(page, dialog.getByRole('combobox', { name, exact: true }), value);
  await chooseReleaseType(page, dialog, type);
  if (scope !== '当前应用') await select('资源归属', scope);
  await select('资源', name + ' (' + code + ')');
  await chooseRevision(page, dialog.getByRole('combobox', { name: '已发布版本' }), revision);
  await dialog.getByText('生成发布包并检查依赖').click();
  if (type === '缓存策略') await expect(dialog.getByText(code + ':2', { exact: true })).toBeVisible();
  if (type === '工作流模板') await expect(dialog.getByText('GRAPH:1', { exact: true })).toBeVisible();
  if (type === '文件解析配置') await expect(dialog.getByText('PROFILE:1', { exact: true })).toBeVisible();
  if (type === '文档模板') await expect(dialog.getByText('DOCX_TEXT:1', { exact: true })).toBeVisible();
  if (type.startsWith('消息')) {
    const templateRow = dialog.getByRole('row').filter({ hasText: 'MESSAGE_TEMPLATE' });
    await expect(templateRow).toContainText('站内信通道');
    await expect(templateRow).toContainText('邮件通道');
    if (type === '消息事件规则')
      await expect(dialog.getByRole('row').filter({ hasText: 'MESSAGE_EVENT_RULE' })).toContainText('task-notice@1');
  }
  await select('已登记目标', 'test · demo');
  await dialog.getByText('推送到目标').click();
  await expect(dialog).toContainText('安装 ID：2');
  await dialog.getByText('关闭', { exact: true }).last().click();
  await expect(dialog).toBeHidden();
  return context;
}

async function bindTarget(page: Page, key: RegExp, label: string) {
  const main = page.locator('main');
  await main.getByRole('button', { name: '修改环境绑定' }).click();
  const selection = main.getByRole('combobox', { name: /待绑定依赖/ });
  await selection.press('ArrowDown');
  await (await selectMenu(page, selection)).getByTitle(key).click();
  await main.getByRole('radio', { name: label, exact: true }).check();
  await main.getByRole('button', { name: '保存绑定修订' }).click();
  await expect(main).toContainText('环境绑定已变更');
  await expect(main.getByRole('button', { name: '重新预检' })).toBeFocused();
}

async function previewRelease(
  page: Page,
  type: string,
  name: string,
  code: string,
  revision = 1,
  afterPush?: () => Promise<void>,
  scope: '当前应用' | '当前租户' | '全局' = '当前应用'
) {
  const { main, history, dialog } = await pushRelease(page, type, name, code, revision, scope);
  if (afterPush) await afterPush();
  await history.getByText('刷新').click();
  await history.getByRole('row').filter({ hasText: code }).getByText('查看').click();
  if (type.startsWith('消息')) {
    const check = main.getByRole('button', { name: '重新预检' });
    await check.click();
    await expect(main).toContainText('待处理依赖 · 站内信通道');
    await expect(main).toContainText('待处理依赖 · 邮件通道');
    await bindTarget(page, /^message-provider\.inbox\./, 'local-inbox');
    await bindTarget(page, /^message-provider\.email\./, 'SMTP');
    if (scope === '当前租户') {
      await check.click();
      await expect(main).toContainText('待处理依赖 · 目标租户');
      await expect(main.getByRole('button', { name: '开始安装' })).toBeDisabled();
      await bindTarget(page, /^owner:tenant:/, '演示租户');
    }
    await check.click();
  } else if (type === 'Agent 能力') {
    const check = main.getByRole('button', { name: '重新预检' });
    await expect(main.getByRole('button', { name: '开始安装' })).toBeDisabled();
    await check.click();
    await expect(main).toContainText('需要配置环境依赖');
    await expect(main).toContainText('待处理依赖 · 本地执行器');
    await expect(main).toContainText('待处理依赖 · 能力权限 1');
    await bindTarget(page, /^agent\.capability\.executor\./, code);
    await expect(main).toContainText('当前绑定 · 本地执行器');
    const details = main.getByText('查看绑定详情', { exact: true });
    const desktop = page.viewportSize()!;
    await page.setViewportSize({ width: 360, height: 780 });
    await details.click();
    const key = main.getByText(/^agent\.capability\.executor\.[a-f0-9]{64}$/);
    await expect(key).toBeVisible();
    const table = main.locator('table').filter({ has: page.getByText('查看绑定详情', { exact: true }) });
    const header = table.locator('th').filter({ hasText: '目标版本' });
    const width = await header.evaluate((cell) => {
      const style = getComputedStyle(cell);
      const padding = parseFloat(style.paddingInlineStart) + parseFloat(style.paddingInlineEnd);
      return (cell.clientWidth - padding) / parseFloat(style.fontSize);
    });
    expect(width).toBeGreaterThanOrEqual(4);
    expect(await table.evaluate((element) => element.getBoundingClientRect().right <= innerWidth)).toBe(true);
    const copy = await mockClipboard(page);
    await copy(main, '复制依赖标识', await key.innerText());
    await details.click();
    await page.setViewportSize(desktop);
    await check.click();
    await expect(main).toContainText('需要配置环境依赖');
    await expect(main.getByRole('button', { name: '开始安装' })).toBeDisabled();
    const modify = main.getByRole('button', { name: '修改环境绑定' });
    await modify.click();
    const permission = main.getByRole('radio', { name: 'document:template:read' });
    await permission.check();
    await main.getByRole('button', { name: '取消', exact: true }).click();
    await expect(modify).toBeFocused();
    await modify.click();
    await expect(permission).not.toBeChecked();
    await permission.check();
    await main.getByRole('button', { name: '保存绑定修订' }).click();
    await expect(main).toContainText('当前绑定 · 能力权限 1');
    await check.click();
  } else if (type === '沙箱供应商路由') {
    const check = main.getByRole('button', { name: '重新预检' });
    await expect(main.getByRole('button', { name: '开始安装' })).toBeDisabled();
    await check.click();
    await expect(main).toContainText('需要配置环境依赖');
    await expect(main).toContainText('此依赖尚未绑定，请选择目标资源并保存绑定修订。');
    await bindTarget(page, /^sandbox\.route\.configuration\./, 'local / 1');
    await expect(main.getByRole('row').filter({ hasText: '目标版本' })).toContainText('local / 1');
    await expect(check).toBeFocused();
    await check.click();
  } else await main.getByText('保存并检查', { exact: true }).click();
  await main.getByText('开始安装', { exact: true }).click();
  await main.getByRole('tab', { name: '正式应用' }).click();
  await main.getByText('预览正式应用').click();
  return { main, dialog };
}

for (const [type, code, tab, name] of [
  ['消息模板', 'task-notice', '消息模板', '任务状态通知'],
  ['消息事件规则', 'task-completion', '事件规则', '任务完成提醒'],
  ['Agent 技能版本', 'review-checklist', 'Skill 与 MCP', '资料核对清单'],
  ['Agent 能力', 'document.lookup', '能力与模型', '资料检索'],
  ['Agent 治理策略', 'RUNTIME', '策略与用量', 'RUNTIME'],
  ['沙箱模板', 'base', '模板配置', 'base'],
  ['沙箱配置', 'standard', '资源配置', 'standard'],
  ['沙箱供应商路由', 'local', '执行路由', 'local']
]) {
  test('发布结果进入对应管理标签并返回 · ' + type, async ({ consolePage: page }) => {
    const { main, dialog } = await previewRelease(page, type, name, code);
    await dialog.getByLabel('操作原因').fill('核对管理入口');
    if (type.startsWith('消息')) {
      await expect(dialog.getByText('复用已有版本', { exact: true })).toHaveCount(type === '消息事件规则' ? 2 : 1);
      if (type === '消息事件规则') {
        await expect(dialog.getByRole('region', { name: code + ' 的运行时影响' })).toContainText('启用 → 启用');
      }
    }
    if (type === 'Agent 能力' || type === 'Agent 治理策略' || type === 'Agent 技能版本') {
      await expect(dialog).toContainText('复用已有版本');
      await expect(dialog.getByRole('region', { name: code + ' 的运行时影响' })).toContainText('启用 → 启用');
    }
    if (type.startsWith('沙箱')) {
      await expect(dialog.getByRole('button', { name: '应用为本地稳定版本' })).toBeDisabled();
      await expect(dialog.getByRole('region', { name: code + ' 的运行时影响' })).toContainText('启用 → 启用');
      await dialog.getByRole('checkbox', { name: '确认替换 ' + code }).check();
    }
    await dialog.getByRole('button', { name: '应用为本地稳定版本' }).click();
    const manage = main.getByRole('link', { name: '管理 ' + code, exact: true });
    if (type === '消息事件规则') await expect(main.getByRole('link', { name: '管理 task-notice' })).toBeVisible();
    await manage.click();
    await expect(main.getByRole('tab', { name: tab, exact: true })).toHaveAttribute('aria-selected', 'true');
    if (type.startsWith('消息')) {
      const scope = page.getByRole('combobox', { name: '消息元数据作用域' });
      await expect(main.locator('.ant-select').filter({ has: scope })).toContainText('当前应用');
      const history = main
        .getByRole('row')
        .filter({ hasText: code })
        .getByRole('button', { name: type === '消息模板' ? '版本历史' : '版本与发布' });
      await history.click();
      await expect(dialog).toContainText('应用范围');
      await page.keyboard.press('Escape');
      await expect(history).toBeFocused();
    }
    if (type === 'Agent 能力') {
      const scope = page.getByRole('combobox', { name: '能力范围' });
      await expect(main.locator('.ant-select').filter({ has: scope })).toContainText('APP');
      await expect(main.getByRole('row').filter({ hasText: code })).toBeVisible();
      await expect(main.getByRole('row').filter({ hasText: 'tenant.task.lookup' })).toHaveCount(0);
      const history = main.getByRole('row').filter({ hasText: code }).getByRole('button', { name: '版本历史' });
      await history.click();
      await expect(dialog).toContainText('1 条记录');
      await expect(dialog.getByRole('button', { name: '发布版本' })).toBeDisabled();
      await page.keyboard.press('Escape');
      await expect(history).toBeFocused();
    }
    await page.goBack();
    await expect(main.getByRole('tab', { name: '发布结果' })).toHaveAttribute('aria-selected', 'true');
    await expect(manage).toBeFocused();
    if (type.startsWith('沙箱') || type === 'Agent 能力') {
      await main.getByText('应用历史 · 1 次').click();
      await main.getByText('预览撤回').click();
      await expect(dialog.getByRole('region', { name: code + ' 的运行时影响' })).toContainText('启用 → 启用');
      if (type === 'Agent 能力') await expect(dialog).toContainText('保持复用');
      await dialog.getByLabel('操作原因').fill('核对版本撤回');
      await dialog.getByRole('button', { name: '确认撤回' }).click();
      await expect(main).toContainText('已撤回');
    }
  });
}

test('租户 MCP 工具按新发现修订重新绑定，旧发现不能通过预检', async ({ consolePage: page }) => {
  const code = 'review.document';
  const { main, find, action } = await publishMcpTool(page);
  await action('关闭').first().click();
  const { dialog, history } = await pushRelease(page, 'Agent 能力', '审核资料', code, 1, '当前租户');
  await history.getByText('刷新').click();
  const view = history.getByRole('row').filter({ hasText: code }).getByText('查看');
  await view.click();
  const tool = /^agent\.capability\.mcp\.tool\./;
  await bindTarget(page, tool, 'local-tools / lookup_document');
  await resources(page);
  await find('local-tools').getByText('发现与暂存').click();
  await action('执行发现').click();
  await expect(dialog).toContainText('发现结果与当前连接配置一致');
  await action('关闭').first().click();
  await releases(page);
  await view.click();
  const check = main.getByRole('button', { name: '重新预检' });
  await check.click();
  await expect(main).toContainText('目标资源的权限或配置已变化');
  await expect(main.getByRole('button', { name: '开始安装' })).toBeDisabled();
  await bindTarget(page, tool, 'local-tools / lookup_document');
  await bindTarget(page, /^agent\.capability\.permission\.0\./, 'agent:definition:read');
  await bindTarget(page, /^owner:tenant:/, '演示租户');
  await check.click();
  await main.getByRole('button', { name: '开始安装' }).click();
  await main.getByRole('tab', { name: '正式应用' }).click();
  await main.getByText('预览正式应用').click();
  await expect(dialog).toContainText('替换当前版本');
  await dialog.getByLabel('操作原因').fill('采用目标端新发现');
  await dialog.getByRole('checkbox', { name: '确认替换 ' + code }).check();
  await dialog.getByRole('button', { name: '应用为本地稳定版本' }).click();
  await main.getByRole('link', { name: '管理 ' + code }).click();
  await find(code)
    .filter({ has: page.getByRole('cell', { name: '2', exact: true }) })
    .getByText('版本历史')
    .click();
  await expect(dialog).toContainText('2 条记录');
  await expect(dialog).toContainText('lookup_document');
  await expect(dialog).toContainText('租户范围');
});

test('应用旧能力时新增版本，撤回会退役安装版本并重新发布原配置', async ({ consolePage: page }) => {
  const code = 'document.lookup';
  const { main, field, select, action, pick, publish, find } = await resources(page, '能力与模型');
  await pick('能力范围', 'APP');
  await expect(find('tenant.task.lookup')).toHaveCount(0);
  await main.getByText('暂存能力版本').click();
  await field('code').fill(code);
  await field('name').fill('第二版资料检索');
  await field('version').fill('2');
  await select('executionTarget', '本地已注册处理器');
  await addCapabilityPermission(page);
  await action('暂存版本').click();
  await publish();
  await action('关闭').first().click();
  const { dialog } = await previewRelease(page, 'Agent 能力', '资料检索', code);
  await expect(dialog).toContainText('替换当前版本');
  await dialog.getByLabel('操作原因').fill('应用第一版资料检索');
  const apply = dialog.getByRole('button', { name: '应用为本地稳定版本' });
  await expect(apply).toBeDisabled();
  await dialog.getByRole('checkbox', { name: '确认替换 ' + code }).check();
  await apply.click();
  await main.getByRole('link', { name: '管理 ' + code }).click();
  const version = (n: number) => dialog.getByRole('button', { name: '查看版本 ' + n, exact: true });
  await find(code)
    .filter({ hasText: 'document:template:read' })
    .filter({ has: page.getByRole('cell', { name: '3', exact: true }) })
    .getByText('版本历史')
    .click();
  await expect(version(3)).toContainText('已启用');
  await expect(dialog).toContainText('document:template:read');
  await page.keyboard.press('Escape');
  await page.goBack();
  await main.getByText('应用历史 · 1 次').click();
  await main.getByText('预览撤回').click();
  await expect(dialog).toContainText('恢复原状态');
  await dialog.getByLabel('操作原因').fill('恢复第二版资料检索配置');
  await dialog.getByRole('button', { name: '确认撤回' }).click();
  await expect(main).toContainText('已撤回');
  await openMenu(page, '/platform/agents');
  await main.getByRole('tab', { name: '能力与模型' }).click();
  await pick('能力范围', 'APP');
  await find(code)
    .filter({ has: page.getByRole('cell', { name: '4', exact: true }) })
    .getByText('版本历史')
    .click();
  await expect(version(4)).toContainText('已启用');
  await expect(version(3)).toContainText('已退役');
  await expect(dialog).toContainText('agent:definition:read');
  await expect(dialog).toContainText('4 条记录');
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  // The withdrawn publication is retired. It is still a published source, never an active dependency.
  await releases(page);
  await main.getByText('创建跨环境发布').click();
  const fieldFor = (name: string) => dialog.getByRole('combobox', { name, exact: true });
  await chooseReleaseType(page, dialog, 'Agent 能力');
  await choose(page, fieldFor('资源'), '第二版资料检索 (document.lookup)');
  await chooseRevision(page, fieldFor('已发布版本'), 3);
  await dialog.getByText('生成发布包并检查依赖').click();
  await expect(dialog.getByRole('row').filter({ hasText: 'document.lookup' })).toContainText('AGENT_CAPABILITY · 3');
});

test('租户模板从应用结果进入同码版本，切换和后退不会混入应用记录', async ({ consolePage: page }) => {
  const code = 'task-notice';
  const { main, dialog } = await previewRelease(page, '消息模板', '任务状态通知', code, 1, undefined, '当前租户');
  await dialog.getByLabel('操作原因').fill('核对租户通知');
  await dialog.getByRole('button', { name: '应用为本地稳定版本' }).click();
  const manage = main.getByRole('link', { name: '管理 ' + code });
  await manage.click();
  const scope = page.getByRole('combobox', { name: '消息元数据作用域' });
  const history = main.getByRole('row').filter({ hasText: code }).getByRole('button', { name: '版本历史' });
  async function verify(label: string) {
    await history.click();
    await expect(dialog).toContainText(label + '范围 · 消息模板');
    await page.keyboard.press('Escape');
    await expect(history).toBeFocused();
  }
  await verify('租户');
  await choose(page, scope, '当前应用');
  await verify('应用');
  await page.goBack();
  await verify('租户');
  await page.goBack();
  await expect(manage).toBeFocused();
});

test('沙箱发布冻结启用状态，应用和撤回都只改变对应固定版本，资源页回显与预览一致', async ({ consolePage: page }) => {
  const template = page.getByRole('row').filter({ hasText: 'base' });
  const { main, dialog } = await previewRelease(page, '沙箱模板', 'base', 'base', 1, async () => {
    await openMenu(page, '/platform/sandbox-configs');
    await template.getByRole('button', { name: /编辑/ }).click();
    const editor = page.getByRole('dialog', { name: '编辑模板配置' });
    await expect(editor.locator('#enabled')).toHaveAttribute('aria-checked', 'true');
    await editor.locator('#enabled').click();
    await editor.getByRole('button', { name: '发布', exact: true }).click();
    await page.getByRole('button', { name: '确认发布', exact: true }).click();
    await expect(editor).toBeHidden();
    await expect(template).toContainText('禁用');
    await releases(page);
  });
  const impact = dialog.getByRole('region', { name: 'base 的运行时影响' });
  await expect(impact).toContainText('停用 → 启用');
  await dialog.getByLabel('操作原因').fill('按原版本恢复模板');
  await dialog.getByRole('checkbox', { name: '确认替换 base' }).check();
  await dialog.getByRole('button', { name: '应用为本地稳定版本' }).click();
  const link = main.getByRole('link', { name: '管理 base' });
  await link.click();
  await expect(template).toHaveCount(1);
  await expect(template).toContainText('启用');
  await page.goBack();
  await expect(link).toBeFocused();
  await main.getByText('应用历史 · 1 次').click();
  await main.getByText('预览撤回').click();
  await expect(impact).toContainText('启用 → 停用');
  await dialog.getByLabel('操作原因').fill('撤回后保留本地停用');
  await dialog.getByRole('button', { name: '确认撤回' }).click();
  await expect(main).toContainText('已撤回');
  await openMenu(page, '/platform/sandbox-configs');
  await expect(template).toHaveCount(1);
  await expect(template).toContainText('禁用');
});

async function applyDataset(page: Page) {
  const { main, dialog } = await previewRelease(page, '数据集', '销售日报', 'SALES_DAILY', 2);
  await dialog.getByLabel('操作原因').fill('确认销售日报版本');
  await confirmReplacements(dialog, 'SALES_DAILY');
  await dialog.getByText('应用为本地稳定版本', { exact: true }).click();
  await expect(main).toContainText('已应用资源 · 2 项');
  await openMenu(page, '/platform/bi/datasets');
  const item = main.locator('tr[data-row-key="1"]');
  await expect(item).toContainText('已正式应用');
  await expect(item).toContainText('编辑本地草稿');
  return { main, item };
}

test('数据集安装并正式应用后，停用本地版本只改变对应资源的应用状态', async ({ consolePage: page }) => {
  const { main, item } = await applyDataset(page);
  await item.getByText(/停用/).click();
  await page.locator('.ant-popconfirm').getByText('确定停用').click();
  await expect(item).toContainText('本地版本已更新');
  await expect(main.locator('tr[data-row-key="2"]')).not.toContainText('最近安装');
  await item.getByRole('link', { name: '发布中心' }).click();
  await expect(page).toHaveURL(/#\/platform\/metadata-releases\/installations\/2$/);
});

test('发布中心安装回执丢失后键盘重试，按安装编号筛选仍只有一条任务，计划修订与结果一致', async ({
  consolePage: page
}) => {
  const { main } = await preflightReport(page);
  const installEndpoint = /\/metadata-releases\/installations\/1\/install$/;
  const start = main.getByRole('button', { name: '开始安装' });
  await interrupt(page, installEndpoint, 'response');
  const resume = await holdRequest(page, installEndpoint, 'POST');
  await start.press('Enter');
  await expect(start).toBeDisabled();
  await resume();
  await expect(main).toContainText('网络异常');
  await expect(start).toBeFocused();
  await start.press('Enter');
  await expect(main.getByRole('tab', { name: '验证与放量' })).toBeFocused({ timeout: 10000 });
  await openMenu(page, '/platform/async-jobs');
  await main.getByLabel('任务类型').fill('METADATA_RELEASE_INSTALL');
  await main.getByLabel('业务类型').fill('METADATA_RELEASE_INSTALLATION');
  await main.getByLabel('业务 ID').fill('1');
  await main.getByRole('button', { name: '查询' }).click();
  const row = main.locator('tr[data-row-key]');
  await expect(row).toHaveCount(1);
  const view = row.getByRole('button', { name: '查看' });
  await view.click();
  const task = page.getByRole('dialog', { name: '任务详情' });
  await expect(task).toContainText('SCHEDULED');
  await expect(task).toContainText('"installationId": "1"');
  await expect(task).toContainText('"state": "READY"');
  await expect(task).toContainText('"completedResources"');
  await expect(task).not.toContainText('requesterSessionId');
  await expect(task.getByText(/"planRevision": "1"/)).toHaveCount(2);
  await page.keyboard.press('Escape');
  await expect(view).toBeFocused();
});

async function routingEditor(page: Page) {
  const { main } = await install(page);
  await main.getByRole('tab', { name: '验证与放量' }).click();
  await main.getByText('配置灰度规则', { exact: true }).click();
  const text = (name: string) => main.getByText(name, { exact: true });
  const stable = main.getByLabel('稳定版本', { exact: true });
  await stable.fill('1');
  const reason = main.getByLabel('变更说明');
  const save = text('保存草稿');
  const explain = text('解释当前上下文');
  const decision = main.locator('.ant-descriptions').filter({ hasText: '实际命中版本' });
  const confirm = async (label: string) => {
    const popup = page.locator('.ant-popconfirm:visible').filter({ hasText: label });
    await popup.getByText('确定', { exact: true }).click();
    await expect(popup).toBeHidden();
  };
  const activate = async (revision: number) => {
    await reason.fill('验收策略 ' + revision);
    await save.click();
    await expect(main).toContainText('已保存修订 ' + revision);
    await text('激活已保存规则').click();
    await confirm('激活已保存规则，');
    await expect(main).toContainText('已激活 · 修订 ' + (revision + 1));
  };
  const predicate = async (which: 'first' | 'last', tenant: string) => {
    await text('添加条件')[which]().click();
    const field = main.getByRole('combobox', { name: '匹配租户' })[which]();
    await field.click();
    await field.fill(tenant);
    await page
      .locator('.ant-select-dropdown:visible')
      .getByText(new RegExp('^' + tenant + ' ·'))
      .click();
  };
  return { main, text, stable, reason, save, explain, decision, confirm, activate, predicate };
}

test('灰度草稿未激活时跟随运行不回退到本地版本', async ({ consolePage: page }) => {
  const { main, reason, save } = await routingEditor(page);
  await reason.fill('准备分批开放');
  await save.click();
  await expect(main).toContainText('已保存修订 1');
  await openMenu(page, '/platform/reports');
  await main
    .locator('tr[data-row-key]')
    .filter({ hasText: 'ops-daily' })
    .getByRole('button', { name: '运行', exact: true })
    .click();
  await expect(main.getByRole('alert')).toContainText('此租户当前未启用该报表', { timeout: 3200 });
  await expect(main.getByRole('button', { name: '运行报表' })).toHaveCount(0);
  await main.getByRole('button', { name: '重试加载' }).click();
  await expect(main.getByRole('alert')).toContainText('此租户当前未启用该报表');
  await main.getByRole('button', { name: '返回报表列表' }).click();
  await main.getByRole('tab', { name: '报表资源' }).click();
  await expect(main.locator('tr[data-row-key]').filter({ hasText: 'ops-daily' })).toBeVisible();
});

test('报表实际运行按租户选择灰度封存版或稳定版，暂停后旧快照仍能打开', async ({ consolePage: page }) => {
  const { main, predicate, activate, explain, decision, reason, text, confirm } = await routingEditor(page);
  const candidate = await main.getByLabel('规则 1 目标版本 1').inputValue();
  await main.getByLabel('规则 1 分流比例 1').fill('100');
  await predicate('last', '演示租户');
  await activate(1);
  await explain.click();
  await expect(decision).toContainText('实际命中版本' + candidate);
  const current = main.locator('tr[data-row-key]:visible').filter({ hasText: 'ops-daily' });
  const snapshots = main.getByRole('tabpanel', { name: '快照记录' }).locator('tr[data-row-key]');
  const run = async (status: string) => {
    await openMenu(page, '/platform/reports');
    await main.getByRole('tab', { name: '报表资源' }).click();
    await current.getByRole('button', { name: '运行', exact: true }).click();
    await expect(main.getByText('按当前租户的发布策略运行')).toBeVisible({ timeout: 3800 });
    await main.getByRole('button', { name: '运行报表' }).click();
    await expect(main.getByTestId('spreadsheet-viewer-grid')).toContainText('18260');
    await main.getByRole('button', { name: '返回报表列表' }).click();
    await main.getByRole('tab', { name: '快照记录' }).click();
    await expect(snapshots.first()).toContainText(status);
  };
  await run('已封存');
  await switchTenant(page, '研发租户');
  await run('版本 1（已发布）');
  await expect(snapshots.filter({ hasText: '已封存' })).toHaveCount(0);
  await switchTenant(page, '演示租户');
  await openMenu(page, '/platform/reports');
  await main.getByRole('tab', { name: '报表资源' }).click();
  await current.getByRole('link', { name: '发布中心' }).click();
  await main.getByRole('tab', { name: '验证与放量' }).click();
  await text('配置灰度规则').click();
  await reason.fill('暂停验证');
  await text('暂停灰度').click();
  await confirm('暂停候选');
  await expect(main).toContainText('已暂停');
  await run('版本 1（已发布）');
  const sealed = snapshots.filter({ hasText: '已封存' });
  await expect(sealed).toHaveCount(1);
  await sealed.getByRole('button', { name: '详情', exact: true }).click();
  const detail = page.getByRole('dialog', { name: '快照详情' });
  await expect(detail).toContainText('已封存');
  await page.keyboard.press('Escape');
  await expect(detail).toBeHidden();
  await sealed.getByRole('button', { name: '查看结果' }).click();
  await expect(main.getByTestId('spreadsheet-viewer-grid')).toContainText('18260');
});

test('固定留空锁定保存时命中的封存版本，跟随计划只在触发时选择，暂停后仍能编辑和停启', async ({
  consolePage: page
}) => {
  const { main, text, reason, confirm, activate } = await routingEditor(page);
  const candidate = await main.getByLabel('规则 1 目标版本 1').inputValue();
  await main.getByLabel('规则 1 分流比例 1').fill('100');
  await activate(1);
  const plans = main.getByRole('tabpanel', { name: '定时计划' });
  const button = (parent: Locator, name: string) => parent.getByRole('button', { name, exact: true });
  const report = main.locator('tr[data-row-key]:visible').filter({ hasText: 'ops-daily' });
  const dialog = page.getByRole('dialog').last();
  const plan = (name: string) => plans.getByRole('row').filter({ hasText: name });
  const openPlans = async () => {
    await openMenu(page, '/platform/reports');
    await main.getByRole('tab', { name: '定时计划' }).click();
    await choose(page, plans.getByRole('combobox', { name: '报表', exact: true }), '经营日报');
    await button(plans, '筛选').click();
    await expect(plan('每日经营日报')).toBeVisible();
  };
  await openPlans();
  for (const name of ['固定候选', '随策略执行']) {
    await button(plans, '新建计划').click();
    await dialog.getByLabel('计划名称').fill(name);
    if (name === '随策略执行')
      await choose(page, dialog.getByRole('combobox', { name: '版本选择模式' }), '跟随当前路由策略');
    await expect(dialog.getByText('此版本无需运行参数。')).toBeVisible();
    await button(dialog, '保存').click();
    await expect(plan(name)).toBeVisible();
  }
  await button(plan('固定候选'), '编辑').click();
  await expect(dialog.getByText('版本 ID ' + candidate, { exact: true })).toBeVisible({ timeout: 3200 });
  await button(dialog, '取消').click();
  await expect(dialog).toBeHidden();
  await main.getByRole('tab', { name: '报表资源' }).click();
  await report.getByRole('link', { name: '发布中心' }).click();
  await main.getByRole('tab', { name: '验证与放量' }).click();
  await text('配置灰度规则').click();
  await reason.fill('计划按实际版本运行');
  await text('暂停灰度').click();
  await confirm('暂停候选');
  await expect(main).toContainText('已暂停');
  await openPlans();
  await button(plan('固定候选'), '停用').click();
  await button(plan('固定候选'), '启用').click();
  await button(plan('固定候选'), '编辑').click();
  await dialog.getByLabel('计划名称').fill('固定并保留原版');
  await button(dialog, '保存').click();
  await expect(plan('固定并保留原版')).toBeVisible();
  const run = async (name: string) => {
    await button(plan(name), '立即运行').click();
    await button(dialog, '确认运行').click();
    await expect(button(plan(name), '上次结果')).toBeVisible();
  };
  await run('随策略执行');
  await run('固定并保留原版');
  await main.getByRole('tab', { name: '快照记录' }).click();
  const snapshots = main.getByRole('tabpanel', { name: '快照记录' }).locator('tr[data-row-key]');
  await expect(snapshots.nth(0)).toContainText('已封存');
  await expect(snapshots.nth(1)).toContainText('版本 1（已发布）');
  await button(snapshots.first(), '查看结果').click();
  await expect(main.getByTestId('spreadsheet-viewer-grid')).toContainText('18260');
});

test('报表灰度只按租户匹配，未命中走稳定版，排除优先且固定版本不受候选影响', async ({ consolePage: page }) => {
  const { main, text, predicate, activate, explain, decision } = await routingEditor(page);
  await predicate('last', '研发租户');
  await activate(1);
  await explain.click();
  await expect(decision).toContainText('命中原因稳定版本');
  await expect(decision).toContainText('实际命中版本1');
  await text('移除条件').click();
  await expect(decision).toBeHidden();
  await predicate('first', '演示租户');
  await activate(3);
  await explain.click();
  await expect(decision).toContainText('已排除灰度');
  await text('指定版本').click();
  await main.getByLabel('指定版本引用').fill('1');
  await explain.click();
  await expect(decision).toContainText('经授权指定版本');
  await expect(decision).toContainText('策略修订—');
  await text('跟随发布策略').click();
  await expect(decision).toBeHidden();
});

test('报表灰度按顺序使用第一条匹配规则，零分流保留稳定版本，增删候选和移动规则后重新解释', async ({
  consolePage: page
}) => {
  const { main, text, activate, explain, decision, reason, confirm } = await routingEditor(page);
  const percent = (index: number) => main.getByLabel('规则 ' + index + ' 分流比例 1');
  const candidate = await main.getByLabel('规则 1 目标版本 1').inputValue();
  await percent(1).fill('0');
  await text('添加候选版本').click();
  const extra = main.getByLabel('规则 1 目标版本 2');
  await extra.fill('1');
  await text('移除版本').last().click();
  await expect(extra).toBeHidden();
  await text('添加灰度规则').click();
  await percent(2).fill('100');
  await activate(1);
  await explain.click();
  await expect(decision).toContainText('命中规则的稳定版本区间');
  await expect(decision).toContainText('规则pilot');
  const moveRule = main.getByRole('button', { name: '上移', exact: true });
  await moveRule.last().press('Enter');
  await expect(moveRule.first()).toBeDisabled();
  await expect(moveRule.first()).toBeFocused({ timeout: 2200 });
  await expect(moveRule.first()).toBeInViewport({ ratio: 1 });
  await page.keyboard.press('Enter');
  await expect(percent(1)).toHaveValue('100.00');
  await text('删除规则').last().click();
  await expect(percent(2)).toBeHidden();
  await activate(3);
  await explain.click();
  await expect(decision).toContainText('命中灰度候选版本');
  await expect(decision).toContainText('实际命中版本' + candidate);
  await expect(decision).toContainText('规则rule-1');
  await reason.fill('暂停租户灰度');
  await text('暂停灰度').click();
  await confirm('暂停候选');
  await explain.click();
  await expect(decision).toContainText('灰度已暂停，使用稳定版本');
});

test('报表灰度保存全量受众时冻结当前应用下的活跃租户，新增组织要再次保存才纳入', async ({ consolePage: page }) => {
  async function addTenant(code: string, name: string) {
    await openMenu(page, '/platform/tenants');
    await page.getByRole('button', { name: '新建租户', exact: true }).click();
    const create = page.getByRole('dialog', { name: '新建租户' });
    await create.getByLabel('租户编码').fill(code);
    await create.getByLabel('租户名称').fill(name);
    await choose(page, create.getByRole('combobox', { name: '类型' }), '组织租户');
    await create.getByRole('button', { name: '创建', exact: true }).click();
    await expect(create).toBeHidden();
    const row = page.locator('main tr[data-row-key]').filter({ hasText: code });
    await row.getByRole('button', { name: '应用', exact: true }).click();
    const drawer = page.getByRole('dialog', { name: new RegExp(name + ' · 应用') });
    await drawer
      .getByRole('row')
      .filter({ hasText: '管理后台' })
      .getByRole('button', { name: '绑定', exact: true })
      .click();
    await expect(row).toContainText('管理后台');
    await drawer.getByRole('button', { name: '关闭' }).last().click();
    await expect(drawer).toBeHidden();
  }
  await addTenant('routing-before', '首批组织');
  const { main, text, reason, confirm, explain, decision } = await routingEditor(page);
  await explain.click();
  await expect(decision).toContainText('当前发布版本');
  await reason.fill('首批受众');
  await text('保存当前全量受众草稿').click();
  await confirm('服务器将当前完整受众冻结为新草稿');
  await expect(main).toContainText('已保存修订 1');
  await expect(main).toContainText('首批组织 · routing-before');
  await addTenant('routing-after', '后续组织');
  const { history } = await releases(page, '安装就绪');
  await history.getByText('查看', { exact: true }).click();
  await main.getByRole('tab', { name: '验证与放量' }).click();
  await text('配置灰度规则').click();
  await expect(main).toContainText('首批组织 · routing-before');
  await expect(main).not.toContainText('后续组织 · routing-after');
  await reason.fill('补入后续组织');
  await text('保存当前全量受众草稿').click();
  await confirm('服务器将当前完整受众冻结为新草稿');
  await expect(main).toContainText('已保存修订 2');
  await expect(main).toContainText('后续组织 · routing-after');
  await text('激活已保存规则').click();
  await confirm('激活已保存规则，');
  await explain.click();
  await expect(decision).toContainText('规则full-audience');
  await expect(decision).toContainText('命中灰度候选版本');
});

test('报表灰度在同一分桶跨修订分配流量，边界相等时稳定，增加万分之一后命中候选', async ({ consolePage: page }) => {
  const { main, activate, explain, decision } = await routingEditor(page);
  // StableBucket for test / APP 10 / ops-daily / tenant 101 / route-v1 is 2048.
  const allocation = main.getByLabel('规则 1 分流比例 1');
  await allocation.fill('20.48');
  await activate(1);
  await explain.click();
  await expect(decision).toContainText('命中规则的稳定版本区间');
  await expect(main.getByLabel('分桶标识')).toBeDisabled();
  await allocation.fill('20.49');
  await activate(3);
  await explain.click();
  await expect(decision).toContainText('命中灰度候选版本');
  await expect(decision).toContainText('策略修订4');
});

test('健康观测区分等待、样本不足和阈值相等，修改配置后清除旧的观测结果', async ({ consolePage: page }) => {
  const { main, text, activate } = await routingEditor(page);
  const start = Date.now();
  await page.clock.setFixedTime(start);
  await text('配置健康观测').click();
  const samples = main.getByLabel('最少样本');
  await samples.fill('49');
  await text('关闭健康观测').click();
  await expect(samples).toBeHidden();
  await text('配置健康观测').click();
  await expect(samples).toHaveValue('10');
  await samples.fill('49');
  await activate(1);
  await page.clock.setFixedTime(start + 1000);
  await text('查看当前观测').click();
  await expect(main).toContainText('样本 48 · 失败 1 · 观测中');
  await page.clock.setFixedTime(start + 300000);
  await text('查看当前观测').click();
  await expect(main).toContainText('样本不足');
  await samples.fill('48');
  await expect(main).not.toContainText('样本不足');
  await expect(text('查看当前观测')).toBeDisabled();
  await main.getByLabel('失败阈值').fill('208');
  await activate(3);
  await page.clock.setFixedTime(start + 600000);
  await text('查看当前观测').click();
  await expect(main).toContainText('样本 48 · 失败 1 · 健康');
  await expect(main).toContainText('已激活 · 修订 4');
});

for (const withdraw of [false, true]) {
  test(
    '健康观测超限' + (withdraw ? '撤回候选' : '暂停灰度') + '后立即更新修订、解释和历史',
    async ({ consolePage: page }) => {
      const { main, text, activate, decision, explain } = await routingEditor(page);
      await text('配置健康观测').click();
      await main.getByLabel('失败阈值').fill('207');
      if (withdraw) await text('超限暂停').click();
      await activate(1);
      await explain.click();
      await expect(decision).toContainText('命中灰度候选版本');
      await text('查看当前观测').click();
      await expect(main).toContainText('已保存修订 3');
      await expect(decision).toBeHidden();
      await expect(main).toContainText(withdraw ? '已激活 · 修订 3' : '已暂停 · 修订 2');
      await expect(main).toContainText(withdraw ? '失败 1 · 已撤回候选' : '失败 1 · 已暂停');
      if (withdraw) {
        await expect(text('查看当前观测')).toBeHidden();
        await expect(main.getByLabel('规则 1 目标版本 1')).toBeHidden();
      } else {
        await expect(text('暂停灰度')).toBeDisabled();
      }
      await explain.click();
      await expect(decision).toContainText(withdraw ? '命中原因稳定版本' : '灰度已暂停，使用稳定版本');
      await main.getByRole('button', { name: '策略修订' }).click();
      await expect(main.locator('tr[data-row-key="3"]')).toContainText('Health threshold exceeded');
    }
  );
}

test('保存并检查中断后回到预检按钮，重新检查后再启用安装', async ({ consolePage: page }) => {
  const { main, history } = await releases(page);
  await history.getByText('查看', { exact: true }).click();
  const check = main.getByRole('button', { name: '保存并检查' });
  const start = main.getByRole('button', { name: '开始安装' });
  const endpoint = /\/metadata-releases\/installations\/1\/preflight$/;
  await interrupt(page, endpoint, 'send');
  const resume = await holdRequest(page, endpoint, 'POST');
  await check.click();
  await expect(check).toBeDisabled();
  await resume();
  await expect(main).toContainText('网络异常');
  await expect(check).toBeFocused();
  await expect(start).toBeDisabled();
  await check.press('Enter');
  await expect(main).not.toContainText('网络异常');
  await expect(start).toBeFocused();
});

test('安装任务慢读、失败、重试和结果页接续键盘操作，不重复提交安装', async ({ consolePage: page }) => {
  const { main } = await preflightReport(page);
  const start = main.getByRole('button', { name: '开始安装' });
  await expect(start).toBeFocused();
  await interrupt(page, /\/async-jobs$/, 'send', 'GET');
  const resume = await holdRequest(page, /\/async-jobs$/, 'GET');
  await start.press('Enter');
  const progress = main.getByRole('status', { name: '正在安装版本' });
  await expect(progress).toBeFocused();
  await resume();
  const retry = main.getByRole('button', { name: '重试读取安装任务' });
  await expect(retry).toBeFocused();
  await expect(start).toBeHidden();
  await retry.press('Enter');
  const refresh = main.getByRole('button', { name: '刷新任务状态' });
  await expect(refresh).toBeFocused();
  await expect(main).not.toContainText('安装任务状态读取失败');
  await expect(main.getByRole('tab', { name: '验证与放量' })).toBeFocused({ timeout: 10000 });
  await expect(refresh).toBeHidden();
  await main.getByRole('tab', { name: '安装详情' }).click();
  await expect(main).toContainText('计划修订1');
});

test('安装正在核对时主动转移焦点，后台完成不抢回用户操作', async ({ consolePage: page }) => {
  const { main } = await preflightReport(page);
  const resume = await holdRequest(page, /\/async-jobs$/, 'GET');
  await main.getByRole('button', { name: '开始安装' }).press('Enter');
  await expect(main.getByText('正在安装版本', { exact: true })).toBeVisible();
  const back = main.getByRole('button', { name: '返回发布列表' });
  await back.focus();
  await resume();
  await expect(main.getByRole('button', { name: '刷新任务状态' })).toBeVisible();
  await expect(back).toBeFocused();
  await expect(main.getByRole('tab', { name: '验证与放量' })).toBeVisible({ timeout: 10000 });
  await expect(back).toBeFocused();
});

test('安装任务刷新保留焦点和展开进度，核对结果后显示安装详情', async ({ consolePage: page }) => {
  const { main } = await preflightReport(page);
  await main.getByText('开始安装', { exact: true }).click();
  const refresh = main.getByRole('button', { name: '刷新任务状态' });
  await expect(refresh).toBeFocused();
  const task = main.locator('details').filter({ has: page.getByText('任务详情', { exact: true }) });
  await task.locator('summary').click();
  await expect(task).toContainText('SUCCEEDED');
  await refresh.click();
  await expect(refresh).toBeFocused();
  await expect(task).toHaveAttribute('open', '');
  await expect(main.getByRole('tab', { name: '验证与放量' })).toBeVisible();
  await expect(refresh).toBeHidden();
  await main.getByRole('tab', { name: '安装详情' }).click();
  await expect(main).toContainText('计划修订1');
});

for (const revert of [false, true]) {
  test(
    (revert ? '撤回' : '正式应用') + '预览十分钟失效，重新预览重置操作原因并核对历史',
    async ({ consolePage: page }) => {
      const { main, dialog } = await install(page);
      await main.getByRole('tab', { name: '正式应用' }).click();
      const apply = main.getByText('预览正式应用', { exact: true });
      if (revert) {
        await apply.click();
        await dialog.getByLabel('操作原因').fill('先应用报表');
        await confirmReplacements(dialog);
        await dialog.getByText('应用为本地稳定版本', { exact: true }).click();
        await main.getByText('应用历史 · 1 次').click();
      }
      const open = revert ? main.getByText('预览撤回', { exact: true }) : apply;
      const confirm = dialog.getByRole('button', { name: revert ? '确认撤回' : '应用为本地稳定版本' });
      const reason = dialog.getByLabel('操作原因');
      const start = Date.now();
      await page.clock.setFixedTime(start);
      await open.click();
      await reason.fill('准备确认');
      if (!revert) await confirmReplacements(dialog);
      await dialog.getByText('技术详情', { exact: true }).click();
      const details = dialog.locator('details[open]');
      await expect(details).toContainText('ops-daily');
      const digest = details.getByText(/^[a-f0-9]{64}$/);
      const previous = await digest.innerText();
      await page.clock.setFixedTime(start + 599999);
      await expect(confirm).toBeEnabled();
      await page.clock.setFixedTime(start + 600000);
      await expect(dialog).toContainText('预览已过期，请重新预览');
      await expect(confirm).toBeDisabled();
      await dialog.getByRole('button', { name: '重新预览', exact: true }).click();
      await expect(reason).toHaveValue('');
      await expect(dialog).not.toContainText('预览已过期');
      await expect(details).toHaveCount(0);
      await dialog.getByText('技术详情', { exact: true }).click();
      await expect(digest).toBeVisible();
      await expect(digest).not.toHaveText(previous);
      await reason.fill('重新确认');
      if (!revert) await confirmReplacements(dialog);
      await confirm.click();
      await expect(dialog).toBeHidden();
      await expect(main).toContainText(revert ? '正式应用已撤回' : '已应用资源 · 2 项');
      const refresh = main.getByRole('button', { name: '刷新应用记录', exact: true });
      await refresh.click();
      await expect(main).toContainText(revert ? '应用历史 · 2 次' : '应用历史 · 1 次');
      await expect(refresh).toBeFocused();
    }
  );
}

test('发布结果管理资源在同一会话打开报表和查询，取消编辑本地草稿后返回原安装', async ({ consolePage: page }) => {
  const { main, dialog } = await install(page);
  await main.getByRole('tab', { name: '正式应用' }).click();
  await main.getByText('预览正式应用').click();
  await dialog.getByLabel('操作原因').fill('检查目标管理入口');
  await confirmReplacements(dialog);
  await dialog.getByText('应用为本地稳定版本', { exact: true }).click();
  const result = main.getByRole('tab', { name: '发布结果' });
  const resources = main.getByRole('region', { name: '已应用资源' });
  await expect(resources).toBeVisible();
  await main.getByRole('tab', { name: '安装详情' }).click();
  await result.click();
  await resources.getByRole('link', { name: '管理 ops-daily' }).click();
  await expect(page).toHaveURL(/#\/platform\/reports$/);
  const report = main.locator('tr[data-row-key]:visible').filter({ hasText: 'ops-daily' });
  await report.getByRole('link', { name: '发布中心' }).click();
  await expect(result).toHaveAttribute('aria-selected', 'true');
  await resources.getByRole('link', { name: '管理 sales_daily_query' }).click();
  await expect(page).toHaveURL(/#\/platform\/bi\/data-exchange$/);
  const query = main.locator('tr[data-row-key]:visible').filter({ hasText: 'sales_daily_query' });
  const edit = query.getByRole('button', { name: '编辑本地草稿 sales_daily_query' });
  await edit.click();
  await expect(dialog).toContainText('编辑 Query');
  await expect(dialog.getByLabel('查询超时秒数')).toBeVisible();
  await dialog.getByRole('button', { name: '取消' }).click();
  await expect(dialog).toBeHidden();
  await expect(edit).toBeFocused();
  await query.getByRole('link', { name: '发布中心' }).click();
  await expect(page).toHaveURL(/#\/platform\/metadata-releases\/installations\/1$/);
  await expect(resources.getByRole('link')).toHaveCount(2);
  await expect(main).toContainText('应用历史 · 1 次');
});

test('正式应用的数据集反复打开本地草稿保持版本和缓存设置，发布后才标记本地版本已更新', async ({
  consolePage: page
}) => {
  const { main, item } = await applyDataset(page);
  const status = main.getByRole('combobox', { name: '版本记录' });
  await choose(page, status, '有归档版本');
  await main.getByRole('button', { name: '查询', exact: true }).click();
  await expect(main.locator('tr[data-row-key]')).toHaveCount(1);
  await item.getByText('编辑本地草稿').click();
  await expect(page).toHaveURL(/\/bi\/datasets\/\d+$/);
  const url = page.url();
  const ttl = main.getByLabel('缓存 TTL');
  const publish = main.getByLabel('发布', { exact: true });
  await main.getByText('高级设置').click();
  await expect(ttl).toHaveValue('60');
  await ttl.fill('300');
  await main.getByLabel('保存草稿').click();
  await expect(main.getByLabel('校验', { exact: true })).toBeEnabled();
  await main.getByText('返回数据集列表').click();
  await expect(main.locator('tr[data-row-key]')).toHaveCount(1);
  await expect(item).toContainText('已正式应用');
  await choose(page, status, '有草稿');
  await main.getByRole('button', { name: '查询', exact: true }).click();
  await expect(main.locator('tr[data-row-key]')).toHaveCount(2);
  await item.getByText('编辑本地草稿').click();
  await expect(page).toHaveURL(url);
  await main.getByText('高级设置').click();
  await expect(ttl).toHaveValue('300');
  await main.getByLabel('校验', { exact: true }).click();
  await expect(publish).toBeEnabled();
  await publish.click();
  await expect(main).toContainText('版本定义只读');
  await expect(ttl).toBeDisabled();
  await main.getByText('返回数据集列表').click();
  await expect(item).toBeHidden();
  await expect(main.locator('tr[data-row-key]')).toHaveCount(1);
  await main.getByRole('button', { name: '重置', exact: true }).click();
  await expect(item).toContainText('本地版本已更新');
  await expect(main.locator('tr[data-row-key]')).toHaveCount(20);
  await item.getByRole('link', { name: '发布中心' }).click();
  await expect(page).toHaveURL(/#\/platform\/metadata-releases\/installations\/2$/);
});

test('环境绑定可从键盘选择和取消，必填校验定位到依赖与候选，保存后回焦预检入口', async ({ consolePage: page }) => {
  const { main, history } = await releases(page);
  await history.getByText('查看', { exact: true }).click();
  const action = (name: string) => main.getByRole('button', { name, exact: true });
  await main.getByText('高级设置', { exact: true }).click();
  const modify = action('修改环境绑定');
  const requirement = main.getByRole('combobox', { name: /待绑定依赖/ });
  const search = main.getByRole('searchbox', { name: '搜索目标候选' });
  const bind = action('保存绑定修订');
  await modify.click();
  await expect(requirement).toBeFocused();
  await bind.click();
  await expect(main).toContainText('请选择待绑定依赖');
  await expect(requirement).toBeFocused();
  await choose(page, requirement, 'source.current');
  await action('加载更多候选').click();
  const last = main.getByRole('radio', { name: 'current · 配置修订 1001' });
  await last.check();
  await action('取消').click();
  await expect(modify).toBeFocused();
  await expect(last).toBeHidden();
  await modify.press('Enter');
  await expect(requirement).toBeFocused();
  await choose(page, requirement, 'source.current');
  await bind.click();
  await expect(main).toContainText('请选择符合要求的目标资源');
  await expect(search).toBeFocused();
  await search.fill('1015');
  await search.press('Enter');
  await expect(main.getByRole('radio')).toHaveCount(1);
  await main.getByRole('radio', { name: 'current · 配置修订 1015' }).check();
  await bind.click();
  await expect(action('保存并检查')).toBeFocused();
  await expect(main).toContainText('1015');
  await action('保存并检查').press('Enter');
  const go = action('开始安装');
  await expect(go).toBeFocused();
  await go.press('Enter');
  await expect(main.getByRole('tab', { name: '验证与放量' })).toBeFocused();
  await main.getByRole('tab', { name: '安装详情' }).click();
  await main.getByText('高级设置', { exact: true }).click();
  await modify.click();
  await expect(search).toBeFocused();
  await action('取消').click();
  await expect(modify).toBeFocused();
});

test('预检后焦点尊重等待期间已移至返回入口的用户', async ({ consolePage: page }) => {
  const { main, history } = await releases(page);
  await history.getByText('查看', { exact: true }).click();
  const release = await holdRequest(page, /\/metadata-releases\/installations\/1\/preflight$/, 'POST');
  await main.getByRole('button', { name: '保存并检查' }).click();
  await expect(main).toContainText('正在检查依赖和版本兼容性');
  const back = main.getByRole('button', { name: '返回发布列表' });
  await back.focus();
  await release();
  await expect(main.getByRole('button', { name: '开始安装' })).toBeEnabled();
  await expect(back).toBeFocused();
  await back.press('Enter');
  await expect(history).toBeVisible();
});

test('灰度健康校验保留越界原值并定位，最少样本按长整数字符串回显', async ({ consolePage: page }) => {
  const { main, text, save, reason } = await routingEditor(page);
  await text('配置健康观测').click();
  const samples = main.getByLabel('最少样本');
  const seconds = main.getByLabel('观察秒数');
  const threshold = main.getByLabel('失败阈值');
  await reason.fill('校验观测上下限');
  for (const [field, invalid, warning, valid] of [
    [samples, '0', '最少样本必须为正整数', '10'],
    [samples, '9223372036854775808', '最少样本必须为正整数', '9223372036854775807'],
    [seconds, '0', '观察秒数必须为 1 到 86400 的整数', '1'],
    [seconds, '1.5', '观察秒数必须为 1 到 86400 的整数', '86400'],
    [threshold, '10001', '失败阈值必须为 0 到 10000 的整数', '0'],
    [threshold, '', '失败阈值必须为 0 到 10000 的整数', '10000']
  ] as const) {
    await field.fill(invalid);
    await save.click();
    await expect(field).toBeFocused();
    await expect(field).toHaveValue(invalid);
    await expect(field).toHaveAttribute('aria-invalid', 'true');
    await expect(main).toContainText(warning);
    await expect(main).not.toContainText('Invalid string ID or version');
    await expect(main).not.toContainText('已保存修订');
    await field.fill(valid);
    await expect(main).not.toContainText(warning);
  }
  await threshold.press('ArrowDown');
  await expect(threshold).toHaveValue('9999');
  await threshold.press('ArrowUp');
  await expect(threshold).toHaveValue('10000');
  await text('超限暂停').click();
  await save.click();
  await expect(main).toContainText('已保存修订 1');
  await expect(samples).toHaveValue('9223372036854775807');
  await expect(seconds).toHaveValue('86400');
  await expect(threshold).toHaveValue('10000');
  await expect(text('超限撤回候选')).toBeVisible();
});

test('灰度版本、分桶和分流校验不会把改回安装版本的候选误当原生版本', async ({ consolePage: page }) => {
  const { main, text, save, reason, stable, activate, explain, decision } = await routingEditor(page);
  const version = main.getByLabel('规则 1 目标版本 1');
  const prepared = await version.inputValue();
  const percent = main.getByLabel('规则 1 分流比例 1');
  await save.click();
  await expect(reason).toBeFocused();
  await reason.fill('修正参数');
  const salt = main.getByLabel('分桶标识');
  for (const [field, invalid, warning, valid] of [
    [stable, '00', '稳定版本必须为正整数', '1'],
    [salt, ' ', '分桶标识', 'route-check'],
    [version, '1.5', '目标版本必须为正整数', prepared],
    [percent, '100.01', '分流比例必须在 0% 到 100% 之间', '100'],
    [percent, '20.123', '最多保留两位小数', '100']
  ] as const) {
    await field.fill(invalid);
    await save.click();
    await expect(field).toBeFocused();
    await expect(field).toHaveAttribute('aria-invalid', 'true');
    await expect(main.getByRole('alert').filter({ hasText: warning })).toBeVisible();
    await field.fill(valid);
  }
  await text('添加候选版本').click();
  await save.click();
  const extra = main.getByLabel('规则 1 目标版本 2');
  await expect(extra).toBeFocused();
  await expect(main).toContainText('候选版本重复');
  await extra.fill('1');
  const share = main.getByLabel('规则 1 分流比例 2');
  await share.fill('1');
  await save.click();
  await expect(share).toBeFocused();
  await expect(main).toContainText('候选比例超过100%');
  await text('移除版本').last().click();
  await activate(1);
  await explain.click();
  await expect(decision).toContainText('实际命中版本' + prepared);
  await text('指定版本').click();
  const fixed = main.getByLabel('指定版本引用');
  await fixed.fill('0');
  await explain.click();
  await expect(fixed).toBeFocused();
  await expect(main).toContainText('指定版本必须为正整数');
  await fixed.fill('1');
  await explain.click();
  await expect(decision).toContainText('实际命中版本1');
});

test('灰度保存、激活、观测和解释保持键盘动线，等待请求不抢其他控件焦点', async ({ consolePage: page }) => {
  const { main, text, save, reason, confirm, decision } = await routingEditor(page);
  const action = (name: string) => main.getByRole('button', { name, exact: true });
  await text('配置健康观测').click();
  await reason.fill('验证键盘操作');
  await save.click();
  const activate = action('激活已保存规则');
  await expect(activate).toBeFocused();
  await activate.press('Enter');
  await page.locator('.ant-popconfirm:visible').getByRole('button', { name: '取消' }).press('Escape');
  await expect(activate).toBeFocused();
  await activate.press('Enter');
  await confirm('激活已保存规则，');
  await expect(main).toContainText('已激活 · 修订 2');
  const observe = action('查看当前观测');
  await observe.click();
  await expect(main).toContainText('样本 48');
  await expect(observe).toBeFocused();
  const explain = action('解释当前上下文');
  await explain.click();
  await expect(decision).toContainText('命中灰度候选版本');
  await expect(explain).toBeFocused();
  const release = await holdRequest(page, /\/metadata-version-routes\/REPORT_VERSION\/ops-daily\/explain$/, 'POST');
  await explain.press('Enter');
  await expect(explain).toBeDisabled();
  const back = action('返回发布列表');
  await back.focus();
  await release();
  await expect(decision).toContainText('命中灰度候选版本');
  await expect(back).toBeFocused();
});

test('灰度修订历史翻页、取消和确认回滚会复原规则并回到修订入口', async ({ consolePage: page }) => {
  test.slow();
  const { main, reason, activate, confirm } = await routingEditor(page);
  const share = main.getByLabel('规则 1 分流比例 1');
  for (let index = 1; index <= 6; index++) {
    await share.fill(String(index * 10));
    await activate(index * 2 - 1);
  }
  await reason.fill('恢复初始比例');
  const history = main.getByRole('button', { name: '策略修订', exact: true });
  await history.click();
  const card = main.locator('.ant-card').filter({ hasText: '策略修订历史' }).last();
  await expect(card.locator('tr[data-row-key]')).toHaveCount(10);
  await expect(history).toBeFocused();
  await card.locator('.ant-pagination-next').press('Enter');
  await expect(card.locator('tr[data-row-key]')).toHaveCount(2);
  await expect(card.locator('.ant-pagination-item-2')).toBeFocused();
  const rollback = card.locator('tr[data-row-key="1"]').getByRole('button', { name: '回滚至此规则' });
  await rollback.click();
  await page.locator('.ant-popconfirm:visible').getByRole('button', { name: '取消' }).click();
  await expect(rollback).toBeFocused();
  await expect(share).toHaveValue('60.00');
  await rollback.press('Enter');
  await confirm('用修订 1 创建');
  await expect(main).toContainText('已激活 · 修订 13');
  await expect(share).toHaveValue('10.00');
  await expect(history).toBeFocused();
  await history.press('Enter');
  await expect(card.locator('tr[data-row-key]').first()).toHaveAttribute('data-row-key', '13');
  await expect(card).toContainText('恢复初始比例');
});
test('条件组切换保留已有租户，空子条件校验定位，移除后按满足任意命中', async ({ consolePage: page }) => {
  const { main, text, predicate, save, reason, activate, explain, decision } = await routingEditor(page);
  await predicate('last', '演示租户');
  const relation = main.getByRole('combobox', { name: '条件关系' }).first();
  await choose(page, relation, '满足全部（且）');
  const tenants = main.getByRole('combobox', { name: '匹配租户' });
  await expect(main).toContainText('演示租户');
  await text('添加子条件').click();
  await expect(tenants).toHaveCount(2);
  await reason.fill('按租户或条件验证');
  await save.click();
  await expect(tenants.nth(1)).toBeFocused();
  await expect(main).toContainText('请选择匹配值');
  await text('移除条件').last().click();
  await expect(tenants).toHaveCount(1);
  await text('添加子条件').click();
  await tenants.last().click();
  await tenants.last().fill('研发租户');
  await page
    .locator('.ant-select-dropdown:visible')
    .getByText(/^研发租户 ·/)
    .click();
  await choose(page, relation, '满足任意（或）');
  await expect(tenants).toHaveCount(2);
  await expect(main).toContainText('演示租户');
  await expect(main).toContainText('研发租户');
  await activate(1);
  await explain.click();
  await expect(decision).toContainText('命中灰度候选版本');
});
test('发布详情复制任务、安装、发布包、摘要和预览 ID，剪贴板拒绝时可手工复制', async ({ consolePage: page }) => {
  const copy = await mockClipboard(page, true);
  const { main, dialog } = await preflightReport(page);
  const finish = await holdRequest(page, /\/metadata-releases\/installations\/1$/, 'GET');
  await main.getByRole('button', { name: '开始安装' }).click();
  const task = main.locator('details').filter({ has: page.getByText('任务详情', { exact: true }) });
  await task.locator('summary').click();
  const job = task.getByRole('button', { name: '复制任务 ID' });
  const jobId = await job.locator('..').locator('.ant-typography').first().innerText();
  expect(jobId).toMatch(/^\d+$/);
  await job.click();
  const manual = task.getByRole('textbox', { name: '任务 ID' });
  await expect(manual).toHaveValue(jobId);
  await manual.focus();
  await expect(manual).not.toBeEditable();
  await copy(task, '复制任务 ID', jobId);
  await expect(manual).toBeHidden();
  await finish();
  await main.getByRole('tab', { name: '安装详情' }).click();
  await copy(main, '复制安装 ID', '1');
  await copy(main, '复制发布包 ID', '1');
  const digest = await main.locator('.metadata-installation-digest').innerText();
  expect(digest).toMatch(/^[a-f0-9]{64}$/);
  await copy(main, '复制内容摘要', digest);
  await main.getByRole('tab', { name: '正式应用' }).click();
  const preview = main.getByRole('button', { name: '预览正式应用' });
  await preview.click();
  await dialog.getByText('技术详情', { exact: true }).click();
  await copy(dialog, '复制预览 ID', '4201');
  await dialog.getByRole('button', { name: '重新预览', exact: true }).click();
  await expect(dialog.getByText('4201', { exact: true })).toHaveCount(0);
  await dialog.getByText('技术详情', { exact: true }).click();
  await copy(dialog, '复制预览 ID', '4202');
  await dialog.getByRole('button', { name: '关闭' }).click();
  await expect(preview).toBeFocused();
});

async function inspectDailyQuery(page: Page, activeVersion: number, count: number) {
  await openMenu(page, '/platform/bi/data-exchange');
  const row = page.locator('main tr[data-row-key]:visible').filter({ hasText: 'sales_daily_query' });
  await row.getByText('版本历史', { exact: true }).click();
  const drawer = page.getByRole('dialog').last();
  const versions = drawer.locator('.metadata-version-list li');
  await expect(versions).toHaveCount(count);
  await expect(versions.filter({ hasText: '当前生效' })).toHaveCount(1);
  await expect(versions.filter({ hasText: '当前生效' })).toContainText('版本 ' + activeVersion);
  if (count === 2) {
    await expect(versions.filter({ hasText: '已归档' })).toHaveCount(1);
    await drawer.getByRole('checkbox', { name: '选择版本 2 参与比较' }).check();
    await drawer.getByRole('checkbox', { name: '选择版本 1 参与比较' }).check();
    await drawer.getByRole('button', { name: '比较所选版本' }).click();
    // Only the target configuration revision changed. The Query's versioned fields stayed identical.
    await expect(drawer.getByRole('region', { name: '版本差异' })).toContainText('两个版本内容相同');
  }
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
}

async function inspectDailyVersions(page: Page, expected: Record<number, string>) {
  // The installation owns revision 3. Only native versions belong in the two local histories.
  const versions = Object.entries(expected);
  await openMenu(page, '/platform/reports');
  const row = page.locator('main tr[data-row-key]').filter({ hasText: 'ops-daily' });
  await row.getByRole('button', { name: '详情', exact: true }).click();
  const drawer = page.getByRole('dialog').last();
  for (const [revision, status] of versions) {
    const version = drawer.getByText('版本 ' + revision, { exact: true });
    await expect(version.locator('../..')).toContainText(status);
  }
  await expect(drawer.getByText(/^版本 \d+$/)).toHaveCount(versions.length);
  await drawer.getByRole('button', { name: '关闭', exact: true }).last().click();
  await expect(drawer).toBeHidden();
  const history = row.getByRole('button', { name: '版本历史' });
  await history.click();
  const entries = drawer.locator('.metadata-version-list li');
  await expect(entries).toHaveCount(versions.length);
  for (const [revision, status] of versions) {
    const entry = entries.filter({ has: page.getByText('版本 ' + revision, { exact: true }) });
    await expect(entry).toContainText(status);
    await expect(entry.locator('time')).toBeVisible();
  }
  await expect(entries.filter({ hasText: '当前生效' })).toHaveCount(1);
  await expect(entries.filter({ hasText: '当前生效' })).toContainText(
    '版本 ' + versions.find(([, status]) => status === '已发布')?.[0]
  );
  await expect(drawer).not.toContainText('时间未记录');
  await expect(drawer).not.toContainText('WITHDRAWN');
  await page.keyboard.press('Escape');
  await expect(history).toBeFocused();
  return row;
}

test('更换配置后逐项确认替换报表与 Query，撤回恢复发布指针并保留原草稿', async ({ consolePage: page }) => {
  const { main, dialog } = await install(page);
  await main.getByRole('tab', { name: '正式应用' }).click();
  const preview = main.getByRole('button', { name: '预览正式应用' });
  await preview.click();
  await expect(dialog.getByText('替换当前版本', { exact: true })).toHaveCount(2);
  await dialog.getByLabel('操作原因').fill('准备替换');
  await confirmReplacements(dialog);
  await page.keyboard.press('Escape');
  await expect(preview).toBeFocused();
  await preview.click();
  await expect(dialog.getByRole('checkbox', { checked: true })).toHaveCount(0);
  await dialog.getByLabel('操作原因').fill('正式替换');
  await confirmReplacements(dialog);
  await dialog.getByRole('button', { name: '应用为本地稳定版本' }).click();
  await expect(main).toContainText('已应用资源 · 2 项');
  await inspectDailyQuery(page, 2, 2);
  const row = await inspectDailyVersions(page, { 1: '历史归档', 2: '草稿', 4: '已发布' });
  await row.getByRole('link', { name: '发布中心' }).click();
  await main.getByText('应用历史 · 1 次').click();
  await main.getByText('预览撤回').click();
  await expect(dialog.getByText('恢复原状态', { exact: true })).toHaveCount(2);
  await dialog.getByLabel('操作原因').fill('恢复原本地结果');
  await dialog.getByRole('button', { name: '确认撤回' }).click();
  await expect(main).toContainText('正式应用已撤回');
  await inspectDailyQuery(page, 1, 2);
  const restored = await inspectDailyVersions(page, { 1: '已发布', 2: '草稿', 4: '已撤销' });
  await restored.getByRole('button', { name: '设计本地版本' }).click();
  await expect(page.getByText('已发布只读')).toBeVisible();
  await page.getByRole('button', { name: '继续编辑草稿' }).click();
  await expect(page.getByLabel('保存草稿')).toBeVisible();
  await expect(page.locator('main')).toContainText('经营日报（地区汇总）');
});

async function installWithOriginalBinding(page: Page) {
  const { main, history, dialog } = await releases(page);
  await history.getByText('查看', { exact: true }).click();
  await main.getByText('高级设置', { exact: true }).click();
  await main.getByRole('button', { name: '修改环境绑定' }).click();
  await choose(page, main.getByRole('combobox', { name: /待绑定依赖/ }), 'source.current');
  await main.getByRole('radio', { name: 'current · 配置修订 1021' }).check();
  await main.getByRole('button', { name: '保存绑定修订' }).click();
  await main.getByRole('button', { name: '保存并检查' }).click();
  await main.getByRole('button', { name: '开始安装' }).click();
  await main.getByRole('tab', { name: '正式应用' }).click();
  return { main, dialog };
}

test('绑定原配置后复用报表与 Query，撤回保持复用且不增加版本', async ({ consolePage: page }) => {
  const { main, dialog } = await installWithOriginalBinding(page);
  await main.getByText('预览正式应用').click();
  await expect(dialog.getByText('复用已有版本', { exact: true })).toHaveCount(2);
  await expect(dialog.getByRole('checkbox')).toHaveCount(0);
  await dialog.getByText('技术详情', { exact: true }).click();
  await expect(dialog).toContainText('ops-daily：资源状态 已有资源');
  await dialog.getByLabel('操作原因').fill('相同配置复用');
  await dialog.getByRole('button', { name: '应用为本地稳定版本' }).click();
  await main.getByText('应用历史 · 1 次').click();
  await main.getByText('预览撤回').click();
  await expect(dialog.getByText('保持复用', { exact: true })).toHaveCount(2);
  await dialog.getByLabel('操作原因').fill('只撤回应用记录');
  await dialog.getByRole('button', { name: '确认撤回' }).click();
  await expect(main).toContainText('正式应用已撤回');
  await inspectDailyQuery(page, 1, 1);
  await inspectDailyVersions(page, { 1: '已发布', 2: '草稿' });
});

test('跨环境发布按订单数据集的实际 Query 生成替换清单，不带入其他报表依赖', async ({ consolePage: page }) => {
  const { main, dialog } = await previewRelease(page, '数据集', '订单汇总', 'ORDER_SUMMARY');
  await expect(dialog.getByRole('checkbox', { name: '确认替换 order_summary_query', exact: true })).toBeVisible();
  await expect(dialog).not.toContainText('sales_daily_query');
  await dialog.getByRole('button', { name: '关闭' }).click();
  await expect(main).toContainText('应用历史 · 0 次');
});

test('看板跨环境发布按三张图表合并共享依赖，应用结果可翻页并用新版本筛选', async ({ consolePage: page }) => {
  test.slow();
  const { main, dialog } = await previewRelease(page, '仪表盘', '销售看板', 'SALES');
  const expected = [
    'SALES',
    'REGIONAL_SALES',
    'ORDER_MIX',
    'SALES_TREND',
    'REGION',
    'SALES_DATE',
    'AMOUNT',
    'QUANTITY',
    'REGIONAL_REVENUE',
    'SALES_DAILY',
    'SALES_REGION',
    'sales_daily_query',
    'sales_region_query'
  ];
  await expect(dialog.getByRole('checkbox')).toHaveCount(expected.length);
  await dialog.getByLabel('操作原因').fill('核对销售看板完整引用');
  for (const code of expected) {
    const confirm = dialog.getByRole('checkbox', { name: '确认替换 ' + code, exact: true });
    await expect(confirm).toHaveCount(1);
    await confirm.check();
  }
  await dialog.getByRole('button', { name: '应用为本地稳定版本' }).click();
  const results = main.getByRole('region', { name: '已应用资源' });
  await expect(results).toContainText('已应用资源 · 13 项');
  const rows = results.locator('tr[data-row-key]');
  await expect(rows).toHaveCount(10);
  await results.locator('.ant-pagination-item-2').click();
  await expect(rows).toHaveCount(3);
  await results.getByRole('link', { name: '管理 SALES', exact: true }).click();
  await expect(page).toHaveURL(/#\/platform\/bi\/dashboards$/);
  const dashboard = main.locator('tr[data-row-key="1"]');
  await expect(dashboard).toContainText('已发布版本');
  await page.goBack();
  await expect(rows).toHaveCount(3);
  const source = results.getByRole('link', { name: '管理 SALES', exact: true });
  await expect(source).toBeFocused();
  await expect(source).toBeInViewport();
  await source.press('Enter');
  await dashboard.getByText('版本历史', { exact: true }).click();
  await expect(dialog.locator('.metadata-version-list li').filter({ hasText: '当前生效' })).toContainText('版本 2');
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await page.getByText('返回业务后台').click();
  await expect(page.locator('.bi-dashboard-viewer h1')).toHaveText('销售经营分析');
  await expect(page.locator('.bi-dashboard-grid canvas')).toHaveCount(3);
  const area = page.getByLabel('销售地区', { exact: true });
  await area.fill('华南');
  await page.getByRole('button', { name: '刷新', exact: true }).click();
  await expect(area).toHaveValue('华南');
  await expect(page.locator('.bi-dashboard-grid canvas')).toHaveCount(3);
});

test('正式应用和撤回回执中断时锁定输入，查询结果后只保留一次版本变化并定位发布结果', async ({ consolePage: page }) => {
  const { main, dialog } = await install(page);
  const revertPath = /\/metadata-releases\/applications\/\d+\/reverts$/;
  const reason = dialog.getByLabel('操作原因');
  const result = main.getByRole('tab', { name: '发布结果' });
  async function uncertain(label: string, endpoint: RegExp, text: string) {
    await interrupt(page, applicationHistory, 'send', 'GET');
    await interrupt(page, endpoint, 'response');
    await dialog.getByRole('button', { name: label, exact: true }).click();
    const retry = dialog.getByRole('button', { name: '查询结果并重试' });
    await expect(retry).toBeVisible();
    await expect(reason).toBeDisabled();
    await expect(reason).toHaveValue(text);
    await expect(dialog.getByRole('button', { name: '重新预览' })).toBeDisabled();
    await page.keyboard.press('Escape');
    await expect(dialog).toBeVisible();
    await retry.click();
    await expect(dialog).toBeHidden();
    await expect(result).toBeFocused();
  }
  await main.getByRole('tab', { name: '正式应用' }).click();
  await main.getByText('预览正式应用').click();
  await reason.fill('核对应用回执');
  await confirmReplacements(dialog);
  await uncertain('应用为本地稳定版本', applicationHistory, '核对应用回执');
  await main.getByText('应用历史 · 1 次').click();
  await main.getByText('预览撤回').click();
  await reason.fill('核对撤回回执');
  await uncertain('确认撤回', revertPath, '核对撤回回执');
  await main.getByText('应用历史 · 2 次').click();
  await expect(main).toContainText('正式应用已撤回');
  await expect(main).toContainText('可在发布结果中查看撤回记录');
  await expect(main).not.toContainText('撤回入口');
  await expect(main.getByRole('button', { name: '预览撤回' })).toHaveCount(0);
  await inspectDailyVersions(page, { 1: '已发布', 2: '草稿', 4: '已撤销' });
  await inspectDailyQuery(page, 1, 2);
});

test('应用历史读取失败后刷新可恢复，不沿用错误或在回执未知时打开正式应用', async ({ consolePage: page }) => {
  const { main, dialog } = await install(page);
  await main.getByRole('tab', { name: '正式应用' }).click();
  const panel = main.locator('.metadata-application-panel');
  const apply = panel.getByRole('button', { name: '预览正式应用' });
  const refresh = panel.getByRole('button', { name: '刷新应用记录' });
  await expect(panel).toContainText('应用历史 · 0 次');
  await interrupt(page, applicationHistory, 'send', 'GET');
  await refresh.click();
  await expect(panel).toContainText('网络异常');
  await expect(apply).toBeDisabled();
  const release = await holdRequest(page, applicationHistory, 'GET');
  await refresh.click();
  await expect(refresh).toHaveAttribute('aria-busy', 'true');
  await expect(apply).toBeDisabled();
  await release();
  await expect(panel).toContainText('应用历史 · 0 次');
  await expect(panel).not.toContainText('网络异常');
  await expect(refresh).toBeFocused();
  await apply.click();
  await dialog.getByLabel('操作原因').fill('待校验版本');
  await page.keyboard.press('Escape');
  await expect(apply).toBeFocused();
});

test('应用历史跨页只允许撤回最新记录，翻页中断保留原页并可重试', async ({ consolePage: page }) => {
  test.slow();
  const { main, dialog } = await installWithOriginalBinding(page);
  const panel = main.locator('.metadata-application-panel');
  const revert = panel.getByRole('button', { name: '预览撤回' });
  for (let i = 1; i <= 11; i++) {
    const apply = i % 2 === 1;
    const summary = panel.getByText('应用历史 · ' + (i - 1) + ' 次', { exact: true });
    await expect(summary).toBeVisible();
    if (apply) await panel.getByText('预览正式应用').click();
    else {
      await summary.click();
      await expect(revert).toHaveCount(1);
      await revert.click();
    }
    await dialog.getByLabel('操作原因').fill('核查记录-' + i);
    await dialog.getByRole('button', { name: apply ? '应用为本地稳定版本' : '确认撤回', exact: true }).click();
    await expect(dialog).toBeHidden();
  }
  await panel.getByText('应用历史 · 11 次').click();
  const history = panel.locator('details[open]');
  const rows = history.locator('tr[data-row-key]');
  await expect(rows).toHaveCount(10);
  await expect(rows.first()).toContainText('核查记录-11');
  await expect(revert).toHaveCount(1);
  const second = history.locator('.ant-pagination-item-2');
  await interrupt(page, applicationHistory, 'send', 'GET');
  await second.click();
  await expect(panel).toContainText('网络异常');
  await expect(rows).toHaveCount(10);
  await second.click();
  await expect(rows).toHaveCount(1);
  await expect(rows.first()).toContainText('核查记录-1');
  await expect(revert).toHaveCount(0);
  await expect(panel).not.toContainText('网络异常');
  await expect(panel).toContainText('已应用资源 · 2 项');
  await history.locator('.ant-pagination-item-1').click();
  await expect(revert).toHaveCount(1);
  await revert.click();
  await expect(dialog.getByRole('heading', { name: '撤回正式应用' })).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(revert).toBeFocused();
});

test('订单看板同码指标和图表分别确认、独立撤选，发布后有明确的管理入口', async ({ consolePage: page }) => {
  const { main, dialog } = await previewRelease(page, '仪表盘', '订单看板', 'ORDERS');
  const code = 'REGIONAL_ORDERS';
  const sameCode = dialog.getByRole('checkbox', { name: new RegExp('确认替换 ' + code) });
  await expect(sameCode).toHaveCount(2);
  const chart = dialog.getByRole('checkbox', { name: '确认替换 ' + code + '（图表）', exact: true });
  const metric = dialog.getByRole('checkbox', { name: '确认替换 ' + code + '（指标）', exact: true });
  await expect(chart).toBeVisible();
  await expect(metric).toBeVisible();
  await dialog.getByLabel('操作原因').fill('核对同码图表和指标');
  for (const checkbox of await dialog.getByRole('checkbox').all()) await checkbox.check();
  const apply = dialog.getByRole('button', { name: '应用为本地稳定版本' });
  await expect(apply).toBeEnabled();
  await metric.uncheck();
  await expect(chart).toBeChecked();
  await expect(apply).toBeDisabled();
  await metric.check();
  await apply.click();
  const results = main.getByRole('region', { name: '已应用资源' });
  const manage = (type: string) =>
    results.getByRole('link', { name: '管理 ' + code + '（' + type + '）', exact: true });
  await expect(manage('指标')).toHaveAttribute('href', /\/platform\/bi\/semantics\?tab=metrics$/);
  await expect(manage('图表')).toHaveAttribute('href', /\/platform\/bi\/charts$/);
  await manage('指标').click();
  await expect(main.getByRole('tab', { name: '指标', exact: true })).toHaveAttribute('aria-selected', 'true');
  const metricRow = main.locator('tr[data-row-key]:visible').filter({ hasText: code });
  await expect(metricRow).toBeVisible();
  await metricRow.getByRole('button', { name: '版本历史' }).click();
  await expect(dialog.locator('.metadata-version-list li').filter({ hasText: '当前生效' })).toContainText('版本 2');
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(metricRow.getByRole('button', { name: '版本历史' })).toBeFocused();
  await page.goBack();
  await expect(main.getByRole('tab', { name: '发布结果' })).toHaveAttribute('aria-selected', 'true');
  await expect(manage('指标')).toBeFocused();
  await expect(manage('指标')).toBeInViewport();

  // Both metrics open the same catalog. Returning should reveal the actual card, even below the fold.
  const desktop = page.viewportSize()!;
  await page.setViewportSize({ width: 360, height: 780 });
  const quantity = results.getByRole('link', { name: '管理 QUANTITY', exact: true });
  await quantity.click();
  await expect(main.getByRole('tab', { name: '指标', exact: true })).toHaveAttribute('aria-selected', 'true');
  await page.goBack();
  await expect(quantity).toBeFocused();
  await expect(quantity).toBeInViewport();
  await page.setViewportSize(desktop);
  await manage('图表').click();
  await expect(page).toHaveURL(/#\/platform\/bi\/charts$/);
  const row = main.locator('tr[data-row-key]').filter({ hasText: code });
  await row.getByText('版本历史', { exact: true }).click();
  await expect(dialog.locator('.metadata-version-list li').filter({ hasText: '当前生效' })).toContainText('版本 2');
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(row.getByRole('button', { name: '版本历史' })).toBeFocused();
});

test('正式应用后停用数据集，撤回预览定位本地版本冲突且不能覆盖本地修改', async ({ consolePage: page }) => {
  const { main, item } = await applyDataset(page);
  await item.getByText(/停用/).click();
  await page.locator('.ant-popconfirm').getByText('确定停用').click();
  await expect(item).toContainText('本地版本已更新');
  await item.getByRole('link', { name: '发布中心' }).click();
  const panel = main.locator('.metadata-application-panel');
  await panel.getByText('应用历史 · 1 次').click();
  await panel.getByRole('button', { name: '预览撤回' }).click();
  const conflict = panel.getByRole('alert').filter({ hasText: '本地版本或草稿已变化，请重新预览后确认。' });
  await expect(conflict).toBeVisible();
  await expect(conflict).toBeFocused();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await panel.getByRole('button', { name: '刷新应用记录' }).click();
  await expect(conflict).toHaveCount(0);
  await expect(panel).toContainText('应用历史 · 1 次');
  await panel.getByRole('link', { name: '管理 SALES_DAILY', exact: true }).click();
  await expect(item).toContainText('本地版本已更新');
  await expect(item.getByText('启用', { exact: true })).toBeVisible();
});

test('撤回数据集后资源历史标明已撤销，恢复原发布版并保留归档版', async ({ consolePage: page }) => {
  const { main, item } = await applyDataset(page);
  await item.getByRole('link', { name: '发布中心' }).click();
  await main.getByText('应用历史 · 1 次').click();
  await main.getByText('预览撤回').click();
  const drawer = page.getByRole('dialog').last();
  await drawer.getByLabel('操作原因').fill('核对数据集历史');
  await drawer.getByRole('button', { name: '确认撤回' }).click();
  await expect(main).toContainText('应用历史 · 2 次');
  await openMenu(page, '/platform/bi/datasets');
  await expect(item).toContainText('已撤回正式应用');
  const history = item.getByRole('button', { name: '版本历史' });
  await history.click();
  const entries = drawer.locator('.metadata-version-list li');
  await expect(entries).toHaveCount(3);
  await expect(entries.first()).toContainText('已撤销');
  await expect(entries.last()).toContainText('已归档');
  await expect(entries.filter({ hasText: '当前生效' })).toHaveCount(1);
  await expect(entries.filter({ hasText: '当前生效' })).toContainText('版本 2');
  await expect(entries.locator('time')).toHaveCount(3);
  await expect(drawer).not.toContainText('WITHDRAWN');
  await page.keyboard.press('Escape');
  await expect(history).toBeFocused();
});

test('受发布中心管理的报表可取消发布，确认后保留草稿并可返回原安装查看生效规则', async ({ consolePage: page }) => {
  const { main, activate } = await routingEditor(page);
  await activate(1);
  await openMenu(page, '/platform/reports');
  const row = main.locator('tr[data-row-key]').filter({ hasText: 'ops-daily' });
  await expect(row).toContainText('路由已启用');
  await row.getByRole('button', { name: '编辑草稿', exact: true }).click();
  await main.getByLabel('校验', { exact: true }).click();
  const publish = main.getByRole('button', { name: '发布', exact: true });
  const confirm = page.getByRole('dialog').last();
  await publish.click();
  await confirm.getByRole('button', { name: '取消' }).click();
  await expect(confirm).toBeHidden();
  await expect(publish).toBeFocused();
  await publish.press('Enter');
  await confirm.getByRole('button', { name: '确认发布' }).click();
  await expect(confirm).toBeHidden();
  const warning = main.getByRole('alert').filter({ hasText: '此报表由发布中心管理，无法直接发布。草稿已保留。' });
  await expect(warning).toBeVisible();
  await expect(warning).toBeInViewport();
  await expect(main.getByRole('heading', { name: '经营日报（地区汇总）' })).toBeVisible();
  await expect(main.getByRole('button', { name: '前往运行' })).toBeHidden();
  await main.getByRole('button', { name: '返回', exact: true }).click();
  await expect(row).toContainText('版本 ID 1');
  await expect(row).toContainText('草稿');
  await row.getByRole('link', { name: '发布中心' }).click();
  await main.getByRole('tab', { name: '验证与放量' }).click();
  await main.getByText('配置灰度规则', { exact: true }).click();
  await expect(main).toContainText('已激活 · 修订 2');
});

test('报表从生效灰度转为正式应用后运行本地新版，撤回恢复原版且不复活旧规则', async ({ consolePage: page }) => {
  const { main, activate, explain, decision } = await routingEditor(page);
  const candidate = await main.getByLabel('规则 1 目标版本 1').inputValue();
  await activate(1);
  await explain.click();
  await expect(decision).toContainText('实际命中版本' + candidate);
  const dialog = page.getByRole('dialog').last();
  await main.getByRole('tab', { name: '正式应用' }).click();
  await main.getByText('预览正式应用').click();
  await dialog.getByLabel('操作原因').fill('完成全量验收');
  await confirmReplacements(dialog);
  await dialog.getByRole('button', { name: '应用为本地稳定版本' }).click();
  await expect(main).toContainText('已应用资源 · 2 项');
  const row = main.locator('tr[data-row-key]:visible').filter({ hasText: 'ops-daily' });
  const run = async (version: number) => {
    await openMenu(page, '/platform/reports');
    await expect(row).toContainText('使用本地发布状态', { timeout: 3200 });
    const local = (await row.innerText()).match(/版本 ID (\d+)/)?.[1];
    expect(local).toBeDefined();
    expect(local).not.toBe(candidate);
    if (version === 1) expect(local).toBe('1');
    await row.getByRole('button', { name: '运行', exact: true }).click();
    await expect(main.getByRole('button', { name: '运行报表' })).toBeEnabled();
    await expect(main.getByText('按当前租户的发布策略运行')).toBeHidden();
    await main.getByRole('button', { name: '运行报表' }).click();
    await expect(main.locator('.spreadsheet-viewer-meta')).toContainText('版本 ' + version + '（ID ' + local + '）');
    await main.getByRole('button', { name: '返回报表列表' }).click();
  };
  await run(4);
  await row.getByRole('link', { name: '发布中心' }).click();
  await main.getByText('应用历史 · 1 次').click();
  await main.getByText('预览撤回').click();
  await dialog.getByLabel('操作原因').fill('恢复本地原版');
  await dialog.getByRole('button', { name: '确认撤回' }).click();
  await expect(main).toContainText('正式应用已撤回');
  await run(1);
});

test('正式应用后再次安装同一报表，先使用本地版本，新灰度必须保存后才可激活', async ({ consolePage: page }) => {
  const { main, dialog } = await install(page);
  await main.getByRole('tab', { name: '正式应用' }).click();
  await main.getByText('预览正式应用').click();
  await dialog.getByLabel('操作原因').fill('本地稳定运行');
  await confirmReplacements(dialog);
  await dialog.getByRole('button', { name: '应用为本地稳定版本' }).click();
  await expect(main).toContainText('已应用资源 · 2 项');
  await openMenu(page, '/platform/metadata-releases');
  await main.getByText('查看并推送', { exact: true }).click();
  await choose(page, dialog.getByRole('combobox', { name: '已登记目标' }), 'test · demo');
  await dialog.getByText('推送已保存发布包').click();
  await expect(dialog).toContainText('安装 ID：2');
  await dialog.getByText('关闭', { exact: true }).last().click();
  const history = main.locator('.ant-card').filter({ hasText: '目标安装记录' }).last();
  await history.getByText('刷新').click();
  await history.getByRole('row').filter({ hasText: '已接收' }).getByText('查看', { exact: true }).click();
  await expect(page).toHaveURL(/installations\/2$/);
  await main.getByText('保存并检查', { exact: true }).click();
  await main.getByText('开始安装', { exact: true }).click();
  await main.getByRole('tab', { name: '验证与放量' }).click();
  await main.getByText('配置灰度规则', { exact: true }).click();
  const activate = main.getByRole('button', { name: '激活已保存规则' });
  await expect(activate).toBeDisabled({ timeout: 2500 });
  await expect(main).toContainText('使用本地发布版本 · 修订 1');
  await main.getByText('解释当前上下文', { exact: true }).click();
  const decision = main.locator('.ant-descriptions').filter({ hasText: '实际命中版本' });
  await expect(decision).toContainText('当前发布版本');
  await main.getByRole('button', { name: '策略修订', exact: true }).click();
  const native = main.getByRole('row').filter({ hasText: '本地发布版本' });
  await expect(native).toContainText('正式应用记录');
  await expect(native.getByRole('button', { name: '回滚至此规则' })).toHaveCount(0);
  const stable = await decision.locator('.ant-descriptions-item-content').first().innerText();
  await main.getByLabel('稳定版本', { exact: true }).fill(stable);
  await main.getByLabel('分桶标识', { exact: true }).fill('second-round');
  await main.getByLabel('变更说明').fill('第二次分批上线');
  await main.getByText('保存草稿', { exact: true }).click();
  await expect(main).toContainText('已保存修订 2');
  await expect(main.getByLabel('分桶标识', { exact: true })).toBeDisabled();
  await expect(activate).toBeEnabled();
  const candidate = await main.getByLabel('规则 1 目标版本 1').inputValue();
  await activate.click();
  await page
    .locator('.ant-popconfirm:visible')
    .filter({ hasText: '激活已保存规则，' })
    .getByText('确定', { exact: true })
    .click();
  await expect(main).toContainText('已激活 · 修订 3');
  await main.getByText('解释当前上下文', { exact: true }).click();
  await expect(decision).toContainText('实际命中版本' + candidate);
  await expect(decision).toContainText('命中灰度候选版本');
});

test('候选审核可核对实际 SQL、目标源及修订，复制被拒可手动选择并重试，关闭重开内容一致', async ({
  consolePage: page
}) => {
  const { main, dialog } = await submitQuery(page);
  const copy = await mockClipboard(page, true);
  const label = '目标候选内容与绑定';
  await dialog.getByRole('button', { name: '复制' + label }).click();
  const manual = dialog.getByRole('textbox', { name: label, exact: true });
  await expect(manual).toHaveAttribute('readonly', '');
  const source = await manual.inputValue();
  const { content, target } = JSON.parse(source);
  expect(content).toMatchObject({
    parent: { resourceCode: 'sales_daily_query', enabled: true },
    sourceRevision: 1,
    dataSource: { resourceCode: 'current', scope: 'APP' },
    securityContract: { enforcementMode: 'SQL_GUARD' }
  });
  expect(content.sql).toContain('public.sales');
  expect(JSON.parse(content.outputSchemaJson)).toContainEqual(expect.objectContaining({ name: 'region' }));
  expect(JSON.parse(content.parameterSchemaJson)).toHaveProperty('properties');
  expect(target).toMatchObject({
    owner: { scope: 'APP', tenantId: null },
    versionId: '601',
    configurationRevisionId: expect.stringMatching(/^\d+$/),
    connectionSnapshotDigest: expect.stringMatching(/^[a-f0-9]{64}$/),
    currentReference: true
  });
  expect(source).not.toMatch(/credentialId|connectionConfig|configRef|password/i);
  await copy(dialog, '复制' + label, source);
  await expect(manual).toBeHidden();
  for (const field of ['候选版本', '审核对象摘要']) {
    const value = await dialog
      .locator('.ant-descriptions-item-content')
      .filter({ has: page.getByRole('button', { name: '复制' + field }) })
      .innerText();
    expect(value).toMatch(field === '候选版本' ? /^\d+$/ : /^[a-f0-9]{64}$/);
    await copy(dialog, '复制' + field, value);
  }
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  const review = main.getByRole('button', { name: '查看并审核' });
  await expect(review).toBeFocused();
  await review.press('Enter');
  await expect(dialog).toContainText('待审核');
  await copy(dialog, '复制' + label, source);
});

for (const [type, code] of [
  ['数据源', 'current'],
  ['交换模板', 'orders_import'],
  ['交换模板', 'sales_export']
]) {
  test(type + '候选审核展示已冻结定义和实际目标绑定 · ' + code, async ({ consolePage: page }) => {
    const { dialog, configurationRevisionId } = await submitExchangeCandidate(page, type, code);
    await mockClipboard(page);
    await dialog.getByRole('button', { name: '复制目标候选内容与绑定' }).click();
    const source = await page.evaluate(() => navigator.clipboard.readText());
    const { content, target } = JSON.parse(source);
    expect(content.parent).toEqual({ resourceCode: code, enabled: true });
    expect(source).not.toMatch(/password|credentialId|configRef|connectionConfig|apiKey/i);
    if (code === 'current') {
      expect(content.databaseType).toBe('POSTGRESQL');
      expect(JSON.parse(content.resourcePolicyJson).schemas).toContain('public');
      expect(target).toMatchObject({ owner: { scope: 'APP' }, configurationRevisionId, versionId: '601' });
    } else if (code === 'orders_import') {
      expect(content).toMatchObject({
        direction: 'IMPORT',
        attachmentLogicalKey: 'workbook',
        importHandlerCode: 'orders'
      });
      expect(JSON.parse(content.definitionJson).headers).toEqual(['订单号', '数量']);
      expect(target.handler.code).toBe('orders');
      expect(target.query).toBeNull();
      expect(target.workbook.filename).toBe('orders_import-v1.xlsx');
      expect(target.workbook.sizeBytes).toBeGreaterThan(0);
      expect(target.workbook.checksumSha256).toMatch(/^[a-f0-9]{64}$/);
    } else {
      expect(content).toMatchObject({ direction: 'EXPORT', query: { resourceCode: 'sales_region_query' } });
      expect(target.query.bindingDigest).toMatch(/^[a-f0-9]{64}$/);
      expect(target.handler).toBeNull();
      expect(target.workbook).toBeNull();
    }
  });
}

test('灰度按租户列表匹配，改单值清空歧义，重新选择后可保存、解释并恢复编辑', async ({ consolePage: page }) => {
  const { main, text, save, reason, activate, explain, decision } = await routingEditor(page);
  const field = (name: string) => main.getByRole('combobox', { name, exact: true });
  const bucket = field('分桶维度');
  await expect(bucket).toBeEnabled();
  await choose(page, bucket, '租户');
  await text('添加条件').last().click();
  await choose(page, field('匹配维度'), '租户');
  const operator = field('比较方式');
  const tenant = field('匹配租户');
  const selection = main.locator('.ant-select').filter({ has: page.getByRole('combobox', { name: '匹配租户' }) });
  const selectTenant = async (name: string) => {
    await tenant.click();
    await tenant.fill(name);
    await page
      .locator('.ant-select-dropdown:visible')
      .getByText(new RegExp('^' + name + ' ·'))
      .click();
    await expect(selection).toContainText(name + ' ·');
    if ((await tenant.getAttribute('aria-expanded')) === 'true') await tenant.press('Escape');
  };
  await selectTenant('研发租户');
  await choose(page, operator, '属于列表');
  await expect(selection).toContainText('研发租户 ·');
  await selectTenant('演示租户');
  await expect(selection).toContainText('研发租户 ·');
  await choose(page, operator, '等于');
  await expect(selection).not.toContainText(/研发租户|演示租户/);
  await reason.fill('验证切换到单租户');
  await save.click();
  await expect(text('请选择匹配值')).toBeVisible();
  await expect(tenant).toBeFocused();
  await selectTenant('研发租户');
  await expect(text('请选择匹配值')).toBeHidden();
  await choose(page, operator, '属于列表');
  await selectTenant('演示租户');
  await text('配置健康观测').click();
  await text('超限暂停').click();
  await text('超限撤回候选').click();
  await expect(text('超限暂停')).toBeVisible();
  await activate(1);
  await expect(bucket).toBeDisabled();
  await expect(selection).toContainText('研发租户 ·');
  await expect(selection).toContainText('演示租户 ·');
  await expect(text('超限暂停')).toBeVisible();
  await explain.click();
  await expect(decision).toContainText('命中灰度候选版本');
  await selection
    .locator('.ant-select-selection-item')
    .filter({ hasText: '演示租户' })
    .locator('.ant-select-selection-item-remove')
    .click();
  await expect(selection).not.toContainText('演示租户');
  await expect(decision).toBeHidden();
  await choose(page, operator, '等于');
  await expect(selection).toContainText('研发租户 ·');
  await activate(3);
  await explain.click();
  await expect(decision).toContainText('命中原因稳定版本');
});

test('正式应用、撤回后刷新较慢或中断，结果和已展开的历史不消失，也不抢走新焦点', async ({ consolePage: page }) => {
  const { main, dialog } = await installWithOriginalBinding(page);
  const endpoint = /\/metadata-releases\/installations\/1\/activation-context$/;
  const result = main.getByRole('tab', { name: '发布结果' });
  const panel = main.locator('.metadata-application-panel');
  const revert = panel.getByRole('button', { name: '预览撤回' });
  await panel.getByText('预览正式应用').click();
  await dialog.getByLabel('操作原因').fill('准备回查历史');
  const release = await holdRequest(page, endpoint, 'GET');
  await dialog.getByRole('button', { name: '应用为本地稳定版本', exact: true }).click();
  await expect(dialog).toBeHidden();
  await expect(result).toBeFocused({ timeout: 3000 });
  const first = panel.getByText('应用历史 · 1 次', { exact: true });
  await first.click();
  await expect(revert).toBeVisible();
  await revert.focus();
  await release();
  await expect(main).toContainText('本次发布已完成');
  await expect(revert).toBeFocused();
  await revert.press('Enter');
  await dialog.getByLabel('操作原因').fill('状态回读暂时不可用');
  await interrupt(page, endpoint, 'send', 'GET');
  await dialog.getByRole('button', { name: '确认撤回' }).click();
  await expect(dialog).toBeHidden();
  await expect(result).toBeFocused();
  await expect(main).toContainText('本次应用已撤回');
  await expect(main).toContainText('发布操作已完成，状态刷新失败');
  const history = panel.getByText('应用历史 · 2 次', { exact: true });
  await history.click();
  const rows = panel.locator('details[open] tr[data-row-key]');
  await expect(rows).toHaveCount(2);
  await expect(rows.first()).toContainText('状态回读暂时不可用');
  await main.getByRole('button', { name: '重试刷新发布状态' }).click();
  await expect(main).not.toContainText('状态刷新失败');
  await expect(rows).toHaveCount(2);
  await expect(revert).toBeHidden();
  await expect(main).toContainText('本次应用已撤回');
});

for (const width of [390, 657]) {
  test('窄屏鼠标推送回执可见，关闭抽屉后焦点入口仍在视口内 · ' + width, async ({ consolePage: page }) => {
    await page.setViewportSize({ width, height: width === 657 ? 989 : 812 });
    await page.getByRole('button', { name: '打开导航', exact: true }).click();
    await page.getByRole('textbox', { name: '搜索导航' }).fill('元数据发布');
    await page.getByRole('menuitem', { name: '元数据发布', exact: true }).click();
    const main = page.locator('main'),
      dialog = page.getByRole('dialog').last();
    await expect(dialog).toBeHidden();
    const open = main.getByRole('button', { name: '创建跨环境发布' });
    await open.click();
    const field = (name: string) => dialog.getByRole('combobox', { name, exact: true });
    await choose(page, field('资源类型'), '平台 Query');
    await choose(page, field('资源'), 'sales_daily_query (sales_daily_query)');
    await chooseRevision(page, field('已发布版本'), 1);
    await dialog.getByText('生成发布包并检查依赖').click();
    await choose(page, field('已登记目标'), 'test · demo');
    await dialog.getByRole('button', { name: '推送到目标' }).click();
    const receipt = dialog.getByRole('status', { name: /目标已接收，安装 ID：2/ });
    await expect(receipt).toBeVisible();
    await expect.soft(receipt).toBeFocused({ timeout: 2000 });
    await expect.soft(receipt).toBeInViewport({ ratio: 1, timeout: 2000 });
    await dialog.getByRole('button', { name: '关闭' }).last().click();
    await expect(dialog).toBeHidden();
    await expect(open).toBeFocused();
    await expect(open).toBeInViewport({ ratio: 1, timeout: 2500 });
  });
}

test('已保存发布包推送期间可核对摘要，延迟回执不抢焦点，关闭后回到原记录', async ({ consolePage: page }) => {
  const { main, dialog } = await releases(page);
  const open = main.getByRole('row').filter({ hasText: 'ops-daily' }).getByRole('button', { name: '查看并推送' });
  await open.click();
  await choose(page, dialog.getByRole('combobox', { name: '已登记目标' }), 'test · demo');
  const release = await holdRequest(page, /\/metadata-releases\/bundles\/1\/push$/, 'POST');
  await dialog.getByRole('button', { name: '推送已保存发布包' }).click();
  const digest = dialog.getByRole('button', { name: '复制不可变摘要' });
  await digest.focus();
  await expect(digest).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(dialog).toBeVisible();
  await release();
  await expect(dialog.getByRole('status', { name: /目标已接收，安装 ID：2/ })).toBeVisible();
  await expect(digest).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(open).toBeFocused();
  await expect(open).toBeInViewport();
});

async function openAppKeys(page: Page) {
  await openMenu(page, '/platform/credentials');
  await page.getByRole('tab', { name: 'App 凭据' }).click();
  const panel = page.getByRole('tabpanel', { name: 'App 凭据' });
  await expect(panel.getByRole('button', { name: '创建凭据', exact: true })).toBeVisible();
  return panel;
}

test('发布目标显示 App 凭据的新名称，禁止直接替换固定版本，换绑后原凭据可轮换', async ({ consolePage: page }) => {
  const keys = await openAppKeys(page);
  await keys.getByRole('button', { name: '演示 API_KEY', exact: true }).click();
  await page.getByRole('button', { name: '修改名称' }).click();
  const rename = page.getByRole('dialog').filter({ hasText: '修改凭据名称' });
  await rename.getByLabel('凭据名称').fill('测试环境专用');
  await rename.getByText('保存名称').click();
  const detail = page.getByRole('dialog', { name: '测试环境专用' });
  await detail.getByRole('button', { name: '关闭', exact: true }).last().click();
  await expect(detail).toBeHidden();
  const edit = page.getByRole('dialog', { name: '整体替换材料' });
  const key = edit.getByLabel('API Key', { exact: true });
  const rotate = async () => {
    await keys.getByRole('row').filter({ hasText: '测试环境专用' }).getByText('替换材料').click();
    await key.fill('mock-only');
    await edit.getByRole('button', { name: '保存', exact: true }).click();
  };
  await rotate();
  await expect(edit).toContainText('当前材料版本仍被资源固定引用');
  await expect(key).toHaveValue('mock-only');
  await edit.getByText('取消', { exact: true }).click();
  await page.getByText('放弃修改', { exact: true }).click();
  await expect(edit).toBeHidden();
  const { main, dialog } = await releases(page);
  const target = main.getByRole('row').filter({ hasText: 'testing' });
  await expect(target).toContainText('测试环境专用 · v1');
  await target.getByRole('button', { name: '替换 API Key' }).click();
  await choose(page, dialog.getByRole('combobox', { name: '新 App API Key' }), '验收环境 API Key · API_KEY');
  await dialog.getByText('验证并替换').click();
  await expect(target).toContainText('验收环境 API Key · v1');
  await openAppKeys(page);
  await rotate();
  await expect(edit).toBeHidden();
  await keys.getByRole('button', { name: '测试环境专用', exact: true }).click();
  await detail.getByRole('tab', { name: '动作历史' }).click();
  const history = detail.getByRole('tabpanel');
  await expect(history).toHaveText(/CREATE.*RENAME.*ROTATE/);
  await expect(history.getByRole('article', { name: /ROTATE/ })).toHaveCount(1);
});

for (const action of ['换绑', '推送']) {
  test(
    'App 凭据恰好到期时重新检查发布目标' + action + '，保留原目标，改用有效凭据可完成',
    async ({ consolePage: page }) => {
      const keys = await openAppKeys(page);
      const expiry = Date.now() + 60000;
      await page.clock.setFixedTime(expiry - 60000);
      await keys.getByRole('button', { name: '创建凭据', exact: true }).click();
      const create = page.getByRole('dialog', { name: '创建凭据' });
      await create.getByLabel('凭据编码').fill('expiring-target');
      await create.getByLabel('名称', { exact: true }).fill('限时发布');
      await choose(page, create.getByRole('combobox', { name: '材料类型' }), 'API Key');
      await create.getByLabel('API Key', { exact: true }).fill('mock-target');
      await create.getByLabel('材料到期时间', { exact: true }).fill(new Date(expiry).toISOString());
      await create.getByText('保存', { exact: true }).click();
      await expect(create).toBeHidden();
      const { main, dialog } = await releases(page);
      const target = main.getByRole('row').filter({ hasText: 'testing' });
      const replace = target.getByRole('button', { name: '替换 API Key' });
      const picker = dialog.getByRole('combobox', { name: '新 App API Key' });
      const submit = dialog.getByText('验证并替换');
      const push = async () => {
        await main
          .getByRole('row')
          .filter({ hasText: 'ops-daily' })
          .getByRole('button', { name: '查看并推送' })
          .click();
        await choose(page, dialog.getByRole('combobox', { name: '已登记目标' }), 'test · demo');
        await dialog.getByRole('button', { name: '推送已保存发布包' }).click();
      };
      await page.clock.setFixedTime(expiry - 1);
      await replace.click();
      await choose(page, picker, '限时发布 · API_KEY');
      if (action === '换绑') {
        await page.clock.setFixedTime(expiry);
        await submit.click();
        await expect(dialog).toContainText('当前凭据已停用或过期，请重新选择');
        await expect(picker).toBeFocused();
        await expect(target).toContainText('演示 API_KEY · v1');
      } else {
        await submit.click();
        await expect(target).toContainText('限时发布 · v1');
        await page.clock.setFixedTime(expiry);
        await push();
        await expect(dialog).toContainText('发布目标的 App 凭据不可用');
        await expect(dialog).not.toContainText('目标已接收');
        await page.keyboard.press('Escape');
        await expect(dialog).toBeHidden();
        await expect(target).toContainText('限时发布 · v1');
        await replace.click();
      }
      await choose(page, picker, '验收环境 API Key · API_KEY');
      await submit.click();
      await expect(target).toContainText('验收环境 API Key · v1');
      await push();
      await expect(dialog).toContainText('目标已接收，安装 ID：2');
    }
  );
}

test('消息推送后本地改版，应用包内旧模板生成新版本，撤回归档安装版并恢复改版内容', async ({ consolePage: page }) => {
  const code = 'task-notice';
  const view = page.locator('main');
  const template = view.getByRole('row').filter({ hasText: code });
  async function templates() {
    await openMenu(page, '/platform/messages');
    await view.getByRole('tab', { name: '消息模板' }).click();
    await choose(page, view.getByRole('combobox', { name: '消息元数据作用域' }), '当前应用');
  }
  const { main, dialog } = await previewRelease(page, '消息模板', '任务状态通知', code, 1, async () => {
    await templates();
    await template.getByText('新建下一版').click();
    const editor = page.getByRole('dialog', { name: /新建下一版模板/ });
    await editor.getByLabel('模板名称').fill('应用任务完成提醒');
    await editor.getByLabel('正文模板').fill('应用新版任务结果');
    await editor.getByText('保存', { exact: true }).click();
    await expect(editor).toBeHidden();
    await template.getByText('发布', { exact: true }).click();
    await expect(template).toContainText('已发布');
    await expect(template).toContainText('v2');
    await releases(page);
  });
  await expect(dialog).toContainText('替换当前版本');
  await dialog.getByLabel('操作原因').fill('恢复打包时的通知内容');
  const apply = dialog.getByRole('button', { name: '应用为本地稳定版本' });
  await expect(apply).toBeDisabled();
  await dialog.getByRole('checkbox', { name: '确认替换 ' + code }).check();
  await apply.click();
  await main.getByRole('link', { name: '管理 ' + code }).click();
  await expect(template).toContainText('任务状态通知');
  await expect(template).toContainText('v3');
  await template.getByText('版本历史').click();
  const version = (n: number) => dialog.getByRole('button', { name: '查看版本 ' + n, exact: true });
  await expect(version(3)).toContainText('已发布');
  await expect(dialog).toContainText('任务状态已更新');
  await version(2).click();
  await expect(dialog).toContainText('应用新版任务结果');
  await page.keyboard.press('Escape');
  await expect(template.getByRole('button', { name: '版本历史' })).toBeFocused();
  await page.goBack();
  await main.getByText('应用历史 · 1 次').click();
  await main.getByText('预览撤回').click();
  await expect(dialog).toContainText('恢复原状态');
  await dialog.getByLabel('操作原因').fill('恢复应用新版任务结果');
  await dialog.getByRole('button', { name: '确认撤回' }).click();
  await expect(main).toContainText('已撤回');
  await templates();
  await expect(template).toContainText('应用任务完成提醒');
  await template.getByText('版本历史').click();
  await expect(version(3)).toContainText('已归档');
  await expect(version(2)).toContainText('已发布');
  await version(2).click();
  await expect(dialog).toContainText('应用新版任务结果');
});

test('应用旧规则切换生效版本，保留未发布草稿，撤回后恢复原选择', async ({ consolePage: page }) => {
  const code = 'task-completion';
  const view = page.locator('main');
  const rule = view.getByRole('row').filter({ hasText: code });
  const drawer = page.getByRole('dialog').last();
  const history = rule.getByRole('button', { name: '版本与发布' });
  const version = (n: number) => drawer.getByRole('button', { name: '查看版本 ' + n, exact: true });
  async function openRules() {
    await openMenu(page, '/platform/messages');
    await view.getByRole('tab', { name: '事件规则' }).click();
    await choose(page, view.getByRole('combobox', { name: '消息元数据作用域' }), '当前应用');
  }
  async function edit(name: string) {
    await rule.getByRole('button', { name: '编辑', exact: true }).click();
    await drawer.getByRole('textbox', { name: /规则名称/ }).fill(name);
    await drawer.getByRole('button', { name: '保存草稿' }).click();
    await expect(drawer).toBeHidden();
    await expect(rule).toContainText(name);
  }
  const { main, dialog } = await previewRelease(page, '消息事件规则', '任务完成提醒', code, 1, async () => {
    await openRules();
    await edit('第二版提醒');
    await history.click();
    await drawer.getByRole('button', { name: '发布', exact: true }).click();
    await drawer.getByRole('textbox', { name: '操作原因' }).fill('启用第二版提醒');
    await drawer.getByRole('button', { name: '确认发布' }).click();
    await expect(version(2)).toContainText('当前生效');
    await page.keyboard.press('Escape');
    await expect(history).toBeFocused();
    await edit('待审第三版提醒');
    await releases(page);
  });
  await expect(dialog).toContainText('替换当前版本');
  await expect(dialog.getByText('复用已有版本', { exact: true })).toHaveCount(1);
  await dialog.getByLabel('操作原因').fill('检查草稿和生效规则分离');
  await dialog.getByRole('checkbox', { name: '确认替换 ' + code }).check();
  await dialog.getByRole('button', { name: '应用为本地稳定版本' }).click();
  await main.getByRole('link', { name: '管理 ' + code }).click();
  await expect(rule).toContainText('待审第三版提醒');
  await history.click();
  await expect(version(4)).toContainText('当前生效');
  await version(4).click();
  await expect(drawer).toContainText('任务完成提醒');
  await version(3).click();
  await expect(drawer).toContainText('待审第三版提醒');
  await expect(drawer.getByRole('button', { name: '发布', exact: true })).toBeEnabled();
  await page.keyboard.press('Escape');
  await expect(history).toBeFocused();
  await page.goBack();
  await main.getByText('应用历史 · 1 次').click();
  await main.getByText('预览撤回').click();
  await dialog.getByLabel('操作原因').fill('恢复第二版提醒');
  await dialog.getByRole('button', { name: '确认撤回' }).click();
  await expect(main).toContainText('已撤回');
  await openRules();
  await expect(rule).toContainText('待审第三版提醒');
  await history.click();
  await expect(version(2)).toContainText('当前生效');
  await version(2).click();
  await expect(drawer).toContainText('第二版提醒');
  await version(3).click();
  await expect(drawer.getByRole('button', { name: '发布', exact: true })).toBeEnabled();
});

test('Agent 策略打包后调整调用上限，应用与撤回各新增一版，策略历史展示实际限额', async ({ consolePage: page }) => {
  const view = page.locator('main');
  const app = view.locator('tr[data-row-key]:visible').filter({ hasText: 'APP' });
  const { main, dialog } = await previewRelease(page, 'Agent 治理策略', 'RUNTIME', 'RUNTIME', 1, async () => {
    await openMenu(page, '/platform/agents');
    await view.getByRole('tab', { name: '策略与用量' }).click();
    await app.getByText('编辑').click();
    const drawer = page.getByRole('dialog').last();
    await drawer.getByRole('button', { name: '下一步' }).click();
    await drawer.locator('#maxToolCalls').fill('17');
    await drawer.getByRole('button', { name: '完成', exact: true }).click();
    await expect(drawer).toBeHidden();
    await expect(app).toContainText('17');
    await releases(page);
  });
  await expect(dialog).toContainText('替换当前版本');
  await dialog.getByLabel('操作原因').fill('恢复策略包中的版本');
  await dialog.getByRole('checkbox', { name: '确认替换 RUNTIME' }).check();
  await dialog.getByRole('button', { name: '应用为本地稳定版本' }).click();
  await main.getByRole('link', { name: '管理 RUNTIME' }).click();
  await expect(app).toContainText('24');
  const history = app.getByRole('button', { name: '版本历史' });
  const version = (n: number) => dialog.getByRole('button', { name: '查看版本 ' + n, exact: true });
  await history.click();
  await expect(version(3)).toContainText('当前生效');
  await expect(version(2)).toContainText('已退役');
  await page.keyboard.press('Escape');
  await expect(history).toBeFocused();
  await page.goBack();
  await main.getByText('应用历史 · 1 次').click();
  await main.getByText('预览撤回').click();
  await dialog.getByLabel('操作原因').fill('恢复目标应用的上限');
  await dialog.getByRole('button', { name: '确认撤回' }).click();
  await expect(main).toContainText('已撤回');
  await openMenu(page, '/platform/agents');
  await main.getByRole('tab', { name: '策略与用量' }).click();
  await expect(app).toContainText('17');
  await history.click();
  await expect(version(4)).toContainText('当前生效');
  await expect(version(3)).toContainText('已退役');
  await expect(dialog).toContainText('4 条记录');
});

for (const [scope, kind, name, nativeCode, id] of [
  ['能力版本', 'CAPABILITY', 'Agent 能力', 'document.lookup', '9101'],
  ['Agent Release', 'AGENT_RELEASE', 'Agent 发布版本', 'document-reviewer', '101']
]) {
  test('目标策略按租户和版本绑定到实际' + name + '并复用', async ({ consolePage: page }) => {
    const { main, section, find, action } = await resources(page, '策略与用量');
    await main.getByText('新建策略', { exact: true }).click();
    const select = (name: string, label: string) =>
      choose(page, section.getByRole('combobox', { name, exact: true }), label);
    await choose(page, section.getByRole('combobox', { name: '策略范围' }), scope);
    if (scope === '能力版本') await select(scope, nativeCode + ' / v1');
    else {
      await select('Agent Definition', '资料核对助手 (document-reviewer)');
      await select('Release', '101 / #1');
    }
    await action('下一步').click();
    await section.getByLabel('最大模型轮次').fill('8');
    await action('完成').click();
    await expect(section).toBeHidden();
    const policy = find(kind).filter({ hasText: id });
    await expect(policy).toBeVisible();
    const code = 'RUNTIME:' + kind + ':APP:' + nativeCode + ':1';
    const { history, dialog } = await pushRelease(page, 'Agent 治理策略', code, code, 1, '当前租户');
    await history.getByText('刷新').click();
    await history.getByRole('row').filter({ hasText: code }).getByText('查看').click();
    const check = main.getByRole('button', { name: '重新预检' });
    await check.click();
    await expect(main).toContainText('待处理依赖 · ' + name);
    await expect(main).toContainText('待处理依赖 · 目标租户');
    await bindTarget(page, /^owner:tenant:/, '演示租户');
    await check.click();
    await expect(main.getByRole('button', { name: '开始安装' })).toBeDisabled();
    await bindTarget(page, /^agent\.policy\.target\./, nativeCode + ' / 1');
    await check.click();
    await main.getByRole('button', { name: '开始安装' }).click();
    await main.getByRole('tab', { name: '正式应用' }).click();
    await main.getByText('预览正式应用').click();
    await expect(dialog).toContainText('复用已有版本');
    await dialog.getByLabel('操作原因').fill('核对目标策略');
    await dialog.getByRole('button', { name: '应用为本地稳定版本' }).click();
    await main.getByRole('link', { name: '管理 ' + code }).click();
    await policy.getByRole('button', { name: '版本历史' }).click();
    await expect(dialog).toContainText(kind + ':' + id + ':RUNTIME');
    await expect(dialog).toContainText('1 条记录');
  });
}

test('发布选择器按名称检索，翻到旧版本后保留精确修订，草稿不会进入发布包', async ({ consolePage: page }) => {
  await switchTenant(page, '研发租户');
  const { main, dialog } = await releases(page);
  await main.getByText('创建跨环境发布').click();
  const field = (name: string) => dialog.getByRole('combobox', { name, exact: true });
  await chooseReleaseType(page, dialog, '消息模板');
  await choose(page, field('资源归属'), '当前租户');
  const resource = field('资源');
  await resource.press('ArrowDown');
  const list = await selectMenu(page, resource);
  const more = list.getByRole('button', { name: '加载更多资源' });
  await expect(more).toBeVisible();
  await more.click();
  await expect(more).toBeHidden();
  await resource.fill('备份恢复');
  await list.getByTitle('备份恢复通知 (task-restore)', { exact: true }).click();
  const version = field('已发布版本');
  await version.press('ArrowDown');
  const revisions = await selectMenu(page, version);
  await expect(revisions.getByTitle(/^修订 22 ·/)).toHaveCount(0);
  await expect(revisions.getByTitle('修订 21 · 17921')).toBeVisible();
  const load = revisions.getByRole('button', { name: '加载更多版本' });
  await load.click();
  await expect(load).toBeHidden();
  const first = revisions.getByTitle('修订 1 · 17901', { exact: true });
  for (let i = 0; i < 23 && !(await first.count()); i++) await version.press('ArrowDown');
  await first.click();
  await expect(dialog).toContainText('修订 1 · 17901');
  await resource.press('ArrowDown');
  await resource.fill('导入');
  await expect((await selectMenu(page, resource)).getByTitle('文件导入通知 (task-import)')).toBeVisible();
  await resource.press('Escape');
  await expect(dialog).toContainText('修订 1 · 17901');
  await dialog.getByText('生成发布包并检查依赖').click();
  const row = dialog.getByRole('row').filter({ hasText: 'task-restore' });
  await expect(row).toContainText('MESSAGE_TEMPLATE · 1');
  await expect(row).toContainText('TENANT');
  await expect(row).toContainText('邮件通道');
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(main.getByRole('button', { name: '创建跨环境发布' })).toBeFocused();
});

test('Skill 安装与撤回同步更新版本、正文和退役记录', async ({ consolePage: page }) => {
  const code = 'review-checklist';
  const { main, find, section, field, action } = await resources(page);
  const item = find(code);
  const contents = item.getByRole('button', { name: '版本与正文' });
  const version = section.getByRole('combobox', { name: '查看 Skill 版本' });
  await item.getByRole('button', { name: '新建 Release' }).click();
  await field('body').fill('按第二版要求逐项核对并记录差异。');
  await action('完成').click();
  await expect(section).toBeHidden();
  await contents.click();
  await action('发布所选版本').click();
  await expect(section).toContainText('r2 · 已发布');
  await action('关闭').first().click();
  await expect(contents).toBeFocused();
  const { dialog } = await previewRelease(page, 'Agent 技能版本', '资料核对清单', code);
  await expect(dialog).toContainText('替换当前版本');
  await dialog.getByLabel('操作原因').fill('使用最初的核对步骤');
  await dialog.getByRole('checkbox', { name: '确认替换 ' + code }).check();
  await dialog.getByRole('button', { name: '应用为本地稳定版本' }).click();
  await main.getByRole('link', { name: '管理 ' + code }).click();
  await contents.click();
  await expect(section).toContainText('r3 · 已发布');
  await expect(section).toContainText('先核对名称、来源和生效日期');
  await page.keyboard.press('Escape');
  await expect(contents).toBeFocused();
  await page.goBack();
  await main.getByText('应用历史 · 1 次').click();
  await main.getByText('预览撤回').click();
  await dialog.getByLabel('操作原因').fill('恢复第二版核对步骤');
  await dialog.getByRole('button', { name: '确认撤回' }).click();
  await expect(main).toContainText('已撤回');
  await openMenu(page, '/platform/agents');
  await main.getByRole('tab', { name: 'Skill 与 MCP' }).click();
  await contents.click();
  await expect(section).toContainText('r4 · 已发布');
  await expect(section).toContainText('按第二版要求逐项核对并记录差异。');
  await choose(page, version, 'r3 · 已退役');
  await expect(section).toContainText('先核对名称、来源和生效日期');
  await expect(action('停用所选版本')).toBeDisabled();
});

for (const [scenario, replace, external] of [
  ['复用并保留各自作用域和正文', false, false],
  ['替换并整包撤回', true, false],
  ['整包撤回时仍检查外部占用', true, true]
] as const)
  test('租户 Skill 打包同版号的两个依赖，绑定必需权限后' + scenario, async ({ consolePage: page }) => {
    const code = 'dept-check';
    const { main, find, section, field, action } = await resources(page);
    await main.getByText('创建 Skill', { exact: true }).click();
    await field('code').fill(code);
    await field('name').fill('部门复核清单');
    await action('下一步').click();
    await field('body').fill('核对提交内容和票据。');
    for (const [index, skill] of [
      [1, 'review-checklist'],
      [2, 'office-8']
    ] as const) {
      await action('添加 Skill').click();
      await choose(page, section.getByRole('combobox', { name: 'Skill ' + index, exact: true }), skill, skill);
      await choose(page, section.getByRole('combobox', { name: 'Skill 版本 ' + index, exact: true }), 'r1');
    }
    const permission = section.getByRole('combobox', { name: '必需权限' });
    await permission.fill('agent:definition:read');
    await permission.press('Enter');
    await permission.press('Escape');
    await action('完成').click();
    await expect(section).toBeHidden();
    await find(code).getByText('版本与正文').click();
    await action('发布所选版本').click();
    await expect(section).toContainText('r1 · 已发布');
    await action('关闭').first().click();
    if (replace) {
      const shared = find('review-checklist');
      await shared.getByRole('button', { name: '新建 Release' }).click();
      await field('body').fill('核对第二版提交信息。');
      await action('完成').click();
      await expect(section).toBeHidden();
      await shared.getByText('版本与正文').click();
      await action('发布所选版本').click();
      await expect(section).toContainText('r2 · 已发布');
      await action('关闭').first().click();
      await expect(section).toBeHidden();
    }
    const { history, dialog } = await pushRelease(page, 'Agent 技能版本', '部门复核清单', code, 1, '当前租户');
    await history.getByText('刷新').click();
    await history.getByRole('row').filter({ hasText: code }).getByText('查看').click();
    const check = main.getByRole('button', { name: '重新预检' });
    await check.click();
    await expect(main).toContainText('待处理依赖 · Skill 权限 1');
    await bindTarget(page, /^agent\.skill\.permission\.0\./, 'agent:definition:read');
    await bindTarget(page, /^owner:tenant:/, '演示租户');
    await check.click();
    await main.getByRole('button', { name: '开始安装' }).click();
    await main.getByRole('tab', { name: '正式应用' }).click();
    await main.getByText('预览正式应用').click();
    await expect(dialog.getByText('复用已有版本', { exact: true })).toHaveCount(replace ? 1 : 3);
    if (replace)
      for (const name of [code, 'review-checklist'])
        await dialog.getByRole('checkbox', { name: '确认替换 ' + name }).check();
    await dialog.getByLabel('操作原因').fill('核对部门清单引用');
    await dialog.getByRole('button', { name: '应用为本地稳定版本' }).click();
    for (const name of [code, 'review-checklist', 'office-8'])
      await expect(main.getByRole('link', { name: '管理 ' + name })).toBeVisible();
    await main.getByRole('link', { name: '管理 ' + code }).click();
    await find(code).getByText('版本与正文').click();
    await expect(section).toContainText('核对提交内容和票据。');
    await expect(section).toContainText('review-checklist');
    await expect(section).toContainText('office-8');
    if (!replace) return;
    await expect(section).toContainText('r2 · 已发布');
    await expect(section).toContainText(/"skillCode": "review-checklist",\s*"releaseNo": 3/);
    await expect(section).toContainText(/"skillCode": "office-8",\s*"releaseNo": 1/);
    await page.keyboard.press('Escape');
    await expect(section).toBeHidden();
    if (external) {
      await main.getByText('创建 Skill', { exact: true }).click();
      await field('code').fill('audit-copy');
      await field('name').fill('外部复核清单');
      await action('下一步').click();
      await field('body').fill('核对存档副本。');
      await action('添加 Skill').click();
      await choose(
        page,
        section.getByRole('combobox', { name: 'Skill 1', exact: true }),
        'review-checklist',
        'review-checklist'
      );
      await choose(page, section.getByRole('combobox', { name: 'Skill 版本 1', exact: true }), 'r3');
      await action('完成').click();
      await expect(section).toBeHidden();
      await find('audit-copy').getByText('版本与正文').click();
      await action('发布所选版本').click();
      await expect(section).toContainText('r1 · 已发布');
      await action('关闭').first().click();
      await expect(section).toBeHidden();
    }
    await page.goBack();
    await main.getByText('应用历史 · 1 次').click();
    await main.getByText('预览撤回').click();
    if (external) {
      await expect(main).toContainText('该版本仍被别名、其他资源或运行记录引用');
      await expect(main.getByText('已正式应用').first()).toBeVisible();
      await expect(dialog).toBeHidden();
      return;
    }
    await expect(dialog.getByText('恢复原状态')).toHaveCount(2);
    await dialog.getByLabel('操作原因').fill('一起撤回清单及其引用');
    await dialog.getByRole('button', { name: '确认撤回' }).click();
    await expect(main).toContainText('已撤回');
    await resources(page);
    await find(code).getByText('版本与正文').click();
    await expect(section).toContainText('r3 · 已发布');
    await expect(section).toContainText(/"skillCode": "review-checklist",\s*"releaseNo": 1/);
    await page.keyboard.press('Escape');
    await expect(section).toBeHidden();
    await find('review-checklist').getByText('版本与正文').click();
    await expect(section).toContainText('r4 · 已发布');
    await expect(section).toContainText('核对第二版提交信息。');
  });

test('Skill 的 MCP 资源与 Prompt 分别绑定，重新发现后需要分别选定新修订', async ({ consolePage: page }) => {
  const code = 'check-mcp';
  const { main, find, action, section, field } = await resources(page);
  async function discover() {
    await find('review-tools').getByText('发现与暂存').click();
    await action('执行发现').click();
    await expect(section).toContainText('lookup_document');
    await action('关闭').first().click();
    await expect(section).toBeHidden();
  }
  await discover();
  await main.getByText('创建 Skill', { exact: true }).click();
  await field('code').fill(code);
  await field('name').fill('检查资料引用');
  await action('下一步').click();
  await field('body').fill('核验资料清单和复核提示词。');
  await action('添加 MCP 资源').click();
  await section.getByLabel('资源连接 1').fill('review-tools');
  await section.getByLabel('资源 URI 1').fill('demo://checklists/submission');
  await action('添加 MCP Prompt').click();
  await section.getByLabel('Prompt 连接 2').fill('review-tools');
  await section.getByLabel('Prompt 名称 2').fill('review');
  await action('完成').click();
  await expect(section).toBeHidden();
  await find(code).getByText('版本与正文').click();
  await action('发布所选版本').click();
  await expect(section).toContainText('r1 · 已发布');
  await action('关闭').first().click();
  const { history } = await pushRelease(page, 'Agent 技能版本', '检查资料引用', code, 1, '当前租户');
  const view = history.getByRole('row').filter({ hasText: code }).getByText('查看');
  await history.getByText('刷新').click();
  await view.click();
  const check = main.getByRole('button', { name: '重新预检' });
  await check.click();
  await expect(main).toContainText('待处理依赖 · MCP 资源');
  await expect(main).toContainText('待处理依赖 · MCP 提示词');
  const bindResource = () => bindTarget(page, /^agent\.skill\.mcp\.0\./, 'review-tools / demo://checklists/submission');
  await bindResource();
  await resources(page);
  await discover();
  await releases(page);
  await view.click();
  await check.click();
  await expect(main).toContainText('目标资源的权限或配置已变化');
  await bindResource();
  await bindTarget(page, /^agent\.skill\.mcp\.1\./, 'review-tools / review');
  await bindTarget(page, /^owner:tenant:/, '演示租户');
  await check.click();
  await main.getByRole('button', { name: '开始安装' }).click();
  await main.getByRole('tab', { name: '正式应用' }).click();
  await main.getByText('预览正式应用').click();
  await expect(section).toContainText('复用已有版本');
});

async function previewAgent(page: Page, name: string, code: string, tenant = false, revision = 1) {
  const { main, dialog, history } = await pushRelease(
    page,
    'Agent 发布版本',
    name,
    code,
    revision,
    tenant ? '当前租户' : '当前应用'
  );
  await history.getByText('刷新').click();
  await history.getByRole('row').filter({ hasText: code }).getByText('查看').click();
  const check = main.getByRole('button', { name: '重新预检' });
  await check.click();
  await expect(main).toContainText('待处理依赖 · 模型档案');
  if (!tenant) {
    await bindTarget(page, /^agent\.release\.model\./, 'balanced / demo-chat');
    await check.click();
    await expect(main).toContainText('已阻断');
    await expect(main).toContainText('Agent 版本未通过目标检查。请确认绑定的是部署模型');
    await expect(main.getByRole('button', { name: '开始安装' })).toBeDisabled();
    const edit = main.getByRole('button', { name: '修改环境绑定' });
    await edit.click();
    await expect(main.getByRole('radio', { name: 'balanced / demo-chat' })).toBeChecked();
    await main.getByRole('button', { name: '加载更多候选' }).click();
    await expect(main.getByRole('radio')).toHaveCount(40);
    await main.getByRole('radio', { name: 'compact / demo-small' }).check();
    await main.getByRole('button', { name: '取消', exact: true }).click();
    await expect(edit).toBeFocused();
    await expect(main.getByRole('row').filter({ hasText: '目标版本' })).toContainText('balanced / 1');
    await expect(main.getByRole('button', { name: '开始安装' })).toBeDisabled();
  }
  await bindTarget(page, /^agent\.release\.model\./, 'compact / demo-small');
  await expect(page).toHaveURL(/installations\/2$/);
  await expect(main).not.toContainText('已阻断');
  if (tenant) await bindTarget(page, /^owner:tenant:/, '演示租户');
  await check.click();
  await main.getByRole('button', { name: '开始安装' }).click();
  await main.getByRole('tab', { name: '正式应用' }).click();
  await main.getByText('预览正式应用').click();
  return { main, dialog };
}

test('Agent 发布版本选择实际模型并保留原别名，撤回后旧模型重新发布', async ({ consolePage: page }) => {
  const code = 'document-reviewer';
  const { main, dialog } = await previewAgent(page, '资料核对助手', code);
  await expect(dialog).toContainText('替换当前版本');
  await expect(dialog).toContainText('Agent 别名');
  await expect(dialog).toContainText('暂不可用 → 保持现有设置');
  await dialog.getByLabel('操作原因').fill('改用轻量模型核对清单');
  await dialog.getByRole('checkbox', { name: '确认替换 ' + code }).check();
  await dialog.getByRole('button', { name: '应用为本地稳定版本' }).click();
  await main.getByRole('link', { name: '管理 ' + code }).click();
  await expect(main.getByRole('tab', { name: '定义与发布' })).toHaveAttribute('aria-selected', 'true');
  const item = main.locator('tr[data-row-key]:visible').filter({ hasText: code });
  const view = item.getByRole('button', { name: '查看', exact: true });
  await view.click();
  const rows = dialog.locator('tr[data-row-key]:visible');
  await expect(rows.filter({ hasText: 'compact' })).toContainText('已发布');
  await expect(rows.filter({ hasText: 'balanced' })).toContainText('已发布');
  await expect(rows.filter({ hasText: 'main' })).toContainText('101');
  await page.keyboard.press('Escape');
  await expect(view).toBeFocused();
  await page.goBack();
  await main.getByText('应用历史 · 1 次').click();
  await main.getByText('预览撤回').click();
  await expect(dialog).toContainText('暂不可用 → 保持现有设置');
  await dialog.getByLabel('操作原因').fill('恢复标准模型');
  await dialog.getByRole('button', { name: '确认撤回' }).click();
  await expect(main).toContainText('已撤回');
  await resources(page, '定义与发布');
  await view.click();
  await expect(rows.filter({ hasText: 'compact' })).toContainText('已退役');
  await expect(rows.filter({ hasText: 'balanced' })).toHaveCount(2);
  await expect(rows.filter({ hasText: 'main' })).toContainText('101');
});

test('租户新建 Agent 选中已有 Skill 后打包，应用结果进入真实助手并显示冻结引用', async ({ consolePage: page }) => {
  const code = 'notice-collator';
  const name = '通知整理助手';
  const { main, action, section, find } = await resources(page, '定义与发布');
  const next = action('下一步');
  await main.getByText('创建 Agent', { exact: true }).click();
  await section.getByLabel('编码', { exact: true }).fill(code);
  await section.getByLabel('名称', { exact: true }).fill(name);
  await next.click();
  await section.getByLabel('系统指令').fill('整理通知内容并核对来源。');
  await next.click();
  await action('添加 Skill').click();
  await choose(
    page,
    section.getByRole('combobox', { name: 'Skill 1', exact: true }),
    'review-checklist',
    'review-checklist'
  );
  await choose(page, section.getByRole('combobox', { name: 'Skill 版本 1', exact: true }), 'r1');
  await next.click();
  await next.click();
  await action('跳过').click();
  await expect(section).toBeHidden();
  await previewAgent(page, name, code, true);
  await expect(section).toContainText('复用已有版本');
  await expect(section).toContainText('替换当前版本');
  await section.getByRole('checkbox', { name: '确认替换 ' + code }).check();
  await section.getByLabel('操作原因').fill('复用已有资料清单');
  await action('应用为本地稳定版本').click();
  await expect(main.getByRole('link', { name: '管理 review-checklist' })).toBeVisible();
  await main.getByRole('link', { name: '管理 ' + code }).click();
  await find(code).getByText('版本历史').click();
  await expect(action('查看版本 2')).toContainText('已启用');
  await section.getByText('查看原始 JSON').click();
  const snapshot = section.locator('details pre');
  await expect(snapshot).toContainText('compact');
  await expect(snapshot).toContainText('review-checklist');
  await expect(snapshot).not.toContainText('整理通知内容并核对来源');
});

for (const tenant of [false, true])
  test(
    tenant ? '提示词发布恢复租户模型及之前的停用状态' : '提示词发布绑定图像模型，保留共享草稿并在撤回时恢复原提示词',
    async ({ consolePage: page }) => {
      const code = tenant ? 'task-review' : 'document-summary';
      const label = tenant ? '当前租户历史' : 'App共享历史';
      const model = tenant ? 'compact' : 'gateway-vision-compact';
      const main = page.locator('main');
      const row = main.locator('tr[data-row-key]:visible').filter({ hasText: code });
      const drawer = page.getByRole('dialog', { name: '用例 ' + code, exact: true });
      const view = row.getByRole('button', { name: '查看' });
      const action = (name: string) => drawer.getByRole('button', { name });
      const historyDialog = page.getByRole('dialog', { name: '提示词版本 · ' + code });
      const revision = (n: number) => historyDialog.getByRole('button', { name: '查看版本 ' + n, exact: true });
      const close = async (element: Locator) => {
        await element.getByRole('button', { name: '关闭' }).last().click();
        await expect(element).toBeHidden();
      };
      if (!tenant) {
        await openMenu(page, '/platform/ai/use-cases');
        await view.click();
        await action('编辑 App 共享').click();
        await action('新建共享草稿').click();
        await drawer.locator('#systemPromptTemplate').fill('按第二版核对材料与日期。');
        await action('保存草稿').click();
        await action('激活草稿').click();
        await action('新建共享草稿').click();
        await drawer.locator('#systemPromptTemplate').fill('保留尚未发布的第三版。');
        await action('保存草稿').click();
        await expect(action('激活草稿')).toBeEnabled();
        await close(drawer);
      }
      const { history, dialog } = await pushRelease(page, 'AI 提示词', code, code, 1, tenant ? '当前租户' : '当前应用');
      if (tenant) {
        await openMenu(page, '/platform/ai/use-cases');
        await view.click();
        await action('停用覆盖').click();
        await expect(action('启用覆盖')).toBeEnabled();
        await close(drawer);
        await releases(page);
      } else await history.getByText('刷新').click();
      await history.getByRole('row').filter({ hasText: code }).getByText('查看').click();
      const check = main.getByRole('button', { name: '重新预检' });
      await check.click();
      await expect(main).toContainText('待处理依赖 · 模型档案');
      if (tenant) {
        await bindTarget(page, /^ai\.model\./, 'compact / demo-small');
        await bindTarget(page, /^owner:tenant:/, '演示租户');
      } else {
        await main.getByRole('button', { name: '修改环境绑定' }).click();
        const required = main.getByRole('combobox', { name: /待绑定依赖/ });
        await required.press('ArrowDown');
        await (await selectMenu(page, required)).getByTitle(/^ai\.model\./).click();
        await expect(main.getByRole('radio', { name: model + ' / ' + model })).toBeVisible();
        await expect(main.getByRole('radio', { name: 'compact / demo-small' })).toHaveCount(0);
        const search = main.getByRole('searchbox', { name: '搜索目标候选' });
        await search.fill(model);
        await search.press('Enter');
        await expect(main.getByRole('radio')).toHaveCount(1);
        await main.getByRole('radio', { name: model + ' / ' + model }).check();
        await main.getByRole('button', { name: '保存绑定修订' }).click();
        await expect(check).toBeFocused();
      }
      await check.click();
      await main.getByRole('button', { name: '开始安装' }).click();
      await main.getByRole('tab', { name: '正式应用' }).click();
      await main.getByText('预览正式应用').click();
      await expect(dialog).toContainText(tenant ? '停用 → 启用' : '启用 → 启用');
      await dialog.getByLabel('操作原因').fill('上线提示词的原始版本');
      await dialog.getByRole('checkbox', { name: '确认替换 ' + code }).check();
      await dialog.getByRole('button', { name: '应用为本地稳定版本' }).click();
      const manage = main.getByRole('link', { name: '管理 ' + code });
      await manage.click();
      await expect(row).toContainText(model);
      await view.click();
      await action(label).click();
      const installed = tenant ? 2 : 4;
      await expect(revision(installed)).toContainText('当前生效');
      await expect(historyDialog).toContainText(
        tenant ? '提取任务的跟进人和截止时间。' : '核对提供的文档，仅提取文档中的信息。'
      );
      if (!tenant) {
        await revision(3).click();
        await expect(historyDialog).toContainText('保留尚未发布的第三版。');
      }
      await close(historyDialog);
      await close(drawer);
      await expect(view).toBeFocused();
      await page.goBack();
      await expect(manage).toBeFocused();
      await main.getByText('应用历史 · 1 次').click();
      await main.getByText('预览撤回').click();
      await expect(dialog).toContainText(tenant ? '启用 → 停用' : '启用 → 启用');
      await dialog.getByLabel('操作原因').fill('还原原用例的发布状态');
      await dialog.getByRole('button', { name: '确认撤回' }).click();
      await expect(main).toContainText('已撤回');
      await openMenu(page, '/platform/ai/use-cases');
      await expect(row).toContainText(tenant ? 'balanced' : 'structured');
      await view.click();
      if (tenant) await expect(action('启用覆盖')).toBeEnabled();
      await action(label).click();
      await expect(revision(installed)).toContainText('已退役');
      if (tenant) await expect(revision(3)).not.toContainText('当前生效');
      else {
        await expect(revision(5)).toContainText('当前生效');
        await expect(historyDialog).toContainText('按第二版核对材料与日期。');
        await revision(3).click();
        await expect(historyDialog.getByRole('button', { name: '发布提示词' })).toBeEnabled();
      }
    }
  );

for (const global of [false, true])
  test(
    '缓存策略发布与撤回保留待发布草稿并显示本地缓存变化 · ' + (global ? '全局' : '当前应用'),
    async ({ consolePage: page }) => {
      const code = 'metadata-workflow-template-content';
      const scope = global ? '全局' : '当前应用';
      const initial = global ? 120 : 30;
      const main = page.locator('main');
      const row = main.locator('tr[data-row-key]:visible').filter({ hasText: code });
      const edit = row.getByRole('button', { name: /^配\s*置$/ });
      const editor = page.getByRole('dialog', { name: '工作流模板正文' });
      const ttl = editor.locator('#localTtlSeconds');
      const history = page.getByRole('dialog', { name: /缓存策略版本/ });
      const entry = row.getByText('版本历史');
      const version = (n: number) => history.getByRole('button', { name: '查看版本 ' + n, exact: true });
      const close = async (drawer: Locator) => {
        await drawer.getByRole('button', { name: '关闭' }).last().click();
        await expect(drawer).toBeHidden();
      };
      const saveDraft = async (seconds: number) => {
        await edit.click();
        await ttl.fill(String(seconds));
        await editor.getByText('保存草稿').click();
        await expect(row).toContainText('有待发布草稿');
        await close(editor);
        await expect(edit).toBeFocused();
      };
      const chooseScope = async () => {
        await openMenu(page, '/platform/cache-policies');
        if (global) await main.getByText('全局策略', { exact: true }).click();
        await expect(row).toContainText('已发布');
      };
      await chooseScope();
      await saveDraft(81);
      await entry.click();
      await history.getByRole('button', { name: '发布', exact: true }).click();
      const modal = page.getByRole('dialog', { name: '确认发布' });
      await modal.locator('#metadata-publication-reason').fill('提高模板本地有效期');
      await modal.getByRole('button', { name: '确认发布' }).click();
      await expect(version(2)).toContainText('当前生效');
      await close(history);
      await saveDraft(86);
      const { dialog } = await previewRelease(page, '缓存策略', code, code, 1, undefined, scope);
      const impact = dialog.getByRole('region', { name: code + ' 的运行时影响' });
      await expect(impact).toContainText('本地缓存 → 本地缓存');
      await expect(impact).toContainText('81000 毫秒 → ' + initial + '000 毫秒');
      await expect(impact).toContainText('Redis 缓存有效期');
      await expect(impact).toContainText('空结果缓存有效期');
      await dialog.getByRole('checkbox', { name: '确认替换 ' + code }).check();
      await dialog.getByLabel('操作原因').fill('对照原模板缓存策略');
      await dialog.getByRole('button', { name: '应用为本地稳定版本' }).click();
      const manage = main.getByRole('link', { name: '管理 ' + code });
      await manage.click();
      await expect(main.getByRole('radio', { name: global ? '全局策略' : '当前应用策略' })).toBeChecked();
      await expect(row).toContainText('有待发布草稿');
      await entry.click();
      await expect(version(4)).toContainText('当前生效');
      await version(3).click();
      await expect(history).toContainText('86 秒');
      await expect(history.getByRole('button', { name: '发布', exact: true })).toBeEnabled();
      await close(history);
      await edit.click();
      await expect(ttl).toHaveValue('86');
      await close(editor);
      await page.goBack();
      await expect(manage).toBeFocused();
      await main.getByText('应用历史 · 1 次').click();
      await main.getByText('预览撤回').click();
      await expect(impact).toContainText(initial + '000 毫秒 → 81000 毫秒');
      await dialog.getByLabel('操作原因').fill('恢复缓存有效期');
      await dialog.getByRole('button', { name: '确认撤回' }).click();
      await expect(main).toContainText('已撤回');
      await openMenu(page, '/platform/cache-policies');
      if (global) await main.getByText('全局策略', { exact: true }).click();
      await entry.click();
      await expect(version(2)).toContainText('当前生效');
      await expect(version(4)).not.toContainText('当前生效');
      await version(3).click();
      await expect(history.getByRole('button', { name: '发布', exact: true })).toBeEnabled();
    }
  );

for (const tenant of [false, true]) {
  test(
    '工作流模板发布后以实际版本启动和撤回 · ' + (tenant ? '租户运行保护' : '应用恢复原版'),
    async ({ consolePage: page }) => {
      const name = tenant ? '团队申请' : '申请审批',
        code = tenant ? 'team-request' : 'request-review';
      const scope = tenant ? '当前租户' : '当前应用';
      const { main, history, dialog } = await pushRelease(page, '工作流模板', name, code, 1, scope);
      await history.getByText('刷新').click();
      await history.getByRole('row').filter({ hasText: code }).getByText('查看').click();
      if (tenant) {
        const check = main.getByRole('button', { name: '重新预检' });
        await check.click();
        await expect(main).toContainText('待处理依赖 · 目标租户');
        await expect(main.getByRole('button', { name: '开始安装' })).toBeDisabled();
        await bindTarget(page, /^owner:tenant:/, '演示租户');
        await check.click();
      } else await main.getByText('保存并检查', { exact: true }).click();
      await main.getByText('开始安装', { exact: true }).click();
      await main.getByRole('tab', { name: '正式应用' }).click();
      const preview = main.getByText('预览正式应用');
      await preview.click();
      await expect(dialog.getByRole('region', { name: code + ' 的运行时影响' })).toContainText('启用 → 启用');
      await dialog.getByLabel('操作原因').fill('复核工作流审批版本');
      const confirm = dialog.getByRole('button', { name: '应用为本地稳定版本' });
      await expect(confirm).toBeDisabled();
      await dialog.getByRole('checkbox', { name: '确认替换 ' + code }).check();
      await confirm.click();
      const manage = main.getByRole('link', { name: '管理 ' + code });
      await manage.click();
      await expect(page).toHaveURL(new RegExp('workflow-templates\\?metadataScope=' + (tenant ? 'TENANT' : 'APP')));
      const row = main.locator('tr[data-row-key]').filter({ hasText: code });
      await expect(row).toContainText('已发布 v2');
      const historyButton = row.getByRole('button', { name: '版本历史' });
      const version = (n: number) => dialog.getByRole('button', { name: '查看版本 ' + n, exact: true });
      await historyButton.click();
      await expect(version(2)).toContainText('当前生效');
      await version(1).click();
      await expect(dialog.getByRole('button', { name: '归档', exact: true })).toBeEnabled();
      await page.keyboard.press('Escape');
      await expect(historyButton).toBeFocused();
      const start = page.getByRole('dialog', { name: '启动工作流' });
      const open = row.getByRole('button', { name: '启动工作流' });
      await open.click();
      await start.getByRole('button', { name: '检查版本' }).click();
      await expect(start).toContainText(name);
      if (tenant) {
        await start.getByLabel('title').fill('核对已应用的租户流程');
        await start.getByRole('button', { name: '确认启动' }).click();
        await page.getByRole('button', { name: '确定启动' }).click();
        await expect(start).toContainText('运行 ID 27');
        await start.getByRole('button', { name: '关闭' }).last().click();
      } else await page.keyboard.press('Escape');
      await expect(start).toBeHidden();
      await expect(open).toBeFocused();
      await page.goBack();
      await expect(manage).toBeFocused();
      await main.getByText('应用历史 · 1 次').click();
      await main.getByText('预览撤回').click();
      await expect(dialog.getByRole('region', { name: code + ' 的运行时影响' })).toContainText('启用 → 启用');
      await dialog.getByLabel('操作原因').fill('核对原有流程是否保留');
      await dialog.getByRole('button', { name: '确认撤回' }).click();
      if (tenant) {
        await expect(dialog).toContainText('仍有运行中的工作流');
        await expect(dialog.getByLabel('操作原因')).toHaveValue('核对原有流程是否保留');
        await expect(main).toContainText('应用历史 · 1 次');
        await page.keyboard.press('Escape');
        await expect(main.getByRole('button', { name: '预览撤回' })).toBeFocused();
        await openMenu(page, '/platform/workflow-runs');
        const running = main
          .getByRole('row')
          .filter({ has: page.getByRole('button', { name: '更多操作：运行 27', exact: true }) });
        await running.getByRole('link', { name: '查看 / 办理' }).click();
        await main.getByLabel('申请说明').fill('完成版本 2 对应的申请');
        await main.getByRole('checkbox', { name: '已核对团队信息' }).check();
        await main.getByRole('button', { name: '提交表单' }).click();
        await main.getByLabel('审批意见').fill('同意此次申请');
        await main.getByRole('button', { name: '同意' }).click();
        await expect(main).toContainText('流程已完成');
        await main.getByRole('link', { name: '返回运行查询' }).click();
        await expect(running).toContainText('已完成');
        await openMenu(page, '/platform/metadata-releases');
        await history.getByRole('row').filter({ hasText: code }).getByText('查看').click();
        await main.getByText('应用历史 · 1 次').click();
        await main.getByText('预览撤回').click();
        await dialog.getByLabel('操作原因').fill('流程办理完毕，恢复原版');
        await dialog.getByRole('button', { name: '确认撤回' }).click();
      }
      await expect(main).toContainText('已撤回');
      await openMenu(page, '/platform/workflow-templates');
      if (tenant) {
        await choose(page, main.getByRole('combobox', { name: '模板范围' }), '当前租户');
        await main.getByRole('button', { name: '查询' }).click();
      }
      await expect(row).toContainText('已发布 v1');
      await historyButton.click();
      await expect(version(1)).toContainText('当前生效');
      await version(2).click();
      await expect(dialog).toContainText('已归档');
    }
  );
}

for (const mode of ['保留草稿', '恢复停用', '复用启用版']) {
  test('文件解析配置发布和撤回 · ' + mode, async ({ consolePage: page }) => {
    const code = 'demo-batch-document';
    const name = '批量文档解析';
    const main = page.locator('main');
    const row = main.locator('tr[data-row-key]').filter({ hasText: code });
    const editor = page.getByRole('dialog', { name: /编辑解析配置/ });
    const edit = row.getByRole('button', { name: '编辑', exact: true });
    const pages = editor.getByLabel('最大页数');
    const button = (label: string) => main.getByRole('button', { name: label, exact: true });
    const menu = async (label: string) => {
      await button('更多操作').click();
      await page.getByRole('menuitem', { name: label, exact: true }).click();
    };
    const withDraft = mode === '保留草稿';
    const disabled = mode === '恢复停用';
    const reuse = mode === '复用启用版';
    const changeLocal = async () => {
      await openMenu(page, '/platform/file-parsing/profiles');
      await edit.click();
      await editor.getByRole('button', { name: '打开完整编辑' }).click();
      await expect(editor).toBeHidden();
      if (withDraft) {
        const field = main.getByLabel('最大页数');
        await button('创建草稿').click();
        await field.fill('31');
        await button('保存草稿').click();
        await expect(button('校验草稿')).toBeEnabled();
        await button('发布').click();
        await page.locator('.ant-popconfirm:visible').getByRole('button', { name: '发布' }).click();
        await expect(main).toContainText('已发布 v2');
        await button('创建草稿').click();
        await field.fill('42');
        await button('保存草稿').click();
        await expect(button('校验草稿')).toBeEnabled();
      } else {
        await menu('停用配置');
        await page.getByRole('dialog', { name: '确认停用该配置？' }).getByRole('button', { name: '停用' }).click();
        await expect(main.getByText('停用', { exact: true })).toBeVisible();
      }
      await openMenu(page, '/platform/metadata-releases');
    };
    const { dialog } = await previewRelease(page, '文件解析配置', name, code, 1, reuse ? undefined : changeLocal);
    const impact = dialog.getByRole('region', { name: code + ' 的运行时影响' });
    await expect(impact).toContainText(disabled ? '停用 → 启用' : '启用 → 启用');
    if (reuse) await expect(dialog).toContainText('复用已有版本');
    else await dialog.getByRole('checkbox', { name: '确认替换 ' + code }).check();
    await dialog.getByLabel('操作原因').fill('核对解析策略发布');
    await dialog.getByRole('button', { name: '应用为本地稳定版本' }).click();
    const manage = main.getByRole('link', { name: '管理 ' + code });
    await manage.click();
    const installed = withDraft ? '305' : disabled ? '303' : '301';
    await expect(row).toContainText(installed);
    await expect(row).toContainText('启用');
    await edit.click();
    await expect(pages).toHaveValue(withDraft ? '42' : '20');
    if (withDraft) {
      await expect(editor).toContainText('草稿 v3');
      await choose(page, editor.getByRole('combobox', { name: '查看配置版本' }), '已发布 v4 · 305');
      await expect(pages).toHaveValue('20');
      await expect(pages).toBeDisabled();
    }
    await page.keyboard.press('Escape');
    await expect(editor).toBeHidden();
    await expect(edit).toBeFocused();
    await page.goBack();
    await expect(manage).toBeFocused();
    await main.getByText('应用历史 · 1 次').click();
    await main.getByText('预览撤回').click();
    await expect(impact).toContainText(disabled ? '启用 → 停用' : '启用 → 启用');
    await dialog.getByLabel('操作原因').fill('恢复解析策略');
    await dialog.getByRole('button', { name: '确认撤回' }).click();
    await expect(main).toContainText('已撤回');
    await openMenu(page, '/platform/file-parsing/profiles');
    await expect(row).toContainText(withDraft ? '303' : '301');
    await expect(row).toContainText(disabled ? '停用' : '启用');
    await edit.click();
    await editor.getByRole('button', { name: '打开完整编辑' }).click();
    await expect(editor).toBeHidden();
    await menu('版本历史');
    const versions = dialog.locator('.metadata-version-list li');
    await expect(versions).toHaveCount(withDraft ? 4 : disabled ? 2 : 1);
    await expect(versions.filter({ hasText: '当前生效' })).toHaveCount(disabled ? 0 : 1);
    if (!reuse) await expect(versions.first()).toContainText('已退役');
    await page.keyboard.press('Escape');
    await expect(button('更多操作')).toBeFocused();
    if (withDraft) {
      const choice = main.getByRole('combobox', { name: '查看配置版本' });
      const field = main.getByLabel('最大页数');
      await expect(field).toHaveValue('42');
      await choose(page, choice, '已退役 v4 · 305');
      await expect(field).toHaveValue('20');
      await expect(button('进入 Golden 验证')).toBeDisabled();
      await choose(page, choice, '已发布 v2 · 303');
      await expect(field).toHaveValue('31');
      await button('查看最新版本').click();
      await expect(field).toHaveValue('42');
      await expect(field).toBeEnabled();
    }
  });
}

test('文档模板按业务版本发布，安装旧文件与映射不改新草稿，撤回恢复原发布版', async ({ consolePage: page }) => {
  const code = 'SERVICE_DOC / v1';
  const { main, dialog } = await previewRelease(page, '文档模板', '服务协议文档', code, 1, async () => {
    const { original, editor, save, publish, replace } = await library(page);
    await replace(original, await pdfFile());
    await expect(original).toContainText('签约单位.pdf');
    await original.getByText('编辑', { exact: true }).click();
    await editor.getByLabel('模板名称').fill('新版服务文档');
    await save();
    await expect(original).toContainText('新版服务文档');
    await publish(original);
    await original.getByText('管理映射').click();
    await page.getByRole('button', { name: '编辑映射 默认映射' }).click();
    const form = page.getByRole('dialog', { name: '编辑字段映射' });
    await form.getByLabel('映射名称').fill('服务字段');
    await save(form);
    await expect(form).toBeHidden();
    await expect(original).toContainText('服务字段');
    await openMenu(page, '/platform/metadata-releases');
    const reopen = page.getByRole('row').filter({ hasText: code }).getByRole('button', { name: '查看并推送' });
    await reopen.click();
    const saved = page.getByRole('dialog', { name: '已保存发布包' });
    await expect(saved.getByRole('row').filter({ hasText: '根资源' })).toContainText(code);
    await expect(saved).not.toContainText('11:SERVICE_DOC2:v1;');
    await page.keyboard.press('Escape');
    await expect(reopen).toBeFocused();
  });
  const impact = dialog.getByRole('region', { name: code + ' 的运行时影响' });
  await expect(impact).toContainText('启用 → 启用');
  await dialog.getByRole('checkbox', { name: '确认替换 ' + code }).check();
  await dialog.getByLabel('操作原因').fill('核对文档发布');
  await dialog.getByRole('button', { name: '应用为本地稳定版本' }).click();
  const manage = main.getByRole('link', { name: '管理 ' + code });
  await manage.click();
  const row = main.getByRole('row').filter({ hasText: 'SERVICE_DOC' });
  const trigger = row.getByRole('button', { name: /版本与发布/ });
  async function inspect(active: number, name: string) {
    await expect(row).toContainText('有待发布修改');
    await expect(row).toContainText('新版服务文档');
    await expect(row).toContainText('服务字段');
    await expect(row).toContainText('签约单位.pdf');
    await trigger.click();
    const versions = dialog.locator('.metadata-version-list li');
    await expect(versions).toHaveCount(5);
    await expect(versions.filter({ hasText: '当前生效' })).toHaveCount(1);
    await expect(versions.nth(5 - active)).toContainText('当前生效');
    const select = async (version: number) =>
      dialog.getByRole('button', { name: '查看版本 ' + version, exact: true }).click();
    await select(active);
    await dialog.getByText('查看原始 JSON', { exact: true }).click();
    const raw = dialog.locator('details pre');
    await expect(raw).toContainText(name);
    await expect(raw).toContainText('默认映射');
    await expect(raw).toContainText(active === 5 ? 'DOCX_TEXT' : 'PDF_ACROFORM');
    await select(4);
    if (!(await raw.isVisible())) await dialog.getByText('查看原始 JSON', { exact: true }).click();
    await expect(raw).toContainText('服务字段');
    await expect(dialog.getByRole('button', { name: '发布', exact: true })).toBeEnabled();
    await page.keyboard.press('Escape');
    await expect(dialog).toBeHidden();
    await expect(trigger).toBeFocused();
  }
  await inspect(5, '服务协议文档');
  await page.goBack();
  await expect(manage).toBeFocused();
  await main.getByText('应用历史 · 1 次').click();
  await main.getByText('预览撤回').click();
  await expect(impact).toContainText('启用 → 启用');
  await dialog.getByLabel('操作原因').fill('还原新版服务文档');
  await dialog.getByRole('button', { name: '确认撤回' }).click();
  await expect(main).toContainText('已撤回');
  await openMenu(page, '/platform/document-templates');
  await inspect(3, '新版服务文档');
});

test('文档模板同编码多个业务版本可分别筛选，打包只读取所选版本', async ({ consolePage: page }) => {
  const { rows, create, editor, upload, save, publish } = await library(page);
  await create('SERVICE_DOC', '续签文档');
  await editor.getByLabel('模板版本').fill('v2');
  await upload.setInputFiles(await docxFile());
  await save();
  const second = rows.filter({ hasText: '续签文档' });
  await expect(second).toBeVisible();
  await publish(second);
  const { main, dialog } = await releases(page);
  await main.getByText('创建跨环境发布').click();
  await chooseReleaseType(page, dialog, '文档模板');
  const resource = dialog.getByRole('combobox', { name: '资源', exact: true });
  await resource.click();
  const menu = await selectMenu(page, resource);
  const first = menu.getByTitle('服务协议文档 (SERVICE_DOC / v1)');
  const selected = menu.getByTitle('续签文档 (SERVICE_DOC / v2)');
  await expect(first).toBeVisible();
  await expect(selected).toBeVisible();
  await resource.fill('v2');
  await expect(first).toBeHidden();
  await selected.click();
  const versions = dialog.getByRole('combobox', { name: '已发布版本' });
  await versions.click();
  const options = await selectMenu(page, versions);
  await expect(options.getByTitle('修订 1 · 7101')).toHaveCount(0);
  await options.getByTitle(/^修订 1 · 92/).click();
  await dialog.getByText('生成发布包并检查依赖').click();
  const dependency = dialog.getByRole('row').filter({ hasText: 'DOCUMENT_TEMPLATE' });
  await expect(dependency).toContainText('SERVICE_DOC / v2');
  await expect(dialog).not.toContainText('SERVICE_DOC / v1');
});
