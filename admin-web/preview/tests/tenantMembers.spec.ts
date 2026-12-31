import { expect, type Page } from '@playwright/test';
import { choose, currentTenantLabel, openMenu, switchTenant, test } from './console';
import { interrupt } from './mockTransport';

async function findMember(page: Page, tenant: string, username: string) {
  const row = page.locator('main tr[data-row-key]').filter({ hasText: tenant });
  await row.getByText('成员', { exact: true }).click();
  const drawer = page.getByRole('dialog', { name: tenant + ' · 成员' });
  const field = drawer.getByLabel('账号或姓名');
  await field.fill(username);
  await field.press('Enter');
  const person = drawer.getByRole('row').filter({ has: page.getByText(username, { exact: true }) });
  await expect(person).toBeVisible();
  const done = async () => {
    await drawer.getByRole('button', { name: '关闭' }).last().click();
    await expect(drawer).toBeHidden();
  };
  return { person, done };
}

async function roleMembers(page: Page, code: string) {
  const main = page.locator('main');
  await openMenu(page, '/platform/rbac');
  await main.getByRole('tab', { name: '角色管理' }).click();
  await main.locator('tr[data-row-key]:visible').filter({ hasText: code }).getByText('配置权限').click();
  await main.getByRole('tab', { name: '用户', exact: true }).click();
  return main;
}

test('手机上绑定成员后回执丢失，核对结果并返回该成员的选择框', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/tenants');
  await page.setViewportSize({ width: 375, height: 812 });
  const { person, done } = await findMember(page, '演示租户', 'employee3');
  await person.getByRole('button', { name: '绑定', exact: true }).press('Enter');
  const modal = page.getByRole('dialog', { name: /绑定 李言/ });
  await modal.getByRole('checkbox', { name: '同时授予超级管理员' }).check();
  await interrupt(page, /\/iam\/tenants\/101\/users$/, 'response');
  await modal.getByRole('button', { name: '绑定并授权' }).press('Enter');
  await expect(modal.getByRole('alert')).toBeFocused();
  await expect(modal.getByRole('button', { name: '绑定并授权' })).toBeDisabled();
  await page.keyboard.press('Tab');
  await expect(modal.getByRole('button', { name: '返回成员列表' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(person.getByRole('checkbox', { name: '选择 李言（employee3）' })).toBeFocused();
  await expect(person.getByRole('button', { name: '解绑', exact: true })).toBeInViewport();
  await done();
});

test('解绑会清除原角色，重新绑定并授权只更新目标租户的超级管理员', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/tenants');
  const { person, done } = await findMember(page, '研发租户', 'employee1');
  await person.getByText('解绑', { exact: true }).click();
  await page.getByRole('button', { name: '确认解绑' }).click();
  await expect(person).toContainText('未绑定');
  await person.getByText('绑定', { exact: true }).click();
  const modal = page.getByRole('dialog', { name: /绑定 周宁/ });
  await modal.getByRole('checkbox', { name: '同时授予超级管理员' }).check();
  await modal.getByRole('button', { name: '取消' }).click();
  await expect(person).toContainText('未绑定');
  await person.getByText('绑定', { exact: true }).click();
  await expect(modal.getByRole('checkbox')).not.toBeChecked();
  await modal.getByRole('checkbox').check();
  await modal.getByRole('button', { name: '绑定并授权' }).click();
  await expect(person).toContainText('已绑定');
  await done();

  await switchTenant(page, '研发租户');
  const main = await roleMembers(page, 'SUPER_ADMIN');
  await expect(main.getByRole('button', { name: '移除 常飞' })).toBeVisible();
  const member = main.getByRole('button', { name: '移除 周宁' });
  await expect(member).toBeVisible();
  await openMenu(page, '/platform/tenants');
  await roleMembers(page, 'AUDITOR');
  await expect(main.getByText('当前角色暂无用户', { exact: true })).toBeVisible();
  await expect(member).toBeHidden();
  await openMenu(page, '/platform/tenants');
  await switchTenant(page, '演示租户');
  await roleMembers(page, 'AUDITOR');
  await expect(member).toBeVisible();
});

test('新员工属于创建时的租户，绑定后才出现在另一租户，解绑保留原员工档案', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/rbac');
  const main = page.locator('main');
  await main.locator('.ant-tree').getByText('产品部', { exact: true }).click();
  await main.getByText('新建员工', { exact: true }).click();
  const form = page.getByRole('dialog', { name: '新建员工' });
  await form.locator('#createEmployee_username').fill('tenant_join');
  await form.locator('#createEmployee_password').fill('Preview-1234');
  await form.locator('#createEmployee_displayName').fill('跨租户成员');
  await form.getByText('确定', { exact: true }).click();
  await expect(form).toBeHidden();
  await expect(main.getByText('跨租户成员', { exact: true })).toBeVisible();
  await openMenu(page, '/platform/tenants');
  const source = await findMember(page, '演示租户', 'tenant_join');
  await expect(source.person).toContainText('已绑定');
  await source.done();

  const target = await findMember(page, '研发租户', 'tenant_join');
  await expect(target.person).toContainText('未绑定');
  await target.person.getByText('绑定', { exact: true }).click();
  await page.getByRole('button', { name: '确认绑定' }).click();
  await expect(target.person).toContainText('已绑定');
  await target.done();
  await switchTenant(page, '研发租户');
  const linked = await findMember(page, '研发租户', 'tenant_join');
  await expect(linked.person).toContainText('已绑定');
  await linked.person.getByText('解绑', { exact: true }).click();
  await page.getByRole('button', { name: '确认解绑' }).click();
  await expect(linked.person).toContainText('未绑定');
  await linked.done();
  const original = await findMember(page, '演示租户', 'tenant_join');
  await expect(original.person).toContainText('已绑定');
  await original.done();
  await switchTenant(page, '演示租户');
  await openMenu(page, '/platform/rbac');
  await main.locator('.ant-tree').getByText('产品部', { exact: true }).click();
  await expect(main.getByText('跨租户成员', { exact: true })).toBeVisible();
});

test('总部不提供删除入口，下级组织保留删除和取消操作', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/rbac');
  const main = page.locator('main');
  const actions = main.getByRole('button', { name: '组织操作' });
  await actions.click();
  await expect(page.getByRole('menuitem', { name: '编辑组织' })).toBeVisible();
  const remove = page.getByRole('menuitem', { name: '删除部门' });
  await expect(remove).toBeHidden();
  await page.keyboard.press('Escape');
  await main.locator('.ant-tree').getByText('运营部', { exact: true }).click();
  await actions.click();
  await remove.click();
  const dialog = page.getByRole('dialog', { name: '删除部门' });
  await dialog.getByText('取消', { exact: true }).click();
  await expect(dialog).toBeHidden();
  await expect(actions).toBeFocused();
  await expect(main.locator('.ant-tree').getByText('运营部', { exact: true })).toBeVisible();
});

test('解除本人绑定再以普通成员加入后，不继承原租户的管理员入口', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/tenants');
  const { person, done } = await findMember(page, '研发租户', 'admin');
  await person.getByText('解绑', { exact: true }).click();
  await page.getByRole('button', { name: '确认解绑' }).click();
  await expect(person).toContainText('未绑定');
  await person.getByText('绑定', { exact: true }).click();
  await page.getByRole('button', { name: '确认绑定' }).click();
  await expect(person).toContainText('已绑定');
  await done();
  // This role has no console landing page, so switching replaces the header with the 403 screen.
  await choose(page, page.getByRole('combobox', { name: '当前租户' }), '研发租户');
  await expect(page).toHaveURL(/#\/forbidden$/);
  await expect(page.getByRole('heading', { name: '无权访问' })).toBeVisible();
  await expect(page.locator('main')).not.toContainText('新建租户');
  await page.getByRole('button', { name: '前往账号安全' }).click();
  await expect(page).toHaveURL(/#\/account\/security$/);
  await expect(page.locator('main')).toContainText('账号安全');
  await expect(currentTenantLabel(page)).toHaveText('研发租户');
  await expect(page.getByRole('menuitem', { name: '租户管理' })).toHaveCount(0);
});

test('新绑定成员先出现在总部，指定首个部门后可按该部门回查，不影响其他租户', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/tenants');
  const { person, done } = await findMember(page, '演示租户', 'employee3');
  await person.getByRole('button', { name: '绑定', exact: true }).click();
  await page.getByRole('button', { name: '确认绑定' }).click();
  await expect(person).toContainText('已绑定');
  await done();
  await openMenu(page, '/platform/rbac');
  const main = page.locator('main');
  const row = main.locator('tr[data-row-key]:visible').filter({ hasText: 'employee3' });
  await expect(row).toContainText('李言');
  await row.getByText('查看详情').click();
  await expect(main).toContainText('当前员工暂无角色');
  await main.getByRole('tab', { name: '部门', exact: true }).click();
  await expect(main).toContainText('当前员工暂无部门');
  await main.getByText('新增部门', { exact: true }).click();
  const form = page.getByRole('dialog', { name: '新增部门' });
  await expect(form.getByRole('checkbox', { name: '设为主部门' })).toBeChecked();
  await choose(page, form.locator('#employee-add-department'), '产品部');
  await choose(page, form.locator('#employee-add-position'), '成员');
  await form.getByText('确定', { exact: true }).click();
  await expect(form).toBeHidden();
  await expect(main.getByRole('button', { name: '设为主部门 产品部' })).toBeDisabled();
  await main.getByRole('button', { name: '返回组织架构' }).click();
  await main.locator('.ant-tree').getByText('产品部', { exact: true }).click();
  await expect(row).toContainText('产品部');
  await switchTenant(page, '研发租户');
  await openMenu(page, '/platform/rbac');
  await main.locator('.ant-tree').getByText('运营部', { exact: true }).click();
  await expect(row).toContainText('运营部');
  await expect(row).not.toContainText('产品部');
});

test('内部员工同步可关联尚未加入当前租户的账号，租户授权独立，移出成员后登录关联仍可查', async ({
  consolePage: page
}) => {
  const main = page.locator('main');
  const row = main
    .getByRole('region', { name: '来源身份与本地用户' })
    .locator('tr[data-row-key]')
    .filter({ hasText: '30100' });
  const sync = async () => {
    await openMenu(page, '/platform/user-sync');
    await expect(row).toBeVisible();
  };
  const member = async () => {
    await main.getByRole('link', { name: '租户管理' }).click();
    await expect(page).toHaveURL(/platform\/tenants$/);
    return findMember(page, '演示租户', 'employee3');
  };
  await sync();
  await row.getByText('绑定用户').click();
  const dialog = page.getByRole('dialog', { name: '绑定本地用户' });
  await dialog.getByLabel('搜索本地用户').fill('employee3');
  await dialog.getByText('搜索用户').click();
  await dialog.getByText('李言（employee3）').click();
  await dialog.getByText('确认绑定').click();
  await expect(dialog).toBeHidden();
  await expect(row).toContainText('李言');
  await expect(row).toContainText('仅登录身份关联');
  const unassigned = await member();
  await expect(unassigned.person).toContainText('未绑定');
  await unassigned.person.getByText('绑定', { exact: true }).click();
  await page.getByRole('button', { name: '确认绑定' }).click();
  await expect(unassigned.person).toContainText('已绑定');
  await unassigned.done();
  await sync();
  await expect(row).toContainText('李言');
  const assigned = await member();
  await assigned.person.getByText('解绑', { exact: true }).click();
  await page.getByRole('button', { name: '确认解绑' }).click();
  await expect(assigned.person).toContainText('未绑定');
  await assigned.done();
  await sync();
  await expect(row).toContainText('李言');
  await switchTenant(page, '研发租户');
  await expect(row).toContainText('尚未绑定');
  await switchTenant(page, '演示租户');
  await expect(row).toContainText('李言');
  await row.getByText('解绑', { exact: true }).click();
  await page
    .locator('.ant-popover:visible')
    .getByRole('button', { name: /确\s*定/ })
    .click();
  await expect(row).toContainText('尚未绑定');
  const detached = await member();
  await expect(detached.person).toContainText('未绑定');
  await detached.done();
});
