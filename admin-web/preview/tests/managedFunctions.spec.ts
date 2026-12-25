import { expect, type Page } from '@playwright/test';
import { openMenu, test } from './console';

async function routes(page: Page) {
  await openMenu(page, '/platform/managed-function-routes');
  const main = page.locator('main');
  const edit = main.getByRole('button', { name: '编辑 document-render' });
  const editor = page.getByRole('dialog', { name: /^(新建|编辑)受控函数路由/ });
  const confirmation = page.getByRole('dialog', { name: /^确认.*路由/ });
  const publish = async (action = '发布') => {
    await editor.getByRole('button').filter({ hasText: action }).click();
    await confirmation.getByRole('button', { name: action, exact: true }).click();
  };
  const code = editor.getByPlaceholder('direct-http');
  const endpoint = editor.getByPlaceholder('https://example.com/invoke');
  return { main, edit, editor, confirmation, publish, code, endpoint };
}

test('受控函数路由不允许重复目标，修正后整单发布，重新打开可删除新目标并取消修改', async ({ consolePage: page }) => {
  const { edit, editor, confirmation, publish, code, endpoint } = await routes(page);
  await edit.click();
  await editor.getByText('添加 Target').click();
  await code.last().fill('render-http');
  await endpoint.last().fill('https://render.example.invalid/fallback');
  await publish();
  await expect(page.getByText('Target 编码不能重复')).toBeVisible();
  await confirmation.getByText('取消', { exact: true }).click();
  await expect(code.first()).toHaveValue('render-http');
  await expect(endpoint.last()).toHaveValue('https://render.example.invalid/fallback');
  await code.last().fill('fallback');
  await publish();
  await expect(editor).toBeHidden();
  await edit.click();
  await expect(code).toHaveCount(2);
  await expect(code.last()).toHaveValue('fallback');
  await editor.getByRole('button', { name: '删除 Target' }).last().click();
  await expect(code).toHaveCount(1);
  await editor.getByRole('button', { name: '取消发布' }).click();
  await page.getByText('放弃修改', { exact: true }).click();
  await expect(editor).toBeHidden();
  await edit.click();
  await expect(code).toHaveCount(2);
  await expect(code.last()).toHaveValue('fallback');
});

test('全局函数路由新建先校验 endpoint，取消确认后可以改为 App 共享并按新作用域回显', async ({ consolePage: page }) => {
  const { main, editor, confirmation, code, endpoint, publish } = await routes(page);
  await main.getByRole('button', { name: '新建路由' }).click();
  await editor.getByPlaceholder('external.site-operation').fill('archive');
  await code.fill('primary');
  await endpoint.fill('https://archive.example.invalid/run?x=1');
  await editor.getByRole('button', { name: '新建', exact: true }).click();
  await expect(editor).toContainText('绝对 http/https URI');
  await endpoint.fill('https://archive.example.invalid/run');
  await editor.getByRole('button', { name: '新建', exact: true }).click();
  await confirmation.getByText('取消', { exact: true }).click();
  await expect(editor).toBeVisible();
  await expect(main.getByRole('button', { name: '编辑 archive' })).toHaveCount(0);
  await editor.getByText('App 共享', { exact: true }).click();
  await publish('新建');
  await expect(editor).toBeHidden();
  await main.getByRole('button', { name: '编辑 archive' }).click();
  await expect(editor.getByLabel('App 共享', { exact: true })).toBeChecked();
  await expect(code).toHaveValue('primary');
  await expect(endpoint).toHaveValue('https://archive.example.invalid/run');
});
