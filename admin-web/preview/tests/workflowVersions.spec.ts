import { readFile } from 'node:fs/promises';
import { expect, type Page } from '@playwright/test';
import { test, openMenu, choose, expectLocalFormLabels, switchTenant, removeFileOnPhone } from './console';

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

test('历史抽屉发布指定工作流，取消后确认归档，关闭后列表和状态筛选跟随', async ({ consolePage: page }) => {
  const { main, row } = await templates(page);
  const target = row('quick-check');
  const trigger = target.getByRole('button', { name: '版本历史' });
  await trigger.click();
  const history = page.getByRole('dialog', { name: /工作流模板版本/ });
  const revision = history.getByRole('button', { name: '查看版本 1' });
  const publish = history.getByRole('button', { name: '发布', exact: true });
  const archive = history.getByRole('button', { name: '归档', exact: true });
  await expect(revision).toContainText('草稿');
  await expect(archive).toBeDisabled();
  await expect(history).toContainText('仅已发布版本可归档');
  const payload = history.locator('.metadata-version-field').filter({ hasText: '发布执行内容' }).locator('dd');
  await expect(payload).toHaveText('{}');
  await expect(history).toContainText('操作人：未记录');
  await publish.click();
  const confirm = page.getByRole('dialog', { name: '确认发布' });
  await confirm.getByLabel('操作原因').fill('上线信息核对');
  await confirm.getByRole('button', { name: '确认发布' }).click();
  await expect(confirm).toBeHidden();
  await expect(revision).toContainText('已发布');
  await expect(revision).toContainText('当前生效');
  await expect(revision).toBeFocused();
  await expect(publish).toBeDisabled();
  await expect(target).toContainText('已发布 v1');
  await expect(payload).toContainText('"startNodeKey": "start"');
  await expect(payload).toContainText('"targetNodeKey": "end"');
  await expect(payload).not.toContainText('designerPayload');
  await expect(history).toContainText('操作人：1001');
  const frozen = await payload.innerText();
  await archive.click();
  const retirement = page.getByRole('dialog', { name: '确认归档' });
  const submit = retirement.getByRole('button', { name: '确认归档' });
  await expect(submit).toBeDisabled();
  await retirement.getByRole('button', { name: '取消' }).click();
  await expect(retirement).toBeHidden();
  await expect(archive).toBeFocused();
  await expect(revision).toContainText('当前生效');
  await archive.click();
  await retirement.getByLabel('操作原因').fill('结束信息核对');
  await submit.click();
  await expect(retirement).toBeHidden();
  await expect(revision).toContainText('已归档');
  await expect(payload).toHaveText(frozen);
  await expect(history).toContainText('操作人：未记录');
  await expect(revision).not.toContainText('当前生效');
  await expect(archive).toBeDisabled();
  await expect(publish).toBeDisabled();
  await page.keyboard.press('Escape');
  await expect(trigger).toBeFocused();
  await expect(target).toContainText('最新归档 v1');
  await expect(target).toContainText('尚未发布');
  await choose(page, main.getByRole('combobox', { name: '模板状态', exact: true }), '已归档');
  await main.getByRole('button', { name: /查\s*询/ }).click();
  await expect(main.locator('tr[data-row-key]')).toHaveCount(1);
  await expect(target).toBeVisible();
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
  const trigger = row('request-review').getByRole('button', { name: '版本历史' });
  await trigger.click();
  const history = page.getByRole('dialog', { name: /工作流模板版本/ });
  await history.getByRole('button', { name: '归档', exact: true }).click();
  const confirmation = page.getByRole('dialog', { name: '确认归档' });
  const reason = confirmation.getByLabel('操作原因');
  await reason.fill('复核运行中实例');
  await confirmation.getByRole('button', { name: '确认归档' }).click();
  await expect(confirmation).toContainText('该版本仍有运行中的工作流，暂时无法归档');
  await expect(reason).toHaveValue('复核运行中实例');
  await expect(reason).toBeFocused();
  await reason.clear();
  await confirmation.getByRole('button', { name: '取消' }).click();
  await expect(confirmation).toBeHidden();
  await expect(history.getByRole('button', { name: '查看版本 1' })).toContainText('当前生效');
  await page.keyboard.press('Escape');
  await expect(trigger).toBeFocused();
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
  await removeFileOnPhone(dialog, source);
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

test('共享模板跨租户修改、发布和启动，其他租户不能从列表或历史归档有运行的新版', async ({ consolePage: page }) => {
  const { main, row, more, option, dialog } = await templates(page);
  const app = row('request-review');
  await more('申请审批');
  await option('复制草稿').click();
  await dialog.getByText('确定复制').click();
  await expect(page).toHaveURL(/request-review\/versions\/2\/designer/);
  const canvas = page.frameLocator('iframe[title="Coze Studio 工作流画布"]');
  await canvas.getByText('知道了', { exact: true }).click();
  await main.getByRole('textbox', { name: '流程名称' }).fill('共享审批复核');
  await main.getByText('保存草稿', { exact: true }).click();
  await expect(main).toContainText('已保存');
  await main.getByRole('button', { name: '返回', exact: true }).click();
  await expect(app).toContainText('共享审批复核');
  await expect(app).toContainText('最新草稿 v2');
  await switchTenant(page, '研发租户');
  await expect(app).toContainText('共享审批复核');
  await expect(app).toContainText('最新草稿 v2');
  await more('共享审批复核');
  await option('发布').click();
  await dialog.getByText('确定发布').click();
  await expect(app).toContainText('已发布 v2');
  await switchTenant(page, '演示租户');
  await expect(app).toContainText('已发布 v2');
  await app.getByRole('button', { name: '启动工作流' }).click();
  const start = page.getByRole('dialog', { name: '启动工作流' });
  await start.getByRole('button', { name: '检查版本' }).click();
  await expect(start).toContainText('共享审批复核');
  await start.getByLabel('title').fill('仅演示租户可见的申请');
  await start.getByRole('button', { name: '确认启动' }).click();
  await page.getByRole('button', { name: '确定启动' }).click();
  await expect(start).toContainText('运行 ID 27');
  await start.getByRole('button', { name: '关闭' }).last().click();
  await switchTenant(page, '研发租户');
  await more('共享审批复核');
  await option('归档').click();
  await dialog.getByText('确定归档').click();
  await expect(dialog).toContainText('该版本仍有运行中的工作流，暂时无法归档');
  await dialog.getByRole('button', { name: /取\s*消/ }).click();
  await app.getByRole('button', { name: '版本历史' }).click();
  const history = page.getByRole('dialog', { name: /工作流模板版本/ });
  await expect(history.getByRole('button', { name: '查看版本 2' })).toContainText('当前生效');
  await history.getByRole('button', { name: '归档', exact: true }).click();
  const confirmation = page.getByRole('dialog', { name: '确认归档' });
  await confirmation.getByLabel('操作原因').fill('确认是否可归档');
  await confirmation.getByRole('button', { name: '确认归档' }).click();
  await expect(confirmation).toContainText('该版本仍有运行中的工作流，暂时无法归档');
  await page.keyboard.press('Escape');
  const discard = page.getByRole('dialog', { name: '放弃未提交的操作原因？' });
  await discard.getByText('继续编辑').click();
  await expect(confirmation.getByLabel('操作原因')).toHaveValue('确认是否可归档');
  await confirmation.getByRole('button', { name: '取消' }).click();
  await discard.getByText('放弃', { exact: true }).click();
  await expect(confirmation).toBeHidden();
  await page.keyboard.press('Escape');
  await expect(history).toBeHidden();
  await openMenu(page, '/platform/workflow-runs');
  const runs = main.locator('tr[data-row-key]');
  const started = main.getByRole('button', { name: '更多操作：运行 27', exact: true });
  await expect(runs).toHaveCount(20);
  await expect(started).toHaveCount(0);
  await main.locator('.ant-pagination-next').press('Enter');
  await expect(runs).toHaveCount(6);
  await expect(started).toHaveCount(0);
  await main.locator('.ant-pagination-prev').press('Enter');
  await switchTenant(page, '演示租户');
  await expect(started).toBeVisible();
});

test('租户模板仅本租户可见，切回后同编码的本地草稿与应用发布版分别保留', async ({ consolePage: page }) => {
  const { main, row, dialog } = await templates(page);
  const item = row('request-review');
  const scope = main.getByRole('combobox', { name: '模板范围', exact: true });
  async function filter(name: string) {
    await choose(page, scope, name);
    await main.getByRole('button', { name: /查\s*询/ }).click();
  }
  await main.getByText('新增模板', { exact: true }).click();
  await expectLocalFormLabels(dialog, '范围', '模板编码', '模板名称');
  await choose(page, dialog.getByRole('combobox', { name: '新模板范围' }), '当前租户');
  await dialog.getByLabel('模板编码', { exact: true }).fill('request-review');
  await dialog.getByLabel('模板名称', { exact: true }).fill('专属经办审批');
  await dialog.getByText('创建草稿', { exact: true }).click();
  await expect(page).toHaveURL(/request-review\/versions\/1\/designer\?metadataScope=TENANT/);
  await main.getByRole('button', { name: '返回', exact: true }).click();
  await filter('当前租户');
  await expect(item).toContainText('专属经办审批');
  await expect(item).toContainText('最新草稿 v1');
  await switchTenant(page, '研发租户');
  await filter('当前租户');
  await expect(row('team-request')).toBeVisible();
  await expect(item).toHaveCount(0);
  await filter('应用共享');
  await expect(item).toContainText('申请审批');
  await expect(item).toContainText('已发布 v1');
  await switchTenant(page, '演示租户');
  await filter('当前租户');
  await expect(item).toContainText('专属经办审批');
});

test('工作流模板切换每页条数时连续按键始终从刚选定的条数移动', async ({ consolePage: page }) => {
  const { main } = await templates(page);
  const field = main.getByRole('combobox', { name: '每页条数' });
  const current = main.locator('.ant-pagination-options-size-changer .ant-select-selection-item');
  const rows = main.locator('tr[data-row-key]:visible');
  await expect(rows).toHaveCount(3);
  const firstPage = await rows.allTextContents();
  await expect(current).toHaveText('20 条/页');
  for (const [key, size] of [
    ['ArrowDown', 50], ['ArrowUp', 20], ['ArrowUp', 10],
    ['ArrowUp', 100], ['ArrowDown', 10], ['ArrowDown', 20]
  ] as const) {
    await field.press('ArrowDown');
    await page.keyboard.press(key);
    await page.keyboard.press('Enter');
    await expect(current).toHaveText(size + ' 条/页');
    await expect(rows).toHaveCount(3);
    await expect(field).toBeFocused();
    await expect(field).toBeInViewport();
  }
  expect(await rows.allTextContents()).toEqual(firstPage);
});

for (const [width, height] of [[320, 568], [568, 320], [667, 375], [844, 390]]) {
  test(`导入工作流文件出错时，编辑框与错误提示在导入按钮上方完整可见 · ${width}`, async ({ consolePage: page }) => {
    const { main, dialog } = await templates(page);
    await page.setViewportSize({ width, height });
    const open = main.getByRole('button', { name: '导入模板', exact: true });
    await open.click();
    const source = dialog.getByLabel('模板 JSON', { exact: true });
    const chooseFile = page.waitForEvent('filechooser');
    await dialog.getByText('选择 JSON 文件').click();
    const invalid = '{"format":"invalid"}';
    await (await chooseFile).setFiles({ name: 'template.json', mimeType: 'application/json', buffer: Buffer.from(invalid) });
    await expect(source).toHaveValue(invalid);
    for (const [value, message] of [
      [invalid, '模板 JSON 无效'],
      [invalid, '模板 JSON 无效'],
      ['{"key":1,"key":2}', 'JSON 字段名不能重复，请检查后重试。']
    ]) {
      if (value !== invalid) await source.fill(value);
      await dialog.getByRole('button', { name: '导入为草稿' }).click();
      await expect(source).toBeFocused();
      await expect(source).toHaveValue(value);
      await expect(source).toHaveAccessibleDescription(message);
      await expect(source).toBeInViewport({ ratio: 0.99 });
      await expect(dialog.getByText(message, { exact: true })).toBeInViewport({ ratio: 0.99 });
    }
    await source.press('Escape');
    await expect(dialog).toBeHidden();
    await expect(open).toBeFocused();
  });
}

test('工作流版本历史切换卡片布局时保留选中版本和未提交的发布原因', async ({ consolePage: page }) => {
  const { main, row } = await templates(page);
  const id = await row('quick-check').first().getAttribute('data-row-key');
  const trigger = main.locator(`[data-row-key="${id}"]`).getByRole('button', { name: '版本历史' });
  await trigger.click();
  const history = page.getByRole('dialog', { name: /工作流模板版本/ });
  const version = history.getByRole('button', { name: '查看版本 1' });
  await expect(version).toHaveAttribute('aria-current', 'true');
  await history.getByRole('button', { name: '发布', exact: true }).click();
  const confirm = page.getByRole('dialog', { name: '确认发布' });
  const reason = confirm.getByLabel('操作原因');
  await reason.fill('复核工作流');
  await page.setViewportSize({ width: 390, height: 844 });
  await expect(history).toBeInViewport();
  await expect(reason).toHaveValue('复核工作流');
  await confirm.getByRole('button', { name: /取\s*消/ }).click();
  const discard = page.getByRole('dialog', { name: '放弃未提交的操作原因？' });
  await discard.getByText('继续编辑').click();
  await expect(reason).toHaveValue('复核工作流');
  await confirm.getByRole('button', { name: /取\s*消/ }).click();
  await discard.getByRole('button', { name: /放\s*弃/ }).click();
  await expect(confirm).toBeHidden();
  await expect(version).toHaveAttribute('aria-current', 'true');
  await expect(version).toContainText('草稿');
  await page.keyboard.press('Escape');
  await expect(history).toBeHidden();
  await expect(main.getByRole('button', { name: '切换为表格视图' })).toBeVisible();
  await expect(trigger).toBeFocused();
  await expect(trigger).toBeInViewport();
});
