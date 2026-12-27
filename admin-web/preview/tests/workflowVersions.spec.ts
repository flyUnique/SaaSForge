import { readFile } from 'node:fs/promises';
import { expect, type Page } from '@playwright/test';
import { test, openMenu, choose } from './console';

async function templates(page: Page) {
  await openMenu(page, '/platform/workflow-templates');
  const main = page.locator('main');
  const row = (code: string) => main.locator('tr[data-row-key]').filter({ hasText: code });
  const more = (name: string) => main.getByRole('button', { name: '更多操作：' + name }).click();
  const option = (name: string) =>
    page.locator('.ant-dropdown:visible').getByRole('menuitem').filter({ hasText: name });
  const dialog = page.getByRole('dialog').last();
  return { main, row, more, option, dialog };
}

test('模板导出、无效导入保留输入、取消后选择原文件导入新版本并核对历史', async ({ consolePage: page }) => {
  const { main, row, more, option, dialog } = await templates(page);
  await more('信息核对');
  const pending = page.waitForEvent('download');
  await option('导出').click();
  const file = await pending;
  expect(file.suggestedFilename()).toBe('quick-check-v1.workflow-template.json');
  const content = await readFile(await file.path(), 'utf8');
  expect(JSON.parse(content)).toMatchObject({
    format: 'platform.workflow-template.v2',
    flowCode: 'quick-check',
    sourceVersion: 1,
    template: { metadataScope: 'APP', flowName: '信息核对' }
  });
  const open = main.getByText('导入模板', { exact: true });
  await open.click();
  const json = dialog.getByLabel('模板 JSON');
  await json.fill('{"format":"invalid"}');
  await dialog.getByText('导入为草稿').click();
  await expect(dialog.getByText('模板 JSON 无效')).toBeVisible();
  await expect(json).toBeFocused();
  await expect(json).toHaveAttribute('aria-invalid', 'true');
  await expect(json).toHaveValue('{"format":"invalid"}');
  for (const [key, message] of [
    ['"flowCode":"duplicate",', 'JSON 字段名不能重复'],
    ['"sample":9007199254740993,', '超出可保证的数值精度']
  ]) {
    const draft = content.replace('{', '{' + key);
    await json.fill(draft);
    await expect(json).not.toHaveAttribute('aria-invalid', 'true');
    await dialog.getByText('导入为草稿').click();
    await expect(dialog).toContainText(message);
    await expect(json).toBeFocused();
    await expect(json).toHaveValue(draft);
  }
  await dialog.getByRole('button', { name: /取\s*消/ }).click();
  await expect(dialog).toBeHidden();
  await expect(row('quick-check')).toContainText('最新草稿 v1');
  await open.click();
  await expect(json).toHaveValue('');
  const select = page.waitForEvent('filechooser');
  await dialog.getByText('选择 JSON 文件').click();
  await (
    await select
  ).setFiles({ name: file.suggestedFilename(), mimeType: 'application/json', buffer: Buffer.from(content) });
  await expect(json).toHaveValue(content);
  await dialog.getByText('导入为草稿').click();
  await expect(page).toHaveURL(/quick-check\/versions\/2\/designer\?metadataScope=APP/);
  await main.getByRole('button', { name: '返回', exact: true }).click();
  await expect(row('quick-check')).toContainText('最新草稿 v2');
  await row('quick-check').getByText('版本历史', { exact: true }).click();
  await expect(dialog).toContainText('2 条记录');
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
});

test('复制已有草稿，发布后可归档，归档取消、确认和状态筛选相互一致', async ({ consolePage: page }) => {
  const { main, row, more, option, dialog } = await templates(page);
  const target = row('quick-check');
  await more('信息核对');
  await option('复制草稿').click();
  await dialog.getByText('确定复制').click();
  await expect(page).toHaveURL(/quick-check\/versions\/2\/designer\?metadataScope=APP/);
  await main.getByRole('button', { name: '返回', exact: true }).click();
  await expect(target).toContainText('最新草稿 v2');
  await more('信息核对');
  await expect(option('归档')).toBeDisabled();
  await option('发布').click();
  await dialog.getByText('确定发布').click();
  await expect(target).toContainText('已发布 v2');
  await more('信息核对');
  await expect(option('发布')).toBeDisabled();
  await option('归档').click();
  await dialog.getByRole('button', { name: /取\s*消/ }).click();
  await expect(dialog).toBeHidden();
  await expect(target).toContainText('最新发布 v2');
  await more('信息核对');
  await option('归档').click();
  await dialog.getByText('确定归档').click();
  await expect(target).toContainText('最新归档 v2');
  await expect(target).toContainText('尚未发布');
  await choose(page, main.getByRole('combobox', { name: '模板状态', exact: true }), '已归档');
  await main.getByRole('button', { name: /查\s*询/ }).click();
  await expect(main.locator('tr[data-row-key]')).toHaveCount(1);
  await expect(target).toBeVisible();
  await main.getByRole('button', { name: /重\s*置/ }).click();
  await expect(row('request-review')).toBeVisible();
});

test('发布版本仍有活动实例时，归档失败保留原发布状态，切换范围后只显示对应模板', async ({ consolePage: page }) => {
  const { main, row, more, option, dialog } = await templates(page);
  await more('申请审批');
  await option('归档').click();
  await dialog.getByText('确定归档').click();
  await expect(dialog).toContainText('该版本仍有运行中的工作流，暂时无法归档');
  await dialog.getByRole('button', { name: /取\s*消/ }).click();
  await expect(dialog).toBeHidden();
  await expect(row('request-review')).toContainText('已发布 v1');
  await choose(page, main.getByRole('combobox', { name: '模板范围', exact: true }), '当前租户');
  await main.getByRole('button', { name: /查\s*询/ }).click();
  await expect(row('team-request')).toBeVisible();
  await expect(row('request-review')).toHaveCount(0);
});

test('复制已发布的申请审批后，通过与拒绝分别有终点，草稿能够通过校验', async ({ consolePage: page }) => {
  const { main, more, option, dialog } = await templates(page);
  await more('申请审批');
  await option('复制草稿').click();
  await dialog.getByText('确定复制').click();
  await expect(page).toHaveURL(/request-review\/versions\/2\/designer\?metadataScope=APP/);
  const canvas = page.frameLocator('iframe[title="Coze Studio 工作流画布"]');
  await canvas.getByText('知道了', { exact: true }).click();
  await expect(canvas.getByText('审批通过', { exact: true })).toBeVisible();
  await expect(canvas.getByText('审批拒绝', { exact: true })).toBeVisible();
  await main.getByText('检查问题', { exact: true }).click();
  await expect(page.getByText('后端校验通过')).toBeVisible();
});

test('工作流导入删除所选文件清空对应内容，手改后解除文件关联，重开时无残留', async ({ consolePage: page }) => {
  const { main, dialog, row } = await templates(page);
  const open = main.getByText('导入模板', { exact: true });
  const source = dialog.getByLabel('模板 JSON', { exact: true });
  const upload = async (name: string, value: string) => {
    const chooser = page.waitForEvent('filechooser');
    await dialog.getByText('选择 JSON 文件').click();
    await (await chooser).setFiles({ name, mimeType: 'application/json', buffer: Buffer.from(value) });
    await expect(source).toHaveValue(value);
    await expect(dialog).toContainText(name);
  };
  await open.click();
  await upload('test-flow.json', '{"flowCode":"incomplete"}');
  await dialog.getByTitle('删除文件').click();
  await expect(source).toHaveValue('');
  await expect(dialog).not.toContainText('test-flow.json');
  await expect(source).toBeFocused();
  await upload('test-flow.json', '{"flowCode":"incomplete"}');
  await upload('next-flow.json', '{"flowCode":"next"}');
  await expect(dialog).not.toContainText('test-flow.json');
  await source.fill('{"flowCode":"manual"}');
  await expect(dialog).not.toContainText('next-flow.json');
  await source.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(main.getByRole('button', { name: '导入模板' })).toBeFocused();
  await open.click();
  await expect(source).toHaveValue('');
  await expect(dialog.getByTitle('删除文件')).toHaveCount(0);
  await dialog.getByRole('button', { name: /取\s*消/ }).click();
  await expect(row('quick-check')).toContainText('最新草稿 v1');
});

test('窄屏筛选费用草稿后，更多操作可键盘打开，取消复制与发布回到原卡片', async ({ consolePage: page }) => {
  const { main, more, option, dialog } = await templates(page);
  await page.setViewportSize({ width: 657, height: 989 });
  await main.getByRole('button', { name: /筛选条件 · 应用共享/ }).click();
  await choose(page, main.getByRole('combobox', { name: '模板状态' }), '草稿');
  const keyword = main.getByRole('textbox', { name: '模板编码 / 名称' });
  await keyword.fill('费用');
  await keyword.press('Enter');
  await expect(main.getByRole('article')).toHaveCount(1);
  const trigger = main.getByRole('button', { name: '更多操作：费用核对' });
  await more('费用核对');
  await option('复制草稿').click();
  await dialog.getByRole('button', { name: '取消' }).click();
  await expect(dialog).toBeHidden();
  await expect(trigger).toBeFocused();
  await trigger.press('ArrowDown');
  await expect(option('复制草稿')).toBeFocused();
  await expect(option('归档')).toBeDisabled();
  await option('复制草稿').press('Enter');
  const cancel = dialog.getByRole('button', { name: '取消' });
  await expect(cancel).toBeFocused();
  await cancel.press('Escape');
  await expect(trigger).toBeFocused();
  await trigger.press('Enter');
  await expect(option('复制草稿')).toBeFocused();
  await option('复制草稿').press('ArrowDown');
  await expect(option('导出')).toBeFocused();
  await option('导出').press('ArrowDown');
  await expect(option('发布')).toBeFocused();
  await option('发布').press('Enter');
  await expect(dialog).toContainText('确认发布 费用核对 v1');
  await cancel.press('Enter');
  await expect(trigger).toBeFocused();
  await expect(main).toContainText('最新草稿 v1');
  await expect(main).toContainText('关键词 费用');
  await main.getByRole('button', { name: '清空条件' }).click();
  await expect(main.getByRole('article')).toHaveCount(3);
});
