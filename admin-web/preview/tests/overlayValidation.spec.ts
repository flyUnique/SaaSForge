import { expect } from '@playwright/test';
import { openMenu, test } from './console';

for (const [path, open, dialog, submit, field, error] of [
  ['/platform/scheduled-tasks', '新增计划', '新增运行计划', '保存计划', '计划编码', '请输入计划编码'],
  ['/platform/metadata-releases', '登记目标环境', '登记目标环境', '验证并登记', '目标代码', '请输入目标代码'],
  ['/platform/agents', '创建 Agent', '创建 Agent', '下一步', '编码', '请输入编码'],
  ['/platform/file-parsing/requests', '新建解析', '新建解析', '上传并提交解析', '业务类型', '请输入业务类型']
]) {
  test(`${open}校验后转为横屏，当前字段与错误都留在正文中`, async ({ consolePage: page }) => {
    if (path !== '/platform/scheduled-tasks') await openMenu(page, path);
    await page.setViewportSize({ width: 320, height: 568 });
    const trigger = page.locator('main').getByRole('button', { name: open, exact: true });
    await trigger.click();
    const editor = page.getByRole('dialog', { name: dialog, exact: true });
    await editor.getByRole('button', { name: submit, exact: true }).click();
    const input = editor.getByLabel(field, { exact: true });
    await expect(input).toBeFocused();
    await expect(input).toHaveAccessibleDescription(error);
    for (const [width, height] of [[568, 320], [320, 568]]) {
      await page.setViewportSize({ width, height });
      await expect(input).toBeFocused();
      await expect(input).toBeInViewport({ ratio: 0.99 });
      await expect(editor.getByText(error, { exact: true })).toBeInViewport({ ratio: 0.99 });
    }
    await input.press('Escape');
    await expect(editor).toBeHidden();
    await expect(trigger).toBeFocused();
  });
}

test('导入模板旋转后保留重复字段和错误，移开焦点后不再跟随原输入框', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/workflow-templates');
  await page.setViewportSize({ width: 657, height: 989 });
  const open = page.getByRole('button', { name: '导入模板', exact: true });
  await open.click();
  const dialog = page.getByRole('dialog', { name: '导入工作流模板' });
  const input = dialog.getByLabel('模板 JSON', { exact: true });
  const value = '{"a":1,"a":2}';
  await input.fill(value);
  await dialog.getByRole('button', { name: '导入为草稿' }).click();
  await expect(input).toHaveAccessibleDescription(/JSON 字段名不能重复/);
  await page.setViewportSize({ width: 568, height: 320 });
  await expect(input).toBeFocused();
  await expect(input).toHaveValue(value);
  await expect(input).toBeInViewport({ ratio: 0.99 });
  await expect(dialog.getByRole('alert').filter({ hasText: 'JSON 字段名不能重复' })).toBeInViewport({ ratio: 0.99 });
  await input.press('Shift+Tab');
  const choose = dialog.getByRole('button', { name: '选择 JSON 文件' });
  await expect(choose).toBeFocused();
  await page.setViewportSize({ width: 667, height: 375 });
  await expect(choose).toBeFocused();
  await expect(choose).toBeInViewport({ ratio: 0.99 });
  await choose.press('Escape');
  await expect(open).toBeFocused();
});

test('创建 Agent 时用 Tab 和 Shift+Tab 在两项错误之间切换，提示不被抽屉底栏挡住', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/agents');
  await page.setViewportSize({ width: 320, height: 568 });
  const open = page.getByRole('button', { name: '创建 Agent', exact: true });
  await open.click();
  const editor = page.getByRole('dialog', { name: '创建 Agent' });
  await editor.getByRole('button', { name: '下一步' }).click();
  const code = editor.getByLabel('编码', { exact: true });
  const name = editor.getByLabel('名称', { exact: true });
  await expect(code).toBeFocused();
  await page.setViewportSize({ width: 568, height: 320 });
  await expect(editor.getByText('请输入编码', { exact: true })).toBeInViewport({ ratio: 0.99 });
  await code.press('Tab');
  await expect(name).toBeFocused();
  await expect(name).toHaveAccessibleDescription('请输入名称');
  await expect(editor.getByText('请输入名称', { exact: true })).toBeInViewport({ ratio: 0.99 });
  await name.press('Shift+Tab');
  await expect(code).toBeFocused();
  await expect(editor.getByText('请输入编码', { exact: true })).toBeInViewport({ ratio: 0.99 });
  await editor.getByRole('button', { name: '取消' }).click();
  await expect(open).toBeFocused();
});

test('登记目标环境弹窗展开时按回车校验并旋转，动画结束后提示和输入框都可见', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/metadata-releases');
  await page.setViewportSize({ width: 320, height: 568 });
  const open = page.getByRole('main').getByRole('button', { name: '登记目标环境' });
  const dialog = page.getByRole('dialog', { name: '登记目标环境' });
  const code = dialog.getByLabel('目标代码', { exact: true });
  await open.press('Enter');
  await code.press('Enter');
  await expect(code).toHaveAccessibleDescription('请输入目标代码');
  await page.setViewportSize({ width: 568, height: 320 });
  await dialog.evaluate(async panel => {
    await new Promise<void>(resolve => requestAnimationFrame(() => resolve()));
    await Promise.allSettled(panel.getAnimations({ subtree: true })
      .filter(animation => Number.isFinite(animation.effect?.getComputedTiming().endTime))
      .map(animation => animation.finished));
  });
  await expect(code).toBeFocused();
  await expect(code).toBeInViewport({ ratio: 0.99 });
  await expect(dialog.getByText('请输入目标代码', { exact: true })).toBeInViewport({ ratio: 0.99 });
  await code.press('Escape');
  await expect(open).toBeFocused();
});
