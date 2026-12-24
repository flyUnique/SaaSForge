import { expect, type Page } from '@playwright/test';
import { choose, openMenu, test } from './console';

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
  await expect(picker).not.toContainText('demo-updated');
  await model.press('Escape');
  await dialog.getByRole('button', { name: '关闭' }).last().click();
  await section('模型管理');
  await main.getByRole('button', { name: '启用 review-model' }).click();
  await expect(main.getByRole('button', { name: '停用 review-model' })).toBeVisible();
  await section('用例与提示词');
  await rows.filter({ hasText: 'task-review' }).getByText('查看').click();
  await choose(page, model, 'demo-updated · review-model');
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
  await dialog.locator('#useCaseCode').fill('demo-check');
  await choose(page, dialog.getByRole('combobox', { name: '选择模型' }), 'demo-chat · balanced');
  await dialog.locator('#systemPromptTemplate').fill('核对文件名称');
  await dialog.locator('#userPromptTemplate').fill('只输出文件名');
  await dialog.locator('#variableSchemaJson').fill('[]');
  await dialog.getByText('创建草稿').click();
  await expect(dialog.locator('.ant-form-item-has-error')).toHaveCount(1);
  await dialog.locator('#variableSchemaJson').fill('{}');
  await dialog.getByText('创建草稿').click();
  await expect(dialog).toContainText('用例 demo-check');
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
