import { expect, type Page } from '@playwright/test';
import { expectChoiceTitle, expectLocalFormLabels, choose, login, openMenu, platform, test } from './console';

async function ai(page: Page, area: string) {
  await openMenu(page, '/platform/ai/' + area);
  const main = page.locator('main');
  await expect(page).toHaveURL(new RegExp('/ai/' + area + '$'));
  return {
    main,
    rows: main.locator('tr[data-row-key]:visible'),
    dialog: page.getByRole('dialog').last(),
    section: (label: string) => main.locator('.agent-workspace-subnav').getByText(label, { exact: true }).click()
  };
}

test('AI 调用下一页、组合筛选、失败详情、精确查找和重置', async ({ consolePage: page }) => {
  const { main, rows, dialog } = await ai(page, 'invocations');
  await expect(rows).toHaveCount(20);
  await main.locator('.ant-pagination-next').click();
  await expect(rows).toHaveCount(11);
  await choose(page, main.getByRole('combobox', { name: '状态' }), '失败');
  await main.getByLabel('业务 ID / Run ID').fill('RUN-3099');
  await main.getByText('查询', { exact: true }).click();
  await expect(rows).toHaveCount(1);
  await rows.getByText('查看', { exact: true }).click();
  await expect(dialog).toContainText('RATE_LIMITED');
  await expect(dialog).toContainText('第 1 次 · FAILED');
  await dialog.getByRole('button', { name: '关闭' }).last().click();
  await main.getByPlaceholder('输入 AI 调用 ID').fill('3100');
  await expect(main.getByLabel('业务 ID / Run ID')).toBeDisabled();
  await main.getByText('查询', { exact: true }).click();
  await expect(dialog).toContainText('核对资料提交确认单');
  await expect(dialog).toContainText('运营组');
  await dialog.getByRole('button', { name: '关闭' }).first().click();
  await expect(rows).not.toContainText('运营组');
  await main.getByText('重置', { exact: true }).click();
  await expect(rows).toHaveCount(20);
});

test('模型网关同步、新增、脏表单取消、修改、历史及禁用后恢复模型选择', async ({ consolePage: page }) => {
  const { main, dialog, section, rows } = await ai(page, 'models');
  await expect(main.getByText('demo-vision', { exact: true })).toHaveCount(0);
  await main.getByText('从模型网关同步').click();
  await expect(main.getByRole('row').filter({ hasText: 'demo-vision' })).toHaveCount(1);
  await main.getByText('从模型网关同步').click();
  await expect(main.getByRole('row').filter({ hasText: 'demo-vision' })).toHaveCount(1);
  await expect(main.getByRole('button', { name: '编辑 demo-vision' })).toHaveCount(0);
  await main.getByText('新增模型').click();
  const editor = page.getByRole('dialog', { name: '新增模型' });
  await editor.getByLabel('模型编码', { exact: true }).fill('review-model');
  await editor.getByLabel('网关模型名称').fill('demo-review');
  await editor.getByText('图片', { exact: true }).click();
  await expect(editor.getByLabel('图片', { exact: true })).toBeChecked();
  await editor.getByText('取消').click();
  await page.getByText('继续编辑').click();
  await expect(editor.getByLabel('网关模型名称')).toHaveValue('demo-review');
  await editor.getByText('保存模型').click();
  await main.getByLabel('搜索模型').fill('review-model');
  await main.getByText('查询', { exact: true }).click();
  await main.getByRole('button', { name: '编辑 review-model' }).click();
  await expect(dialog.getByLabel('模型编码', { exact: true })).toBeDisabled();
  await dialog.getByLabel('网关模型名称').fill('demo-updated');
  await dialog.getByText('保存模型').click();
  const history = main.getByRole('button', { name: '修订历史 review-model' });
  await history.click();
  await expect(dialog).toContainText('共 2 条');
  await dialog.getByText('查看配置').first().click();
  await expect(dialog).toContainText('demo-updated');
  await dialog.getByRole('button', { name: '关闭' }).last().click();
  await expect(history).toBeFocused();
  await main.getByRole('button', { name: '停用 review-model' }).click();
  await page.getByText('确认停用').click();
  await expect(main.getByRole('button', { name: '启用 review-model' })).toBeVisible();
  await section('用例与提示词');
  await rows.filter({ hasText: 'task-review' }).getByText('查看').click();
  const model = dialog.getByRole('combobox', { name: '选择模型' });
  await model.press('ArrowDown');
  const picker = page.locator('.ant-select-dropdown:visible');
  await expect(picker).toContainText('demo-chat');
  await model.fill('review-model');
  await expect(picker).not.toContainText('demo-chat');
  await expect(picker).not.toContainText('demo-updated');
  await model.press('Escape');
  await dialog.getByRole('button', { name: '关闭' }).last().click();
  await section('模型管理');
  await main.getByRole('button', { name: '启用 review-model' }).click();
  await expect(main.getByRole('button', { name: '停用 review-model' })).toBeVisible();
  await section('用例与提示词');
  await rows.filter({ hasText: 'task-review' }).getByText('查看').click();
  await choose(page, model, 'demo-updated · review-model', 'review-model');
  await dialog.getByText('保存模型', { exact: true }).click();
  await expect(dialog.getByRole('button', { name: '保存模型' })).toBeDisabled();
  await dialog.getByRole('button', { name: '关闭' }).last().click();
  await expect(rows.filter({ hasText: 'task-review' })).toContainText('demo-updated');
});

test('新建 AI 用例校验、选择模型、激活首个草稿', async ({ consolePage: page }) => {
  const { main, dialog, rows } = await ai(page, 'use-cases');
  await main.getByText('新建用例').click();
  await dialog.getByText('创建草稿').click();
  await expect(dialog).toContainText('请选择已注册模型');
  await dialog.getByLabel('用例编码', { exact: true }).fill('demo-check');
  await choose(page, dialog.getByRole('combobox', { name: '选择模型' }), 'demo-chat · balanced');
  await dialog.getByLabel('系统提示词', { exact: true }).fill('核对文件名称');
  await dialog.getByLabel('用户提示词', { exact: true }).fill('只输出文件名');
  await dialog.getByLabel('变量 Schema JSON', { exact: true }).fill('[]');
  await dialog.getByText('创建草稿').click();
  await expect(dialog.locator('.ant-form-item-has-error')).toHaveCount(1);
  await dialog.getByLabel('变量 Schema JSON', { exact: true }).fill('{}');
  const output = dialog.getByRole('spinbutton', { name: '最大输出 Token' });
  await output.fill('0.5');
  await dialog.getByText('创建草稿').click();
  await expect(output).toBeFocused({ timeout: 2500 });
  await expect(output).toHaveValue('0.5');
  await expect(output).toHaveAttribute('aria-invalid', 'true');
  await output.fill('256');
  const fields = [
    '执行模式',
    '允许原文',
    '敏感权限码',
    '系统提示词',
    '用户提示词',
    '变量 Schema JSON',
    '输出 Schema JSON',
    'temperature',
    '最大输出 Token'
  ];
  const targetIds = () =>
    dialog.locator('label[for]').evaluateAll((nodes) => nodes.map((node) => node.getAttribute('for')));
  const creating = await targetIds();
  await dialog.getByText('创建草稿').click();
  await expect(dialog).toContainText('用例 demo-check');
  // During the handoff the exiting drawer can still own all of its field ids.
  await expectLocalFormLabels(dialog, ...fields);
  expect((await targetIds()).filter((id) => creating.includes(id))).toEqual([]);
  await expect(output).toHaveValue('256');
  await dialog.getByText('激活草稿').click();
  await expect(dialog).toContainText('新建草稿');
  await dialog.getByRole('button', { name: '关闭' }).last().click();
  await expect(rows.filter({ hasText: 'demo-check' })).toContainText('租户覆盖');
});

test('共享提示词新版本、租户覆盖、停用、保留和移除', async ({ consolePage: page }) => {
  const { dialog, rows } = await ai(page, 'use-cases');
  const shared = rows.filter({ hasText: 'document-summary' });
  await shared.getByText('查看').click();
  await dialog.getByText('编辑 App 共享').click();
  await dialog.getByText('新建共享草稿').click();
  const prompt = dialog.locator('#systemPromptTemplate');
  await prompt.fill('核对文件依据');
  await expect(dialog.getByRole('button', { name: '激活草稿' })).toBeDisabled();
  await dialog.getByText('保存草稿', { exact: true }).click();
  await dialog.getByText('激活草稿').click();
  await expect(dialog).toContainText('新建共享草稿');
  await dialog.getByText('App共享历史').click();
  await expect(dialog).toContainText('2 条记录');
  await expect(dialog).toContainText('核对文件依据');
  await dialog.getByRole('button', { name: '关闭' }).click();
  await dialog.getByText('编辑租户覆盖').click();
  await dialog.getByText('创建租户覆盖').click();
  await expect(prompt).toHaveValue('核对文件依据');
  await prompt.fill('当前租户单独核对');
  await dialog.getByText('保存草稿', { exact: true }).click();
  await dialog.getByText('激活草稿').click();
  await dialog.getByText('停用覆盖').click();
  await dialog.getByText('启用覆盖').click();
  await dialog.getByText('移除覆盖').click();
  await page.getByText('保留覆盖').click();
  await dialog.getByText('移除覆盖').click();
  await page.getByText('确认移除', { exact: true }).click();
  await expect(shared).toContainText('App 共享');
});

test('研发租户独立翻页管理模型、网关和修订历史，取消停用、确认和恢复后回查', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await platform(page);
  const { main, dialog } = await ai(page, 'models');
  const managed = main.getByRole('region', { name: 'App 管理模型' });
  const gateway = main.getByRole('region', { name: '全局网关模型' });
  const managedRows = managed.locator('tr[data-row-key]');
  const gatewayRows = gateway.locator('tr[data-row-key]');
  await expect(managedRows).toHaveCount(20);
  await expect(managedRows.first()).toContainText('balanced');
  await expect(gatewayRows).toHaveCount(20);
  await gateway.locator('.ant-pagination-next').click();
  await expect(gatewayRows).toHaveCount(2);
  await managed.locator('.ant-pagination-next').click();
  await expect(managedRows).toHaveCount(2);
  await expect(managed.locator('.ant-pagination-next')).toHaveClass(/disabled/);
  const history = managed.getByRole('button', { name: '修订历史 workspace-20' });
  await history.click();
  const revisions = dialog.locator('tr[data-row-key]');
  await expect(revisions).toHaveCount(20);
  await revisions.first().getByText('查看配置').click();
  await expect(dialog).toContainText('修订 22 完整配置');
  await dialog.locator('.ant-pagination-next').click();
  await expect(revisions).toHaveCount(2);
  await expect(dialog).not.toContainText('完整配置');
  await revisions.last().getByText('查看配置').click();
  await expect(dialog).toContainText('修订 1 完整配置');
  await expect(dialog).toContainText('archive-reader-v1');
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(history).toBeFocused();
  await expect(gatewayRows).toHaveCount(2);
  const disable = managed.getByRole('button', { name: '停用 workspace-20' });
  await disable.click();
  await dialog.getByRole('button', { name: /取\s*消/ }).click();
  await expect(disable).toBeVisible();
  await disable.click();
  await dialog.getByText('确认停用').click();
  const enable = managed.getByRole('button', { name: '启用 workspace-20' });
  await expect(enable).toBeVisible();
  await expect(managedRows).toHaveCount(2);
  const search = main.getByLabel('搜索模型');
  await search.fill('ARCHIVE-READER');
  await search.press('Enter');
  await expect(managedRows).toHaveCount(1);
  await expect(enable).toBeVisible();
  await expect(gatewayRows).toHaveCount(2);
  await enable.click();
  await expect(disable).toBeVisible();
  await history.click();
  await expect(revisions.first()).toContainText('启用');
  await expect(revisions.nth(1)).toContainText('停用');
  await revisions.first().getByText('查看配置').click();
  await expect(dialog).toContainText('修订 24 完整配置');
  await expect(revisions.first()).toContainText('archive-reader-v22');
  await dialog.locator('.ant-pagination-next').click();
  await expect(revisions).toHaveCount(4);
  await revisions.last().getByText('查看配置').click();
  await expect(dialog).toContainText('修订 1 完整配置');
  await expect(revisions.last()).toContainText('archive-reader-v1');
  await dialog.getByRole('button', { name: '关闭' }).last().click();
  await main.getByText('从模型网关同步').click();
  await expect(gatewayRows.first()).toContainText('demo-analysis');
  await expect(gatewayRows).toHaveCount(20);
  await expect(managedRows).toHaveCount(1);
  await main.getByText('重置', { exact: true }).click();
  await expect(search).toHaveValue('');
  await expect(managedRows).toHaveCount(20);
  await expect(managedRows.first()).toContainText('balanced');
});

test('AI 调用确认单个创建时间后可精确查找范围外 ID，退出详情并清空 ID 后时间仍有效', async ({ entryPage: page }) => {
  await page.clock.setFixedTime(await page.evaluate(() => new Date(2026, 11, 26, 14, 15, 16).getTime()));
  await login(page);
  await platform(page);
  const { main, rows, dialog } = await ai(page, 'invocations');
  const start = main.getByPlaceholder('创建开始');
  const end = main.getByPlaceholder('创建结束');
  const query = main.getByText('查询', { exact: true });
  await expect(rows).toHaveCount(20);
  await start.click();
  await start.fill('2026-12-26 14:08:16');
  const ok = page.locator('.ant-picker-dropdown:visible .ant-picker-ok button');
  await ok.click();
  await query.click();
  await expect(rows).toHaveCount(2);
  await expect(rows.first()).toContainText('3100');
  await expect(rows.last()).toContainText('3099');
  const exact = main.getByPlaceholder('输入 AI 调用 ID');
  await exact.fill('3097');
  await expect(start).toBeDisabled();
  await expect(end).toBeDisabled();
  await query.click();
  await expect(dialog).toContainText('3097');
  await dialog.getByRole('button', { name: '关闭' }).first().click();
  await expect(dialog).toBeHidden();
  await exact.clear();
  await expect(start).toBeEnabled();
  await expect(start).toHaveValue('2026-12-26 14:08:16');
  await query.click();
  await expect(rows).toHaveCount(2);
  await main.getByText('重置', { exact: true }).click();
  await expect(start).toHaveValue('');
  await expect(rows).toHaveCount(20);
});

test('模型 Token 限额和预留值不能因失焦而变成合法数值，停用输入能力时可退出错误并重新启用', async ({
  consolePage: page
}) => {
  const { main, dialog } = await ai(page, 'models');
  const open = main.getByRole('button', { name: '编辑 balanced' });
  const save = dialog.getByRole('button', { name: '保存模型' });
  const image = dialog.getByRole('checkbox', { name: '图片' });
  const audio = dialog.getByRole('checkbox', { name: '音频' });
  const labels = ['最大输入 Token', '最大输出 Token', '图片输入预留 Token', '音频输入预留 Token'];
  const controls = labels.map((name) => dialog.getByRole('spinbutton', { name }));
  const bad = ['0', '1.5', '2147483648', '-2'];
  const good = ['2147483647', '1', '500', '2048'];
  await open.click();
  await image.click();
  await expect(image).toBeChecked();
  await expectChoiceTitle(dialog, '输入能力', 'group');
  await audio.click();
  await expect(audio).toBeChecked();
  for (const [i, control] of controls.entries()) await control.fill(bad[i]);
  await save.click();
  await expect(dialog).toBeVisible();
  for (const [i, control] of controls.entries()) {
    await expect(control).toHaveValue(bad[i], { timeout: 2200 });
    await expect(control).toHaveAttribute('aria-invalid', 'true');
  }
  await expect(controls[0]).toBeFocused();
  await image.click();
  await expect(image).not.toBeChecked();
  await expect(controls[2]).toBeDisabled();
  await expect(controls[2]).toHaveValue('1024');
  await expect(controls[2]).not.toHaveAttribute('aria-invalid', 'true');
  await image.click();
  await expect(image).toBeChecked();
  for (const [i, control] of controls.entries()) await control.fill(good[i]);
  await save.click();
  await expect(dialog).toBeHidden();
  await open.click();
  for (const [i, control] of controls.entries()) await expect(control).toHaveValue(good[i]);
  await dialog.getByRole('button', { name: '取消' }).click();
  await expect(dialog).toBeHidden();
  await main.getByRole('button', { name: '修订历史 balanced' }).click();
  await expect(dialog).toContainText('共 2 条');
});

test('新建用例时模型下拉框关联必填提示，键盘选中后移除校验', async ({ consolePage: page }) => {
  const { main, dialog } = await ai(page, 'use-cases');
  await page.setViewportSize({ width: 568, height: 320 });
  const open = main.getByRole('button', { name: '新建用例' });
  await open.click();
  await dialog.getByRole('button', { name: '创建草稿' }).click();
  const code = dialog.getByLabel('用例编码', { exact: true });
  await expect(code).toBeFocused();
  await code.press('Tab');
  const model = dialog.getByRole('combobox', { name: '选择模型' });
  await expect(model).toBeFocused();
  await expect(model).toHaveAttribute('aria-invalid', 'true');
  await expect(model).toHaveAttribute('aria-required', 'true');
  await expect(model).toHaveAccessibleDescription('请选择已注册模型');
  await expect(dialog.getByText('请选择已注册模型', { exact: true })).toBeInViewport({ ratio: 0.99 });
  await model.press('ArrowDown');
  await expect(model).toHaveAttribute('aria-expanded', 'true');
  await model.press('Enter');
  await expect(model).toHaveAttribute('aria-expanded', 'false');
  await expect(model).not.toHaveAttribute('aria-invalid', 'true');
  await expect(model).toHaveAccessibleDescription('');
  await expect(dialog.getByText('请选择已注册模型', { exact: true })).toBeHidden();
});

test('AI 调用详情切换表格和卡片后关闭，焦点回到原记录', async ({ consolePage: page }) => {
  const { main, rows, dialog } = await ai(page, 'invocations');
  const id = await rows.nth(3).getAttribute('data-row-key');
  const trigger = main.locator(`[data-row-key="${id}"]`).getByRole('button', { name: '查看' });
  for (const width of [390, 1440]) {
    await trigger.click();
    await expect(dialog).toContainText('AI 调用详情');
    await page.setViewportSize({ width, height: 844 });
    await expect(main.locator('.record-card').first()).toBeVisible({ visible: width === 390 });
    await page.keyboard.press('Escape');
    await expect(dialog).toBeHidden();
    await expect(trigger).toBeFocused();
    await expect(trigger).toBeInViewport();
  }
});
