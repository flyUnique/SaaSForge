import { expect, type Page } from '@playwright/test';
import { holdRead, interrupt } from './mockTransport';
import { choose, expectReadyButton, login, openMenu, platform, test } from './console';

const demo = '批量文档解析 (demo-batch-document)';
async function sources(page: Page) {
  await openMenu(page, '/platform/file-parsing/debug');
  await page.getByRole('button', { name: '生产来源诊断' }).click();
  const drawer = page.getByRole('dialog', { name: '生产来源诊断' });
  await drawer.getByRole('button', { name: '选择 Profile ' + demo }).click();
  return drawer;
}
async function replayResult(page: Page) {
  await openMenu(page, '/platform/file-parsing/debug');
  const main = page.locator('main');
  await main.getByText('运行记录', { exact: true }).click();
  await main.getByRole('button', { name: '查看运行 6105' }).click();
  await page.getByRole('button', { name: '查看执行项 6107' }).click();
  return main;
}
async function debug(page: Page) {
  const main = await replayResult(page);
  await main.getByText('执行诊断', { exact: true }).click();
  return main;
}

test('生产来源诊断按 ROOT 查不可变失败历史，预览失败证据，切换请求清除上次选择', async ({ consolePage: page }) => {
  const drawer = await sources(page);
  await drawer.getByRole('button', { name: '选择请求 102', exact: true }).click();
  const history = drawer.getByRole('button', { name: '查看 document-1 失败历史' });
  await history.click();
  await expect(history).toHaveAttribute('aria-expanded', 'true');
  await expect(drawer).toContainText('CONTENT · FORMAT_UNSUPPORTED');
  await expect(drawer).toContainText('捕获 generation 1 · attempt 1 · 可重试');
  await drawer.getByText('捕获时的身份与摘要', { exact: true }).click();
  await expect(drawer).toContainText('stage.extract');
  await drawer.getByRole('button', { name: '查看历史诊断 10208' }).click();
  await expect(drawer).toContainText('失败尝试中的值，未接受');
  const first = drawer.getByRole('button', { name: '打开诊断预览 1 VALUE' });
  await first.click();
  const preview = page.getByRole('dialog', { name: '受保护证据预览' });
  await expect(preview.getByRole('img', { name: '受保护诊断正文' })).toHaveJSProperty('naturalWidth', 720);
  await page.keyboard.press('Escape');
  await expect(preview).toBeHidden();
  await expect(first).toBeFocused();
  await drawer.getByRole('button', { name: '关闭失败历史' }).click();
  await expect(drawer).not.toContainText('不可变失败历史');
  await expect(history).toBeFocused();
  await expect(history).toHaveAttribute('aria-expanded', 'false');
  await drawer.getByRole('button', { name: '选择请求 101', exact: true }).click();
  await history.click();
  await expect(drawer).toContainText('本页没有失败关联');
  await expect(drawer).not.toContainText('FORMAT_UNSUPPORTED');
});

test('规则回放诊断精确匹配页码、规则和原件，重置还原两页，时间线不伪造外部调用', async ({ consolePage: page }) => {
  const main = await debug(page);
  const previews = main.getByRole('button', { name: /打开诊断预览/ });
  await expect(previews).toHaveCount(2);
  const query = main.getByRole('button', { name: '查询诊断' });
  await main.getByLabel('原文件 Artifact ID').fill('10106');
  await query.click();
  await expect(previews).toHaveCount(1);
  await expect(main).toContainText('原文件 10106 · 原页索引 1');
  await main.getByLabel('精确规则路径').fill('/fields/0');
  await query.click();
  await expect(main).toContainText('没有匹配的诊断条目');
  await main.getByRole('button', { name: '重置诊断筛选' }).click();
  await expect(previews).toHaveCount(2);
  const pageIndex = main.getByLabel('原文件页索引（从 0 开始）');
  await pageIndex.fill('0');
  await query.click();
  await expect(previews).toHaveCount(1);
  await expect(main).toContainText('原文件 10101 · 原页索引 0');
  await pageIndex.fill('');
  await query.click();
  await expect(previews).toHaveCount(2);
  await expect(main).toContainText('RUN_CASE');
  await expect(main).not.toContainText('OCR_CALL');
  await expect(main.getByRole('button', { name: /查看原生 File/ })).toHaveCount(0);
});

async function configureBaseline(page: Page) {
  await openMenu(page, '/platform/file-parsing/profiles');
  const main = page.locator('main');
  await main.locator('tr[data-row-key]').filter({ hasText: '批量文档解析' }).getByText('查看', { exact: true }).click();
  await page.getByRole('dialog').getByText('查看完整详情').click();
  await main.getByText('进入 Golden 验证').click();
  await main.getByRole('button', { name: '打开样例 doc-sample' }).click();
  await choose(page, main.getByRole('combobox', { name: '工作区 Golden 版本' }), 'Golden v1');
  await main.getByText('运行此样本', { exact: true }).click();
  const form = page.getByRole('dialog');
  await choose(page, form.getByRole('combobox', { name: '评估模式' }), '解析对比（两侧可能调用 OCR/AI）');
  const submit = form.getByRole('button', { name: '提交评估' });
  await expect(submit).toBeDisabled();
  await form.getByRole('button', { name: '基线 Profile ' + demo }).click();
  await form.getByRole('button', { name: /基线 .* ID 301/ }).click();
  return { main, form, submit };
}

test('解析对比拒绝基线未引用的无关原生模板，保留版本并允许移除后重提', async ({ consolePage: page }) => {
  const { main, form, submit } = await configureBaseline(page);
  await page.setViewportSize({ width: 390, height: 820 });
  await form.getByRole('button', { name: '选择原生 AI 模板（可选）' }).click();
  await choose(page, form.getByRole('combobox', { name: '原生 AI 用例' }), 'document-summary · structured');
  const scope = form.getByRole('combobox', { name: '模板归属' });
  const app = form.getByRole('button', { name: '使用 APP 模板 7101 · 版本 1 · ACTIVE' });
  await expect(app).toBeEnabled();
  await choose(page, scope, 'TENANT 原生模板');
  await expect(app).toHaveCount(0);
  await expect(form.getByRole('button', { name: '下一页模板' })).toBeDisabled();
  await choose(page, scope, 'APP 原生模板');
  await app.click();
  const remove = form.getByRole('button', { name: '移除模板 document-summary' });
  await expect(form).toContainText('document-summary / APP / 原生模板 ID 7101');
  const collapse = form.getByRole('button', { name: '收起原生 AI 模板' });
  await expect(collapse).toHaveAttribute('aria-expanded', 'true');
  await collapse.press('Enter');
  await expect(remove).toBeHidden();
  const reopen = form.getByRole('button', { name: '选择原生 AI 模板（已选 1）' });
  await expect(reopen).toHaveAttribute('aria-expanded', 'false');
  await reopen.click();
  await expect(remove).toBeVisible();
  await expect(app).toBeVisible();
  await submit.click();
  await expect(form).toContainText('请核对解析配置使用的 AI 用例');
  await expect(form).not.toContainText('命令已冻结');
  await expect(form).not.toContainText('已受理运行');
  await expectReadyButton(submit);
  await expect(remove).toBeEnabled();
  await remove.click();
  const useCase = form.getByRole('combobox', { name: '原生 AI 用例' });
  await expect(useCase).toBeFocused();
  await expect(useCase).toBeInViewport();
  await expect(form).not.toContainText('原生模板 ID 7101');
  await expect(form).not.toContainText('请核对解析配置使用的 AI 用例');
  await expect(form).toContainText('已选 PUBLISHED / 301');
  await expect(form).toContainText('已选择候选配置版本');
  await submit.click();
  await expect(form).toBeHidden();
  await expect(main).toContainText('通过 1 · 差异 0');
});

async function runWithBaseline(page: Page) {
  const { main, submit } = await configureBaseline(page);
  await submit.click();
  await expect(main).toContainText('通过 1 · 差异 0');
  return main;
}

test('基线与候选逐项精确比较，两侧与预期分别忽略证据，定位文件编号跟随工作区结果侧', async ({ consolePage: page }) => {
  const main = await runWithBaseline(page);
  const direction = main.getByRole('combobox', { name: '比较方向' });
  const workspaceSide = main.getByRole('combobox', { name: '工作区结果侧' });
  const compare = main.getByRole('tab', { name: '版本差异' });
  const panel = main.getByRole('tabpanel', { name: '版本差异' });
  const inspector = main.getByRole('complementary', { name: '字段规则与来源' });
  const path = '/fieldEvidence/1/debugRawFileId';
  const locate = panel.getByRole('button', { name: '定位差异字段 ' + path, exact: true });
  const previous: string[] = [];
  for (const side of ['候选', '基线']) {
    if (side === '基线') await choose(page, workspaceSide, side);
    await compare.click();
    await expect(panel.locator('.ant-select-selection-item')).toContainText(side + '与 Golden 预期');
    await expect(panel).toContainText('PASS');
    await choose(page, direction, '基线与候选');
    await expect(panel).toContainText('FAIL');
    await expect(panel.getByRole('button', { name: /定位差异字段 \/fieldEvidence\/\d+\/debugRawFileId/ })).toHaveCount(
      2
    );
    const row = panel.getByRole('row').filter({ hasText: path });
    const ids = await row.locator('pre.golden-literal').allTextContents();
    expect(ids).toHaveLength(2);
    expect(ids[0]).not.toEqual(ids[1]);
    if (side === '基线') expect(ids).toEqual(previous);
    else previous.push(...ids);
    await locate.click();
    await expect(inspector.getByRole('checkbox', { name: '显示完整输出' })).toBeChecked();
    await expect(inspector.getByRole('button', { name: '选择字段 ' + path })).toHaveAttribute('aria-pressed', 'true');
    await expect(inspector.getByRole('button', { name: '选择字段 ' + path })).toBeFocused();
    await expect(inspector.locator('.golden-field-detail pre')).toHaveText(ids[side === '基线' ? 0 : 1]);
    await expect(main.getByRole('tab', { name: '原文联动' })).toHaveAttribute('aria-selected', 'true');
  }
});

test('解析对比选择基线后提交评估，能从执行时间线分别读取候选及基线的原生 OCR 结果', async ({ consolePage: page }) => {
  const main = await runWithBaseline(page);
  await main.getByText('执行诊断', { exact: true }).click();
  await expect(main).toContainText('OCR_CALL');
  const technical = (role: string) =>
    main
      .locator('.ant-card')
      .filter({
        has: page
          .locator(':scope > .ant-card-head')
          .getByText('TECHNICAL_FILE · ' + role + ' · SUCCEEDED', { exact: true })
      })
      .getByRole('button', { name: /查看原生 File / });
  const files = technical('OCR_RAW');
  const images = technical('INPUT_PNG');
  await expect(files).toHaveCount(4);
  await expect(images).toHaveCount(4);
  const body = page.getByRole('dialog', { name: '原生技术正文' });
  for (const index of [0, 3]) {
    await files.nth(index).click();
    await expect(body.locator('pre')).toContainText(index === 0 ? 'CANDIDATE' : 'BASELINE');
    await expect(body.locator('pre')).toContainText(index === 0 ? '10101' : '10106');
    if (index === 0) await page.keyboard.press('Escape');
    else await body.getByRole('button', { name: '关闭技术正文', exact: true }).click();
    await expect(body).toBeHidden();
    await expectReadyButton(files.nth(index));
  }
  const image = 'img[alt="受保护诊断正文"]:visible';
  const size = (img: HTMLImageElement) => [img.naturalWidth, img.naturalHeight];
  for (const index of [0, 1, 2, 3]) {
    await images.nth(index).click();
    await expect(body.locator(image)).toBeVisible();
    await expect.poll(() => body.locator(image).evaluate(size)).toEqual(index % 2 === 0 ? [360, 460] : [216, 138]);
    if (index % 2 === 0) await body.getByRole('button', { name: '关闭技术正文', exact: true }).press('Enter');
    else await page.keyboard.press('Escape');
    await expect(body).toBeHidden();
    await expectReadyButton(images.nth(index));
  }
  const rawId = async (index: number) => (await files.nth(index).innerText()).replace('查看原生 File ', '');
  const imageIds = (await images.allInnerTexts()).map((text) => text.replace('查看原生 File ', ''));
  expect(new Set(imageIds).size).toBe(4);
  const candidate = await rawId(1),
    baseline = await rawId(3);
  expect(candidate).not.toEqual(baseline);
  for (const id of [candidate, baseline]) {
    if (id === baseline) await choose(page, main.getByRole('combobox', { name: '工作区结果侧' }), '基线');
    const inspector = main.getByRole('complementary', { name: '字段规则与来源' });
    await inspector.getByRole('button', { name: '选择字段 /fields/department' }).click();
    await main.getByText('原文联动', { exact: true }).click();
    await expect(main).toContainText('原页 2 · 720 × 920');
    const view = main.getByRole('combobox', { name: '正文视图：原页、裁片、变体' });
    const inputId = imageIds[id === candidate ? 1 : 3];
    const points = main.locator('polygon[data-layer="VALUE"]:visible');
    await expect(points).toHaveCount(1);
    const original = await points.getAttribute('points');
    await choose(page, view, '解析输入 · DEBUG_RECIPE ' + inputId);
    await expect(main).toContainText('实际解析输入 NATIVE_INPUT_TOP_LEFT · 216 × 138');
    await expect.poll(() => main.locator(image).evaluate(size)).toEqual([216, 138]);
    await expect(points).toHaveCount(1);
    const corners = await points.evaluate((node: SVGPolygonElement) =>
      Array.from(node.points, (point) => [point.x, point.y])
    );
    const left = expect.closeTo((72 - 36) / 216, 5);
    const right = expect.closeTo((0.21 * 720 - 36) / 216, 5);
    const top = expect.closeTo((0.465 * 920 - 368) / 138, 5);
    const bottom = expect.closeTo((460 - 368) / 138, 5);
    expect(corners).toEqual([
      [left, top],
      [right, top],
      [right, bottom],
      [left, bottom]
    ]);
    await choose(page, view, '原始来源 10106 · 原页索引 1');
    await expect.poll(() => main.locator(image).evaluate(size)).toEqual([720, 920]);
    await expect(points).toHaveAttribute('points', original!);
    await inspector.getByRole('button', { name: '追溯来源' }).click();
    await expect(inspector).toContainText('10106 · 第 2 页');
    await inspector.getByText('完整规则、坐标与派生证明').click();
    await expect(inspector).toContainText('RAW File ' + id);
    await expect(inspector).toContainText('原生 File ' + inputId);
    await expect(inspector).toContainText('尺寸 216 × 138 → 720 × 920');
    await choose(page, view, '解析输入 · DEBUG_RECIPE ' + inputId);
    await expect.poll(() => main.locator(image).evaluate(size)).toEqual([216, 138]);
    if (id === baseline) {
      await page.setViewportSize({ width: 390, height: 810 });
      await main.getByText('字段、规则与来源', { exact: true }).click();
    }
    await inspector.getByRole('button', { name: '定位原文' }).click();
    await expect(main.getByRole('region', { name: '原文与差异' })).toBeFocused();
    await expect(main).toContainText('原页 2 · 720 × 920');
    await expect.poll(() => main.locator(image).evaluate(size)).toEqual([720, 920]);
    await expect(points).toHaveAttribute('points', original!);
  }
});

test('重试后新证据显示第二次成功，原证据与失败历史仍是第一次，关闭再进能回到请求列表', async ({
  consolePage: page
}) => {
  await openMenu(page, '/platform/file-parsing/requests');
  const row = page.locator('main tr[data-row-key]:visible').filter({ hasText: 'DOC-102' });
  await row.getByText('重试').click();
  await expect(row).toContainText('待人审');
  const drawer = await sources(page);
  await drawer.getByRole('button', { name: '选择请求 102', exact: true }).click();
  await expect(drawer).toContainText('ROOT · document-1 · SUCCEEDED');
  await expect(drawer).toContainText('RECEIPT · EXTRACT · FAILED');
  await expect(drawer).toContainText('RECEIPT · EXTRACT · SUCCEEDED');
  const latest = drawer.getByRole('button', { name: '选择诊断 Evidence 10209' });
  await latest.click();
  await expect(drawer).toContainText('document-1 · document-1 · SUCCEEDED · 无错误码 · generation 1 · attempt 2');
  await drawer.getByRole('button', { name: '选择诊断 Evidence 10208' }).click();
  await expect(drawer).toContainText('CONTENT_FAILED · FORMAT_UNSUPPORTED · generation 1 · attempt 1');
  await expect(drawer).toContainText('失败尝试中的值，未接受');
  await latest.click();
  await expect(drawer).toContainText('SUCCEEDED · 无错误码 · generation 1 · attempt 2');
  await expect(drawer).not.toContainText('失败尝试中的值，未接受');
  await drawer.getByRole('button', { name: '查看 document-1 失败历史' }).click();
  await expect(drawer.getByRole('button', { name: '查看历史诊断 10208' })).toBeVisible();
  await expect(drawer.getByRole('button', { name: '查看历史诊断 10209' })).toHaveCount(0);
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await page.getByRole('button', { name: '生产来源诊断' }).click();
  await expect(drawer.getByRole('button', { name: '选择 Profile ' + demo })).toBeVisible();
  await expect(drawer).not.toContainText('不可变失败历史');
});

test('诊断摘要校验、规则与执行位置交叉筛选、图层筛选和分页边界', async ({ consolePage: page }) => {
  const main = await debug(page);
  const query = main.getByRole('button', { name: '查询诊断' });
  const digest = main.getByLabel('精确规则摘要');
  await digest.fill('abc');
  await query.click();
  await expect(main).toContainText('请输入 64 位 SHA-256');
  await digest.fill('8d1de5427d26cc9b078500ae1eb9814a15c401e88684d74efdd6ad9c7279045c');
  await query.click();
  await expect(main).toContainText('偏移 0 · 本页 1 条');
  await expect(main).toContainText('原文件 10106 · 原页索引 1');
  for (const [name, value] of [
    ['原生 OCR pageId', '2'],
    ['精确 ROOT 编码', 'document-1'],
    ['精确执行位置', 'body']
  ]) {
    const field = main.getByLabel(name);
    await field.fill('missing');
    await query.click();
    await expect(main).toContainText('没有匹配的诊断条目');
    await field.fill(value);
    await query.click();
    await expect(main).toContainText('偏移 0 · 本页 1 条');
  }
  const layer = main.getByRole('combobox', { name: '服务端图层筛选' });
  await choose(page, layer, '排除候选 (EXCLUDED)');
  await query.click();
  await expect(main).toContainText('没有匹配的诊断条目');
  await choose(page, layer, '值 (VALUE)');
  await query.click();
  await expect(main).toContainText('偏移 0 · 本页 1 条');
  await main.getByRole('button', { name: '重置诊断筛选' }).click();
  await expect(main).toContainText('偏移 0 · 本页 2 条');
  await expect(digest).toHaveValue('');
  for (const name of ['上一页诊断', '下一页诊断', '上一页时间线', '下一页时间线'])
    await expect(main.getByRole('button', { name })).toBeDisabled();
});

async function appendFrom(page: Page, requestId: string) {
  await openMenu(page, '/platform/file-parsing/debug');
  const main = page.locator('main');
  await main.getByText('样本库', { exact: true }).click();
  await main.getByRole('button', { name: '查看样本 doc-sample' }).click();
  const dialog = page.getByRole('dialog').last();
  await dialog.getByText('追加版本').click();
  await dialog.getByLabel('来源请求 ID').fill(requestId);
  await dialog.getByText('读取来源目录').click();
  return dialog;
}

test('追加版本不能回放尚未确认或可重试失败的来源，解析对比可选原件，刷新清空选择', async ({ consolePage: page }) => {
  const dialog = await appendFrom(page, '103');
  const root = dialog.getByRole('button', { name: '选择 ROOT document-1' });
  await expect(dialog).toContainText('本页无可见 ROOT');
  await expect(root).toHaveCount(0);
  await dialog.getByLabel('来源请求 ID').fill('102');
  await dialog.getByText('读取来源目录').click();
  await root.click();
  await expect(dialog).toContainText('2 页 · FAILED · METADATA_ONLY');
  const first = dialog.getByLabel('页 10201', { exact: true });
  await first.check();
  await dialog.getByLabel('页 10206', { exact: true }).check();
  await expect(dialog.getByLabel('回放 10207', { exact: true })).toBeDisabled();
  await expect(dialog).toContainText('PRODUCER_OUTPUT_UNAVAILABLE');
  await expect(dialog).toContainText('尚无满足此模式的页与回放选择');
  await choose(page, dialog.getByRole('combobox', { name: '来源捕获模式' }), '解析对比来源（可仅选择原始页）');
  await root.click();
  await expect(first).not.toBeChecked();
  await first.check();
  await expect(dialog).toContainText('已选择 1 个 ROOT');
  await dialog.getByRole('button', { name: '刷新来源目录并清空选择' }).click();
  await expect(dialog).toContainText('尚无满足此模式的页与回放选择');
  await root.click();
  await expect(first).not.toBeChecked();
});

test('只确认附件页的任务在 Golden 只显示这一页，回放覆盖、原文件和诊断保持一致', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/file-parsing/requests');
  const row = page.locator('main tr[data-row-key]:visible').filter({ hasText: 'DOC-103' });
  await row.getByText('详情', { exact: true }).click();
  const detail = page.getByRole('dialog').last();
  await detail.getByRole('combobox').first().press('ArrowDown');
  await page.locator('.ant-select-dropdown:visible').getByTitle('10306 / parse-attachment').click();
  await detail.getByRole('combobox').first().press('Escape');
  await detail.getByRole('button', { name: '确认 checkpoint' }).click();
  await expect(detail).toContainText('DOC-103-1');
  await detail.getByText('返回列表').click();
  await expect(row).toContainText('待人审');
  const drawer = await sources(page);
  await drawer.getByRole('button', { name: '选择请求 103', exact: true }).click();
  await drawer.getByRole('button', { name: '选择诊断 Evidence 10308' }).click();
  await expect(drawer).toContainText('原文件 10306 · 原页索引 1');
  await expect(drawer.getByRole('button', { name: /打开诊断预览/ })).toHaveCount(1);
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  const dialog = await appendFrom(page, '103');
  await dialog.getByRole('button', { name: '选择 ROOT document-1' }).click();
  await expect(dialog).toContainText('1 页 · SUCCEEDED · METADATA_ONLY');
  await expect(dialog.getByLabel('页 10301', { exact: true })).toHaveCount(0);
  const replay = dialog.getByLabel('回放 10307', { exact: true });
  await expect(replay).toBeDisabled();
  await dialog.getByLabel('页 10306', { exact: true }).check();
  await replay.check();
  await expect(dialog).toContainText('已选择 1 个 ROOT');
});

test('生产来源请求翻页清除上次诊断，末页返回后重新选择不残留失败记录', async ({ consolePage: page }) => {
  const drawer = await sources(page);
  const select = (id: string) => drawer.getByRole('button', { name: '选择请求 ' + id, exact: true });
  const prev = drawer.getByRole('button', { name: '上一页生产请求' });
  const next = drawer.getByRole('button', { name: '下一页生产请求' });
  await expect(prev).toBeDisabled();
  await select('101').click();
  await drawer.getByRole('button', { name: '选择诊断 Evidence 10108' }).click();
  await expect(drawer).toContainText('原文件 10101');
  await next.click();
  await expect(select('127')).toBeVisible();
  await expect(next).toBeDisabled();
  await expectReadyButton(prev);
  await expect(drawer).not.toContainText('实际执行时间线');
  await select('122').click();
  await drawer.getByRole('button', { name: '查看 document-1 失败历史' }).click();
  await expect(drawer).toContainText('FORMAT_UNSUPPORTED');
  await prev.press('Enter');
  await expect(select('101')).toBeVisible();
  await expectReadyButton(next);
  await expect(drawer).not.toContainText('FORMAT_UNSUPPORTED');
  await expect(drawer).not.toContainText('不可变失败历史');
});

for (const width of [320, 390]) {
  test('窄屏生产来源诊断能查看完整证明、筛选、预览后逐层关闭 ' + width, async ({ consolePage: page }) => {
    await page.setViewportSize({ width, height: 780 });
    await page.getByRole('button', { name: '打开导航' }).click();
    const drawer = await sources(page);
    const container = drawer.locator('.ant-drawer-body');
    const overflow = () => container.evaluate((element) => element.scrollWidth - element.clientWidth);
    await expect.poll(overflow).toBeLessThanOrEqual(1);
    await drawer.getByRole('button', { name: '选择请求 102', exact: true }).click();
    await drawer.getByRole('button', { name: '查看 document-1 失败历史' }).click();
    await drawer.getByText('捕获时的身份与摘要', { exact: true }).click();
    await drawer.getByRole('button', { name: '查看历史诊断 10208' }).click();
    await drawer.getByLabel('精确规则路径').fill('/fields/1');
    const query = drawer.getByRole('button', { name: '查询诊断' });
    await query.evaluate((button) => button.scrollIntoView({ block: 'center' }));
    await expect(query).toBeInViewport({ ratio: 0.99 });
    await query.click();
    await expect(drawer).toContainText('偏移 0 · 本页 1 条');
    await drawer.getByText('规则、来源与完整派生证明', { exact: true }).click();
    await expect(drawer).toContainText('RAW Artifact 10207');
    await expect.poll(overflow).toBeLessThanOrEqual(1);
    const open = drawer.getByRole('button', { name: '打开诊断预览 1 VALUE' });
    await open.click();
    const preview = page.getByRole('dialog', { name: '受保护证据预览' });
    const close = preview.getByRole('button', { name: '关闭预览' });
    await expect(preview.getByRole('img', { name: '受保护诊断正文' })).toHaveJSProperty('naturalWidth', 720);
    await expect
      .poll(() => preview.evaluate((element) => element.scrollWidth - element.clientWidth))
      .toBeLessThanOrEqual(1);
    await close.click();
    await expect(open).toBeFocused();
    await expect(drawer.getByLabel('精确规则路径')).toHaveValue('/fields/1');
    await page.keyboard.press('Escape');
    await expect(drawer).toBeHidden();
    await expect(page.getByRole('button', { name: '生产来源诊断' })).toBeFocused();
  });
}

test('字段联动两页原文，缩放、图层与定位在切换字段后对应新的证据', async ({ consolePage: page }) => {
  const main = await replayResult(page);
  const inspector = main.getByRole('complementary', { name: '字段规则与来源' });
  const field = (name: string) => inspector.getByRole('button', { name: '选择字段 /fields/' + name, exact: true });
  const zoom = main.locator('.file-parse-diagnostics-zoom:visible');
  const button = (name: string) => main.getByRole('button', { name, exact: true });
  const select = inspector.getByLabel('筛选本页字段');
  await select.fill('department');
  await expect(field('code')).toBeHidden();
  await field('department').click();
  await main.getByText('原文联动', { exact: true }).click();
  await expect(main).toContainText('原页 2 · 720 × 920');
  const image = main.locator('img[alt="受保护诊断正文"]:visible');
  const polygon = main.locator('polygon[data-layer="VALUE"]:visible');
  await expect(image).toBeVisible();
  await expect(polygon).toHaveCount(1);
  await button('原始尺寸').click();
  await expect(zoom).toContainText('100%');
  await expect(image).toHaveCSS('width', '720px');
  await button('放大原文').click();
  await expect(zoom).toContainText('125%');
  await expect(image).toHaveCSS('width', '900px');
  await button('缩小原文').click();
  await expect(zoom).toContainText('100%');
  await button('适应宽度').click();
  await expect(zoom).not.toContainText('%');
  await button('图层').click();
  const layers = page.locator('.ant-popover:visible');
  const values = layers.getByRole('checkbox', { name: /值/ });
  await values.uncheck();
  await expect(polygon).toHaveCount(0);
  await layers.getByRole('checkbox', { name: '显示本页其他字段证据' }).click();
  await values.check();
  await expect(polygon).toHaveCount(1);
  await button('图层').click();
  await select.fill('');
  await field('code').click();
  await expect(main).toContainText('原页 1 · 720 × 920');
  await expect(polygon).toHaveCount(1);
  await polygon.press('Enter');
  await expect(field('code')).toHaveClass(/is-selected/);
  await inspector.getByRole('button', { name: '追溯来源' }).click();
  await expect(inspector).toContainText('10101 · 第 1 页');
  await expect(inspector).not.toContainText('10106 · 第 2 页');
});

test('字段规则、原始诊断与冻结来源从运行结果查看，返回列表保留所选运行', async ({ consolePage: page }) => {
  const main = await replayResult(page);
  const inspector = main.getByRole('complementary', { name: '字段规则与来源' });
  const click = (name: string) => inspector.getByText(name, { exact: true }).click();
  await inspector.getByRole('button', { name: '选择字段 /fields/code', exact: true }).click();
  await click('查看规则');
  await click('已存规则摘要');
  await expect(inspector).toContainText(/[a-f0-9]{64}/);
  await click('原运行规则内容');
  await expect(inspector.locator('pre.golden-literal:visible')).not.toBeEmpty();
  await click('来源');
  await expect(inspector).toContainText('10101 · 第 1 页');
  await click('规则');
  await click('字段');
  const details = inspector.getByRole('button', { name: '技术详情' });
  await details.click();
  const drawer = page.getByRole('dialog', { name: '运行技术详情' });
  await drawer.getByText('完整候选原文', { exact: true }).click();
  await expect(drawer).toContainText('DOC-001');
  await drawer.getByText('候选来源原文', { exact: true }).click();
  await expect(drawer).toContainText('/pages/1/blocks/0');
  await drawer.getByText('转换记录', { exact: true }).click();
  await drawer.getByText('原始诊断', { exact: true }).click();
  await expect(drawer).toContainText('10106');
  await drawer.getByText('实际路由决策', { exact: true }).click();
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await expect(details).toBeFocused();
  await main.getByRole('button', { name: '运行详情' }).click();
  const run = page.getByRole('dialog').last();
  await run.getByText('冻结来源与配置', { exact: true }).click();
  await expect(run).toContainText('候选配置');
  await expect(run).toContainText('来源请求 101');
  await run.getByRole('button', { name: '关闭运行详情' }).click();
  await expect(run).toBeHidden();
  await expect(main.getByRole('button', { name: '查看运行 6105' })).toBeFocused();
});

test('手机切换样本和版本，筛选、分页、返回后保留当前工作区版本', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await expect(page.locator('.bi-dashboard-viewer h1')).toHaveText('销售经营分析');
  await platform(page);
  await openMenu(page, '/platform/file-parsing/debug');
  await page.setViewportSize({ width: 390, height: 828 });
  const main = page.locator('main');
  const open = main.getByRole('button', { name: '切换样本与版本' });
  const samples = page.getByRole('dialog', { name: '样本与版本' });
  const search = samples.getByLabel('筛选本页样本');
  const rows = samples.getByRole('button', { name: /^打开样例 / });
  const prev = samples.getByRole('button', { name: '上一页样本' });
  const next = samples.getByRole('button', { name: '下一页样本' });
  const selected = main.locator('.golden-workspace-toolbar');
  await open.click();
  await expect(rows).toHaveCount(20);
  await expect(prev).toBeDisabled();
  await search.fill('doc-sample');
  await expect(rows).toHaveCount(1);
  await rows.click();
  await choose(page, samples.getByRole('combobox', { name: '工作区 Golden 版本' }), 'Golden v1');
  await expect(samples).toBeHidden();
  await expect(open).toBeFocused();
  await expect(selected).toContainText('Golden v1');
  const first = await selected.innerText();
  await open.click();
  await expect(search).toHaveValue('doc-sample');
  await next.click();
  await expect(search).toHaveValue('');
  await expect(rows).toHaveCount(2);
  await expect(samples).toContainText('第 2 页');
  await expectReadyButton(next);
  await next.press('Enter');
  await expect(rows).toHaveCount(0);
  await expect(samples).toContainText('本页没有可见样例');
  await expect(samples).toContainText('第 3 页');
  await expectReadyButton(next);
  await prev.click();
  await expect(rows).toHaveCount(2);
  await expectReadyButton(prev);
  await prev.press('Space');
  await expect(rows).toHaveCount(20);
  await expectReadyButton(next);
  await next.press('Enter');
  await expect(rows).toHaveCount(2);
  await expectReadyButton(next);
  await page.keyboard.press('Escape');
  await expect(samples).toBeHidden();
  await expect(open).toBeFocused();
  await expect(selected).toHaveText(first, { useInnerText: true });
  await open.click();
  await expect(samples).toContainText('第 2 页');
  await rows.last().click();
  await choose(page, samples.getByRole('combobox', { name: '工作区 Golden 版本' }), 'Golden v1');
  await expect(samples).toBeHidden();
  await expect(selected).toContainText('Golden v1');
  await expect(selected).not.toHaveText(first, { useInnerText: true });
  await main.getByRole('button', { name: '运行设置', exact: true }).click();
  const settings = page.getByRole('dialog', { name: '运行设置与提交' });
  await expect(settings).toContainText('选中 0 / 100');
  await settings.getByText('返回工作区').click();
  await main.getByText('运行此样本', { exact: true }).click();
  await expect(settings).toContainText('选中 1 / 100');
  await expect(settings.getByRole('button', { name: '提交评估' })).toBeDisabled();
});

test('配置入口可进入样本库、清除默认候选，再从工作区手动选版本', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/file-parsing/profiles');
  const main = page.locator('main');
  await main.locator('tr[data-row-key]').filter({ hasText: '批量文档解析' }).getByText('查看', { exact: true }).click();
  await page.getByRole('dialog').getByText('查看完整详情').click();
  await main.getByText('进入 Golden 验证').click();
  await main.getByText('选择 Golden 样本', { exact: true }).click();
  await expect(main.getByRole('button', { name: '查看样本 doc-sample' })).toBeVisible();
  await main.getByRole('button', { name: '清除入口目标' }).click();
  await expect(page).not.toHaveURL(/profileVersionId|profileContentHash/);
  await expect(main).not.toContainText('入口默认候选版本');
  await main.getByText('工作区', { exact: true }).click();
  await main.getByRole('button', { name: '打开样例 doc-review' }).click();
  await choose(page, main.getByRole('combobox', { name: '工作区 Golden 版本' }), 'Golden v1');
  await main.getByText('运行此样本', { exact: true }).click();
  const settings = page.getByRole('dialog', { name: '运行设置与提交' });
  const submit = settings.getByRole('button', { name: '提交评估' });
  await expect(submit).toBeDisabled();
  await settings.getByRole('button', { name: '候选 Profile ' + demo }).click();
  await settings.getByRole('button', { name: /候选 .* ID 301/ }).click();
  await submit.click();
  await expect(main).toContainText('通过 0 · 差异 1');
});

for (const width of [320, 390]) {
  test('手机运行结果在原文、字段和运行样本之间切换并返回 ' + width, async ({ consolePage: page }) => {
    const main = await replayResult(page);
    await page.setViewportSize({ width, height: 800 });
    const open = main.getByRole('button', { name: '切换运行样本' });
    const chooser = page.getByRole('dialog', { name: '本次运行的样本' });
    const sample = (index: number) => chooser.getByRole('button', { name: '打开运行样本 ' + index });
    const fit = async () =>
      expect
        .poll(() => page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
        .toBeLessThanOrEqual(1);
    const fields = main.getByText('字段、规则与来源', { exact: true });
    const original = main.getByText('原文与差异', { exact: true });
    await fields.click();
    const department = main.getByRole('button', { name: '选择字段 /fields/department', exact: true });
    await department.click();
    await expect(department).toHaveClass(/is-selected/);
    await fit();
    await original.click();
    await main.getByText('原文联动', { exact: true }).click();
    await expect(main).toContainText('原页 2 · 720 × 920');
    await main.getByRole('button', { name: '原始尺寸' }).click();
    await main.getByRole('button', { name: '放大原文' }).click();
    await expect(main.locator('.file-parse-diagnostics-zoom:visible')).toContainText('125%');
    await fit();
    await open.click();
    await expect(sample(2)).toHaveClass(/is-selected/);
    await expect(chooser.getByRole('region', { name: '运行样本分页' })).toContainText('第 1 / 1 页 · 共 2 项');
    await expect(chooser.getByRole('button', { name: '上一页' })).toBeDisabled();
    await expect(chooser.getByRole('button', { name: '下一页' })).toBeDisabled();
    await sample(1).click();
    await expect(chooser).toBeHidden();
    await expect(open).toBeFocused();
    await open.click();
    await expect(sample(1)).toHaveClass(/is-selected/);
    await expect(sample(2)).not.toHaveClass(/is-selected/);
    await page.keyboard.press('Escape');
    await expect(chooser).toBeHidden();
    await expect(open).toBeFocused();
    await fit();
  });
}

for (const width of [320, 1280]) {
  test('键盘筛选诊断目标并逐项开关图层，退出后保留证据和焦点 ' + width, async ({ consolePage: page }) => {
    const main = await replayResult(page);
    await page.setViewportSize({ width, height: 810 });
    await main.getByText('原文联动', { exact: true }).click();
    const target = main.getByRole('combobox', { name: '选择诊断目标' });
    const pick = async (name: string, number: number) => {
      await target.press('ArrowDown');
      await target.fill(name);
      const items = page.locator('.ant-select-dropdown:visible .ant-select-item-option');
      await expect(items).toHaveCount(1);
      await expect(items).toContainText('/' + name);
      await target.press('Enter');
      await expect(main).toContainText('原页 ' + number + ' · 720 × 920');
    };
    await pick('department', 2);
    const button = main.getByRole('button', { name: '图层', exact: true });
    const popover = page.locator('.ant-popover:visible');
    const layer = (name: string) => popover.getByRole('checkbox', { name, exact: true });
    const value = layer('值 (VALUE)');
    const others = layer('显示本页其他字段证据');
    const polygon = main.locator('polygon[data-layer="VALUE"]:visible');
    await expect(polygon).toHaveCount(1);
    await button.press('Enter');
    await expect(value).toBeFocused();
    await expect(button).toHaveAttribute('aria-expanded', 'true');
    await expect
      .poll(() =>
        popover.evaluate((node) => {
          const rect = node.getBoundingClientRect();
          return Math.max(-rect.left, rect.right - innerWidth, node.scrollWidth - node.clientWidth);
        })
      )
      .toBeLessThanOrEqual(1);
    await value.press('Space');
    await expect(polygon).toHaveCount(0);
    for (const name of [
      '字段锚点 (ANCHOR)',
      '标题锚点 (TITLE)',
      '搜索范围 (SCOPE)',
      '排除候选 (EXCLUDED)',
      '显示本页其他字段证据'
    ]) {
      const field = layer(name);
      await page.keyboard.press('Tab');
      await expect(field).toBeFocused();
      const wasChecked = await field.isChecked();
      await field.press('Space');
      await expect(field).toBeChecked({ checked: !wasChecked });
    }
    await others.press('Escape');
    await expect(popover).toBeHidden();
    await expect(button).toBeFocused();
    await expect(button).toHaveAttribute('aria-expanded', 'false');
    await button.press('Space');
    await expect(value).toBeFocused();
    await expect(value).not.toBeChecked();
    await expect(others).toBeChecked();
    await value.press('Space');
    await expect(polygon).toHaveCount(1);
    await value.press('Shift+Tab');
    await expect(button).toBeFocused();
    await expect(popover).toBeHidden();
    await pick('code', 1);
    await expect(polygon).toHaveCount(1);
    await button.click();
    await expect(value).toBeFocused();
    await others.press('Tab');
    await expect(popover).toBeHidden();
    await expect(main.getByRole('combobox', { name: '正文视图：原页、裁片、变体' })).toBeFocused();
  });
}

test('本页字段筛选同步原文和详情，键盘与按钮定位，空结果清除旧证据', async ({ consolePage: page }) => {
  const main = await replayResult(page);
  const inspector = main.getByRole('complementary', { name: '字段规则与来源' });
  const field = (name: string) => inspector.getByRole('button', { name: '选择字段 /fields/' + name, exact: true });
  const search = inspector.getByLabel('筛选本页字段');
  const locate = inspector.getByRole('button', { name: '定位筛选字段' });
  const detail = inspector.locator('.golden-field-detail');
  const polygon = main.locator('polygon[data-layer="VALUE"]:visible');
  await field('code').click();
  await expect(main).toContainText('原页 1 · 720 × 920');
  await polygon.press('Enter');
  await search.fill('department');
  await expect(detail).toContainText('/fields/department');
  await expect(main).toContainText('原页 2 · 720 × 920');
  await search.press('Enter');
  await expect(field('department')).toBeFocused();
  await expect(field('department')).toHaveAttribute('aria-pressed', 'true');
  await search.fill('不匹配的路径');
  await expect(inspector).toContainText('本页没有匹配的字段');
  await expect(detail).toHaveCount(0);
  await expect(locate).toBeDisabled();
  await expect(polygon).toHaveCount(0);
  await expect(main).toContainText('没有可验证的原文定位');
  await inspector.getByRole('button', { name: '清空字段筛选' }).click();
  await expect(search).toBeFocused();
  await expect(search).toHaveValue('');
  await expect(field('department')).toBeVisible();
  await search.fill('code');
  await locate.click();
  await expect(field('code')).toBeFocused();
  await expect(main).toContainText('原页 1 · 720 × 920');
  await inspector.getByRole('checkbox', { name: '显示完整输出' }).check();
  await expect(search).toHaveValue('');
  await expect(field('department')).toBeVisible();
  const select = (path: string) => inspector.getByRole('button', { name: '选择字段 ' + path, exact: true });
  const root = select('(根)');
  await root.click();
  await expect(root).toHaveAttribute('aria-pressed', 'true');
  await expect(detail).toContainText('根字段');
  const output = JSON.parse(await detail.locator('pre').innerText());
  expect(output.fieldEvidence).toHaveLength(2);
  const nested = '/fieldEvidence/1/sources/0';
  await select('/fieldEvidence/1').press('Enter');
  expect(JSON.parse(await detail.locator('pre').innerText())).toEqual(output.fieldEvidence[1]);
  await select(nested).click();
  await expect(detail).toContainText(nested);
  expect(JSON.parse(await detail.locator('pre').innerText())).toEqual(output.fieldEvidence[1].sources[0]);
  await search.fill('providerPath');
  await search.press('Enter');
  await expectReadyButton(select('/fieldEvidence/0/sources/0/providerPath'));
  await inspector.getByRole('checkbox', { name: '显示完整输出' }).uncheck();
  await expect(root).toHaveCount(0);
  await expect(search).toHaveValue('');
  await expect(detail).not.toContainText('providerPath');
  await field('department').click();
  await expect(main).toContainText('原页 2 · 720 × 920');
});

test('窄屏从差异定位原文后焦点回到诊断区，切换字段时不保留旧筛选', async ({ consolePage: page }) => {
  const main = await replayResult(page);
  await page.setViewportSize({ width: 657, height: 989 });
  const fields = main.getByText('字段、规则与来源', { exact: true });
  await fields.click();
  await main.getByLabel('筛选本页字段').fill('code');
  await main.getByText('原文与差异', { exact: true }).click();
  await main.getByRole('tab', { name: '版本差异' }).click();
  const difference = main.getByRole('button', { name: '定位差异字段 /fields/department' });
  await difference.press('Enter');
  const original = main.getByRole('region', { name: '原文与差异' });
  await expect(original).toContainText('原页 2 · 720 × 920');
  await expect(original).toBeFocused();
  await expect(original).toBeInViewport();
  await fields.click();
  await expect(main.getByLabel('筛选本页字段')).toHaveValue('');
  await expect(main.getByRole('button', { name: '选择字段 /fields/department' })).toHaveAttribute(
    'aria-pressed',
    'true'
  );
});

test('候选配置完整编辑保护输入、放弃和重读，保存后才能校验和用于评估', async ({ consolePage: page }) => {
  const main = await replayResult(page);
  const inspector = main.getByRole('complementary', { name: '字段规则与来源' });
  await inspector.getByRole('button', { name: '选择字段 /fields/code', exact: true }).click();
  await inspector.getByRole('button', { name: '查看规则' }).click();
  await expect(inspector.getByRole('tab', { name: '规则' })).toBeFocused();
  await inspector.getByRole('tab', { name: '字段' }).click();
  await inspector.getByRole('button', { name: '追溯来源' }).click();
  await expect(inspector.getByRole('tab', { name: '来源' })).toBeFocused();
  await inspector.getByRole('tab', { name: '规则' }).click();
  const edit = inspector.getByRole('button', { name: '编辑候选配置草稿' });
  await edit.click();
  const dialog = page.getByRole('dialog', { name: /编辑候选配置草稿/ });
  const button = (name: string) => dialog.getByRole('button', { name, exact: true });
  const pages = dialog.getByLabel('最大页数');
  const save = button('保存草稿'),
    validate = button('校验已保存草稿');
  await button('创建配置草稿').click();
  await expect(pages).toHaveValue('20');
  await expect(save).toBeDisabled();
  await pages.fill('43');
  await expect(save).toBeEnabled();
  await expect(validate).toBeDisabled();
  await expect(dialog).toContainText('有未保存的规则修改');
  const confirm = page.getByRole('dialog', { name: '放弃未保存的配置修改？' });
  await button('返回工作区').click();
  await confirm.getByRole('button', { name: '继续编辑' }).click();
  await expect(confirm).toBeHidden();
  await expect(pages).toHaveValue('43');
  await save.click();
  await expect(save).toBeDisabled();
  await expect(validate).toBeEnabled();
  await validate.click();
  await expect(dialog).toContainText('配置草稿校验通过');
  await pages.fill('48');
  await expect(dialog).not.toContainText('配置草稿校验通过');
  await button('重新读取草稿').click();
  await confirm.getByRole('button', { name: '放弃修改' }).click();
  await expect(pages).toHaveValue('43');
  await expect(save).toBeDisabled();
  await pages.fill('47');
  await pages.press('Escape');
  await confirm.getByRole('button', { name: '放弃修改' }).click();
  await expect(dialog).toBeHidden();
  await expect(edit).toBeFocused();
  await expect(main).toContainText('草稿已保存，可显式用于新评估');
  await edit.click();
  await expect(pages).toHaveValue('43');
  await button('返回工作区').click();
  await expect(dialog).toBeHidden();
  await expect(edit).toBeFocused();
});

test('勾选可选基线后必须补齐版本，刷新或切换模式时目标与实际提交一致', async ({ consolePage: page }) => {
  const main = await replayResult(page);
  await main.getByRole('button', { name: '运行此样本' }).click();
  const settings = page.getByRole('dialog', { name: '运行设置与提交' });
  const button = (name: string) => settings.getByRole('button', { name, exact: true });
  const submit = button('提交评估'),
    optional = settings.getByRole('checkbox', { name: '添加可选基线' });
  const mode = settings.getByRole('combobox', { name: '评估模式' });
  const chooseVersion = async (side: string) => {
    await button(side + ' Profile ' + demo).click();
    await button(side + ' PUBLISHED 1 · ID 301').click();
  };
  await chooseVersion('候选');
  await expect(submit).toBeEnabled();
  await optional.check();
  await expect(submit).toBeDisabled();
  await chooseVersion('基线');
  await expect(submit).toBeEnabled();
  await button('刷新基线版本').click();
  await expect(submit).toBeDisabled();
  await optional.uncheck();
  await expect(submit).toBeEnabled();
  await choose(page, mode, '解析对比（两侧可能调用 OCR/AI）');
  await expect(submit).toBeDisabled();
  await expect(settings.getByText(/^已选 PUBLISHED \/ 301/)).toHaveCount(1);
  await chooseVersion('基线');
  await expect(submit).toBeEnabled();
  await choose(page, mode, '规则回放（不调用外部服务）');
  await expect(optional).not.toBeChecked();
  await choose(page, mode, '解析对比（两侧可能调用 OCR/AI）');
  await expect(submit).toBeDisabled();
  await choose(page, mode, '规则回放（不调用外部服务）');
  await optional.check();
  await chooseVersion('基线');
  await expect(settings.getByText(/^已选 PUBLISHED \/ 301/)).toHaveCount(2);
  await submit.click();
  await expect(settings).toBeHidden();
  await main.getByRole('button', { name: '运行详情' }).click();
  const detail = page.getByRole('dialog', { name: /运行详情 ·/ });
  await detail.getByText('冻结来源与配置', { exact: true }).click();
  await expect(detail.getByText('候选配置', { exact: true })).toBeVisible();
  await expect(detail.getByText('基线配置', { exact: true })).toBeVisible();
  await expect(detail.getByText('301', { exact: true })).toHaveCount(2);
});

test('诊断筛选错误定位原字段并保留上次结果，最大页索引、零和清空互不混淆', async ({ consolePage: page }) => {
  const main = await debug(page);
  const query = main.getByRole('button', { name: '查询诊断' });
  const pageIndex = main.getByLabel('原文件页索引（从 0 开始）');
  await pageIndex.fill('1');
  await query.click();
  await expect(main).toContainText('偏移 0 · 本页 1 条');
  for (const [label, invalid, message] of [
    ['原文件页索引（从 0 开始）', '-1', '请输入 0 至 20000 的整数'],
    ['原文件页索引（从 0 开始）', '1.5', '请输入 0 至 20000 的整数'],
    ['原文件页索引（从 0 开始）', '20001', '请输入 0 至 20000 的整数'],
    ['原文件 Artifact ID', '0', '请输入有效的原文件 Artifact ID'],
    ['原文件 Artifact ID', '9223372036854775808', '请输入有效的原文件 Artifact ID'],
    ['精确规则路径', '/fields/1000', '请输入 /fields/ 或 /tables/ 后接 1 至 3 位数字'],
    ['精确 ROOT 编码', '  ', '请填写 1 至 256 个字符，不能全为空白或包含控制字符'],
    ['精确执行位置', 'x'.repeat(257), '请填写 1 至 256 个字符，不能全为空白或包含控制字符'],
    ['原生 OCR pageId', 'y'.repeat(201), '原生页 ID 不能超过 200 个字符或包含控制字符']
  ]) {
    const field = main.getByLabel(label, { exact: true });
    await field.fill(invalid);
    await query.click();
    await expect(field).toBeFocused({ timeout: 2000 });
    await expect(field).toHaveValue(invalid);
    await expect(field).toHaveAccessibleDescription(message);
    await expect(field).toBeInViewport();
    await expect(main).toContainText('偏移 0 · 本页 1 条');
    await expect(main).toContainText('原文件 10106 · 原页索引 1');
    await field.fill('');
  }
  await pageIndex.fill('20000');
  await query.click();
  await expect(main).toContainText('没有匹配的诊断条目');
  await pageIndex.fill('0');
  await pageIndex.press('Enter');
  await expect(main).toContainText('原文件 10101 · 原页索引 0');
  await pageIndex.fill('1.1');
  await query.click();
  await main.getByRole('button', { name: '重置诊断筛选' }).click();
  await expect(pageIndex).toHaveValue('');
  await expect(main).not.toContainText('请输入 0 至 20000 的整数');
  await expect(main).toContainText('偏移 0 · 本页 2 条');
});

for (const width of [360, 1280]) {
  test('执行诊断和时间线独立逐条翻页，筛选重置及读取失败可恢复 ' + width, async ({ consolePage: page }) => {
    const main = await debug(page);
    await page.setViewportSize({ width, height: 780 });
    const diagnostic = main.getByRole('region', { name: '诊断分页', exact: true });
    const timeline = main.getByRole('region', { name: '时间线分页', exact: true });
    const inspect = main.getByRole('button', { name: /打开诊断预览/ });
    const first = '原文件 10101 · 原页索引 0';
    const second = '原文件 10106 · 原页索引 1';
    await expect(inspect).toHaveCount(2);
    await choose(page, diagnostic.getByRole('combobox'), '1 条 / 页');
    await expect(diagnostic).toContainText('偏移 0 · 本页 1 条');
    await expect(inspect).toHaveCount(1);
    await expect(main).toContainText(first);
    const prev = diagnostic.getByRole('button', { name: '上一页诊断' });
    const next = diagnostic.getByRole('button', { name: '下一页诊断' });
    const retry = diagnostic.getByRole('button', { name: '重试读取' });
    await interrupt(page, /\/diagnostics$/, 'send', 'GET');
    await next.press('Enter');
    await expectReadyButton(retry);
    await expect(prev).toBeEnabled();
    await expect(inspect).toHaveCount(0);
    await retry.press('Enter');
    await expectReadyButton(prev);
    await expect(main).toContainText(second);
    await expect(main).not.toContainText(first);
    await expect(diagnostic).toContainText('偏移 1 · 本页 1 条');
    await expect(timeline).toContainText('偏移 0 · 2 条');
    await choose(page, timeline.getByRole('combobox'), '1 条 / 页');
    await expect(timeline).toContainText('偏移 0 · 1 条');
    const older = timeline.getByRole('button', { name: '上一页时间线' });
    const newer = timeline.getByRole('button', { name: '下一页时间线' });
    await newer.press('Enter');
    await expectReadyButton(older);
    await expect(timeline).toContainText('偏移 1 · 1 条');
    const path = main.getByLabel('精确规则路径');
    await path.fill('/fields/0');
    await main.getByRole('button', { name: '查询诊断' }).click();
    await expect(diagnostic).toContainText('偏移 0 · 本页 1 条');
    await expect(next).toBeDisabled();
    await expect(main).toContainText(first);
    await expect(main).not.toContainText(second);
    await main.getByRole('button', { name: '重置诊断筛选' }).click();
    await expect(next).toBeEnabled();
    await expect(timeline).toContainText('偏移 1 · 1 条');
    const resume = await holdRead(page, /\/diagnostics$/);
    try {
      await next.press('Enter');
      await expect(next).toBeDisabled();
      await expect(prev).toBeDisabled();
      await expect(inspect).toHaveCount(0);
      await path.focus();
    } finally {
      await resume();
    }
    await expect(main).toContainText(second);
    await expect(path).toBeFocused();
    await prev.press('Enter');
    await expectReadyButton(next);
    await older.press('Enter');
    await expectReadyButton(newer);
    await interrupt(page, /\/timeline$/, 'send', 'GET');
    await newer.press('Enter');
    await expectReadyButton(timeline.getByRole('button', { name: '重试读取' }));
    await older.press('Enter');
    await expectReadyButton(newer);
    await expect(timeline).toContainText('偏移 0 · 1 条');
    await expect(main).toContainText(first);
    await expect(main).not.toContainText(second);
  });
}

test('原文联动切换诊断页后只绘制当前字段在该页的证据，重试不残留旧标框', async ({ consolePage: page }) => {
  const main = await replayResult(page);
  const department = main.getByRole('button', { name: '选择字段 /fields/department', exact: true });
  await department.click();
  await main.getByText('原文联动', { exact: true }).click();
  const pager = main.getByRole('region', { name: '诊断分页', exact: true });
  const mark = main.locator('polygon[data-layer="VALUE"]:visible');
  const origin = '原页 2 · 720 × 920';
  await expect(main).toContainText(origin);
  await expect(mark).toHaveCount(1);
  await choose(page, pager.getByRole('combobox'), '1 条 / 页');
  await expect(main).toContainText('没有可验证的原文定位');
  await expect(mark).toHaveCount(0);
  const prev = pager.getByRole('button', { name: '上一页诊断' });
  const next = pager.getByRole('button', { name: '下一页诊断' });
  await expect(next).toBeEnabled();
  await next.press('Enter');
  await expectReadyButton(prev);
  await expect(main).toContainText(origin);
  await expect(mark).toHaveCount(1);
  await interrupt(page, /\/diagnostics$/, 'send', 'GET');
  await prev.press('Enter');
  const retry = pager.getByRole('button', { name: '重试读取' });
  await expectReadyButton(retry);
  await expect(mark).toHaveCount(0);
  await expect(main).not.toContainText(origin);
  await expect(main.getByRole('combobox', { name: '选择诊断目标' })).toBeDisabled();
  await expect(main.getByText('没有可验证的原文定位')).toBeHidden();
  await retry.press('Enter');
  await expectReadyButton(next);
  await expect(department).toHaveAttribute('aria-pressed', 'true');
  await expect(mark).toHaveCount(0);
  await choose(page, pager.getByRole('combobox'), '100 条 / 页');
  await expect(next).toBeDisabled();
  await expect(main).toContainText(origin);
  await expect(mark).toHaveCount(1);
});

test('完整输出从末行联动原文时滚回已选字段，保留键盘焦点和可见的筛选器', async ({ consolePage: page }) => {
  const main = await replayResult(page);
  const inspector = main.getByRole('complementary', { name: '字段规则与来源' });
  const pick = (pointer: string) => inspector.getByRole('button', { name: '选择字段 ' + pointer, exact: true });
  await main.getByText('原文联动', { exact: true }).click();
  await inspector.getByRole('checkbox', { name: '显示完整输出' }).check();
  await pick('/fieldEvidence/1/sources/0/providerPath').press('Enter');
  const target = main.getByRole('combobox', { name: '选择诊断目标' });
  await target.press('ArrowDown');
  await target.fill('department');
  await target.press('Enter');
  const department = pick('/fields/department');
  await expect(department).toHaveAttribute('aria-pressed', 'true');
  await expect(target).toBeFocused();
  await expect(department).toBeInViewport({ ratio: 0.99 });
  await expect(inspector.getByLabel('筛选本页字段')).toBeInViewport({ ratio: 0.99 });
  await expect(main).toContainText('原页 2 · 720 × 920');
});

for (const width of [390, 1280]) {
  test('完整输出的分页、筛选与跨页定位联动 ' + width, async ({ consolePage: page }) => {
    const main = await replayResult(page);
    await page.setViewportSize({ width, height: 820 });
    if (width < 768) await main.getByText('字段、规则与来源', { exact: true }).click();
    const inspector = main.getByRole('complementary', { name: '字段规则与来源' });
    const field = (pointer: string) => inspector.getByRole('button', { name: '选择字段 ' + pointer, exact: true });
    await inspector.getByRole('checkbox', { name: '显示完整输出' }).check();
    const pager = inspector.getByRole('region', { name: '结果字段分页' });
    await choose(page, pager.getByRole('combobox'), '10 条 / 页');
    const prev = pager.getByRole('button', { name: '上一页字段' });
    const next = pager.getByRole('button', { name: '下一页字段' });
    await expect(prev).toBeDisabled();
    await next.press('Enter');
    await expectReadyButton(next);
    await expect(pager).toContainText('第 2 页');
    const filter = inspector.getByLabel('筛选本页字段');
    await filter.fill('providerPath');
    await filter.press('Enter');
    await expectReadyButton(field('/fieldEvidence/0/sources/0/providerPath'));
    await next.press('Enter');
    await expectReadyButton(prev);
    await expect(filter).toHaveValue('');
    await expect(pager).toContainText('第 3 页');
    await expect(next).toBeDisabled();
    await field('/fieldEvidence/1/sources/0/providerPath').press('Enter');
    if (width < 768) await main.getByText('原文与差异', { exact: true }).click();
    await main.getByText('原文联动', { exact: true }).click();
    const target = main.getByRole('combobox', { name: '选择诊断目标' });
    await choose(page, target, '2. 值 · /department · body · SELECTED');
    await expect(main).toContainText('原页 2 · 720 × 920');
    if (width < 768) await main.getByText('字段、规则与来源', { exact: true }).click();
    await expect(field('/fields/department')).toHaveAttribute('aria-pressed', 'true');
    await expect(prev).toBeDisabled();
    await expect(pager).toContainText('第 1 页');
    await expect(inspector.getByText(/正在手动查看诊断/)).toHaveCount(0);
    await next.press('Enter');
    await prev.press('Enter');
    await expectReadyButton(next);
    await expect(field('/fields/title')).toHaveAttribute('aria-pressed', 'true');
    expect(await page.evaluate(() => document.documentElement.scrollWidth - innerWidth)).toBeLessThanOrEqual(1);
  });
}

async function savedEvaluation(page: Page) {
  const main = await replayResult(page);
  const inspector = main.getByRole('complementary', { name: '字段规则与来源' });
  await inspector.getByRole('tab', { name: '规则' }).click();
  await inspector.getByRole('button', { name: '编辑候选配置草稿' }).click();
  const dialog = page.getByRole('dialog', { name: /编辑候选配置草稿/ });
  await dialog.getByRole('button', { name: '创建配置草稿' }).click();
  const pages = dialog.getByLabel('最大页数');
  await expect(pages).toHaveValue('20');
  await pages.fill('39');
  await dialog.getByRole('button', { name: '保存草稿', exact: true }).click();
  await expect(dialog.getByRole('button', { name: '校验已保存草稿' })).toBeEnabled();
  await dialog.getByRole('button', { name: '返回工作区' }).click();
  await expect(dialog).toBeHidden();
  const apply = main.getByRole('button', { name: '用于当前样本的新评估' });
  await apply.click();
  const settings = page.getByRole('dialog', { name: '运行设置与提交' });
  await expect(settings).toContainText('已选择候选配置版本');
  await expect(settings).toContainText('Golden 6102');
  const submit = settings.getByRole('button', { name: '提交评估' });
  await expect(submit).toBeEnabled();
  return { settings, main, submit, apply };
}

async function submitSavedEvaluation(
  page: Page,
  { main, settings, submit }: Awaited<ReturnType<typeof savedEvaluation>>
) {
  const target = await settings.getByText(/^版本 \d+ · CAS \d+ · 内容摘要/).innerText();
  await submit.click();
  await expect(settings).toBeHidden();
  await main.getByRole('button', { name: '运行详情' }).click();
  const detail = page.getByRole('dialog', { name: /运行详情 ·/ });
  await detail.getByText('冻结来源与配置', { exact: true }).click();
  await expect(detail).toContainText('草稿快照');
  await expect(detail.getByRole('row').filter({ hasText: '草稿快照' })).toContainText(target.split(' ')[1]);
}

test('已保存候选草稿只用于当前样本的新评估，提交后冻结详情可查看选定草稿', async ({ consolePage: page }) => {
  await submitSavedEvaluation(page, await savedEvaluation(page));
});

test('移除显式使用草稿的版本后从样本库重新加入，不恢复已移除的草稿选择', async ({ consolePage: page }) => {
  const { main, settings, submit } = await savedEvaluation(page);
  await settings.getByRole('button', { name: '移除版本 6102' }).click();
  await expect(settings).toContainText('选中 0 / 100');
  await settings.getByRole('button', { name: '返回工作区' }).click();
  await expect(settings).toBeHidden();
  await main.getByRole('tab', { name: '样本库', exact: true }).click();
  await main.getByRole('button', { name: '查看样本 doc-review' }).click();
  await page.getByRole('button', { name: '查看样本版本 1' }).click();
  await page.getByRole('button', { name: '加入运行选择' }).click();
  await expect(settings).toContainText('Golden 6102');
  await expect(submit).toBeDisabled({ timeout: 2500 });
  await expect(settings).not.toContainText('已选择候选配置版本');
});

test('已受理后再用候选草稿，在运行抽屉内提示先解冻，新评估清理过期提示', async ({ consolePage: page }) => {
  const { main, settings, submit, apply } = await savedEvaluation(page);
  await submit.click();
  await expect(settings).toBeHidden();
  await expect(main).toContainText('已受理运行');
  await expect(apply).toBeEnabled();
  await apply.click();
  const notice = '当前命令已冻结，请先在运行设置中明确开始新的评估。';
  await expect(settings).toContainText(notice, { timeout: 2400 });
  await settings.getByRole('button', { name: '明确开始新的评估' }).click();
  await expect(settings).not.toContainText(notice);
  await expect(settings).not.toContainText('已受理 Run');
  await settings.getByRole('button', { name: '返回工作区' }).click();
  await expect(settings).toBeHidden();
  await expect(main).not.toContainText(notice);
  await expect(apply).toBeFocused();
  await apply.press('Enter');
  await expect(settings).toContainText('已选择候选配置版本');
  await expect(submit).toBeEnabled();
});

test('手动改选发布版本后再次点使用已保存草稿，应恢复草稿并移除旧目标标记', async ({ consolePage: page }) => {
  const form = await savedEvaluation(page);
  const { settings, apply, submit } = form;
  const candidate = settings.getByText(/^版本 \d+ · CAS \d+ · 内容摘要/);
  const saved = await candidate.innerText();
  await settings.getByRole('button', { name: '候选 Profile ' + demo }).click();
  await settings.getByRole('button', { name: '候选 PUBLISHED 1 · ID 301' }).click();
  await expect(candidate).toContainText('版本 301');
  await settings.getByRole('button', { name: '返回工作区' }).click();
  await expect(settings).toBeHidden();
  await apply.click();
  await expect(candidate).toHaveText(saved, { timeout: 2500 });
  await expect(settings).not.toContainText('已选 PUBLISHED / 301');
  await expect(submit).toBeEnabled();
  await submitSavedEvaluation(page, form);
});

for (const width of [1280, 390]) {
  test('正在读取输出时按下规则，摘要出现后松开仍切到目标页签 ' + width, async ({ consolePage: page }) => {
    const release = await holdRead(page, /\/runs\/6105\/cases\/6107\/output$/);
    const main = await replayResult(page);
    await expect(page.getByRole('dialog')).toHaveCount(0);
    await page.setViewportSize({ width, height: 854 });
    if (width < 768) await main.getByText('字段、规则与来源', { exact: true }).click();
    const inspector = main.getByRole('complementary', { name: '字段规则与来源' });
    const rules = inspector.getByRole('tab', { name: '规则' });
    const field = inspector.getByRole('button', { name: '选择字段 /fields/code', exact: true });
    await rules.click({ trial: true });
    await expect(field).toHaveCount(0);
    const before = await rules.boundingBox();
    if (!before) throw new Error('未显示规则页签');
    await page.mouse.move(before.x + before.width / 2, before.y + before.height / 2);
    await page.mouse.down();
    try {
      await release();
      await expect(field).toBeVisible();
      const after = await rules.boundingBox();
      expect(Math.abs(after!.y - before.y)).toBeLessThan(3);
    } finally {
      await page.mouse.up();
    }
    await expect(rules).toHaveAttribute('aria-selected', 'true', { timeout: 2500 });
    await expect(inspector.getByRole('button', { name: '编辑候选配置草稿' })).toBeVisible();
  });
}
