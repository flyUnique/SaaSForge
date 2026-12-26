import { expect, type Page } from '@playwright/test';
import { openMenu, test, choose } from './console';

async function releases(page: Page) {
  await openMenu(page, '/platform/metadata-releases');
  const main = page.locator('main');
  const history = main.locator('.ant-card').filter({ hasText: '目标安装记录' }).last();
  await expect(history).toContainText('已接收');
  return { main, history, dialog: page.getByRole('dialog').last() };
}
async function install(page: Page) {
  const { main, history, dialog } = await releases(page);
  await history.getByText('查看', { exact: true }).click();
  await expect(page).toHaveURL(/installations\/1$/);
  await expect(main.getByRole('button', { name: '开始安装' })).toBeDisabled();
  await main.getByText('保存并检查', { exact: true }).click();
  await expect(main).toContainText('检查通过，可以安装');
  await main.getByText('开始安装', { exact: true }).click();
  await expect(main.getByRole('tab', { name: '验证与放量' })).toBeVisible({ timeout: 10000 });
  return { main, dialog };
}

test('目标环境登记校验、取消、替换凭据并查看发布能力目录', async ({ consolePage: page }) => {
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
  await choose(page, dialog.getByRole('combobox', { name: '目标 App API Key' }), '演示 API_KEY · API_KEY');
  await dialog.getByText('验证并登记').click();
  const row = main.getByRole('row').filter({ hasText: 'verification' });
  await row.getByText('替换 API Key').click();
  await choose(page, dialog.getByRole('combobox', { name: '新 App API Key' }), '验收环境 API Key · API_KEY');
  await dialog.getByText('验证并替换').click();
  await expect(row).toContainText('验收环境 API Key · v1');
  await main.getByText('查看能力与撤销限制').click();
  await expect(main).toContainText('数据集');
});

test('发布包选择精确版本、检查依赖、推送并从历史抽屉再次推送', async ({ consolePage: page }) => {
  const { main, history, dialog } = await releases(page);
  await main.getByText('创建跨环境发布').click();
  await choose(page, dialog.getByRole('combobox', { name: '资源', exact: true }), '风险周报 (risk-weekly)');
  await choose(page, dialog.getByRole('combobox', { name: '已发布版本' }), '风险周报 · v1');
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
  await expect(wizard).toContainText('经营日报 · v1');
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
  await dialog.getByText('重新预览').click();
  await expect(dialog).toContainText('REPORT_VERSION:ops-daily');
  await dialog.getByLabel('操作原因').fill('验收本地稳定版本');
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

test('平台 Query 推送、独立审核、确认审核例外和继续安装', async ({ consolePage: page }) => {
  const { main, history, dialog } = await releases(page);
  await main.getByText('创建跨环境发布').click();
  const field = (name: string) => dialog.getByRole('combobox', { name, exact: true });
  await choose(page, field('资源类型'), '平台 Query');
  await choose(page, field('资源'), 'sales_daily_query (sales_daily_query)');
  await choose(page, field('已发布版本'), 'sales_daily_query · v1');
  await dialog.getByText('生成发布包并检查依赖').click();
  await choose(page, field('已登记目标'), 'test · demo');
  await dialog.getByText('推送到目标').click();
  await expect(dialog).toContainText('安装 ID：2');
  await dialog.getByText('关闭', { exact: true }).last().click();
  await history.getByText('刷新').click();
  await history.getByRole('row').filter({ hasText: 'sales_daily_query' }).getByText('查看').click();
  await main.getByText('保存并检查', { exact: true }).click();
  await main.getByText('开始安装', { exact: true }).click();
  await main.getByText('查看并审核').click();
  await dialog.getByText('提交独立审核').click();
  await expect(dialog.getByRole('button', { name: '审核通过' })).toBeDisabled();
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

test('数据集安装并正式应用后，停用本地版本只改变对应资源的应用状态', async ({ consolePage: page }) => {
  const { main, history, dialog } = await releases(page);
  await main.getByText('创建跨环境发布').click();
  const select = (name: string, value: string) =>
    choose(page, dialog.getByRole('combobox', { name, exact: true }), value);
  await select('资源类型', '数据集');
  await select('资源', '销售日报 (SALES_DAILY)');
  await select('已发布版本', '销售日报 · v2');
  await dialog.getByText('生成发布包并检查依赖').click();
  await select('已登记目标', 'test · demo');
  await dialog.getByText('推送到目标').click();
  await expect(dialog).toContainText('安装 ID：2');
  await dialog.getByText('关闭', { exact: true }).last().click();
  await history.getByText('刷新').click();
  await history.getByRole('row').filter({ hasText: 'SALES_DAILY' }).getByText('查看').click();
  await main.getByText('保存并检查', { exact: true }).click();
  await main.getByText('开始安装', { exact: true }).click();
  await main.getByRole('tab', { name: '正式应用' }).click();
  await main.getByText('预览正式应用').click();
  await dialog.getByLabel('操作原因').fill('确认销售日报版本');
  await dialog.getByText('应用为本地稳定版本', { exact: true }).click();
  await expect(main).toContainText('已应用资源 · 2 项');
  await openMenu(page, '/platform/bi/datasets');
  const item = main.locator('tr[data-row-key="1"]');
  await expect(item).toContainText('已正式应用');
  await expect(item).toContainText('编辑本地草稿');
  await item.getByText(/停用/).click();
  await page.locator('.ant-popconfirm').getByText('确定停用').click();
  await expect(item).toContainText('本地版本已更新');
  await expect(main.locator('tr[data-row-key="2"]')).not.toContainText('最近安装');
  await item.getByRole('link', { name: '发布中心' }).click();
  await expect(page).toHaveURL(/#\/platform\/metadata-releases\/installations\/2$/);
});

test('发布中心安装任务可按安装编号筛选，计划修订与任务结果一致', async ({ consolePage: page }) => {
  const { main } = await install(page);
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
