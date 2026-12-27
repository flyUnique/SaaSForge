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
