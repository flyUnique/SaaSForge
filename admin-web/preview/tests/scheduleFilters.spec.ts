import { expect, type Locator } from '@playwright/test';
import { expectObjectTitle, expectLocalFormLabels, test, choose, openMenu, expectStackedJsonRow } from './console';

async function expectPlanWidth(form: Locator) {
  await expect
    .poll(() => form.locator('.ant-modal-body').evaluate((el) => [el.scrollLeft, el.scrollWidth - el.clientWidth]), {
      timeout: 3000
    })
    .toEqual([0, 0]);
}

test('停用模板后已有计划仍能更名，编辑保留原模板，新建会跳过停用项', async ({ consolePage: page }) => {
  const main = page.locator('main');
  const templates = main.getByRole('tab', { name: '任务模板' });
  await templates.click();
  const definition = main
    .getByRole('tabpanel', { name: '任务模板' })
    .locator('tr[data-row-key]')
    .filter({ hasText: 'report.refresh' });
  await definition.getByRole('button', { name: '停用' }).click();
  await page.getByText('确认停用', { exact: true }).click();
  await expect(definition.getByRole('button', { name: '启用' })).toBeVisible();
  await main.getByRole('tab', { name: '运行计划' }).click();
  await expect(templates).toHaveAttribute('aria-selected', 'false');
  const row = main
    .getByRole('tabpanel', { name: '运行计划' })
    .locator('tr[data-row-key]')
    .filter({ hasText: /report-1(?!\d)/ });
  await row.getByRole('button', { name: '编辑' }).click();
  const form = page.getByRole('dialog', { name: '编辑运行计划' });
  await form.getByLabel('计划名称').fill('季度汇总复核');
  await form.getByText('保存计划').click();
  await expect(form).toBeHidden();
  await expect(row).toContainText('季度汇总复核');
  await row.getByRole('button', { name: '编辑' }).click();
  await expect(form.getByRole('combobox', { name: '任务模板' })).toBeDisabled();
  await expect(form.getByLabel('计划编码')).toBeDisabled();
  await form.getByRole('button', { name: /取\s*消/ }).click();
  await expect(form).toBeHidden();
  await main.getByText('新增计划').click();
  const create = page.getByRole('dialog');
  await expect(create).toContainText('调用 HTTP 端点');
  await create.getByRole('button', { name: /取\s*消/ }).click();
  await templates.click();
  await definition.getByRole('button', { name: '启用' }).click();
  await page.getByText('确认启用', { exact: true }).click();
  await expect(definition.getByRole('button', { name: '停用' })).toBeVisible();
  await main.getByRole('tab', { name: '运行计划' }).click();
  await expect(row).toContainText('季度汇总复核');
});

test('HTTP 计划必须选端点，保存后可修改固定频率、回看绑定和手动触发的结果', async ({ consolePage: page }) => {
  const main = page.locator('main');
  const rows = main.locator('tr[data-row-key]:visible');
  await main.getByText('新增计划').click();
  const form = page.getByRole('dialog');
  const select = (name: string, value: string) =>
    choose(page, form.getByRole('combobox', { name, exact: true }), value);
  await select('任务模板', '调用 HTTP 端点');
  await form.getByLabel('计划编码').fill('callback-daily');
  await form.getByLabel('计划名称').fill('每日推送');
  await select('触发方式', '固定频率');
  await form.getByLabel('固定频率秒数').fill('90');
  await form.getByText('保存计划').click();
  await expect(form.locator('.ant-form-item-explain-error')).toHaveText('请选择 HTTP 端点');
  await expect(rows.filter({ hasText: '每日推送' })).toHaveCount(0);
  const profile = form.getByRole('combobox', { name: /HTTP Profile/ });
  await profile.press('ArrowDown');
  const dropdown = page
    .locator('.ant-select-dropdown:not(.ant-select-dropdown-hidden)')
    .filter({ has: page.locator('[id="' + (await profile.getAttribute('aria-controls')) + '"]') });
  await expect(dropdown).toContainText('Billing API');
  await expect(dropdown).not.toContainText('Notification API');
  await dropdown.getByText('Billing API', { exact: true }).click();
  const add = form.getByRole('button', { name: '新增执行参数' });
  await expectObjectTitle(form, '执行参数', '新增执行参数');
  const key = (n: number | string) => form.getByRole('textbox', { name: '执行参数键 ' + n, exact: true });
  const value = (n: number | string) => form.getByRole('textbox', { name: '执行参数值 ' + n, exact: true });
  await add.click();
  await key(1).fill('batchLabel');
  await expectObjectTitle(form, '执行参数', '执行参数键 1');
  await value(1).fill('季末结算');
  await add.click();
  await key(2).fill('batchLabel');
  await value(2).fill('重复项');
  await form.getByText('保存计划').click();
  await expect(key(2)).toBeFocused();
  await form.getByRole('button', { name: '删除执行参数 2' }).click();
  await expect(value(1)).toHaveValue('季末结算');
  await form.getByText('保存计划').click();
  await expect(form).toBeHidden();
  const row = rows.filter({ hasText: 'callback-daily' });
  await expect(row).toContainText('90 秒频率');
  await row.getByRole('button', { name: '编辑' }).click();
  await expect(form).toContainText('Billing API');
  await expect(form.getByLabel('固定频率秒数')).toHaveValue('90');
  await expect(value(1)).toHaveValue('季末结算');
  await expect(key(2)).toHaveCount(0);
  await value(1).fill('季末复核');
  await add.click();
  await key(2).fill('providerFileId');
  await value(2).fill('mock-private-reference');
  await add.click();
  await key(3).fill('triggerRecordId');
  await value(3).fill('draft-record');
  await add.click();
  await key(4).fill('detail');
  await select('执行参数类型 4', '对象');
  await form.getByText('新增子参数 4', { exact: true }).click();
  await key('4.1').fill('area');
  await value('4.1').fill('上海');
  const original = page.viewportSize()!;
  await page.setViewportSize({ width: 375, height: 780 });
  await expectStackedJsonRow(key('4.1'));
  await expectPlanWidth(form);
  await form.getByText('新增子参数 4', { exact: true }).click();
  await key('4.2').fill('temporary');
  await select('执行参数类型 4.2', '布尔');
  await select('执行参数值 4.2', 'true');
  await form.getByRole('button', { name: '删除执行参数 4.2', exact: true }).click();
  await expect(key('4.1')).toBeFocused();
  await expect(value('4.1')).toHaveValue('上海');
  await page.setViewportSize(original);
  await form.getByText('新增子参数 4', { exact: true }).click();
  await key('4.2').fill('archiveStoragePath');
  await value('4.2').fill('mock-storage-reference');
  await select('触发方式', '固定延迟');
  await form.getByLabel('固定延迟秒数').fill('180');
  await form.getByText('保存计划').click();
  await expect(form).toBeHidden();
  await expect(row).toContainText('180 秒延迟');
  await row.getByRole('button', { name: '触发' }).click();
  await page.getByText('确认触发', { exact: true }).click();
  await main.getByRole('tab', { name: '触发记录' }).click();
  await expect(rows.first()).toContainText('每日推送');
  const plan = rows.first().getByRole('button', { name: '每日推送' });
  await plan.click();
  await expect(form).toContainText('运行计划详情');
  await expect(form).toContainText('callback-daily');
  await form
    .getByRole('button', { name: /关\s*闭/ })
    .last()
    .click();
  await expect(plan).toBeFocused();
  await expect(rows.first()).toContainText('手动');
  await expect(rows.first()).toContainText('8001');
  await openMenu(page, '/platform/async-jobs');
  await main.getByLabel('任务类型').fill('scheduled-http-callback');
  await main.getByRole('button', { name: '查询' }).click();
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('8001');
  await rows.getByRole('button', { name: '查看' }).click();
  await expect(form).toContainText('THREAD');
  await expect(form).toContainText('"profileId": "1"');
  await expect(form).toContainText('"batchLabel": "季末复核"');
  await expect(form).toContainText('"triggerRecordId":');
  await expect(form).not.toContainText('draft-record');
  await expect(form).not.toContainText('mock-private-reference');
  await expect(form).toContainText('"area": "上海"');
  await expect(form).not.toContainText('mock-storage-reference');
  await expect(form).toContainText('"statusCode": 202');
  await expect(form).toContainText('"responseDigest"');
  await expect(form).not.toContainText('"headers"');
  await expect(form).not.toContainText('"body"');
});

test('定时计划关键词仅查计划编码和名称，触发记录按计划和状态查询，重置后可跨页开关详情', async ({
  consolePage: page
}) => {
  const main = page.locator('main');
  const rows = main.locator('tr[data-row-key]:visible');
  const filter = main.getByLabel('计划编码 / 名称');
  await filter.fill('刷新报表快照');
  await filter.press('Enter');
  await expect(rows).toHaveCount(0);
  await main.getByRole('button', { name: '清除筛选' }).click();
  await expect(rows).toHaveCount(20);
  await main.getByRole('tab', { name: '触发记录' }).click();
  await choose(page, main.getByRole('combobox', { name: '运行计划', exact: true }), '更新经营日报');
  await choose(page, main.getByRole('combobox', { name: '触发状态' }), '失败');
  await main.getByText('查询', { exact: true }).last().click();
  await expect(rows).toHaveCount(0);
  await choose(page, main.getByRole('combobox', { name: '触发状态' }), '成功');
  await main.getByText('查询', { exact: true }).last().click();
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('更新经营日报');
  await main.getByText('重置', { exact: true }).last().click();
  await expect(rows).toHaveCount(20);
  await main.locator('.ant-pagination-next:visible').click();
  await expect(rows).toHaveCount(4);
  await rows.first().getByRole('button', { name: '计划 ID 21' }).click();
  const detail = page.getByRole('dialog');
  await expect(detail).toContainText('report-21');
  await expect(detail).toContainText('3600 秒延迟');
  await detail.getByRole('button', { name: '关闭' }).last().click();
  await expect(detail).toBeHidden();
  await expect(rows).toHaveCount(4);
  await expect(main.locator('.ant-pagination-next:visible')).toHaveClass(/disabled/);
});
test('触发记录可独立翻页选择第 21 条计划，支持按编码搜索并回看详情', async ({ consolePage: page }) => {
  const main = page.locator('main');
  const rows = main.locator('tr[data-row-key]:visible');
  const filter = main.getByLabel('计划编码 / 名称');
  await filter.fill('billing-24');
  await filter.press('Enter');
  await expect(rows).toHaveCount(1);
  await main.getByRole('tab', { name: '触发记录' }).click();
  const trigger = main.getByRole('tabpanel', { name: '触发记录' });
  const field = trigger.getByRole('combobox', { name: '运行计划', exact: true });
  await field.press('ArrowDown');
  const menu = page
    .locator('.ant-select-dropdown:visible')
    .filter({ has: page.locator('[id="' + (await field.getAttribute('aria-controls')) + '"]') });
  await expect(menu.getByTitle('更新经营日报', { exact: true })).toBeVisible();
  await field.press('PageDown');
  await menu.getByTitle('更新经营日报 20', { exact: true }).click();
  await trigger.getByText('查询', { exact: true }).click();
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('report-21');
  await rows.getByRole('button', { name: '更新经营日报 20' }).click();
  const detail = page.getByRole('dialog', { name: '运行计划详情' });
  await expect(detail).toContainText('刷新报表快照');
  await expect(detail).toContainText('3600 秒延迟');
  await detail.getByRole('button', { name: '关闭' }).last().click();
  await expect(detail).toBeHidden();
  await trigger.getByText('重置', { exact: true }).click();
  await expect(rows).toHaveCount(20);
  await choose(page, field, '核对账单回调 21', 'billing-22');
  await trigger.getByText('查询', { exact: true }).click();
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('billing-22');
  await main.getByRole('tab', { name: '运行计划' }).click();
  await expect(filter).toHaveValue('billing-24');
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('billing-24');
});

test('窄屏切换计划调度、执行方式和集群策略，取消可继续编辑或放弃嵌套参数', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 375, height: 780 });
  const create = page.getByRole('button', { name: '新增计划' });
  await create.click();
  const form = page.getByRole('dialog', { name: '新增运行计划' });
  await expectLocalFormLabels(form, '调度器');
  const name = form.getByLabel('计划名称', { exact: true });
  const zone = form.getByLabel('时区', { exact: true });
  const pick = (label: string, value: string) =>
    choose(page, form.getByRole('combobox', { name: label, exact: true }), value);
  const checkLayout = async () => {
    await expectPlanWidth(form);
    const input = await name.boundingBox();
    const time = await zone.boundingBox();
    expect(time!.width).toBeCloseTo(input!.width, 0);
    const sizes = await Promise.all(
      ['调度器', '集群策略', '执行模式', '触发方式'].map((label) =>
        form.getByRole('combobox', { name: label, exact: true }).evaluate((node) => {
          const field = node.closest('.ant-select')!.getBoundingClientRect();
          return { width: field.width, left: field.left, right: field.right };
        })
      )
    );
    for (const size of sizes) {
      expect(size.width).toBeGreaterThanOrEqual((input!.width - 13) / 2);
      expect(size.left).toBeGreaterThanOrEqual(input!.x - 1);
      expect(size.right).toBeLessThanOrEqual(input!.x + input!.width + 1);
    }
    expect(Math.max(...sizes.map((s) => s.width)) - Math.min(...sizes.map((s) => s.width))).toBeLessThanOrEqual(1);
  };
  await name.fill('月末巡检');
  await pick('调度器', 'ElasticJob');
  await pick('集群策略', '广播');
  await pick('执行模式', '直接执行');
  await pick('触发方式', '固定延迟');
  await form.getByLabel('固定延迟秒数').fill('90');
  await zone.fill('America/Argentina/Buenos_Aires');
  await checkLayout();
  await page.setViewportSize({ width: 1440, height: 930 });
  await checkLayout();
  await page.setViewportSize({ width: 375, height: 780 });
  const action = (label: string) => form.getByRole('button', { name: label, exact: true });
  await action('新增执行参数').click();
  await form.getByLabel('执行参数键 1').fill('batch');
  await pick('执行参数类型 1', '对象');
  await action('新增子参数 1').click();
  const key = form.getByLabel('执行参数键 1.1');
  await key.fill('limit');
  await pick('执行参数类型 1.1', '数字');
  const value = form.getByLabel('执行参数值 1.1');
  await value.fill('30');
  await action('新增子参数 1').click();
  await action('删除执行参数 1.2').click();
  await expect(key).toBeFocused();
  await action('取消').click();
  await page.getByRole('button', { name: '继续编辑' }).click();
  await expect(value).toHaveValue('30');
  await expect(action('取消')).toBeFocused();
  await expect(name).toHaveValue('月末巡检');
  await expect(zone).toHaveValue('America/Argentina/Buenos_Aires');
  await value.press('Escape');
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(form).toBeHidden();
  await expect(create).toBeFocused();
  await create.press('Enter');
  await expect(name).toHaveValue('');
  await expect(zone).toHaveValue('Asia/Hong_Kong');
  await expect(key).toHaveCount(0);
  await expect(form).toContainText('Spring');
  await expect(form).toContainText('单节点');
  await action('取消').click();
  await expect(form).toBeHidden();
});
