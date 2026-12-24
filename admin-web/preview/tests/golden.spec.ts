import { expect, type Page } from '@playwright/test';
import { readFile } from 'node:fs/promises';
import { unzipSync } from 'fflate';
import { openMenu, test, choose } from './console';

async function workspace(page: Page, path = 'debug') {
  await openMenu(page, '/platform/file-parsing/' + path);
  const main = page.locator('main');
  return { main, dialog: page.getByRole('dialog').last(), rows: main.locator('tr[data-row-key]') };
}

test('工具目录按阶段筛选，新建调试会话、编辑源码、预览和下载独立结果', async ({ consolePage: page }) => {
  const { main, dialog, rows } = await workspace(page, 'tools');
  await choose(page, main.getByRole('combobox', { name: '适用阶段' }), '清洗');
  await main.getByText('查询', { exact: true }).click();
  await expect(rows).toHaveCount(1);
  await main.getByRole('button', { name: '查看 builtin.clean@1' }).click();
  await dialog.getByText('在线调试此版本').click();
  await dialog.getByText('JSON 源码', { exact: true }).first().click();
  await dialog.getByLabel('测试输入 JSON 源码').fill('{"title":"验收"}');
  await dialog.getByRole('button', { name: '执行工具' }).click();
  await dialog.getByText('预览 output.json').click();
  await expect(dialog).toContainText('"title": "验收"');
  await dialog.getByText('关闭预览').click();
  const result = page.waitForEvent('download');
  await dialog.getByText('下载 output.json').click();
  const downloaded = await result;
  expect(downloaded.suggestedFilename()).toBe('output.json');
  expect(JSON.parse(await readFile(await downloaded.path(), 'utf8'))).toEqual({ projection: { title: '验收' } });
  await dialog.getByText('刷新运行状态').click();
  await dialog.getByText('关闭', { exact: true }).click();
  await expect(dialog).toBeHidden();
  await main.getByText('重置', { exact: true }).click();
  await expect(rows).toHaveCount(8);
});

test('PDF 工具调试使用上传会话，显示并重用图片产物', async ({ consolePage: page }) => {
  const { main, dialog } = await workspace(page, 'tools');
  await main.getByRole('button', { name: '调试 pdf.render@1' }).click();
  await dialog
    .locator('input[type=file]')
    .setInputFiles({ name: 'demo.pdf', mimeType: 'application/pdf', buffer: Buffer.from('%PDF-1.4\n%demo\n%%EOF') });
  await dialog.getByRole('button', { name: '执行工具' }).click();
  await dialog.getByText('预览 page-1.png').click();
  await expect(dialog.getByRole('img', { name: 'page-1.png' })).toHaveJSProperty('naturalWidth', 720);
  await dialog.getByText('关闭预览').click();
  await dialog.getByText('用作本次输入').click();
  await expect(dialog).toContainText('page-1.png');
  await dialog.getByRole('button', { name: '执行工具' }).click();
  await expect(dialog).toContainText('再次执行工具');
});

test('示例配置下载两页 ZIP、上传并确认同一分组，再读取候选', async ({ consolePage: page }) => {
  const { main, dialog } = await workspace(page, 'requests');
  await main.getByText('新建解析', { exact: true }).click();
  await dialog.getByText('接入示例（可选）').click();
  await dialog.getByText('初始化内置示例 Profile').click();
  await expect(dialog.getByLabel('业务类型')).toHaveValue('FILE_PARSE_DEMO_BATCH');
  const download = page.waitForEvent('download');
  await dialog.getByText('下载两页参考 ZIP').click();
  const file = await download;
  const buffer = await readFile(await file.path());
  expect(Object.keys(unzipSync(buffer))).toEqual(['01.png', '02.png']);
  await dialog
    .locator('input[type=file]')
    .setInputFiles({ name: file.suggestedFilename(), mimeType: 'application/zip', buffer });
  await dialog.getByText('上传并提交解析').click();
  await expect(dialog).toContainText('WAITING_CONFIRMATION');
  await dialog.getByText('查看解析任务').click();
  const field = dialog.getByRole('combobox').first();
  await field.press('ArrowDown');
  await page.locator('.ant-select-dropdown:visible').getByTitle('20101 / parse-sample-page').click();
  await page.locator('.ant-select-dropdown:visible').getByTitle('20106 / parse-attachment').click();
  await field.press('Escape');
  await dialog.getByText('确认 checkpoint').click();
  await expect(dialog).toContainText('DOC-201-1');
  await expect(dialog).toContainText('CONFIRMED');
});

test('Golden 样本从解析来源追加两页不可变版本，应用内置比较期望', async ({ consolePage: page }) => {
  const { main, dialog } = await workspace(page);
  await main.getByText('样本库', { exact: true }).click();
  await main.getByRole('button', { name: '查看样本 doc-sample' }).click();
  await dialog.getByText('追加版本').click();
  await dialog.getByLabel('来源请求 ID').fill('101');
  await dialog.getByText('读取来源目录').click();
  await dialog.getByText('选择 ROOT document-1').click();
  await dialog.getByLabel('页 10101', { exact: true }).check();
  await dialog.getByLabel('页 10106', { exact: true }).check();
  await dialog.getByLabel('回放 10107', { exact: true }).check();
  await dialog.getByText('内置示例 Golden 参考').click();
  await expect(dialog).toContainText('2 页 · 1 个候选');
  await dialog.getByText('应用到当前草稿').click();
  await dialog.getByText('添加必需路径').click();
  const required = dialog.getByLabel('必需路径 1', { exact: true });
  await required.fill('/missing');
  await dialog.getByText('保存新版本').click();
  await expect(dialog).toContainText('期望结果缺少必需字段 /missing');
  await expect(required).toHaveValue('/missing');
  await expect(dialog.getByLabel('页 10106', { exact: true })).toBeChecked();
  await required.fill('/title');
  await dialog.getByText('保存新版本').click();
  await expect(dialog).toContainText('版本编号');
  await expect(dialog).toContainText('资料提交确认单');
  await expect(dialog).toContainText('"pages":2');
});

test('配置详情带入 Golden 准确版本，运行单个样本并检查结果', async ({ consolePage: page }) => {
  const { main, dialog, rows } = await workspace(page, 'profiles');
  await rows.first().getByText('查看', { exact: true }).click();
  await dialog.getByText('查看完整详情').click();
  await main.getByText('进入 Golden 验证').click();
  await expect(page).toHaveURL(/profileVersionId=301.*profileContentHash=[a-f0-9]{64}/);
  await expect(main).toContainText('入口默认候选版本 301');
  await main.getByRole('button', { name: '打开样例 doc-sample' }).click();
  await choose(page, main.getByRole('combobox', { name: '工作区 Golden 版本' }), 'Golden v1');
  await main.getByText('运行此样本', { exact: true }).click();
  await expect(dialog).toContainText('版本 301');
  await dialog.getByText('提交评估').click();
  await expect(main).toContainText('通过 1 · 差异 0');
  await expect(main).toContainText('资料提交确认单');
});

test('Golden 运行取消、续跑、切换样本、版本差异和执行诊断', async ({ consolePage: page }) => {
  const { main, dialog } = await workspace(page);
  await main.getByText('运行记录', { exact: true }).click();
  await main.getByRole('button', { name: '查看运行 6108' }).click();
  const pop = page.locator('.ant-popover:visible');
  await dialog.getByText('取消运行').click();
  await pop.getByText('继续运行').click();
  await expect(dialog).toContainText('运行中');
  await dialog.getByText('取消运行').click();
  await pop.getByText('确认取消').click();
  await expect(dialog).toContainText('已取消');
  await dialog.getByText('按原配置续跑').click();
  await expect(dialog).toContainText('6108 · 复用深度 1');
  await dialog.getByRole('button', { name: '关闭运行详情' }).click();
  await main.getByRole('button', { name: '查看运行 6105' }).click();
  await dialog.getByRole('button', { name: '查看执行项 6107' }).click();
  await main.getByText('版本差异', { exact: true }).click();
  await expect(main).toContainText('行政组');
  await expect(main).toContainText('运营组');
  await main.getByText('执行诊断', { exact: true }).click();
  await expect(main).toContainText('EXTRACT');
});

test('创建样本、编辑并取消归档，确认归档后保持历史且不再接受新版本', async ({ consolePage: page }) => {
  const { main, dialog } = await workspace(page);
  await main.getByText('样本库', { exact: true }).click();
  await main.getByText('新建样本').click();
  await expect(dialog.getByRole('button', { name: '创建样本' })).toBeDisabled();
  await dialog.getByLabel('样本编码').fill('doc-check');
  await dialog.getByLabel('样本说明').fill('待核对');
  await dialog.getByText('创建样本').click();
  const detail = page.getByRole('dialog', { name: '样本详情 · doc-check' });
  await expect(detail).toContainText('尚无 Golden 版本');
  await detail.getByText('编辑样本').click();
  await dialog.getByLabel('样本说明').fill('已核对');
  await dialog.getByText('保存样本').click();
  await expect(detail).toContainText('已核对');
  const pop = page.locator('.ant-popover:visible');
  await detail.getByText('归档样本').click();
  await pop.getByText('取消', { exact: true }).click();
  await expect(detail).toContainText('可使用');
  await detail.getByText('归档样本').click();
  await pop.getByText('确认归档', { exact: true }).click();
  await expect(detail).toContainText('已归档');
  for (const label of ['编辑样本', '归档样本', '追加版本'])
    await expect(detail.getByRole('button', { name: label })).toBeDisabled();
  await detail.getByRole('button', { name: '关闭' }).last().click();
  await main.getByRole('button', { name: '刷新样本列表' }).click();
  const row = main.getByRole('row').filter({ hasText: 'doc-check' });
  await expect(row).toContainText('已归档');
  await expect(row).toContainText('已核对');
});
