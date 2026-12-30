import { expect, type Page } from '@playwright/test';
import { choose, openMenu, switchTenant, test } from './console';

async function maintenanceWindow(page: Page) {
  await openMenu(page, '/platform/credentials');
  await page.getByRole('tab', { name: '外部站点账号' }).click();
  const row = page.locator('main tr[data-row-key]:visible').filter({ hasText: '采购门户' });
  await row.getByText('换密', { exact: true }).click();
  const editor = page.getByRole('dialog', { name: /更换凭据绑定/ });
  const field = editor.getByRole('combobox', { name: '通用凭据' });
  await choose(page, field, '演示服务账号 · USERNAME_PASSWORD');
  const opened = page.waitForEvent('popup', { timeout: 7000 });
  await editor.getByRole('link', { name: '维护租户凭据及 OAuth 授权' }).click();
  const child = await opened;
  await expect(child).toHaveURL(/prototype-hub\.html#\/platform\/credentials\?tab=tenant$/);
  await expect(child.getByRole('tab', { name: '租户凭据', selected: true })).toBeVisible();
  expect(await child.evaluate(() => window.opener === null)).toBe(true);
  await expect(editor).toBeVisible();
  await expect(editor).toContainText('演示服务账号');
  return { editor, field, row, child };
}

test('从换密表单新开凭据页，原草稿保留，回到原窗口能选择新建的演示凭据', async ({ consolePage: page }) => {
  const { editor, field, row, child } = await maintenanceWindow(page);
  await child.locator('main').getByText('创建凭据').click();
  const form = child.getByRole('dialog', { name: '创建凭据' });
  await form.getByLabel('凭据编码').fill('demo-linked');
  await form.getByLabel('名称', { exact: true }).fill('资料核对账号');
  await form.getByLabel('用户名').fill('demo');
  await form.getByLabel('密码', { exact: true }).fill('local-only');
  await form.getByText('保存', { exact: true }).click();
  await expect(form).toBeHidden();
  await expect(child.locator('main')).toContainText('资料核对账号');
  await child.close();
  await expect(editor).toBeVisible();
  await choose(page, field, '资料核对账号 · USERNAME_PASSWORD', '资料核对账号');
  await editor.getByText('保存绑定').click();
  await expect(editor).toBeHidden();
  await expect(row).toContainText('代次 2 · 待验证');
  await page.getByRole('tab', { name: '租户凭据' }).click();
  await expect(page.locator('main')).toContainText('demo-linked');
});

test('新标签只复用发起页的演示会话，独立打开必须登录，切换租户后旧链接退出', async ({ consolePage: page }) => {
  const { editor, child } = await maintenanceWindow(page);
  const independent = await page.context().newPage();
  await independent.goto(child.url());
  await expect(independent.getByRole('button', { name: '登录', exact: true })).toBeVisible();
  await independent.close();
  await editor.getByText('取消', { exact: true }).click();
  await page.getByText('放弃修改', { exact: true }).click();
  await expect(editor).toBeHidden();
  await switchTenant(page, '研发租户');
  await expect(child.getByRole('button', { name: '登录', exact: true })).toBeVisible();
  await expect(child.getByRole('tab', { name: '租户凭据' })).toHaveCount(0);
  await child.close();
});

test('中键打开异步回执保留发起页和任务，关闭关联页时不注销原会话', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/http-endpoint-profiles');
  await page.locator('main tr[data-row-key]').first().getByRole('button', { name: '异步调用' }).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('请求路径').fill('/callbacks');
  await dialog.getByText('提交调用', { exact: true }).click();
  await expect(dialog).toContainText('8001');
  const opened = page.waitForEvent('popup');
  await dialog.getByRole('link', { name: '查看异步任务' }).click({ button: 'middle' });
  const child = await opened;
  await expect(child.getByRole('dialog', { name: '任务详情' })).toContainText('http-callback');
  await expect(child.getByRole('dialog')).toContainText('8001');
  await expect(dialog).toContainText('调用已提交');
  await child.close();
  await dialog.getByText('关闭', { exact: true }).click();
  await expect(dialog).toBeHidden();
  await expect(page.locator('main')).toContainText('Billing API');
});

test('研发租户从待配置发布依赖新开数据接入，提交并审批缺失的数据源后回原安装重新匹配', async ({
  consolePage: page
}) => {
  await switchTenant(page, '研发租户');
  await openMenu(page, '/platform/metadata-releases');
  const main = page.locator('main');
  const history = main.locator('.ant-card').filter({ hasText: '目标安装记录' }).last();
  const report = history.getByRole('row').filter({ hasText: 'ops-daily' });
  const id = await report.getByRole('cell').first().innerText();
  expect(id).toMatch(/^\d+$/);
  await report.getByText('查看', { exact: true }).click();
  await expect(page).toHaveURL(new RegExp('/installations/' + id + '$'));
  await expect(main).toContainText('source.CURRENT_APP_DB');
  await expect(main).toContainText('未找到已发布且启用的同编码平台数据源');
  const check = main.getByRole('button', { name: '保存并检查' });
  await expect(check).toBeDisabled();
  const opened = page.waitForEvent('popup');
  await main.getByRole('link', { name: '去配置数据源' }).click();
  const child = await opened;
  await expect(child).toHaveURL(/#\/platform\/bi\/data-exchange\?tab=data-sources$/);
  await expect(child.getByText('研发租户', { exact: true }).first()).toBeVisible();
  await expect(child.getByRole('tab', { name: '数据源管理' })).toHaveAttribute('aria-selected', 'true');
  await child.getByText('创建默认数据源并提交审核').click();
  const db = child.locator('main tr[data-row-key]:visible').filter({ hasText: 'CURRENT_APP_DB' });
  await expect(db).toContainText('待审核新版本');
  await main.getByText('重新匹配').click();
  await expect(main).toContainText('未找到已发布且启用的同编码平台数据源');
  await expect(check).toBeDisabled();
  await db.getByRole('button', { name: '审批发布首版 CURRENT_APP_DB' }).click();
  await expect(db).toContainText('已发布版本');
  await child.close();
  await main.getByText('重新匹配').click();
  await expect(main).toContainText('已匹配同名目标数据源');
  await expect(check).toBeEnabled();
  await check.click();
  await expect(main).toContainText('检查通过，可以安装');
  await expect(main.getByRole('button', { name: '开始安装' })).toBeEnabled();
  await main.getByText('高级设置', { exact: true }).click();
  await main.getByText('修改环境绑定').click();
  const search = main.getByLabel('搜索目标候选');
  await search.fill('CURRENT_APP_DB');
  await search.press('Enter');
  await expect(main.getByRole('radio', { name: /CURRENT_APP_DB · 配置修订/ })).toBeVisible();
});
