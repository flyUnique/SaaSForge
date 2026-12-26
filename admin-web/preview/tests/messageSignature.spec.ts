import { expect, type Page } from '@playwright/test';
import { test, openMenu } from './console';

const image = {
  name: 'logo.png',
  mimeType: 'image/png',
  buffer: Buffer.from(
    'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/lOMAAAAASUVORK5CYII=',
    'base64'
  )
};

async function settings(page: Page) {
  await openMenu(page, '/platform/messages');
  const main = page.locator('main');
  await main.getByRole('tab', { name: '邮件设置' }).click();
  const html = main.getByLabel('HTML 签名模板');
  const text = main.getByLabel('文本签名模板');
  await expect(text).toHaveValue('消息中心');
  const click = (name: string) => main.getByRole('button', { name, exact: true }).click();
  const save = () => click('保存邮件设置');
  const reload = () => click('重新加载');
  const add = () => main.getByText('新增签名图片', { exact: true }).click();
  const code = (n: number) => main.getByLabel('签名图片 ' + n + ' 文件编码');
  const cid = (n: number) => main.getByLabel('签名图片 ' + n + ' CID');
  const upload = async (n: number) => {
    await main
      .getByLabel('上传签名图片文件选择')
      .nth(n - 1)
      .setInputFiles(image);
    await expect(code(n)).toHaveValue(/^demo-/);
  };
  return { main, html, text, click, save, reload, add, code, cid, upload };
}

test('邮件签名上传后选用已绑定文件，自动区分同名图片，插入引用再删除首行和回读', async ({ consolePage: page }) => {
  const { main, html, text, click, save, reload, add, code, cid, upload } = await settings(page);
  await click('插入 senderName 到文本签名');
  await expect(text).toHaveValue('消息中心{{senderName}}');
  await click('插入 senderAddress 到HTML 签名');
  await add();
  await add();
  await upload(1);
  const first = await code(1).inputValue();
  await expect(cid(1)).toHaveValue('logo');
  const choose = main.getByRole('button', { name: /选择已有图片/ }).last();
  const list = page.getByRole('dialog', { name: '选择已有图片' });
  await choose.click();
  await expect(list.getByText('logo.png', { exact: true })).toBeVisible();
  await expect(list.locator(':focus')).toHaveCount(1, { timeout: 2700 });
  await page.keyboard.press('Escape');
  await expect(list).toBeHidden();
  await expect(choose).toBeFocused();
  await expect(code(2)).toHaveValue('');
  await choose.click();
  await list.getByRole('button', { name: '选择 logo.png' }).click();
  await expect(list).toBeHidden();
  await expect(code(2)).toHaveValue(first);
  await expect(cid(2)).toHaveValue('logo-2');
  await click('插入签名图片 2 到 HTML 签名');
  await expect(html).toHaveValue(/{{senderAddress}}\s*<img src="cid:logo-2"/);
  await click('删除签名图片 1');
  await expect(code(1)).toHaveValue(first);
  await expect(cid(1)).toHaveValue('logo-2');
  await save();
  await expect(page.getByText('邮件设置已保存')).toBeVisible();
  await text.fill('临时修改');
  await reload();
  await expect(text).toHaveValue('消息中心{{senderName}}');
  await expect(html).toHaveValue(/cid:logo-2/);
  await expect(code(1)).toHaveValue(first);
  await html.clear();
  await click('删除签名图片 1');
  await save();
  await main.getByRole('tab', { name: '事件规则' }).click();
  await main.getByRole('tab', { name: '邮件设置' }).click();
  await expect(main.getByText('暂无签名图片')).toBeVisible();
  await expect(html).toHaveValue('');
});

test('签名空文件、隐藏的错误 CID 和重复引用都能定位，修改后允许重新保存', async ({ consolePage: page }) => {
  const { main, add, save, code, cid, upload } = await settings(page);
  await add();
  await save();
  await expect(code(1)).toBeFocused();
  await expect(main.getByText('请选择签名图片或输入文件编码')).toBeVisible();
  await upload(1);
  await expect(cid(1)).toBeVisible();
  await expect(cid(1)).toHaveValue('logo');
  await expect(cid(1)).not.toHaveAttribute('aria-invalid', 'true', { timeout: 1500 });
  await cid(1).fill('bad id');
  await main.getByText('高级 CID').first().click();
  await save();
  await expect(cid(1)).toBeFocused();
  await expect(main.getByText(/CID 只能包含/)).toBeVisible();
  await cid(1).fill('logo');
  await add();
  await upload(2);
  await main.getByText('高级 CID').last().click();
  await cid(2).fill('logo');
  await main.getByText('高级 CID').last().click();
  await save();
  await expect(cid(2)).toBeFocused();
  await expect(main.getByText('签名图片 CID 不能重复')).toBeVisible();
  await cid(2).fill('logo-new');
  await save();
  await expect(page.getByText('邮件设置已保存')).toBeVisible();
});

test('邮件签名只接受三个通道变量，错误留在对应字段，重新加载恢复已保存内容', async ({ consolePage: page }) => {
  const { text, html, click, reload, save } = await settings(page);
  await text.fill('{{phone}}');
  await html.fill('<p>{{group}}</p>');
  await save();
  await expect(text).toBeFocused();
  await expect(text).toHaveAttribute('aria-invalid', 'true');
  await expect(html).toHaveAttribute('aria-invalid', 'true');
  await expect(page.getByText('邮件设置已保存')).toHaveCount(0);
  await text.clear();
  await click('插入 providerCode 到文本签名');
  await save();
  await expect(html).toBeFocused();
  await reload();
  await expect(text).toHaveValue('消息中心');
  await expect(html).toHaveValue('');
  await expect(html).not.toHaveAttribute('aria-invalid', 'true');
});

test('空的签名图片不能插入，按编码查询失败可纠正，五张上限删除后可继续添加', async ({ consolePage: page }) => {
  const { main, html, add, code, cid, upload, click, reload } = await settings(page);
  await add();
  await click('插入签名图片 1 到 HTML 签名');
  await expect(html).toHaveValue('');
  await expect(code(1)).toBeFocused();
  await upload(1);
  const imageCode = await code(1).inputValue();
  await expect(cid(1)).toHaveValue('logo');
  await code(1).fill('missing-code');
  await code(1).press('Enter');
  await expect(main.getByText('文件编码不存在或无权访问')).toBeVisible();
  await expect(page.getByText('邮件设置已保存')).toHaveCount(0);
  await expect(main.getByText('logo.png', { exact: true })).toHaveCount(0);
  await code(1).fill(imageCode);
  await main.getByText('查询文件', { exact: true }).click();
  await expect(main.getByText('logo.png', { exact: true })).toBeVisible();
  await expect(main.getByText('文件编码不存在或无权访问')).toHaveCount(0);
  for (let n = 2; n <= 5; n++) await add();
  const addButton = main.getByRole('button', { name: /新增签名图片/ });
  await expect(addButton).toBeDisabled();
  await click('删除签名图片 3');
  await expect(addButton).toBeEnabled();
  await add();
  await expect(addButton).toBeDisabled();
  await reload();
  await expect(main.getByText('暂无签名图片')).toBeVisible();
});
