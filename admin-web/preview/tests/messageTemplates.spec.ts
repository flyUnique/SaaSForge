import { expect, type Page, type Locator } from '@playwright/test';
import { createNotificationTemplates } from '../mocks/notificationTemplates';
import {
  expectObjectTitle,
  choose,
  expectLocalFormLabels,
  expectReadyButton,
  login,
  openMenu,
  platform,
  switchTenant,
  test,
  watchVisibleDialog
} from './console';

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
  const reopen = template.getByRole('button', { name: '预览/试发' });
  await reopen.click();
  const archived = page.getByRole('dialog', { name: /模板预览\/试发/ });
  await expect(archived.getByLabel('真实发送到测试通道')).toBeDisabled();
  await expect(archived).toContainText('归档版本仅支持预览');
  await archived.getByRole('button', { name: '服务端预览' }).click();
  await expect(archived.getByRole('region', { name: '站内信预览' })).toContainText(
    '请回到任务中心查看处理结果和最新进度'
  );
  await page.keyboard.press('Escape');
  await expect(reopen).toBeFocused();
  await template.getByText('详情', { exact: true }).click();
  const viewer = page.getByRole('dialog', { name: '消息模板详情' });
  await expectLocalFormLabels(viewer, '变量 Schema', '配置 Payload');
  for (const label of ['变量 Schema', '配置 Payload']) {
    const config = viewer.getByRole('textbox', { name: label });
    await expect(config).toHaveJSProperty('readOnly', true);
    await viewer.locator('label').filter({ hasText: label }).click();
    await expect(config).toBeFocused();
    const snapshot = await config.inputValue();
    await config.press('x');
    await expect(config).toHaveValue(snapshot);
  }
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
  const published = history.getByRole('button', { name: '查看版本 3' });
  await expect(published).toContainText('已发布');
  await expect(published).toBeFocused();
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

test('手填变量后插入触发字段、应用所选变量和切换预览，保存重开保留手工定义', async ({ consolePage: page }) => {
  const { main, editor, row, saveDraft } = await templateList(page);
  await main.getByText('新增模板', { exact: true }).click();
  await editor.getByLabel('模板名称').fill('任务回执');
  await editor.getByLabel('模板编码').fill('notice-merged');
  await editor.getByLabel('正文模板').fill('最新处理结果');
  await expectObjectTitle(editor, '变量 Schema', '新增变量');
  await editor.getByText('新增变量', { exact: true }).click();
  const variable = (n: string) => editor.getByRole('textbox', { name: '变量 Schema键 ' + n, exact: true });
  const value = (n: string) => editor.getByRole('textbox', { name: '变量 Schema值 ' + n, exact: true });
  await variable('1').fill('area');
  await expectObjectTitle(editor, '变量 Schema', '变量 Schema键 1');
  await choose(page, editor.getByRole('combobox', { name: '变量 Schema类型 1', exact: true }), '对象');
  await editor.getByText('新增子参数 1', { exact: true }).click();
  await variable('1.1').fill('type');
  await value('1.1').fill('string');
  await choose(page, editor.getByRole('combobox', { name: /触发定义/ }), '任务完成 (task.completed · v1)');
  await editor.getByText('插入标题 ownerId', { exact: true }).click();
  await expect(editor.getByLabel('标题模板')).toHaveValue('{{ownerId}}');
  await expect(variable('1')).toHaveValue('area');
  await expect(value('1.1')).toHaveValue('string');
  await editor.getByText('插入正文 creatorId', { exact: true }).click();
  await editor.getByText('应用变量 Schema', { exact: true }).click();
  await expect(variable('1')).toHaveValue('area');
  await expect(variable('2')).toHaveValue('ownerId');
  await expect(variable('3')).toHaveValue('creatorId');
  const channel = editor.getByRole('combobox', { name: /渠道/ });
  await channel.press('ArrowDown');
  await page.locator('.ant-select-dropdown:visible').getByTitle('邮件', { exact: true }).click();
  await channel.press('Escape');
  await editor.getByRole('tab', { name: '邮件', exact: true }).click();
  await expect(editor.getByRole('region', { name: '邮件预览' })).toContainText('最新处理结果1002');
  await editor.getByRole('tab', { name: '站内信', exact: true }).click();
  await expect(editor.getByRole('region', { name: '站内信预览' })).toContainText('1001');
  await saveDraft();
  await row('notice-merged').getByText('编辑', { exact: true }).click();
  await expect(variable('1')).toHaveValue('area');
  await expect(value('1.1')).toHaveValue('string');
  await expect(variable('2')).toHaveValue('ownerId');
  await expect(variable('3')).toHaveValue('creatorId');
});

test('配置项重复、嵌套数字、未知属性和站内跳转校验定位到具体行，修改后再保存', async ({ consolePage: page }) => {
  const { main, editor, row, save, saveDraft } = await templateList(page);
  await main.getByText('新增模板', { exact: true }).click();
  await editor.getByLabel('模板名称').fill('配置保留');
  await editor.getByLabel('模板编码').fill('notice-config');
  await editor.getByLabel('正文模板').fill('通知');
  const add = () => editor.getByText('新增配置项', { exact: true }).click();
  const key = (n: string) => editor.getByRole('textbox', { name: '配置 Payload键 ' + n, exact: true });
  const value = (n: string) => editor.getByRole('textbox', { name: '配置 Payload值 ' + n, exact: true });
  const type = (n: string, opt: string) =>
    choose(page, editor.getByRole('combobox', { name: '配置 Payload类型 ' + n, exact: true }), opt);
  await add();
  await key('1').fill('tag');
  await expectObjectTitle(editor, '配置 Payload', '配置 Payload键 1');
  await value('1').fill('carry');
  await add();
  await key('2').fill('tag');
  await save();
  await expect(editor.getByText('配置 key 不能重复')).toBeVisible();
  await expect(key('2')).toBeFocused();
  await key('2').fill('rates');
  await type('2', '数组');
  await choose(page, editor.getByRole('combobox', { name: /数组元素类型 2/ }), '数字');
  await editor.getByText('新增数组项 2', { exact: true }).click();
  await value('2.1').fill('1.5');
  await editor.getByText('新增数组项 2', { exact: true }).click();
  await value('2.2').fill('bad');
  await save();
  await expect(value('2.2')).toBeFocused();
  await value('2.2').fill('2.5');
  await editor.getByRole('button', { name: '删除配置 Payload 2.1' }).click();
  await expect(value('2.1')).toHaveValue('2.5');
  await expect(value('2.2')).toHaveCount(0);
  await save();
  await expect(editor.getByText('不支持的模板配置项 tag')).toBeVisible();
  await expect(key('1')).toBeFocused();
  await expect(value('1')).toHaveValue('carry');
  await expect(value('2.1')).toHaveValue('2.5');
  await editor.getByRole('button', { name: '删除配置 Payload 2', exact: true }).click();
  await key('1').fill('actionPayload');
  await type('1', '对象');
  await editor.getByText('新增子参数 1', { exact: true }).click();
  await key('1.1').fill('path');
  await value('1.1').fill('//outside');
  await save();
  await expect(editor.getByText('跳转路径必须以单个 / 开头')).toBeVisible();
  await expect(value('1.1')).toBeFocused();
  await value('1.1').fill('/tasks');
  await editor.getByText('新增子参数 1', { exact: true }).click();
  await key('1.2').fill('name');
  await value('1.2').fill('TASK');
  await save();
  await expect(key('1.2')).toBeFocused();
  await expect(value('1.1')).toHaveValue('/tasks');
  await key('1.2').fill('target');
  await saveDraft();
  await row('notice-config').getByText('编辑', { exact: true }).click();
  await expect(key('1')).toHaveValue('actionPayload');
  await expect(value('1.1')).toHaveValue('/tasks');
  await expect(value('1.2')).toHaveValue('TASK');
  await expect(key('2')).toHaveCount(0);
});

async function smsTemplate(page: Page, region: '大陆' | '香港') {
  const { main, row, editor, save, saveDraft } = await templateList(page);
  const select = (field: RegExp, value: string) => choose(page, editor.getByRole('combobox', { name: field }), value);
  await main.getByText('新增模板', { exact: true }).click();
  await select(/快速预设/, (region === '大陆' ? '' : '香港') + '验证码短信 · verification.sms-code-requested');
  const code = region === '大陆' ? 'verification_sms_code' : 'verification_sms_code_hk';
  await expect(editor.getByLabel('模板编码')).toHaveValue(code);
  const reopen = async () => {
    await saveDraft();
    await row(code).getByText('编辑', { exact: true }).click();
    await expect(editor.getByLabel('模板编码')).toHaveValue(code);
  };
  const channel = editor.getByRole('combobox', { name: /渠道/ });
  const onlyInbox = async () => {
    await channel.press('ArrowDown');
    const menu = page.locator('.ant-select-dropdown:visible');
    await menu.getByTitle('站内信', { exact: true }).click();
    await menu.getByTitle('短信', { exact: true }).click();
    await channel.press('Escape');
    await expect(editor.getByRole('combobox', { name: /短信区域/ })).toHaveCount(0);
  };
  const keys = editor.getByRole('textbox', { name: /^配置 Payload键 \d+$/ });
  return { editor, save, select, reopen, onlyInbox, keys };
}

test('大陆短信由模板码改为直发仍归属大陆，签名保留，模板 ID 和参数不再提交', async ({ consolePage: page }) => {
  const { editor, save, select, reopen, keys } = await smsTemplate(page, '大陆');
  const id = editor.getByLabel('供应商模板 ID');
  const signature = editor.getByLabel('短信签名 signName');
  await save();
  await expect(editor.getByText('请填写供应商模板 ID', { exact: true })).toBeVisible();
  await expect(editor.getByText('请填写短信签名', { exact: true })).toBeVisible();
  await expect(id).toBeFocused();
  await id.fill('SMS_123456');
  await save();
  await expect(signature).toBeFocused();
  await signature.fill('演示通知');
  await reopen();
  await expect(id).toHaveValue('SMS_123456');
  await expect(signature).toHaveValue('演示通知');
  await expect(keys).toHaveCount(1);
  await expect(keys).toHaveValue('providerParameterKeys');
  const parameter = editor.getByRole('textbox', { name: '配置 Payload值 1.1', exact: true });
  await expect(parameter).toHaveValue('code');
  await select(/短信发送模式/, '直发正文 (DIRECT_CONTENT)');
  await expect(editor).toContainText('保存时将移除 providerParameterKeys');
  await select(/短信发送模式/, '供应商模板码 (TEMPLATE_CODE)');
  await expect(parameter).toHaveValue('code');
  await expect(id).toHaveValue('SMS_123456');
  await expect(editor).not.toContainText('保存时将移除');
  await select(/短信发送模式/, '直发正文 (DIRECT_CONTENT)');
  await reopen();
  await expect(editor).toContainText('中国大陆', { timeout: 3000 });
  await expect(editor).toContainText('直发正文 (DIRECT_CONTENT)');
  await expect(signature).toHaveValue('演示通知');
  await expect(editor.getByLabel('国际发件人 From')).toHaveCount(0);
  await expect(id).toHaveCount(0);
  await expect(editor).not.toContainText('封装通道');
  await expect(keys).toHaveCount(0);
  await select(/短信发送模式/, '供应商模板码 (TEMPLATE_CODE)');
  await expect(id).toHaveValue('');
  await save();
  await expect(id).toBeFocused();
});

test('香港短信预设锁定直发，切换到站内信后重开不再携带短信专用配置', async ({ consolePage: page }) => {
  const { editor, select, reopen, onlyInbox, keys } = await smsTemplate(page, '香港');
  const from = editor.getByLabel('国际发件人 From');
  await expect(editor.getByRole('combobox', { name: /短信发送模式/ })).toBeDisabled();
  await expect(editor.getByLabel('供应商模板 ID')).toHaveCount(0);
  await select(/国际短信类型/, '通知 (NOTIFY)');
  await from.fill('MockTeam');
  await reopen();
  await expect(from).toHaveValue('MockTeam');
  await expect(editor).toContainText('通知 (NOTIFY)');
  await onlyInbox();
  await reopen();
  await expect(editor.getByRole('combobox', { name: /短信区域/ })).toHaveCount(0);
  await expect(keys).toHaveCount(0, { timeout: 3000 });
  await expect(editor.getByLabel('正文模板')).toHaveValue(/code/);
});

test('大陆供应商模板改为纯站内信，重开再选短信时没有旧供应商模板 ID 或签名', async ({ consolePage: page }) => {
  const { editor, reopen, onlyInbox, keys } = await smsTemplate(page, '大陆');
  await editor.getByLabel('供应商模板 ID').fill('SMS_700000');
  await editor.getByLabel('短信签名 signName').fill('通知中心');
  await reopen();
  await onlyInbox();
  await reopen();
  const channel = editor.getByRole('combobox', { name: /渠道/ });
  await channel.press('ArrowDown');
  await page.locator('.ant-select-dropdown:visible').getByTitle('短信', { exact: true }).click();
  await channel.press('Escape');
  await expect(editor.getByLabel('供应商模板 ID')).toHaveValue('', { timeout: 3000 });
  await expect(editor.getByLabel('短信签名 signName')).toHaveValue('');
  await expect(keys).toHaveCount(0);
});

test('模板草稿拒绝非法配置及与渠道不符的内容，失败的修改不替换现有草稿', async () => {
  const templates: Record<string, unknown>[] = [];
  const catalog = createNotificationTemplates(
    '10',
    () => templates,
    () => '2001'
  );
  const body = {
    templateCode: 'notice-action',
    channels: ['INBOX'],
    configPayload: '{"actionPayload":{"path":"/tasks"}}'
  };
  const item = await catalog.save(body, '20');
  for (const configPayload of [
    '[',
    '[]',
    '{"x":null}',
    '{"signName":"SMS"}',
    '{"email":{}}',
    '{"actionPayload":{"path":"//outside"}}'
  ]) {
    await expect(catalog.save({ ...body, configPayload }, '20', item)).rejects.toMatchObject({
      code: 'NOTIFICATION_TEMPLATE_CONFIG_INVALID'
    });
  }
  await expect(catalog.save({ ...body, channels: ['SMS'] }, '20', item)).rejects.toMatchObject({
    code: 'NOTIFICATION_TEMPLATE_CONFIG_INVALID'
  });
  await expect(catalog.save({ ...body, providerTemplateId: 'OLD' }, '20', item)).rejects.toMatchObject({
    code: 'NOTIFICATION_TEMPLATE_CONFIG_INVALID'
  });
  expect(catalog.scoped('20')).toEqual([
    expect.objectContaining({ configPayload: body.configPayload, versionNo: '0' })
  ]);
});

test('香港模板转为大陆后只在专用输入框修改签名，重复配置定位到冲突行且保留自定义参数', async ({
  consolePage: page
}) => {
  const { editor, select, reopen, save, keys } = await smsTemplate(page, '香港');
  await expect(keys).toHaveCount(0);
  await select(/国际短信类型/, '通知 (NOTIFY)');
  await editor.getByLabel('国际发件人 From').fill('MockTeam');
  await reopen();
  await expect(keys).toHaveCount(0);
  await select(/短信区域/, '中国大陆');
  await select(/语言/, '简体中文 (zh-CN)');
  await expect(editor.getByLabel('国际发件人 From')).toHaveCount(0);
  await editor.getByLabel('供应商模板 ID').fill('SMS_900100');
  const signature = editor.getByLabel('短信签名 signName');
  await signature.fill('演示团队');
  await reopen();
  await expect(signature).toHaveValue('演示团队');
  await expect(keys).toHaveCount(1);
  await expect(keys).toHaveValue('providerParameterKeys');
  await editor.getByRole('button', { name: '新增配置项' }).click();
  const conflict = editor.getByLabel('配置 Payload键 2', { exact: true });
  await conflict.fill('signName');
  await editor.getByLabel('配置 Payload值 2', { exact: true }).fill('重复输入');
  await save();
  await expect(editor).toContainText('请在短信渠道中设置 signName');
  await expect(conflict).toBeFocused();
  await expect(signature).toHaveValue('演示团队');
  await conflict.fill('email');
  await save();
  await expect(editor).toContainText('请在邮件配置中设置 email');
  await expect(conflict).toBeFocused();
  await editor.getByRole('button', { name: '删除配置 Payload 2', exact: true }).click();
  await signature.fill('通知团队');
  await reopen();
  await expect(signature).toHaveValue('通知团队');
  await expect(editor.getByLabel('配置 Payload值 1.1', { exact: true })).toHaveValue('code');
  await expect(keys).toHaveCount(1);
});

test('供应商参数名重复或留空时定位到数组项，按自定义顺序保存并可删除配置恢复默认', async ({ consolePage: page }) => {
  const { editor, save, reopen, keys } = await smsTemplate(page, '大陆');
  await editor.getByLabel('供应商模板 ID').fill('SMS_510400');
  await editor.getByLabel('短信签名 signName').fill('参数核对');
  await editor.getByLabel('正文模板').fill('任务 {{task}} 的验证码 {{code}}');
  const add = editor.getByRole('button', { name: '新增数组项 1', exact: true });
  const parameter = (n: number) => editor.getByRole('textbox', { name: '配置 Payload值 1.' + n, exact: true });
  await expect(keys).toHaveValue('providerParameterKeys');
  await add.click();
  await parameter(2).fill('  ');
  await save();
  await expect(editor).toContainText('供应商参数名不能为空');
  await expect(parameter(2)).toBeFocused();
  await expect(parameter(1)).toHaveValue('code');
  await parameter(2).fill('code');
  await save();
  await expect(editor).toContainText('供应商参数名不能重复');
  await expect(parameter(2)).toBeFocused();
  await parameter(2).fill('task');
  await reopen();
  await expect(parameter(1)).toHaveValue('code');
  await expect(parameter(2)).toHaveValue('task');
  await editor.getByRole('button', { name: '删除配置 Payload 1', exact: true }).click();
  await expect(keys).toHaveCount(0);
  await reopen();
  await expect(parameter(1)).toHaveValue('task');
  await expect(parameter(2)).toHaveValue('code');
});

test('短信临时切换保留两地草稿，保存后只保留当前区域的配置', async ({ consolePage: page }) => {
  const { editor, select, reopen, keys } = await smsTemplate(page, '大陆');
  const id = editor.getByLabel('供应商模板 ID');
  const sign = editor.getByLabel('短信签名 signName');
  const from = editor.getByLabel('国际发件人 From');
  const region = (value: string) => select(/短信区域/, value);
  const mode = editor.getByRole('combobox', { name: /短信发送模式/ });
  await id.fill('SMS_CN_LINK');
  await sign.fill('提醒服务');
  await region('香港');
  await expect(mode).toBeDisabled();
  await expect(editor).toContainText('直发正文 (DIRECT_CONTENT)');
  await select(/国际短信类型/, '通知 (NOTIFY)');
  await from.fill('Reminder');
  await region('中国大陆');
  await expect(mode).toBeEnabled();
  await expect(id).toHaveValue('SMS_CN_LINK');
  await expect(sign).toHaveValue('提醒服务');
  await select(/短信发送模式/, '直发正文 (DIRECT_CONTENT)');
  await region('香港');
  await expect(from).toHaveValue('Reminder');
  await expect(editor).toContainText('通知 (NOTIFY)');
  await region('中国大陆');
  await expect(id).toHaveCount(0);
  await expect(sign).toHaveValue('提醒服务');
  await select(/短信发送模式/, '供应商模板码 (TEMPLATE_CODE)');
  await expect(id).toHaveValue('SMS_CN_LINK');
  await region('香港');
  await reopen();
  await expect(from).toHaveValue('Reminder');
  await expect(keys).toHaveCount(0);
  await region('中国大陆');
  await expect(id).toHaveValue('');
  await expect(sign).toHaveValue('');
});

test('应用模板跨租户发布后同步历史，租户自己的同名模板保持原版', async ({ consolePage: page }) => {
  const { main, row, editor, saveDraft } = await templateList(page);
  const app = () => choose(page, main.getByRole('combobox', { name: '消息元数据作用域' }), '当前应用');
  const templates = () => main.getByRole('tab', { name: '消息模板' }).click();
  const template = row('task-notice');
  await app();
  await template.getByText('新建下一版').click();
  await editor.getByLabel('模板名称').fill('应用任务完成提醒');
  await editor.getByLabel('正文模板').fill('应用新版任务结果');
  await saveDraft();
  await expect(template).toContainText('v2');
  await switchTenant(page, '研发租户');
  await templates();
  await expect(template).toContainText('v1');
  await app();
  await expect(template).toContainText('v2');
  await template.getByText('发布', { exact: true }).click();
  await expect(template).toContainText('已发布');
  await switchTenant(page, '演示租户');
  await templates();
  await expect(template).toContainText('v1');
  await app();
  await expect(template).toContainText('已发布');
  await template.getByText('版本历史').click();
  const drawer = page.getByRole('dialog', { name: /消息模板版本 · task-notice/ });
  await expect(drawer.getByRole('button', { name: '查看版本 2' })).toContainText('已发布');
  await drawer.getByRole('button', { name: '查看版本 1' }).click();
  await expect(drawer).toContainText('任务状态已更新');
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
});

test('应用事件规则确认停用后在另一租户可重新启用，租户规则不受影响', async ({ consolePage: page }) => {
  const { main, row } = await templateList(page);
  const rules = () => main.getByRole('tab', { name: '事件规则' }).click();
  const app = () => choose(page, main.getByRole('combobox', { name: '消息元数据作用域' }), '当前应用');
  const rule = row('任务完成提醒');
  await rules();
  await app();
  await rule.getByText('停用', { exact: true }).click();
  await page.locator('.ant-popover:visible').getByText('确定停用', { exact: true }).click();
  await expect(rule).toContainText('已停用');
  await switchTenant(page, '研发租户');
  await rules();
  await expect(rule).toContainText('已启用');
  await app();
  await expect(rule).toContainText('已停用');
  await rule.getByText('启用', { exact: true }).click();
  await expect(rule).toContainText('已启用');
  await switchTenant(page, '演示租户');
  await rules();
  await app();
  await expect(rule).toContainText('已启用');
});

test('无效变量可暂存但不能发布，预览和试发禁用，删除错误变量后才能发布', async ({ consolePage: page }) => {
  const { main, editor, row, saveDraft } = await templateList(page);
  await main.getByText('新增模板', { exact: true }).click();
  await editor.getByLabel('模板名称').fill('临时字段通知');
  await editor.getByLabel('模板编码').fill('notice-schema');
  await editor.getByLabel('正文模板').fill('任务已完成');
  await editor.getByText('新增变量', { exact: true }).click();
  await editor.getByRole('textbox', { name: '变量 Schema键 1', exact: true }).fill('remark');
  await editor.getByRole('textbox', { name: '变量 Schema值 1', exact: true }).fill('未完成的字段');
  await saveDraft();
  const template = row('notice-schema');
  const publish = template.getByText('发布', { exact: true });
  await publish.click();
  const error = '模板变量定义无效，请检查每个变量的 type 和 required。';
  await expect(main).toContainText(error);
  await expect(template).toContainText('草稿');
  await template.getByText('版本历史').click();
  const history = page.getByRole('dialog', { name: /消息模板版本 · notice-schema/ });
  await history.getByRole('button', { name: '发布', exact: true }).click();
  const confirmation = page.getByRole('dialog', { name: '确认发布' });
  const reason = confirmation.getByLabel('操作原因');
  await reason.fill('核对未完成的字段');
  await confirmation.getByRole('button', { name: '确认发布' }).click();
  await expect(confirmation.getByRole('alert')).toContainText(error);
  await expect(reason).toHaveValue('核对未完成的字段');
  await expect(reason).toBeFocused();
  await confirmation.getByText('取消', { exact: true }).click();
  const discard = page.getByRole('dialog').filter({ hasText: '放弃未提交的操作原因' });
  await discard.getByText('继续编辑').click();
  await expect(discard).toBeHidden();
  await expect(reason).toHaveValue('核对未完成的字段');
  await confirmation.getByText('取消', { exact: true }).click();
  await discard.getByText('放弃', { exact: true }).click();
  await expect(confirmation).toBeHidden();
  await expect(history.getByRole('button', { name: '发布', exact: true })).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(history).toBeHidden();
  await expect(template.getByRole('button', { name: '版本历史', exact: true })).toBeFocused();
  await expect(template).toContainText('草稿');
  await template.getByText('预览/试发').click();
  const preview = page.getByRole('dialog', { name: /模板预览\/试发/ });
  await expect(preview).toContainText('变量 remark 定义无效');
  await expect(preview.getByRole('button', { name: '服务端预览' })).toBeDisabled();
  await expect(preview.getByRole('checkbox', { name: '真实发送到测试通道' })).toBeDisabled();
  await expect(preview.locator(':focus')).toHaveCount(1);
  await page.keyboard.press('Escape');
  await expect(preview).toBeHidden();
  await template.getByText('编辑', { exact: true }).click();
  await editor.getByRole('button', { name: '删除变量 Schema 1' }).click();
  await expect(editor).toContainText('暂无变量定义');
  await saveDraft();
  await publish.click();
  await expect(template).toContainText('已发布');
  await expect(main).not.toContainText('模板变量定义无效');
});

for (const width of [390, 657, 1280]) {
  test('版本历史键盘双向翻页保留焦点和跨页选择，Esc 返回原模板 @' + width, async ({ entryPage: page }) => {
    await login(page, '研发租户');
    await platform(page);
    const { main, row } = await templateList(page);
    await page.setViewportSize({ width, height: 844 });
    if (width < 800) await expect(main.getByText('更多字段', { exact: true }).first()).toBeVisible();
    await main.locator('.ant-pagination-next:visible').click();
    const trigger = row('备份恢复通知').getByRole('button', { name: '版本历史' });
    await expect(trigger).toBeVisible();
    await trigger.press('Enter');
    const drawer = page.getByRole('dialog', { name: '消息模板版本 · task-restore' });
    const selected = drawer.getByRole('checkbox', { name: '选择版本 22 参与比较' });
    await selected.check();
    for (const [arrow, target, version] of [
      ['下一页', '2', '1'],
      ['上一页', '1', '22']
    ]) {
      await drawer.getByRole('listitem', { name: arrow, exact: true }).press('Enter');
      await expect(drawer.getByRole('button', { name: '查看版本 ' + version, exact: true })).toBeVisible();
      const current = drawer.getByRole('listitem', { name: target, exact: true });
      await expect(current).toBeFocused({ timeout: 2900 });
      await expect(current).toBeInViewport();
    }
    await expect(selected).toBeChecked();
    await page.keyboard.press('Escape');
    await expect(drawer).toBeHidden();
    await expect(trigger).toBeFocused();
    await expect(trigger).toBeInViewport();
  });
}

test('模板试发校验编号和带偏移时间，错误定位原值，修正后预览精确值，改动即清空', async ({ consolePage: page }) => {
  const { main, editor, row, saveDraft } = await templateList(page);
  await main.getByText('新增模板', { exact: true }).click();
  await editor.getByLabel('模板名称').fill('任务受理时间');
  await editor.getByLabel('模板编码').fill('typed-notice');
  await choose(page, editor.getByRole('combobox', { name: /触发定义/ }), '任务完成 (task.completed · v1)');
  await editor.getByText('插入标题 ownerId', { exact: true }).click();
  await editor.getByText('插入正文 creatorId', { exact: true }).click();
  const variable = (name: string) => editor.getByRole('textbox', { name: '变量 Schema' + name, exact: true });
  await expect(variable('键 1.1')).toHaveValue('type');
  await variable('值 1.1').fill('long_id');
  await variable('键 2').fill('acceptedAt');
  await variable('值 2.1').fill('datetime');
  await editor.getByLabel('正文模板').fill('任务已于 {{acceptedAt}} 受理');
  await saveDraft();
  await row('typed-notice').getByText('预览/试发').click();
  const dialog = page.getByRole('dialog', { name: /模板预览\/试发/ });
  const id = dialog.getByLabel('ownerId · LONG_ID');
  const time = dialog.getByLabel('acceptedAt · DATETIME');
  const preview = dialog.getByRole('button', { name: '服务端预览' });
  const result = dialog.getByRole('region', { name: '站内信预览' });
  await id.fill('9223372036854775808');
  await time.fill('2026-02-29T08:30:00+08:00');
  await preview.click();
  await expect(id).toBeFocused();
  await expect(id).toHaveValue('9223372036854775808');
  await expect(dialog).toContainText('64 位整数');
  await expect(result).toHaveCount(0);
  await id.fill('+009223372036854775807');
  await preview.click();
  await expect(time).toBeFocused();
  await expect(dialog).toContainText('时区偏移');
  await time.fill('2028-02-29T08:30:00.123400+08:00');
  await preview.click();
  await expect(result).toContainText('9223372036854775807');
  await expect(result).not.toContainText('+0092');
  await expect(result).toContainText('任务已于 2028-02-29T08:30:00.123400+08:00 受理');
  await time.fill('2028-02-29T08:30:00');
  await expect(result).toHaveCount(0);
  await preview.click();
  await expect(time).toBeFocused();
  await time.clear();
  const advanced = dialog.getByText('高级变量 JSON', { exact: true });
  const json = dialog.getByRole('textbox', { name: '高级变量 JSON' });
  await advanced.click();
  await json.fill('{"acceptedAt":"2028-02-29T08:30+18:20"}');
  await advanced.click();
  await dialog.getByLabel('真实发送到测试通道').check();
  await choose(page, dialog.getByRole('combobox', { name: '测试通道' }), '站内信');
  const send = dialog.getByRole('button', { name: '真实发送', exact: true });
  const confirm = page.getByRole('dialog', { name: '确认模板真实试发？' });
  await send.click();
  await expect(confirm).toHaveCount(0);
  await expect(json).toBeFocused();
  await expect(dialog).toContainText('变量 acceptedAt 格式不正确');
  const valid = '{"acceptedAt":"2028-02-29T08:30:00+00:00"}';
  await json.fill(valid);
  await send.click();
  await confirm.getByText('取消', { exact: true }).click();
  await expect(confirm).toBeHidden();
  await expect(send).toBeFocused();
  await expect(json).toHaveValue(valid);
  await expect(result).toHaveCount(0);
  await send.press('Enter');
  await confirm.getByText('确认发送', { exact: true }).click();
  await expect(dialog).toContainText('requestId:');
  await expect(result).toContainText('任务已于 2028-02-29T08:30Z 受理');
  await expect(result).toContainText('9223372036854775807');
});

test('模板版本号拒绝零、小数和溢出，返回同一模板后只多一个有效版本', async ({ consolePage: page }) => {
  const { row, editor, save, saveDraft } = await templateList(page);
  const template = row('task-notice');
  await template.getByText('新建下一版').click();
  const version = editor.getByRole('spinbutton', { name: '版本号' });
  await editor.getByLabel('模板名称').fill('限额告警通知');
  for (const value of ['0', '1.5', '2147483648']) {
    await version.fill(value);
    await save();
    await expect(version).toBeFocused({ timeout: 2400 });
    await expect(version).toHaveValue(value);
    await expect(editor.getByText('请输入 1 至 2147483647 的整数')).toBeInViewport();
    await expect(editor.getByLabel('模板名称')).toHaveValue('限额告警通知');
  }
  await version.fill('2');
  await saveDraft();
  await expectReadyButton(template.getByRole('button', { name: '编辑', exact: true }));
  await expect(template).toContainText('v2');
  await expect(template).toContainText('草稿');
  await expect(template.getByText('新建下一版')).toHaveCount(0);
  await template.getByText('版本历史').click();
  const history = page.getByRole('dialog', { name: /消息模板版本 · task-notice/ });
  await expect(history.getByRole('button', { name: /查看版本/ })).toHaveCount(2);
  await page.keyboard.press('Escape');
  await expect(history).toBeHidden();
  await template.getByText('发布', { exact: true }).click();
  await expect(template).toContainText('已发布');
  await template.getByText('新建下一版').click();
  await expect(version).toHaveValue('3');
});

test('模板改名后离开当前筛选，关闭动画不变成新增，焦点留在结果区域', async ({ consolePage: page }) => {
  const { main, row, editor, saveDraft } = await templateList(page);
  const keyword = main.getByRole('textbox', { name: '模板编码 / 名称' });
  await keyword.fill('任务状态通知');
  await main.getByText('查询', { exact: true }).click();
  const template = row('task-notice');
  await template.getByText('新建下一版').click();
  await editor.getByLabel('模板名称').fill('限额告警通知');
  const stable = await watchVisibleDialog(editor);
  await saveDraft();
  await stable();
  await expect(template).toHaveCount(0);
  await expect(main.getByRole('region', { name: '消息模板' })).toBeFocused({ timeout: 2400 });
  await expect(keyword).toHaveValue('任务状态通知');
  await main.getByText('重置', { exact: true }).click();
  await expect(template).toContainText('限额告警通知');
});

for (const width of [390, 1280])
  test('版本操作切到试发、详情和新建下一版，关闭均回到同一条版本操作 @' + width, async ({ consolePage: page }) => {
    await page.setViewportSize({ width, height: 810 });
    if (width < 768) await page.getByRole('button', { name: '打开导航' }).click();
    const { row, editor, saveDraft } = await templateList(page);
    const template = row('task-notice');
    const next = template.getByRole('button', { name: '新建下一版' });
    await next.click();
    await saveDraft();
    const trigger = template.getByRole('button', { name: '版本操作' });
    const history = page.getByRole('dialog', { name: '版本操作 · task-notice' });
    const published = history.locator('tr[data-row-key]:visible').filter({ hasText: '已发布' });
    const preview = page.getByRole('dialog', { name: '模板预览/试发 · task-notice v1' });
    const view = page.getByRole('dialog', { name: '消息模板详情' });
    for (const [action, dialog] of [
      ['预览/试发', preview],
      ['详情', view],
      ['新建下一版', editor]
    ] as const) {
      await trigger.click();
      await expect(published).toHaveCount(1);
      const stableHistory = await watchVisibleDialog(history);
      await published.getByText(action, { exact: true }).click();
      await expect(dialog).toBeVisible();
      if (action === '预览/试发')
        await expect(dialog.getByRole('button', { name: '关闭', exact: true }).last()).toBeFocused();
      if (width === 1280) await expect(history).toBeHidden();
      const stable = await watchVisibleDialog(dialog);
      await page.keyboard.press('Escape');
      await expect(history).toBeHidden();
      await stableHistory();
      await expect(dialog).toBeHidden();
      await stable();
      await expectReadyButton(trigger);
    }
  });
