import { expect, type Page } from '@playwright/test';
import { test, openMenu, choose, watchDrawerExit } from './console';
import { holdRead } from './mockTransport';
import { image } from './messageImage';
import { parseRequestPriority } from '../mocks/parseInputs';

async function requestDetail(page: Page, id: string) {
  await openMenu(page, '/platform/file-parsing/requests');
  const main = page.locator('main');
  const rows = main.locator('tr[data-row-key]:visible');
  const keyword = main.getByLabel('关键字');
  await keyword.fill('DOC-' + id);
  await main.getByText('查询', { exact: true }).click();
  await expect(rows).toHaveCount(1);
  const open = rows.getByRole('button', { name: /详情/ });
  await open.click();
  const panel = page.getByRole('dialog').first();
  await expect(panel).toContainText('DOC-' + id);
  const item = (i: number) => panel.locator('tr[data-row-key]').filter({ hasText: 'DOC-' + id + '-' + i });
  const load = async (i: number) => {
    await item(i).getByText('加载敏感详情').click();
    await expect(panel.getByText('候选项敏感详情：DOC-' + id + '-' + i, { exact: true })).toBeVisible();
  };
  const action = (label: string) => panel.getByText(label, { exact: true }).click();
  return { main, rows, open, panel, item, load, action, keyword };
}

test('审核一个候选项后加载下一个，拒绝原因和字段错误独立，删除最后一个未审项后状态回写', async ({
  consolePage: page
}) => {
  const { panel, item, load, action, rows, open } = await requestDetail(page, '101');
  const reason = panel.getByRole('textbox', { name: '拒绝原因', exact: true });
  const code = panel.getByRole('textbox', { name: '拒绝原因编码' });
  await load(1);
  const originalCode = await code.inputValue();
  const originalReason = await reason.inputValue();
  await code.fill('FILE_MISSING');
  await reason.fill('首项缺少资料');
  await action('拒绝候选项');
  await expect(item(1)).toContainText('已拒绝');
  await load(2);
  await expect(code).toHaveValue(originalCode);
  await expect(reason).toHaveValue(originalReason);
  await code.fill('    ');
  await action('拒绝候选项');
  await expect(panel).toContainText('请输入拒绝原因编码');
  await expect(code).toBeFocused();
  await code.fill('INVALID_FORMAT');
  await expect(panel).not.toContainText('请输入拒绝原因编码');
  await reason.clear();
  await action('拒绝候选项');
  await expect(reason).toBeFocused();
  await expect(panel).toContainText('请输入拒绝原因');
  await item(3).getByText('加载敏感详情').click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(panel).toContainText('候选项敏感详情：DOC-101-3');
  await expect(panel).not.toContainText('请输入拒绝原因');
  await expect(item(2)).toContainText('待审核');
  await item(3).getByText('删除候选项').click();
  await expect(item(3)).toHaveCount(0);
  await expect(panel.getByLabel('候选内容 JSON')).toBeHidden();
  await expect(panel).toContainText('2 个候选');
  await load(2);
  await action('保存解析数据');
  await expect(panel).toContainText('部分已接受');
  await expect(panel.getByLabel('候选内容 JSON')).toBeDisabled();
  await action('返回列表');
  await expect(open).toBeFocused();
  await expect(rows).toContainText('部分已接受');
});

test('候选项输入的 JSON 无效或不符合对象结构时保留编辑，修正后再保存', async ({ consolePage: page }) => {
  const { panel, item, load, action } = await requestDetail(page, '101');
  await load(1);
  const editor = panel.getByLabel('候选内容 JSON');
  for (const bad of ['{"code":', 'null', '[]', '"str"']) {
    await editor.fill(bad);
    await action('保存解析数据');
    await expect(item(1)).toContainText('待审核');
    await expect(editor).toHaveValue(bad);
    await expect(editor).toBeFocused();
    await expect(editor).toHaveAttribute('aria-invalid', 'true');
    await expect(panel).toContainText(bad.endsWith(':') ? '候选项 JSON 无效' : '候选内容必须是 JSON 对象');
  }
  await editor.fill('{"code":"V2"}');
  await expect(editor).not.toHaveAttribute('aria-invalid', 'true');
  await expect(panel).not.toContainText('候选内容必须是 JSON 对象');
  await action('保存解析数据');
  await expect(item(1)).toContainText('已接受');
  await expect(editor).toBeDisabled();
  await expect(editor).toHaveValue(/V2/);
});

test('失败阶段重试保留历史回执，抽屉更新候选和技术引用，清空候选回列表恢复默认筛选', async ({ consolePage: page }) => {
  const { main, panel, item, action, rows, open, keyword } = await requestDetail(page, '102');
  await expect(panel).toContainText('1 个问题');
  await action('执行与恢复');
  await expect(panel).toContainText('FORMAT_UNSUPPORTED');
  await action('重试阶段');
  await expect(panel).toContainText('阶段 / 任务尝试 2/2');
  await expect(panel).toContainText('阶段 / 任务尝试 1/1');
  await expect(panel).toContainText('0 个问题');
  await expect(panel).toContainText('1 个候选');
  await expect(panel.getByText('重试阶段', { exact: true })).toHaveCount(0);
  await action('输入与分组');
  await expect(panel.getByText('parse-sample-page', { exact: true })).toBeVisible();
  await expect(panel.getByText('group-1', { exact: true })).toBeVisible();
  await action('技术证据');
  await action('技术引用与安全摘要');
  await expect(panel.getByText('10290', { exact: true })).toBeVisible();
  await action('技术引用与安全摘要');
  await action('结果与审核');
  await item(1).getByText('查看摘要').click();
  await expect(item(1).locator('pre')).toContainText('documentType');
  await item(1).getByText('查看摘要').click();
  await expect(item(1).locator('pre')).toBeHidden();
  await item(1).getByText('删除候选项').click();
  await expect(panel).toContainText('已取消');
  await expect(panel).toContainText('0 个候选');
  await action('返回列表');
  await expect(open).toBeFocused();
  await expect(rows).toContainText('已取消');
  await expect(keyword).toHaveValue('DOC-102');
  await main.getByText('恢复默认', { exact: true }).click();
  await expect(keyword).toHaveValue('');
  await expect(rows).toHaveCount(20);
});

test('切换候选和关闭任务抽屉保护未保存的审核内容，恢复原值时直接关闭', async ({ consolePage: page }) => {
  const { open, panel, item, action, load } = await requestDetail(page, '101');
  await load(1);
  const editor = panel.getByLabel('候选内容 JSON');
  const original = await editor.inputValue();
  const modified = '{"department":"研发部"}';
  await editor.fill(modified);
  const stay = page.getByRole('button', { name: '继续编辑' });
  const leave = page.getByRole('button', { name: '放弃修改' });
  await item(2).getByText('加载敏感详情').click();
  await stay.click();
  await expect(editor).toHaveValue(modified);
  await action('执行与恢复');
  await action('返回列表');
  await stay.click();
  await action('结果与审核');
  await expect(editor).toHaveValue(modified);
  await item(1).getByText('删除候选项').click();
  await stay.click();
  await expect(item(1)).toContainText('待审核');
  await editor.focus();
  await page.keyboard.press('Escape');
  await leave.click();
  await expect(panel).toBeHidden();
  await expect(open).toBeFocused();
  await open.click();
  await load(1);
  await expect(editor).toHaveValue(original);
  await editor.fill(modified);
  await editor.fill(original);
  await panel.getByRole('button', { name: '关闭', exact: true }).click();
  await expect(panel).toBeHidden();
  await expect(open).toBeFocused();
});

test('分组确认、路由选择和备注关闭前可继续编辑，拒绝编码清空不会提交检查点', async ({ consolePage: page }) => {
  const { panel, action, open, keyword, main, rows } = await requestDetail(page, '103');
  const stay = page.getByRole('button', { name: '继续编辑' });
  const group = panel.getByRole('combobox', { name: 'group-1 包含的工件' });
  await group.press('ArrowDown');
  await page.locator('.ant-select-dropdown:visible').getByTitle('10301 / parse-sample-page').click();
  await group.press('Escape');
  await action('返回列表');
  await stay.click();
  await expect(panel.getByRole('button', { name: '确认 checkpoint' })).toBeEnabled();
  const code = panel.getByLabel('拒绝原因编码');
  const reject = panel.getByRole('button', { name: '拒绝 checkpoint' });
  await code.fill('  ');
  await expect(reject).toBeDisabled();
  await code.fill('WRONG_GROUPING');
  await panel.getByLabel('确认备注').fill('页序需要复核');
  await action('返回列表');
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(open).toBeFocused();
  await open.click();
  await expect(panel.getByLabel('确认备注')).toHaveValue('');
  await expect(panel.getByRole('button', { name: '确认 checkpoint' })).toBeDisabled();
  await action('返回列表');
  await keyword.fill('DOC-107');
  await main.getByText('查询', { exact: true }).click();
  await expect(rows).toContainText('DOC-107');
  await open.click();
  await choose(page, panel.getByRole('combobox', { name: 'group-1 的路由' }), 'document.archive');
  await action('返回列表');
  await stay.click();
  const reason = panel.getByLabel('路由确认原因');
  await reason.fill('按原件存档');
  await reason.press('Escape');
  await stay.click();
  await expect(reason).toHaveValue('按原件存档');
  await action('确认路由');
  await expect(panel).toContainText('DOC-107-1');
  await action('返回列表');
  await expect(panel).toBeHidden();
  await expect(open).toBeFocused();
});

test('从文件选择器替换多份输入，技术证据逐一预览上传原图和处理页，退出后回到打开的附件', async ({
  consolePage: page
}) => {
  await openMenu(page, '/platform/file-parsing/requests');
  await page.locator('main').getByText('新建解析', { exact: true }).click();
  const modal = page.getByRole('dialog', { name: '新建解析' });
  await modal.getByLabel('业务类型').fill('FILE_PARSE_DEMO_BATCH');
  await modal.getByLabel('业务 ID').fill('multi-input-qa');
  await modal.getByLabel('文件角色前缀').fill('DEMO_INPUT');
  const submit = modal.getByRole('button', { name: '上传并提交解析' });
  await submit.click();
  await expect(modal).toContainText('请至少选择一个本地文件');
  const pick = async () => {
    const event = page.waitForEvent('filechooser');
    await modal.getByRole('button', { name: '选择本地文件' }).click();
    return event;
  };
  await (await pick()).setFiles({ ...image, name: 'old.png' });
  await expect(modal).toContainText('old.png');
  await (
    await pick()
  ).setFiles([
    { ...image, name: 'first.png' },
    { name: 'info.json', mimeType: 'application/json', buffer: Buffer.from('{"title":"资料"}') },
    { ...image, name: 'second.png' }
  ]);
  await expect(modal).not.toContainText('old.png');
  await expect(modal).not.toContainText('请至少选择一个本地文件');
  await expect(modal).toContainText('info.json');
  await submit.click();
  await modal.getByText('查看解析任务').click();
  const panel = page.getByRole('dialog', { name: /文件解析任务/ });
  await expect(panel).toContainText('3 个输入');
  await panel.getByText('输入与分组', { exact: true }).click();
  await expect(
    panel.getByText('工件数', { exact: true }).locator('xpath=ancestor::th/following-sibling::td[1]')
  ).toHaveText('5');
  await panel.getByText('技术证据', { exact: true }).click();
  const inputs = panel.locator('tr[data-row-key]').filter({ has: page.getByText('INPUT', { exact: true }) });
  await expect(inputs).toHaveCount(3);
  await expect(inputs.nth(1)).toContainText('不可预览');
  const png = inputs.nth(2).getByRole('button', { name: '打开 第 2 页 预览' });
  await png.click();
  const preview = page.getByRole('dialog', { name: '文件解析工件预览' });
  const media = preview.locator('img.file-parse-artifact-preview-image');
  await expect(media).toHaveJSProperty('naturalWidth', 1);
  await expect(media).toHaveAttribute('src', /^blob:/);
  await expect(preview).toContainText('第 2 / 4 张');
  const reload = preview.getByRole('button', { name: '重新读取预览' });
  await reload.click();
  await expect(media).toHaveJSProperty('naturalWidth', 1);
  await expect(reload).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(preview).toBeHidden();
  await expect(png).toBeFocused();
  const attachment = panel.getByLabel('打开 附件清单 预览');
  await attachment.click();
  await expect(media).toHaveJSProperty('naturalWidth', 720);
  await expect(preview.getByRole('button', { name: '下一页' })).toBeDisabled();
  const thumb = (name: string) => preview.getByRole('button', { name: new RegExp(name) });
  await thumb('提交确认单').click();
  await expect(media).toHaveAttribute('alt', '提交确认单');
  await thumb('附件清单').click();
  await expect(thumb('附件清单')).toHaveAttribute('aria-current', 'page');
  await expect(thumb('提交确认单')).not.toHaveAttribute('aria-current', 'page');
  await expect(media).toHaveAttribute('alt', '附件清单');
  const prev = preview.getByRole('button', { name: '上一页' });
  const next = preview.getByRole('button', { name: '下一页' });
  for (let i = 0; i < 3; i++) await prev.click();
  await expect(prev).toBeDisabled();
  await expect(preview.locator('button[aria-current="page"]')).toBeFocused();
  for (let i = 0; i < 3; i++) await next.click();
  await expect(next).toBeDisabled();
  await expect(thumb('附件清单')).toBeFocused();
  await preview.getByRole('button', { name: '关闭预览' }).click();
  await expect(attachment).toBeFocused();
  await panel.getByText('返回列表').click();
  await expect(panel).toBeHidden();
});

test('新建解析先定位必填错误，优先级超限不改值不上传，选中的文件可在修正后提交', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/file-parsing/requests');
  await page.setViewportSize({ width: 390, height: 810 });
  await page.locator('main').getByText('新建解析', { exact: true }).click();
  const modal = page.getByRole('dialog', { name: '新建解析' });
  const submit = modal.getByRole('button', { name: '上传并提交解析' });
  const pick = modal.getByRole('button', { name: '选择本地文件' });
  const business = modal.getByLabel('业务类型');
  const priority = modal.getByLabel('优先级');
  await submit.click();
  await expect(business).toBeFocused({ timeout: 2400 });
  await expect(modal.getByText('请输入业务类型')).toBeInViewport();
  await business.fill('FILE_PARSE_DEMO_BATCH');
  await modal.getByLabel('文件角色前缀').fill('DEMO_INPUT');
  await submit.click();
  await expect(pick).toBeFocused();
  await expect(modal.locator('input[type=file]')).toBeHidden({ timeout: 1500 });
  await expect(modal.getByText('请至少选择一个本地文件')).toBeInViewport();
  const picker = page.waitForEvent('filechooser');
  await pick.click();
  await (await picker).setFiles({ ...image, name: 'priority.png' });
  await expect(modal).toContainText('priority.png');
  await expect(modal).not.toContainText('请至少选择一个本地文件');
  for (const value of ['101', '-1', '3.5', '']) {
    await priority.fill(value);
    await submit.click();
    await expect(priority).toBeFocused();
    await expect(priority).toHaveValue(value);
    await expect(modal.getByText('请输入 0 至 100 的整数')).toBeInViewport();
    await expect(modal).toContainText('priority.png');
    await expect(modal).not.toContainText('已上传文件');
  }
  await priority.fill('100');
  await submit.click();
  const view = modal.getByRole('button', { name: '查看解析任务' });
  await expect(view).toBeFocused();
  await expect(modal).toContainText('解析请求已受理');
  await expect(modal).toContainText('已上传文件');
  await view.press('Enter');
  const detail = page.getByRole('dialog', { name: /文件解析任务/ });
  await expect(detail).toBeVisible();
  await expect(modal).toBeHidden();
});

test('解析接口优先级省略时默认零，拒绝负数、小数和溢出', () => {
  for (const value of [undefined, null, 0]) expect(parseRequestPriority(value)).toBe(0);
  for (const value of [100, 101, 2147483647]) expect(parseRequestPriority(value)).toBe(value);
  for (const value of [-1, 1.5, 2147483648]) expect(() => parseRequestPriority(value)).toThrow('优先级必须是非负整数');
});

test('文件解析详情退场保留任务编号，关闭后列表仍定位原任务', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 657, height: 860 });
  await openMenu(page, '/platform/file-parsing/requests', 'drawerSearch');
  const main = page.locator('main');
  await main.getByRole('button', { name: /筛选条件/ }).click();
  await main.getByLabel('关键字').fill('DOC-101');
  await main.getByRole('button', { name: '查询', exact: true }).click();
  const applied = main.getByRole('group', { name: '生效中的筛选条件' });
  await expect(applied).toContainText('DOC-101');
  const open = main.getByRole('button', { name: /详情/ });
  await open.click();
  const panel = page.getByRole('dialog', { name: '文件解析任务：101' });
  await expect(panel).toContainText('DOC-101');
  const stable = await watchDrawerExit(panel);
  await panel.getByRole('button', { name: '返回列表' }).click();
  await expect(page.locator('.ant-drawer-content:visible')).toHaveCount(0);
  await expect(open).toBeFocused();
  await expect(applied).toContainText('DOC-101');
  await stable();
});

for (const width of [320, 390]) {
  test('窄屏加载候选详情后可读完整标题，拒绝与保存后焦点留在当前项 · ' + width, async ({ consolePage: page }) => {
    const { panel, load, item, action, open } = await requestDetail(page, '101');
    await page.setViewportSize({ width, height: 640 });
    const title = (n: number) => panel.getByText('候选项敏感详情：DOC-101-' + n, { exact: true });
    await load(1);
    await expect(title(1)).toBeFocused({ timeout: 2000 });
    await expect(title(1)).toBeInViewport();
    const card = panel.getByRole('region', { name: '候选项敏感详情：DOC-101-1' });
    const save = card.getByRole('button', { name: '保存解析数据' });
    const reject = card.getByRole('button', { name: '拒绝候选项' });
    for (const target of [title(1), save, reject]) {
      await expect(target).toBeInViewport({ ratio: 1 });
      expect(await target.evaluate((node) => node.scrollWidth - node.clientWidth)).toBeLessThanOrEqual(1);
    }
    for (const button of [save, reject]) {
      expect(await button.evaluate((node) => node.getBoundingClientRect().height)).toBeGreaterThanOrEqual(44);
    }
    await expect(card.getByRole('row')).toHaveCount(4);
    const reason = card.getByLabel('拒绝原因', { exact: true });
    await reason.clear();
    await reject.click();
    await expect(reason).toBeFocused();
    await reason.fill('缺少演示资料');
    await reject.press('Enter');
    await expect(item(1)).toContainText('已拒绝');
    await expect(title(1)).toBeFocused();
    await load(2);
    await expect(title(2)).toBeFocused();
    await action('保存解析数据');
    await expect(item(2)).toContainText('已接受');
    await expect(title(2)).toBeFocused();
    await action('返回列表');
    await expect(open).toBeFocused();
  });
}

test('候选项读取延迟时保留用户新选择的焦点', async ({ consolePage: page }) => {
  const { panel, item } = await requestDetail(page, '101');
  const release = await holdRead(page, /\/candidate-items\/\d+$/);
  const button = item(1).getByRole('button', { name: '加载敏感详情' });
  const back = panel.getByRole('button', { name: '返回列表' });
  try {
    await button.press('Enter');
    await expect(button).toHaveClass(/ant-btn-loading/);
    await back.focus();
  } finally {
    await release();
  }
  await expect(panel.getByText('候选项敏感详情：DOC-101-1', { exact: true })).toBeVisible();
  await expect(back).toBeFocused();
});
