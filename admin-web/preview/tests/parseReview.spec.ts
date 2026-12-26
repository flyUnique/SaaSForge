import { expect, type Page } from '@playwright/test';
import { test, openMenu } from './console';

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
  await load(3);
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
