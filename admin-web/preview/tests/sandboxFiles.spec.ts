import { expect, type Page } from '@playwright/test';
import { choose, openMenu, test } from './console';

async function files(page: Page) {
  await openMenu(page, '/platform/sandboxes');
  await page.locator('main tr[data-row-key]').first().getByText('查看').click();
  const drawer = page.getByRole('dialog', { name: '沙箱详情' });
  await drawer.getByRole('tab', { name: '交互' }).click();
  await drawer.getByRole('tab', { name: '文件', exact: true }).click();
  const panel = drawer.getByRole('tabpanel', { name: '文件', exact: true });
  const action = (name: string) => choose(page, panel.locator('#action'), name);
  const path = panel.locator('#path');
  const dest = panel.locator('#targetPath');
  const offset = panel.locator('#offset');
  const recursive = panel.getByRole('switch', { name: '递归目录' });
  const editor = panel.getByLabel('文件编辑内容');
  const result = panel.getByLabel('文件结果');
  const submit = panel.getByRole('button', { name: '执行文件操作' });
  const dialog = page.getByRole('dialog', { name: '确认修改沙箱文件？' });
  const run = async (name: string, from: string) => {
    await action(name);
    await path.fill(from);
    await submit.click();
  };
  const confirm = () => dialog.getByRole('button', { name: /确\s*定/ }).click();
  const completed = () => expect(panel).toContainText('操作已完成');
  const list = async (from: string) => {
    await run('列出目录', from);
    await expect(result).toContainText('"itemKind": "FILE_ENTRY"');
    return JSON.parse(await result.innerText()).items;
  };
  return {
    drawer,
    panel,
    action,
    path,
    dest,
    offset,
    recursive,
    editor,
    result,
    submit,
    dialog,
    run,
    confirm,
    completed,
    list
  };
}

test('文件路径、移动目标和读取偏移就地校验，修改操作与取消确认不清空待写内容', async ({ consolePage: page }) => {
  const { panel, path, dest, offset, editor, submit, dialog, run, action, completed } = await files(page);
  await editor.fill('仅为草稿');
  await run('移动文件', 'README.txt');
  await expect(dialog).toHaveCount(0);
  await expect(dest).toBeFocused();
  await expect(panel).toContainText('请输入目标路径');
  await dest.fill('../old');
  await submit.click();
  await expect(panel).toContainText('请输入规范的工作区相对路径');
  await dest.fill('archive/new.txt');
  await submit.click();
  await expect(dialog).toContainText('archive/new.txt');
  await dialog.getByRole('button', { name: /取\s*消/ }).click();
  await expect(dialog).toHaveCount(0);
  await expect(submit).toBeFocused();
  await expect(editor).toHaveValue('仅为草稿');
  await action('读取文件');
  for (const value of ['/tmp/notes', 'D:/tmp', 'a//b', './README.txt', 'a/../b', 'a/']) {
    await path.fill(value);
    await submit.click();
    await expect(path).toHaveAttribute('aria-invalid', 'true');
    await expect(panel).toContainText('请输入规范的工作区相对路径');
  }
  await path.fill('README.txt');
  await offset.fill('9223372036854775808');
  await submit.click();
  await expect(offset).toBeFocused();
  await expect(panel).toContainText('请输入有效的读取字节偏移');
  await action('文件信息');
  await submit.click();
  await completed();
  await expect(editor).toHaveValue('仅为草稿');
  await expect(panel).not.toContainText('请输入有效的读取字节偏移');
});

test('创建多层目录后移动、冲突和递归删除逐步回查，失败与取消不改变原目录', async ({ consolePage: page }) => {
  const { panel, action, path, recursive, dest, submit, dialog, confirm, completed, list } = await files(page);
  const root = await list('.');
  expect(root).toEqual([
    { path: 'README.txt', directory: false, sizeBytes: String(new TextEncoder().encode('沙箱演示工作区\n').length) }
  ]);
  await action('创建目录');
  await path.fill('docs/child');
  await submit.click();
  await expect(panel).toContainText('sandbox file does not exist');
  await recursive.click();
  await submit.click();
  await completed();
  expect(await list('docs')).toEqual([{ path: 'docs/child', directory: true, sizeBytes: '0' }]);
  await action('移动文件');
  await path.fill('README.txt');
  await dest.fill('docs/child');
  await submit.click();
  await confirm();
  await expect(panel).toContainText('sandbox target already exists');
  expect(await list('.')).toHaveLength(2);
  await action('移动文件');
  await path.fill('README.txt');
  await dest.fill('docs/child/intro.txt');
  await submit.click();
  await confirm();
  await completed();
  expect(await list('docs/child')).toEqual([{ ...root[0], path: 'docs/child/intro.txt' }]);
  await action('移动文件');
  await path.fill('docs');
  await dest.fill('next');
  await submit.click();
  await confirm();
  await completed();
  expect(await list('next/child')).toEqual([{ ...root[0], path: 'next/child/intro.txt' }]);
  await action('删除文件');
  await path.fill('next');
  if (await recursive.isChecked()) await recursive.click();
  await submit.click();
  await confirm();
  await expect(panel).toContainText('sandbox file operation failed');
  await recursive.click();
  await submit.click();
  await expect(dialog).toContainText('递归删除');
  await dialog.press('Escape');
  await expect(dialog).toHaveCount(0);
  expect(await list('next/child')).toHaveLength(1);
  await action('删除文件');
  await path.fill('next');
  if (!(await recursive.isChecked())) await recursive.click();
  await submit.click();
  await confirm();
  await completed();
  expect(await list('.')).toEqual([]);
});

test('完整文件与偏移读取严格区分，过长的覆盖内容在编辑框提示且可改正', async ({ consolePage: page }) => {
  const { panel, offset, path, action, result, editor, submit, confirm, dialog, run } = await files(page);
  await action('写入文件');
  await path.fill('笔记\\测试.txt');
  await editor.fill('汉'.repeat(21846));
  await submit.click();
  await expect(panel).toContainText('单次编辑最多 64 KiB');
  await expect(editor).toBeFocused();
  await expect(dialog).toHaveCount(0);
  await editor.fill('甲乙丙');
  await submit.click();
  await confirm();
  await expect(result).toContainText('笔记');
  await run('文件信息', '笔记/测试.txt');
  await expect(result).toContainText('"sizeBytes": "9"');
  await expect(result).toContainText('sha256:');
  await action('读取文件');
  await offset.fill('3');
  await submit.click();
  await expect(result).toHaveText('乙丙');
  await expect(editor).toHaveValue('');
  await expect(panel).toContainText('仅为文件分块预览');
  await offset.fill('0');
  await submit.click();
  await expect(editor).toHaveValue('甲乙丙');
  await expect(panel).not.toContainText('仅为文件分块预览');
  await path.fill('missing.txt');
  await submit.click();
  await expect(panel).toContainText('sandbox file does not exist');
  await expect(result).toHaveCount(0);
  await expect(editor).toHaveValue('甲乙丙');
  await expect(panel.getByRole('button', { name: /^查看操作/ })).toBeVisible();
});
