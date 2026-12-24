import { expect, type Page } from '@playwright/test';
import { choose, test, openMenu } from './console';

async function parsing(page: Page, path: string) {
  await openMenu(page, '/platform/file-parsing/' + path);
  const main = page.locator('main');
  return { main, rows: main.locator('tr[data-row-key]:visible'), dialog: page.getByRole('dialog').last() };
}

test('解析任务翻页、关键词、候选敏感内容审核、拒绝、删除和技术证据预览', async ({ consolePage: page }) => {
  const { main, rows, dialog } = await parsing(page, 'requests');
  await main.locator('.ant-pagination-next').click();
  await expect(rows).toHaveCount(7);
  await main.getByLabel('关键字').fill('DOC-101');
  await main.getByText('查询', { exact: true }).click();
  await expect(rows).toHaveCount(1);
  await rows.getByText('详情', { exact: true }).click();
  await expect(dialog).toContainText('当前请求没有打开的 checkpoint');
  const item = (i: number) => dialog.locator('tr[data-row-key]').filter({ hasText: 'DOC-101-' + i });
  await item(1).getByText('加载敏感详情').click();
  await dialog.getByLabel('候选内容 JSON').fill('{"department":"资料组"}');
  await dialog.getByText('保存解析数据', { exact: true }).click();
  await expect(item(1)).toContainText('已接受');
  await item(2).getByText('加载敏感详情').click();
  await dialog.getByText('拒绝候选项').click();
  await expect(item(2)).toContainText('已拒绝');
  await dialog.getByLabel('选择候选项 DOC-101-3').check();
  await dialog.getByText('批量删除').click();
  await expect(item(3)).toHaveCount(0);
  await dialog.getByText('返回列表').click();
  await expect(dialog).toBeHidden();
  await expect(rows).toContainText('部分已接受');
  await rows.getByText('详情', { exact: true }).click();
  await expect(item(1)).toContainText('已接受');
  await expect(item(2)).toContainText('已拒绝');
  await item(1).getByText('加载敏感详情').click();
  await expect(dialog.getByLabel('候选内容 JSON')).toHaveValue(/资料组/);
  await dialog.getByText('技术证据').click();
  await dialog.getByLabel('打开 提交确认单 预览').click();
  const image = dialog.locator('img.file-parse-artifact-preview-image');
  await expect(image).toHaveJSProperty('naturalWidth', 720);
  await dialog.getByText('下一页', { exact: true }).click();
  await expect(dialog).toContainText('附件清单');
  await dialog.getByText('上一页', { exact: true }).click();
  await dialog.getByText('重新读取预览').click();
  await expect(image).toHaveJSProperty('naturalWidth', 720);
  await dialog.getByText('关闭预览').click();
  await dialog.getByText('返回列表').click();
  await main.getByText('重置', { exact: true }).click();
  await expect(rows).toHaveCount(20);
});

test('失败任务沿用原任务重试并打开回执诊断，取消任务可以保留或确认', async ({ consolePage: page }) => {
  const { rows, dialog } = await parsing(page, 'requests');
  const failed = rows.nth(1);
  await failed.getByText('重试').click();
  await expect(failed).toContainText('待人审');
  await expect(failed).toContainText('10290');
  await failed.getByText('详情').click();
  await dialog.getByText('执行与恢复').click();
  await dialog.getByText('回执诊断').last().click();
  await dialog.getByText('打开 Flow 1020401').click();
  await dialog.getByText('查看节点 10204011').click();
  await expect(dialog).toContainText('SUCCEEDED');
  await dialog.getByText('返回列表').click();
  await expect(dialog).toBeHidden();
  const live = rows.nth(3);
  await live.getByText('取消', { exact: true }).click();
  await dialog.getByText('保留任务').click();
  await expect(live).toContainText('处理中');
  await live.getByText('取消', { exact: true }).click();
  await dialog.getByText('确认取消', { exact: true }).click();
  await expect(live).toContainText('已取消');
});

test('分组确认必选工件，确认后回查候选项', async ({ consolePage: page }) => {
  const { rows, dialog } = await parsing(page, 'requests');
  await rows.nth(2).getByText('详情').click();
  const submit = dialog.getByRole('button', { name: '确认 checkpoint' });
  await expect(submit).toBeDisabled();
  const field = dialog.getByRole('combobox').first();
  await field.press('ArrowDown');
  await page.locator('.ant-select-dropdown:visible').getByTitle('10301 / parse-sample-page').click();
  await field.press('Escape');
  await submit.click();
  await expect(dialog).toContainText('CONFIRMED');
  await expect(dialog).toContainText('DOC-103-1');
  await dialog.getByText('返回列表').click();
  await expect(rows.nth(2)).toContainText('待人审');
});

test('本地上传提交、查看任务并从列表复核业务引用', async ({ consolePage: page }) => {
  const { main, dialog } = await parsing(page, 'requests');
  await main.getByText('新建解析', { exact: true }).click();
  await dialog.getByLabel('业务类型').fill('DOCUMENT');
  await dialog.getByLabel('业务 ID').fill('new-file-1001');
  await dialog.getByLabel('文件角色前缀').fill('source');
  await dialog
    .locator('input[type=file]')
    .setInputFiles({ name: 'record.json', mimeType: 'application/json', buffer: Buffer.from('{"name":"材料"}') });
  await dialog.getByText('上传并提交解析').click();
  await expect(dialog).toContainText('解析请求已受理');
  await dialog.getByText('查看解析任务').click();
  await expect(dialog).toContainText('new-file-1001');
  await dialog.getByText('返回列表').click();
  await expect(main).toContainText('new-file-1001');
});

test('完成订阅校验、关联本地凭据、保存和编辑回显', async ({ consolePage: page }) => {
  const { main, dialog, rows } = await parsing(page, 'delivery-subscriptions');
  await main.locator('.ant-pagination-next').click();
  await expect(rows).toHaveCount(4);
  await main.locator('.ant-pagination-prev').click();
  await main.getByText('新增订阅').click();
  await dialog.getByText('保存', { exact: true }).click();
  await expect(dialog.locator('.ant-form-item-explain-error').first()).toBeVisible();
  await dialog.getByLabel('订阅编码').fill('parse-notice');
  await dialog.getByLabel('投递地址').fill('https://hooks.example.invalid/parse');
  await choose(page, dialog.getByRole('combobox', { name: '签名凭据' }), '演示 SIGNING_KEY · SIGNING_KEY');
  await dialog.getByText('保存', { exact: true }).click();
  await expect(rows.first()).toContainText('parse-notice');
  await rows.first().getByText('编辑').click();
  await expect(dialog.getByLabel('投递地址')).toHaveValue('https://hooks.example.invalid/parse');
  await dialog.getByText('取消', { exact: true }).click();
  await expect(dialog).toBeHidden();
});

test('配置编辑、保存、校验、取消发布、重新发布，查看版本并建草稿', async ({ consolePage: page }) => {
  const { main, rows, dialog } = await parsing(page, 'profiles');
  await rows.filter({ hasText: '文件内容核对' }).getByText('编辑').click();
  await dialog.getByText('打开完整编辑').click();
  await main.locator('#maxPages').fill('26');
  await main.getByText('保存草稿', { exact: true }).click();
  await expect(page.getByText('草稿已保存', { exact: true })).toBeVisible();
  await main.getByText('校验草稿', { exact: true }).click();
  await expect(main).toContainText('草稿校验通过');
  const pop = page.locator('.ant-popover:visible');
  await main.getByText('发布', { exact: true }).click();
  await pop.getByText('取消', { exact: true }).click();
  await expect(main.locator('#maxPages')).toBeEnabled();
  await main.getByText('发布', { exact: true }).click();
  await pop.getByText('发布', { exact: true }).click();
  await expect(main).toContainText('已发布 v1');
  await expect(main.locator('#maxPages')).toBeDisabled();
  await main.getByText('创建草稿').click();
  await expect(main).toContainText('草稿 v2');
  await expect(main.locator('#maxPages')).toHaveValue('26');
  await main.getByRole('button', { name: '更多操作' }).click();
  await page.locator('.ant-dropdown:visible').getByText('版本历史').click();
  await expect(dialog).toContainText('2 条记录');
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
});
