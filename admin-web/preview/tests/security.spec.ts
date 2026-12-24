import { expect } from '@playwright/test';
import { openMenu, test } from './console';

test('审计组合查询、明细、翻页和重置，筛选文本不改变 DOM', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/compliance');
  const main = page.locator('main');
  const rows = main.locator('tr[data-row-key]');
  await expect(rows).toHaveCount(20);
  await main.locator('.ant-pagination-next').click();
  await expect(rows).toHaveCount(16);
  const action = main.getByPlaceholder('操作，例如 customer.update');
  await action.fill('workflow');
  await main.getByPlaceholder('Trace ID').fill('tr_001');
  await main.getByText('查询', { exact: true }).click();
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('workflow.run.start');
  await rows.getByText('查看').click();
  const drawer = page.getByRole('dialog', { name: '审计日志详情' });
  await expect(drawer).toContainText('workflow-101');
  await expect(drawer).toContainText('tr_001');
  await drawer.getByRole('button', { name: '关闭' }).last().click();
  await expect(drawer).toBeHidden();
  await action.fill('"><i id="unsafe-input"></i>');
  await main.getByText('查询', { exact: true }).click();
  await expect(rows).toHaveCount(0);
  await expect(page.locator('#unsafe-input')).toHaveCount(0);
  await main.getByRole('button', { name: '重置' }).click();
  await expect(action).toHaveValue('');
  await expect(rows).toHaveCount(20);
});

test('权限目录搜索、分组收展、改名保存后切换权限类型并回查', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/permissions');
  const main = page.locator('main');
  const edit = main.getByRole('button', { name: '编辑 bi:dashboard:view' });
  await expect(edit).toBeVisible();
  await main.getByText('全部收起').click();
  await expect(edit).toBeHidden();
  await main.getByText('全部展开').click();
  await main.getByLabel('搜索权限点').fill('bi:dashboard:view');
  await edit.click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('权限名称').fill('浏览经营看板');
  await dialog.getByRole('button', { name: /保\s*存/ }).click();
  await expect(dialog).toBeHidden();
  await main.getByRole('tab', { name: 'MENU' }).click();
  await expect(main).toContainText('定时任务');
  await main.getByRole('tab', { name: 'API' }).click();
  await expect(main).toContainText('浏览经营看板');
});

test('账号安全创建、配置权限、明文仅显示一次、停启、重置并撤销演示 Key', async ({ homePage: page }) => {
  await page.locator('button[title="常飞"]').click();
  await page.getByRole('menuitem', { name: '账号安全' }).click();
  await page.getByRole('button', { name: '新建 API Key' }).click();
  const form = page.getByRole('dialog', { name: '新建 API Key' });
  await form.locator('#api-key-name').fill('订单运营');
  await form.getByRole('button', { name: /确\s*定/ }).click();
  const scope = page.getByRole('dialog', { name: '配置 API Key 权限' });
  await scope.getByRole('checkbox', { name: '查看数据驾驶舱' }).check();
  await scope.getByRole('button', { name: /确\s*定/ }).click();
  const secret = page.getByLabel('API Key 明文');
  await expect(secret).toHaveValue(/^demo_/);
  const first = await secret.inputValue();
  await page.getByText('我已保存').click();
  await expect(secret).toBeHidden();
  const row = page.locator('tr[data-row-key]').filter({ hasText: '订单运营' });
  await expect(row).toContainText(first.slice(-4));
  await expect(row).not.toContainText(first);
  await row.getByRole('button', { name: '配置权限 订单运营' }).click();
  await expect(scope.getByRole('checkbox', { name: '查看数据驾驶舱' })).toBeChecked();
  await scope.getByRole('button', { name: /取\s*消/ }).click();
  for (const action of ['停用', '启用', '重置', '撤销']) {
    await row.getByRole('button', { name: action + ' 订单运营' }).click();
    if (action !== '启用') await page.getByRole('button', { name: action + '密钥' }).click();
    if (action === '重置') {
      await expect(secret).toHaveValue(/^demo_/);
      await expect(secret).not.toHaveValue(first);
      await page.getByText('我已保存').click();
      await expect(secret).toBeHidden();
    } else await expect(row).toContainText('已' + action);
  }
});

test('平台配置的账号安全可取消新建并通过浏览器历史返回原菜单', async ({ consolePage: page }) => {
  await page.locator('button[title="常飞"]').click();
  await page.getByRole('menuitem', { name: '账号安全' }).click();
  await expect(page).toHaveURL(/#\/platform\/account\/security$/);
  const create = page.getByRole('button', { name: '新建 API Key' });
  await create.click();
  const form = page.getByRole('dialog', { name: '新建 API Key' });
  await form.locator('#api-key-name').fill('未确认的名称');
  const cancel = form.getByRole('button', { name: /取\s*消/ });
  await cancel.click();
  await page.getByRole('button', { name: '继续编辑' }).click();
  await expect(form.locator('#api-key-name')).toHaveValue('未确认的名称');
  await cancel.click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(form).toBeHidden();
  await create.click();
  await expect(form.locator('#api-key-name')).toHaveValue('');
  await form.locator('#api-key-name').press('Escape');
  await expect(form).toBeHidden();
  await page.goBack();
  await expect(page).toHaveURL(/#\/platform\/scheduled-tasks/);
  await page.goForward();
  await expect(create).toBeVisible();
  await expect(page.locator('main')).not.toContainText('未确认的名称');
});
