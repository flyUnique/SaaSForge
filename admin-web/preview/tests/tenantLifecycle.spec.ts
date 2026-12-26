import { expect, type Page } from '@playwright/test';
import { choose, openMenu, test } from './console';

async function createTenant(page: Page) {
  await openMenu(page, '/platform/tenants');
  const main = page.locator('main');
  const add = main.getByRole('button', { name: '新建租户' });
  await add.press('Enter');
  const dialog = page.getByRole('dialog', { name: '新建租户' });
  await dialog.getByLabel('租户编码').fill('lifecycle');
  await dialog.getByLabel('租户名称').fill('授权测试组织');
  await choose(page, dialog.getByRole('combobox', { name: '类型' }), '组织租户');
  await dialog.getByRole('button', { name: '创建', exact: true }).click();
  await expect(dialog).toBeHidden();
  await expect(add).toBeFocused();
  const row = main.locator('tr[data-row-key]').filter({ hasText: 'lifecycle' });
  await expect(row).toBeVisible();
  return { main, row };
}

async function expectInUse(page: Page) {
  const row = page.locator('main tr[data-row-key]').filter({ hasText: 'lifecycle' });
  const remove = row.getByRole('button', { name: '删除', exact: true });
  await remove.press('Enter');
  const confirm = page.getByRole('dialog', { name: /删除租户/ });
  await confirm.getByRole('button', { name: '删除租户', exact: true }).click();
  await expect(confirm).toContainText('租户仍有关联数据，无法删除');
  await confirm.getByRole('button', { name: '取消' }).click();
  await expect(remove).toBeFocused();
  await page.locator('main').getByRole('button', { name: '刷新', exact: true }).click();
  await expect(row).toBeVisible();
}

test('成员解绑后保留历史关联，不再显示为已绑定，也不能当作全新租户删除', async ({ consolePage: page }) => {
  const { row } = await createTenant(page);
  await row.getByRole('button', { name: '成员' }).click();
  const drawer = page.getByRole('dialog', { name: '授权测试组织 · 成员' });
  const employee = drawer.getByRole('row').filter({ hasText: '周宁' });
  await employee.getByRole('button', { name: '绑定', exact: true }).click();
  await page.getByRole('button', { name: '确认绑定' }).click();
  await expect(employee).toContainText('已绑定');
  await expect(employee.getByRole('checkbox')).toBeFocused();
  await employee.getByRole('button', { name: '解绑', exact: true }).click();
  await page.getByRole('button', { name: '确认解绑' }).click();
  await expect(employee).toContainText('未绑定');
  await expect(employee.getByRole('checkbox')).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await expect(row.getByRole('button', { name: '成员' })).toBeFocused();
  await expectInUse(page);
});

test('初始化已经写入角色的租户不能因只剩创建人而删除', async ({ consolePage: page }) => {
  const start = Date.now();
  await page.clock.setFixedTime(start);
  const { row } = await createTenant(page);
  await row.getByRole('button', { name: '应用' }).click();
  const drawer = page.getByRole('dialog', { name: '授权测试组织 · 应用' });
  const app = drawer.getByRole('row').filter({ hasText: '管理后台' });
  await app.getByRole('button', { name: '绑定', exact: true }).click();
  await expect(app).toContainText('已绑定');
  await drawer.getByRole('button', { name: '关闭' }).last().click();
  await expect(drawer).toBeHidden();
  await page.clock.setFixedTime(start + 5000);
  await expectInUse(page);
});

test('按名称筛选后重命名移出列表，关闭抽屉后可直接用键盘继续检索', async ({ consolePage: page }) => {
  const { main, row } = await createTenant(page);
  const filter = main.getByRole('textbox', { name: '搜索租户' });
  await filter.fill('授权测试组织');
  await row.getByRole('button', { name: '编辑', exact: true }).press('Enter');
  const editor = page.getByRole('dialog', { name: '编辑租户' });
  await editor.getByLabel('租户名称').fill('重新命名的组织');
  await editor.getByRole('button', { name: '保存', exact: true }).click();
  await expect(editor).toBeHidden();
  await expect(row).toBeHidden();
  await expect(filter).toBeFocused();
  await filter.fill('重新命名');
  await expect(row).toBeVisible();
  await row.getByRole('button', { name: '删除', exact: true }).press('Enter');
  const confirm = page.getByRole('dialog', { name: /删除租户/ });
  await confirm.getByRole('button', { name: '删除租户', exact: true }).click();
  await expect(confirm).toBeHidden();
  await expect(row).toBeHidden();
  await expect(filter).toBeFocused();
});

for (const width of [390, 1366]) {
  test('直接绑定应用后焦点留在已核对的应用，不误触相反操作 ' + width, async ({ consolePage: page }) => {
    const { row } = await createTenant(page);
    await page.setViewportSize({ width, height: 844 });
    const tenant = width < 768 ? page.getByRole('article', { name: '授权测试组织', exact: true }) : row;
    await tenant.getByRole('button', { name: '应用' }).press('Enter');
    const drawer = page.getByRole('dialog', { name: '授权测试组织 · 应用' });
    const app =
      width < 768
        ? drawer.getByRole('article', { name: '管理后台', exact: true })
        : drawer.getByRole('row').filter({ hasText: '管理后台' });
    const choice = drawer.getByLabel('选择 管理后台（demo）');
    await app.getByRole('button', { name: '绑定', exact: true }).press('Enter');
    await expect(app).toContainText('已绑定');
    await expect(choice).toBeFocused();
    await page.keyboard.press('Enter');
    await expect(page.getByRole('button', { name: '确认解绑' })).toBeHidden();
    await expect(app).toContainText('已绑定');
    await page.keyboard.press('Escape');
    await expect(drawer).toBeHidden();
    await expect(tenant.getByRole('button', { name: '应用' })).toBeFocused();
  });
}

test('批量操作后焦点回到原选择项，清空选择和清除搜索都能继续键盘输入', async ({ consolePage: page }) => {
  const { row } = await createTenant(page);
  await row.getByRole('button', { name: '成员' }).click();
  const drawer = page.getByRole('dialog', { name: '授权测试组织 · 成员' });
  const person = drawer.getByRole('row').filter({ hasText: '周宁' });
  const choice = person.getByRole('checkbox');
  await choice.check();
  await drawer.getByRole('button', { name: '清空选择' }).press('Enter');
  await expect(choice).not.toBeChecked();
  await expect(choice).toBeFocused();
  await choice.press('Space');
  await drawer.getByRole('button', { name: '批量绑定（1）' }).press('Enter');
  await expect(person).toContainText('已绑定');
  await expect(choice).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await row.getByRole('button', { name: '应用' }).click();
  const apps = page.getByRole('dialog', { name: '授权测试组织 · 应用' });
  const input = apps.getByRole('textbox', { name: '编码或名称' });
  await input.fill('demo');
  await apps.getByRole('button', { name: '清除搜索' }).press('Enter');
  await expect(input).toHaveValue('');
  await expect(input).toBeFocused();
  const target = apps.getByLabel('选择 管理后台（demo）');
  await target.check();
  await apps.getByRole('button', { name: '批量绑定（1）' }).press('Enter');
  const app = apps.getByRole('row').filter({ hasText: '管理后台' });
  await expect(app).toContainText('已绑定');
  await expect(app.getByRole('button', { name: '解绑', exact: true })).toBeVisible();
  await expect(row).toContainText('管理后台');
  await expect(target).toBeFocused();
  await expect(target).not.toBeChecked();
});
