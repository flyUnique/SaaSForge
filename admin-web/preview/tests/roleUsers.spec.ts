import { expect, type Page } from '@playwright/test';
import { openMenu, test } from './console';

async function openUsers(page: Page, role: string) {
  await openMenu(page, '/rbac');
  const main = page.locator('main');
  await main.getByRole('tab', { name: '角色管理' }).click();
  await main.locator('tr[data-row-key]:visible').filter({ hasText: role }).getByText('配置权限').click();
  await main.getByRole('tab', { name: '用户', exact: true }).click();
  await expect(main.getByText('当前角色用户')).toBeVisible();
  return main;
}

test('筛选后移除末页最后一人自动回到上一页，仍保留查询和键盘焦点', async ({ homePage: page }) => {
  const main = await openUsers(page, 'MEMBER');
  const search = main.getByLabel('搜索用户名或姓名');
  await search.fill('employee');
  await search.press('Enter');
  const rows = main.locator('tr[data-row-key]:visible');
  await expect(main).toContainText('共 26 名用户');
  await main.locator('.ant-pagination-next:visible').press('Enter');
  await expect(rows).toHaveCount(6);
  const actions = main.getByRole('button', { name: /^移除 / });
  const popup = page.locator('.ant-popover:visible');
  await actions.last().press('Enter');
  await popup.getByRole('button', { name: /取\s*消/ }).click();
  await expect(actions.last()).toBeFocused();
  await expect(rows).toHaveCount(6);
  for (let left = 5; left >= 0; left--) {
    await actions.last().press('Enter');
    await popup.getByRole('button', { name: /确\s*定/ }).click();
    await expect(popup).toBeHidden();
    await expect(rows).toHaveCount(left || 20);
    await expect(main).toContainText('共 ' + (20 + left) + ' 名用户');
  }
  await expect(main.locator('.ant-pagination-item-active:visible')).toHaveText('1');
  await expect(search).toHaveValue('employee');
  await expect(main.getByRole('button', { name: '刷新', exact: true })).toBeFocused();
  await main.getByRole('button', { name: '刷新', exact: true }).click();
  await expect(rows).toHaveCount(20);
});

test('添加角色用户跨页和搜索保留选择，取消选择、放弃草稿与提交后再查', async ({ homePage: page }) => {
  const main = await openUsers(page, 'AUDITOR');
  const add = main.getByRole('button', { name: '添加用户', exact: true });
  await add.press('Enter');
  const modal = page.getByRole('dialog', { name: '添加角色用户' });
  const submit = modal.getByRole('button', { name: '确认授权' });
  await expect(submit).toBeDisabled();
  const candidates = modal.getByRole('checkbox');
  await expect(candidates).toHaveCount(20);
  const she = modal.getByRole('checkbox', { name: /王珊 · employee2 · 研发部/ });
  await she.check();
  await modal.locator('.ant-pagination-next').click();
  await expect(candidates).toHaveCount(7);
  const another = modal.getByRole('checkbox', { name: /员工 10 · employee9 ·/ });
  await another.check();
  const selection = modal.getByRole('list', { name: '待授权用户' });
  await expect(selection.getByRole('listitem')).toHaveCount(2);
  const field = modal.getByLabel('搜索可添加用户');
  await field.fill('不存在候选人');
  await field.press('Enter');
  await expect(modal).toContainText('没有匹配的用户');
  await selection.getByRole('button', { name: /取消选择 员工 10 · employee9/ }).click();
  await expect(selection.getByRole('listitem')).toHaveCount(1);
  await modal.getByRole('button', { name: '取消', exact: true }).click();
  await page.getByRole('button', { name: '继续编辑' }).click();
  await expect(field).toHaveValue('不存在候选人');
  await expect(selection).toContainText('王珊');
  await modal.getByRole('button', { name: '取消', exact: true }).click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(modal).toBeHidden();
  await expect(add).toBeFocused();
  await add.press('Enter');
  await expect(field).toHaveValue('');
  await expect(submit).toBeDisabled();
  await expect(she).not.toBeChecked();
  await she.check();
  await field.fill('employee9');
  await field.press('Enter');
  await another.check();
  await submit.click();
  await expect(modal).toBeHidden();
  await expect(main.getByRole('button', { name: '移除 王珊' })).toBeVisible();
  await expect(main.getByRole('button', { name: '移除 员工 10' })).toBeVisible();
  await add.click();
  await field.fill('employee9');
  await field.press('Enter');
  await expect(modal).toContainText('没有匹配的用户');
  await modal.getByRole('button', { name: '取消', exact: true }).click();
  await expect(modal).toBeHidden();
});
