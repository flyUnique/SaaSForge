import { expect } from '@playwright/test';
import { createCacheCatalog } from '../mocks/cache';
import type { Fields } from '../mocks/runtime';
import {
  expectChoiceTitle,
  choose,
  login,
  openMenu,
  platform,
  switchTenant,
  test,
  watchVisibleDialog
} from './console';
import { holdRead, interrupt } from './mockTransport';

test('缓存覆盖草稿发布、历史恢复生成新草稿，切换全局策略不串读', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/cache-policies');
  const main = page.locator('main');
  const row = main.locator('tr[data-row-key]').filter({ hasText: 'workflow-template' });
  await row.getByText('配置', { exact: true }).click();
  const editor = page.getByRole('dialog', { name: '工作流模板正文' });
  const ttl = editor.locator('#localTtlSeconds');
  await expect(ttl).toHaveValue('30');
  await ttl.fill('47');
  await editor.getByText('保存草稿').click();
  await expect(row).toContainText('有待发布草稿');
  await editor.getByRole('button', { name: '关闭' }).click();
  await row.getByText('版本历史', { exact: true }).click();
  const history = page.getByRole('dialog', { name: /缓存策略/ });
  await expect(history).toContainText('47 秒');
  await history.getByRole('button', { name: '发布', exact: true }).click();
  const confirm = page.getByRole('dialog', { name: '确认发布' });
  await confirm.locator('#metadata-publication-reason').fill('校准本地有效期');
  await confirm.getByRole('button', { name: '确认发布' }).click();
  await expect(row).toContainText('已发布');
  await history.getByRole('button', { name: '查看版本 1' }).click();
  await history.getByText('恢复为新版本', { exact: true }).click();
  const resume = await holdRead(page, /\/metadata-changes\/CACHE_POLICY\/[^/]+\/versions$/);
  const close = history.getByRole('button', { name: '关闭' }).first();
  try {
    await page.getByText('确认恢复并创建新版本').click();
    await expect(page.getByRole('dialog', { name: /恢复版本/ })).toBeHidden();
    await expect(history.getByRole('button', { name: '查看版本 1' })).toHaveCount(0);
    await expect(history.getByRole('button', { name: '关闭' })).toHaveCount(1);
    await close.focus();
  } finally {
    await resume();
  }
  await expect(history.getByRole('button', { name: '查看版本 3' })).toBeVisible();
  await expect(close).toBeFocused();
  await close.click();
  await expect(row).toContainText('有待发布草稿');
  await main.getByText('全局策略', { exact: true }).click();
  await expect(row).toContainText('已发布');
  await row.getByText('配置', { exact: true }).click();
  await expect(ttl).toHaveValue('120');
  await editor.getByRole('button', { name: '关闭' }).click();
  await main.getByText('当前应用策略', { exact: true }).click();
  await expect(row).toContainText('有待发布草稿');
  await row.getByText('配置', { exact: true }).click();
  await expect(ttl).toHaveValue('30');
});

test('法律保留表单校验、二次确认、取消和释放后，从模拟运行回执跳转任务', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/data-retention');
  const main = page.locator('main');
  const target = main.getByRole('region', { name: '保留目标' }).locator('tr[data-row-key]').first();
  await target.getByText('创建法律保留').click();
  const drawer = page.getByRole('dialog', { name: '创建法律保留', exact: true });
  await drawer.getByText('提交法律保留').click();
  await expect(drawer).toContainText('请输入保留原因');
  await drawer.locator('#reason').fill('对账复核');
  await drawer.locator('#resourceId').fill('9007199254740993');
  await drawer.getByText('提交法律保留').click();
  await page.getByText('确认创建保留').click();
  await expect(drawer).toBeHidden();
  const hold = main.locator('tr[data-row-key]').filter({ hasText: '对账复核' });
  await expect(hold).toContainText('9007199254740993');
  await hold.getByRole('button', { name: '释放保留', exact: true }).click();
  await page.getByText('保留不变').click();
  await expect(hold).toContainText('有效');
  await hold.getByRole('button', { name: '释放保留', exact: true }).click();
  await page.getByText('确认释放').click();
  await expect(hold).toContainText('已释放');
  await target.getByText('模拟运行').click();
  await page.getByText('确认模拟运行', { exact: true }).click();
  await main.getByText('查看任务中心').click();
  await expect(page).toHaveURL(/async-jobs\?jobId=\d+/);
  await expect(main).toContainText('data_retention_cleanup');
});

test('受控函数路由重命名、发布并按函数编码筛选，删除取消与确认', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/managed-function-routes');
  const main = page.locator('main');
  await main.getByRole('button', { name: '编辑 document-render' }).click();
  const editor = page.getByRole('dialog', { name: /编辑受控函数路由/ });
  await editor.locator('#function-route-editor_functionCode').fill('summary-render');
  const verifyTitle = await watchVisibleDialog(editor);
  await editor.getByRole('button', { name: '发布', exact: true }).click();
  await page
    .getByRole('dialog', { name: /确认重命名并发布/ })
    .getByRole('button', { name: '发布', exact: true })
    .click();
  await expect(editor).toBeHidden();
  await verifyTitle();
  const row = main.locator('tr[data-row-key]');
  await expect(row).toContainText('summary-render');
  const results = main.getByRole('region', { name: '路由列表' });
  await expect(results).toBeFocused();
  const input = main.getByRole('textbox').first();
  await input.fill('document');
  await main.getByRole('button', { name: '筛选路由' }).click();
  await expect(row).toHaveCount(0);
  await main.getByText('重置', { exact: true }).click();
  const remove = main.getByRole('button', { name: '删除 summary-render' });
  await remove.click();
  await page.getByRole('dialog').getByText('取消', { exact: true }).click();
  await expect(row).toContainText('v2');
  await expect(remove).toBeFocused();
  await remove.click();
  await page.getByText('删除路由', { exact: true }).click();
  await expect(row).toHaveCount(0);
  await expect(results).toBeFocused();
});

test('路由重命名后不再命中筛选，等列表刷新再关闭两层弹窗并定位空结果', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/managed-function-routes');
  const main = page.locator('main');
  const results = main.getByRole('region', { name: '路由列表' });
  await main.getByRole('textbox').first().fill('document');
  await main.getByRole('button', { name: '筛选路由' }).click();
  const edit = main.getByRole('button', { name: '编辑 document-render' });
  await edit.click();
  const drawer = page.getByRole('dialog', { name: /编辑受控函数路由/ });
  const code = drawer.getByRole('textbox', { name: /functionCode/ });
  await code.fill('summary-render');
  const submit = drawer.getByRole('button', { name: '发布', exact: true });
  await submit.click();
  const confirm = page.getByRole('dialog', { name: /确认重命名并发布/ });
  await confirm.getByRole('button', { name: '取消' }).click();
  await expect(submit).toBeFocused();
  await expect(code).toHaveValue('summary-render');
  const resume = await holdRead(page, /\/managed-functions\/routes$/);
  await submit.click();
  await confirm.getByRole('button', { name: '发布', exact: true }).click();
  try {
    await expect(results).toHaveAttribute('aria-busy', 'true');
    await expect(confirm).toBeVisible();
    await expect(drawer).toBeVisible();
  } finally {
    await resume();
  }
  await expect(drawer).toBeHidden();
  await expect(edit).toHaveCount(0);
  await expect(results).toBeFocused();
  await main.getByText('重置', { exact: true }).click();
  await expect(main.getByRole('button', { name: '编辑 summary-render' })).toBeEnabled();
});

test('实际执行取消不产生任务，确认后从任务详情核对目标、保留数和执行模式', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/data-retention');
  const main = page.locator('main');
  const targets = main.getByRole('region', { name: '保留目标' });
  await targets.locator('.ant-pagination-next').click();
  const target = targets.locator('tr[data-row-key="async-job"]');
  const dialog = page.getByRole('dialog', { name: /确认实际执行/ });
  await target.getByText('实际执行').click();
  await dialog.getByText('取消', { exact: true }).click();
  await expect(dialog).toBeHidden();
  await expect(main.getByText('查看任务中心')).toBeHidden();
  await target.getByText('创建法律保留').click();
  const form = page.getByRole('dialog', { name: '创建法律保留', exact: true });
  await form.locator('#reason').fill('审计核对');
  await form.locator('#resourceId').fill('9007199254740993');
  await form.getByText('提交法律保留').click();
  await page.getByText('确认创建保留').click();
  await expect(form).toBeHidden();
  await target.getByText('实际执行').click();
  await dialog.getByText('确认实际执行', { exact: true }).click();
  await main.getByText('查看任务中心').click();
  const detail = page.getByRole('dialog', { name: /任务详情/ });
  await expect(detail).toContainText('data_retention_cleanup');
  await expect(detail).toContainText('"dryRun": false');
  await expect(detail).toContainText('平台执行');
  await expect(detail).toContainText('data_retention / platform');
  await expect(detail).toContainText('"async-job": {');
  await expect(detail).toContainText('"heldCount": 1');
  const output = detail.getByRole('group', { name: '执行结果' });
  const expand = detail.getByRole('button', { name: '展开全部执行结果' });
  await expect(output).toHaveAttribute('tabindex', '0');
  const viewport = await output.boundingBox();
  await expand.press('Enter');
  const collapse = detail.getByRole('button', { name: '收起执行结果' });
  await expect(collapse).toHaveAttribute('aria-expanded', 'true');
  await expect.poll(async () => (await output.boundingBox())?.height).toBeGreaterThan(viewport!.height);
  await expect(output).toContainText('"heldCount": 1');
  await collapse.press('Space');
  await expect(expand).toHaveAttribute('aria-expanded', 'false');
  await expect(expand).toBeFocused();
  await expect(output).toHaveAttribute('tabindex', '0');
  await expect(main.locator('tr[data-row-key]').first()).toContainText('平台任务只读');
  await detail.getByRole('button', { name: '关闭' }).last().click();
  await expect(detail).toBeHidden();
});

test('缓存覆盖取消不改变发布版，确认生成删除草稿，发布后可按最新版本重新配置', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/cache-policies');
  const row = page.locator('main tr[data-row-key]').filter({ hasText: 'workflow-template' });
  const popup = page.locator('.ant-popover:visible');
  const remove = row.getByText('删除覆盖', { exact: true });
  await remove.click();
  await popup.getByText('取消', { exact: true }).click();
  await expect(row).toContainText('已发布');
  await remove.click();
  await popup.getByText('确定', { exact: true }).click();
  await expect(row).toContainText('有待发布草稿');
  await row.getByText('版本历史').click();
  const history = page.getByRole('dialog', { name: /缓存策略版本/ });
  await expect(history).toContainText('删除尚未发布，当前生效策略保持不变');
  await history.getByRole('button', { name: '发布', exact: true }).click();
  const confirm = page.getByRole('dialog', { name: '确认发布' });
  await confirm.locator('#metadata-publication-reason').fill('继承默认策略');
  await confirm.getByRole('button', { name: '确认发布' }).click();
  await expect(history).toContainText('当前已删除');
  await history.getByRole('button', { name: '关闭' }).click();
  await expect(row).toContainText('未设置');
  await expect(remove).toBeHidden();
  await row.getByText('配置', { exact: true }).click();
  const form = page.getByRole('dialog', { name: '工作流模板正文' });
  await expect(form.locator('#localTtlSeconds')).toHaveValue('60');
  await form.locator('#localTtlSeconds').fill('45');
  await form.getByText('保存草稿').click();
  await expect(row).toContainText('有待发布草稿');
  await form.getByRole('button', { name: '关闭' }).click();
  await row.getByText('版本历史').click();
  await expect(history).toContainText('45 秒');
  await expect(history.getByRole('button', { name: '查看版本 3' })).toBeVisible();
});

test('保留目标和法律保留分开翻页，固定销毁期限、已到期与释放的操作范围一致', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await platform(page);
  await openMenu(page, '/platform/data-retention');
  const main = page.locator('main');
  const catalog = main.getByRole('region', { name: '保留目标' });
  const holds = main.getByRole('region', { name: '法律保留' });
  const targetRows = catalog.locator('tr[data-row-key]');
  const holdRows = holds.locator('tr[data-row-key]');
  await expect(targetRows).toHaveCount(20);
  await expect(holdRows).toHaveCount(20);
  await expect(catalog).toContainText('共 29 条');
  await expect(targetRows.first()).toContainText('contract-template-preview-file');
  const credentials = targetRows.filter({ hasText: 'credential-app-secret-material' });
  await expect(credentials).toContainText('平台级处理');
  await expect(credentials).toContainText('不支持法律保留');
  await expect(credentials.getByText('创建法律保留')).toHaveCount(0);
  await expect(targetRows.filter({ hasText: '不支持法律保留' })).toHaveCount(4);
  await credentials.getByText('模拟运行').click();
  const modal = page.getByRole('dialog', { name: /确认模拟运行/ });
  await expect(modal).toContainText('按平台级范围处理资源');
  await modal.getByText('取消', { exact: true }).click();
  await expect(modal).toBeHidden();
  await catalog.locator('.ant-pagination-next').click();
  await expect(targetRows).toHaveCount(9);
  const jobs = catalog.locator('tr[data-row-key="async-job"]');
  await expect(jobs).toContainText('按应用隔离');
  await expect(jobs).toContainText('90 天');
  await expect(jobs).toContainText('365 天');
  await expect(holdRows).toHaveCount(20);
  await holds.locator('.ant-pagination-next').click();
  await expect(holdRows).toHaveCount(2);
  await expect(holdRows.last()).toContainText('已到期');
  await expect(holdRows.first()).toContainText('已释放');
  await expect(holdRows.getByRole('button', { name: '释放保留' })).toHaveCount(1);
  await expect(holdRows.filter({ hasText: '已释放' }).getByRole('button', { name: '释放保留' })).toHaveCount(0);
  await choose(page, main.getByLabel('保留状态'), '未释放（含到期）');
  await main.getByText('查询保留').click();
  await expect(holdRows).toHaveCount(20);
  await expect(holds).toContainText('共 21 条');
  await holds.locator('.ant-pagination-next').click();
  await expect(holdRows).toHaveCount(1);
  await expect(holdRows.first()).toContainText('已到期');
  const release = holdRows.getByRole('button', { name: '释放保留', exact: true });
  await release.press('Enter');
  await page.getByRole('button', { name: '保留不变' }).press('Enter');
  await expect(release).toBeFocused();
  await release.press('Enter');
  await page.getByRole('button', { name: '确认释放' }).press('Enter');
  await expect(holdRows).toHaveCount(20);
  await expect(holds.getByRole('button', { name: '刷新保留' })).toBeFocused();
  await expect(holds).toContainText('共 20 条');
  await expect(holds.locator('.ant-pagination-next')).toHaveClass(/disabled/);
  await expect(targetRows).toHaveCount(9);
  await catalog.locator('.ant-pagination-prev').click();
  await expect(targetRows).toHaveCount(20);
  await choose(page, main.getByLabel('筛选目标代码'), 'async-job', 'async-job');
  await choose(page, main.getByLabel('保留状态'), '已释放');
  await main.getByText('查询保留').click();
  await expect(holdRows).toHaveCount(2);
  await expect(holdRows.last()).toContainText('历史任务复核');
  await expect(holdRows.last()).toContainText('已释放');
  await main.getByText('重置', { exact: true }).click();
  await expect(holdRows).toHaveCount(20);
  await expect(holds).toContainText('共 22 条');
});

test('已到期的未释放记录仍能筛选，模拟任务只统计有效保留', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await platform(page);
  await openMenu(page, '/platform/data-retention');
  const main = page.locator('main');
  const catalog = main.getByRole('region', { name: '保留目标' });
  await choose(page, main.getByLabel('筛选目标代码'), 'async-job', 'async-job');
  await choose(page, main.getByLabel('保留状态'), '未释放（含到期）');
  await main.getByText('查询保留').click();
  const holds = main.getByRole('region', { name: '法律保留' });
  await expect(holds.locator('tr[data-row-key]')).toHaveCount(2);
  await expect(holds).toContainText('已到期');
  await expect(holds).toContainText('有效');
  await catalog.locator('.ant-pagination-next').click();
  await catalog.locator('tr[data-row-key="async-job"]').getByText('模拟运行').click();
  await page.getByText('确认模拟运行', { exact: true }).click();
  await main.getByText('查看任务中心').click();
  const detail = page.getByRole('dialog', { name: /任务详情/ });
  await expect(detail).toContainText('"dryRun": true');
  await expect(detail).toContainText('平台执行');
  await expect(detail).toContainText('data_retention / platform');
  await expect(detail).toContainText('"async-job": {');
  await expect(detail).toContainText('"heldCount": 1');
  const output = detail.getByRole('group', { name: '执行结果' });
  const expand = detail.getByRole('button', { name: '展开全部执行结果' });
  await expect(output).toHaveAttribute('tabindex', '0');
  const viewport = await output.boundingBox();
  await expand.press('Enter');
  const collapse = detail.getByRole('button', { name: '收起执行结果' });
  await expect(collapse).toHaveAttribute('aria-expanded', 'true');
  await expect.poll(async () => (await output.boundingBox())?.height).toBeGreaterThan(viewport!.height);
  await expect(output).toContainText('"heldCount": 1');
  await collapse.press('Space');
  await expect(expand).toHaveAttribute('aria-expanded', 'false');
  await expect(expand).toBeFocused();
  await expect(output).toHaveAttribute('tabindex', '0');
  await expect(main.locator('tr[data-row-key]').first()).toContainText('平台任务只读');
});

test('资源 ID 超出 Long 范围时保留抽屉和原因，修正后才进入二次确认', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/data-retention');
  const targets = page.getByRole('region', { name: '保留目标' });
  await targets.getByText('创建法律保留').first().click();
  const form = page.getByRole('dialog', { name: '创建法律保留', exact: true });
  await form.locator('#reason').fill('核查资源编号');
  const resource = form.locator('#resourceId');
  await resource.fill('9223372036854775808');
  await form.getByText('提交法律保留').click();
  const confirm = page.getByText('确认创建保留', { exact: true });
  await expect(form).toContainText('请输入有效的资源 ID');
  await expect(confirm).toBeHidden();
  await expect(form.locator('#reason')).toHaveValue('核查资源编号');
  await resource.fill('9223372036854775807');
  await form.getByText('提交法律保留').click();
  await expect(page.getByRole('dialog', { name: '创建法律保留？' })).toContainText('9223372036854775807');
  await page.getByText('继续编辑', { exact: true }).click();
  await expect(resource).toHaveValue('9223372036854775807');
  await form.getByText('提交法律保留').click();
  await confirm.click();
  await expect(form).toBeHidden();
  await expect(page.getByRole('region', { name: '法律保留' })).toContainText('9223372036854775807');
});

test('缓存删除后定位删除前版本，取消恢复保留删除状态，确认恢复后追溯来源并发布', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/cache-policies');
  const row = page.locator('main tr[data-row-key]').filter({ hasText: 'workflow-template' });
  await row.getByText('删除覆盖', { exact: true }).click();
  await page.locator('.ant-popover:visible').getByText('确定', { exact: true }).click();
  await expect(row).toContainText('有待发布草稿');
  const open = row.getByRole('button', { name: '版本历史' });
  await open.click();
  const history = page.getByRole('dialog', { name: /缓存策略版本/ });
  const button = (name: string | RegExp) => history.getByRole('button', { name, exact: typeof name === 'string' });
  const remove = button('查看版本 2');
  const publish = async () => {
    await button('发布').click();
    const confirm = page.getByRole('dialog', { name: '确认发布' });
    await confirm.locator('#metadata-publication-reason').fill('缓存策略回查');
    await confirm.getByRole('button', { name: '确认发布' }).click();
    await expect(confirm).toHaveCount(0);
  };
  await publish();
  await expect(remove).toBeFocused();
  await expect(history).toContainText('当前已删除');
  await button(/查看删除前版本/).click();
  await expect(history).toContainText('30 秒');
  const restore = button('恢复为新版本');
  await restore.click();
  const accept = page.getByRole('button', { name: '确认恢复并创建新版本' });
  await expect(accept).toBeVisible();
  const confirm = page.getByRole('dialog', { name: '恢复版本 1 的内容' });
  const verifyCancel = await watchVisibleDialog(confirm);
  await page.keyboard.press('Escape');
  await expect(accept).toHaveCount(0);
  await verifyCancel();
  await expect(restore).toBeFocused();
  await remove.click();
  await expect(history).toContainText('当前已删除');
  await button(/查看删除前版本/).click();
  await restore.click();
  const verifyRestore = await watchVisibleDialog(confirm);
  await accept.click();
  await expect(button('查看版本 3')).toBeFocused();
  await verifyRestore();
  await expect(button('查看版本 3')).toBeInViewport();
  await expect(history).toContainText('30 秒');
  await button(/恢复来源.*版本 1/).click();
  await expect(restore).toBeEnabled();
  await button('查看版本 3').click();
  await publish();
  await expect(button('查看版本 3')).toBeFocused();
  await expect(button('查看版本 3')).toContainText('当前生效');
  await button('关闭').click();
  await expect(open).toBeFocused();
  await expect(row).toContainText('已发布');
  await row.getByText('配置', { exact: true }).click();
  await expect(page.getByRole('dialog', { name: '工作流模板正文' }).locator('#localTtlSeconds')).toHaveValue('30');
});

test('应用缓存的容量和单条上限联动校验，切换同应用租户保留草稿，发布后全局策略不变', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/cache-policies');
  const main = page.locator('main');
  const row = main.locator('tr[data-row-key]').filter({ hasText: 'workflow-template' });
  const edit = row.getByRole('button', { name: /^配\s*置$/ });
  await edit.click();
  const editor = page.getByRole('dialog', { name: '工作流模板正文' });
  const capacity = editor.locator('#maximumWeightBytes');
  const entry = editor.locator('#maximumEntryBytes');
  const save = editor.getByText('保存草稿');
  await expectChoiceTitle(editor, '缓存模式', 'radiogroup');
  await capacity.fill('512');
  await entry.fill('513');
  await editor.locator('#maximumEntries').fill('253');
  await expect(editor.locator('#negativeTtlSeconds')).toBeDisabled();
  await editor.locator('#redisTtlSeconds').fill('91');
  await save.click();
  await expect(editor).toContainText('单条上限不能超过本地容量');
  await expect(entry).toBeFocused();
  await expect(row).toContainText('已发布');
  await capacity.fill('1024');
  await expect(editor).not.toContainText('单条上限不能超过本地容量');
  await save.click();
  await expect(row).toContainText('有待发布草稿');
  const close = editor.getByRole('button', { name: '关闭' });
  await close.click();
  await expect(edit).toBeFocused();
  await switchTenant(page, '研发租户');
  await expect(row).toContainText('有待发布草稿');
  await edit.click();
  await expect(capacity).toHaveValue('1024');
  await expect(entry).toHaveValue('513');
  await expect(editor.locator('#maximumEntries')).toHaveValue('253');
  await expect(editor.locator('#negativeTtlSeconds')).toHaveValue('0');
  await expect(editor.locator('#redisTtlSeconds')).toHaveValue('91');
  await close.click();
  await expect(edit).toBeFocused();
  await switchTenant(page, '演示租户');
  await row.getByText('版本历史').click();
  const history = page.getByRole('dialog', { name: /缓存策略版本/ });
  await history.getByRole('button', { name: '发布', exact: true }).click();
  const confirm = page.getByRole('dialog', { name: '确认发布' });
  await confirm.locator('#metadata-publication-reason').fill('确认新容量');
  await confirm.getByRole('button', { name: '确认发布' }).click();
  await expect(row).toContainText('已发布');
  await history.getByRole('button', { name: '关闭' }).click();
  await main.getByText('全局策略', { exact: true }).click();
  await edit.click();
  await expect(capacity).toHaveValue('16777216');
  await expect(entry).toHaveValue('524288');
});

test('缓存策略的草稿、发布、版本恢复与运行修订按应用隔离，显式全局策略在应用间共享', () => {
  const cacheFor = createCacheCatalog();
  const forApp = (appId: string, admin = true) => {
    const { handle } = cacheFor(appId, (_, global) => !global || admin);
    return (path: string, metadataScope = 'APP', method = 'GET', body: Fields = {}) =>
      handle({
        path,
        params: new URLSearchParams({ metadataScope }),
        method,
        body,
        headers: new Headers(),
        signal: new AbortController().signal
      });
  };
  const a = forApp('10');
  const b = forApp('20');
  const list = '/cache/policies';
  const editor = list + '/metadata-workflow-template-content';
  const revisions = '/metadata-changes/CACHE_POLICY/metadata-workflow-template-content/revisions';
  const limited = forApp('10', false);
  const { releases } = cacheFor('10', (_, global) => !global);
  expect(releases.canRead?.('GLOBAL')).toBe(false);
  expect(releases.sources('CACHE_POLICY', 'GLOBAL')).toEqual([]);
  expect(() => limited(list, 'GLOBAL')).toThrow('权限');
  expect(limited(list)).toEqual(a(list));
  const [first] = a(list) as Fields[];
  const policy = { ...(first.policy as Fields), localTtlSeconds: 74 };
  const draft = { policy, expectedVersion: '1' };
  for (const invalid of [
    { localTtlSeconds: 301 },
    { redisTtlSeconds: 0 },
    { negativeTtlSeconds: 1 },
    { maximumEntries: 10001 },
    { maximumEntryBytes: 1048577 },
    { maximumWeightBytes: '16777217' },
    { localTtlSeconds: 1.5 }
  ]) {
    expect(() => a(editor, 'APP', 'PUT', { ...draft, policy: { ...policy, ...invalid } })).toThrow('场景');
  }
  expect(a(list)).toMatchObject([{ versionNo: '1', policy: { localTtlSeconds: 30 } }]);
  const { metadataRevisionId } = a(editor, 'APP', 'PUT', draft) as Fields;
  const version = revisions + '/' + String(metadataRevisionId);
  expect(a(list)).toMatchObject([{ appId: '10', policy, versionNo: '2' }]);
  expect(b(list)).toMatchObject([{ appId: '20', policy: { localTtlSeconds: 30 }, versionNo: '1' }]);
  const publication = { expectedContentRevision: '2', reason: '发布策略', action: 'PUBLISH' };
  expect(() => b(version)).toThrow();
  expect(() => b(version + '/publication', 'APP', 'POST', publication)).toThrow();
  expect(() => b(editor + '/restore', 'APP', 'POST', { metadataRevisionId, expectedVersion: '1' })).toThrow();
  expect(() => b(list, '')).toThrow('缺少作用域');
  a(version + '/publication', 'APP', 'POST', publication);
  expect(a(list)).toMatchObject([{ versionNo: '3', publishedRevisionId: metadataRevisionId }]);
  expect(() => a(editor, 'APP', 'PUT', { policy, expectedVersion: '2' })).toThrow('记录已变更');
  expect(a('/cache/runtime')).toMatchObject({ observedNodes: [{ appliedRevision: '2' }] });
  expect(b('/cache/runtime')).toMatchObject({ observedNodes: [{ appliedRevision: '1' }] });
  expect(a('/cache/runtime', 'GLOBAL')).toMatchObject({ observedNodes: [{ appliedRevision: '1' }] });
  a(editor, 'GLOBAL', 'PUT', draft);
  expect(b(list, 'GLOBAL')).toMatchObject([{ metadataScope: 'GLOBAL', policy, versionNo: '2' }]);
  expect(b(list)).toMatchObject([{ appId: '20', policy: { localTtlSeconds: 30 }, versionNo: '1' }]);
});

test('按本地时间填写法律保留，校验过期值，确认后按秒刷新、释放并筛选回查', async ({ consolePage: page }) => {
  const start = await page.evaluate(() => new Date(2026, 11, 26, 15, 30).getTime());
  await page.clock.setFixedTime(start);
  await openMenu(page, '/platform/data-retention');
  const main = page.locator('main');
  const catalog = main.getByRole('region', { name: '保留目标' });
  const holds = main.getByRole('region', { name: '法律保留' });
  const refresh = holds.getByRole('button', { name: '刷新保留' });
  const target = catalog.locator('tr[data-row-key="async-job"]');
  await catalog.locator('.ant-pagination-next').click();
  await expect(target).toBeVisible();
  const reload = catalog.getByRole('button', { name: '刷新目标' });
  await reload.click();
  await expect(reload).toBeFocused();
  await target.getByText('创建法律保留').click();
  const drawer = page.getByRole('dialog', { name: '创建法律保留', exact: true });
  const reason = '批次到期复核';
  await drawer.locator('#reason').fill(reason);
  const until = drawer.getByPlaceholder('请选择保留日期与时间');
  const enterTime = async (time: string) => {
    await until.click();
    await until.fill('2026-12-26 15:30:' + time);
    await until.press('Enter');
    await expect(until).toHaveValue('2026-12-26 15:30:' + time);
  };
  const submit = drawer.getByRole('button', { name: '提交法律保留' });
  await enterTime('00');
  await submit.click();
  await expect(drawer).toContainText('请选择未来的保留时间');
  await expect(page.getByText('确认创建保留')).toHaveCount(0);
  await enterTime('01');
  await submit.click();
  const confirm = page.getByRole('dialog', { name: '创建法律保留？' });
  await expect(confirm).toContainText('15:30:01');
  await confirm.getByText('继续编辑').click();
  await expect(drawer.locator('#reason')).toHaveValue(reason);
  await expect(until).toHaveValue('2026-12-26 15:30:01');
  await submit.click();
  await page.clock.setFixedTime(start + 1000);
  const create = confirm.getByRole('button', { name: '确认创建保留' });
  await create.click();
  await expect(confirm).toContainText('保留时间已过，请返回修改');
  await expect(create).toBeDisabled();
  await confirm.getByText('继续编辑').click();
  await expect(drawer.locator('#reason')).toHaveValue(reason);
  await enterTime('02');
  await submit.click();
  await expect(confirm).toContainText('15:30:02');
  await create.click();
  await expect(drawer).toBeHidden();
  const row = holds.locator('tr[data-row-key]').filter({ hasText: reason });
  await expect(row).toContainText('有效');
  await expect(row).toContainText('15:30:02');
  await page.clock.setFixedTime(start + 2000);
  await refresh.click();
  await expect(row).toContainText('已到期');
  const status = main.getByLabel('保留状态');
  await choose(page, status, '未释放（含到期）');
  const query = main.getByRole('button', { name: '查询保留' });
  await query.click();
  await row.getByRole('button', { name: '释放保留' }).click();
  await page.getByText('确认释放').click();
  await expect(row).toHaveCount(0);
  await expect(refresh).toBeFocused();
  await choose(page, status, '已释放');
  await query.click();
  await refresh.click();
  await expect(row).toContainText('已释放');
  await expect(row).not.toContainText('已到期');
  await expect(row.getByRole('button', { name: '释放保留' })).toHaveCount(0);
  await expect(target).toBeVisible();
});

test('缓存目录按场景编码列出全部正文，历史与业务单条上限独立，失焦和提交都不改写越界输入', async ({
  consolePage: page
}) => {
  await openMenu(page, '/platform/cache-policies');
  const rows = page.locator('main tr[data-row-key]').filter({ has: page.getByText('配置', { exact: true }) });
  await expect(rows).toHaveCount(28);
  await expect(rows.first()).toContainText('ai-prompt-content');
  await expect(rows.last()).toContainText('metadata-workflow-template-content');
  await expect(rows.filter({ hasText: '消息发送目标修订' })).toContainText('metadata-messaging-binding-content');
  const history = rows.filter({ hasText: 'metadata-version-content' });
  await history.getByText('配置', { exact: true }).click();
  const editor = page.getByRole('dialog', { name: '元数据历史正文' });
  const local = editor.getByRole('spinbutton', { name: 'L1 TTL（秒）' });
  const redis = editor.getByRole('spinbutton', { name: 'L2 TTL（秒）' });
  const count = editor.getByRole('spinbutton', { name: '最多条数' });
  const size = editor.getByRole('spinbutton', { name: '单条上限（字节）' });
  const save = editor.getByText('保存草稿');
  await expect(editor.getByRole('spinbutton', { name: '空结果 TTL（秒）' })).toBeDisabled();
  await expect(local).toHaveValue('60');
  await expect(redis).toHaveValue('300');
  await expect(count).toHaveValue('10000');
  await expect(size).toHaveValue('524288');
  await local.fill('301');
  await redis.fill('1.5');
  await count.fill('10001');
  await size.fill('524289');
  await save.click();
  await expect(local).toBeFocused();
  await expect(local).toHaveValue('301');
  await expect(redis).toHaveValue('1.5');
  await expect(count).toHaveValue('10001');
  await expect(size).toHaveValue('524289');
  await expect(editor.getByText('请输入 1 至 300 的整数')).toHaveCount(2);
  await expect(editor.getByText('请输入 1 至 10000 的整数')).toBeVisible();
  await expect(editor.getByText('请输入 1 至 524288 的整数')).toBeVisible();
  await expect(history).not.toContainText('有待发布草稿');
  await local.fill('300');
  await redis.fill('1');
  await count.fill('10000');
  await size.fill('524288');
  await editor.getByRole('radio', { name: 'TIERED' }).check();
  await editor.getByRole('switch', { name: 'Redis 故障时允许回源' }).click();
  await save.click();
  await expect(history).toContainText('有待发布草稿');
  await expect(editor.getByRole('button', { name: '保存草稿' })).toBeFocused();
  await expect(editor.getByText('草稿已保存，发布后生效')).toBeInViewport();
  await editor.getByRole('button', { name: '关闭' }).click();
  await expect(history.getByText('配置', { exact: true })).toBeInViewport();
  await history.getByText('配置', { exact: true }).click();
  await expect(editor.getByRole('radio', { name: 'TIERED' })).toBeChecked();
  await expect(editor.getByRole('switch', { name: 'Redis 故障时允许回源' })).not.toBeChecked();
  await expect(redis).toHaveValue('1');
  await editor.getByRole('button', { name: '关闭' }).click();
  const report = rows.filter({ hasText: 'metadata-report-version-content' });
  await report.getByText('配置', { exact: true }).click();
  const form = page.getByRole('dialog', { name: '报表版本正文' });
  await expect(form.getByRole('radio', { name: 'LOCAL' })).toBeChecked();
  await form.locator('#maximumEntryBytes').fill('1048576');
  await form.getByText('保存草稿').click();
  await expect(report).toContainText('有待发布草稿');
});

test('缓存配置保存失败保留输入，重新编辑清除旧提示，成功后键盘焦点留在保存按钮', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/cache-policies');
  const row = page.getByRole('row').filter({ hasText: 'ai-prompt-content' });
  await row.getByText('配置', { exact: true }).click();
  const form = page.getByRole('dialog', { name: 'AI 提示词正文' });
  const ttl = form.locator('#localTtlSeconds');
  const save = form.getByRole('button', { name: '保存草稿' });
  await ttl.fill('82');
  await interrupt(page, /\/cache\/policies\/ai-prompt-content$/, 'send', 'PUT');
  await save.press('Enter');
  const failed = form.getByText(/保存结果未确认|保存失败/);
  await expect(failed).toBeInViewport();
  await expect(ttl).toHaveValue('82');
  await expect(save).toBeFocused();
  await expect(row).not.toContainText('有待发布草稿');
  await ttl.fill('83');
  await expect(failed).toBeHidden();
  await save.press('Enter');
  const saved = form.getByText('草稿已保存，发布后生效');
  await expect(saved).toBeInViewport();
  await expect(save).toBeFocused();
  await expect(row).toContainText('有待发布草稿');
  await ttl.fill('84');
  await expect(saved).toBeHidden();
  await form.getByRole('button', { name: '关闭' }).click();
  await page.getByText('放弃修改', { exact: true }).click();
  await expect(form).toBeHidden();
  await row.getByText('配置', { exact: true }).click();
  await expect(ttl).toHaveValue('83');
});

test('手机法律保留筛选独立翻页、清空条件、展开记录，已释放的记录没有释放动作', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await platform(page);
  await openMenu(page, '/platform/data-retention');
  const main = page.locator('main');
  const targets = main.getByRole('region', { name: '保留目标' });
  const holds = main.getByRole('region', { name: '法律保留' });
  await page.setViewportSize({ width: 360, height: 844 });
  const cards = holds.getByRole('article'),
    targetRows = targets.getByRole('article');
  await expect(cards).toHaveCount(20);
  await targets.locator('.ant-pagination-next').click();
  await expect(targetRows).toHaveCount(9);
  await holds.locator('.ant-pagination-next').click();
  await expect(cards).toHaveCount(2);
  const released = cards.filter({ hasText: '任务抽检完成' });
  await expect(released).toContainText('已释放');
  await expect(released.getByRole('button', { name: '释放保留' })).toHaveCount(0);
  const show = released.getByRole('button', { name: '更多字段' });
  await show.click();
  const hide = released.getByRole('button', { name: '收起字段' });
  await expect(hide).toBeFocused();
  await expect(released).toContainText('释放时间');
  await hide.press('Enter');
  await expect(show).toBeFocused();
  await expect(show).toBeInViewport();
  const filter = main.getByRole('button', { name: /法律保留筛选/ });
  await filter.click();
  await choose(page, main.getByLabel('筛选目标代码'), 'async-job', 'async-job');
  await choose(page, main.getByLabel('保留状态'), '未释放（含到期）');
  const query = main.getByRole('button', { name: '查询保留', exact: true });
  await query.click();
  await expect(filter).toBeFocused();
  await expect(filter).toBeInViewport();
  await expect(query).toBeHidden();
  const active = main.getByRole('group', { name: '生效中的筛选条件' });
  await expect(active).toContainText('async-job');
  await expect(active).toContainText('未释放（含到期）');
  await expect(cards).toHaveCount(2);
  await expect(holds).toContainText('有效');
  await expect(holds).toContainText('已到期');
  await expect(holds.getByRole('button', { name: '释放保留' })).toHaveCount(2);
  await expect(targetRows).toHaveCount(9);
  const status = main.getByRole('combobox', { name: '保留状态' });
  // A clipped but mounted control can pass visibility checks while the next row receives the tap.
  await filter.press('Enter');
  expect(
    await status.evaluate((input) => {
      const box = input.getBoundingClientRect();
      return input
        .closest('.ant-select')
        ?.contains(document.elementFromPoint(box.left + box.width / 2, box.top + box.height / 2));
    })
  ).toBe(true);
  await filter.press('Space');
  await expect(query).toBeHidden();
  await expect(filter).toBeFocused();
  await filter.press('Space');
  await choose(page, status, '已释放');
  await query.press('Enter');
  await expect(cards).toHaveCount(1);
  await expect(holds).toContainText('任务抽检完成');
  await expect(holds.getByRole('button', { name: '释放保留' })).toHaveCount(0);
  await active.getByRole('button', { name: '清空条件' }).click();
  await expect(active).toBeHidden();
  await expect(filter).toBeFocused();
  await expect(filter).toBeInViewport();
  await expect(cards).toHaveCount(20);
  await expect(cards.first()).toContainText('任务执行复核');
  await expect(targetRows).toHaveCount(9);
});

for (const width of [1440, 320]) {
  test('保留目标用键盘增减每页条数后仍能看到分页，鼠标选择返回列表开头 ' + width, async ({ consolePage: page }) => {
    await openMenu(page, '/platform/data-retention');
    await page.setViewportSize({ width, height: width === 320 ? 568 : 930 });
    const targets = page.getByRole('region', { name: '保留目标' });
    const rows = targets.locator('tr[data-row-key]');
    const size = targets.getByRole('combobox', { name: '每页条数' });
    await expect(rows).toHaveCount(20);
    for (const [key, count] of [['ArrowDown', 29], ['ArrowUp', 20], ['ArrowUp', 10], ['ArrowDown', 20]] as const) {
      await size.press('ArrowDown');
      await page.keyboard.press(key);
      await page.keyboard.press('Enter');
      await expect(rows).toHaveCount(count);
      await expect(size).toBeFocused();
      await expect(targets.locator('.ant-pagination-options')).toBeInViewport({ ratio: 1 });
    }
    await choose(page, size, '50 条/页');
    await expect(rows).toHaveCount(29);
    await expect(targets).toBeFocused();
    await expect(rows.first()).toBeInViewport();
  });
}

test('切换保留目标分页时不再展示上一页操作，迟到的结果不抢走法律保留焦点', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await platform(page);
  await openMenu(page, '/platform/data-retention');
  const targets = page.getByRole('region', { name: '保留目标' });
  const holds = page.getByRole('region', { name: '法律保留' });
  const rows = targets.locator('tr[data-row-key]');
  const refresh = holds.getByRole('button', { name: '刷新保留' });
  await expect(rows).toHaveCount(20);
  await expect(holds.locator('tr[data-row-key]')).toHaveCount(20);
  const resume = await holdRead(page, /\/data-retention\/targets$/);
  try {
    await targets.locator('.ant-pagination-item-2').press('Enter');
    await expect(targets).toHaveAttribute('aria-busy', 'true');
    await expect(rows).toHaveCount(0);
    await refresh.focus();
  } finally {
    await resume();
  }
  await expect(rows).toHaveCount(9);
  await expect(refresh).toBeFocused();
  await expect(holds.locator('tr[data-row-key]')).toHaveCount(20);
  await targets.locator('.ant-pagination-item-1').press('Enter');
  await expect(rows).toHaveCount(20);
  await expect(targets.locator('.ant-pagination-item-1')).toBeFocused();
  await expect(targets.locator('.ant-pagination-item-1')).toBeInViewport({ ratio: 1 });
});

for (const width of [320, 1440]) {
  test('空列表等待翻页时加载图标不遮住说明，返回后显示新一页 ' + width, async ({ consolePage: page }) => {
    await openMenu(page, '/platform/data-retention');
    await page.setViewportSize({ width, height: width === 320 ? 568 : 930 });
    const targets = page.getByRole('region', { name: '保留目标' });
    const rows = targets.locator('tr[data-row-key]');
    await expect(rows).toHaveCount(20);
    const resume = await holdRead(page, /\/data-retention\/targets$/);
    try {
      await targets.locator('.ant-pagination-next').click();
      const status = targets.getByRole('status');
      await expect(status).toHaveText('正在加载…');
      await expect(status).toBeInViewport();
      const icon = targets.locator('.ant-spin-spinning');
      await expect(icon).toHaveCount(1);
      await expect(icon).toBeVisible();
      const symbol = await icon.boundingBox();
      const text = await targets.getByText('正在加载…', { exact: true }).boundingBox();
      expect(symbol && text && symbol.x + symbol.width <= text.x).toBe(true);
      await expect(targets.getByText('尚未注册保留目标')).toHaveCount(0);
      await expect(rows).toHaveCount(0);
    } finally {
      await resume();
    }
    await expect(rows).toHaveCount(9);
    await expect(targets.getByText('正在加载…')).toHaveCount(0);
    await expect(rows.first()).toBeInViewport();
  });
}
