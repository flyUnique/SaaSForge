import { expect, type Locator, type Page } from '@playwright/test';
import { readFile } from 'node:fs/promises';
import { zipSync } from 'fflate';
import { openMenu, test, choose, mockClipboard, expectReadyButton } from './console';
import { holdRequest, interrupt } from './mockTransport';
import { localToolSchema } from '../mocks/parseToolSchema';

async function catalog(page: Page) {
  await openMenu(page, '/platform/file-parsing/tools');
  const main = page.locator('main');
  const dialog = page.getByRole('dialog').last();
  async function debug(code: string) {
    await main.getByRole('button', { name: '调试 ' + code + '@1', exact: true }).click();
    await expect(dialog).toContainText('在线调试：' + code + '@1');
    return dialog;
  }
  return { main, dialog, debug, rows: main.locator('tr[data-row-key]:visible') };
}

async function edit(dialog: Locator, label: string, value: unknown) {
  const field = dialog.getByLabel(label + ' JSON 源码', { exact: true });
  const details = dialog.getByRole('region', { name: label, exact: true }).locator('details');
  await expect(details).toBeVisible();
  if ((await details.getAttribute('open')) === null) await details.locator('summary').click();
  await field.fill(typeof value === 'string' ? value : JSON.stringify(value));
}

const pdf = { name: 'demo.pdf', mimeType: 'application/pdf', buffer: Buffer.from('%PDF-1.4\n%demo\n%%EOF') };
async function upload(dialog: Locator, file = pdf) {
  await dialog.locator('input[type=file]').setInputFiles(file);
  await expect(dialog).toContainText(file.name + ' · ' + file.buffer.length + ' 字节 · 已上传');
}

async function execute(dialog: Locator, key: string) {
  await dialog.getByRole('button', { name: '执行工具' }).click();
  const output = dialog.getByLabel('工具 JSON 输出');
  await expect(output).toContainText('"' + key + '"');
  return JSON.parse(await output.innerText());
}

test('工具目录切换页大小、翻页、组合筛选、重置和详情字段收展', async ({ consolePage: page }) => {
  const { main, rows, dialog } = await catalog(page);
  await expect(rows).toHaveCount(17);
  await main.locator('.ant-pagination-options .ant-select-selector').click();
  await page.locator('.ant-select-dropdown:visible .ant-select-item-option').filter({ hasText: /^10\s/ }).click();
  await expect(rows).toHaveCount(10);
  await main.locator('.ant-pagination-next').click();
  await expect(rows).toHaveCount(7);
  await choose(page, main.getByRole('combobox', { name: '所需依赖' }), 'OCR 引擎');
  await main.getByRole('button', { name: '查询', exact: true }).click();
  await expect(rows).toHaveCount(2);
  await expect(rows.filter({ hasText: '版面内容抽取' })).toHaveCount(1);
  const trigger = main.getByRole('button', { name: '查看 document.ocr-extract@1' });
  await trigger.click();
  await expect(dialog).toContainText('需要绑定原生执行目标');
  const fields = dialog.getByRole('region', { name: '参数字段' });
  await expect(fields).toContainText('executionProfile');
  await fields.getByRole('button', { name: '收起 根节点 字段' }).click();
  await expect(fields.getByText('executionProfile', { exact: true })).toBeHidden();
  await fields.getByRole('button', { name: '展开 根节点 字段' }).click();
  await dialog.getByText('原始参数 Schema').click();
  await expect(dialog.locator('pre')).toContainText('executionProfile');
  for (const [tab, content] of [
    ['输入', 'page'],
    ['输出', 'candidate'],
    ['运行约束', 'OCR_RAW']
  ]) {
    await dialog.getByRole('tab', { name: tab, exact: true }).click();
    await expect(dialog.getByRole('tabpanel', { name: tab })).toContainText(content);
  }
  await page.keyboard.press('Escape');
  await expect(trigger).toBeFocused();
  await choose(page, main.getByRole('combobox', { name: '适用阶段' }), '清洗');
  await main.getByRole('button', { name: '查询', exact: true }).click();
  await expect(main).toContainText('当前筛选没有匹配的工具');
  await main.getByRole('button', { name: '重置', exact: true }).click();
  await expect(main).toContainText('共 17 条');
});

test('工具目录按阶段筛选，从详情新建调试会话、修正输入、预览和下载清洗结果', async ({ consolePage: page }) => {
  const { main, dialog, rows } = await catalog(page);
  await choose(page, main.getByRole('combobox', { name: '适用阶段' }), '清洗');
  await main.getByRole('button', { name: '查询', exact: true }).click();
  await expect(rows).toHaveCount(2);
  await main.getByRole('button', { name: '查看 builtin.clean@1' }).click();
  await dialog.getByText('在线调试此版本').click();
  await dialog.getByRole('button', { name: '执行工具' }).click();
  await expect(dialog).toContainText('candidate');
  const amount = '900719925474099312345';
  const rate = '0.12345678901234567890123456789';
  await edit(dialog, '测试输入', '{"candidate":{"title":"  验收  ","amount":' + amount + ',"rate":' + rate + '}}');
  await edit(dialog, '工具参数', { rules: { version: 'v1', trim: true } });
  const output = await execute(dialog, 'projection');
  expect(output.projection.candidates[0].value.title).toBe('验收');
  await expect(dialog.getByLabel('工具 JSON 输出')).toContainText(amount);
  await expect(dialog.getByLabel('工具 JSON 输出')).toContainText(rate);
  await dialog.getByText('预览 output.json').click();
  await expect(dialog).toContainText('"title": "验收"');
  await dialog.getByText('关闭预览').click();
  const result = page.waitForEvent('download');
  await dialog.getByText('下载 output.json').click();
  const downloaded = await result;
  expect(downloaded.suggestedFilename()).toBe('output.json');
  const saved = await readFile(await downloaded.path(), 'utf8');
  expect(saved).toContain(amount);
  expect(saved).toContain(rate);
  expect(JSON.parse(saved)).toEqual(output);
  await dialog.getByText('刷新运行状态').click();
  await dialog.getByText('关闭', { exact: true }).click();
  await expect(dialog).toBeHidden();
});

test('OCR 授权目标翻页和跨页保留，执行后按编号回查、刷新并关闭', async ({ consolePage: page }) => {
  const { debug } = await catalog(page);
  const dialog = await debug('document.ocr-extract');
  await upload(dialog);
  const submit = dialog.getByRole('button', { name: '执行工具' });
  await expect(submit).toBeDisabled();
  await expect(dialog.getByText('显式抽取定义')).toHaveCount(0);
  const prev = dialog.getByRole('button', { name: '上一页目标' });
  const next = dialog.getByRole('button', { name: '下一页目标' });
  await expect(prev).toBeDisabled();
  await next.click();
  await expect(next).toBeDisabled();
  await expectReadyButton(prev);
  const label = 'ocr-document-21 · 1 · demo-ocr';
  await choose(page, dialog.getByRole('combobox', { name: 'OCR 授权目标' }), label, 'ocr-document-21');
  await prev.press('Enter');
  await expectReadyButton(next);
  await expect(dialog.getByTitle(label)).toBeVisible();
  await submit.click();
  await expect(dialog).toContainText('正在轮询此运行');
  await expect(submit).toBeDisabled();
  await expect(dialog.getByLabel('工具 JSON 输出')).toContainText('nativeRecognitionId');
  const previous = await runId(dialog);
  const copy = await mockClipboard(page);
  await copy(dialog, '复制运行编号', previous);
  await dialog.getByText('预览 ocr-raw.json').click();
  await expect(dialog).toContainText('ocr-document-21');
  await dialog.getByText('关闭预览').click();
  await dialog.getByText('关闭', { exact: true }).click();
  await expect(dialog).toBeHidden();
  await debug('document.ai-extract');
  const lookup = dialog.getByLabel('继续查看运行编号');
  const read = dialog.getByRole('button', { name: '继续查看运行' });
  await lookup.fill('000');
  await expect(read).toBeDisabled();
  await lookup.fill(previous);
  await read.click();
  await expect(dialog.getByLabel('历史运行 JSON 输出')).toContainText('nativeRecognitionId');
  await dialog.getByText('刷新历史运行').click();
  await expect(dialog).toContainText('历史来源工具：document.ocr-extract@1');
  await expect(dialog.getByLabel('工具 JSON 输出', { exact: true })).toHaveCount(0);
});

test('AI 授权目标读取共享用例，变量校验可修正，模型停用后不能再次选择', async ({ consolePage: page }) => {
  const { main, debug } = await catalog(page);
  const dialog = await debug('document.ai-extract');
  await page.setViewportSize({ width: 650, height: 790 });
  await upload(dialog);
  await expect(dialog.getByText('显式抽取定义')).toBeVisible();
  const picker = dialog.getByRole('combobox', { name: 'AI 授权目标' });
  await choose(page, picker, 'document-summary · 1');
  await expect(dialog.getByLabel('模板变量编辑方式')).toBeVisible();
  await edit(dialog, '模板变量', { page: 1 });
  await dialog.getByRole('button', { name: '执行工具' }).click();
  await expect(dialog.getByText(/保留变量/)).toBeInViewport();
  const feedback = dialog.getByRole('group', { name: '工具调试反馈' });
  await expect(feedback).toBeFocused();
  await edit(dialog, '模板变量', {});
  await edit(dialog, '输出结构', { type: 'object', properties: { summary: { type: 'string' } } });
  const output = await execute(dialog, 'nativeInvocationId');
  expect(output.candidate.summary).toContain('资料提交确认单');
  await expect(dialog.getByText('当前工具运行', { exact: true })).toBeFocused();
  await expect(dialog.getByText('当前工具运行', { exact: true })).toBeInViewport();
  await dialog.getByText('关闭', { exact: true }).click();
  await page.setViewportSize({ width: 1366, height: 900 });
  await openMenu(page, '/platform/ai/models');
  await main.getByRole('button', { name: '停用 structured' }).click();
  await page.getByText('确认停用').click();
  await expect(main.getByRole('button', { name: '启用 structured' })).toBeVisible();
  await openMenu(page, '/platform/file-parsing/tools');
  await debug('document.ai-extract');
  await expect(picker).toBeEnabled();
  await picker.press('ArrowDown');
  await expect(page.locator('.ant-select-dropdown:visible')).toContainText('暂无有权使用的目标');
});

async function runId(dialog: Locator) {
  const id = (await dialog.locator('.ant-descriptions-item-content').first().innerText()).trim();
  expect(id).toMatch(/^[1-9]\d*$/);
  return id;
}

async function closeTool(dialog: Locator) {
  await dialog.getByText('关闭', { exact: true }).click();
  await expect(dialog).toBeHidden();
}

test('PDF 页码校验、离开保护，跨工具复用渲染图片、裁剪、缩放并预览', async ({ consolePage: page }) => {
  const { debug } = await catalog(page);
  const dialog = await debug('pdf.render');
  await upload(dialog);
  await edit(dialog, '文件输入选项', { pageIndex: 2 });
  await dialog.getByRole('button', { name: '执行工具' }).click();
  await expect(dialog).toContainText('演示 PDF 仅包含两页');
  await dialog.getByText('关闭', { exact: true }).click();
  await page.getByText('继续编辑', { exact: true }).click();
  await expect(dialog.getByLabel('文件输入选项 JSON 源码')).toHaveValue(/"pageIndex":\s*2/);
  await edit(dialog, '文件输入选项', { pageIndex: 0 });
  await execute(dialog, 'artifact');
  const renderId = await runId(dialog);
  await dialog.getByText('预览 page-1.png').click();
  await expect(dialog.getByRole('img', { name: 'page-1.png' })).toHaveJSProperty('naturalWidth', 720);
  await dialog.getByText('关闭预览').click();
  await expect(dialog.getByText('用作本次输入')).toHaveCount(0);
  await closeTool(dialog);

  await debug('region.crop');
  await dialog.getByLabel('继续查看运行编号').fill(renderId);
  await dialog.getByText('继续查看运行', { exact: true }).click();
  await dialog.getByText('用作本次输入').click();
  await expect(dialog).toContainText('来源运行 ' + renderId);
  await dialog.getByRole('button', { name: '执行工具' }).click();
  await expect(dialog).toContainText('请提供 rectangle');
  await edit(dialog, '工具参数', { rectangle: { x: 0, y: 0, width: 0.5, height: 1 } });
  await execute(dialog, 'artifact');
  await dialog.getByText('预览 crop.png').click();
  await expect(dialog.getByRole('img', { name: 'crop.png' })).toHaveJSProperty('naturalWidth', 360);
  await dialog.getByText('关闭预览').click();
  const download = page.waitForEvent('download');
  await dialog.getByText('下载 crop.png').click();
  const data = await readFile(await (await download).path());
  await closeTool(dialog);
  await debug('image.normalize');
  await upload(dialog, { name: 'crop.png', mimeType: 'image/png', buffer: data });
  await edit(dialog, '工具参数', { maxWidth: 90 });
  await execute(dialog, 'artifact');
  await dialog.getByText('预览 normalized.png').click();
  await expect(dialog.getByRole('img', { name: 'normalized.png' })).toHaveJSProperty('naturalWidth', 90);
  await dialog.getByText('关闭预览').click();
  await dialog.getByText('用作本次输入').click();
  await expect(dialog).toContainText('来源产物：normalized.png');
  await dialog.getByRole('button', { name: '执行工具' }).click();
  await expect(dialog).toContainText('再次执行工具');
});

test('检查 PDF 页数与原生文本，读取页面长度并抽取上传的文本内容', async ({ consolePage: page }) => {
  const { debug } = await catalog(page);
  const dialog = await debug('pdf.inspect');
  await dialog
    .locator('input[type=file]')
    .setInputFiles({ name: 'wrong.txt', mimeType: 'text/plain', buffer: Buffer.from('test') });
  await expect(dialog).toContainText('文件类型不符合此工具要求');
  await expect(dialog.getByRole('button', { name: '执行工具' })).toBeDisabled();
  await upload(dialog);
  expect((await execute(dialog, 'pageCount')).pages).toEqual([{ pageIndex: 0 }, { pageIndex: 1 }]);
  await closeTool(dialog);
  await debug('pdf.native-text');
  await upload(dialog);
  await edit(dialog, '文件输入选项', { pageIndex: 1 });
  await execute(dialog, 'textLength');
  await dialog.getByText('预览 page-2.txt').click();
  await expect(dialog).toContainText('附件清单');
  await dialog.getByText('关闭预览').click();
  await closeTool(dialog);
  const text = '资料已经复核';
  const local = { name: 'review.txt', mimeType: 'text/plain', buffer: Buffer.from(text) };
  await debug('document.inspect-page');
  await upload(dialog, local);
  expect((await execute(dialog, 'nativeTextLength')).nativeTextLength).toBe(text.length);
  await closeTool(dialog);
  await debug('document.native-extract');
  await upload(dialog, local);
  expect((await execute(dialog, 'candidate')).candidate.text).toBe(text);
});

test('ZIP 成员序号校验、失败后重试，预览、放弃修改并从任务中心核对两次运行', async ({ consolePage: page }) => {
  const { debug, rows, main } = await catalog(page);
  const dialog = await debug('zip.member');
  const zip = zipSync({ 'first.txt': Buffer.from('第一页'), 'second.txt': Buffer.from('第二页') });
  await upload(dialog, { name: 'demo.zip', mimeType: 'application/zip', buffer: Buffer.from(zip) });
  await dialog.getByRole('button', { name: '执行工具' }).click();
  await expect(dialog).toContainText('请填写 memberOrder');
  await edit(dialog, '文件输入选项', { memberOrder: 8 });
  await dialog.getByRole('button', { name: '执行工具' }).click();
  await expect(dialog.getByText('已受理', { exact: true })).toBeVisible();
  await expect(dialog).not.toContainText('TOOL_DEBUG_EXECUTION_FAILED');
  await expect(dialog.getByText('失败', { exact: true })).toBeVisible();
  await expect(dialog).toContainText('TOOL_DEBUG_EXECUTION_FAILED');
  await expect(dialog).toContainText('调试未完成，请检查输入或执行目标。');
  const failed = await runId(dialog);
  await dialog.getByText('刷新运行状态').click();
  await expect(dialog.getByLabel('工具 JSON 输出')).toHaveCount(0);
  await edit(dialog, '文件输入选项', { memberOrder: 1 });
  await execute(dialog, 'artifact');
  const succeeded = await runId(dialog);
  expect(succeeded).not.toBe(failed);
  await expect(dialog.getByText('失败', { exact: true })).toHaveCount(0);
  await dialog.getByText('预览 member-2.txt').click();
  await expect(dialog).toContainText('第二页');
  await dialog.getByText('关闭预览').click();
  await edit(dialog, '文件输入选项', { memberOrder: 0 });
  await dialog.getByText('关闭', { exact: true }).click();
  await page.getByText('放弃并关闭').click();
  await expect(dialog).toBeHidden();
  await debug('zip.member');
  await expect(dialog).not.toContainText('demo.zip');
  await expect(dialog.getByRole('button', { name: '执行工具' })).toBeDisabled();
  await dialog.getByLabel('继续查看运行编号').fill(failed);
  await dialog.getByText('继续查看运行', { exact: true }).click();
  await expect(dialog).toContainText('TOOL_DEBUG_EXECUTION_FAILED');
  await expect(dialog).toContainText('调试未完成，请检查输入或执行目标。');
  await closeTool(dialog);
  await openMenu(page, '/platform/async-jobs');
  await main.getByLabel('任务类型').fill('file-parsing.tool-debug');
  await main.getByRole('button', { name: '查询' }).click();
  await expect(rows).toHaveCount(2);
  const first = rows.filter({ hasText: failed });
  await expect(first).toContainText('失败');
  await expect(rows.filter({ hasText: succeeded })).toContainText('成功');
  await first.getByRole('button', { name: '查看' }).click();
  await expect(dialog).toContainText('FILE_PARSE_TOOL_DEBUG_RUN / ' + failed);
  await expect(dialog).toContainText('TOOL_DEBUG_EXECUTION_FAILED');
  await expect(dialog).not.toContainText('该成员序号不存在');
  await expect(dialog).toContainText('SCHEDULED');
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await rows.filter({ hasText: succeeded }).getByRole('button', { name: '查看' }).click();
  await expect(dialog).toContainText('outputArtifactId');
  await expect(dialog).toContainText('"runId": "' + succeeded + '"');
});

test('版面抽取校验规则并按锚点返回候选', async ({ consolePage: page }) => {
  const { debug, main, rows } = await catalog(page);
  const dialog = await debug('document.layout-extract');
  await upload(dialog);
  await choose(
    page,
    dialog.getByRole('combobox', { name: 'OCR 授权目标' }),
    'ocr-document-01 · 1 · demo-ocr',
    'ocr-document-01'
  );
  await expect(dialog.getByText('显式抽取定义')).toBeVisible();
  await expect(dialog.getByLabel('模板变量编辑方式')).toHaveCount(0);
  await dialog.getByRole('button', { name: '执行工具' }).click();
  await expect(dialog).toContainText('请提供 layoutRules');
  await edit(dialog, '工具参数', {
    layoutRules: {
      version: 'v2',
      fields: [
        {
          target: '/amount',
          anchor: { text: 'Total:', match: 'PREFIX' },
          direction: 'SELF',
          required: true,
          value: { selection: 'AFTER_ANCHOR', trim: true }
        }
      ]
    }
  });
  await page.setViewportSize({ width: 375, height: 780 });
  const parameters = dialog.getByRole('region', { name: '工具参数', exact: true });
  const anchor = parameters.getByLabel('工具参数值 1.1.2.1.2.1', { exact: true });
  await expect(anchor).toHaveValue('Total:');
  const outside = () =>
    parameters.evaluate((region) => {
      const { left, right } = region.getBoundingClientRect();
      return Array.from(region.querySelectorAll('input:not([type="hidden"]),button,textarea'))
        .filter((element) => {
          const rect = element.getBoundingClientRect();
          return rect.width && (rect.left < Math.max(left, 0) - 1 || rect.right > Math.min(right, innerWidth) + 1);
        })
        .map((element) => element.getAttribute('aria-label') ?? element.textContent);
    });
  await expect.poll(outside).toEqual([]);
  const remove = parameters.getByRole('button', { name: '删除工具参数 1.1.2.1.2.2' });
  await remove.click();
  await expect(parameters.getByLabel('工具参数键 1.1.2.1.2.1', { exact: true })).toBeFocused();
  await parameters.getByRole('button', { name: '新增子参数 1.1.2.1.2', exact: true }).press('Enter');
  const key = parameters.getByLabel('工具参数键 1.1.2.1.2.2', { exact: true });
  await expect(key).toBeFocused();
  await key.fill('match');
  await parameters.getByLabel('工具参数值 1.1.2.1.2.2', { exact: true }).fill('PREFIX');
  await expect(anchor).toHaveValue('Total:');
  await expect(parameters.getByLabel('工具参数 JSON 源码')).toHaveValue(
    /"anchor":\{"text":"Total:","match":"PREFIX"\}/
  );
  await expect.poll(outside).toEqual([]);
  await page.setViewportSize({ width: 1366, height: 900 });
  await edit(dialog, '输出结构', { type: 'object', properties: { amount: { type: 'number' } } });
  const fieldType = dialog.getByLabel('输出结构值 1.2.1.1', { exact: true });
  const submit = dialog.getByRole('button', { name: '执行工具' });
  await submit.click();
  await expect(dialog.getByText('已受理', { exact: true })).toBeVisible();
  await expect(submit).toBeDisabled();
  await expect(dialog).not.toContainText('TOOL_DEBUG_OUTPUT_SCHEMA_INVALID');
  await expect(dialog.getByText('失败', { exact: true })).toBeVisible();
  await expect(dialog).toContainText('TOOL_DEBUG_OUTPUT_SCHEMA_INVALID');
  await expect(dialog).toContainText('调试未完成，请检查输入或执行目标。');
  await expect(dialog.getByLabel('工具 JSON 输出')).toHaveCount(0);
  const failedId = await runId(dialog);
  await fieldType.fill('string');
  await expect(dialog.getByText('上次运行', { exact: true })).toBeVisible();
  await expect(dialog.getByLabel('输出结构 JSON 源码')).toHaveValue(/"amount":\{"type":"string"\}/);
  const output = await execute(dialog, 'nativeRecognitionId');
  expect(output.candidate).toEqual({ amount: '123.45' });
  const succeeded = await runId(dialog);
  expect(succeeded).not.toBe(failedId);
  await expect(dialog.getByText('当前工具运行', { exact: true })).toBeFocused();
  await expect(dialog).not.toContainText('TOOL_DEBUG_OUTPUT_SCHEMA_INVALID');
  await dialog.getByLabel('继续查看运行编号').fill(failedId);
  await dialog.getByText('继续查看运行', { exact: true }).click();
  await expect(dialog).toContainText('TOOL_DEBUG_OUTPUT_SCHEMA_INVALID');
  await expect(dialog.getByLabel('历史运行 JSON 输出')).toHaveCount(0);
  await expect(dialog.getByLabel('工具 JSON 输出')).toContainText('123.45');
  await closeTool(dialog);
  await openMenu(page, '/platform/async-jobs');
  await main.getByLabel('任务类型').fill('file-parsing.tool-debug');
  await main.getByRole('button', { name: '查询' }).click();
  await expect(rows).toHaveCount(2);
  await expect(rows.filter({ hasText: succeeded })).toContainText('成功');
  const failed = rows.filter({ hasText: failedId });
  await expect(failed).toContainText('失败');
  await failed.getByRole('button', { name: '查看' }).click();
  await expect(dialog).toContainText('TOOL_DEBUG_OUTPUT_SCHEMA_INVALID');
});

test('表达式选择提供者、校验结果类型，改变变量后再次执行产生新运行', async ({ consolePage: page }) => {
  const { debug } = await catalog(page);
  const dialog = await debug('expression.eval');
  const submit = dialog.getByRole('button', { name: '执行工具' });
  const type = dialog.getByRole('combobox', { name: '表达式结果类型' });
  await type.press('ArrowDown');
  await expect(page.locator('.ant-select-dropdown:visible .ant-select-item-option-content')).toHaveText(['BOOLEAN']);
  await type.press('Escape');
  await expect(submit).toBeDisabled();
  await choose(page, dialog.getByRole('combobox', { name: '表达式提供者' }), 'AVIATOR · 1 · SAFE_V1');
  await dialog.getByLabel('表达式源码').fill('amount >= 100');
  await edit(dialog, '变量结构', { type: 'object', properties: { amount: { type: 'number' } }, required: ['amount'] });
  await submit.click();
  const feedback = dialog.getByRole('group', { name: '工具调试反馈' });
  await expect(feedback).toContainText('缺少必填字段 amount');
  await edit(dialog, '测试输入', { amount: '150' });
  await submit.click();
  await expect(feedback).toContainText('number');
  await expect(dialog.getByLabel('工具 JSON 输出')).toHaveCount(0);
  await edit(dialog, '测试输入', { amount: 150 });
  expect((await execute(dialog, 'value')).value).toBe(true);
  const before = await runId(dialog);
  await edit(dialog, '测试输入', { amount: 50 });
  await submit.click();
  await expect(dialog.getByLabel('工具 JSON 输出')).toContainText('"value": false');
  expect(await runId(dialog)).not.toBe(before);
  const expression = dialog.getByLabel('表达式源码');
  await expression.fill('amount > 9007199254740992');
  await edit(dialog, '测试输入', '{"amount":9007199254740993}');
  await submit.click();
  await expect(dialog.getByLabel('工具 JSON 输出')).toContainText('"value": true');
  await expression.fill('amount >= 0.10000000000000000002');
  await edit(dialog, '测试输入', '{"amount":0.10000000000000000001}');
  await submit.click();
  await expect(dialog.getByLabel('工具 JSON 输出')).toContainText('"value": false');
});

test('按序收集多页、候选归一化、映射字段与聚合不同输入', async ({ consolePage: page }) => {
  const { debug } = await catalog(page);
  const dialog = await debug('candidate.collect-pages');
  const candidates = [{ name: '复核' }, { count: 2 }];
  await edit(dialog, '测试输入', { candidates });
  const collection = await execute(dialog, 'extractedCandidate');
  expect(collection.extractedCandidate.pages).toEqual(candidates);
  expect(collection.sourceArtifactIds).toEqual([]);
  await closeTool(dialog);
  await debug('candidate.normalize');
  await edit(dialog, '测试输入', { candidate: { name: '  复核  ' } });
  expect((await execute(dialog, 'projection')).projection.candidates[0].value).toEqual(candidates[0]);
  await closeTool(dialog);
  await debug('builtin.map');
  await edit(dialog, '测试输入', { candidate: candidates[1] });
  await edit(dialog, '工具参数', {
    rules: { version: 'v1', fields: [{ source: '/count', target: '/number', type: 'integer' }] }
  });
  expect((await execute(dialog, 'projection')).projection.candidates[0].value).toEqual({ number: 2 });
  await closeTool(dialog);
  await debug('builtin.aggregate');
  await edit(dialog, '测试输入', { candidates });
  expect((await execute(dialog, 'projection')).projection.candidates[0].value).toEqual({ name: '复核', count: 2 });
});

test('刷新目录后核对 AI 工具三个原始 Schema，选择文件执行，再逐个预览下载并核对文件内容', async ({
  consolePage: page
}) => {
  const { main, dialog } = await catalog(page);
  await main.getByRole('button', { name: '刷新目录' }).click();
  const trigger = main.getByRole('button', { name: '查看 document.ai-extract@1' });
  await trigger.click();
  for (const name of ['输入', '输出', '参数']) {
    await dialog.getByRole('tab', { name, exact: true }).click();
    const pane = dialog.getByRole('tabpanel', { name, exact: true });
    const source = pane.getByText('原始' + name + ' Schema', { exact: true });
    await source.click();
    const value = pane.locator('pre:visible');
    await expect(value).toBeVisible();
    expect(JSON.parse(await value.innerText())).toMatchObject({ type: 'object' });
    await source.click();
    await expect(value).toHaveCount(0);
  }
  await dialog.getByRole('button', { name: '在线调试此版本' }).click();
  await expect(dialog).toContainText('在线调试：document.ai-extract@1');
  const event = page.waitForEvent('filechooser');
  await dialog.getByRole('button', { name: '选择并上传文件' }).click();
  await (await event).setFiles(pdf);
  await expect(dialog).toContainText('demo.pdf · ' + pdf.buffer.length + ' 字节 · 已上传');
  await choose(page, dialog.getByRole('combobox', { name: 'AI 授权目标' }), 'document-summary · 1');
  await edit(dialog, '输出结构', { type: 'object', properties: { summary: { type: 'string' } } });
  const output = await execute(dialog, 'nativeInvocationId');
  const expected: Record<string, unknown> = {
    'ai-raw.json': { executionProfile: { code: 'document-summary', version: '1' }, result: output.candidate },
    'candidate.json': output.candidate,
    'output.json': output
  };
  for (const [name, payload] of Object.entries(expected)) {
    const preview = dialog.getByRole('button', { name: '预览 ' + name, exact: true });
    await preview.click();
    const modal = page.getByRole('dialog', { name: '产物预览：' + name });
    await expect(modal).toBeVisible();
    expect(JSON.parse(await modal.locator('pre').innerText())).toEqual(payload);
    await expect(modal.locator(':focus')).toHaveCount(1);
    if (name === 'ai-raw.json') await page.keyboard.press('Escape');
    else await modal.getByRole('button', { name: '关闭预览' }).click();
    await expect(modal).toBeHidden();
    await expect(preview).toBeFocused();
    const pending = page.waitForEvent('download');
    await dialog.getByRole('button', { name: '下载 ' + name, exact: true }).click();
    const file = await pending;
    expect(file.suggestedFilename()).toBe(name);
    expect(JSON.parse(await readFile(await file.path(), 'utf8'))).toEqual(payload);
  }
  await closeTool(dialog);
  await expect(trigger).toBeFocused();
});

test('AI 调试的高级配置拒绝重复和额外字段，修正后才产生运行和候选', async ({ consolePage: page }) => {
  const { debug } = await catalog(page);
  const dialog = await debug('document.ai-extract');
  await upload(dialog);
  await choose(page, dialog.getByRole('combobox', { name: 'AI 授权目标' }), 'document-summary · 1');
  await edit(dialog, '输出结构', { type: 'object', properties: { summary: { type: 'string' } } });
  await dialog.getByText('高级执行配置', { exact: true }).click();
  const executeBtn = dialog.getByRole('button', { name: '执行工具' });
  await edit(dialog, '其他执行配置', { outputSchema: { type: 'string' } });
  await executeBtn.click();
  await expect(dialog.getByText('执行配置重复字段：outputSchema')).toBeInViewport();
  const feedback = dialog.getByRole('group', { name: '工具调试反馈' });
  await expect(feedback).toBeFocused();
  await executeBtn.press('Enter');
  await expect(feedback).toBeFocused();
  await edit(dialog, '其他执行配置', { extraValue: true });
  await expect(dialog).not.toContainText('执行配置重复字段：outputSchema');
  await executeBtn.click();
  await expect(feedback).toContainText('不支持的执行配置字段：extraValue');
  await expect(feedback).toBeFocused();
  await expect(feedback).toBeInViewport();
  await expect(dialog.getByLabel('工具 JSON 输出')).toHaveCount(0);
  await edit(dialog, '其他执行配置', {});
  await expect(dialog).not.toContainText('不支持的执行配置字段');
  const type = dialog.getByLabel('输出结构值 1.2.1.1', { exact: true });
  await type.fill('number');
  await executeBtn.click();
  await expect(dialog.getByText('已受理', { exact: true })).toBeVisible();
  await expect(dialog).not.toContainText('FLOW_AI_OUTPUT_SCHEMA_INVALID');
  await expect(dialog).toContainText('FLOW_AI_OUTPUT_SCHEMA_INVALID');
  await expect(dialog.getByText('失败', { exact: true })).toBeVisible();
  await expect(dialog.getByLabel('工具 JSON 输出')).toHaveCount(0);
  await type.fill('string');
  const output = await execute(dialog, 'nativeInvocationId');
  await expect(dialog).not.toContainText('FLOW_AI_OUTPUT_SCHEMA_INVALID');
  expect(output.candidate.summary).toContain('资料提交确认单');
});

test('工具执行回执丢失后查回原任务，再次执行时保留已转到历史查询的焦点', async ({ consolePage: page }) => {
  const { main, rows, debug } = await catalog(page);
  const dialog = await debug('builtin.clean');
  const submit = dialog.getByRole('button', { name: '执行工具' });
  const endpoint = /\/file-parsing\/tool-debug\/sessions\/\d+\/runs$/;
  const source = dialog.getByLabel('测试输入 JSON 源码');
  await edit(dialog, '测试输入', { candidate: { title: '  首次核对  ' } });
  await edit(dialog, '工具参数', { rules: { version: 'v1', trim: true } });
  await interrupt(page, endpoint, 'response');
  await submit.click();
  const recover = dialog.getByRole('button', { name: '查回本次运行' });
  await expect(recover).toBeVisible();
  await expect(dialog.getByRole('group', { name: '工具调试反馈' })).toBeFocused();
  await expect(dialog.getByText('提交响应尚未确认')).toBeInViewport();
  await expect(source).toBeDisabled();
  await page.keyboard.press('Escape');
  const confirm = page.getByRole('dialog', { name: '提交结果尚未确认，仍然关闭？' });
  await confirm.getByText('继续查回').click();
  await expect(confirm).toBeHidden();
  await expect(source).toHaveValue(/首次核对/);
  await recover.press('Enter');
  const output = dialog.getByLabel('工具 JSON 输出');
  await expect(output).toContainText('"首次核对"');
  await expect(dialog.getByText('当前工具运行', { exact: true })).toBeFocused();
  await expect(source).toBeEnabled();
  const first = await runId(dialog);
  await edit(dialog, '测试输入', { candidate: { title: '第二次核对' } });
  await expect(dialog.getByText('上次运行', { exact: true })).toBeVisible();
  const resume = await holdRequest(page, endpoint, 'POST');
  await submit.click();
  await expect(source).toBeDisabled();
  const lookup = dialog.getByLabel('继续查看运行编号');
  await lookup.fill(first);
  await resume();
  await expect(output).toContainText('第二次核对');
  await expect(lookup).toBeFocused();
  await expect(lookup).toHaveValue(first);
  const second = await runId(dialog);
  expect(second).not.toBe(first);
  await closeTool(dialog);
  await openMenu(page, '/platform/async-jobs');
  await main.getByLabel('任务类型').fill('file-parsing.tool-debug');
  await main.getByRole('button', { name: '查询' }).click();
  await expect(rows).toHaveCount(2);
  for (const id of [first, second]) await expect(rows.filter({ hasText: id })).toContainText('成功');
});

test('新激活的共享模板约束工具变量，输出结构中的引用限于当前文档，修正后再执行', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/ai/use-cases');
  const info = page.getByRole('dialog').last();
  const shared = page.locator('main tr[data-row-key]').filter({ hasText: 'document-summary' });
  await shared.getByText('查看').click();
  await info.getByText('编辑 App 共享').click();
  await info.getByText('新建共享草稿').click();
  await info.locator('#variableSchemaJson').fill(
    JSON.stringify({
      type: 'object',
      properties: {
        page: { type: 'object' },
        outputSchema: { type: 'object' },
        region: { type: 'string', enum: ['华北', '华南'] }
      },
      required: ['page', 'outputSchema', 'region'],
      additionalProperties: false
    })
  );
  await info.getByText('保存草稿', { exact: true }).click();
  await info.getByText('激活草稿').click();
  await expect(info).toContainText('新建共享草稿');
  await page.keyboard.press('Escape');
  await expect(info).toBeHidden();
  const { debug } = await catalog(page);
  const dialog = await debug('document.ai-extract');
  await upload(dialog);
  const picker = dialog.getByRole('combobox', { name: 'AI 授权目标' });
  await choose(page, picker, 'document-summary · 3');
  const alert = dialog.getByRole('group', { name: '工具调试反馈' });
  const submit = dialog.getByRole('button', { name: '执行工具' });
  const result = dialog.getByLabel('工具 JSON 输出');
  await submit.click();
  await expect(alert).toContainText('region');
  await expect(alert).toBeFocused();
  await expect(result).toHaveCount(0);
  await edit(dialog, '模板变量', { region: '华中' });
  await submit.click();
  await expect(alert).toContainText('枚举');
  await edit(dialog, '模板变量', { region: '华南', extra: '未知' });
  await submit.click();
  await expect(alert).toContainText('extra');
  await dialog.getByRole('button', { name: '删除模板变量 1.2', exact: true }).click();
  await expect(dialog.getByLabel('模板变量键 1.1')).toBeFocused();
  await expect(dialog.getByLabel('模板变量 JSON 源码')).toHaveValue('{"region":"华南"}');
  const structure = {
    type: 'object',
    properties: { summary: { $ref: 'https://example.invalid/summary' } },
    $defs: { title: { type: 'string' } }
  };
  await edit(dialog, '输出结构', structure);
  const ref = dialog.getByLabel('输出结构值 1.2.1.1', { exact: true });
  for (const pointer of ['https://example.invalid/summary', '#/$defs/missing', '#']) {
    await ref.fill(pointer);
    await submit.click();
    await expect(alert).toContainText('输出结构');
    await expect(alert).toBeFocused();
    await expect(result).toHaveCount(0);
    await expect(ref).toHaveValue(pointer);
  }
  await ref.fill('#/$defs/title');
  const output = await execute(dialog, 'nativeInvocationId');
  expect(Object.keys(output.candidate)).toEqual(['summary']);
  expect(output.candidate.summary).toContain('资料提交确认单');
});

test('工具变量约束和输出结构只解析 Schema 位置，允许本地锚点和共享子结构', () => {
  const title = { type: 'string', $anchor: 'title' };
  const schema = {
    $schema: 'https://json-schema.org/draft/2020-12/schema',
    $defs: { 'a/b': title },
    properties: { title: { $ref: '#/$defs/a~1b' }, summary: { $ref: '#title' } },
    additionalProperties: false,
    default: { $ref: '普通数据' },
    examples: [{ $ref: 'https://example.invalid/sample' }]
  };
  const verify = (input: unknown) => localToolSchema(input, '输出结构');
  expect(verify(schema)).toEqual(schema);
  for (const invalid of [
    { $ref: '#/default', default: { type: 'string' } },
    { $id: 'https://example.invalid/root' },
    { $defs: { first: title, second: { $dynamicAnchor: 'title' } } },
    { allOf: [{ if: { contains: { $dynamicRef: 'other.json' } } }] },
    { $defs: { a: { $ref: '#/$defs/b' }, b: { $ref: '#/$defs/a' } } },
    { properties: { name: { $ref: '#bad%ZZ' } } },
    { properties: [] },
    { oneOf: {} }
  ])
    expect(() => verify(invalid)).toThrow(/输出结构/);
  const nested = (count: number) => Array.from({ length: count }).reduce<object>((child) => ({ items: child }), {});
  expect(verify(nested(64))).toBeDefined();
  expect(() => verify(nested(65))).toThrow(/输出结构/);
});

test('文件调试 15 分钟到期后保留页码，查回原任务不重新执行，新提交必须重新上传', async ({ consolePage: page }) => {
  const { debug } = await catalog(page);
  const dialog = await debug('pdf.render');
  const start = Date.now();
  await page.clock.setFixedTime(start);
  await upload(dialog);
  await edit(dialog, '文件输入选项', { pageIndex: 1 });
  const options = dialog.getByLabel('文件输入选项 JSON 源码');
  const submit = dialog.getByRole('button', { name: '执行工具' });
  await page.clock.setFixedTime(start + 899_999);
  await interrupt(page, /\/file-parsing\/tool-debug\/sessions\/\d+\/runs$/, 'response');
  await submit.click();
  const recover = dialog.getByRole('button', { name: '查回本次运行' });
  await expect(recover).toBeVisible();
  await page.clock.setFixedTime(start + 900_000);
  await recover.click();
  await expect(dialog.getByText('预览 page-2.png', { exact: true })).toBeVisible();
  await expect(recover).toBeHidden();
  const id = await runId(dialog);
  await edit(dialog, '文件输入选项', { pageIndex: 0 });
  await submit.click();
  await expect(dialog).toContainText('调试会话已过期，请重新上传文件');
  await expect(options).toHaveValue(/"pageIndex":\s*0/);
  await expect(submit).toBeDisabled();
  await expect(recover).toBeHidden();
  await expect(dialog).not.toContainText('已上传');
  await expect(dialog.getByText('预览 page-2.png', { exact: true })).toBeVisible();
  await upload(dialog, { ...pdf, name: 'again.pdf' });
  await expect(submit).toBeEnabled();
  await execute(dialog, 'artifact');
  await expect(dialog.getByText('预览 page-1.png', { exact: true })).toBeVisible();
  expect(await runId(dialog)).not.toBe(id);
});

test('从工具详情切到调试时保持抽屉内键盘焦点，最终返回实际入口', async ({ consolePage: page }) => {
  const { main } = await catalog(page);
  const panel = page.getByRole('dialog', { name: '在线调试：builtin.clean@1' });
  const fromDetail = main.getByRole('button', { name: '查看 builtin.clean@1', exact: true });
  const direct = main.getByRole('button', { name: '调试 builtin.clean@1', exact: true });
  const detail = page.getByRole('dialog', { name: '工具详情：builtin.clean@1' });
  for (const width of [1280, 390]) {
    await page.setViewportSize({ width, height: 770 });
    await fromDetail.click();
    await detail.getByRole('button', { name: '在线调试此版本' }).press('Enter');
    await expect(detail).toBeHidden();
    await expect(panel.getByRole('button', { name: '执行工具' })).toBeEnabled();
    await expect.poll(() => panel.evaluate((el) => el.contains(document.activeElement))).toBe(true);
    await page.keyboard.press('Tab');
    await expect.poll(() => panel.evaluate((el) => el.contains(document.activeElement))).toBe(true);
    await page.keyboard.press('Escape');
    await expect(panel).toBeHidden();
    await expect(fromDetail).toBeFocused();
    await direct.press('Enter');
    await expect(panel).toBeVisible();
    await expect.poll(() => panel.evaluate((el) => el.contains(document.activeElement))).toBe(true);
    await panel.getByRole('button', { name: '关闭', exact: true }).last().click();
    await expect(panel).toBeHidden();
    await expect(direct).toBeFocused();
  }
});
test('文件根类型错误指向文件输入选项，保留上传和授权目标并按重建的输出结构抽取', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 390, height: 820 });
  await page.getByRole('button', { name: '打开导航' }).click();
  const { debug } = await catalog(page);
  const dialog = await debug('document.ai-extract');
  const type = (name: string, value: string) =>
    choose(page, dialog.getByRole('combobox', { name, exact: true }), value);
  const field = (name: string) => dialog.getByLabel(name, { exact: true });
  const output = dialog.getByRole('region', { name: '输出结构', exact: true });
  const add = (path: string) => output.getByRole('button', { name: '新增子参数 ' + path, exact: true });
  const feedback = dialog.getByRole('group', { name: '工具调试反馈' });
  const run = dialog.getByRole('button', { name: '执行工具', exact: true });
  await type('文件输入选项类型 1', '数组');
  await expect(run).toBeDisabled();
  await upload(dialog);
  await type('AI 授权目标', 'document-summary · 1');
  await run.click();
  await expect(feedback).toBeFocused();
  await expect(feedback).toContainText('文件输入选项必须是 JSON 对象');
  await expect(feedback).not.toContainText('测试输入');
  await expect(dialog).not.toContainText('复制运行编号');
  await type('文件输入选项类型 1', '对象');
  await expect(feedback).toHaveCount(0);
  await expect(dialog).toContainText('demo.pdf · ' + pdf.buffer.length + ' 字节 · 已上传');
  await expect(dialog).toContainText('document-summary · 1');
  await output.locator('details summary').click();
  const raw = field('输出结构 JSON 源码');
  await output.getByRole('button', { name: '删除输出结构 1.2' }).click();
  await expect(field('输出结构键 1.1')).toBeFocused();
  await expect(raw).toHaveValue('{"type":"object"}');
  for (const [i, key] of [
    ['1', 'properties'],
    ['1.2', 'summary'],
    ['1.2.1', 'type']
  ]) {
    await add(i).click();
    const index = i === '1' ? '1.2' : i + '.1';
    const name = field('输出结构键 ' + index);
    await expect(name).toBeFocused();
    await name.fill(key);
    if (key === 'type') await field('输出结构值 ' + index).fill('string');
    else await type('输出结构类型 ' + index, '对象');
  }
  await expect(raw).toHaveValue('{"type":"object","properties":{"summary":{"type":"string"}}}');
  const result = await execute(dialog, 'nativeInvocationId');
  expect(result.candidate).toEqual({ summary: expect.stringContaining('资料提交确认单') });
  await expect(dialog.getByText('当前工具运行', { exact: true })).toBeFocused();
});
