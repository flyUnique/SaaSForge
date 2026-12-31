import { expect, type Page } from '@playwright/test';
import { readFile } from 'node:fs/promises';
import { unzipSync } from 'fflate';
import { openMenu, test, choose, login, platform, expectReadyButton } from './console';
import { holdRead, interrupt } from './mockTransport';

async function workspace(page: Page, path = 'debug') {
  await openMenu(page, '/platform/file-parsing/' + path);
  const main = page.locator('main');
  return { main, dialog: page.getByRole('dialog').last(), rows: main.locator('tr[data-row-key]') };
}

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
  await expect(dialog).toContainText('当前请求没有打开的 checkpoint');
  await dialog.getByText('返回列表').click();
  await openMenu(page, '/platform/async-jobs');
  const job = main.locator('tr[data-row-key]:visible').filter({ hasText: 'file-parsing.pipeline' });
  await expect(job).toContainText('成功');
  await expect(job.getByRole('progressbar')).toHaveAttribute('aria-valuenow', '100');
  await job.getByRole('button', { name: '查看' }).click();
  await expect(dialog).toContainText('100%');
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
  await required.fill('/fields/title');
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
  await openMenu(page, '/platform/async-jobs');
  await main.getByLabel('任务类型').fill('file-parsing.debug');
  await main.getByRole('button', { name: '查询' }).click();
  const job = main.locator('tr[data-row-key]');
  await expect(job).toHaveCount(1);
  await job.getByRole('button', { name: '查看' }).click();
  await expect(dialog).toContainText('FILE_PARSE_DEBUG_RUN /');
  await expect(dialog).toContainText('SCHEDULED');
  await expect(dialog).toContainText('"workloadClass": "HEAVY"');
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
  await expect(main).toContainText('RUN_CASE · 6107');
  await expect(main).toContainText('attempt 1');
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
  const archive = detail.getByRole('button', { name: '归档样本' });
  await archive.press('Enter');
  await expect(pop.getByRole('button', { name: '取消' })).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(pop).toBeHidden();
  await expect(archive).toBeFocused();
  await archive.click();
  await pop.getByText('取消', { exact: true }).click();
  await expect(detail).toContainText('可使用');
  await expect(archive).toBeFocused();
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

test('发布配置新版本后，Golden 选择历史解析任务仍展示提交时的版本', async ({ consolePage: page }) => {
  const { main, dialog, rows } = await workspace(page, 'profiles');
  await rows.filter({ hasText: '批量文档解析' }).getByRole('button', { name: '编辑' }).click();
  await dialog.getByText('打开完整编辑').click();
  await main.getByText('创建草稿').click();
  await expect(main).toContainText('草稿 v2');
  await main.locator('#maxPages').fill('28');
  await main.getByText('保存草稿', { exact: true }).click();
  await expect(page.getByText('草稿已保存', { exact: true })).toBeVisible();
  await main.getByText('发布', { exact: true }).click();
  await page.locator('.ant-popover:visible').getByText('发布', { exact: true }).click();
  await expect(main).toContainText('已发布 v2');
  await openMenu(page, '/platform/file-parsing/debug');
  await main.getByText('样本库', { exact: true }).click();
  await main.getByRole('button', { name: '查看样本 doc-sample' }).click();
  await dialog.getByText('追加版本').click();
  await dialog.getByLabel('来源请求 ID').fill('101');
  await dialog.getByText('读取来源目录').click();
  await expect(dialog).toContainText('Profile demo-batch-document v1');
});

for (const label of ['样本库', '运行记录'] as const) {
  test('Golden 研发租户' + label + '翻页看详情、空页返回和切换条数', async ({ entryPage: page }) => {
    await login(page, '研发租户');
    await expect(page.locator('.bi-dashboard-viewer h1')).toHaveText('销售经营分析');
    await platform(page);
    await openMenu(page, '/platform/file-parsing/debug');
    const main = page.locator('main');
    await main.getByText(label, { exact: true }).click();
    const sample = label === '样本库';
    const pager = main.getByRole('region', { name: label + '分页' });
    const prev = pager.getByRole('button', { name: '上一页' + (sample ? '样本' : '运行') });
    const next = pager.getByRole('button', { name: '下一页' + (sample ? '样本' : '运行') });
    await expect(pager).toContainText('第 1 页 · 本页 20 条');
    await expect(prev).toBeDisabled();
    await next.click();
    await expect(pager).toContainText('第 2 页 · 本页 2 条');
    await expectReadyButton(next);
    const view = main.getByRole('button', { name: sample ? /^查看样本 / : /^查看运行 / });
    await expect(view).toHaveCount(2);
    const detailButton = view.last();
    const title = await detailButton.getAttribute('aria-label');
    await detailButton.click();
    const detail = page.getByRole('dialog').last();
    await expect(detail).toContainText(sample ? '当前版本编号' : '执行项');
    await expect(detail).toContainText(title!.split(' ')[1]);
    await detail
      .getByRole('button', { name: sample ? '关闭' : '关闭运行详情' })
      .last()
      .click();
    await expect(detail).toBeHidden();
    await expect(pager).toContainText('第 2 页 · 本页 2 条');
    await expectReadyButton(detailButton);
    await next.press('Enter');
    await expect(main).toContainText(sample ? '本页暂无可见样本' : '本页没有可见运行');
    await expectReadyButton(next);
    await expect(pager).toContainText('授权过滤可能产生空页');
    await prev.click();
    await expect(pager).toContainText('第 2 页 · 本页 2 条');
    await expectReadyButton(prev);
    await prev.press('Enter');
    await expect(pager).toContainText('第 1 页 · 本页 20 条');
    await expect(prev).toBeDisabled();
    await expectReadyButton(next);
    await next.press('Space');
    await expect(pager).toContainText('第 2 页 · 本页 2 条');
    const size = pager.getByRole('combobox', { name: label + '每页条数' });
    await choose(page, size, '50 条 / 页');
    await expect(pager).toContainText('第 1 页 · 本页 22 条');
    await expect(prev).toBeDisabled();
    await expect(view).toHaveCount(22);
    await expect(size).toBeFocused();
    await expect(size).toBeInViewport();
  });
}

test('批量评估去重、移除、刷新和冻结精确目标，切换运行样本后能回看详情再开始新评估', async ({ consolePage: page }) => {
  const { main } = await workspace(page);
  const button = (name: string) => main.getByRole('button', { name, exact: true });
  const settings = page.getByRole('dialog', { name: '运行设置与提交' });
  const close = () => settings.getByRole('button', { name: '返回工作区' }).click();
  const submit = settings.getByRole('button', { name: '提交评估' });
  const add = async (code: string) => {
    await button('查看样本 ' + code).click();
    await page.getByRole('dialog').getByRole('button', { name: '查看样本版本 1' }).click();
    await page.getByRole('button', { name: '加入运行选择' }).click();
    await expect(settings).toBeVisible();
  };
  const pick = async (index: number) => {
    const card = settings
      .locator('.ant-card')
      .filter({ hasText: /^Golden \d+ · v/ })
      .nth(index);
    await card.getByRole('button', { name: '候选 Profile 批量文档解析 (demo-batch-document)' }).click();
    await card.getByRole('button', { name: /候选 .* ID 301/ }).click();
    await expect(card.getByText('已选择候选配置版本')).toBeVisible();
  };
  await button('批量评估').click();
  await expect(settings).toContainText('选中 0 / 100');
  await expect(submit).toBeDisabled();
  await close();
  await main.getByText('样本库', { exact: true }).click();
  await add('doc-sample');
  await page.setViewportSize({ width: 320, height: 760 });
  const body = settings.locator('.ant-drawer-body');
  const noPan = () =>
    expect.poll(() => body.evaluate((el) => [el.scrollLeft, el.scrollWidth - el.clientWidth])).toEqual([0, 0]);
  await noPan();
  await pick(0);
  await noPan();
  const header = settings.locator('.ant-card-head-title').filter({ hasText: /^Golden \d+ · v/ });
  await expect
    .poll(() => header.evaluate((el) => el.scrollWidth <= el.clientWidth && el.scrollHeight <= el.clientHeight))
    .toBe(true);
  const baseline = settings.getByRole('checkbox', { name: '添加可选基线' });
  await baseline.check();
  await expect(submit).toBeDisabled();
  await settings.getByRole('button', { name: '基线 Profile 批量文档解析 (demo-batch-document)' }).click();
  await noPan();
  await settings.getByRole('button', { name: '基线 PUBLISHED 1 · ID 301' }).click();
  await expect(submit).toBeEnabled();
  await submit.scrollIntoViewIfNeeded();
  await noPan();
  await expect(submit).toBeInViewport({ ratio: 0.99 });
  await baseline.uncheck();
  await page.setViewportSize({ width: 1440, height: 900 });
  await expect(submit).toBeEnabled();
  await close();
  await add('doc-sample');
  await expect(settings).toContainText('选中 1 / 100');
  await expect(submit).toBeEnabled();
  await close();
  await add('doc-review');
  await expect(settings).toContainText('选中 2 / 100');
  await expect(submit).toBeDisabled();
  await pick(1);
  await expect(submit).toBeEnabled();
  await settings.getByRole('button', { name: '刷新候选版本' }).first().click();
  await expect(submit).toBeDisabled();
  await pick(0);
  const remove = settings.getByRole('button', { name: /移除版本/ });
  await remove.last().click();
  await expect(settings).toContainText('选中 1 / 100');
  await expect(submit).toBeEnabled();
  await close();
  await add('doc-review');
  await expect(submit).toBeDisabled();
  await pick(1);
  await submit.click();
  await expect(settings).toBeHidden();
  await expect(main).toContainText('通过 1 · 差异 1 · 异常 0');
  await button('打开运行样本 2').click();
  await main.getByText('版本差异', { exact: true }).click();
  await expect(main).toContainText('行政组');
  await button('打开运行样本 1').click();
  await expect(main).not.toContainText('行政组');
  await button('查看本次提交').click();
  await expect(settings).toContainText('已受理 Run');
  await expect(settings.getByRole('button', { name: '重试相同评估命令' })).toBeDisabled();
  await expect(remove.first()).toBeDisabled();
  await expect(settings.getByRole('combobox', { name: '评估模式' })).toBeDisabled();
  await settings.getByRole('button', { name: '明确开始新的评估' }).click();
  await expect(remove.first()).toBeEnabled();
  await expect(submit).toBeEnabled();
  await expect(settings).not.toContainText('命令已冻结');
  await close();
  await button('运行详情').click();
  const detail = page.getByRole('dialog').last();
  await expect(detail.getByRole('button', { name: /查看执行项/ })).toHaveCount(2);
  await detail.getByText('刷新运行详情').click();
  await expect(detail.getByRole('button', { name: /查看执行项/ })).toHaveCount(2);
  await detail.getByRole('button', { name: '关闭运行详情' }).click();
  await expect(detail).toBeHidden();
  await button('刷新运行列表').click();
  await expect(main.getByRole('button', { name: /查看运行 \d+/ }).first()).toBeVisible();
});

async function revisionEditor(page: Page) {
  const { main, dialog } = await workspace(page);
  await main.getByText('样本库', { exact: true }).click();
  await main.getByRole('button', { name: '查看样本 doc-sample' }).click();
  await dialog.getByText('追加版本').click();
  const input = (name: string) => dialog.getByLabel(name, { exact: true });
  const click = (name: string) => dialog.getByText(name, { exact: true }).click();
  await input('来源请求 ID').fill('101');
  await click('读取来源目录');
  await click('选择 ROOT document-1');
  await input('页 10101').check();
  await input('页 10106').check();
  await input('回放 10107').check();
  return { dialog, input, click };
}

test('追加版本逐项填写比较断言，刷新保留草稿并准确保存相邻大整数和小数', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 1440, height: 540 });
  const { dialog, input, click } = await revisionEditor(page);
  await dialog.locator('summary').filter({ hasText: 'Golden JSON 源码' }).click();
  const source = input('Golden JSON 源码');
  const expected =
    '{"amount":10.000000000000000001,"date":"2024-02-29","rows":[{"id":9007199254740992},{"id":9007199254740993}]}';
  await source.fill(expected);
  const add = async (label: string, value: string) => {
    await click('添加' + label);
    await input(label + ' 1').fill(value);
  };
  await click('明确比较断言');
  await expect(dialog.getByText('添加必需路径')).toBeHidden();
  await click('明确比较断言');
  await add('必需路径', '/amount');
  await add('忽略路径', '/unused');
  await add('禁止路径', '/date');
  await add('日期规范化路径', '/date');
  await click('添加数值容差');
  await input('容差路径 1').fill('/amount');
  await input('容差数值 1').fill('0.100000000000000001');
  await click('添加数值容差');
  await input('容差路径 2').fill('/amount');
  await expect(dialog).toContainText('数值容差路径不能重复');
  await input('删除容差路径 2').click();
  await expect(input('容差路径 1')).toBeFocused({ timeout: 1800 });
  await expect(input('容差数值 1')).toHaveValue('0.100000000000000001');
  await click('添加数组配对键');
  await input('数组路径 1').fill('/rows');
  await input('唯一键路径 1').fill('/id');
  await input('预期页数').fill('2');
  await input('预期候选数').fill('1');
  await input('最多展示差异').fill('8');
  await click('保存新版本');
  await expect(dialog.getByRole('alert').filter({ hasText: '期望结果包含禁止字段 /date' })).toBeInViewport({ ratio: 0.99 });
  await input('禁止路径 1').fill('/secret');
  await click('刷新样本版本，保留草稿');
  await expect(input('回放 10107')).toBeChecked();
  await expect(source).toHaveValue(expected);
  await expect(input('容差数值 1')).toHaveValue('0.100000000000000001');
  await click('保存新版本');
  await expect(dialog).toContainText('版本编号');
  await expect(dialog.locator('pre.golden-literal').first()).toHaveText(expected);
  await click('来源、断言与内容摘要');
  await expect(dialog).toContainText('0.100000000000000001');
  await expect(dialog).toContainText('"/rows": "/id"');
  await expect(dialog).toContainText('"maximumDifferences": 8');
});

test('追加版本删除断言行，非法预期错误码和越界计数分别拦截，修正后回读同一版本', async ({ consolePage: page }) => {
  const { dialog, input, click } = await revisionEditor(page);
  const save = dialog.getByRole('button', { name: '保存新版本', exact: true });
  await page.setViewportSize({ width: 390, height: 844 });
  for (const name of ['忽略路径', '必需路径', '禁止路径', '日期规范化路径']) {
    await click('添加' + name);
    await expect(input(name + ' 1')).toBeFocused({ timeout: 1800 });
    await expect(input(name + ' 1')).toBeInViewport();
    await input(name + ' 1').fill('/bad~path');
    await expect(input(name + ' 1')).toHaveAttribute('aria-invalid', 'true');
    await expect(input(name + ' 1')).toHaveAccessibleDescription(/JSON Pointer/);
    await expect(save).toBeDisabled();
    await input(name + ' 1').fill('/retired');
    await click('添加' + name);
    await input(name + ' 2').fill('/remaining');
    await input('删除' + name + ' 1').click();
    await expect(input(name + ' 1')).toHaveValue('/remaining');
    await expect(input(name + ' 1')).toBeFocused();
    await expect(input(name + ' 1')).toBeInViewport();
    await expect(input(name + ' 2')).toHaveCount(0);
    await input('删除' + name + ' 1').click();
    await expect(input(name + ' 1')).toHaveCount(0);
    await expectReadyButton(dialog.getByRole('button', { name: '添加' + name, exact: true }));
  }
  await click('添加数组配对键');
  await input('数组路径 1').fill('/rows');
  await input('唯一键路径 1').fill('code');
  await expect(input('唯一键路径 1')).toHaveAccessibleDescription(/JSON Pointer/);
  await expect(save).toBeDisabled();
  await input('唯一键路径 1').fill('/code');
  await input('删除数组路径 1').click();
  await expect(input('数组路径 1')).toHaveCount(0);
  await expectReadyButton(dialog.getByRole('button', { name: '添加数组配对键', exact: true }));
  await click('添加数值容差');
  await expect(input('容差路径 1')).toBeFocused();
  await input('容差路径 1').fill('/amount');
  await input('容差数值 1').fill('-1');
  await expect(input('容差数值 1')).toHaveAccessibleDescription(/非负/);
  await expect(save).toBeDisabled();
  await input('删除容差路径 1').click();
  await expectReadyButton(dialog.getByRole('button', { name: '添加数值容差', exact: true }));
  await expect(save).toBeEnabled();
  await input('预期错误码').fill('blocked@1');
  await expect(save).toBeDisabled();
  await expect(input('预期错误码')).toHaveAttribute('aria-invalid', 'true');
  await expect(dialog).toContainText('以大写字母开头');
  await input('预期候选数').fill('2147483648');
  await input('预期错误码').fill('INPUT_BLOCKED');
  await expect(dialog).not.toContainText('以大写字母开头');
  await expect(input('预期候选数')).toHaveValue('2147483648');
  await expect(save).toBeDisabled();
  await expect(input('预期候选数')).toHaveAttribute('aria-invalid', 'true');
  await input('预期候选数').fill('0');
  await input('预期页数').fill('2147483648');
  await expect(save).toBeDisabled();
  await expect(input('预期页数')).toHaveAttribute('aria-invalid', 'true');
  await input('预期页数').fill('2');
  await save.click();
  await expect(dialog).toContainText('版本编号');
  await click('来源、断言与内容摘要');
  await expect(dialog).toContainText('"expectedErrorCode": "INPUT_BLOCKED"');
  await expect(dialog).toContainText('"expectedCandidateCount": 0');
  await expect(dialog).not.toContainText('/retired');
});

test('Golden 在工作区、样本库和运行记录之间跳转把焦点交给目标页签或详情', async ({ consolePage: page }) => {
  const { main } = await workspace(page);
  const tab = (name: string) => main.getByRole('tab', { name });
  const button = (name: string) => page.getByRole('button', { name, exact: true });
  const verifyTab = async (name: string) => {
    await expect(tab(name)).toHaveAttribute('aria-selected', 'true');
    await expect(tab(name)).toBeFocused();
    await expect(tab(name)).toBeInViewport();
  };
  await button('前往样本库').press('Enter');
  await verifyTab('样本库');
  await button('查看样本 doc-sample').click();
  await button('查看样本版本 1').click();
  await button('在工作区查看').press('Enter');
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await expect(main.getByText('Golden v1', { exact: true }).first()).toBeVisible();
  await verifyTab('工作区');

  await page.setViewportSize({ width: 390, height: 798 });
  await tab('运行记录').click();
  await button('查看运行 6105').click();
  await button('查看执行项 6107').click();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await expect(button('运行详情')).toBeVisible();
  await verifyTab('工作区');
  await button('运行详情').press('Enter');
  const details = page.getByRole('dialog', { name: '运行详情 · 6105' });
  await expect(details).toBeVisible();
  await expect.poll(() => details.evaluate((el) => el.contains(document.activeElement))).toBe(true);
  await button('关闭运行详情').click();
  await expect(details).toBeHidden();
  await expect(button('查看运行 6105')).toBeFocused();
});

test('工作区提交后返回运行记录定位新运行，取消后同步列表并可续跑', async ({ consolePage: page }) => {
  const { main } = await workspace(page);
  const button = (name: string) => page.getByRole('button', { name, exact: true });
  await button('查看运行记录').click();
  await button('查看运行 6105').click();
  await button('查看执行项 6107').click();
  await button('运行此样本').click();
  await button('候选 Profile 批量文档解析 (demo-batch-document)').click();
  await button('候选 PUBLISHED 1 · ID 301').click();
  await button('提交评估').click();
  await expect(main).toContainText('已受理运行 6110');
  await button('运行详情').click();
  await expect(page.getByRole('dialog', { name: '运行详情 · 6110' })).toBeVisible();
  await button('关闭运行详情').click();
  await expect(button('查看运行 6110')).toBeFocused();
  await expect(button('查看运行 6110')).toBeInViewport();
  const running = main.getByRole('row').filter({ has: button('查看运行 6108') });
  await expect(running).toContainText('运行中');
  await button('查看运行 6108').click();
  await button('取消运行').click();
  await button('确认取消').click();
  await expect(page.getByRole('dialog')).toContainText('已取消');
  await button('关闭运行详情').click();
  await expect(running).toContainText('已取消');
  await expect(running).toContainText('取消 1');
  await expect(button('查看运行 6108')).toBeFocused();
  await button('查看运行 6108').click();
  await button('按原配置续跑').click();
  const detail = page.getByRole('dialog', { name: /运行详情 · / });
  await expect(detail).toContainText('6108 · 复用深度 1');
  const nextId = (await detail.getByText(/^运行详情 · /).innerText()).split(' · ')[1];
  await button('关闭运行详情').click();
  await expect(button('查看运行 ' + nextId)).toBeFocused();
});

test('Golden 续跑沿用原冻结摘要，复用通过及差异项，深度达到八层后停止', async ({ consolePage: page }) => {
  const { main, dialog } = await workspace(page);
  const open = async (id: string) => {
    await main.getByRole('button', { name: '查看运行 ' + id, exact: true }).click();
    await expect(dialog).toHaveAccessibleName('运行详情 · ' + id);
  };
  const digest = async () => {
    await dialog.getByText('冻结来源与配置', { exact: true }).click();
    const summary = dialog.getByText(/^冻结摘要 [0-9a-f]{64}$/);
    await expect(summary).toBeVisible();
    return summary.innerText();
  };
  await main.getByRole('button', { name: '查看运行记录' }).click();
  await open('6108');
  const other = await digest();
  await dialog.getByRole('button', { name: '关闭运行详情' }).click();
  await open('6105');
  const original = await digest();
  expect(original).not.toBe(other);
  let prior = '6105';
  let sources = ['6106', '6107'];
  const resume = dialog.getByRole('button', { name: '按原配置续跑' });
  for (let depth = 1; depth <= 8; depth++) {
    await resume.click();
    await expect(dialog).toContainText(prior + ' · 复用深度 ' + depth);
    await expect(dialog).toContainText('通过 1 / 差异 1 / 异常 0 / 取消 0');
    for (const id of sources) {
      const row = dialog.getByRole('row').filter({ hasText: '复用自 ' + id });
      await expect(row.getByRole('cell', { name: '0', exact: true })).toBeVisible();
    }
    expect(await digest()).toBe(original);
    prior = (await dialog.getByText(/^运行详情 · /).innerText()).split(' · ')[1];
    sources = await dialog
      .getByRole('button', { name: /查看执行项 / })
      .evaluateAll((nodes) => nodes.map((n) => n.getAttribute('aria-label')!.split(' ')[1]));
    expect(sources).toHaveLength(2);
  }
  await expect(resume).toBeDisabled();
  await expect(dialog).toContainText('已达到续跑上限');
  await dialog.getByRole('button', { name: '关闭运行详情' }).click();
  await expect(main.getByRole('button', { name: '查看运行 ' + prior })).toBeFocused();
});

for (const width of [390, 1366]) {
  test('评估回执中断后使用冻结的候选版本重试，回查时只有一个新运行 ' + width, async ({ consolePage: page }) => {
    const { main } = await workspace(page);
    await page.setViewportSize({ width, height: 798 });
    const button = (name: string) => page.getByRole('button', { name, exact: true });
    await button('查看运行记录').click();
    await button('查看运行 6105').click();
    await button('查看执行项 6107').click();
    await button('运行此样本').click();
    const settings = page.getByRole('dialog', { name: '运行设置与提交' });
    await button('候选 Profile 批量文档解析 (demo-batch-document)').click();
    await button('候选 PUBLISHED 1 · ID 301').click();
    await interrupt(page, /\/file-parsing\/debug\/runs$/, 'response');
    await button('提交评估').click();
    const retry = button('重试相同评估命令');
    const issue = settings.getByText(/不会自动重放写入/);
    await expect(issue).toBeVisible();
    await expect(settings).toContainText('命令已冻结');
    await expect(settings.getByRole('combobox', { name: '评估模式' })).toBeDisabled();
    await expect(retry).toBeEnabled();
    await expect(issue).toBeInViewport();
    await expectReadyButton(retry);
    await retry.press('Enter');
    await expect(settings).toBeHidden();
    await expect(main).toContainText('已受理运行 6110');
    await expectReadyButton(button('查看本次提交'));
    await button('查看本次提交').press('Enter');
    await expect(issue).toBeHidden();
    await expect(retry).toBeDisabled();
    await expect(settings).toContainText('已受理 Run 6110');
    await button('返回工作区').click();
    await expectReadyButton(button('查看本次提交'));
    await button('运行详情').click();
    await expect(page.getByRole('dialog', { name: '运行详情 · 6110' })).toBeVisible();
    await button('关闭运行详情').click();
    await expect(button('查看运行 6110')).toBeFocused();
    await expect(main.getByRole('button', { name: /^查看运行 \d+$/ })).toHaveCount(3);
  });
}

test('续跑回执中断后重试同一次续跑，复用深度与新运行编号只增加一次', async ({ consolePage: page }) => {
  const { main, dialog } = await workspace(page);
  await main.getByText('运行记录', { exact: true }).click();
  await main.getByRole('button', { name: '查看运行 6105' }).click();
  await interrupt(page, /\/file-parsing\/debug\/runs\/6105\/resume$/, 'response');
  await dialog.getByRole('button', { name: '按原配置续跑' }).click();
  const retry = dialog.getByRole('button', { name: '重试续跑提交' });
  await expect(dialog).toHaveAccessibleName('运行详情 · 6105');
  await expect(dialog.getByText(/不会自动重放写入/)).toBeInViewport();
  await expectReadyButton(retry);
  await retry.press('Enter');
  await expect(dialog).toHaveAccessibleName('运行详情 · 6110');
  await expect(dialog).toContainText('6105 · 复用深度 1');
  await expect(dialog.getByText(/不会自动重放写入/)).toBeHidden();
  await expect(dialog.getByRole('button', { name: '按原配置续跑' })).toBeEnabled();
  await dialog.getByRole('button', { name: '关闭运行详情' }).click();
  await expect(main.getByRole('button', { name: '查看运行 6110' })).toBeFocused();
  await expect(main.getByRole('button', { name: /^查看运行 \d+$/ })).toHaveCount(3);
});

test('样本标签与说明逐项校验，标签超限可删除、取消重开和保存回读', async ({ consolePage: page }) => {
  const { main, dialog } = await workspace(page);
  await main.getByText('样本库', { exact: true }).click();
  await page.setViewportSize({ width: 390, height: 844 });
  await main.getByRole('button', { name: '新建样本' }).click();
  const field = (name: string) => dialog.getByRole('textbox', { name, exact: true });
  const button = (name: string) => dialog.getByRole('button', { name, exact: true });
  const code = field('样本编码'),
    description = field('样本说明'),
    tags = dialog.getByRole('combobox', { name: '样本标签' });
  const submit = button('创建样本');
  await code.fill('doc/QA');
  await expect(submit).toBeDisabled({ timeout: 1800 });
  await expect(code).toHaveAccessibleDescription(/100/);
  await code.fill('x'.repeat(101));
  await expect(submit).toBeDisabled();
  await code.fill('doc:tags-1.v2');
  await description.fill('测'.repeat(4001));
  await expect(description).toHaveAccessibleDescription(/4000/);
  await expect(submit).toBeDisabled();
  await description.fill('验收样本标签');
  await tags.fill('标'.repeat(81));
  await tags.press('Enter');
  await expect(tags).toHaveAccessibleDescription(/80/);
  await expect(submit).toBeDisabled();
  await expect(tags).toHaveAttribute('aria-expanded', 'false');
  await dialog.locator('.ant-select-selection-item-remove').click();
  await expect(submit).toBeEnabled();
  await tags.fill(Array.from({ length: 21 }, (_, i) => '分组' + (i + 1)).join('，') + ',');
  await expect(tags).toHaveAccessibleDescription(/20/);
  await expect(submit).toBeDisabled();
  await tags.press('Backspace');
  await expect(submit).toBeEnabled();
  await expect(dialog.getByText('分组20', { exact: true })).toBeVisible();
  await expect(dialog.getByText('分组21', { exact: true })).toHaveCount(0);
  await tags.press('Tab');
  await submit.click();
  const detail = page.getByRole('dialog', { name: '样本详情 · doc:tags-1.v2' });
  const lastTag = detail.getByText('分组20', { exact: true });
  await expect(lastTag).toBeVisible();
  await expect(lastTag).toBeInViewport();
  const body = detail.locator('.ant-drawer-body');
  await expect.poll(() => body.evaluate((el) => el.scrollWidth - el.clientWidth)).toBeLessThanOrEqual(1);
  await expect(detail.getByText('分组21', { exact: true })).toHaveCount(0);
  await detail.getByRole('button', { name: '编辑样本' }).click();
  await expect(dialog).toContainText('当前数据版本 0');
  await tags.fill('临时标签');
  await tags.press('Enter');
  await tags.press('Tab');
  await expect(dialog.getByText('临时标签', { exact: true })).toBeVisible({ timeout: 1800 });
  await expect(tags).toHaveAccessibleDescription(/20/);
  await expect(button('保存样本')).toBeDisabled();
  await button('取消').click();
  await page.getByRole('button', { name: '放弃修改', exact: true }).click();
  await detail.getByRole('button', { name: '编辑样本' }).click();
  await expect(dialog.getByText('临时标签')).toHaveCount(0);
  await tags.focus();
  await tags.press('Backspace');
  await tags.fill('年度复核');
  await button('取消').click();
  await page.getByRole('button', { name: '继续编辑', exact: true }).click();
  await expect(dialog).toContainText('年度复核');
  await tags.focus();
  await tags.press('Backspace');
  await tags.fill('年度复核');
  const commit = button('保存样本');
  await expect(commit).toBeEnabled();
  // Committing the twentieth tag on blur would wrap to an extra line under the pointer.
  await commit.click();
  await expect(commit).toBeHidden({ timeout: 2000 });
  await expect(detail.getByText('年度复核', { exact: true })).toBeVisible();
  await expect(detail.getByText('分组20', { exact: true })).toHaveCount(0);
  await expectReadyButton(detail.getByRole('button', { name: '编辑样本' }));
  await page.keyboard.press('Escape');
  await expect(detail).toBeHidden();
  await expectReadyButton(main.getByRole('button', { name: '新建样本' }));
});

test('编辑样本仅键入新标签，点击保存时应包含当前输入并恢复编辑入口', async ({ consolePage: page }) => {
  const { main, dialog } = await workspace(page);
  await main.getByRole('tab', { name: '样本库' }).click();
  const opener = main.getByRole('button', { name: '查看样本 doc-sample' });
  await opener.click();
  const detail = page.getByRole('dialog', { name: '样本详情 · doc-sample' });
  const edit = detail.getByRole('button', { name: '编辑样本' });
  await edit.click();
  const tags = dialog.getByRole('combobox', { name: '样本标签' });
  const save = dialog.getByRole('button', { name: '保存样本', exact: true });
  await expect(save).toBeDisabled();
  const long = '年度核验'.repeat(20);
  await tags.fill(long);
  await expect(save).toBeEnabled({ timeout: 1600 });
  await save.click();
  await expect(detail.getByText(long, { exact: true })).toBeVisible();
  await expectReadyButton(edit);
  await page.setViewportSize({ width: 390, height: 844 });
  await expect
    .poll(() => detail.locator('.ant-drawer-body').evaluate((el) => el.scrollWidth - el.clientWidth))
    .toBeLessThanOrEqual(1);
  await edit.click();
  await expect(dialog).toContainText('当前数据版本 2');
  await tags.fill('临时标记');
  await tags.press('Tab');
  await expect(dialog.getByText('临时标记', { exact: true })).toBeVisible();
  await dialog.getByRole('button', { name: '取消', exact: true }).click();
  await page.getByRole('button', { name: '放弃修改', exact: true }).click();
  await expectReadyButton(edit);
  await expect(detail.getByText('临时标记', { exact: true })).toHaveCount(0);
  await page.keyboard.press('Escape');
  await expect(detail).toBeHidden();
  await expectReadyButton(opener);
});

test('Golden 从运行执行项第二页进入工作区，选中样本定位、切换与抽屉分页一致', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await expect(page.locator('.bi-dashboard-viewer h1')).toHaveText('销售经营分析');
  await platform(page);
  await openMenu(page, '/platform/file-parsing/debug');
  const main = page.locator('main');
  await main.getByRole('tab', { name: '运行记录' }).click();
  const pager = main.getByRole('region', { name: '运行记录分页' });
  await pager.getByRole('button', { name: '下一页运行' }).click();
  await expect(pager).toContainText('第 2 页 · 本页 2 条');
  const run = main.getByRole('button', { name: /^查看运行 / }).last();
  const runId = (await run.getAttribute('aria-label'))!.split(' ')[1];
  await run.click();
  const detail = page.getByRole('dialog', { name: '运行详情 · ' + runId });
  const cases = detail.getByRole('region', { name: '运行执行项' });
  await expect(cases).toContainText('共 22 条');
  await cases.getByRole('listitem', { name: '2', exact: true }).click();
  const result = cases.getByRole('button', { name: /^查看执行项 / });
  await expect(result).toHaveCount(2);
  await result.first().click();
  await expect(detail).toBeHidden();
  const sample = (n: number) => page.getByRole('button', { name: '打开运行样本 ' + n, exact: true });
  await expect(main).toContainText('Run ' + runId);
  await expect(sample(21)).toBeVisible();
  await expect(sample(21)).toHaveAttribute('aria-pressed', 'true');
  await expect(sample(1)).toHaveCount(0);
  await main.getByText('版本差异', { exact: true }).click();
  await expect(main).toContainText('行政组');
  await expect(main).toContainText('当前样本 21');
  const group = main.getByRole('region', { name: '运行样本分页' });
  await expect(group).toContainText('第 2 / 2 页 · 共 22 项');
  const prev = group.getByRole('button', { name: '上一页' });
  const next = group.getByRole('button', { name: '下一页' });
  await prev.press('Enter');
  await expect(sample(1)).toBeVisible();
  await expect(sample(21)).toHaveCount(0);
  await expectReadyButton(next);
  await expect(main).toContainText('当前样本 21');
  await next.press('Enter');
  await expectReadyButton(prev);
  await expect(sample(21)).toHaveAttribute('aria-pressed', 'true');
  await sample(22).click();
  await expect(main).toContainText('当前样本 22');
  await expect(sample(22)).toHaveAttribute('aria-pressed', 'true');
  await expect(sample(22)).not.toHaveCSS('box-shadow', 'none');
  await main.getByText('版本差异', { exact: true }).click();
  await expect(main).not.toContainText('行政组');
  await page.setViewportSize({ width: 390, height: 760 });
  const switcher = main.getByRole('button', { name: '切换运行样本' });
  await switcher.click();
  const drawer = page.getByRole('dialog', { name: '本次运行的样本' });
  await expect(sample(22)).toHaveAttribute('aria-pressed', 'true');
  await expect(sample(22)).not.toHaveCSS('box-shadow', 'none');
  await drawer.getByRole('button', { name: '上一页' }).press('Enter');
  await expectReadyButton(drawer.getByRole('button', { name: '下一页' }));
  await sample(2).click();
  await expect(drawer).toBeHidden();
  await expect(main.getByText('当前样本 2', { exact: true })).toBeVisible();
  await expectReadyButton(switcher);
  await switcher.click();
  await expect(sample(2)).toHaveAttribute('aria-pressed', 'true');
  await sample(20).click();
  await expect(drawer).toBeHidden();
  await expectReadyButton(switcher);
  await switcher.click();
  await expect(sample(20)).toHaveAttribute('aria-pressed', 'true');
  await expect(sample(20)).toBeInViewport({ ratio: 0.95 });
  await drawer.getByRole('button', { name: '关闭', exact: true }).first().press('Escape');
  await expect(drawer).toBeHidden();
  await expectReadyButton(switcher);
});

for (const width of [320, 1280]) {
  test('从样本版本加入运行后返回原样本，下一次批量评估使用新的入口 ' + width, async ({ consolePage: page }) => {
    const { main } = await workspace(page);
    await page.setViewportSize({ width, height: 820 });
    const samples = main.getByRole('tab', { name: '样本库' });
    await samples.click();
    const row = main.getByRole('button', { name: '查看样本 doc-sample' });
    const details = page.getByRole('dialog', { name: '样本详情 · doc-sample' });
    const revision = page.getByRole('dialog', { name: '样本版本 v1' });
    const settings = page.getByRole('dialog', { name: '运行设置与提交' });
    await row.click();
    await details.getByRole('button', { name: '查看样本版本 1' }).click();
    await revision.getByRole('button', { name: '加入运行选择' }).click();
    await expect(settings).toBeVisible();
    await expect(details).toBeHidden();
    const back = settings.getByRole('button', { name: '返回工作区' });
    if (width === 320) await back.click();
    else await back.press('Escape');
    await expect(settings).toBeHidden();
    await expect(samples).toHaveAttribute('aria-selected', 'true');
    await expect(row).toBeFocused({ timeout: 3000 });
    await expectReadyButton(row);
    const batch = main.getByRole('button', { name: '批量评估' });
    await batch.click();
    await expect(settings).toContainText('选中 1 / 100');
    await back.click();
    await expectReadyButton(batch);
  });
}

async function batchRevision(page: Page) {
  const { main, dialog } = await workspace(page);
  await main.getByText('样本库', { exact: true }).click();
  await main.getByRole('button', { name: '查看样本 doc-sample' }).click();
  await dialog.getByText('追加版本').click();
  await dialog.getByLabel('来源请求 ID').fill('125');
  await dialog.getByText('读取来源目录').click();
  const button = (name: string) => dialog.getByRole('button', { name, exact: true });
  const check = (name: string) => dialog.getByRole('checkbox', { name, exact: true });
  const roots = button('继续读取 ROOT'),
    pages = button('继续读取页'),
    replay = button('继续读取回放来源');
  await expect(roots).toBeEnabled({ timeout: 3500 });
  return { dialog, button, check, roots, pages, replay };
}

test('批量来源目录按 ROOT 续读，回放页没有本组候选仍能继续，刷新目录清除勾选', async ({ consolePage: page }) => {
  const { button, dialog, check, roots, replay } = await batchRevision(page);
  await page.setViewportSize({ width: 390, height: 844 });
  await expect(button('选择 ROOT document-20')).toBeVisible();
  await expect(button('选择 ROOT document-21')).toHaveCount(0);
  await roots.click();
  await expect(roots).toBeDisabled();
  await button('选择 ROOT document-21').click();
  const page21 = check('页 1252121'),
    item = check('回放 1254021');
  await expect(page21).toBeEnabled();
  await expect(item).toHaveCount(0);
  await expect(dialog).toContainText('本页没有匹配回放，仍有后续候选');
  await replay.click();
  await expect(replay).toBeDisabled();
  await expect(item).toBeDisabled();
  await expect(check('回放 1253101')).toHaveCount(0);
  await page21.check();
  await item.check();
  await expect(item).toBeChecked();
  await button('刷新来源目录并清空选择').click();
  await expect(item).toBeHidden();
  await expect(roots).toBeEnabled();
  await roots.press('Enter');
  await button('选择 ROOT document-21').click();
  await expect(page21).not.toBeChecked();
  await expect(replay).toBeEnabled();
});

test('批量来源跨页勾选首尾页，超过百页的整份回放不可选，独立续读不重复', async ({ consolePage: page }) => {
  const { button, dialog, check, pages, replay } = await batchRevision(page);
  await button('选择 ROOT document-1').click();
  await expect(dialog).toContainText('0/101 页');
  const first = check('页 12501'),
    last = check('页 1252101');
  const firstReplay = check('回放 1253001'),
    lastReplay = check('回放 1253101');
  await expect(check('回放 12507')).toBeDisabled();
  await expect(dialog).toContainText('覆盖截断，不可选择');
  await expect(firstReplay).toBeDisabled();
  await first.check();
  await firstReplay.check();
  await expect(last).toHaveCount(0);
  await pages.click();
  await expect(pages).toBeDisabled();
  await last.check();
  await expect(first).toBeChecked();
  await expect(firstReplay).toBeChecked();
  await expect(lastReplay).toHaveCount(0);
  await replay.click();
  await expect(replay).toBeDisabled();
  await lastReplay.check();
  await expect(dialog.getByRole('checkbox', { name: /^页 \d+$/ })).toHaveCount(101);
  await expect(dialog.getByRole('checkbox', { name: /^回放 \d+$/ })).toHaveCount(102);
  await expect(dialog).toContainText('2/101 页');
  await expect(firstReplay).toBeChecked();
  await expect(lastReplay).toBeChecked();
});

test('相同来源请求只保留明确的刷新入口，重选当前请求不会清空可保存的勾选', async ({ consolePage: page }) => {
  const { button, check, dialog } = await batchRevision(page);
  const refresh = button('刷新来源目录并清空选择');
  await expect(refresh).toBeFocused();
  await expect(button('读取来源目录')).toHaveCount(0);
  await button('选择 ROOT document-1').click();
  const first = check('页 12501'),
    item = check('回放 1253001');
  await first.check();
  await item.check();
  const save = button('保存新版本');
  await expect(save).toBeEnabled();
  await button('浏览生产 Profile 与请求').click();
  await button('选择 Profile 批量文档解析 (demo-batch-document)').click();
  await button('下一页生产请求').click();
  const request = button('选择请求 125');
  await expect(request).toHaveAttribute('aria-pressed', 'true');
  await request.click();
  await expect(first).toBeChecked();
  await expect(item).toBeChecked();
  await request.click();
  await expect(save).toBeEnabled();
  await expect(dialog).toContainText('已选择 1 个 ROOT');
  await refresh.click();
  await expect(save).toBeDisabled();
  await expect(first).toBeHidden();
  await expect(refresh).toBeFocused();
  await button('选择 ROOT document-1').click();
  await expect(first).not.toBeChecked();
  await dialog.getByLabel('来源请求 ID').fill('101');
  await expect(first).toBeHidden();
  await expect(button('读取来源目录')).toBeEnabled();
  await expect(refresh).toHaveCount(0);
});

const batchRootPath = /\/file-parsing\/debug\/sources\/125\/roots$/;
const batchItemsPath = /\/file-parsing\/debug\/sources\/125\/roots\/document-1\/items$/;

test('分组续读与展开后定位新增控件，未满足覆盖时定位回放说明，切走后不抢焦点', async ({ consolePage: page }) => {
  const { button, dialog, roots, check, replay } = await batchRevision(page);
  await page.setViewportSize({ width: 390, height: 844 });
  await roots.press('Enter');
  const last = button('选择 ROOT document-21');
  await expect(last).toBeFocused();
  await expect(last).toBeInViewport({ ratio: 0.95 });
  await last.press('Enter');
  const lastPage = check('页 1252121');
  await expect(lastPage).toBeFocused();
  await replay.press('Enter');
  const receipt = check('回放 1254021');
  await expect(receipt).toBeDisabled();
  await expect(dialog.locator(':focus')).toContainText('1254021');
  await expect(receipt).toBeInViewport();
  await button('刷新来源目录并清空选择').click();
  const release = await holdRead(page, batchRootPath);
  await roots.click();
  const input = dialog.getByLabel('来源请求 ID');
  await input.focus();
  await release();
  await expect(last).toBeEnabled();
  await expect(input).toBeFocused();
});

test('分组续读断线保留当前来源，重试后继续第 21 组，原勾选仍可保存', async ({ consolePage: page }) => {
  const { button, roots, check } = await batchRevision(page);
  await button('选择 ROOT document-1').click();
  const first = check('页 12501'),
    receipt = check('回放 1253001');
  await first.check();
  await receipt.check();
  await interrupt(page, batchRootPath, 'send', 'GET');
  await roots.click();
  const retry = button('重试来源');
  await expect(retry).toBeVisible();
  await expect(first).toBeChecked();
  await expect(receipt).toBeChecked();
  await expect(retry).toBeFocused();
  await retry.press('Enter');
  await expect(button('选择 ROOT document-21')).toBeFocused();
  await expect(button('选择 ROOT document-20')).toBeVisible();
  await expect(first).toBeChecked();
  await expect(receipt).toBeChecked();
  await expect(button('保存新版本')).toBeEnabled();
});

test('来源项分别续读断线，重试只追加新页和回放，首尾选择及焦点不丢失', async ({ consolePage: page }) => {
  const { button, pages, replay, check } = await batchRevision(page);
  await button('选择 ROOT document-1').click();
  const first = check('页 12501'),
    receipt = check('回放 1253001'),
    last = check('页 1252101'),
    lastReceipt = check('回放 1253101');
  await first.check();
  await receipt.check();
  for (const [next, result] of [
    [pages, last],
    [replay, lastReceipt]
  ]) {
    await interrupt(page, batchItemsPath, 'send', 'GET');
    await next.click();
    const retry = button('重试来源项');
    await expect(retry).toBeVisible();
    await expect(first).toBeChecked();
    await expect(receipt).toBeChecked();
    await expect(retry).toBeFocused();
    await expect(next).toBeDisabled();
    await retry.press('Enter');
    await expect(result).toBeFocused();
    await expect(result).toBeInViewport();
    await result.press('Space');
    await expect(result).toBeChecked();
  }
  await expect(first).toBeChecked();
  await expect(last).toBeChecked();
  await expect(receipt).toBeChecked();
  await expect(button('保存新版本')).toBeEnabled();
});

async function compareBatch(page: Page) {
  const form = await batchRevision(page);
  await choose(page, form.dialog.getByRole('combobox', { name: '来源捕获模式' }), '解析对比来源（可仅选择原始页）');
  await form.button('选择 ROOT document-1').click();
  return {
    ...form,
    first: form.check('页 12501'),
    second: form.check('页 12506'),
    firstReplay: form.check('回放 1253001'),
    secondReplay: form.check('回放 1253002'),
    save: form.button('保存新版本')
  };
}

test('解析对比允许只选页面，有部分回放时不得丢弃勾选，补齐后版本详情显示所有回放', async ({ consolePage: page }) => {
  const { first, second, firstReplay, secondReplay, save, dialog, button } = await compareBatch(page);
  await first.check();
  await second.check();
  await expect(save).toBeEnabled();
  await firstReplay.check();
  await expect(save).toBeDisabled({ timeout: 2000 });
  await expect(dialog).toContainText('还有 1 个已选页面缺少回放');
  await secondReplay.check();
  await expect(save).toBeEnabled();
  await expect(dialog).not.toContainText('已选页面缺少回放');
  await second.uncheck();
  await expect(secondReplay).not.toBeChecked();
  await second.check();
  await expect(secondReplay).not.toBeChecked();
  await expect(save).toBeDisabled();
  await secondReplay.check();
  await save.click();
  await expect(dialog).toContainText('样本版本 v2');
  await page.setViewportSize({ width: 360, height: 800 });
  await dialog.getByText('来源、断言与内容摘要').click();
  await expect(dialog).toContainText('页 12501, 12506');
  await expect(dialog).toContainText('回放 1253001, 1253002', { timeout: 2000 });
  await button('在工作区查看').click();
  await expect(page.locator('main')).toContainText('2 个已选页面 · 2 条回放');
});

test('解析对比取消全部回放仍可按所选页保存，版本摘要明确无回放', async ({ consolePage: page }) => {
  const { first, second, firstReplay, save, dialog } = await compareBatch(page);
  await first.check();
  await firstReplay.check();
  await second.check();
  await firstReplay.uncheck();
  await expect(save).toBeEnabled();
  await save.click();
  await expect(dialog).toContainText('样本版本 v2');
  await dialog.getByText('来源、断言与内容摘要').click();
  await expect(dialog).toContainText('页 12501, 12506');
  await expect(dialog).toContainText('未选择回放', { timeout: 2000 });
});

test('未选回放的样本阻止规则回放，切换解析对比并选全基线和候选后可提交', async ({ consolePage: page }) => {
  const { first, save, dialog, button } = await compareBatch(page);
  await first.check();
  await save.click();
  await expect(dialog).toContainText('样本版本 v2');
  await button('加入运行选择').click();
  await expect(dialog).toContainText('来源 125');
  const submit = button('提交评估');
  const profile = ' Profile 批量文档解析 (demo-batch-document)';
  await button('候选' + profile).click();
  await button('候选 PUBLISHED 1 · ID 301').click();
  await expect(dialog).toContainText('已选择候选配置版本');
  await expect(submit).toBeDisabled({ timeout: 2200 });
  const warning = dialog.getByText('此版本有分组未选择回放。请切换到解析对比，或移除此版本。');
  await expect(warning).toBeVisible();
  const mode = dialog.getByRole('combobox', { name: '评估模式' });
  const compare = () => choose(page, mode, '解析对比（两侧可能调用 OCR/AI）');
  await compare();
  await expect(warning).toBeHidden();
  await expect(submit).toBeDisabled();
  await button('基线' + profile).click();
  await button('基线 PUBLISHED 1 · ID 301').click();
  await expect(submit).toBeEnabled();
  await choose(page, mode, '规则回放（不调用外部服务）');
  await expect(warning).toBeVisible();
  await expect(submit).toBeDisabled();
  await compare();
  await button('基线' + profile).click();
  await button('基线 PUBLISHED 1 · ID 301').click();
  await submit.click();
  await expect(dialog).toBeHidden();
  await expect(page.locator('main')).toContainText('已受理运行');
});

test('样本标签可立即退格撤销，长按不会连删，保存后只保留确认的标签', async ({ consolePage: page }) => {
  const { main, dialog } = await workspace(page);
  await main.getByText('样本库', { exact: true }).click();
  await page.setViewportSize({ width: 390, height: 844 });
  await main.getByRole('button', { name: '新建样本' }).click();
  await dialog.getByRole('textbox', { name: '样本编码', exact: true }).fill('qa.tags.backspace');
  const input = dialog.getByRole('combobox', { name: '样本标签' });
  await input.fill('保留，复核,');
  await input.fill('撤销');
  await input.press('Enter');
  await page.keyboard.down('Backspace');
  await page.keyboard.down('Backspace');
  await page.keyboard.up('Backspace');
  await expect(dialog.getByText('撤销', { exact: true })).toHaveCount(0);
  await expect(dialog.getByText('复核', { exact: true })).toBeVisible();
  await input.fill('删');
  await input.press('End');
  await page.keyboard.down('Backspace');
  await page.keyboard.down('Backspace');
  await page.keyboard.up('Backspace');
  await expect(input).toHaveValue('');
  await expect(dialog.getByText('复核', { exact: true })).toBeVisible();
  await input.press('Backspace');
  await expect(dialog.getByText('复核', { exact: true })).toHaveCount(0);
  await dialog.getByRole('button', { name: '创建样本', exact: true }).click();
  const detail = page.getByRole('dialog', { name: '样本详情 · qa.tags.backspace' });
  await expect(detail.getByText('保留', { exact: true })).toBeVisible();
  await expect(detail.getByText(/^(撤销|复核|删)$/)).toHaveCount(0);
});
