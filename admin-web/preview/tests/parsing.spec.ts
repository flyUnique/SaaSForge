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
  await expect(dialog).toContainText('当前请求没有打开的 checkpoint');
  await expect(dialog).toContainText('DOC-103-1');
  await dialog.getByText('返回列表').click();
  await expect(rows.nth(2)).toContainText('待人审');
});

test('本地上传提交、回查等待输入的任务，拒绝分组后异步任务也已取消', async ({ consolePage: page }) => {
  const { main, dialog } = await parsing(page, 'requests');
  await main.getByText('新建解析', { exact: true }).click();
  await dialog.getByLabel('业务类型').fill('FILE_PARSE_DEMO_BATCH');
  await dialog.getByLabel('业务 ID').fill('new-file-1001');
  await dialog.getByLabel('文件角色前缀').fill('DEMO_INPUT');
  await dialog
    .locator('input[type=file]')
    .setInputFiles({ name: 'record.json', mimeType: 'application/json', buffer: Buffer.from('{"name":"材料"}') });
  await dialog.getByText('上传并提交解析').click();
  await expect(dialog).toContainText('解析请求已受理');
  await dialog.getByText('查看解析任务').click();
  await expect(dialog).toContainText('new-file-1001');
  await dialog.getByText('返回列表').click();
  await expect(main).toContainText('new-file-1001');
  async function checkJob(status: string) {
    await openMenu(page, '/platform/async-jobs');
    await main.getByLabel('任务类型').fill('file-parsing.pipeline');
    await main.getByLabel('业务 ID').fill('new-file-1001');
    await main.getByRole('button', { name: '查询' }).click();
    const job = main.locator('tr[data-row-key]:visible');
    await expect(job).toHaveCount(1);
    await expect(job).toContainText(status);
    await job.getByRole('button', { name: '查看' }).click();
    await expect(dialog).toContainText('8001');
    await expect(dialog).toContainText('new-file-1001');
    await expect(dialog).toContainText(status);
    await page.keyboard.press('Escape');
    await expect(dialog).toBeHidden();
  }
  await checkJob('等待输入');
  await openMenu(page, '/platform/file-parsing/requests');
  const created = main.locator('tr[data-row-key]:visible').filter({ hasText: 'new-file-1001' });
  await created.getByText('详情').click();
  await dialog.getByLabel('拒绝原因编码').fill('WRONG_INPUT');
  await dialog.getByLabel('拒绝原因', { exact: true }).fill('文件需要重新提交');
  await dialog.getByRole('button', { name: '拒绝 checkpoint' }).click();
  await expect(dialog).toContainText('当前请求没有打开的 checkpoint');
  await dialog.getByText('返回列表').click();
  await expect(created).toContainText('已取消');
  await checkJob('已取消');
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
  await expect(pop).toBeHidden();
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

test('关键字仅匹配业务 ID、输入文件编码或完整任务编号，查询后重置分页', async ({ consolePage: page }) => {
  const { main, rows } = await parsing(page, 'requests');
  const search = async (term: string) => {
    await main.getByLabel('关键字').fill(term);
    await main.getByText('查询', { exact: true }).click();
  };
  await main.locator('.ant-pagination-next').click();
  await expect(rows).toHaveCount(7);
  await search('资料提交确认单');
  await expect(rows).toHaveCount(0);
  await search('000101');
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('DOC-101');
  await search('parse-sample');
  await expect(rows).toHaveCount(20);
  await main.getByText('重置', { exact: true }).click();
  await expect(main.getByLabel('关键字')).toHaveValue('');
  await expect(rows.first()).toContainText('DOC-101');
});

test('示例配置校验业务类型，失败后冻结输入并可放弃修改', async ({ consolePage: page }) => {
  const { main, dialog, rows } = await parsing(page, 'requests');
  await main.getByText('新建解析', { exact: true }).click();
  await dialog.getByLabel('业务类型').fill('DOCUMENT');
  await dialog.getByLabel('业务 ID').fill('wrong-reference');
  await dialog.getByLabel('文件角色前缀').fill('source');
  await dialog.getByText('上传并提交解析').click();
  await expect(dialog).toContainText('请至少选择一个本地文件');
  await dialog
    .locator('input[type=file]')
    .setInputFiles({ name: 'wrong.json', mimeType: 'application/json', buffer: Buffer.from('{}') });
  await dialog.getByText('上传并提交解析').click();
  await expect(dialog.locator('.ant-alert-error')).toBeVisible();
  await expect(dialog).toContainText('原解析请求已冻结');
  await expect(dialog.getByLabel('业务类型')).toBeDisabled();
  await expect(dialog.getByLabel('业务 ID')).toHaveValue('wrong-reference');
  await dialog.getByRole('button', { name: '取消新建解析' }).click();
  await page.getByRole('button', { name: '继续编辑' }).click();
  await expect(dialog).toContainText('wrong.json');
  await dialog.getByRole('button', { name: '取消新建解析' }).click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(dialog).toBeHidden();
  await expect(rows.first()).toContainText('DOC-101');
});

test('重复幂等键换业务或文件不能冒用旧回执，重试冻结请求保持原任务', async ({ consolePage: page }) => {
  const { main, dialog, rows } = await parsing(page, 'requests');
  const submit = async (bizId: string, name: string) => {
    await main.getByText('新建解析', { exact: true }).click();
    await dialog.getByLabel('业务类型').fill('FILE_PARSE_DEMO_BATCH');
    await dialog.getByLabel('业务 ID').fill(bizId);
    await dialog.getByLabel('文件角色前缀').fill('DEMO_INPUT');
    await dialog.getByLabel('幂等键').fill('parse-same-key');
    await dialog
      .locator('input[type=file]')
      .setInputFiles({ name, mimeType: 'application/json', buffer: Buffer.from('{}') });
    await dialog.getByText('上传并提交解析').click();
  };
  await submit('original-batch', 'first.json');
  await expect(dialog).toContainText('解析请求已受理');
  await dialog.getByRole('button', { name: '取消新建解析' }).click();
  await expect(rows.first()).toContainText('original-batch');
  for (const id of ['other-batch', 'original-batch']) {
    await submit(id, 'changed.json');
    await expect(dialog.locator('.ant-alert-error')).toBeVisible();
    await expect(dialog).toContainText('原解析请求已冻结');
    await expect(dialog.getByLabel('业务 ID')).toHaveValue(id);
    await expect(dialog.getByLabel('幂等键')).toBeDisabled();
    await dialog.getByText('重试同一解析请求').click();
    await expect(dialog.locator('.ant-alert-error')).toBeVisible();
    await expect(dialog.getByText('查看解析任务')).toHaveCount(0);
    await dialog.getByRole('button', { name: '取消新建解析' }).click();
    await page.getByRole('button', { name: '放弃修改' }).click();
    await expect(dialog).toBeHidden();
  }
  await main.getByText('重置', { exact: true }).click();
  await expect(rows.filter({ hasText: 'original-batch' })).toHaveCount(1);
  await expect(rows.filter({ hasText: 'other-batch' })).toHaveCount(0);
});

test('按名称和状态筛选配置，抽屉进详情，取消停用、确认停用再恢复新建解析选项', async ({ consolePage: page }) => {
  const { main, rows, dialog } = await parsing(page, 'profiles');
  const fullDetail = async () => {
    await rows.filter({ hasText: '批量文档解析' }).getByRole('button', { name: '查看' }).click();
    await expect(dialog).toContainText('当前版本 ID');
    await dialog.getByText('查看完整详情').click();
    await expect(main).toContainText('详情 · 批量文档解析');
  };
  const more = async (name: string) => {
    await main.getByRole('button', { name: '更多操作' }).click();
    await page.locator('.ant-dropdown:visible').getByText(name, { exact: true }).click();
  };
  await main.getByLabel('关键字').fill('批量');
  await choose(page, main.getByRole('combobox', { name: '状态' }), '启用');
  await main.getByText('查询', { exact: true }).click();
  await expect(rows).toHaveCount(1);
  await fullDetail();
  await main.getByText('版本信息', { exact: true }).click();
  await expect(page.locator('.ant-popover:visible')).toContainText('301');
  await main.getByText('版本信息', { exact: true }).click();
  await more('停用配置');
  await dialog.getByText('取消', { exact: true }).click();
  await expect(dialog).toBeHidden();
  await more('停用配置');
  await dialog.getByText('停用', { exact: true }).click();
  await expect(dialog).toBeHidden();
  await expect(main.getByText('停用', { exact: true })).toBeVisible();
  await main.getByRole('button', { name: '返回列表' }).click();
  await expect(main.getByLabel('关键字')).toHaveValue('批量');
  await expect(rows).toHaveCount(0);
  await openMenu(page, '/platform/file-parsing/requests');
  await expect(rows.first()).toContainText('DOC-101');
  await main.getByText('新建解析', { exact: true }).click();
  await dialog.getByRole('combobox', { name: '解析配置' }).press('ArrowDown');
  await expect(page.locator('.ant-select-dropdown:visible .ant-empty')).toBeVisible();
  await dialog.getByRole('combobox', { name: '解析配置' }).press('Escape');
  await dialog.getByRole('button', { name: '取消新建解析' }).click();
  await expect(dialog).toBeHidden();
  await openMenu(page, '/platform/file-parsing/profiles');
  await fullDetail();
  await more('启用配置');
  await expect(main.getByText('启用', { exact: true })).toBeVisible();
  await openMenu(page, '/platform/file-parsing/requests');
  await main.getByText('新建解析', { exact: true }).click();
  await expect(dialog).toContainText('批量文档解析（demo-batch-document）');
});

test('路由确认需要选择分组路由并填写原因，重新打开不再显示已处理的检查点', async ({ consolePage: page }) => {
  const { main, rows, dialog } = await parsing(page, 'requests');
  await main.getByLabel('关键字').fill('DOC-107');
  await main.getByText('查询', { exact: true }).click();
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('DOC-107');
  await rows.getByText('详情', { exact: true }).click();
  const confirm = dialog.getByRole('button', { name: '确认路由' });
  await expect(confirm).toBeDisabled();
  await choose(page, dialog.getByRole('combobox', { name: 'group-1 的路由' }), 'document.review');
  await expect(confirm).toBeDisabled();
  await dialog.getByLabel('路由确认原因').fill('按文件类型转资料核对');
  await expect(confirm).toBeEnabled();
  await confirm.click();
  await expect(dialog).toContainText('DOC-107-1');
  await dialog.getByText('返回列表').click();
  await expect(rows).toContainText('待人审');
  await rows.getByText('详情', { exact: true }).click();
  await expect(dialog).toContainText('当前请求没有打开的 checkpoint');
  await expect(confirm).toHaveCount(0);
});
