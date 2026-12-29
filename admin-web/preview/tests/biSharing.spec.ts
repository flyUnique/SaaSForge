import { expect, type Page } from '@playwright/test';
import { mockClipboard, openMenu, platform, test } from './console';
import { changeDatasetStatus } from './datasets';

async function share(page: Page) {
  await page.getByText('分享预览', { exact: true }).click();
  const modal = page.getByRole('dialog', { name: '分享预览链接' });
  const field = modal.getByLabel('分享链接', { exact: true });
  await expect(field).toHaveValue(/#\/share\/bi\/dashboard\/demo-/);
  await expect(field).not.toBeEditable();
  return { modal, url: await field.inputValue() };
}

async function preview(page: Page) {
  const { modal, url } = await share(page);
  const popup = page.waitForEvent('popup');
  await modal.getByText('打开预览', { exact: true }).click();
  const shared = await popup;
  await expect(shared).toHaveURL(url);
  await expect(shared.locator('.bi-dashboard-grid canvas')).toHaveCount(3);
  await page.keyboard.press('Escape');
  await expect(modal).toBeHidden();
  return shared;
}

async function expectUnavailable(shared: Page) {
  const main = shared.getByRole('main', { name: '共享看板' });
  await expect(main.getByRole('button', { name: '重试', exact: true })).toBeVisible();
  await expect(main).not.toContainText('销售经营分析');
  await expect(main.locator('.bi-dashboard-grid,canvas')).toHaveCount(0);
  await expect(main.getByLabel('销售地区')).toHaveCount(0);
}

test('停用依赖后，分享页刷新和重开都不展示旧图表，恢复依赖后可重试', async ({ homePage: page }) => {
  const shared = await preview(page);
  await shared.getByLabel('销售地区', { exact: true }).fill('华南');
  await platform(page);
  await changeDatasetStatus(page, 'SALES_DAILY', '停用');
  await shared.getByRole('button', { name: '刷新', exact: true }).click();
  await expectUnavailable(shared);
  await shared.reload();
  await expectUnavailable(shared);
  await changeDatasetStatus(page, 'SALES_DAILY', '启用');
  await shared.getByRole('button', { name: '重试', exact: true }).click();
  await expect(shared.locator('.bi-dashboard-grid canvas')).toHaveCount(3);
  await expect(shared.getByLabel('销售地区', { exact: true })).toHaveValue('');
  await shared.close();
});

test('发布新版后原链接不再展示旧标题，新分享只展示新版，两个地址互不替换', async ({ homePage: page }) => {
  const old = await preview(page);
  await platform(page);
  await openMenu(page, '/platform/bi/dashboards');
  await page.locator('tr[data-row-key]').first().getByText('设计草稿').click();
  await page.getByLabel('Widget 标题').fill('本周地区销售额');
  await page.getByLabel('保存草稿').click();
  await page.getByLabel('校验', { exact: true }).click();
  await page.getByLabel('发布', { exact: true }).click();
  await expect(page.locator('.analytics-editor-shell')).toContainText('版本定义只读');
  await old.reload();
  await expectUnavailable(old);
  await page.getByText('返回业务后台').click();
  const latest = await preview(page);
  expect(latest.url()).not.toEqual(old.url());
  await expect(latest.locator('.bi-dashboard-grid')).toContainText('本周地区销售额');
  await old.reload();
  await expectUnavailable(old);
  await latest.close();
  await old.close();
});

test('十分钟内复用链接，超过缓存期再次分享不撤销原链接，七天到期分别生效', async ({ homePage: page }) => {
  const now = Date.now();
  await page.clock.setFixedTime(now);
  const first = await preview(page);
  await page.clock.setFixedTime(now + 600000);
  const cached = await share(page);
  expect(cached.url).toEqual(first.url());
  await cached.modal.getByText('关闭', { exact: true }).click();
  await expect(cached.modal).toBeHidden();
  await page.clock.setFixedTime(now + 601000);
  const second = await preview(page);
  expect(second.url()).not.toEqual(first.url());
  await first.reload();
  await expect(first.locator('.bi-dashboard-grid canvas')).toHaveCount(3);
  await page.clock.setFixedTime(now + 7 * 86400000);
  await first.reload();
  await expectUnavailable(first);
  await second.reload();
  await expect(second.locator('.bi-dashboard-grid canvas')).toHaveCount(3);
  await first.close();
  await second.close();
});

test('停用趋势图的数据集后首页仅对应组件失败，不能创建不完整的分享', async ({ consolePage: page }) => {
  await changeDatasetStatus(page, 'SALES_REGION', '停用');
  await page.getByText('返回业务后台').click();
  const grid = page.locator('.bi-dashboard-grid');
  await expect(grid).toContainText('BI_DEPENDENCY_UNAVAILABLE');
  await expect(grid.locator('canvas')).toHaveCount(2);
  await page.getByText('分享预览', { exact: true }).click();
  await expect(page.locator('.bi-dashboard-share-alert')).toContainText('看板依赖已不可用');
  await expect(page.getByRole('dialog')).toHaveCount(0);
});

test('复制被拒绝可手动选取链接，再复制成功清除警告，打印完成恢复原页面', async ({ homePage: page }) => {
  await mockClipboard(page, true);
  await page.evaluate(() => {
    window.print = () => {
      if (document.body.classList.contains('bi-dashboard-printing')) document.body.dataset.printed = 'true';
      window.dispatchEvent(new Event('afterprint'));
    };
  });
  const { modal, url } = await share(page);
  const warning = modal.getByText('当前浏览器未允许自动复制，请手动选中链接复制。');
  await expect(warning).toBeVisible();
  const field = modal.getByLabel('分享链接', { exact: true });
  await field.selectText();
  expect(
    await field.evaluate((node: HTMLInputElement) => node.value.slice(node.selectionStart ?? 0, node.selectionEnd ?? 0))
  ).toEqual(url);
  await modal.getByText('复制链接').click();
  await expect(warning).toBeHidden();
  expect(await page.evaluate(() => navigator.clipboard.readText())).toEqual(url);
  await modal.getByText('关闭', { exact: true }).click();
  await expect(modal).toBeHidden();
  await page.getByRole('button', { name: '打印 / 保存 PDF' }).click();
  await expect(page.locator('body')).toHaveAttribute('data-printed', 'true');
  await expect(page.locator('body')).not.toHaveClass(/bi-dashboard-printing/);
  await expect(page.locator('.bi-dashboard-grid canvas')).toHaveCount(3);
});

test('订单分享不携带发起人的地区筛选，等待输入的组件在重查授权时也不能跳过', async ({ homePage: page }) => {
  await page.goto('/preview/prototype-hub.html#/dashboard/ORDERS');
  await page.getByLabel('订单地区', { exact: true }).fill('华南');
  await expect(page.locator('.bi-dashboard-grid .ant-statistic-content-value')).toHaveText('187');
  const { modal } = await share(page);
  const popup = page.waitForEvent('popup');
  await modal.getByText('打开预览').click();
  const shared = await popup;
  const grid = shared.locator('.bi-dashboard-grid');
  const filter = shared.getByLabel('订单地区', { exact: true });
  await expect(filter).toHaveValue('');
  await expect(grid).toContainText('等待筛选条件');
  await filter.fill('华东');
  await expect(grid.locator('.ant-statistic-content-value')).toHaveText('213');
  await filter.clear();
  await expect(grid).toContainText('等待筛选条件');
  await page.keyboard.press('Escape');
  await expect(modal).toBeHidden();
  await expect(page.getByLabel('订单地区', { exact: true })).toHaveValue('华南');
  await platform(page);
  await changeDatasetStatus(page, 'ORDER_SUMMARY', '停用');
  await shared.getByRole('button', { name: '刷新', exact: true }).click();
  await expectUnavailable(shared);
  await expect(filter).toBeHidden();
  await shared.close();
});

test('未登录直接打开报表和看板样例，切换和刷新仍是只读，离开后仍需登录', async ({ entryPage: page }) => {
  await page.goto('/preview/prototype-hub.html#/share/reports/prototype-token');
  await expect(page.getByText('只读分享', { exact: true })).toBeVisible();
  await expect(page.getByTestId('spreadsheet-viewer-grid')).toContainText('华东');
  await expect(page.getByRole('button', { name: /分享|导出|设计|发布/ })).toHaveCount(0);
  await page.goto('/preview/prototype-hub.html#/share/bi/dashboard/prototype-share-token');
  const main = page.getByRole('main', { name: '共享看板' });
  await expect(main.locator('.bi-dashboard-grid canvas')).toHaveCount(3);
  await page.reload();
  await expect(main.locator('.bi-dashboard-grid canvas')).toHaveCount(3);
  await expect(main.getByRole('button', { name: /分享预览|编辑|发布/ })).toHaveCount(0);
  await page.goto('/preview/prototype-hub.html#/platform/reports');
  await expect(page.getByRole('button', { name: '登录', exact: true })).toBeVisible();
});
