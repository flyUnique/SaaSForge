import { expect } from '@playwright/test';
import { choose, openMenu, test } from './console';

test('组织树与员工分页，取消建档后重新创建，员工授权同步到角色用户列表', async ({ homePage: page }) => {
  await openMenu(page, '/rbac');
  const main = page.locator('main');
  const rows = main.locator('tr[data-row-key]:visible');
  await expect(rows).toHaveCount(20);
  await main.locator('.ant-pagination-next').click();
  await expect(rows).toHaveCount(8);
  await main.locator('.ant-tree').getByText('产品部', { exact: true }).click();
  await expect(rows).toHaveCount(7);
  const form = page.getByRole('dialog', { name: '新建员工' });
  await main.getByText('新建员工', { exact: true }).click();
  await form.locator('#createEmployee_username').fill('discarded');
  await form.getByText('取消', { exact: true }).click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(form).toBeHidden();
  await main.getByText('新建员工', { exact: true }).click();
  await expect(form.locator('#createEmployee_username')).toHaveValue('');
  await form.locator('#createEmployee_username').fill('preview_user');
  await form.locator('#createEmployee_password').fill('Preview-1234');
  await form.locator('#createEmployee_displayName').fill('样例员工');
  await form.getByText('确定', { exact: true }).click();
  const employee = rows.filter({ hasText: '样例员工' });
  await expect(employee).toContainText('产品部');
  await employee.getByText('查看详情').click();
  const role = page.getByRole('dialog', { name: '新增角色' });
  await main.getByText('新增角色').click();
  await expect(role.getByText('授予角色')).toBeVisible();
  await choose(page, role.getByRole('combobox'), 'MEMBER · 成员');
  await role.getByText('授予角色').click();
  await expect(role).toBeHidden();
  await expect(rows).toContainText('MEMBER');
  await main.getByRole('button', { name: '返回组织架构' }).click();
  await main.getByRole('tab', { name: '角色管理' }).click();
  await rows.filter({ hasText: 'MEMBER' }).getByText('配置权限').click();
  await main.getByRole('tab', { name: '用户' }).click();
  await expect(employee).toContainText('preview_user');
});

test('业务角色按整组授权，保存后退出重进并检查回显', async ({ homePage: page }) => {
  await openMenu(page, '/rbac');
  const main = page.locator('main');
  await main.getByRole('tab', { name: '角色管理' }).click();
  const open = async () => {
    await main.locator('tr[data-row-key]:visible').filter({ hasText: 'MEMBER' }).getByText('配置权限').click();
    await main.getByRole('treeitem', { name: /概览/ }).locator('.ant-tree-switcher').click();
  };
  await open();
  const grant = main.getByLabel('数据驾驶舱', { exact: true });
  await grant.check();
  const save = main.getByRole('button', { name: '保存功能权限' });
  await save.click();
  await expect(save).toBeDisabled();
  await main.getByRole('button', { name: '返回角色管理' }).click();
  await open();
  await expect(grant).toBeChecked();
});

test('平台角色核对、修改数据范围后重新读取生效范围', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/rbac');
  const main = page.locator('main');
  await main.getByRole('tab', { name: '角色管理' }).click();
  await main.locator('tr[data-row-key]:visible').filter({ hasText: 'MEMBER' }).getByText('配置权限').click();
  await main.getByText('核对数据范围').click();
  const review = page.getByRole('dialog', { name: /核对数据范围/ });
  await expect(review).toContainText('bi:dashboard · 本人');
  await review.getByText('维护数据范围').click();
  await choose(page, review.getByRole('combobox', { name: 'bi:dashboard' }), '本部门及下级');
  await review.getByText('保存数据范围').click();
  await page.getByText('确认修改', { exact: true }).click();
  await expect(review).toContainText('bi:dashboard · 本部门及下级');
  await review.getByText('重新核对').click();
  await expect(review).toContainText('bi:dashboard · 本部门及下级');
  await review.getByRole('button', { name: '关闭' }).last().click();
  await expect(review).toBeHidden();
});
