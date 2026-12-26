import { expect, type Page, type Locator } from '@playwright/test';
import { choose, login, openMenu, platform, test } from './console';

async function templateList(page: Page) {
  await openMenu(page, '/platform/messages');
  const main = page.locator('main');
  await main.getByRole('tab', { name: '消息模板' }).click();
  const rows = main.locator('tr[data-row-key]:visible');
  const row = (name: string) => rows.filter({ hasText: name });
  const editor = page.getByRole('dialog', { name: /新增消息模板|编辑消息模板|新建下一版模板/ });
  const save = () => editor.getByText('保存', { exact: true }).click();
  async function saveDraft() {
    await save();
    await expect(editor).toBeHidden();
  }
  async function status(value: string) {
    await choose(page, main.getByRole('combobox', { name: '状态' }), value);
    await main.getByText('查询', { exact: true }).click();
  }
  async function remove(template: Locator, confirm = true) {
    await template.getByText('删除', { exact: true }).click();
    const pop = page.locator('.ant-popover:visible');
    await pop.getByText(confirm ? '确定删除' : '取消', { exact: true }).click();
    await expect(pop).toBeHidden();
  }
  return { main, rows, row, editor, save, saveDraft, status, remove };
}

test('新增模板留空编码按名称生成，预览和发布后可取消删除，确认后仍能在归档查看', async ({ consolePage: page }) => {
  const { main, editor, save, saveDraft, status, remove, row } = await templateList(page);
  await main.getByText('新增模板', { exact: true }).click();
  await save();
  await expect(editor.getByLabel('模板名称')).toHaveAttribute('aria-invalid', 'true');
  await expect(editor.getByLabel('模板名称')).toBeFocused();
  await editor.getByLabel('模板名称').fill('任务结果通知 12');
  await editor.getByLabel('正文模板').fill('请回到任务中心查看处理结果');
  await saveDraft();
  const template = row('RENWUJIEGUOTONGZHI12');
  await expect(template).toContainText('草稿');
  await template.getByText('编辑', { exact: true }).click();
  await expect(editor.getByLabel('模板编码')).toBeDisabled();
  await expect(editor.getByRole('spinbutton', { name: '版本号' })).toBeDisabled();
  await editor.getByLabel('正文模板').fill('请回到任务中心查看处理结果和最新进度');
  await saveDraft();
  await template.getByText('预览/试发').click();
  const preview = page.getByRole('dialog');
  await preview.getByText('服务端预览').click();
  await expect(preview).toContainText('请回到任务中心查看处理结果和最新进度');
  await preview.getByText('关闭', { exact: true }).click();
  await expect(preview).toBeHidden();
  await template.getByText('发布', { exact: true }).click();
  await expect(template).toContainText('已发布');
  await expect(template.getByRole('button', { name: '新建下一版' })).toBeFocused();
  await remove(template, false);
  await expect(template.getByRole('button', { name: '删除', exact: true })).toBeFocused();
  await expect(template).toContainText('已发布');
  await remove(template);
  await expect(template).toContainText('已归档');
  await expect(main.getByRole('region', { name: '消息模板' })).toBeFocused();
  await status('已归档');
  await expect(template.getByRole('button', { name: '删除' })).toBeDisabled();
  await expect(template.getByText('新建下一版')).toHaveCount(0);
  await template.getByText('详情', { exact: true }).click();
  const viewer = page.getByRole('dialog', { name: '消息模板详情' });
  await expect(viewer.getByLabel('正文模板')).toHaveValue('请回到任务中心查看处理结果和最新进度');
  await page.keyboard.press('Escape');
  await expect(viewer).toBeHidden();
  await status('已发布');
  await expect(template).toHaveCount(0);
});

test('手填第 7 版后按生效状态查询，版本历史按业务版本号比较，发布再归档可回到第 1 版', async ({
  consolePage: page
}) => {
  const { main, row, editor, saveDraft, status, remove } = await templateList(page);
  const template = row('task-notice');
  await template.getByText('新建下一版').click();
  await expect(editor.getByRole('spinbutton', { name: '版本号' })).toHaveValue('2');
  await editor.getByRole('spinbutton', { name: '版本号' }).fill('7');
  await editor.getByLabel('模板名称').fill('任务结果提醒');
  await editor.getByLabel('正文模板').fill('第七版新任务内容');
  await saveDraft();
  await expect(template).toContainText('v7');
  await expect(template).toContainText('线上 v1');
  const query = main.getByRole('textbox', { name: '模板编码 / 名称' });
  await query.fill('任务状态通知');
  await main.getByText('查询', { exact: true }).click();
  await expect(template).toHaveCount(0);
  await status('已发布');
  await expect(template).toContainText('v1');
  await expect(template).not.toContainText('v7');
  await main.getByText('重置', { exact: true }).click();
  await expect(template).toContainText('v7');
  await template.getByText('版本历史').click();
  const history = page.getByRole('dialog', { name: /消息模板版本 · task-notice/ });
  await expect(history.getByRole('button', { name: '查看版本 7' })).toBeVisible();
  await expect(history.getByText('当前生效', { exact: true })).toHaveCount(0);
  await history.getByRole('checkbox', { name: '选择版本 7 参与比较' }).check();
  await history.getByRole('checkbox', { name: '选择版本 1 参与比较' }).check();
  await history.getByText('比较所选版本').click();
  const diff = history.getByRole('region', { name: '版本差异' });
  await expect(diff).toContainText('版本 1 → 版本 7');
  await expect(diff).toContainText('第七版新任务内容');
  await expect(diff).not.toContainText('publishedAt');
  await history.getByRole('tab', { name: '版本内容' }).click();
  await history.getByRole('button', { name: '查看版本 1' }).click();
  await expect(history.getByRole('button', { name: '发布', exact: true })).toBeDisabled();
  await expect(history).toContainText('仅草稿可发布');
  await page.keyboard.press('Escape');
  await expect(history).toBeHidden();
  await status('草稿');
  await template.getByText('发布', { exact: true }).click();
  await expect(template).toHaveCount(0);
  await expect(main.getByRole('region', { name: '消息模板' })).toBeFocused();
  await main.getByText('重置', { exact: true }).click();
  await expect(template).toContainText('已发布');
  await template.getByText('版本操作', { exact: true }).click();
  const versions = page.getByRole('dialog', { name: '版本操作 · task-notice' });
  const records = versions.locator('tr[data-row-key]:visible');
  await expect(records).toHaveCount(2);
  await expect(records.first()).toContainText('v7');
  await expect(records.filter({ hasText: '已发布' })).toHaveCount(2);
  await records.last().getByText('预览/试发').click();
  await expect(versions).toBeHidden();
  const preview = page.getByRole('dialog', { name: '模板预览/试发 · task-notice v1' });
  await preview.getByText('服务端预览').click();
  await expect(preview).toContainText('任务状态已更新');
  await expect(preview).not.toContainText('第七版新任务内容');
  await preview.getByText('关闭', { exact: true }).click();
  await expect(preview).toBeHidden();
  await remove(template);
  await expect(template).toContainText('任务状态通知');
  await expect(template).toContainText('v1');
  await status('已归档');
  await expect(template).toContainText('v7');
  await expect(template).toContainText('线上 v1');
  await main.getByText('重置', { exact: true }).click();
  await template.getByText('新建下一版').click();
  await expect(editor.getByRole('spinbutton', { name: '版本号' })).toHaveValue('8');
});

test('草稿版本冲突保留编辑输入，多份草稿从历史发布指定版本，当前应用与当前租户互不影响', async ({
  consolePage: page
}) => {
  const { main, row, editor, save, saveDraft, status } = await templateList(page);
  const template = row('task-notice');
  await template.getByText('新建下一版').click();
  await editor.getByRole('spinbutton', { name: '版本号' }).fill('1');
  await editor.getByLabel('模板名称').fill('需二次核对');
  await save();
  await expect(page.getByText('消息模板保存失败', { exact: true })).toBeVisible();
  await expect(editor.getByLabel('模板名称')).toHaveValue('需二次核对');
  await editor.getByRole('spinbutton', { name: '版本号' }).fill('3');
  await saveDraft();
  await status('已发布');
  await template.getByText('新建下一版').click();
  await expect(editor.getByRole('spinbutton', { name: '版本号' })).toHaveValue('4');
  await editor.getByLabel('模板名称').fill('待核对存档');
  await saveDraft();
  await status('草稿');
  await expect(template).toContainText('v4');
  await template.getByText('版本历史').click();
  const history = page.getByRole('dialog', { name: /消息模板版本 · task-notice/ });
  await history.getByRole('button', { name: '查看版本 3' }).click();
  await history.getByRole('button', { name: '发布', exact: true }).click();
  const confirm = page.getByRole('dialog', { name: '确认发布' });
  await confirm.getByLabel('操作原因').fill('先启用已核对版本');
  await confirm.getByRole('button', { name: '确认发布' }).click();
  await expect(template).toContainText('线上 v3');
  await expect(template).toContainText('v4');
  await expect(confirm).toBeHidden();
  await expect(history.getByRole('heading', { name: /消息模板版本 · task-notice/ })).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(history).toBeHidden();
  await main.getByText('重置', { exact: true }).click();
  await choose(page, main.getByRole('combobox', { name: '消息元数据作用域' }), '当前应用');
  await expect(template).toContainText('v1');
  await expect(template.getByText('版本操作', { exact: true })).toHaveCount(0);
});

test('研发租户在模板第二页跨页比较第 1 和 22 版，关闭后保留页码，筛选与作用域切换回到第一页', async ({
  entryPage: page
}) => {
  await login(page, '研发租户');
  await platform(page);
  const { main, rows, row, status } = await templateList(page);
  await expect(rows).toHaveCount(20);
  await main.locator('.ant-pagination-next:visible').click();
  await expect(rows).toHaveCount(2);
  const template = row('备份恢复通知');
  await expect(template).toContainText('线上 v21');
  const button = template.getByRole('button', { name: '版本历史' });
  await button.click();
  const drawer = page.getByRole('dialog', { name: '消息模板版本 · task-restore' });
  const compare = drawer.getByRole('button', { name: '比较所选版本' });
  await drawer.getByRole('checkbox', { name: '选择版本 22 参与比较' }).check();
  await drawer.locator('.ant-pagination-next').click();
  await expect(drawer.getByRole('button', { name: '查看版本 22' })).toHaveCount(0);
  await drawer.getByRole('checkbox', { name: '选择版本 1 参与比较' }).check();
  await compare.click();
  const diff = drawer.getByRole('region', { name: '版本差异' });
  await expect(diff).toContainText('版本 1 → 版本 22');
  await expect(diff).toContainText('备份恢复已完成');
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await expect(button).toBeFocused();
  await expect(rows).toHaveCount(2);
  await button.click();
  await expect(drawer.getByRole('checkbox', { name: '选择版本 22 参与比较' })).not.toBeChecked();
  await expect(compare).toBeDisabled();
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await choose(page, main.getByRole('combobox', { name: '渠道' }), '站内信');
  await status('草稿');
  await expect(rows).toHaveCount(1);
  await expect(template).toContainText('v22');
  await main.getByText('重置', { exact: true }).click();
  await expect(rows).toHaveCount(20);
  await main.locator('.ant-pagination-next:visible').click();
  await expect(rows).toHaveCount(2);
  await choose(page, main.getByRole('combobox', { name: '消息元数据作用域' }), '当前应用');
  await expect(row('task-notice')).toHaveCount(1);
  await expect(template).toHaveCount(0);
  await expect(rows).toHaveCount(2);
  await expect(main.locator('.ant-pagination-next:visible')).toHaveClass(/disabled/);
  await expect(main.locator('.ant-pagination-prev:visible')).toHaveClass(/disabled/);
});

test('研发租户第二页的事件规则启用后按更新时间前移，筛选已启用后可取消停用，再停用移出列表', async ({
  entryPage: page
}) => {
  await login(page, '研发租户');
  await platform(page);
  const { main, rows, row, status } = await templateList(page);
  await main.getByRole('tab', { name: '事件规则' }).click();
  await expect(rows).toHaveCount(20);
  await main.locator('.ant-pagination-next:visible').click();
  await expect(rows).toHaveCount(1);
  const rule = row('备份恢复提醒');
  await rule.getByText('启用', { exact: true }).click();
  await expect(rule).toHaveCount(0);
  await expect(main.getByRole('region', { name: '事件规则' })).toBeFocused();
  await main.locator('.ant-pagination-prev:visible').click();
  await expect(rows.first()).toContainText('备份恢复提醒');
  await expect(rule).toContainText('已启用');
  await main.getByRole('textbox', { name: '规则编码 / 名称 / 触发编码' }).fill('备份恢复');
  await status('已启用');
  await expect(rows).toHaveCount(1);
  const pop = page.locator('.ant-popover:visible');
  await rule.getByText('停用', { exact: true }).click();
  await pop.getByText('取消', { exact: true }).click();
  await expect(pop).toBeHidden();
  await expect(rule).toContainText('已启用');
  await expect(rule.getByRole('button', { name: '停用' })).toBeFocused();
  await rule.getByText('停用', { exact: true }).click();
  await pop.getByText('确定停用').click();
  await expect(rows).toHaveCount(0);
  await expect(main.getByRole('region', { name: '事件规则' })).toBeFocused();
  await status('已停用');
  await expect(rule).toContainText('已停用');
  await main.getByText('重置', { exact: true }).click();
  await expect(rows).toHaveCount(20);
  await expect(rows.first()).toContainText('备份恢复提醒');
});
