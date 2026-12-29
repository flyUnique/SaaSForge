import { expect, type Page } from '@playwright/test';
import { test, choose, openMenu } from './console';
import { holdRequest, interrupt } from './mockTransport';
async function openDraft(page: Page) {
  await openMenu(page, '/platform/contracts');
  await page.getByRole('button', { name: '管理版本 服务协议' }).click();
  await page.getByText('新建草稿版本', { exact: true }).click();
  const editor = page.getByRole('dialog', { name: /版本工作区/ });
  await editor.getByRole('tab', { name: '签署版面' }).click();
  const refresh = () => editor.getByRole('button', { name: '刷新 PDF 预览' }).click();
  const field = editor.getByRole('button', { name: /^(最终)?签署区 OUR_SEAL$/ });
  await refresh();
  await expect(field).toBeVisible();
  await field.click();
  return { editor, refresh, field };
}
test('合同版面按实际文本匹配，多处关键词可定位第二页，缺失和错误序号都能修正', async ({ consolePage: page }) => {
  const { editor, refresh, field } = await openDraft(page);
  await choose(page, editor.getByRole('combobox', { name: '定位方式' }), '关键字');
  const keyword = editor.getByLabel('定位关键字');
  await keyword.fill('合同没有这个词');
  await refresh();
  await expect(editor).toContainText('未找到签署关键字，请检查关键字配置');
  await expect(field).toBeHidden();
  await expect(editor.getByRole('button', { name: '跳到匹配页' })).toHaveCount(0);
  await keyword.fill('我方盖章');
  const occurrence = editor.getByLabel('匹配第几处');
  await occurrence.fill('3');
  await occurrence.blur();
  await refresh();
  await expect(editor).toContainText('匹配序号超出范围，请修改“匹配第几处”');
  await occurrence.fill('2');
  await occurrence.blur();
  await refresh();
  await expect(editor).toContainText('已匹配 2 处，当前使用第 2 处');
  await expect(editor).toContainText('最终签署区：第 2 页');
  await editor.getByRole('button', { name: '跳到匹配页' }).click();
  await expect(editor.getByRole('img', { name: '关键字 OUR_SEAL 第 2 处' })).toBeVisible();
  await expect(field).toBeVisible();
  const originalX = (await field.boundingBox())!.x;
  await editor.getByLabel('X 偏移（向右）').fill('24');
  await expect.poll(async () => (await field.boundingBox())?.x).toBeGreaterThan(originalX);
  await refresh();
  await expect(editor).toContainText('最终签署区：第 2 页，x=96');
  await editor.getByRole('button', { name: '跳到匹配页' }).click();
  await expect(field).toBeVisible();
  await editor.getByText('保存草稿', { exact: true }).click();
  await editor.getByRole('button', { name: '后端校验' }).click();
  await editor.getByRole('button', { name: '发布版本' }).click();
  await expect(editor).toContainText('已发布版本只读');
});
test('合同坐标签署区越界会阻止保存，修正后重新预览可更换签署页', async ({ consolePage: page }) => {
  const { editor, refresh, field } = await openDraft(page);
  const x = editor.getByLabel('X 坐标');
  await x.fill('580');
  await refresh();
  await expect(editor).toContainText('签署区超出页面范围，请调整位置或尺寸');
  await expect(field).toBeHidden();
  await editor.getByText('保存草稿', { exact: true }).click();
  await expect(editor.getByRole('button', { name: '发布版本' })).toHaveCount(0);
  await x.fill('223');
  await refresh();
  await expect(field).toBeVisible();
  await choose(page, editor.getByRole('combobox', { name: '签署页' }), '第 2 页');
  await expect(editor.getByRole('button', { name: /第 1 页 · 0 个签署区/ })).toBeVisible();
  await expect(editor.getByRole('button', { name: /第 2 页 · 1 个签署区/ })).toBeVisible();
  await editor.getByText('保存草稿', { exact: true }).click();
  await editor.getByRole('button', { name: '后端校验' }).click();
  await expect(editor.getByRole('button', { name: '发布版本' })).toBeEnabled();
});
test('签署预览一天内可以保存，过期时保留草稿并允许重新预览', async ({ consolePage: page }) => {
  const now = Date.now();
  await page.clock.setFixedTime(now);
  const { editor, refresh } = await openDraft(page);
  const x = editor.getByLabel('X 坐标');
  const save = () => editor.getByText('保存草稿', { exact: true }).click();
  await x.fill('123');
  await refresh();
  await expect(editor).toContainText('PDF 预览已生成');
  await page.clock.setFixedTime(now + 23 * 3600000);
  await save();
  await expect(page.getByText('模板草稿已保存', { exact: true })).toBeVisible();
  await editor.getByRole('tab', { name: '签署版面' }).click();
  await x.fill('156');
  await refresh();
  await expect(editor).toContainText('PDF 预览已生成');
  await page.clock.setFixedTime(now + 48 * 3600000);
  await save();
  await expect(editor).toContainText('预览已过期，请重新生成');
  await expect(x).toHaveValue('156');
  await refresh();
  await expect(editor).toContainText('PDF 预览已生成');
  await save();
  await expect(editor).not.toContainText('预览已过期，请重新生成');
  await editor.getByRole('button', { name: '后端校验' }).click();
  await expect(editor.getByRole('button', { name: '发布版本' })).toBeEnabled();
});

test('合同版面从工作区重新预览，失败任务仅供查看，详情保留错误码和字段摘要', async ({ consolePage: page }) => {
  const { editor, refresh, field } = await openDraft(page);
  await refresh();
  await expect(field).toBeVisible();
  await choose(page, editor.getByRole('combobox', { name: '定位方式' }), '关键字');
  await editor.getByLabel('定位关键字').fill('不存在的签署锚点');
  for (let attempt = 0; attempt < 2; attempt++) {
    await refresh();
    await expect(editor).toContainText('未找到签署关键字，请检查关键字配置');
  }
  await editor.getByRole('button', { name: '关闭版本工作区' }).click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(editor).toBeHidden();
  await openMenu(page, '/platform/async-jobs');
  const main = page.locator('main');
  const type = main.getByRole('textbox', { name: '任务类型' });
  await type.fill('contract_template_preview');
  await main.getByRole('button', { name: '查询' }).click();
  const rows = main.locator('tr[data-row-key]');
  await expect(rows).toHaveCount(2);
  const failed = rows.filter({ hasText: '失败' });
  await expect(failed).toContainText('由所属模块管理');
  await expect(failed.getByRole('button', { name: '重试' })).toHaveCount(0);
  const inspect = failed.getByRole('button', { name: '查看' });
  await inspect.click();
  const detail = page.getByRole('dialog', { name: '任务详情' });
  await expect(detail).toContainText('CONTRACT_SIGN_KEYWORD_NOT_FOUND');
  await expect(detail).toContainText('CONTRACT_TEMPLATE_PREVIEW / ctpr-');
  await expect(detail).toContainText('2 次');
  await expect(detail).toContainText('"signFieldCount": 1');
  await expect(detail).toContainText('sampleDataKeys');
  await expect(detail).toContainText('customerName');
  await expect(detail).not.toContainText('演示企业');
  await expect(detail).not.toContainText('不存在的签署锚点');
  await page.keyboard.press('Escape');
  await expect(inspect).toBeFocused();
  await expect(type).toHaveValue('contract_template_preview');
  await rows.filter({ hasText: '成功' }).getByRole('button', { name: '查看' }).click();
  await expect(detail).toContainText('"pageCount": 2');
  await expect(detail).toContainText('pdfChecksum');
  await expect(detail).toContainText('contract-preview-');
  await expect(detail).not.toContainText('演示企业');
});

test('签署区缩放、恢复、定位与键盘改尺寸，删除新增区域后高级 JSON 和保存结果一致', async ({ consolePage: page }) => {
  const { editor, field, refresh } = await openDraft(page);
  const button = (name: string) => editor.getByRole('button', { name, exact: true });
  const restore = editor.getByRole('button', { name: /%，恢复原始大小$/ });
  await restore.click();
  await expect(restore).toHaveText('100%');
  const width = async () => (await field.boundingBox())!.width;
  const before = await width();
  await button('缩小').click();
  await expect.poll(width).toBeLessThan(before);
  await button('放大').click();
  await expect(restore).toHaveText('100%');
  await button('定位签署区').click();
  await expect(field).toBeFocused();
  await field.press('Shift+ArrowRight');
  await expect.poll(width).toBeGreaterThan(before);
  await button('新增坐标签署区').click();
  const fields = editor.getByRole('button', { name: /^(最终)?签署区 / });
  await expect(fields).toHaveCount(2);
  await button('删除当前签署区').click();
  await expect(fields).toHaveCount(1);
  await expect(field).toBeVisible();
  await button('高级 JSON').click();
  const json = editor.getByLabel('签署区域定义 JSON');
  await expect(json).toBeFocused();
  await expect(editor.getByRole('checkbox', { name: '高级 JSON 模式' })).toBeChecked();
  const data = JSON.parse(await json.inputValue());
  expect(data).toHaveLength(1);
  expect(data[0].fieldKey).toBe('OUR_SEAL');
  await json.fill('[');
  await editor.getByText('保存草稿', { exact: true }).click();
  await expect(json).toHaveValue('[');
  await expect(editor).toContainText(/JSON.*(格式|解析|有效|合法)/);
  await json.fill(JSON.stringify(data));
  await editor.getByRole('tab', { name: '签署版面' }).click();
  await refresh();
  await expect(field).toBeVisible();
  await editor.getByText('保存草稿', { exact: true }).click();
  await expect(button('后端校验')).toBeEnabled();
  await editor.getByText('返回版本列表', { exact: true }).click();
  await page.getByRole('button', { name: '编辑版本 3', exact: true }).click();
  await editor.getByRole('tab', { name: '签署版面' }).click();
  await button('高级 JSON').click();
  await expect(json).toBeVisible();
  expect(JSON.parse(await json.inputValue())).toEqual(data);
});

test('高级 JSON 四个输入逐项提示并聚焦，重复键和超精度样例不可带入版面，修复后保存重开', async ({
  consolePage: page
}) => {
  const { editor, refresh } = await openDraft(page);
  const button = (name: string) => editor.getByRole('button', { name, exact: true });
  const mode = editor.getByRole('checkbox', { name: '高级 JSON 模式' });
  const tab = editor.getByRole('tab', { name: '变量与样例' });
  const layout = editor.getByRole('tab', { name: '签署版面' });
  await button('高级 JSON').click();
  const apply = button('应用并返回签署版面');
  for (const [name, input, reason] of [
    ['变量 Schema JSON', '[]', '变量 Schema必须是 JSON 对象'],
    ['签署角色定义 JSON', '[{"signerKey":"A","signerKey":"B"}]', 'JSON 字段名不能重复'],
    ['签署区域定义 JSON', '[', '签署区域定义的 JSON 格式有误'],
    ['校验样例 JSON', '{"customerName":{"id":9007199254740993}}', '超出可保证的数值精度'],
    ['校验样例 JSON', '{"customerName":"测试","\\u0063ustomerName":"改写"}', 'JSON 字段名不能重复']
  ]) {
    const field = editor.getByLabel(name, { exact: true });
    const saved = await field.inputValue();
    await field.fill(input);
    if (name === '签署角色定义 JSON') await mode.click();
    else await apply.click();
    await expect(mode).toBeChecked();
    await expect(tab).toHaveAttribute('aria-selected', 'true');
    await expect(field).toBeFocused();
    await expect(field).toHaveValue(input);
    await expect(editor).toContainText(reason, { timeout: 3000 });
    await expect(field).toHaveAttribute('aria-invalid', 'true');
    await field.fill(saved);
    await expect(editor).not.toContainText(reason);
    await expect(field).not.toHaveAttribute('aria-invalid', 'true');
  }
  const sample = editor.getByLabel('校验样例 JSON');
  await sample.fill('{"customerName":"9007199254740993"}');
  await apply.click();
  await expect(layout).toHaveAttribute('aria-selected', 'true');
  await refresh();
  await editor.getByText('保存草稿', { exact: true }).click();
  await expect(button('后端校验')).toBeEnabled();
  await button('返回版本列表').click();
  await page.getByRole('button', { name: '编辑版本 3', exact: true }).click();
  await tab.click();
  await mode.check();
  await expect(sample).toBeVisible();
  expect(JSON.parse(await sample.inputValue())).toEqual({ customerName: '9007199254740993' });
});

test('只读版切到空页仍可定位选中签署区，返回原页并聚焦，但键盘不能移位', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/contracts');
  await page.setViewportSize({ width: 657, height: 989 });
  await page.getByRole('button', { name: '管理版本 服务协议' }).click();
  await page.getByRole('button', { name: '查看版本 1' }).click();
  const editor = page.getByRole('dialog', { name: /版本工作区/ });
  const locate = editor.getByRole('button', { name: '定位签署区' });
  const field = editor.getByRole('button', { name: '签署区 OUR_SEAL', exact: true });
  const second = editor.getByRole('button', { name: '第 2 页 · 0 个签署区' });
  await expect(locate).toBeDisabled();
  await editor.getByRole('button', { name: '刷新 PDF 预览' }).click();
  await expect(field).toBeVisible();
  await second.click();
  await expect(field).toBeHidden();
  await expect(second).toHaveAttribute('aria-pressed', 'true');
  await expect(locate).toBeEnabled();
  await locate.click();
  await expect(field).toBeFocused();
  await expect(field).toBeInViewport();
  await expect(second).toHaveAttribute('aria-pressed', 'false');
  const left = (await field.boundingBox())!.x;
  await field.press('ArrowRight');
  await expect.poll(async () => (await field.boundingBox())!.x).toBe(left);
  await expect(editor.getByRole('button', { name: '删除当前签署区' })).toBeDisabled();
});

test('签署区标识有误时从基础配置保存应返回版面并选中错误字段，修正后签署区下拉切换页面', async ({
  consolePage: page
}) => {
  const { editor, field, refresh } = await openDraft(page);
  const action = (name: string) => editor.getByRole('button', { name, exact: true });
  const page2 = action('第 2 页 · 0 个签署区');
  const picker = editor.getByRole('combobox', { name: '选择签署区' });
  const key = editor.getByRole('textbox', { name: '字段标识', exact: true });
  const basic = editor.getByRole('tab', { name: '基础配置' });
  const layout = editor.getByRole('tab', { name: '签署版面' });
  await page2.click();
  await action('新增坐标签署区').click();
  await key.fill('');
  await expect(key).toHaveAttribute('aria-invalid', 'true');
  await expect(editor).toContainText('请输入字段标识');
  await basic.click();
  await action('保存草稿').click();
  await expect(layout).toHaveAttribute('aria-selected', 'true');
  await expect(key).toBeFocused();
  await key.fill(' OUR_SEAL ');
  await expect(editor).toContainText('标识已存在');
  await action('保存草稿').click();
  await expect(key).toBeFocused();
  await expect(key).toHaveAttribute('aria-invalid', 'true');
  await key.fill('PAGE_TWO');
  await expect(key).toHaveAttribute('aria-invalid', 'false');
  await refresh();
  await expect(action('第 2 页 · 1 个签署区')).toHaveAttribute('aria-pressed', 'true');
  await choose(page, picker, '1 · OUR_SEAL');
  await expect(field).toBeVisible();
  await expect(key).toHaveValue('OUR_SEAL');
  await choose(page, picker, '2 · PAGE_TWO');
  await expect(key).toHaveValue('PAGE_TWO');
  await expect(action('第 2 页 · 1 个签署区')).toHaveAttribute('aria-pressed', 'true');
  await action('保存草稿').click();
  await expect(action('后端校验')).toBeEnabled();
  await editor.getByText('返回版本列表', { exact: true }).click();
  await page.getByRole('button', { name: '编辑版本 3', exact: true }).click();
  await layout.click();
  await refresh();
  await expect(field).toBeVisible();
  await choose(page, picker, '2 · PAGE_TWO');
  await expect(key).toHaveValue('PAGE_TWO');
  await expect(action('第 2 页 · 1 个签署区')).toHaveAttribute('aria-pressed', 'true');
});

test('签署版面刷新预览时保留键盘焦点，失败可直接重试，成功不抢回主动移走的焦点', async ({ consolePage: page }) => {
  const { editor, field } = await openDraft(page);
  const refresh = editor.getByRole('button', { name: '刷新 PDF 预览' });
  const status = editor.getByRole('status', { name: 'PDF 预览状态' });
  const jobs = /\/preview-jobs$/;
  await interrupt(page, jobs, 'send');
  await refresh.press('Enter');
  await expect(status).toHaveText('PDF 预览失败');
  await expect(refresh).toBeFocused({ timeout: 2200 });
  await page.keyboard.press('Enter');
  await expect(status).toHaveText('PDF 预览已生成');
  await expect(field).toBeVisible();
  await expect(refresh).toBeFocused();
  const release = await holdRequest(page, jobs, 'POST');
  const create = editor.getByRole('button', { name: '新增坐标签署区' });
  try {
    await refresh.press('Enter');
    await expect(status).toHaveText('正在生成预览…');
    await expect(refresh).toBeDisabled();
    await expect(refresh).toBeFocused({ timeout: 2200 });
    await page.keyboard.press('Enter');
    await expect(status).toHaveText('正在生成预览…');
    await create.focus();
  } finally {
    await release();
  }
  await expect(status).toHaveText('PDF 预览已生成');
  await expect(create).toBeFocused();
  await expect(refresh).toBeEnabled();
});

test('签署版面缩放到两端后仍可从原按钮按 Tab 继续，不改变按宽度适应的状态', async ({ consolePage: page }) => {
  const { editor } = await openDraft(page);
  const scale = editor.getByRole('button', { name: /%，恢复原始大小$/ });
  const smaller = editor.getByRole('button', { name: '缩小' });
  const bigger = editor.getByRole('button', { name: '放大' });
  const fit = editor.getByRole('button', { name: '适应宽度' });
  await scale.click();
  for (const [control, attempts, result, next] of [
    [smaller, 5, '50%', scale],
    [bigger, 15, '200%', fit]
  ] as const) {
    await control.focus();
    for (let i = 0; i < attempts; i++) await page.keyboard.press('Enter');
    await expect(scale).toHaveText(result);
    await expect(control).toBeDisabled();
    await expect(control).toBeFocused({ timeout: 2200 });
    await page.keyboard.press('Enter');
    await expect(scale).toHaveText(result);
    await page.keyboard.press('Tab');
    await expect(next).toBeFocused();
  }
  await page.setViewportSize({ width: 390, height: 810 });
  await fit.click();
  await expect(fit).toHaveAttribute('aria-pressed', 'true');
  await expect(smaller).toBeDisabled();
  await expect.poll(async () => parseInt((await scale.innerText()) || '0', 10)).toBeLessThan(50);
});
