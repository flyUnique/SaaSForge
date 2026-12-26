import { expect } from '@playwright/test';
import { openMenu, test } from './console';

test.beforeEach(async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/data-exchange');
  await page.getByRole('tab', { name: '数据源管理' }).click();
});

test('编辑配置保留草稿或放弃，详情抽屉只显示已发布策略，关闭后焦点返回原行', async ({ consolePage: page }) => {
  const edit = page.getByRole('button', { name: '编辑配置 current', exact: true });
  await edit.click();
  const modal = page.getByRole('dialog', { name: '编辑数据源配置' });
  const tables = modal.locator('[aria-label="授权表"]');
  await expect(tables).toHaveValue('');
  await tables.fill('public.weekly_sales');
  await modal.getByText('取消', { exact: true }).click();
  await page.getByText('继续编辑', { exact: true }).click();
  await expect(page.getByRole('dialog', { name: '放弃未保存的修改？' })).toBeHidden();
  await expect(tables).toHaveValue('public.weekly_sales');
  await page.keyboard.press('Escape');
  await page.getByRole('button', { name: '放弃修改', exact: true }).click();
  await expect(page.getByRole('dialog')).toBeHidden();
  await expect(edit).toBeFocused();
  const detail = page.getByRole('button', { name: '查看详情 current', exact: true });
  await detail.click();
  const drawer = page.getByRole('dialog', { name: 'Data Source 详情' });
  await expect(drawer).not.toContainText('public.weekly_sales');
  await drawer.getByText('测试当前发布版本连接').click();
  await expect(drawer).toContainText('演示连接测试通过');
  await drawer.getByRole('button', { name: '关闭', exact: true }).last().click();
  await expect(drawer).toBeHidden();
  await expect(detail).toBeFocused();
});

test('配置新版本必须校验授权表、视图和函数，修正后预审、测试连接、审批、授权并重新查看', async ({
  consolePage: page
}) => {
  const row = page
    .locator('tr[data-row-key]:visible')
    .filter({ has: page.getByRole('button', { name: '编辑配置 current', exact: true }) });
  await row.getByText('打开工作区').click();
  const main = page.locator('main');
  await main.getByText('配置新版本', { exact: true }).click();
  const editor = main.locator('.analytics-editor-shell');
  const tables = editor.locator('[aria-label="授权表"]');
  const views = editor.locator('[aria-label="授权视图"]');
  const functions = editor.locator('[aria-label="授权函数"]');
  const submit = editor.getByText('提交审核数据源', { exact: true });
  await main.getByRole('menuitem', { name: '资源权限' }).click();
  await tables.fill('public.sales.month');
  await submit.click();
  await expect(main).toContainText('授权表格式不正确');
  await expect(tables).toHaveValue('public.sales.month');
  await tables.fill('public.sales, public.sales\npublic.orders');
  await views.fill('月度销售');
  await submit.click();
  await expect(main).toContainText('授权视图格式不正确');
  await views.fill('public.sales_view');
  await main.getByRole('menuitem', { name: '函数权限' }).click();
  await functions.fill('sum()');
  await submit.click();
  await expect(main).toContainText('授权函数格式不正确');
  await functions.fill('sum,count');
  await submit.click();
  await expect(editor).toBeHidden();
  await expect(main).toContainText('待审核版本');
  await expect(main).toContainText('public.orders');
  await main.getByText('测试待审核版本连接').click();
  await expect(main).toContainText('演示连接测试通过');
  await main.getByText('审批发布数据源', { exact: true }).click();
  await expect(main.getByText('测试待审核版本连接')).toBeHidden();
  await expect(main).toContainText('public.sales_view');
  await main.getByText('授权当前租户', { exact: true }).click();
  await expect(main.getByText('配置新版本', { exact: true })).toBeEnabled();
  await main.getByText('返回数据接入').click();
  await expect(row).not.toContainText('待审核新版本');
  await expect(row).toContainText('已发布版本');
  await row.getByRole('button', { name: '编辑配置 current', exact: true }).click();
  const modal = page.getByRole('dialog', { name: '编辑数据源配置' });
  await expect(modal.locator('[aria-label="授权表"]')).toHaveValue('public.sales\npublic.orders');
  await expect(modal.locator('[aria-label="授权视图"]')).toHaveValue('public.sales_view');
  await expect(modal.locator('[aria-label="授权函数"]')).toHaveValue('sum\ncount');
  await modal.getByText('取消', { exact: true }).click();
  await expect(modal).toBeHidden();
});
