import { expect, type Page } from '@playwright/test';
import { openMenu, test } from './console';
import { interrupt } from './mockTransport';

const versions = /\/iam\/tenant-app-initialization\/templates\/\d+\/versions$/;

async function publication(page: Page) {
  await openMenu(page, '/platform/tenant-app-initialization');
  const main = page.locator('main');
  const configure = main.getByRole('button', { name: '配置版本', exact: true });
  await expect(main).toContainText('管理后台初始权限');
  const editor = page.getByRole('dialog', { name: /发布新版本/ });
  const tab = (name: string) => editor.getByRole('tab', { name, exact: true }).click();
  const description = editor.getByPlaceholder('说明本次初始化配置变更');
  const publish = editor.getByRole('button', { name: '发布版本', exact: true });
  const member = editor.getByLabel('选择角色 成员（MEMBER）');
  const auditor = editor.getByLabel('选择角色 审计员（AUDITOR）');
  return { main, configure, editor, tab, description, publish, member, auditor };
}

test('发布初始化版本时重试版本读取，空角色返回角色定义，发布失败抽屉内保留说明及勾选', async ({
  consolePage: page
}) => {
  const { main, configure, editor, tab, description, publish, member, auditor } = await publication(page);
  await interrupt(page, versions, 'send', 'GET');
  await configure.click();
  await expect(editor).toContainText('网络异常');
  await expect(publish).toHaveCount(0);
  await editor.getByRole('button', { name: '重试' }).click();
  await description.fill('角色重选验收');
  await tab('角色定义');
  await member.uncheck();
  await tab('版本概览');
  await publish.click();
  const roles = editor.getByRole('tab', { name: '角色定义', exact: true });
  await expect(roles).toHaveAttribute('aria-selected', 'true');
  await expect(editor).toContainText('至少需要配置一个角色');
  await expect(editor.getByLabel('查找角色编码 / 名称 / 用户类型 / 说明')).toBeFocused();
  await auditor.check();
  await expect(editor).not.toContainText('至少需要配置一个角色');
  await interrupt(page, versions, 'send');
  await publish.click();
  await expect(editor).toContainText('网络异常');
  await expect(auditor).toBeChecked();
  await expect(member).not.toBeChecked();
  await tab('版本概览');
  await expect(description).toHaveValue('角色重选验收');
  await editor.getByRole('button', { name: '取消发布' }).click();
  await page.getByText('继续编辑', { exact: true }).click();
  await expect(description).toHaveValue('角色重选验收');
  await publish.click();
  await expect(editor).toBeHidden();
  await expect(main.locator('tr').filter({ hasText: '角色重选验收' })).toContainText('当前版本');
  await expect(configure).toBeFocused();
  await expect(main).not.toContainText('网络异常');
});

test('从初始化版本历史切换并核对动作，取消和确认均保留上下文，关闭后主表和下次授权以当前版本为准', async ({
  consolePage: page
}) => {
  const { main, configure, editor, tab, description, publish, member, auditor } = await publication(page);
  await configure.click();
  await description.fill('授权复核二版');
  await tab('角色定义');
  await auditor.check();
  await publish.click();
  await expect(editor).toBeHidden();
  const previous = main.locator('tr').filter({ hasText: '成员默认可查看看板' });
  const latest = main.locator('tr').filter({ hasText: '授权复核二版' });
  await expect(latest).toContainText('当前版本');
  const historyButton = main.getByRole('button', { name: '版本历史' });
  await historyButton.click();
  const history = page.getByRole('dialog', { name: /应用初始化模板版本/ });
  const revision = (version: number) => history.getByRole('button', { name: '查看版本 ' + version, exact: true });
  await expect(revision(2)).toContainText('当前生效');
  await expect(revision(1)).not.toContainText('当前生效');
  await revision(1).click();
  const activate = history.getByRole('button', { name: '设为当前版本', exact: true });
  await activate.click();
  const confirm = page.getByRole('dialog', { name: '确认设为当前版本' });
  const ok = confirm.getByRole('button', { name: '确认设为当前版本' });
  await expect(ok).toBeDisabled();
  await confirm.getByLabel('操作原因').fill('恢复原成员授权');
  await confirm.getByText('取消', { exact: true }).click();
  await page.getByText('继续编辑', { exact: true }).click();
  await expect(confirm.getByLabel('操作原因')).toHaveValue('恢复原成员授权');
  await expect(latest).toContainText('当前版本');
  await ok.click();
  await expect(confirm).toBeHidden();
  await expect(activate).toBeDisabled();
  await expect(revision(1)).toContainText('当前生效');
  await expect(revision(2)).not.toContainText('当前生效');
  for (const version of [1, 2]) {
    await history.getByRole('checkbox', { name: '选择版本 ' + version + ' 参与比较' }).check();
  }
  await history.getByRole('button', { name: '比较所选版本' }).click();
  const changes = history.getByRole('region', { name: '版本差异' });
  await expect(changes).toContainText('版本 1 → 版本 2');
  await expect(changes).toContainText('授权复核二版');
  await expect(changes).toContainText('AUDITOR');
  const fields = changes.locator('tr[data-row-key] td:first-child');
  expect((await fields.allTextContents()).filter((label) => !/^(说明|角色|数据范围)/.test(label))).toEqual([]);
  await expect(revision(1)).toContainText('已发布');
  await expect(revision(2)).toContainText('已发布');
  await history.getByRole('button', { name: '关闭' }).first().click();
  await expect(history).toBeHidden();
  await expect(previous).toContainText('当前版本');
  await expect(latest).toContainText('设为当前');
  await expect(historyButton).toBeFocused();
  await configure.click();
  await expect(description).toHaveValue('成员默认可查看看板');
  await tab('角色定义');
  await expect(member).toBeChecked();
  await expect(auditor).not.toBeChecked();
});

test('初始化版本发布回执丢失按内容回查，核对失败重试只读，不能把旧版本当作本次成功', async ({ consolePage: page }) => {
  const { main, configure, editor, description, publish, tab, member, auditor } = await publication(page);
  const versionsTable = main.locator('tr[data-row-key]:visible');
  const original = main.locator('tr').filter({ hasText: '成员默认可查看看板' });
  await configure.click();
  await expect(description).toHaveValue('成员默认可查看看板');
  await interrupt(page, versions, 'send');
  await publish.click();
  await expect(editor).toContainText('网络异常');
  await expect(original).toContainText('当前版本');
  await description.fill('版本回执验收');
  await interrupt(page, versions, 'send', 'GET');
  await interrupt(page, versions, 'response');
  await publish.click();
  const check = editor.getByRole('button', { name: '核对发布结果' });
  await expect(check).toBeEnabled();
  await expect(publish).toHaveCount(0);
  await expect(description).toHaveValue('版本回执验收');
  await expect(description).toBeDisabled();
  await tab('角色定义');
  await expect(member).toBeChecked();
  await expect(member).toBeDisabled();
  await expect(auditor).toBeDisabled();
  await check.click();
  await expect(editor).toBeHidden();
  const current = main.locator('tr').filter({ hasText: '版本回执验收' });
  await expect(current).toContainText('当前版本');
  await expect(versionsTable).toHaveCount(2);
  await configure.click();
  await expect(description).toHaveValue('版本回执验收');
  await interrupt(page, versions, 'response');
  await publish.click();
  await expect(editor).toBeHidden();
  await expect(versionsTable).toHaveCount(3);
  await expect(current).toHaveCount(2);
  await expect(current.first()).toContainText('当前版本');
});
