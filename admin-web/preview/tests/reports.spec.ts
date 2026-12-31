import { readFile } from 'node:fs/promises';
import { strFromU8, unzipSync } from 'fflate';
import { PDFDocument } from 'pdf-lib';
import { expect, type Locator, type Page } from '@playwright/test';
import {
  expectChoiceTitle,
  test,
  openMenu,
  choose,
  switchTenant,
  mockClipboard,
  selectMenu,
  expectStackedJsonRow
} from './console';
import { holdRequest, interrupt } from './mockTransport';

function button(parent: Page | Locator, name: string) {
  return parent.getByRole('button', { name, exact: true });
}
test.beforeEach(async ({ consolePage: page }) => {
  await openMenu(page, '/platform/reports');
});

test('报表筛选、详情、历史对比和已发布设计只读状态一致', async ({ consolePage: page }) => {
  const rows = page.locator('tr[data-row-key]');
  await expect(rows).toHaveCount(2);
  const keyword = page.getByLabel('报表编码或名称');
  await keyword.fill('未配置的报表');
  await button(page, '查询').click();
  await button(page, '清除筛选').press('Enter');
  await expect(rows).toHaveCount(2);
  await expect(keyword).toHaveValue('');
  await expect(page.getByRole('region', { name: '报表', exact: true })).toBeFocused();
  await keyword.fill('risk-weekly');
  await button(page, '查询').click();
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('风险周报');
  await expect(rows).toContainText('版本 ID 2');
  const copy = await mockClipboard(page);
  await copy(rows, '复制版本 ID', '2');
  await button(rows, '详情').click();
  const drawer = page.getByRole('dialog');
  await expect(drawer).toContainText('risk-weekly');
  await button(drawer, '关闭').last().click();
  await expect(drawer).toBeHidden();
  await button(page, '重置').click();
  await expect(rows).toHaveCount(2);
  await button(rows.first(), '版本历史').click();
  await expect(drawer).toContainText('2 条记录');
  await drawer.getByRole('checkbox').first().check();
  await drawer.getByRole('checkbox').last().check();
  await button(drawer, '比较所选版本').click();
  await expect(drawer).toContainText('经营日报（地区汇总）');
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await button(rows.first(), '设计').click();
  await expect(page.getByText('已发布只读')).toBeVisible();
  await button(page, '继续编辑草稿').click();
  await expect(page.getByLabel('保存草稿')).toBeVisible();
});

test('运行报表后按快照分享，另一个标签页只读，撤销后旧链接失效', async ({ consolePage: page }) => {
  await button(page.locator('tr[data-row-key]').first(), '运行').click();
  await page.getByRole('button', { name: '运行报表' }).click();
  await expect(page.getByText('执行成功', { exact: true })).toBeVisible();
  await expect(page.getByTestId('spreadsheet-viewer-grid')).toContainText('18260');
  await page.getByRole('button', { name: '分享' }).first().click();
  const drawer = page.getByRole('dialog', { name: '报表分享' });
  await drawer.getByText('1 小时').click();
  await button(page, '创建分享链接').click();
  const input = drawer.getByRole('textbox', { name: '分享链接', exact: true });
  await expect(input).toHaveValue(/prototype-hub\.html#\/share\/reports\/demo-report-/);
  await mockClipboard(page, true);
  const copy = button(drawer, '复制分享链接');
  await copy.click();
  await expect
    .poll(() => input.evaluate((node: HTMLInputElement) => [node.selectionStart, node.selectionEnd]))
    .toEqual([0, (await input.inputValue()).length]);
  await copy.click();
  const url = await input.inputValue();
  await expect.poll(() => page.evaluate(() => navigator.clipboard.readText())).toBe(url);
  await button(drawer, '刷新分享记录').click();
  await expect(input).toHaveValue(url);
  const shared = await page.context().newPage();
  await shared.goto(url);
  await expect(shared.getByText('只读分享')).toBeVisible();
  await expect(shared.getByTestId('spreadsheet-viewer-grid')).toContainText('华东');
  await expect(shared.getByRole('button', { name: /分享|导出|设计|发布/ })).toHaveCount(0);
  await button(drawer, '撤销分享').click();
  await button(page, '确认撤销').click();
  await expect(button(page, '确认撤销')).toBeHidden();
  await expect(drawer).toContainText('已撤销');
  await shared.reload();
  await expect(shared.getByText('重试加载')).toBeVisible();
  await expect(shared.getByTestId('spreadsheet-viewer-grid')).toHaveCount(0);
  await shared.close();
  await button(drawer, '关闭').last().click();
  await page.getByRole('button', { name: '返回报表列表' }).click();
  await page.getByRole('tab', { name: '快照记录' }).click();
  const snapshots = page.locator('tr[data-row-key]:visible');
  await expect(snapshots).toHaveCount(2);
  await expect(snapshots.first()).toContainText('未共享');
  await button(snapshots.first(), '查看结果').click();
  await expect(page).toHaveURL(/\/reports\/snapshots\/\d+\/viewer/);
  await expect(page.getByTestId('spreadsheet-viewer-grid')).toContainText('18260');
});

test('新增调度计划，编辑频率、停启用、确认运行并核对定时执行记录', async ({ consolePage: page }) => {
  await page.getByRole('tab', { name: '定时计划' }).click();
  const tab = page.getByRole('tabpanel', { name: '定时计划' });
  await choose(page, tab.getByRole('combobox', { name: '报表', exact: true }), '经营日报');
  await button(tab, '筛选').click();
  await expect(tab.getByText('每日经营日报')).toBeVisible();
  await button(tab, '新建计划').click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('计划名称').fill('工作日经营日报');
  await choose(page, dialog.getByRole('combobox', { name: '执行频率' }), '周一至周五');
  await button(dialog, '保存').click();
  await expect(dialog).toBeHidden();
  const created = tab.getByRole('row').filter({ hasText: '工作日经营日报' });
  await expect(created).toContainText('周一至周五 09:00');
  await expect(created).toContainText('09:00:00');
  await button(created, '编辑').click();
  await dialog.getByLabel('计划名称').fill('地区工作日汇总');
  await button(dialog, '保存').click();
  const row = tab.getByRole('row').filter({ hasText: '地区工作日汇总' });
  await button(row, '停用').click();
  await button(row, '启用').click();
  await button(row, '立即运行').click();
  await button(page, '确认运行').click();
  await expect(dialog).toBeHidden();
  await page.getByRole('tab', { name: '执行记录' }).click();
  await expect(page.locator('tr[data-row-key]:visible').first()).toContainText('定时计划');
  await page.getByRole('tab', { name: '定时计划' }).click();
  await button(row, '上次结果').click();
  await expect(page).toHaveURL(/reports\/snapshots\/\d+\/viewer/);
  await expect(page.getByTestId('spreadsheet-viewer-grid')).toContainText('18260');
});

test('新建报表空值和重复编码定位到字段，继续编辑保留输入，放弃后重新打开复位', async ({ consolePage: page }) => {
  const create = button(page, '新建报表');
  await create.click();
  const dialog = page.getByRole('dialog', { name: '新建报表' });
  const name = dialog.getByLabel('名称', { exact: true });
  const code = dialog.getByLabel('编码', { exact: true });
  const description = dialog.getByLabel('说明', { exact: true });
  const confirm = button(dialog, '创建');
  await expect(name).toBeFocused({ timeout: 3200 });
  await name.fill('  ');
  await confirm.click();
  await expect(name).toBeFocused();
  await name.fill('合并经营日表');
  await confirm.click();
  await expect(code).toBeFocused();
  await code.fill('  ops-daily  ');
  await description.fill('保留说明');
  await dialog.getByText('示例工作簿').click();
  await expectChoiceTitle(dialog, '起始内容', 'radiogroup');
  await confirm.click();
  const conflict = dialog.getByText(/编码是否已被使用/);
  await expect(conflict).toBeVisible({ timeout: 3200 });
  await expect(code).toBeFocused();
  await expect(description).toHaveValue('保留说明');
  await code.fill('consolidated-daily');
  await expect(conflict).toBeHidden();
  await page.keyboard.press('Escape');
  await button(page, '继续编辑').click();
  await expect(name).toHaveValue('合并经营日表');
  await expect(code).toHaveValue('consolidated-daily');
  await expect(dialog.getByRole('radio', { name: '示例工作簿' })).toBeChecked();
  await dialog.getByRole('button', { name: /取.*消/ }).click();
  await button(page, '放弃修改').click();
  await expect(dialog).toBeHidden();
  await expect(create).toBeFocused({ timeout: 3200 });
  await create.click();
  await expect(name).toHaveValue('');
  await expect(code).toHaveValue('');
  await expect(description).toHaveValue('');
  await expect(dialog.getByRole('radio', { name: '示例工作簿' })).not.toBeChecked();
  await expect(name).toBeFocused({ timeout: 2400 });
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(create).toBeFocused();
});

test('从新建报表进入设计器，保存、校验和发布后进入新版本运行页', async ({ consolePage: page }) => {
  await button(page, '新建报表').click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('编码', { exact: true }).fill('sales-test');
  await dialog.getByLabel('名称', { exact: true }).fill('地区业绩');
  await dialog.getByText('示例工作簿').click();
  await button(dialog, '创建').click();
  await expect(page).toHaveURL(/\/reports\/\d+\/designer/);
  await page.getByText('自定义页面', { exact: true }).click();
  await page.getByLabel('保存草稿').click();
  await page.getByLabel('校验').click();
  await button(page, '发布').click();
  await button(page, '确认发布').click();
  const success = page.getByRole('heading', { name: '“地区业绩”发布成功' });
  await expect(success).toBeFocused({ timeout: 3500 });
  await page.keyboard.press('Tab');
  await expect(button(page, '前往运行')).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page).toHaveURL(/\/reports\/sales-test\/viewer/);
  await page.getByRole('button', { name: '运行报表' }).click();
  await expect(page.getByText('执行成功', { exact: true })).toBeVisible();
  await button(page, '返回报表列表').click();
  await page.getByRole('tab', { name: '运行运维' }).click();
  await expect(page.locator('.report-cache-stats')).toContainText('命中9未命中2写入6失效1降级0条目3');
});

test('同一应用跨租户接续草稿和发布，执行记录与快照仅保留在运行租户', async ({ consolePage: page }) => {
  const tab = (name: string) => page.getByRole('tab', { name, exact: true }).click();
  const rows = (name: string) => page.getByRole('tabpanel', { name, exact: true }).locator('tr[data-row-key]');
  const monthly = { hasText: '应用区域月报' };
  const mine = rows('报表资源').filter(monthly);
  const snapshots = rows('快照记录').filter(monthly);
  const executions = rows('执行记录').filter(monthly);
  const change = async (name: string) => {
    await switchTenant(page, name);
    await openMenu(page, '/platform/reports');
    await tab('报表资源');
    await expect(mine).toHaveCount(1, { timeout: 3500 });
  };
  await button(page, '新建报表').click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('编码', { exact: true }).fill('app-regions');
  await dialog.getByLabel('名称', { exact: true }).fill('应用区域月报');
  await dialog.getByText('示例工作簿').click();
  await button(dialog, '创建').click();
  await expect(page).toHaveURL(/\/reports\/\d+\/designer/);
  const designer = page.url().split('#')[1].split('?')[0];
  await page.getByText('自定义页面', { exact: true }).click();
  await page.getByLabel('保存草稿').click();
  await expect(button(page, '校验')).toBeEnabled();
  await change('研发租户');
  await expect(button(mine, '运行')).toHaveCount(0);
  await button(mine, '设计').click();
  await expect.poll(() => page.url().split('#')[1]?.split('?')[0]).toBe(designer);
  await button(page, '校验').click();
  await button(page, '发布').click();
  await button(page, '确认发布').click();
  await button(page, '前往运行').click();
  await button(page, '运行报表').click();
  await expect(page.getByText('执行成功', { exact: true })).toBeVisible();
  await button(page, '返回报表列表').click();
  await tab('快照记录');
  await expect(snapshots).toHaveCount(1);
  const snapshot = await snapshots.getAttribute('data-row-key');
  expect(snapshot).toBeTruthy();
  await tab('运行运维');
  const cache = page.locator('.report-cache-stats');
  await expect(cache).toContainText('条目3');
  const stats = await cache.innerText();
  await change('演示租户');
  await expect(button(mine, '运行')).toBeEnabled();
  await button(mine, '版本历史').click();
  await expect(dialog).toContainText('当前生效');
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await tab('执行记录');
  await expect(rows('执行记录')).toHaveCount(3);
  await expect(executions).toHaveCount(0);
  await tab('快照记录');
  await expect(rows('快照记录')).toHaveCount(1);
  await expect(snapshots).toHaveCount(0);
  await tab('运行运维');
  await expect(cache).toHaveText(stats, { useInnerText: true });
  await change('研发租户');
  await tab('执行记录');
  await expect(executions).toHaveCount(1);
  await tab('快照记录');
  await expect(snapshots).toHaveAttribute('data-row-key', snapshot!);
  await button(snapshots, '查看结果').click();
  await expect(page).toHaveURL(new RegExp('/reports/snapshots/' + snapshot + '/viewer'));
  const metrics = page.getByRole('group', { name: '汇总指标' });
  await expect(metrics.locator('dt')).toHaveText(['profit_rate', 'margin_base', 'revenue_total']);
  await expect(metrics.locator('dd')).toHaveText(['0', '100', '25']);
});

test('运行运维可展开趋势数据、取消清除、按版本清除并在刷新后保留统计', async ({ consolePage: page }) => {
  await page.getByRole('tab', { name: '运行运维' }).click();
  const cache = page.locator('.report-cache-stats');
  await expect(cache).toContainText('失效0');
  await page.getByText('查看数据表', { exact: true }).click();
  await expect(page.locator('table:visible').first()).toBeVisible();
  await page.getByText('查看图表', { exact: true }).click();
  await expect(page.getByText('查看数据表', { exact: true })).toBeVisible();
  const clear = button(page, '清除缓存');
  await expect(clear).toBeDisabled();
  await choose(page, page.getByRole('combobox', { name: '报表', exact: true }), '经营日报');
  await choose(page, page.getByRole('combobox', { name: '版本', exact: true }), '版本 1（已发布）');
  await clear.click();
  await button(page.getByRole('dialog'), '取消').click();
  await expect(cache).toContainText('失效0');
  await clear.click();
  await button(page, '确认清除').click();
  await expect(cache).toContainText('失效1');
  await expect(cache).toContainText('条目1');
  await expect(clear).toBeFocused();
  await button(page, '刷新运维数据').click();
  await expect(cache).toContainText('失效1');
  await expect(cache).toContainText('条目1');
  const runAndCheck = async (name: string) => {
    await page.getByRole('tab', { name: '报表资源' }).click();
    await button(page.locator('tr[data-row-key]').filter({ hasText: name }), '运行').click();
    await button(page, '运行报表').click();
    await expect(page.getByText('执行成功', { exact: true })).toBeVisible();
    await button(page, '返回报表列表').click();
    await page.getByRole('tab', { name: '运行运维' }).click();
    await expect(cache).toBeVisible();
  };
  await runAndCheck('风险周报');
  await expect(cache).toContainText('命中9未命中2写入4失效1');
  await expect(cache).toContainText('条目1');
  await runAndCheck('经营日报');
  await expect(cache).toContainText('命中9未命中3写入5失效1');
  await expect(cache).toContainText('条目2');
});

test('导出按钮从本次快照生成可读的工作簿、PDF 和图片', async ({ consolePage: page }) => {
  await button(page.locator('tr[data-row-key]').first(), '运行').click();
  await page.getByRole('button', { name: '运行报表' }).click();
  await button(page, '导出 Excel').click();
  const downloaded = page.waitForEvent('download');
  await button(page, '下载 XLSX').click();
  const file = await downloaded;
  expect(file.suggestedFilename()).toMatch(/^ops-daily-\d+\.xlsx$/);
  const path = await file.path();
  const archive = unzipSync(await readFile(path!));
  const sheet = strFromU8(archive['xl/worksheets/sheet1.xml']);
  expect(sheet).toContain('华东');
  expect(sheet).toContain('18260');
  for (const format of ['PDF', 'PNG']) {
    await button(page, '导出 ' + format).click();
    const opened = page.context().waitForEvent('page');
    await button(page, '下载 ' + format).click();
    const tab = await opened;
    await tab.waitForURL(/^blob:/);
    const bytes = await page.evaluate(
      async (url) => Array.from(new Uint8Array(await (await fetch(url)).arrayBuffer())),
      tab.url()
    );
    if (format === 'PDF') {
      const document = await PDFDocument.load(Uint8Array.from(bytes));
      expect(document.getPageCount()).toBe(1);
      expect(document.getPage(0).getWidth()).toBeGreaterThan(0);
    } else {
      expect(bytes.slice(0, 8)).toEqual([137, 80, 78, 71, 13, 10, 26, 10]);
      expect(await tab.locator('img').evaluate((node) => (node as HTMLImageElement).naturalWidth)).toBeGreaterThan(100);
    }
    await tab.close();
  }
});

test('已归档报表的详情只读，恢复后可从原来两个版本入口继续', async ({ consolePage: page }) => {
  const row = page.locator('tr[data-row-key]').filter({ hasText: '经营日报' });
  const drawer = page.getByRole('dialog', { name: '报表详情' });
  const more = async (action: string) => {
    await button(row, '更多').click();
    await button(page.getByRole('group', { name: '更多报表操作' }), action).click();
  };
  const inspect = async (enabled: boolean) => {
    await expect(row).toContainText(enabled ? '已启用' : '已归档');
    await expect(button(row, '更多')).toBeFocused({ timeout: 2400 });
    const open = button(row, '详情');
    await open.click();
    await expect(drawer).toContainText('版本 2');
    await expect(drawer).toContainText('版本 1');
    for (const label of ['继续编辑', '查看设计'])
      await expect(button(drawer, label)).toHaveCount(enabled ? 1 : 0, { timeout: 2600 });
    await button(drawer, '关闭').last().click();
    await expect(open).toBeFocused({ timeout: 2600 });
  };
  await more('归档');
  await button(page, '确认归档').click();
  await inspect(false);
  await more('启用');
  await inspect(true);
});

test('报表更多菜单刚展开即可用方向键和 Tab，动画完成不会抢回第一项，Esc 始终关闭', async ({ consolePage: page }) => {
  const row = page.locator('tr[data-row-key]').filter({ hasText: '经营日报' });
  const more = button(row, '更多');
  const actions = page.getByRole('group', { name: '更多报表操作' });
  const records = button(actions, '执行记录');
  const snapshots = button(actions, '快照记录');

  await more.press('Enter');
  await page.keyboard.press('ArrowDown');
  await expect(snapshots).toBeFocused();
  await page.keyboard.press('ArrowUp');
  await expect(records).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(actions).toBeHidden();
  await expect(more).toBeFocused();

  await more.press('Enter');
  await page.keyboard.press('Tab');
  await expect(snapshots).toBeFocused();
  await actions.evaluate(async (group) => {
    const animations = group.closest('.ant-popover')?.getAnimations({ subtree: true }) ?? [];
    await Promise.allSettled(
      animations.filter((a) => a.effect?.getTiming().iterations !== Infinity).map((a) => a.finished)
    );
  });
  await expect(snapshots).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(actions).toBeHidden();
  await expect(more).toBeFocused();

  await more.press('Enter');
  await page.keyboard.press('Escape');
  await expect(actions).toBeHidden();
  await expect(more).toHaveAttribute('aria-expanded', 'false');
  await expect(more).toBeFocused();
});

test('更多菜单用键盘打开弹窗和发布抽屉，关闭后归位，跨页签操作聚焦目标页签', async ({ consolePage: page }) => {
  const row = page.locator('tr[data-row-key]').filter({ hasText: '经营日报' });
  const more = button(row, '更多');
  const pop = page.getByRole('group', { name: '更多报表操作' });
  const dialog = page.getByRole('dialog');
  const open = async (name: string) => {
    await more.press('Enter');
    await expect(button(pop, '执行记录')).toBeFocused();
    await button(pop, name).press('Enter');
    await expect(pop).toBeHidden();
  };
  await open('归档');
  await expect(button(dialog, '取消')).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(more).toBeFocused({ timeout: 2400 });
  await open('跨环境发布');
  await expect(dialog).toContainText('修订 1 · 1');
  await button(dialog, '关闭').first().press('Enter');
  await expect(dialog).toBeHidden();
  await expect(more).toBeFocused({ timeout: 2400 });
  await open('调度');
  await expect(page.getByRole('tab', { name: /定时计划/, selected: true })).toBeFocused();
  await expect(page.locator('tr[data-row-key]')).toContainText('每日经营日报');
});

test('从更多操作取消和确认报表归档，按归档状态筛选，重新启用恢复运行入口', async ({ consolePage: page }) => {
  const row = page.locator('tr[data-row-key]').filter({ hasText: '风险周报' });
  const pop = page.getByRole('group', { name: '更多报表操作' });
  const more = row.getByRole('button', { name: '更多' });
  const run = row.getByRole('button', { name: '运行', exact: true });
  const action = async (name: string) => {
    await more.click();
    await pop.getByRole('button', { name, exact: true }).click();
  };
  const dialog = page.getByRole('dialog');
  await action('归档');
  await expect(dialog).toContainText('风险周报');
  await dialog.getByRole('button', { name: '取消' }).click();
  await expect(dialog).toBeHidden();
  await expect(run).toBeEnabled();
  await expect(more).toBeFocused({ timeout: 2400 });
  await action('归档');
  await dialog.getByRole('button', { name: '确认归档' }).click();
  await expect(row).toContainText('已归档');
  await expect(run).toHaveCount(0);
  await expect(more).toBeFocused({ timeout: 2400 });
  async function checkStatus(enabled: boolean) {
    const history = button(row, '版本历史');
    await history.click();
    const published = dialog.locator('.metadata-version-list li');
    await expect(published).toHaveCount(1);
    await expect(published.filter({ hasText: '当前生效' })).toHaveCount(enabled ? 1 : 0);
    await expect(published).toContainText('已发布');
    await page.keyboard.press('Escape');
    await expect(history).toBeFocused();
  }
  await checkStatus(false);
  await choose(page, page.getByRole('combobox', { name: '启用状态' }), '已归档');
  await page.getByRole('button', { name: '查询', exact: true }).click();
  await expect(page.locator('tr[data-row-key]')).toHaveCount(1);
  await action('启用');
  await expect(row).toBeHidden();
  await expect(page.getByRole('region', { name: '报表', exact: true })).toBeFocused({ timeout: 2400 });
  await page.getByRole('button', { name: '重置', exact: true }).click();
  await expect(row).toContainText('已启用');
  await expect(run).toBeEnabled();
  await checkStatus(true);
  await page.getByRole('tab', { name: '运行运维' }).click();
  await expect(page.locator('.report-cache-stats')).toContainText('失效1降级0条目1');
});

test('报表运维的失败记录导航带入报表和状态，详情可关闭，筛选重置后可查看成功结果', async ({ consolePage: page }) => {
  await page.getByRole('tab', { name: '运行运维' }).click();
  const copy = await mockClipboard(page);
  await copy(page.getByRole('region', { name: '最近失败' }), '复制错误码', 'REPORT_BI_TIMEOUT');
  await page.getByRole('button', { name: '查看失败记录' }).click();
  await expect(page.getByRole('tab', { name: '执行记录' })).toBeFocused({ timeout: 3000 });
  const panel = page.getByRole('tabpanel', { name: '执行记录' });
  const rows = panel.locator('tr[data-row-key]');
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('风险周报');
  await rows.getByRole('button', { name: '详情' }).click();
  const details = page.getByRole('dialog', { name: '执行详情' });
  await expect(details).toContainText('查询超过演示时限');
  await page.keyboard.press('Escape');
  await expect(details).toBeHidden();
  await panel.getByRole('button', { name: '重置', exact: true }).click();
  await expect(rows).toHaveCount(3);
  await rows.filter({ hasText: '成功' }).getByRole('button', { name: '详情' }).click();
  await details.getByRole('button', { name: '查看结果' }).click();
  await expect(page.getByTestId('spreadsheet-viewer-grid')).toContainText('18260');
});

test('手动运行先排队，执行中可取消，重新运行成功后只生成一份快照', async ({ consolePage: page }) => {
  const row = page.locator('tr[data-row-key]').filter({ hasText: '风险周报' });
  await button(row, '运行').click();
  await expect(page).toHaveURL(/\/reports\/risk-weekly\/viewer/);
  await button(page, '运行报表').click();
  await expect(page.getByText('排队中', { exact: true })).toBeVisible();
  await expect(page.getByText('执行中', { exact: true })).toBeVisible();
  await button(page, '取消执行').click();
  await expect(page.getByText('已取消', { exact: true })).toBeVisible();
  await expect(button(page, '取消执行')).toBeHidden();
  const grid = page.getByTestId('spreadsheet-viewer-grid');
  await expect(grid).toBeHidden();
  await button(page, '运行报表').click();
  await expect(grid).toContainText('18260');
  await button(page, '返回报表列表').click();
  await page.getByRole('tab', { name: '执行记录' }).click();
  const entries = page
    .getByRole('tabpanel', { name: '执行记录' })
    .locator('tr[data-row-key]')
    .filter({ hasText: '风险周报' });
  await expect(entries).toHaveCount(3);
  await expect(entries.filter({ hasText: '已取消' })).toHaveCount(1);
  await expect(entries.filter({ hasText: '已取消' }).getByRole('button', { name: '查看结果' })).toHaveCount(0);
  await page.getByRole('tab', { name: '快照记录' }).click();
  await expect(
    page.getByRole('tabpanel', { name: '快照记录' }).locator('tr[data-row-key]').filter({ hasText: '风险周报' })
  ).toHaveCount(1);
});

test('同一快照的 1 天与默认 7 天分享按各自期限到期，刷新、取消撤销或重开抽屉均不泄露旧链接', async ({
  consolePage: page
}) => {
  await button(page.locator('tr[data-row-key]').first(), '运行').click();
  await button(page, '运行报表').click();
  await expect(page.getByTestId('spreadsheet-viewer-grid')).toContainText('18260');
  const now = Date.now();
  const day = 86400000;
  await page.clock.setFixedTime(now);
  const open = () => button(page, '分享').first().click();
  const drawer = page.getByRole('dialog', { name: '报表分享' });
  const input = drawer.getByRole('textbox', { name: '分享链接', exact: true });
  const close = () => button(drawer, '关闭').last().click();
  await open();
  await expect(drawer.getByRole('radio', { name: '7 天' })).toBeChecked();
  await button(drawer, '创建分享链接').click();
  const long = await input.inputValue();
  await drawer.getByText('1 天', { exact: true }).click();
  await button(drawer, '创建分享链接').click();
  await expect(input).not.toHaveValue(long);
  const short = await input.inputValue();
  await expect(drawer.getByText('生效中', { exact: true })).toHaveCount(2);
  await button(drawer, '撤销分享').first().click();
  await page
    .getByRole('dialog')
    .filter({ has: page.getByText('确认撤销', { exact: true }) })
    .getByText('取消', { exact: true })
    .click();
  await expect(input).toHaveValue(short);
  await close();
  await expect(drawer).toBeHidden();
  const tab = await page.context().newPage();
  await tab.goto(short);
  await expect(tab.getByTestId('spreadsheet-viewer-grid')).toContainText('18260');
  await page.clock.setFixedTime(now + day);
  await tab.reload();
  await expect(tab.getByText('重试加载')).toBeVisible();
  await tab.goto(long);
  await expect(tab.getByTestId('spreadsheet-viewer-grid')).toContainText('18260');
  await open();
  await expect(input).toHaveCount(0);
  await expect(drawer.getByText('已过期', { exact: true })).toHaveCount(1);
  await expect(button(drawer, '撤销分享')).toHaveCount(1);
  await close();
  await page.clock.setFixedTime(now + 7 * day - 1);
  await tab.reload();
  await expect(tab.getByTestId('spreadsheet-viewer-grid')).toContainText('18260');
  await page.clock.setFixedTime(now + 7 * day);
  await tab.reload();
  await expect(tab.getByText('重试加载')).toBeVisible();
  await expect(tab.getByTestId('spreadsheet-viewer-grid')).toHaveCount(0);
  await tab.close();
  await open();
  await expect(drawer.getByText('已过期', { exact: true })).toHaveCount(2);
  await expect(button(drawer, '撤销分享')).toHaveCount(0);
});

test('快照整本打印渲染实际工作表，打印结束清理预览，重复打印保留快照', async ({ consolePage: page }) => {
  await page.getByRole('tab', { name: '快照记录' }).click();
  const snapshots = page.locator('tr[data-row-key]:visible');
  await button(snapshots.first(), '查看结果').click();
  const grid = page.getByTestId('spreadsheet-viewer-grid');
  await expect(grid).toContainText('18260');
  const printed: string[] = [];
  await page.exposeFunction('capturePrintedReport', (body: string) => printed.push(body));
  // Keep the browser's native print dialog closed while exercising both access checks and the full document.
  await page.addInitScript(() => {
    if (window.frameElement?.getAttribute('title') !== '完整工作簿打印') return;
    window.print = () => {
      void (window as Window & { capturePrintedReport?: (body: string) => void }).capturePrintedReport?.(
        document.body.innerText
      );
      window.dispatchEvent(new Event('afterprint'));
    };
  });
  const print = button(page, '打印整本报表');
  const request = /\/report-snapshots\/\d+\/viewer$/;
  const release = await holdRequest(page, request, 'GET');
  await print.click();
  const cancel = button(page, '取消打印准备');
  await expect(cancel).toBeVisible();
  await cancel.press('Enter');
  await release();
  await expect(cancel).toBeHidden();
  await expect(print).toBeFocused();
  await expect(grid).toContainText('18260');
  // The second authorization runs after the temporary frame is mounted.
  const firstCheck = await holdRequest(page, request, 'GET');
  await print.click();
  await expect(cancel).toBeVisible();
  const finalCheck = await holdRequest(page, request, 'GET');
  await firstCheck();
  const frame = page.locator('iframe[title="完整工作簿打印"]');
  await expect(frame).toHaveCount(1);
  await cancel.click();
  await expect(frame).toHaveCount(0);
  await finalCheck();
  await expect(print).toBeFocused();
  await interrupt(page, request, 'send', 'GET');
  await print.click();
  const retry = button(page, '重试打印');
  await expect(retry).toBeVisible();
  await expect(button(page, '异步导出完整 PDF')).toBeEnabled();
  await expect(frame).toHaveCount(0);
  expect(printed).toEqual([]);
  const search = page.getByRole('textbox', { name: '查找当前页单元格' });
  for (const count of [1, 2]) {
    if (count === 1) await retry.click();
    else {
      const authorize = await holdRequest(page, request, 'GET');
      await print.click();
      await expect(cancel).toBeVisible();
      await search.fill('华东');
      await expect(grid.locator('[aria-current="true"]')).toHaveText('华东');
      await authorize();
    }
    await expect.poll(() => printed.length).toBe(count);
    expect(printed[count - 1]).toContain('华东');
    expect(printed[count - 1]).toContain('18260');
    await expect(frame).toHaveCount(0);
    await expect(grid).toContainText('18260');
    await expect(print).toBeEnabled();
    await expect(count === 1 ? print : search).toBeFocused();
  }
});

test('发布新版后编辑调度，清空固定版本保留原锁定版本，通知和分享策略随保存生效，取消切换不改计划', async ({
  consolePage: page
}) => {
  await button(page.locator('tr[data-row-key]').first(), '设计').click();
  await button(page, '继续编辑草稿').click();
  await page.getByLabel('校验', { exact: true }).click();
  await expect(button(page, '发布')).toBeEnabled();
  await button(page, '发布').click();
  await button(page, '确认发布').click();
  await button(page, '前往运行').click();
  await button(page, '运行报表').click();
  await expect(page.locator('.spreadsheet-viewer-meta')).toContainText('版本 2（ID 3）');
  await button(page, '返回报表列表').click();
  const history = button(page.locator('tr[data-row-key]').filter({ hasText: '经营日报' }), '版本历史');
  await history.click();
  const items = page.getByRole('dialog').locator('.metadata-version-list li');
  await expect(items).toHaveCount(2);
  await expect(items.filter({ hasText: '版本 1' })).toContainText('历史归档');
  await expect(items.filter({ hasText: '版本 2' })).toContainText('当前生效');
  await page.keyboard.press('Escape');
  await expect(history).toBeFocused();
  const plans = page.getByRole('tab', { name: '定时计划' });
  const snapshots = page.getByRole('tabpanel', { name: '快照记录' }).locator('tr[data-row-key]');
  await page.getByRole('tab', { name: '快照记录' }).click();
  await expect(snapshots.first()).toContainText('版本 2（已发布）');
  await expect(snapshots.nth(1)).toContainText('版本 1（历史归档）');
  await plans.click();
  const row = page.getByRole('row').filter({ hasText: '每日经营日报' });
  const edit = () => button(row, '编辑').click();
  const dialog = page.getByRole('dialog', { name: '编辑调度计划' });
  await edit();
  const version = dialog
    .locator('.ant-select')
    .filter({ has: page.getByRole('combobox', { name: '固定版本', exact: true }) });
  await expect(version).toContainText('版本 1（历史归档）');
  await version.hover();
  await version.locator('.ant-select-clear').click();
  await expect(version).toContainText('保留原版本');
  const toggle = dialog.getByRole('switch', { name: '启用计划' });
  await expect(toggle).toBeChecked();
  await toggle.click();
  for (const [policy, key, value] of [
    ['通知策略', 'topic', 'monthly'],
    ['分享策略', 'delivery', 'internal']
  ]) {
    await button(dialog, '新增' + policy).click();
    await dialog.getByLabel(policy + '键 1', { exact: true }).fill(key);
    await dialog.getByLabel(policy + '值 1', { exact: true }).fill(value);
  }
  await button(dialog, '保存').click();
  await expect(dialog).toBeHidden();
  await expect(button(row, '启用')).toBeEnabled();
  await edit();
  await expect(version).toContainText('版本 1（历史归档）');
  await expect(dialog.getByLabel('通知策略值 1')).toHaveValue('monthly');
  await expect(dialog.getByLabel('分享策略值 1')).toHaveValue('internal');
  await expect(toggle).not.toBeChecked();
  const mode = dialog.getByRole('combobox', { name: '版本选择模式' });
  await choose(page, mode, '跟随当前路由策略');
  await expect(version).toBeHidden();
  await button(dialog, '删除通知策略 1').click();
  await button(dialog, '取消').click();
  await page.getByText('继续编辑', { exact: true }).click();
  await expect(dialog.getByLabel('通知策略值 1')).toBeHidden();
  await button(dialog, '取消').click();
  await page.getByText('放弃修改', { exact: true }).click();
  await expect(dialog).toBeHidden();
  await button(row, '启用').click();
  await button(row, '立即运行').click();
  await button(page, '确认运行').click();
  await page.getByRole('tab', { name: '快照记录' }).click();
  await expect(snapshots).toHaveCount(3);
  await expect(snapshots.first()).toContainText('版本 1（历史归档）');
  await plans.click();
  await button(row, '停用').click();
  await edit();
  await expect(dialog.getByLabel('通知策略值 1')).toHaveValue('monthly');
  await expect(version).toContainText('版本 1（历史归档）');
  const pinned = dialog.getByRole('combobox', { name: '固定版本', exact: true });
  await pinned.press('ArrowDown');
  const options = await selectMenu(page, pinned);
  await expect(options).not.toContainText('版本 1');
  await options.getByTitle('版本 2（已发布）', { exact: true }).click();
  await toggle.click();
  await button(dialog, '保存').click();
  await expect(button(row, '停用')).toBeEnabled();
  await edit();
  await expect(version).toContainText('版本 2（已发布）');
});

test('报表详情中的当前发布版可直接查看设计，设计器返回列表，抽屉支持键盘关闭', async ({ consolePage: page }) => {
  const first = page.locator('tr[data-row-key]').first();
  await button(first, '详情').click();
  const drawer = page.getByRole('dialog', { name: '报表详情' });
  const view = button(drawer, '查看设计');
  await expect(view).toHaveCount(1);
  await view.click();
  await expect(drawer).toBeHidden();
  await expect(page.getByText('已发布只读')).toBeVisible();
  await button(page, '返回').click();
  await button(first, '详情').click();
  await expect(view).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await expect(button(first, '详情')).toBeFocused();
});

test('执行按触发、状态、请求人和追踪 ID 筛选，详情返回后重置，再从成功记录跳到结果', async ({ consolePage: page }) => {
  await page.getByRole('tab', { name: '执行记录' }).click();
  const tab = page.getByRole('tabpanel', { name: '执行记录' });
  const rows = tab.locator('tr[data-row-key]');
  const filter = button(tab, '筛选');
  const combo = (name: string) => tab.getByRole('combobox', { name, exact: true });
  await expect(rows).toHaveCount(3);
  await choose(page, combo('报表'), '风险周报');
  await choose(page, combo('触发'), '定时计划');
  await choose(page, combo('状态'), '执行失败');
  await choose(page, combo('请求人'), '常飞', 'adm');
  await filter.click();
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('风险周报');
  const details = button(rows, '详情');
  await details.click();
  const drawer = page.getByRole('dialog', { name: '执行详情' });
  await expect(drawer).toContainText('查询超过演示时限');
  await expect(button(drawer, '查看结果')).toHaveCount(0);
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await expect(details).toBeFocused();
  const trace = tab.getByPlaceholder('输入追踪 ID');
  await trace.fill('report-trace-1');
  await filter.click();
  await expect(rows).toHaveCount(0);
  await expect(tab.getByText('没有符合筛选条件的记录')).toBeVisible();
  await button(tab, '清除筛选').click();
  await expect(rows).toHaveCount(3);
  await expect(trace).toHaveValue('');
  await tab.getByPlaceholder('开始时间').click();
  await page.getByText('近 7 天', { exact: true }).click();
  await trace.fill('  report-trace-1  ');
  await filter.click();
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('执行成功');
  await expect(page).toHaveURL(/executionCreatedFrom=/);
  await expect(page).toHaveURL(/executionCreatedTo=/);
  await details.click();
  await button(drawer, '查看结果').click();
  await expect(page).toHaveURL(/reports\/snapshots\/1\/viewer/);
  await expect(page.getByTestId('spreadsheet-viewer-grid')).toContainText('18260');
});
test('快照按报表、共享和导出状态组合筛选，切换报表重载版本，详情可关闭和查看结果', async ({ consolePage: page }) => {
  await page.getByRole('tab', { name: '快照记录' }).click();
  const tab = page.getByRole('tabpanel', { name: '快照记录' });
  const combo = (name: string) => tab.getByRole('combobox', { name, exact: true });
  const rows = tab.locator('tr[data-row-key]');
  const filter = button(tab, '筛选');
  await expect(rows).toHaveCount(1);
  await expect(combo('版本')).toBeDisabled();
  await choose(page, combo('报表'), '经营日报');
  await expect(combo('版本')).toBeEnabled();
  await choose(page, combo('版本'), '版本 2（草稿）');
  await filter.click();
  await expect(rows).toHaveCount(0);
  await choose(page, combo('报表'), '风险周报');
  await expect(tab.getByText('全部版本', { exact: true })).toBeVisible();
  await choose(page, combo('报表'), '经营日报');
  await choose(page, combo('版本'), '版本 1（已发布）');
  await choose(page, combo('共享状态'), '已共享');
  await filter.click();
  await expect(rows).toHaveCount(0);
  await choose(page, combo('共享状态'), '未共享');
  await filter.click();
  await expect(rows).toHaveCount(1);
  await choose(page, combo('导出状态'), '已完成');
  await filter.click();
  await expect(rows).toHaveCount(0);
  await button(tab, '重置').click();
  await expect(combo('版本')).toBeDisabled();
  await expect(rows).toHaveCount(1);
  const details = button(rows, '详情');
  await details.click();
  const drawer = page.getByRole('dialog', { name: '快照详情' });
  await expect(drawer).toContainText('经营日报');
  const copy = await mockClipboard(page);
  for (const label of ['快照 ID', '执行 ID']) {
    const row = drawer.getByRole('row').filter({ hasText: label });
    const value = (await row.locator('.ant-descriptions-item-content').innerText()).trim();
    expect(value).toMatch(/^[1-9]\d*$/);
    await copy(row, '复制' + label, value);
  }
  await button(drawer, '关闭').first().click();
  await expect(drawer).toBeHidden();
  await expect(details).toBeFocused();
  await details.click();
  await button(drawer, '查看结果').click();
  await expect(page.getByTestId('spreadsheet-viewer-grid')).toContainText('18260');
});

test('手机上筛选执行记录并查看快照，返回后保留查询，重置恢复三种状态', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.getByRole('tab', { name: '执行记录' }).click();
  const tab = page.getByRole('tabpanel', { name: '执行记录' });
  const toggle = tab.getByRole('button', { name: /查询条件/ });
  await toggle.click();
  await button(tab, '近 7 天').click();
  const trace = tab.getByRole('textbox', { name: '追踪 ID' });
  await trace.fill('report-trace-1');
  await button(tab, '筛选').click();
  const cards = tab.getByRole('article');
  await expect(cards).toHaveCount(1);
  await button(cards, '详情').click();
  await button(page.getByRole('dialog', { name: '执行详情' }), '查看结果').click();
  await expect(page.getByTestId('spreadsheet-viewer-grid')).toContainText('18260');
  await button(page, '返回报表列表').click();
  await expect(cards).toHaveCount(1);
  await expect(toggle).toContainText('已应用');
  await toggle.click();
  await expect(trace).toHaveValue('report-trace-1');
  await expect(button(tab, '清除时间')).toBeEnabled();
  await button(tab, '重置').click();
  await expect(cards).toHaveCount(3);
  await expect(cards).toHaveText([/执行成功/, /执行中/, /执行失败/]);
  await expect(trace).toHaveValue('');
  await expect(page).toHaveURL(/reports\?tab=executions$/);
});

test('手机手填报表提交日期和时分秒，反向区间禁用筛选，清除后回到完整记录', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.getByRole('tab', { name: '执行记录' }).click();
  const tab = page.getByRole('tabpanel', { name: '执行记录' });
  const toggle = tab.getByRole('button', { name: /查询条件/ });
  const cards = tab.getByRole('article');
  await expect(cards).toHaveCount(3);
  await toggle.click();
  const apply = button(tab, '筛选');
  const field = (suffix: string) => tab.getByLabel('提交时间' + suffix, { exact: true });
  const enter = async (suffix: string, value: string) => {
    const input = field(suffix);
    await input.fill(value);
    await input.press('Enter');
    await expect(input).toHaveValue(value);
  };
  await enter('起点日期', '2099-01-03');
  await expect(field('起点时间')).toHaveValue('00:00:00');
  await enter('终点日期', '2099-01-02');
  await expect(field('终点时间')).toHaveValue('23:59:59');
  await expect(tab).toContainText('结束时间不能早于开始时间');
  await expect(apply).toBeDisabled();
  await expect(cards).toHaveCount(3);
  await enter('起点日期', '2099-01-02');
  await enter('起点时间', '12:15:04');
  await enter('终点时间', '12:15:03');
  await expect(apply).toBeDisabled();
  await enter('终点时间', '12:15:04');
  await expect(apply).toBeEnabled();
  await apply.click();
  await expect(tab.getByText('没有符合筛选条件的记录')).toBeVisible();
  await expect(toggle).toBeFocused();
  await expect(page).toHaveURL(/executionCreatedFrom=.*2099/);
  await toggle.click();
  await expect(field('终点时间')).toHaveValue('12:15:04');
  await button(tab, '清除时间').click();
  await expect(field('起点时间')).toBeDisabled();
  await expect(field('终点日期')).toHaveValue('');
  await apply.click();
  await expect(cards).toHaveCount(3);
  await expect(page).not.toHaveURL(/executionCreated(From|To)=/);
  await toggle.click();
  await button(tab, '今天').click();
  await expect(field('起点时间')).toHaveValue('00:00:00');
  await expect(field('终点时间')).toHaveValue('23:59:59');
  await button(tab, '近 24 小时').click();
  await expect
    .poll(async () => (await field('终点时间').inputValue()) === (await field('起点时间').inputValue()))
    .toBe(true);
  await apply.click();
  await expect(toggle).toContainText('已应用');
  await expect(cards).toHaveCount(3);
});

test('报表停用时也校验执行时区，修正偏移后可启用，取消编辑保留上次计划', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 657, height: 989 });
  await page.getByRole('tab', { name: '定时计划' }).click();
  const tab = page.getByRole('tabpanel', { name: '定时计划' });
  await button(tab, '新建计划').click();
  const dialog = page.getByRole('dialog');
  await choose(page, dialog.getByRole('combobox', { name: '报表', exact: true }), '经营日报');
  await dialog.getByLabel('计划名称').fill('周一地区复核');
  await choose(page, dialog.getByRole('combobox', { name: '执行频率' }), '每周');
  await dialog.getByRole('switch', { name: '启用计划' }).click();
  const zone = dialog.getByLabel('执行时区');
  const save = button(dialog, '保存');
  for (const value of ['Asia/NoSuchZone', 'UTC+18:01']) {
    await zone.fill(value);
    await zone.press('Tab');
    await save.click();
    await expect(zone).toBeFocused({ timeout: 3500 });
    await expect(dialog).toContainText('请输入有效时区');
    await expect(dialog.getByLabel('计划名称')).toHaveValue('周一地区复核');
    await expect(dialog.getByRole('switch', { name: '启用计划' })).not.toBeChecked();
  }
  await zone.fill('UTC+08:00');
  await zone.press('Tab');
  await save.click();
  await expect(dialog).toBeHidden();
  const plan = tab.getByRole('article', { name: '周一地区复核' });
  await expect(plan).toContainText('已停用');
  await expect(plan).toContainText('UTC+08:00');
  await button(plan, '启用').press('Enter');
  await expect(plan).toContainText('已启用');
  await expect(plan).toContainText(/下次触发 \d{4}-\d{2}-\d{2} 09:00:00/);
  await button(plan, '编辑').click();
  await expect(zone).toHaveValue('UTC+08:00');
  await zone.fill('Asia/NoSuchZone');
  await zone.press('Tab');
  await save.click();
  await expect(zone).toBeFocused();
  await button(dialog, '取消').click();
  await button(page, '放弃修改').click();
  await expect(dialog).toBeHidden();
  await expect(plan).toContainText('UTC+08:00');
  await expect(plan).toContainText('已启用');
});

test('定时计划状态切换和失败重试回到本行，重新编辑保存会清除旧错误', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 657, height: 989 });
  await page.getByRole('tab', { name: '定时计划' }).click();
  const plan = page.getByRole('article', { name: '每日经营日报' });
  await button(plan, '停用').press('Enter');
  await expect(plan).toContainText('已停用');
  await expect(button(plan, '启用')).toBeFocused();
  const endpoint = /\/reports\/\d+\/schedules\/\d+\/enable$/;
  await interrupt(page, endpoint, 'send');
  await button(plan, '启用').press('Space');
  const error = page.getByText(/启用调度失败/);
  await expect(error).toBeVisible();
  await expect(plan).toContainText('已停用');
  await expect(button(plan, '启用')).toBeFocused();
  await button(plan, '编辑').click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('计划名称').fill('经营日报新名称');
  await button(dialog, '保存').click();
  await expect(dialog).toBeHidden();
  const renamed = page.getByRole('article', { name: '经营日报新名称' });
  await expect(renamed).toContainText('已停用');
  await expect(error).toBeHidden();
  await button(renamed, '启用').click();
  await expect(button(renamed, '停用')).toBeFocused();
  await expect(renamed).toContainText('已启用');
});

test('定时计划停用响应丢失只回查原状态，等待期间移到刷新按钮不抢焦点', async ({ consolePage: page }) => {
  await page.getByRole('tab', { name: '定时计划' }).click();
  const tab = page.getByRole('tabpanel', { name: '定时计划' });
  const plan = tab.getByRole('row').filter({ hasText: '每日经营日报' });
  await interrupt(page, /\/reports\/\d+\/schedules\/\d+\/disable$/, 'response');
  await button(plan, '停用').click();
  await expect(plan).toContainText('已停用');
  await expect(button(plan, '启用')).toBeFocused();
  await expect(tab.getByText(/停用调度失败/)).toBeHidden();
  const resume = await holdRequest(page, /\/reports\/\d+\/schedules\/\d+\/enable$/, 'POST');
  await button(plan, '启用').click();
  await expect(button(plan, '编辑')).toBeDisabled();
  const refresh = button(tab, '刷新');
  await refresh.focus();
  await resume();
  await expect(plan).toContainText('已启用');
  await expect(refresh).toBeFocused();
});

test('报表自定义频率拦截无效 Cron，按工作日步长和每月最后工作日计算触发时间', async ({ consolePage: page }) => {
  await page.getByRole('tab', { name: '定时计划' }).click();
  const tab = page.getByRole('tabpanel', { name: '定时计划' });
  await button(tab, '新建计划').click();
  const dialog = page.getByRole('dialog');
  await choose(page, dialog.getByRole('combobox', { name: '报表', exact: true }), '经营日报');
  await dialog.getByLabel('计划名称').fill('地区汇总自定义');
  const frequency = dialog.getByRole('combobox', { name: '执行频率' });
  await choose(page, frequency, '自定义 Cron');
  const cron = dialog.getByRole('textbox', { name: 'Cron', exact: true });
  const save = button(dialog, '保存');
  for (const bad of ['0 0 8 * *', '0 60 9 * * *', '0 0/0 9 * * *']) {
    await cron.fill(bad);
    await save.click();
    await expect(dialog).toContainText('有效的六段 Cron', { timeout: 3200 });
    await expect(cron).toHaveValue(bad);
    await expect(cron).toBeFocused();
  }
  const stepped = '0 */15 8-18 * * MON-FRI';
  await cron.fill(stepped);
  await save.click();
  await expect(dialog).toBeHidden();
  const row = tab.getByRole('row').filter({ hasText: '地区汇总自定义' });
  await expect(row).toContainText(stepped);
  await expect(row).toContainText(/\d{4}-\d{2}-\d{2} (0[89]|1[0-8]):(00|15|30|45):00/);
  await button(row, '编辑').click();
  await expect(cron).toHaveValue(stepped);
  await cron.fill('0 30 17 LW * ?');
  await save.click();
  await expect(dialog).toBeHidden();
  await expect(row).toContainText('0 30 17 LW * ?');
  await expect(row).toContainText(/\d{4}-\d{2}-(2[6-9]|3[01]) 17:30:00/);
  await button(row, '编辑').click();
  await choose(page, frequency, '每月');
  await expect(cron).toBeHidden();
  await expect(dialog.getByRole('combobox', { name: '每月执行日' })).toBeVisible();
  await button(dialog, '取消').click();
  await button(page, '放弃修改').click();
  await expect(row).toContainText('0 30 17 LW * ?');
});

test('平板和手机上通知与分享策略的标签不遮挡输入框，鼠标可选布尔值，保存后取消删除保留原值', async ({
  consolePage: page
}) => {
  await page.setViewportSize({ width: 657, height: 989 });
  await page.getByRole('tab', { name: '定时计划' }).click();
  const tab = page.getByRole('tabpanel', { name: '定时计划' });
  const row = tab.getByRole('row').filter({ hasText: '每日经营日报' });
  await button(row, '编辑').click();
  const dialog = page.getByRole('dialog');
  async function pick(name: string, text: string) {
    const field = dialog.getByRole('combobox', { name, exact: true });
    await dialog
      .locator('.ant-select-selector')
      .filter({ has: page.getByRole('combobox', { name, exact: true }) })
      .click();
    await expect(field).toHaveAttribute('aria-expanded', 'true');
    await (await selectMenu(page, field)).getByTitle(text, { exact: true }).click();
    await expect(field).toHaveAttribute('aria-expanded', 'false');
  }
  for (const [index, prefix] of ['通知策略', '分享策略'].entries()) {
    if (index) await page.setViewportSize({ width: 375, height: 780 });
    await button(dialog, '新增' + prefix).click();
    const name = dialog.getByLabel(prefix + '键 1', { exact: true });
    await expect(name).toBeFocused();
    await name.fill('enabled');
    await expectStackedJsonRow(name);
    await pick(prefix + '类型 1', '布尔');
    await pick(prefix + '值 1', index ? 'false' : 'true');
  }
  await button(dialog, '保存').click();
  await expect(dialog).toBeHidden();
  await button(row, '编辑').click();
  for (const [index, prefix] of ['通知策略', '分享策略'].entries()) {
    const policy = dialog
      .locator('.json-entry-list__card')
      .filter({ has: page.getByLabel(prefix + '键 1', { exact: true }) });
    await expect(policy).toContainText(index ? 'false' : 'true');
    await button(dialog, '删除' + prefix + ' 1').click();
    await expect(button(dialog, '新增' + prefix)).toBeFocused();
  }
  await button(dialog, '取消').click();
  await button(page, '放弃修改').click();
  await expect(dialog).toBeHidden();
  await button(row, '编辑').click();
  await expect(dialog.getByLabel('通知策略键 1')).toHaveValue('enabled');
  await expect(dialog.getByLabel('分享策略键 1')).toHaveValue('enabled');
  await button(dialog, '取消').click();
  await expect(dialog).toBeHidden();
});

test('取消回执丢失后可再次取消同一执行，焦点回运行且不会生成快照', async ({ consolePage: page }) => {
  const row = page.locator('tr[data-row-key]').filter({ hasText: '风险周报' });
  await button(row, '运行').click();
  const run = button(page, '运行报表');
  const cancel = button(page, '取消执行');
  await expect(run).toBeVisible();
  const finishRead = await holdRequest(page, /\/report-executions\/\d+$/, 'GET');
  await interrupt(page, /\/report-executions\/\d+\/cancel$/, 'response');
  await run.click();
  await cancel.click();
  await expect(page.getByText('网络异常', { exact: true })).toBeVisible();
  await expect(cancel).toBeFocused();
  await cancel.press('Enter');
  await expect(page.getByText('已取消', { exact: true })).toBeVisible({ timeout: 3000 });
  await finishRead();
  await expect(run).toBeFocused();
  await expect(cancel).toBeHidden();
  await expect(page.getByText(/网络异常|执行已结束/)).toHaveCount(0);
  await button(page, '返回报表列表').click();
  const records = async (name: string) => {
    await page.getByRole('tab', { name }).click();
    return page.getByRole('tabpanel', { name }).locator('tr[data-row-key]').filter({ hasText: '风险周报' });
  };
  const executions = await records('执行记录');
  await expect(executions).toHaveCount(2);
  await expect(executions.filter({ hasText: '已取消' })).toHaveCount(1);
  await expect(await records('快照记录')).toHaveCount(0);
});
test('提交响应丢失后按原请求重试，失焦按钮回到运行并只产生一次成功执行和快照', async ({ consolePage: page }) => {
  const row = page.locator('tr[data-row-key]').filter({ hasText: '风险周报' });
  await button(row, '运行').click();
  const run = button(page, '运行报表');
  await expect(run).toBeVisible();
  await interrupt(page, /\/reports\/risk-weekly\/executions$/, 'response');
  await run.click();
  const retry = button(page, '重试原请求');
  await retry.click();
  await expect(retry).toBeHidden();
  await expect(run).toBeFocused();
  await expect(page.getByTestId('spreadsheet-viewer-grid')).toContainText('18260');
  await button(page, '返回报表列表').click();
  await page.getByRole('tab', { name: '执行记录' }).click();
  const rows = page
    .getByRole('tabpanel', { name: '执行记录' })
    .locator('tr[data-row-key]')
    .filter({ hasText: '风险周报' });
  await expect(rows).toHaveCount(2);
  await expect(rows.filter({ hasText: '执行成功' })).toHaveCount(1);
  await page.getByRole('tab', { name: '快照记录' }).click();
  await expect(
    page.getByRole('tabpanel', { name: '快照记录' }).locator('tr[data-row-key]').filter({ hasText: '风险周报' })
  ).toHaveCount(1);
});

test('全应用清理取消保持作用范围，确认后回到报表选择并保留快照与趋势', async ({ consolePage: page }) => {
  await page.getByRole('tab', { name: '运行运维' }).click();
  const trend = page.getByRole('region', { name: '近 24 小时趋势' });
  const cache = page.getByRole('region', { name: '执行计划缓存' });
  const stats = cache.locator('.report-cache-stats');
  const clear = button(cache, '清除缓存');
  const count = page.getByRole('region', { name: '快照存储' });
  await expect(count).toContainText('快照数1');
  await expect(stats).toContainText('条目2');
  const failure = trend.getByText('失败', { exact: true });
  await failure.click();
  await button(trend, '查看数据表').click();
  await expect(trend.getByRole('radio', { name: '失败' })).toBeChecked();
  await cache.getByText('当前应用全部版本', { exact: true }).click();
  await clear.click();
  const confirm = page.getByRole('dialog', { name: '清除当前应用的全部报表缓存？' });
  const cancel = button(confirm, '取消');
  await expect(cancel).toBeFocused();
  await cancel.press('Enter');
  await expect(clear).toBeFocused();
  await expect(stats).toContainText('条目2');
  await clear.press('Enter');
  await button(confirm, '确认清除').click();
  await expect(confirm).toBeHidden();
  await expect(cache.getByRole('combobox', { name: '报表' })).toBeFocused();
  await expect(cache.getByRole('radio', { name: '指定版本' })).toBeChecked();
  await expect(clear).toBeDisabled();
  await expect(stats).toContainText('条目0');
  await expect(stats).toContainText('失效1');
  await button(page, '刷新运维数据').click();
  await expect(trend.getByRole('row', { name: /3 1 0 1 .*KB/ })).toBeVisible();
  await expect(button(trend, '查看图表')).toBeVisible();
  await expect(count).toContainText('快照数1');
  await expect(stats).toContainText('条目0');
});

test('报表资源更多菜单键盘切到执行、快照或调度时，焦点和查询同步到目标页签', async ({ consolePage: page }) => {
  const source = page.getByRole('tab', { name: '报表资源' });
  const row = page.locator('tr[data-row-key]').filter({ hasText: '经营日报' });
  const pop = page.getByRole('group', { name: '更多报表操作' });
  for (const [action, label, n] of [
    ['执行记录', '执行记录', 2],
    ['快照记录', '快照记录', 1],
    ['调度', '定时计划', 1]
  ] as const) {
    await button(row, '更多').press('Enter');
    await button(pop, action).press('Enter');
    const tab = page.getByRole('tab', { name: label });
    await expect(tab).toHaveAttribute('aria-selected', 'true');
    await expect(pop).toBeHidden();
    await expect(tab).toBeFocused({ timeout: 3000 });
    const entries = page.getByRole('tabpanel', { name: label }).locator('tr[data-row-key]');
    await expect(entries).toHaveCount(n);
    await expect(entries.first()).toContainText('经营日报');
    await source.click();
    await expect(source).toBeFocused();
  }
});

test('导出回执丢失后重试复用同一任务，排队中锁定其它格式，完成后快照仅有一条导出记录', async ({
  consolePage: page
}) => {
  const tab = page.getByRole('tab', { name: '快照记录' });
  await tab.click();
  const rows = page.getByRole('tabpanel', { name: '快照记录' }).locator('tr[data-row-key]');
  await button(rows.first(), '查看结果').click();
  const grid = page.getByTestId('spreadsheet-viewer-grid');
  await expect(grid).toContainText('18260');
  const excel = button(page, '导出 Excel');
  await interrupt(page, /\/report-snapshots\/\d+\/exports$/, 'response');
  await excel.click();
  const retry = button(page, '重试导出');
  await expect(retry).toBeFocused();
  const release = await holdRequest(page, /\/report-snapshots\/\d+\/exports\/\d+$/, 'GET');
  await retry.press('Enter');
  await expect(retry).toBeHidden();
  await expect(button(page, '导出 PDF')).toBeDisabled();
  await expect(button(page, '下载 XLSX')).toHaveCount(0);
  await release();
  await expect(page.getByText('正在生成导出文件', { exact: true })).toBeFocused();
  const download = button(page, '下载 XLSX');
  await expect(download).toBeEnabled();
  await expect(download).toBeFocused();
  await expect(excel).toBeEnabled();
  await expect(grid).toContainText('华东');
  await button(page, '返回报表列表').click();
  await tab.click();
  await expect(rows.first()).toContainText('1 次');
  await button(rows.first(), '详情').click();
  const drawer = page.getByRole('dialog', { name: '快照详情' });
  await expect(drawer.getByText('XLSX / 已完成', { exact: true })).toHaveCount(1);
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await openMenu(page, '/platform/async-jobs');
  const main = page.locator('main');
  await main.getByLabel('业务类型').fill('report-export');
  await main.getByRole('button', { name: /查询$/ }).click();
  const jobs = main.locator('tr[data-row-key]:visible');
  await expect(jobs).toHaveCount(1);
  await expect(jobs).toContainText('REPORT_EXPORT');
  const open = button(jobs, '查看');
  await open.click();
  const detail = page.getByRole('dialog');
  await expect(detail).toContainText('THREAD');
  const result = detail.getByRole('group', { name: '执行结果', exact: true });
  await expect(result).toContainText('exportId');
  const values = JSON.parse(await result.innerText());
  expect(values.exportId).toMatch(/^[1-9]\d*$/);
  expect(values.fileCode).toBe('report-demo-' + values.exportId);
  await page.keyboard.press('Escape');
  await expect(open).toBeFocused();
});

test('窄屏报表导出菜单可取消，打印准备失败后异步导出完整 PDF，轮询中断仅重查原任务', async ({ consolePage: page }) => {
  await page.getByRole('tab', { name: '快照记录' }).click();
  await button(page.locator('tr[data-row-key]:visible').first(), '查看结果').click();
  await page.setViewportSize({ width: 390, height: 844 });
  const grid = page.getByTestId('spreadsheet-viewer-grid');
  await expect(grid).toContainText('18260');
  const menu = button(page, '导出报表');
  await menu.press('Enter');
  const item = page.getByRole('menuitem', { name: '导出 PDF', exact: true });
  await expect(item).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(item).toBeHidden();
  await expect(menu).toBeFocused();
  await interrupt(page, /\/report-snapshots\/\d+\/viewer$/, 'send', 'GET');
  await button(page, '打印整本报表').click();
  const pdf = button(page, '异步导出完整 PDF');
  await expect(pdf).toBeEnabled();
  const poll = /\/report-snapshots\/\d+\/exports\/\d+$/;
  for (let attempt = 0; attempt < 3; attempt++) await interrupt(page, poll, 'send', 'GET');
  await pdf.click();
  await expect(page.getByText('导出状态暂时不可用，正在重试查询。')).toBeFocused();
  await expect(pdf).toBeDisabled();
  await expect(button(page, '下载 PDF')).toHaveCount(0);
  const retry = button(page, '重试导出');
  await expect(retry).toBeVisible();
  await expect(page.getByText(/连续三次无法获取导出状态/)).toBeVisible();
  await expect(retry).toBeFocused();
  const release = await holdRequest(page, poll, 'GET');
  await retry.press('Enter');
  await expect(retry).toBeHidden();
  await expect(page.getByText('正在查询导出状态…', { exact: true })).toBeFocused();
  await expect(menu).toBeDisabled();
  await release();
  await expect(button(page, '下载 PDF')).toBeFocused();
  await expect(retry).toBeHidden();
  await expect(grid).toContainText('18260');
  await expect(menu).toBeEnabled();
});

async function narrowWorkbook(page: Page) {
  const resize = (width: number) => page.setViewportSize({ width, height: 820 });
  await resize(448);
  await page.getByRole('tab', { name: '快照记录' }).click();
  await button(
    page.getByRole('tabpanel', { name: '快照记录' }).getByRole('row').filter({ hasText: '经营日报' }),
    '查看结果'
  ).click();
  const search = page.getByRole('textbox', { name: '查找当前页单元格' });
  const grid = page.getByRole('region', { name: '地区汇总 工作簿' });
  const pin = button(page, '固定首列');
  const current = grid.locator('[aria-current="true"]');
  const visible = () =>
    grid.evaluate((region) => {
      const selected = region.querySelector('[aria-current="true"]');
      if (!selected) return false;
      const fixed = region.querySelector('[data-pinned]');
      const bounds = region.getBoundingClientRect();
      const start = fixed && !selected.hasAttribute('data-pinned') ? fixed.getBoundingClientRect().right : bounds.left;
      const cell = selected.getBoundingClientRect();
      return cell.left >= start - 1 && cell.right <= bounds.right + 1;
    });
  async function find(value: string) {
    await search.fill(value);
    await expect(current).toHaveText(value);
    await expect.poll(visible).toBe(true);
  }
  await expect(pin).toHaveAttribute('aria-pressed', 'false');
  return { resize, search, grid, pin, current, visible, find };
}

test('经营日报固定首列时切换日期、金额和订单量，变窄后仍能读到完整匹配', async ({ consolePage: page }) => {
  const { resize, search, grid, pin, visible, find } = await narrowWorkbook(page);
  await pin.click();
  await expect(pin).toHaveAttribute('aria-pressed', 'true');
  const region = grid.getByRole('cell', { name: '西南' });
  await expect(region).toHaveAttribute('data-pinned', 'true');
  for (const value of ['123', '2026-12-04', '9570', '西南', '123']) await find(value);
  await resize(418);
  await expect.poll(() => grid.evaluate((node) => node.clientWidth)).toBeLessThan(380);
  await expect(pin).toHaveAttribute('aria-pressed', 'true');
  await expect.poll(visible, { timeout: 2500 }).toBe(true);
  await expect(search).toBeFocused();
  await resize(360);
  await expect(pin).toBeHidden();
  await expect.poll(visible).toBe(true);
  await resize(448);
  await expect(pin).toHaveAttribute('aria-pressed', 'true');
  await expect(region).toHaveAttribute('data-pinned', 'true');
});

test('经营日报取消固定后收窄，按钮隐藏时查找框接续操作，恢复宽度保留选择', async ({ consolePage: page }) => {
  const { resize, search, pin, visible, find } = await narrowWorkbook(page);
  await find('123');
  await pin.press('Enter');
  await pin.press('Enter');
  await expect(pin).toHaveAttribute('aria-pressed', 'false');
  await expect(pin).toBeFocused();
  await resize(360);
  await expect(pin).toBeHidden();
  await expect(search).toBeFocused({ timeout: 2500 });
  await expect.poll(visible).toBe(true);
  await resize(448);
  await expect(pin).toHaveAttribute('aria-pressed', 'false');
  await expect(search).toBeFocused();
});

test('经营日报仅有一个匹配时允许手动滚开，回车重新定位，Esc 清除', async ({ consolePage: page }) => {
  const { resize, search, grid, current, visible, find } = await narrowWorkbook(page);
  await find('123');
  await grid.press('ArrowLeft');
  await expect.poll(visible).toBe(false);
  await resize(418);
  await expect.poll(() => grid.evaluate((node) => node.clientWidth)).toBeLessThan(380);
  await expect(grid).toBeFocused();
  expect(await visible()).toBe(false);
  await search.press('Enter');
  await expect.poll(visible, { timeout: 2500 }).toBe(true);
  await search.press('Escape');
  await expect(current).toHaveCount(0);
  await expect(search).toHaveValue('');
  await expect(search).toBeFocused();
});

test('手机端键盘选择 Excel 后焦点从菜单进入提交状态，再跟随到下载按钮', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  const records = page.getByRole('tabpanel', { name: '快照记录' });
  await page.getByRole('tab', { name: '快照记录' }).click();
  await button(records, '查看结果').first().click();
  const menu = button(page, '导出报表');
  await menu.press('ArrowDown');
  const excel = page.getByRole('menuitem', { name: '导出 Excel', exact: true });
  await expect(excel).toBeFocused();
  const release = await holdRequest(page, /\/report-snapshots\/\d+\/exports$/, 'POST');
  try {
    await page.keyboard.press('Enter');
    await expect(excel).toBeHidden();
    await expect(menu).toBeDisabled();
    await expect(page.getByText('正在提交导出任务…', { exact: true })).toBeFocused();
  } finally {
    await release();
  }
  await expect(button(page, '下载 XLSX')).toBeFocused();
  await expect(menu).toBeEnabled();
});

test('手机端从导出菜单选择 Excel，排队时不可重复提交，等待期间仍可搜索单元格', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 657, height: 989 });
  await page.getByRole('tab', { name: '快照记录' }).click();
  await button(page.getByRole('tabpanel', { name: '快照记录' }), '查看结果')
    .first()
    .click();
  const menu = button(page, '导出报表');
  await menu.click();
  const excel = page.getByRole('menuitem', { name: '导出 Excel', exact: true });
  await expect(excel).toBeInViewport();
  await expect(page.getByRole('menuitem', { name: '导出 PNG', exact: true })).toBeVisible();
  const search = page.getByRole('textbox', { name: '查找当前页单元格' });
  const release = await holdRequest(page, /\/report-snapshots\/\d+\/exports\/\d+$/, 'GET');
  try {
    await excel.click();
    await expect(excel).toBeHidden();
    await expect(page.getByText('导出任务排队中', { exact: true })).toBeFocused();
    await expect(menu).toBeDisabled();
    await search.fill('华东');
  } finally {
    await release();
  }
  await expect(button(page, '下载 XLSX')).toBeEnabled();
  await expect(search).toBeFocused();
  await expect(page.getByTestId('spreadsheet-viewer-grid').locator('[aria-current="true"]')).toHaveText('华东');
  await expect(menu).toBeEnabled();
  await expect(button(page, '下载 XLSX')).toBeInViewport();
});

test('每周执行日和时间保存后重开，改成每月 31 日提示跳月，取消保留原计划，确认后跳过二月', async ({
  consolePage: page
}) => {
  await page.clock.setFixedTime(new Date('2027-01-31T08:10:00Z'));
  await page.getByRole('tab', { name: '定时计划' }).click();
  const tab = page.getByRole('tabpanel', { name: '定时计划' });
  await button(tab, '新建计划').click();
  const drawer = page.getByRole('dialog');
  await choose(page, drawer.getByRole('combobox', { name: '报表', exact: true }), '经营日报');
  await drawer.getByLabel('计划名称').fill('结算复核');
  const frequency = drawer.getByRole('combobox', { name: '执行频率' });
  await choose(page, frequency, '每周');
  await choose(page, drawer.getByRole('combobox', { name: '每周执行日' }), '周日');
  const time = drawer.getByLabel('执行时间', { exact: true });
  await time.fill('16:05');
  await time.press('Enter');
  await expect(drawer).toContainText('0 5 16 * * SUN');
  await button(drawer, '保存').click();
  await expect(drawer).toBeHidden();
  const row = tab.getByRole('row').filter({ hasText: '结算复核' });
  await expect(row).toContainText('每周日 16:05');
  await expect(row).toContainText('2027-02-07 16:05:00');
  const monthly = async () => {
    await button(row, '编辑').click();
    await expect(time).toHaveValue('16:05');
    await expect(drawer).toContainText('周日');
    await choose(page, frequency, '每月');
    const day = drawer.getByRole('combobox', { name: '每月执行日' });
    await day.press('ArrowDown');
    await expect(day).toHaveAttribute('aria-expanded', 'true');
    await day.press('ArrowUp');
    await day.press('Enter');
    await expect(drawer).toContainText('没有该日期的月份将跳过执行。');
    await expect(drawer).toContainText('0 5 16 31 * *');
  };
  await monthly();
  await button(drawer, '取消').click();
  await button(page, '放弃修改').click();
  await expect(drawer).toBeHidden();
  await expect(row).toContainText('每周日 16:05');
  await expect(button(row, '编辑')).toBeFocused();
  await monthly();
  await button(drawer, '保存').click();
  await expect(drawer).toBeHidden();
  await expect(row).toContainText('每月 31 日 16:05');
  await expect(row).toContainText('2027-03-31 16:05:00');
  await button(row, '编辑').click();
  await expect(drawer).toContainText('31 日');
  await expect(time).toHaveValue('16:05');
  await button(drawer, '取消').click();
  await expect(drawer).toBeHidden();
  await expect(button(row, '编辑')).toBeFocused();
});

test('报表月计划快速用方向键选到月末，弹出层定位结束后仍提交 31 日', async ({ consolePage: page }) => {
  await page.getByRole('tab', { name: '定时计划' }).click();
  const tab = page.getByRole('tabpanel', { name: '定时计划' });
  await button(tab, '新建计划').click();
  const drawer = page.getByRole('dialog');
  await choose(page, drawer.getByRole('combobox', { name: '报表', exact: true }), '经营日报');
  await drawer.getByLabel('计划名称').fill('月末键盘验收');
  await choose(page, drawer.getByRole('combobox', { name: '执行频率' }), '每月');
  const day = drawer.getByRole('combobox', { name: '每月执行日' });
  await day.focus();
  await page.clock.install({ time: new Date('2027-01-31T08:10:00Z') });
  await page.clock.pauseAt(new Date('2027-01-31T08:11:00Z'));
  await day.press('ArrowDown');
  await expect(day).toHaveAttribute('aria-expanded', 'true');
  await day.press('ArrowUp');
  await page.clock.runFor(300);
  await day.press('Enter');
  await page.clock.resume();
  await expect(drawer).toContainText('没有该日期的月份将跳过执行。');
  await expect(drawer).toContainText('31 日');
  await expect(drawer).toContainText('0 0 9 31 * *');
  await button(drawer, '保存').click();
  await expect(drawer).toBeHidden();
  const row = tab.getByRole('row').filter({ hasText: '月末键盘验收' });
  await expect(row).toContainText('每月 31 日 09:00');
  await button(row, '编辑').click();
  await expect(drawer).toContainText('31 日');
  await day.press('ArrowDown');
  await day.press('ArrowUp');
  await day.press('Enter');
  await expect(drawer).toContainText('0 0 9 30 * *');
  await button(drawer, '取消').click();
  await button(page, '放弃修改').click();
  await expect(drawer).toBeHidden();
  await expect(row).toContainText('每月 31 日 09:00');
  await expect(button(row, '编辑')).toBeFocused();
});

test('设计器版本历史可翻到第 21 条，翻页失败原地重试，关闭时不应用迟到的版本', async ({ consolePage: page }) => {
  test.slow();
  const design = button(page.getByRole('row').filter({ hasText: '经营日报' }), '设计');
  const btn = (name: string) => button(page, name);
  // Build a full first page through the same draft and publish actions, without seeding a different catalog.
  for (let revision = 2; revision <= 21; revision++) {
    await design.click();
    await btn(revision === 2 ? '继续编辑草稿' : '新增版本').click();
    await expect(btn('校验')).toBeEnabled();
    if (revision === 21) break;
    await btn('校验').click();
    await btn('发布').click();
    const dialog = page.getByRole('dialog');
    await expect(dialog).toContainText('版本 ' + revision + '？');
    await button(dialog, '确认发布').click();
    await btn('返回报表列表').click();
  }
  await page.setViewportSize({ width: 390, height: 740 });
  const history = btn('版本历史');
  await history.click();
  const drawer = page.getByRole('dialog', { name: '版本历史' });
  const version = (n: number) => drawer.getByText('版本 ' + n, { exact: true });
  await expect(version(21)).toBeVisible();
  await expect(version(1)).toHaveCount(0);
  const second = drawer.locator('.ant-pagination-item-2');
  await expect(second).toBeVisible();
  await interrupt(page, /\/reports\/\d+\/versions$/, 'send', 'GET');
  await second.press('Enter');
  const retry = button(drawer, '重试');
  await expect(retry).toBeFocused();
  await expect(retry).toBeInViewport();
  await expect(version(21)).toHaveCount(0);
  await retry.press('Enter');
  await expect(version(1)).toBeVisible();
  await expect(version(21)).toHaveCount(0);
  await expect(drawer.locator('.ant-pagination-next')).toHaveClass(/disabled/);
  await button(drawer, '刷新').click();
  await expect(version(1)).toBeVisible();
  const inspect = button(drawer, '查看历史设计');
  const release = await holdRequest(page, /\/reports\/\d+\/versions\/1$/, 'GET');
  await inspect.click();
  await expect(inspect).toBeDisabled();
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await release();
  await expect(history).toBeFocused();
  await history.press('Enter');
  await expect(version(21)).toBeVisible();
  await second.press('Enter');
  await expect(version(1)).toBeVisible();
  await expect(second).toBeFocused();
  await expect(second).toBeInViewport();
  await inspect.click();
  await expect(drawer).toBeHidden();
  await expect(page.getByText('历史版本只读', { exact: true })).toBeVisible();
  await expect(btn('保存草稿')).toHaveCount(0);
  await expect(history).toBeFocused();
  await history.press('Enter');
  await expect(version(21)).toBeVisible();
  await button(drawer, '继续编辑').click();
  await expect(drawer).toBeHidden();
  await expect(btn('保存草稿')).toBeVisible();
  await expect(history).toBeFocused();
});

test('已发布设计内可从历史继续编辑，新增版本请求尚未完成时留在原页，完成后自动打开可编辑草稿', async ({
  consolePage: page
}) => {
  const btn = (name: string) => button(page, name);
  await button(page.getByRole('row').filter({ hasText: '经营日报' }), '设计').click();
  await expect(btn('继续编辑草稿')).toBeEnabled();
  await btn('版本历史').click();
  const drawer = page.getByRole('dialog', { name: '版本历史' });
  await button(drawer, '继续编辑').click();
  await expect(drawer).toBeHidden();
  await expect(btn('保存草稿')).toBeVisible();
  await expect(page).toHaveURL(/\/reports\/1\/designer$/);
  await btn('返回').click();
  await button(page.getByRole('row').filter({ hasText: '风险周报' }), '设计').click();
  const release = await holdRequest(page, /\/reports\/2\/drafts$/, 'POST');
  await btn('新增版本').click();
  await expect(btn('新增版本')).toHaveClass(/loading/);
  await btn('返回').click();
  await expect(page).toHaveURL(/\/reports\/risk-weekly\/published-designer$/);
  await release();
  await expect(page).toHaveURL(/\/reports\/2\/designer$/);
  await expect(btn('校验')).toBeEnabled();
  await btn('版本历史').click();
  await expect(drawer.getByText('版本 2', { exact: true })).toBeVisible();
  await expect(drawer.getByText('版本 3', { exact: true })).toHaveCount(0);
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await page.goBack();
  await expect(btn('新建报表')).toBeVisible();
});

test('报表导出菜单可从末项打开，按 Esc 不创建导出任务', async ({ consolePage: page }) => {
  await page.getByRole('tab', { name: '快照记录' }).click();
  await button(page.locator('tr[data-row-key]:visible').first(), '查看结果').click();
  await page.setViewportSize({ width: 390, height: 844 });
  const menu = button(page, '导出报表');
  await expect(page.getByTestId('spreadsheet-viewer-grid')).toContainText('18260');
  await menu.press('ArrowUp');
  const exports = page.getByRole('menuitem', { name: /^导出 / });
  await expect(exports.last()).toBeFocused();
  await page.keyboard.press('Home');
  await expect(exports.first()).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(exports).toHaveCount(0);
  await expect(menu).toBeFocused();
  await expect(menu).toBeEnabled();
  await expect(page.getByRole('button', { name: /^下载 / })).toHaveCount(0);
});
