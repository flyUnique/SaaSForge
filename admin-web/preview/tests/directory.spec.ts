import { expect, type Page } from '@playwright/test';
import { holdRead, holdRequest, interrupt } from './mockTransport';
import { choose, login, openMenu, platform, test } from './console';

test('员工列表收窄为卡片时保留同一员工的详情入口，返回宽屏仍能打开详情', async ({ homePage: page }) => {
  await openMenu(page, '/rbac');
  const list = page.getByRole('region', { name: '员工列表' });
  const name = list.getByRole('button', { name: '周宁', exact: true });
  await name.focus();
  await page.setViewportSize({ width: 390, height: 780 });
  const card = list.getByRole('listitem').filter({ hasText: '周宁' });
  const detail = card.getByRole('button', { name: '查看详情' });
  await expect(detail).toBeFocused();
  await expect(detail).toBeInViewport();
  await page.setViewportSize({ width: 1440, height: 930 });
  const open = list.getByRole('row').filter({ hasText: '周宁' }).getByRole('button', { name: '查看详情' });
  await expect(open).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('button', { name: '返回组织架构' })).toBeVisible();
  await page.getByRole('button', { name: '返回组织架构' }).click();
  await expect(open).toBeFocused();
});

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
  await expect(rows).toHaveCount(20);
  await expect(rows.first()).toContainText('employee10');
  await main.locator('.ant-pagination-next:visible').click();
  await expect(rows).toHaveCount(7);
  await expect(employee).toContainText('preview_user');
  const filter = main.getByLabel('搜索用户名或姓名');
  await filter.fill('PREVIEW_USER');
  await filter.press('Enter');
  await expect(rows).toHaveCount(1);
  await expect(employee).toContainText('产品部');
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

test('有成员的角色删除受阻，移除成员后可以删除，取消确认保持列表不变', async ({ homePage: page }) => {
  await openMenu(page, '/rbac');
  const main = page.locator('main');
  await main.getByRole('tab', { name: '角色管理' }).click();
  const row = main.locator('tr[data-row-key]:visible').filter({ hasText: 'AUDITOR' });
  const remove = row.getByRole('button', { name: '删除 审计员' });
  const dialog = page.getByRole('dialog');
  await remove.click();
  await dialog.getByRole('button', { name: '删除角色' }).click();
  await expect(dialog).toContainText('角色仍有关联用户，无法删除');
  await dialog.getByText('取消', { exact: true }).click();
  await row.getByText('配置权限').click();
  await main.getByRole('tab', { name: '用户', exact: true }).click();
  const dismiss = main.getByRole('button', { name: '移除 周宁' });
  await dismiss.press('Enter');
  const cancel = page.locator('.ant-popconfirm:visible').getByRole('button', { name: '取消' });
  await expect(cancel).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(dismiss).toBeFocused();
  await dismiss.click();
  await page
    .locator('.ant-popover:visible')
    .getByRole('button', { name: /确\s*定/ })
    .click();
  await expect(dismiss).toBeHidden();
  await expect(main.getByRole('button', { name: '刷新', exact: true })).toBeFocused();
  await main.getByRole('button', { name: '返回角色管理' }).click();
  await remove.click();
  await dialog.getByText('取消', { exact: true }).click();
  await expect(row).toBeVisible();
  await remove.click();
  await dialog.getByRole('button', { name: '删除角色' }).click();
  await expect(dialog).toBeHidden();
  await main.getByRole('button', { name: '刷新角色列表' }).click();
  await expect(row).toHaveCount(0);
});

test('最后一位超级管理员不可移除，按姓名增补后可移除新增成员', async ({ homePage: page }) => {
  await openMenu(page, '/rbac');
  const main = page.locator('main');
  await main.getByRole('tab', { name: '角色管理' }).click();
  await main.locator('tr[data-row-key]:visible').filter({ hasText: 'SUPER_ADMIN' }).getByText('配置权限').click();
  await main.getByRole('tab', { name: '用户', exact: true }).click();
  const current = main.getByRole('button', { name: '移除 常飞' });
  const confirm = page.locator('.ant-popover:visible').getByRole('button', { name: /确\s*定/ });
  await current.click();
  await confirm.click();
  await expect(main).toContainText('至少保留一位已启用的超级管理员');
  await expect(current).toBeVisible();
  await main.getByText('添加用户', { exact: true }).click();
  const form = page.getByRole('dialog', { name: '添加角色用户' });
  const search = form.getByLabel('搜索可添加用户');
  await search.fill('王珊');
  await search.press('Enter');
  await expect(form.getByRole('checkbox')).toHaveCount(1);
  await form.getByRole('checkbox').check();
  await form.getByRole('button', { name: '确认授权' }).click();
  await expect(form).toBeHidden();
  const added = main.getByRole('button', { name: '移除 王珊' });
  await expect(added).toBeVisible();
  await added.click();
  await confirm.click();
  await expect(added).toBeHidden();
  await expect(current).toBeVisible();
});

test('部门删除可迁移下级、岗位和员工，树选中迁移目标后按新部门筛选', async ({ homePage: page }) => {
  await openMenu(page, '/rbac');
  const main = page.locator('main');
  const tree = main.locator('.ant-tree');
  const action = async (name: string) => {
    await main.getByRole('button', { name: '组织操作' }).click();
    await page.locator('.ant-dropdown:visible').getByText(name, { exact: true }).click();
  };
  await tree.getByText('产品部', { exact: true }).click();
  const rows = main.locator('tr[data-row-key]:visible');
  await expect(rows).toHaveCount(7);
  await action('新建下级组织');
  const form = page.getByRole('dialog', { name: '新建组织' });
  await form.getByLabel('组织名称').fill('原型验收组');
  await form.getByText('确定', { exact: true }).click();
  await expect(form).toBeHidden();
  await expect(main).toContainText('原型验收组及下级员工');
  await tree.getByText('产品部', { exact: true }).click();
  await action('删除部门');
  const dialog = page.getByRole('dialog', { name: '删除部门' });
  await choose(page, dialog.getByRole('combobox'), '研发部');
  await dialog.getByText('确定', { exact: true }).click();
  await expect(dialog).toBeHidden();
  await expect(tree.getByText('产品部', { exact: true })).toBeHidden();
  const target = tree.getByRole('treeitem', { name: /研发部/ });
  await target.locator('.ant-tree-switcher').click();
  await expect(tree.getByText('原型验收组', { exact: true })).toBeVisible();
  await tree.getByText('研发部', { exact: true }).click();
  await expect(rows).toHaveCount(14);
  const moved = rows.filter({ hasText: '周宁' });
  await expect(moved).toContainText('研发部');
  await moved.getByText('查看详情').click();
  await main.getByRole('tab', { name: '部门', exact: true }).click();
  await expect(rows).toContainText('研发部');
  await expect(rows).toContainText('成员');
});

test('新建角色首次打开不触发未挂载表单警告，放弃填写后重新建档并核对重名错误', async ({ homePage: page }) => {
  await openMenu(page, '/rbac');
  const main = page.locator('main');
  await main.getByRole('tab', { name: '角色管理' }).click();
  const create = main.getByRole('button', { name: '新建角色' });
  const modal = page.getByRole('dialog', { name: '新建角色' });
  const code = modal.locator('#roleCode');
  await create.click();
  await code.fill('MANAGER');
  await modal.getByText('取消', { exact: true }).click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(modal).toBeHidden();
  await create.click();
  await expect(code).toHaveValue('');
  await code.fill('   ');
  await modal.locator('#roleName').fill('   ');
  await choose(page, modal.locator('#userType'), '内部用户');
  await modal.getByText('确定', { exact: true }).click();
  await expect(modal).toContainText('请输入角色编码');
  await expect(modal).toContainText('请输入角色名称');
  await expect(code).toBeFocused();
  await code.fill(' MEMBER ');
  await modal.locator('#roleName').fill('验收主管');
  await modal.getByText('确定', { exact: true }).click();
  await expect(modal).toContainText('保存失败，输入已保留');
  await expect(modal.locator('#roleName')).toHaveValue('验收主管');
  await code.fill('MANAGER');
  await modal.getByText('确定', { exact: true }).click();
  await expect(modal).toBeHidden();
  await expect(main.locator('tr[data-row-key]:visible').filter({ hasText: 'MANAGER' })).toContainText('验收主管');
});

test('员工资料保存后新增部门、指定主部门、移除原部门及删除后回查', async ({ homePage: page }) => {
  await openMenu(page, '/rbac');
  const main = page.locator('main');
  const employee = main
    .locator('tr[data-row-key]:visible')
    .filter({ has: page.getByText('employee1', { exact: true }) });
  await employee.getByText('查看详情').click();
  await main.getByText('编辑员工', { exact: true }).click();
  const edit = page.getByRole('dialog', { name: '编辑员工' });
  await edit.getByLabel('姓名').fill('周宁验收');
  await edit.getByLabel('邮箱').fill('preview@example.invalid');
  await edit.getByText('确定', { exact: true }).click();
  await expect(edit).toBeHidden();
  await expect(main).toContainText('preview@example.invalid');
  await main.getByRole('tab', { name: '部门', exact: true }).click();
  await main.getByText('新增部门', { exact: true }).click();
  const add = page.getByRole('dialog', { name: '新增部门' });
  await choose(page, add.locator('#employee-add-department'), '研发部');
  await choose(page, add.locator('#employee-add-position'), '成员');
  await add.getByText('确定', { exact: true }).click();
  await expect(add).toBeHidden();
  const primary = main.getByRole('button', { name: '设为主部门 研发部' });
  await primary.click();
  await expect(primary).toBeDisabled();
  const remove = main.getByRole('button', { name: '移除部门 产品部' });
  await remove.click();
  await page.locator('.ant-popover:visible').getByText('确定', { exact: true }).click();
  await expect(remove).toBeHidden();
  await expect(main.getByRole('button', { name: '新增部门' })).toBeFocused();
  await expect(main.getByRole('button', { name: '移除部门 研发部' })).toBeDisabled();
  await main.getByRole('button', { name: '返回组织架构' }).click();
  await main.locator('.ant-tree').getByText('研发部', { exact: true }).click();
  await expect(employee).toContainText('周宁验收');
  await expect(employee).not.toContainText('产品部');
  await employee.getByText('查看详情').click();
  const drop = page.getByRole('dialog', { name: '删除员工' });
  await main.getByText('删除员工', { exact: true }).click();
  await drop.getByText('取消', { exact: true }).click();
  await expect(drop).toBeHidden();
  await main.getByText('删除员工', { exact: true }).click();
  await drop.getByText('确定', { exact: true }).click();
  await expect(drop).toBeHidden();
  await expect(main.getByText('新建员工', { exact: true })).toBeVisible();
  await main.getByText('刷新', { exact: true }).click();
  await expect(main.locator('tr[data-row-key]:visible').first()).toBeVisible();
  await expect(employee).toHaveCount(0);
});

test('员工详情删除超级管理员及移除最后一位管理员角色均给出具体原因，取消与重开不改变归属', async ({
  homePage: page
}) => {
  await openMenu(page, '/rbac');
  const main = page.locator('main');
  const row = main.locator('tr[data-row-key]:visible').filter({ has: page.getByText('admin', { exact: true }) });
  await row.getByText('查看详情').click();
  const drop = page.getByRole('dialog', { name: '删除员工' });
  const trigger = main.getByRole('button', { name: '删除员工' });
  const adminRole = main.getByRole('button', { name: '移除角色 超级管理员' });
  await expect(adminRole).toBeDisabled();
  await trigger.click();
  await expect(drop).toContainText('常飞');
  await drop.getByText('确定', { exact: true }).click();
  await expect(drop.getByRole('alert')).toContainText('不能删除超级管理员');
  await drop.getByText('取消', { exact: true }).click();
  await expect(trigger).toBeFocused();
  await expect(adminRole).toBeDisabled();
  await expect(main).toContainText('总部');
  await trigger.click();
  await expect(drop.getByRole('alert')).toBeHidden();
  await drop.getByText('取消', { exact: true }).click();
  await main.getByText('新增角色', { exact: true }).click();
  const form = page.getByRole('dialog', { name: '新增角色' });
  await choose(page, form.getByRole('combobox'), 'MEMBER · 成员');
  await form.getByText('授予角色').click();
  await expect(form).toBeHidden();
  await expect(adminRole).toBeEnabled();
  await adminRole.click();
  const confirm = page.locator('.ant-popconfirm:visible');
  await confirm.getByText('确定', { exact: true }).click();
  await expect(main.getByRole('alert')).toContainText('至少保留一位已启用的超级管理员');
  await expect(adminRole).toBeFocused();
  await main.getByRole('button', { name: '移除角色 成员' }).click();
  await confirm.getByText('确定', { exact: true }).click();
  await expect(main.getByRole('alert')).toBeHidden();
  await expect(adminRole).toBeDisabled();
  await main.getByRole('button', { name: '返回组织架构' }).click();
  await row.getByText('查看详情').click();
  await expect(adminRole).toBeDisabled();
  await expect(main).toContainText('总部');
});

async function addEmployeeDepartment(page: Page) {
  await openMenu(page, '/rbac');
  const main = page.locator('main');
  const employee = main
    .locator('tr[data-row-key]:visible')
    .filter({ has: page.getByText('employee1', { exact: true }) });
  await employee.getByText('查看详情').click();
  await main.getByRole('tab', { name: '部门', exact: true }).click();
  const trigger = main.getByRole('button', { name: '新增部门' });
  const dialog = page.getByRole('dialog', { name: '新增部门' });
  const org = dialog.locator('#employee-add-department');
  const position = dialog.locator('#employee-add-position');
  const primary = dialog.getByRole('checkbox', { name: '设为主部门' });
  const save = dialog.getByText('确定', { exact: true });
  const cancel = dialog.getByText('取消', { exact: true });
  return { main, trigger, dialog, org, position, primary, save, cancel };
}

test('新增部门空提交定位，改主部门后继续编辑或放弃，重开不保留草稿', async ({ homePage: page }) => {
  const { main, trigger, dialog, org, position, primary, save, cancel } = await addEmployeeDepartment(page);
  await trigger.click();
  await expect(org).toBeEnabled();
  await save.click();
  await expect(dialog.getByRole('alert')).toContainText('请选择部门');
  await expect(org).toBeFocused();
  await choose(page, org, '研发部');
  await expect(dialog.getByRole('alert')).toBeHidden();
  await choose(page, position, '成员');
  await primary.check();
  await cancel.click();
  await page.getByRole('button', { name: '继续编辑' }).click();
  await expect(dialog).toContainText('研发部');
  await expect(dialog).toContainText('成员');
  await expect(primary).toBeChecked();
  await page.keyboard.press('Escape');
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(trigger).toBeFocused();
  await expect(main.getByRole('button', { name: '设为主部门 产品部' })).toBeDisabled();
  await expect(main.getByRole('button', { name: '移除部门 研发部' })).toBeHidden();
  await trigger.click();
  await expect(dialog).not.toContainText('研发部');
  await expect(position).toBeDisabled();
  await expect(primary).not.toBeChecked();
  await primary.check();
  await cancel.click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(trigger).toBeFocused();
});

test('新增部门切换组织立即撤掉旧岗位，慢响应不覆盖后来选择，提交失败保留可重试', async ({ homePage: page }) => {
  const { main, trigger, dialog, org, position, primary, save } = await addEmployeeDepartment(page);
  await trigger.click();
  await choose(page, org, '研发部');
  await choose(page, position, '成员');
  await primary.check();
  const release = await holdRead(page, /\/iam\/org-units\/14\/positions$/);
  try {
    await choose(page, org, '运营部');
    await expect(position).toBeDisabled();
    await expect(dialog).not.toContainText('成员');
    await choose(page, org, '总部');
    await choose(page, position, '成员');
  } finally {
    await release();
  }
  await expect(dialog).toContainText('总部');
  await expect(primary).toBeChecked();
  await interrupt(page, /\/iam\/org-members$/, 'send');
  await save.click();
  await expect(dialog.getByRole('alert')).toContainText('部门新增失败');
  await expect(dialog).toContainText('总部');
  await expect(dialog).toContainText('成员');
  await save.click();
  await expect(dialog).toBeHidden();
  const row = main
    .locator('tr[data-row-key]:visible')
    .filter({ has: page.getByRole('button', { name: '设为主部门 总部' }) });
  await expect(row).toHaveCount(1);
  await expect(row).toContainText('成员');
  await expect(row.getByRole('button', { name: '设为主部门 总部' })).toBeDisabled();
  await expect(main.getByRole('button', { name: '设为主部门 产品部' })).toBeEnabled();
  await expect(main.getByRole('button', { name: '移除部门 运营部' })).toBeHidden();
});

test('新增部门选项读取失败可在弹窗重试，岗位失败不沿用旧项，岗位可留空', async ({ homePage: page }) => {
  const { main, trigger, dialog, org, position, save } = await addEmployeeDepartment(page);
  await interrupt(page, /\/iam\/org-units$/, 'send', 'GET');
  await trigger.click();
  const alert = dialog.getByRole('alert');
  await expect(alert).toContainText('组织数据加载失败');
  await expect(org).toBeDisabled();
  await expect(dialog.getByRole('button', { name: '确定' })).toBeDisabled();
  await alert.getByRole('button', { name: '重试' }).click();
  await choose(page, org, '研发部');
  await choose(page, position, '成员');
  await interrupt(page, /\/iam\/org-units\/14\/positions$/, 'send', 'GET');
  await choose(page, org, '运营部');
  await expect(alert).toContainText('岗位数据加载失败');
  await expect(position).toBeDisabled();
  await expect(dialog).not.toContainText('成员');
  await alert.getByRole('button', { name: '重试' }).click();
  await expect(alert).toBeHidden();
  await expect(position).toBeEnabled();
  await save.click();
  await expect(dialog).toBeHidden();
  const row = main
    .locator('tr[data-row-key]:visible')
    .filter({ has: page.getByRole('button', { name: '设为主部门 运营部' }) });
  await expect(row).toHaveCount(1);
  await expect(row).not.toContainText('成员');
  await expect(row.getByRole('button', { name: '设为主部门 运营部' })).toBeEnabled();
});

test('窄屏员工卡片键盘翻页，查看详情后返回原员工并翻回第一页', async ({ homePage: page }) => {
  await openMenu(page, '/rbac');
  await page.setViewportSize({ width: 390, height: 844 });
  const main = page.locator('main');
  const open = main.getByRole('button', { name: '查看详情', exact: true });
  await expect(open).toHaveCount(20);
  const pager = main.locator('.organization-management__pagination');
  await pager.locator('.ant-pagination-next').press('Enter');
  await expect(open).toHaveCount(8);
  await expect(pager.locator('.ant-pagination-item-2')).toBeFocused();
  await open.first().press('Enter');
  const back = main.getByRole('button', { name: '返回组织架构' });
  await back.press('Enter');
  await expect(back).toBeHidden();
  await expect(open.first()).toBeFocused();
  await pager.locator('.ant-pagination-prev').press('Enter');
  await expect(open).toHaveCount(20);
  await expect(pager.locator('.ant-pagination-item-1')).toBeFocused();
});

for (const [tenant, route, runtime] of [
  ['演示租户', '/rbac', false],
  ['协作组织', '/rbac', true],
  ['演示租户', '/platform/rbac', true]
] as const) {
  test(
    '角色授权目录按租户和区域显示账号安全与流程菜单，保存后回显 · ' + tenant + ' ' + route,
    async ({ entryPage: page }) => {
      await login(page, tenant);
      if (route === '/platform/rbac') await platform(page);
      await openMenu(page, route);
      const main = page.locator('main');
      await main.getByRole('tab', { name: '角色管理' }).click();
      const expand = async (name: RegExp) => main.getByRole('treeitem', { name }).locator('.ant-tree-switcher').click();
      const account = main.getByLabel('账号安全', { exact: true });
      const read = main.getByLabel('查看自己的 API Key', { exact: true });
      const reset = main.getByLabel('重置自己的 API Key', { exact: true });
      const open = async () => {
        await main.locator('tr[data-row-key]:visible').filter({ hasText: 'MEMBER' }).getByText('配置权限').click();
        await expand(/系统与权限/);
        await expect(account).toBeVisible();
        await expand(/账号安全/);
        await expect(read).toBeVisible();
      };
      await open();
      const workflows = main.getByRole('treeitem', { name: /流程与任务/ });
      if (runtime) {
        await expand(/流程与任务/);
        await expect(main.getByLabel('定时任务', { exact: true })).toBeVisible();
      } else await expect(workflows).toHaveCount(0);
      await account.check();
      await expect(read).toBeChecked();
      await expect(reset).toBeDisabled();
      await account.uncheck();
      await read.check();
      await expect(account).toHaveJSProperty('indeterminate', true);
      await expect(reset).not.toBeChecked();
      const save = main.getByRole('button', { name: '保存功能权限' });
      await save.press('Enter');
      const refresh = main.getByRole('button', { name: /刷\s*新/ });
      await expect(refresh).toBeFocused();
      await expect(save).toBeDisabled();
      await expect(read).toBeChecked();
      await refresh.click();
      await expect(read).toBeChecked();
      await main.getByRole('button', { name: '返回角色管理' }).click();
      await open();
      await expect(read).toBeChecked();
      await expect(reset).not.toBeChecked();
      await expect(account).toHaveJSProperty('indeterminate', true);
    }
  );
}

test('组织树快速收起再展开总部仍能按部门筛选', async ({ homePage: page }) => {
  await openMenu(page, '/rbac');
  const main = page.locator('main');
  const root = main.getByRole('treeitem', { name: /总部/ });
  await expect(root).toHaveAttribute('aria-expanded', 'true');
  await root.locator('.ant-tree-switcher').dblclick();
  await expect(root).toHaveAttribute('aria-expanded', 'true');
  await main.locator('.ant-tree').getByText('研发部', { exact: true }).click();
  await expect(main.locator('tr[data-row-key]:visible')).toHaveCount(7);
});

for (const phase of ['send', 'response', 'readback'] as const) {
  test('角色功能授权遇到断网先核对结果，保留树和草稿，核对不重复写入 · ' + phase, async ({ homePage: page }) => {
    await openMenu(page, '/rbac');
    const main = page.locator('main');
    await main.getByRole('tab', { name: '角色管理' }).click();
    await main.locator('tr[data-row-key]:visible').filter({ hasText: 'MEMBER' }).getByText('配置权限').click();
    await main.getByRole('treeitem', { name: /概览/ }).locator('.ant-tree-switcher').click();
    const grant = main.getByLabel('数据驾驶舱', { exact: true });
    const save = main.getByRole('button', { name: '保存功能权限' });
    const refresh = main.getByRole('button', { name: /刷\s*新/ });
    const write = /\/iam\/roles\/102\/permissions$/;
    const read = /\/iam\/roles\/102\/menu-permissions$/;
    await grant.check();
    if (phase === 'readback') await interrupt(page, read, 'send', 'GET');
    await interrupt(page, write, phase === 'send' ? 'send' : 'response');
    await save.click();
    if (phase === 'send') {
      await expect(main.getByRole('alert')).toContainText('尚未生效');
      await expect(grant).toBeChecked();
      await expect(save).toBeEnabled();
      await save.press('Enter');
    }
    if (phase === 'readback') {
      await expect(main.getByRole('alert')).toContainText('未能核对保存结果');
      const check = main.getByRole('button', { name: '核对保存结果' });
      await expect(check).toBeFocused();
      await expect(grant).toBeDisabled();
      const release = await holdRequest(page, write, 'POST');
      try {
        await check.press('Enter');
        await expect(refresh).toBeFocused({ timeout: 3000 });
      } finally {
        await release();
      }
    }
    await expect(refresh).toBeFocused();
    await expect(main.getByRole('alert')).toHaveCount(0);
    await expect(save).toBeDisabled();
    await expect(grant).toBeChecked();
    await refresh.click();
    await expect(grant).toBeChecked();
    await expect(grant).toBeEnabled();
  });
}

test('核对中切到角色用户可继续编辑或放弃，回到权限读取实际结果，展开状态不串角色', async ({ homePage: page }) => {
  await page.setViewportSize({ width: 390, height: 810 });
  await page.getByRole('button', { name: '打开导航' }).click();
  await openMenu(page, '/rbac');
  const main = page.locator('main');
  await main.getByRole('tab', { name: '角色管理' }).click();
  const open = async (name: string) => {
    await main.getByRole('article', { name, exact: true }).getByRole('button', { name: '配置权限' }).click();
    const overview = main.getByRole('treeitem', { name: /概览/ });
    await expect(overview).toHaveAttribute('aria-expanded', 'false');
    await overview.locator('.ant-tree-switcher').click();
  };
  await open('成员');
  const dashboard = main.getByLabel('数据驾驶舱', { exact: true });
  const users = main.getByRole('tab', { name: '用户', exact: true });
  await dashboard.check();
  await interrupt(page, /\/iam\/roles\/102\/menu-permissions$/, 'send', 'GET');
  await interrupt(page, /\/iam\/roles\/102\/permissions$/, 'response');
  await main.getByRole('button', { name: '保存功能权限' }).press('Enter');
  const verify = main.getByRole('button', { name: '核对保存结果' });
  await expect(verify).toBeFocused();
  await users.click();
  await page.getByRole('button', { name: '继续编辑' }).click();
  await expect(verify).toBeEnabled();
  await expect(dashboard).toBeChecked();
  await expect(users).toBeFocused();
  await expect(users).toHaveAttribute('aria-posinset', '2');
  await expect(users).toHaveAttribute('aria-setsize', '2');
  await users.press('Enter');
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(users).toHaveAttribute('aria-selected', 'true');
  await main.getByRole('tab', { name: '功能权限' }).click();
  await expect(dashboard).toBeChecked();
  await expect(dashboard).toBeEnabled();
  await expect(verify).toBeHidden();
  await main.getByRole('button', { name: '返回角色管理' }).click();
  await open('审计员');
  await expect(dashboard).not.toBeChecked();
});

test('业务后台退出前确认未保存的角色权限，继续编辑后保留选择并可以保存', async ({ homePage: page }) => {
  await openMenu(page, '/rbac');
  const main = page.locator('main');
  await main.getByRole('tab', { name: '角色管理' }).click();
  await main.locator('tr[data-row-key]:visible').filter({ hasText: 'MEMBER' }).getByText('配置权限').click();
  await main.getByRole('treeitem', { name: /概览/ }).locator('.ant-tree-switcher').click();
  const grant = main.getByLabel('数据驾驶舱', { exact: true });
  await grant.check();
  const exit = page.getByRole('button', { name: '退出', exact: true });
  await exit.press('Enter');
  const confirm = page.getByRole('dialog', { name: '放弃修改并退出登录？' });
  await confirm.getByRole('button', { name: '继续编辑' }).click();
  await expect(confirm).toBeHidden();
  await expect(exit).toBeFocused();
  await expect(grant).toBeChecked();
  const save = main.getByRole('button', { name: '保存功能权限' });
  await expect(save).toBeEnabled();
  await save.click();
  await expect(save).toBeDisabled();
  await expect(exit).toBeEnabled();
  await exit.click();
  await expect(page.getByRole('button', { name: '登录', exact: true })).toBeVisible();
  await expect(page.getByRole('dialog')).toHaveCount(0);
});

test('键盘移动组织树和角色权限树，展开、收起和勾选反馈对应可见名称', async ({ homePage: page }) => {
  await openMenu(page, '/rbac');
  const main = page.locator('main');
  const sidebar = main.getByRole('complementary', { name: '组织架构' });
  const keyboard = sidebar.getByRole('textbox', { name: '组织架构' });
  const tree = sidebar.getByRole('tree', { name: '组织架构' });
  const root = tree.getByRole('treeitem', { name: '总部', exact: true });
  await expect(root).toHaveAttribute('aria-expanded', 'true');
  await keyboard.focus();
  await page.keyboard.press('ArrowDown');
  await page.keyboard.press('ArrowLeft');
  await expect(root).toHaveAttribute('aria-expanded', 'false');
  await page.keyboard.press('ArrowRight');
  await page.keyboard.press('ArrowDown');
  await expect(sidebar.locator('[aria-live="assertive"]')).toHaveText('总部 > 产品部');
  await page.keyboard.press('Enter');
  const product = tree.getByRole('treeitem', { name: '产品部', exact: true });
  await expect(product).toHaveAttribute('aria-selected', 'true');
  await expect(product).not.toHaveAttribute('aria-expanded', /.+/);
  await expect(root).toHaveAttribute('aria-selected', 'false');
  await expect(main.locator('tr[data-row-key]:visible')).toHaveCount(7);

  await main.getByRole('tab', { name: '角色管理' }).click();
  await main.locator('tr[data-row-key]:visible').filter({ hasText: 'MEMBER' }).getByText('配置权限').click();
  const permission = main.getByRole('tree', { name: '角色功能权限' });
  const overview = permission.getByRole('treeitem', { name: '概览', exact: true });
  const field = main.getByRole('textbox', { name: '角色功能权限' });
  await field.focus();
  await page.keyboard.press('ArrowDown');
  await page.keyboard.press('Enter');
  await expect(overview).toHaveAttribute('aria-expanded', 'true');
  await page.keyboard.press('ArrowDown');
  await expect(main.locator('[aria-live="assertive"]')).toHaveText('概览 > 数据驾驶舱');
  const grant = permission.getByRole('checkbox', { name: '数据驾驶舱', exact: true });
  await expect(grant).not.toBeChecked();
  await page.keyboard.down('Space');
  await page.keyboard.down('Space');
  await page.keyboard.up('Space');
  await expect(grant).toBeChecked();
  await expect(field).toBeFocused();
  await expect(main.getByRole('button', { name: '保存功能权限' })).toBeEnabled();
  await page.keyboard.press('Space');
  await expect(grant).not.toBeChecked();
  await expect(main.getByRole('button', { name: '保存功能权限' })).toBeDisabled();
});

test('窄屏角色授权键盘移到长目录的首尾时，当前权限始终可见', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/rbac');
  const main = page.locator('main');
  await main.getByRole('tab', { name: '角色管理' }).click();
  await main.locator('tr[data-row-key]:visible').filter({ hasText: 'MEMBER' }).getByText('配置权限').click();
  await page.setViewportSize({ width: 320, height: 568 });
  const tree = main.getByRole('tree', { name: '角色功能权限' });
  for (const name of ['系统与权限', '流程与任务', '账号安全', '定时任务']) {
    await tree.getByRole('treeitem', { name, exact: true }).locator('.ant-tree-switcher').click();
  }
  const items = tree.getByRole('treeitem');
  const count = await items.count();
  expect(count).toBeGreaterThan(20);
  const field = main.getByRole('textbox', { name: '角色功能权限' });
  await field.focus();
  for (let i = 0; i < count; i++) await page.keyboard.press('ArrowDown');
  await expect(items.last()).toHaveClass(/ant-tree-treenode-active/);
  await expect(items.last()).toBeInViewport({ ratio: 0.98 });
  await expect(items.last()).toHaveCSS('outline-style', 'solid');
  for (let i = 1; i < count; i++) await page.keyboard.press('ArrowUp');
  await expect(items.first()).toHaveClass(/ant-tree-treenode-active/);
  await expect(items.first()).toBeInViewport({ ratio: 0.98 });
  await expect(field).toBeFocused();
});

for (const width of [320, 1440]) {
  test('员工列表等待组织与员工时显示准确的加载说明，刷新保留当前页 ' + width, async ({ homePage: page }) => {
    await page.setViewportSize({ width, height: width === 320 ? 568 : 930 });
    const list = page.getByRole('region', { name: '员工列表' });
    const details = list.getByRole('button', { name: '查看详情' });
    const status = list.getByRole('status');
    const releaseOrg = await holdRead(page, /\/iam\/org-units$/);
    try {
      await openMenu(page, '/rbac', width === 320 ? 'drawerSearch' : 'tree');
      await expect(status).toHaveText('正在加载组织…');
      await expect(details).toHaveCount(0);
    } finally {
      await releaseOrg();
    }
    await expect(details).toHaveCount(20);
    const releasePage = await holdRead(page, /\/iam\/employees$/);
    try {
      await list.locator('.ant-pagination-next').click();
      await expect(status).toHaveText('正在加载员工…');
      await expect(details).toHaveCount(0);
    } finally {
      await releasePage();
    }
    await expect(details).toHaveCount(8);
    const releaseRefresh = await holdRead(page, /\/iam\/employees$/);
    try {
      await list.getByRole('button', { name: /^刷\s*新$/ }).click();
      await expect(list.locator('.ant-spin-spinning')).toBeVisible();
      await expect(details).toHaveCount(8);
      await expect(status).toHaveCount(0);
    } finally {
      await releaseRefresh();
    }
    await expect(list.locator('.ant-spin-spinning')).toHaveCount(0);
    await expect(details).toHaveCount(8);
  });
}
