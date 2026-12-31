import { expect, type Locator, type Page } from '@playwright/test';
import { choose, currentTenantLabel, openMenu, selectMenu, switchTenant, test } from './console';
import { holdRead, interrupt } from './mockTransport';

const tenantField = (page: Page) => page.getByRole('combobox', { name: '当前租户' });
const tenantRow = (page: Page, name: string) => page.locator('main tr[data-row-key]').filter({ hasText: name });
const button = (scope: Locator | Page, name: string) => scope.getByRole('button', { name, exact: true });

async function close(drawer: Locator) {
  await button(drawer, '关闭').last().click();
  await expect(drawer).toBeHidden();
}

async function checkOption(page: Page, name: string, visible: boolean) {
  const field = tenantField(page);
  await field.press('ArrowDown');
  await expect(field).toHaveAttribute('aria-expanded', 'true');
  const choices = await selectMenu(page, field);
  await expect(choices.getByTitle('演示租户', { exact: true })).toBeVisible();
  await expect(choices.getByTitle(name, { exact: true })).toHaveCount(visible ? 1 : 0);
  await field.press('Escape');
  await expect(field).toHaveAttribute('aria-expanded', 'false');
}

test('新组织绑定当前应用后可切换，修改名称、暂停、恢复和解绑同步更新可选租户', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/tenants');
  await button(page, '新建租户').click();
  const create = page.getByRole('dialog', { name: '新建租户' });
  await create.getByLabel('租户编码').fill('qa-tenant');
  await create.getByLabel('租户名称').fill('原型验收组织');
  await choose(page, create.getByRole('combobox', { name: '类型' }), '组织租户');
  await button(create, '创建').click();
  await expect(create).toBeHidden();

  const row = tenantRow(page, 'qa-tenant');
  const apps = page.getByRole('dialog', { name: /验收组织 · 应用/ });
  const app = apps.getByRole('row').filter({ hasText: '管理后台' });
  await button(row, '应用').click();
  await button(apps.getByRole('row').filter({ hasText: '协作中心' }), '绑定').click();
  await expect(row).toContainText('协作中心');
  await close(apps);
  await checkOption(page, '原型验收组织', false);

  await button(row, '应用').click();
  await button(app, '绑定').click();
  await expect(row).toContainText('管理后台');
  await close(apps);
  await checkOption(page, '原型验收组织', true);

  const edit = page.getByRole('dialog', { name: '编辑租户' });
  await button(row, '编辑').click();
  await edit.getByLabel('租户名称').fill('区域验收组织');
  await button(edit, '保存').click();
  await expect(row).toContainText('区域验收组织');
  await checkOption(page, '原型验收组织', false);
  await checkOption(page, '区域验收组织', true);
  for (const state of ['已暂停', '已启用']) {
    await button(row, '编辑').click();
    await choose(page, edit.getByRole('combobox', { name: '状态' }), state);
    await button(edit, '保存').click();
    await expect(row).toContainText(state);
    await checkOption(page, '区域验收组织', state === '已启用');
  }

  await switchTenant(page, '区域验收组织', 'qa-tenant');
  await expect(page.getByRole('heading', { name: '定时任务' })).toBeVisible();
  await expect(currentTenantLabel(page)).toHaveText('区域验收组织');
  await switchTenant(page, '演示租户');
  await openMenu(page, '/platform/tenants');
  await button(row, '应用').click();
  await button(app, '解绑').click();
  await button(page, '确认解绑').click();
  await expect(row).not.toContainText('管理后台');
  await close(apps);
  await checkOption(page, '区域验收组织', false);
});

test('窄屏切换菜单随成员解绑与再次绑定更新，取消解绑不改变入口', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/tenants');
  await page.setViewportSize({ width: 390, height: 844 });
  const team = page.getByRole('article', { name: '协作组织', exact: true });
  const drawer = page.getByRole('dialog', { name: '协作组织 · 成员' });
  const me = drawer.getByRole('article', { name: '常飞', exact: true });
  const check = async (visible: boolean) => {
    await button(page, '打开用户菜单：常飞').click();
    await page.getByRole('menuitem', { name: '切换租户' }).click();
    await checkOption(page, '协作组织', visible);
    await close(page.getByRole('dialog', { name: '切换租户' }));
  };
  await button(team, '成员').click();
  await button(me, '解绑').click();
  const confirm = page.getByRole('dialog', { name: /解绑 常飞/ });
  await button(confirm, '取消').click();
  await expect(me).toContainText('已绑定');
  await close(drawer);
  await check(true);
  await button(team, '成员').click();
  await button(me, '解绑').click();
  await button(confirm, '确认解绑').click();
  await expect(me).toContainText('未绑定');
  await close(drawer);
  await check(false);
  await button(team, '成员').click();
  await button(me, '绑定').click();
  await page.getByRole('checkbox', { name: '同时授予超级管理员' }).check();
  await button(page, '绑定并授权').click();
  await expect(me).toContainText('已绑定');
  await close(drawer);
  await check(true);
});

test('切换租户时暂停旧页面，失败后保留筛选草稿，重试成功再重置页面', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/ai/models');
  const field = tenantField(page);
  const pending = page.getByRole('dialog', { name: '正在切换租户' });
  const search = page.getByRole('textbox', { name: '搜索模型' });
  const tenants = /\/auth\/tenants$/;
  await search.fill('原租户尚未提交的搜索条件');
  await expect(field).toBeEnabled();
  await interrupt(page, tenants, 'send', 'GET');
  const resume = await holdRead(page, tenants);
  await choose(page, field, '研发租户');
  try {
    await expect(pending).toContainText('正在确认目标租户的访问权限');
    await expect(page.locator('main')).toBeVisible();
    await expect(page.locator('[inert] main')).toBeVisible();
    await search.focus();
    await expect(search).not.toBeFocused();
    await page.keyboard.press('Escape');
    await expect(pending).toBeVisible();
  } finally {
    await resume();
  }
  await expect(pending).toBeHidden();
  await expect(page.getByText('租户切换失败', { exact: true })).toBeVisible();
  await expect(search).toHaveValue('原租户尚未提交的搜索条件');
  await expect(field).toBeFocused({ timeout: 2000 });
  await expect(currentTenantLabel(page)).toHaveText('演示租户');
  await switchTenant(page, '研发租户');
  await expect(search).toHaveValue('');
  await search.fill('no-managed-model');
  await button(page, '查询').click();
  await expect(page.getByRole('region', { name: 'App 管理模型' }).locator('tr[data-row-key]')).toHaveCount(0);
  await expect(search).toHaveValue('no-managed-model');
});

test('完整编辑切租户先确认，取消或切换失败后仍保留未保存的字段', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/file-parsing/profiles');
  const main = page.locator('main');
  const row = main.locator('tr[data-row-key]').filter({ hasText: '批量文档解析' });
  await button(row, '编辑').click();
  await button(page.getByRole('dialog'), '打开完整编辑').click();
  await button(main, '创建草稿').click();
  await expect(main).toContainText('草稿 v2');
  const pages = main.getByLabel('最大页数');
  await pages.fill('43');
  const change = async () => {
    await choose(page, tenantField(page), '研发租户');
    await expect(page.getByRole('dialog', { name: '切换到租户“研发租户”？' })).toBeVisible();
  };
  await change();
  await button(page, '继续编辑').click();
  await expect(pages).toHaveValue('43');
  await expect(currentTenantLabel(page)).toHaveText('演示租户');
  await change();
  await interrupt(page, /\/auth\/tenants$/, 'send', 'GET');
  await button(page, '放弃并切换').click();
  await expect(page.getByText('租户切换失败', { exact: true })).toBeVisible();
  await expect(pages).toHaveValue('43');
  await expect(button(main, '校验草稿')).toBeDisabled();
  await change();
  await button(page, '放弃并切换').click();
  await expect(currentTenantLabel(page)).toHaveText('研发租户');
  await expect(page).toHaveURL(/#\/platform\/file-parsing\/profiles$/);
  await expect(pages).toBeHidden();
  await switchTenant(page, '演示租户');
  await button(row, '编辑').click();
  await expect(page.getByRole('dialog').getByLabel('最大页数')).toHaveValue('20');
});

test('选择器重建后可继续用键盘操作，慢目录到达不抢新租户的输入焦点', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/ai/models');
  const field = tenantField(page);
  await expect(field).toBeEnabled();
  await field.press('ArrowDown');
  await field.press('ArrowDown');
  await field.press('Enter');
  await expect(currentTenantLabel(page)).toHaveText('研发租户');
  await expect(field).toBeFocused({ timeout: 2000 });
  const tenants = /\/auth\/tenants$/;
  // Failed validation drops stale choices and starts a fresh directory read on the same page.
  const finish = await holdRead(page, tenants);
  await interrupt(page, tenants, 'send', 'GET');
  await choose(page, field, '演示租户');
  await expect(page.getByText('租户切换失败', { exact: true })).toBeVisible();
  await expect(field).toBeHidden();
  const input = page.getByRole('textbox', { name: '搜索模型' });
  await input.fill('研发租户新筛选');
  await finish();
  await expect(currentTenantLabel(page)).toHaveText('研发租户');
  await expect(input).toBeFocused();
  await expect(input).toHaveValue('研发租户新筛选');
});

test('手机切换租户完成后回到用户菜单触发按钮，重开可核对新租户', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/ai/models');
  await page.setViewportSize({ width: 360, height: 820 });
  const trigger = button(page, '打开用户菜单：常飞');
  const modal = page.getByRole('dialog', { name: '切换租户', exact: true });
  const open = async () => {
    await trigger.click();
    await page.getByRole('menuitem', { name: '切换租户' }).click();
    await expect(modal).toBeVisible();
    await expect(tenantField(page)).toBeFocused();
  };
  await open();
  await choose(page, tenantField(page), '研发租户');
  await expect(modal).toBeHidden();
  await expect(trigger).toBeFocused({ timeout: 2200 });
  await open();
  await expect(currentTenantLabel(page)).toHaveText('研发租户');
  await page.keyboard.press('Escape');
  await expect(modal).toBeHidden();
  await expect(trigger).toBeFocused();
});

test('选择器重建失败后回到重试按钮，再次加载成功回到原租户选择器', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/ai/models');
  const field = tenantField(page);
  await expect(field).toBeEnabled();
  const tenants = /\/auth\/tenants$/;
  await interrupt(page, tenants, 'send', 'GET');
  await interrupt(page, tenants, 'send', 'GET');
  await choose(page, field, '研发租户');
  const retry = button(page, '重试加载租户');
  await expect(retry).toBeFocused();
  await retry.press('Enter');
  await expect(currentTenantLabel(page)).toHaveText('演示租户');
  await expect(field).toBeFocused();
});

test('手机切换失败时可在当前弹窗重试加载租户，恢复后继续选择', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/ai/models');
  await page.setViewportSize({ width: 360, height: 820 });
  const trigger = button(page, '打开用户菜单：常飞');
  await trigger.click();
  await page.getByRole('menuitem', { name: '切换租户' }).click();
  const modal = page.getByRole('dialog', { name: '切换租户', exact: true });
  const field = tenantField(page);
  await expect(field).toBeFocused();
  const tenants = /\/auth\/tenants$/;
  await interrupt(page, tenants, 'send', 'GET');
  await interrupt(page, tenants, 'send', 'GET');
  await choose(page, field, '研发租户');
  const retry = button(modal, '重试加载租户');
  await expect(retry).toBeFocused({ timeout: 2600 });
  await expect(button(page, '重试加载租户')).toHaveCount(1);
  await expect(modal.getByText('租户列表加载失败', { exact: true })).toBeVisible();
  await retry.press('Enter');
  await expect(modal).toBeVisible();
  await expect(currentTenantLabel(page)).toHaveText('演示租户');
  await expect(field).toBeFocused();
  await choose(page, field, '研发租户');
  await expect(modal).toBeHidden();
  await expect(trigger).toBeFocused();
});
