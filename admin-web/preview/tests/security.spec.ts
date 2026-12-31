import { expect, type Page } from '@playwright/test';
import { holdRead, holdRequest, interrupt } from './mockTransport';
import { expectChoiceTitle, choose, login, mockClipboard, openMenu, platform, test } from './console';

test('审计组合查询、明细、翻页和重置，筛选文本不改变 DOM', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/compliance');
  const main = page.locator('main');
  const rows = main.locator('tr[data-row-key]');
  await expect(rows).toHaveCount(20);
  await main.locator('.ant-pagination-next').click();
  await expect(rows).toHaveCount(16);
  const action = main.getByPlaceholder('操作，例如 customer.update');
  await action.fill('workflow.run.start');
  await main.getByPlaceholder('Trace ID').fill('tr_001');
  await main.getByText('查询', { exact: true }).click();
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('workflow.run.start');
  await rows.getByText('查看').click();
  const drawer = page.getByRole('dialog', { name: '审计日志详情' });
  await expect(drawer).toContainText('workflow-101');
  await expect(drawer).toContainText('tr_001');
  const copy = await mockClipboard(page);
  await drawer.getByText('Payload', { exact: true }).click();
  await copy(drawer, '复制审计内容', JSON.stringify({ resourceId: '101', action: 'workflow.run.start' }));
  await drawer.getByRole('button', { name: '关闭' }).last().click();
  await expect(drawer).toBeHidden();
  await action.fill('"><i id="unsafe-input"></i>');
  await main.getByText('查询', { exact: true }).click();
  await expect(rows).toHaveCount(0);
  await expect(page.locator('#unsafe-input')).toHaveCount(0);
  await main.getByRole('button', { name: '重置' }).click();
  await expect(action).toHaveValue('');
  await expect(rows).toHaveCount(20);
});

test('审计日志四项条件精确匹配，去掉首尾空格，片段或大小写不同均无记录', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/compliance');
  const main = page.locator('main');
  const rows = main.locator('tr[data-row-key]');
  const fields = [
    ['操作，例如 customer.update', 'workflow.run.start', 'workflow'],
    ['资源类型', 'workflow', 'work'],
    ['资源 ID', '101', '10'],
    ['Trace ID', 'tr_001', 'tr_00', 'TR_001']
  ];
  const query = () => main.getByText('查询', { exact: true }).click();
  await expect(rows).toHaveCount(20);
  for (const [name, value] of fields) await main.getByPlaceholder(name).fill(' ' + value + ' ');
  await query();
  await expect(rows).toHaveCount(1);
  for (const [name, value, ...variants] of fields) {
    const input = main.getByPlaceholder(name);
    for (const partial of variants) {
      await input.fill(partial);
      await query();
      await expect(rows, name + ' 不应模糊匹配 ' + partial).toHaveCount(0);
      await input.fill(value);
      await query();
      await expect(rows).toHaveCount(1);
      await expect(rows).toContainText('tr_001');
    }
  }
});

test('窄屏从审计空结果清除筛选后可翻页，检查失败日志并返回原卡片', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/compliance');
  await page.setViewportSize({ width: 390, height: 830 });
  const logs = page.getByRole('region', { name: '审计日志' });
  const cards = logs.getByRole('article');
  await expect(cards).toHaveCount(20);
  await page.getByText('筛选条件', { exact: true }).click();
  await page.getByPlaceholder('Trace ID').fill('tr_00');
  await page.getByText('查询', { exact: true }).click();
  await expect(logs).toContainText('没有符合筛选条件的记录');
  await logs.getByRole('button', { name: '清除筛选' }).press('Enter');
  await expect(cards).toHaveCount(20);
  await expect(logs).toBeFocused();
  const next = logs.getByRole('listitem', { name: '下一页' });
  await next.press('Enter');
  await expect(cards).toHaveCount(16);
  const failed = cards.filter({ hasText: '失败' }).first();
  const view = failed.getByRole('button', { name: '查看' });
  await view.press('Enter');
  const detail = page.getByRole('dialog', { name: '审计日志详情' });
  await expect(detail).toContainText('资源版本已变化');
  await expect(detail).toContainText('tr_025');
  await detail.getByText('Payload', { exact: true }).click();
  await expect(detail).toContainText('"resourceId":"125"');
  await page.keyboard.press('Escape');
  await expect(detail).toBeHidden();
  await expect(view).toBeFocused();
  await expect(logs).toContainText('21–36 条');
});

test('权限目录搜索、分组收展、改名保存后切换权限类型并回查', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/permissions');
  const main = page.locator('main');
  const edit = main.getByRole('button', { name: '编辑 bi:dashboard:view' });
  await expect(edit).toBeVisible();
  await main.getByText('全部收起').click();
  await expect(edit).toBeHidden();
  await main.getByText('全部展开').click();
  await main.getByLabel('搜索权限点').fill('bi:dashboard:view');
  await edit.click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('权限名称').fill('浏览经营看板');
  await dialog.getByRole('button', { name: /保\s*存/ }).click();
  await expect(dialog).toBeHidden();
  await main.getByRole('tab', { name: 'MENU' }).click();
  await expect(main).toContainText('定时任务');
  await main.getByRole('tab', { name: 'API' }).click();
  await expect(main).toContainText('浏览经营看板');
});

test('账号安全创建、配置权限、明文仅显示一次、停启、重置并撤销演示 Key', async ({ homePage: page }) => {
  await page.locator('button[title="常飞"]').click();
  await page.getByRole('menuitem', { name: '账号安全' }).click();
  await page.getByRole('button', { name: '新建 API Key' }).click();
  const form = page.getByRole('dialog', { name: '新建 API Key' });
  await form.locator('#api-key-name').fill('订单运营');
  await form.getByRole('button', { name: /确\s*定/ }).click();
  const scope = page.getByRole('dialog', { name: '配置 API Key 权限' });
  await scope.getByRole('checkbox', { name: '查询元数据接收回执' }).check();
  await scope.getByRole('button', { name: /确\s*定/ }).click();
  const secret = page.getByLabel('API Key 明文');
  await expect(secret).toHaveValue(/^demo_/);
  const first = await secret.inputValue();
  const oneTime = page.getByRole('dialog', { name: '保存 API Key' });
  const copy = await mockClipboard(page, true);
  const copyButton = oneTime.getByRole('button', { name: '复制 API Key' });
  await copyButton.click();
  await expect(oneTime.getByRole('status')).toContainText('手动复制');
  await expect(secret).toBeFocused();
  await expect(secret).toHaveCount(1);
  expect(
    await secret.evaluate(
      (input: HTMLInputElement) => input.selectionStart === 0 && input.selectionEnd === input.value.length
    )
  ).toBe(true);
  await copy(oneTime, '复制 API Key', first);
  await expect(oneTime.getByRole('status')).toContainText('已复制');
  await copyButton.press('Escape');
  await expect(oneTime).toBeVisible();
  await page.getByText('我已保存').click();
  await expect(secret).toBeHidden();
  const row = page.locator('tr[data-row-key]').filter({ hasText: '订单运营' });
  await expect(row).toContainText(first.slice(-4));
  await expect(row).not.toContainText(first);
  await row.getByRole('button', { name: '配置权限 订单运营' }).click();
  await expect(scope.getByRole('checkbox', { name: '查询元数据接收回执' })).toBeChecked();
  await scope.getByRole('button', { name: /取\s*消/ }).click();
  for (const action of ['停用', '启用', '重置', '撤销']) {
    await row.getByRole('button', { name: action + ' 订单运营' }).click();
    if (action !== '启用') await page.getByRole('button', { name: action + '密钥' }).click();
    if (action === '重置') {
      await expect(secret).toHaveValue(/^demo_/);
      await expect(secret).not.toHaveValue(first);
      await expect(oneTime.getByRole('status')).toBeHidden();
      await copy(oneTime, '复制 API Key', await secret.inputValue());
      await expect(oneTime.getByRole('status')).toContainText('已复制');
      await page.getByText('我已保存').click();
      await expect(secret).toBeHidden();
    } else await expect(row).toContainText('已' + action);
  }
});

test('不限时 Key 拒绝全空白，修正后按权限创建并从编辑框回查，撤销后所有写操作禁用', async ({ homePage: page }) => {
  await page.locator('button[title="常飞"]').click();
  await page.getByRole('menuitem', { name: '账号安全' }).click();
  await page.getByRole('button', { name: '新建 API Key' }).click();
  const form = page.getByRole('dialog', { name: '新建 API Key' });
  const type = form.locator('#api-key-type');
  await form.getByText('自定义', { exact: true }).click();
  await expect(form.getByPlaceholder('选择到期时间')).toBeVisible();
  await choose(page, type, '不限时 Key');
  await expect(form.getByPlaceholder('选择到期时间')).toBeHidden();
  const name = form.locator('#api-key-name');
  const code = form.locator('#api-key-scenario-code');
  const reason = form.locator('#api-key-no-expiry-reason');
  for (const field of [name, code, reason]) await field.fill('  ');
  const save = form.getByRole('button', { name: /确\s*定/ });
  await save.click();
  const scope = page.getByRole('dialog', { name: '配置 API Key 权限' });
  await expect(form).toContainText('请输入 Key 名称');
  await expect(form).toContainText('请输入场景编码');
  await expect(form).toContainText('请输入不限时原因');
  await expect(name).toBeFocused();
  await expect(scope).toBeHidden();
  await name.fill('  日报订阅  ');
  await code.fill('  DAILY_REPORT  ');
  await reason.fill('  按日生成摘要  ');
  await save.click();
  const confirm = scope.getByRole('button', { name: /确\s*定/ });
  await confirm.click();
  await expect(scope).toContainText('请选择至少一个权限');
  await scope.getByRole('checkbox', { name: '查询元数据接收回执' }).check();
  await confirm.click();
  await page.getByText('我已保存').click();
  const row = page.locator('tr[data-row-key]').filter({ hasText: '日报订阅' });
  await expect(row).toContainText('不限时 Key');
  const action = (label: string) => row.getByRole('button', { name: label + ' 日报订阅' });
  await action('编辑').click();
  const edit = page.getByRole('dialog', { name: '编辑 API Key' });
  await expect(edit.locator('#api-key-scenario-code')).toHaveValue('DAILY_REPORT');
  await expect(edit.locator('#api-key-no-expiry-reason')).toHaveValue('按日生成摘要');
  await expect(edit.locator('#api-key-no-expiry-reason')).toBeDisabled();
  await edit.getByRole('button', { name: /取\s*消/ }).click();
  await action('撤销').click();
  await page.getByRole('button', { name: '撤销密钥' }).click();
  await expect(row).toContainText('已撤销');
  for (const label of ['编辑', '配置权限', '停用', '重置', '撤销']) await expect(action(label)).toBeDisabled();
  await page.setViewportSize({ width: 320, height: 760 });
  await expect(row.getByRole('button', { name: /更多操作 日报订阅/ })).toBeDisabled();
});

test('平台配置的账号安全可取消新建并通过浏览器历史返回原菜单', async ({ consolePage: page }) => {
  await page.locator('button[title="常飞"]').click();
  await page.getByRole('menuitem', { name: '账号安全' }).click();
  await expect(page).toHaveURL(/#\/platform\/account\/security$/);
  const create = page.getByRole('button', { name: '新建 API Key' });
  await create.click();
  const form = page.getByRole('dialog', { name: '新建 API Key' });
  await form.locator('#api-key-name').fill('未确认的名称');
  const cancel = form.getByRole('button', { name: /取\s*消/ });
  await cancel.click();
  await page.getByRole('button', { name: '继续编辑' }).click();
  await expect(form.locator('#api-key-name')).toHaveValue('未确认的名称');
  await cancel.click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(form).toBeHidden();
  await create.click();
  await expect(form.locator('#api-key-name')).toHaveValue('');
  await form.locator('#api-key-name').press('Escape');
  await expect(form).toBeHidden();
  await page.goBack();
  await expect(page).toHaveURL(/#\/platform\/scheduled-tasks/);
  await page.goForward();
  await expect(create).toBeVisible();
  await expect(page.locator('main')).not.toContainText('未确认的名称');
});

test('编辑密钥时校验并去重 IP 白名单，跨工作区核对保存与放弃修改', async ({ homePage: page }) => {
  const openKeys = async () => {
    await page.locator('button[title="常飞"]').click();
    await page.getByRole('menuitem', { name: '账号安全' }).click();
  };
  await openKeys();
  const main = page.locator('main');
  await expect(main.getByRole('button', { name: '停用 过期调试' })).toBeDisabled();
  await expect(main.getByRole('button', { name: '启用 临时同步' })).toBeEnabled();
  await main.getByRole('button', { name: '编辑 回执只读' }).click();
  const form = page.getByRole('dialog', { name: '编辑 API Key' });
  const address = form.getByPlaceholder('添加 IPv4 或 CIDR');
  const save = form.getByRole('button', { name: /确\s*定/ });
  await expect(form.locator('#api-key-type')).toBeDisabled();
  await form.locator('#api-key-name').fill('报表集成');
  await form.getByText('30 天', { exact: true }).click();
  await expect(form.getByRole('radio', { name: '30 天' })).toBeChecked();
  await expectChoiceTitle(form, '有效期', 'radiogroup');
  await expect(form.getByPlaceholder('选择到期时间')).toBeHidden();
  await address.fill('192.0.2.0/33');
  await save.click();
  await expect(form).toContainText('IP 或 CIDR 格式不正确');
  await expect(address).toHaveAccessibleName('IP 白名单');
  await expect(address).toHaveAttribute('aria-invalid', 'true');
  await expect(address).toBeFocused();
  await address.fill('192.0.2.0/24');
  await form.getByRole('button', { name: '添加 IP 白名单项' }).click();
  await address.fill('192.0.2.0/24, 198.51.100.7');
  await address.press('Enter');
  await expect(form.getByRole('button', { name: '移除 192.0.2.0/24' })).toHaveCount(1);
  await form.getByRole('button', { name: '移除 198.51.100.7' }).click();
  await save.click();
  await expect(form).toBeHidden();
  const row = main.locator('tr[data-row-key]').filter({ hasText: '报表集成' });
  await expect(row).toContainText('192.0.2.0/24');
  await expect(row).not.toContainText('198.51.100.7');
  await platform(page);
  await openKeys();
  await row.getByRole('button', { name: '编辑 报表集成' }).click();
  await form.getByRole('button', { name: '移除 192.0.2.0/24' }).click();
  await form.getByRole('button', { name: /取\s*消/ }).click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(form).toBeHidden();
  await main.getByRole('button', { name: '刷新 API Key' }).click();
  await expect(row).toContainText('192.0.2.0/24');
});

test('窄屏从更多操作启用和停用密钥，取消保留状态，返回桌面核对同一行', async ({ homePage: page }) => {
  await page.setViewportSize({ width: 320, height: 760 });
  await page.locator('button[title="常飞"]').click();
  await page.getByRole('menuitem', { name: '账号安全' }).click();
  const row = page.locator('tr[data-row-key]').filter({ hasText: '临时同步' });
  const more = row.getByRole('button', { name: /更多操作 临时同步/ });
  const action = async (name: string) => {
    await more.click();
    await page.getByRole('menuitem').getByText(name, { exact: true }).click();
  };
  await expect(row).toContainText('已停用');
  await action('启用');
  await expect(row).toContainText('已启用');
  await action('停用');
  const confirm = page.getByRole('dialog');
  await expect(confirm).toContainText('临时同步');
  await confirm.getByRole('button', { name: /取\s*消/ }).click();
  await expect(confirm).toBeHidden();
  await expect(row).toContainText('已启用');
  await action('停用');
  await confirm.getByRole('button', { name: '停用密钥' }).click();
  await expect(confirm).toBeHidden();
  await expect(row).toContainText('已停用');
  await page.setViewportSize({ width: 1440, height: 930 });
  await expect(more).toBeHidden();
  await expect(row.getByRole('button', { name: '启用 临时同步' })).toBeEnabled();
  await expect(row).toContainText('已停用');
});

test('审计发生时间按本地时区精确到秒，两端都包含，切换窄屏保留范围和已应用筛选', async ({ entryPage: page }) => {
  await page.clock.setFixedTime(await page.evaluate(() => new Date(2026, 11, 26, 14, 15, 16).getTime()));
  await login(page);
  await platform(page);
  await openMenu(page, '/platform/compliance');
  const main = page.locator('main');
  const logs = main.getByRole('region', { name: '审计日志' });
  const rows = logs.locator('tr[data-row-key]');
  const cards = logs.getByRole('article');
  const query = main.getByText('查询', { exact: true });
  await expect(rows).toHaveCount(20);
  await expect(rows.first()).toContainText('2026-12-26 14:15:16');
  await main.locator('.ant-pagination-next').click();
  await expect(rows).toHaveCount(16);
  const start = main.getByPlaceholder('发生开始');
  const end = main.getByPlaceholder('发生结束');
  await start.click();
  await start.fill('2026-12-26 12:15:16');
  await start.press('Enter');
  await expect(start).toHaveValue('2026-12-26 12:15:16');
  await expect(end).toBeFocused();
  await expect(rows).toHaveCount(16);
  await end.fill('2026-12-26 13:15:16');
  await end.press('Enter');
  await expect(start).toHaveValue('2026-12-26 12:15:16');
  await expect(end).toHaveValue('2026-12-26 13:15:16');
  await expect(rows).toHaveCount(16);
  await query.click();
  await expect(rows).toHaveCount(2);
  await expect(rows.nth(0)).toContainText('13:15:16');
  await expect(rows.nth(1)).toContainText('12:15:16');
  await page.setViewportSize({ width: 390, height: 830 });
  await expect(cards).toHaveCount(2);
  const panel = main.getByText('筛选条件', { exact: true });
  await panel.click();
  const field = (name: string) => main.getByLabel('发生时间' + name, { exact: true });
  const fromTime = field('起点时间');
  const toTime = field('终点时间');
  await expect(field('起点日期')).toHaveValue('2026-12-26');
  await expect(field('终点日期')).toHaveValue('2026-12-26');
  await expect(fromTime).toHaveValue('12:15:16');
  await expect(toTime).toHaveValue('13:15:16');
  await fromTime.fill('13:15:17');
  await fromTime.press('Enter');
  await query.click();
  await expect(main).toContainText('结束时间不能早于开始时间');
  await expect(cards).toHaveCount(2);
  await fromTime.fill('13:15:16');
  await fromTime.press('Enter');
  await expect(main).not.toContainText('结束时间不能早于开始时间');
  await expect(cards).toHaveCount(2);
  await query.click();
  await expect(cards).toHaveCount(1);
  await expect(cards).toContainText('13:15:16');
  await expect(query).toBeHidden();
  await panel.click();
  await main.getByRole('button', { name: '清除时间' }).click();
  await expect(fromTime).toBeDisabled();
  await expect(toTime).toBeDisabled();
  await query.click();
  await expect(cards).toHaveCount(20);
  await expect(logs).toContainText('共 36 条');
});

test('自定义到期时间必须晚于当前时刻，选择权限时到期则返回原表单修正并保留选择', async ({ homePage: page }) => {
  const now = await page.evaluate(() => new Date(2026, 11, 26, 10, 15).getTime());
  await page.clock.setFixedTime(now);
  await page.locator('button[title="常飞"]').click();
  await page.getByRole('menuitem', { name: '账号安全' }).click();
  const create = page.getByRole('button', { name: '新建 API Key' });
  await create.click();
  const form = page.getByRole('dialog', { name: '新建 API Key' });
  const name = form.locator('#api-key-name');
  const save = form.getByRole('button', { name: /确\s*定/ });
  const permissions = page.getByRole('dialog', { name: '配置 API Key 权限' });
  const submit = permissions.getByRole('button', { name: /确\s*定/ });
  const read = permissions.getByRole('checkbox', { name: 'MCP 加法工具调用' });
  const secret = page.getByRole('dialog', { name: '保存 API Key' });
  const row = page.locator('tr[data-row-key]').filter({ hasText: '验收自定义期限' });
  await name.fill('验收自定义期限');
  await form.getByText('自定义', { exact: true }).click();
  const expiry = form.getByPlaceholder('选择到期时间');
  const typeDate = async (text: string) => {
    await expiry.click();
    await expiry.fill(text);
    await expiry.press('Enter');
    await expect(expiry).toHaveValue(text);
  };
  for (const text of ['2026-12-25 20:15', '2026-12-26 10:15']) {
    await typeDate(text);
    await save.click();
    await expect(form).toContainText('到期时间必须晚于当前时间');
    await expect(expiry).toBeFocused();
    await expect(permissions).toBeHidden();
  }
  await typeDate('2026-12-26 10:16');
  await expect(form).not.toContainText('到期时间必须晚于当前时间');
  await save.click();
  await read.check();
  await page.clock.setFixedTime(now + 60000);
  await submit.click();
  await expect(permissions).toBeHidden();
  await expect(secret).toBeHidden();
  await expect(row).toHaveCount(0);
  await expect(name).toHaveValue('验收自定义期限');
  await expect(expiry).toHaveValue('2026-12-26 10:16');
  await expect(form).toContainText('到期时间必须晚于当前时间');
  await expect(expiry).toBeFocused();
  await typeDate('2026-12-31 18:00');
  await save.click();
  await expect(read).toBeChecked();
  await submit.click();
  await secret.getByText('我已保存').click();
  await expect(create).toBeFocused();
  await expect(row).toHaveCount(1);
  await expect(row).toContainText('已启用');
  await row.getByRole('button', { name: '编辑 验收自定义期限' }).click();
  const edit = page.getByRole('dialog', { name: '编辑 API Key' });
  const editDate = edit.getByPlaceholder('选择到期时间');
  await expect(editDate).toHaveValue('2026-12-31 18:00');
  await editDate.click();
  await editDate.fill('2026-12-26 10:15');
  await editDate.press('Enter');
  await edit.getByRole('button', { name: /确\s*定/ }).click();
  await expect(edit).toContainText('到期时间必须晚于当前时间');
  await expect(editDate).toBeFocused();
  await edit.getByText('7 天', { exact: true }).click();
  await edit.getByRole('button', { name: /确\s*定/ }).click();
  await expect(edit).toBeHidden();
  await row.getByRole('button', { name: '编辑 验收自定义期限' }).click();
  await expect(editDate).toHaveValue('2027-01-02 10:16');
});

test('已过期记录允许改名和延期，取消重置保持过期，重置成功才会启用并保留期限', async ({ entryPage: page }) => {
  const now = await page.evaluate(() => new Date(2026, 11, 26, 9, 45).getTime());
  await page.clock.setFixedTime(now);
  await login(page);
  await page.locator('button[title="常飞"]').click();
  await page.getByRole('menuitem', { name: '账号安全' }).click();
  const row = page.locator('tr[data-row-key]').filter({ hasText: '过期调试' });
  const edit = page.getByRole('dialog', { name: '编辑 API Key' });
  const reset = page.getByRole('dialog', { name: /重置 API Key/ });
  const expiry = edit.getByPlaceholder('选择到期时间');
  const submit = edit.getByRole('button', { name: /确\s*定/ });
  const action = (op: string) => row.getByRole('button', { name: op + ' 过期调试', exact: false });
  await action('重置').click();
  await expect(reset.getByRole('radiogroup', { name: '新密钥有效期' })).toBeVisible();
  await reset.getByRole('button', { name: '重置密钥' }).click();
  await expect(reset).toContainText('请为新密钥选择有效期');
  await reset.getByText('90 天').click();
  await reset.getByRole('button', { name: /取\s*消/ }).click();
  await expect(action('重置')).toBeFocused();
  await expect(row).toContainText('已过期');
  await expect(row).toContainText('demo...0002');
  await action('编辑').click();
  await edit.locator('#api-key-name').fill('过期调试验收');
  await submit.click();
  await expect(edit).toBeHidden();
  await expect(row).toContainText('过期调试验收');
  await action('编辑').click();
  await edit.getByText('7 天', { exact: true }).click();
  await submit.click();
  await expect(edit).toBeHidden();
  await page.getByRole('button', { name: '刷新 API Key' }).click();
  await expect(row).toContainText('已过期');
  await expect(action('停用')).toBeDisabled();
  await action('重置').click();
  await expect(reset).toBeVisible();
  await expect(reset.getByRole('radiogroup')).toBeHidden();
  await reset.getByRole('button', { name: '重置密钥' }).click();
  await page.getByRole('dialog', { name: '保存 API Key' }).getByText('我已保存').click();
  await expect(action('重置')).toBeFocused();
  await expect(row).toContainText('已启用');
  await expect(action('停用')).toBeEnabled();
  await action('编辑').click();
  await expect(expiry).toHaveValue('2027-01-02 09:45');
});

async function permissionPicker(page: Page) {
  await page.locator('button[title="常飞"]').click();
  await page.getByRole('menuitem', { name: '账号安全' }).click();
  const open = (key: string) => page.getByRole('button', { name: '配置权限 ' + key, exact: true }).click();
  const dialog = page.getByRole('dialog', { name: '配置 API Key 权限' });
  const cancel = dialog.getByRole('button', { name: /取\s*消/ });
  const ok = dialog.getByRole('button', { name: /确\s*定/ });
  const read = dialog.getByRole('checkbox', { name: 'MCP 加法工具调用' });
  const view = dialog.getByRole('checkbox', { name: '查询元数据接收回执' });
  return { open, dialog, cancel, ok, read, view };
}

test('权限目录刷新失败时隐藏旧权限并禁用提交，弹窗内重试后保存再回查', async ({ homePage: page }) => {
  const { open, dialog, cancel, ok, read, view } = await permissionPicker(page);
  await open('回执只读');
  await expect(view).toBeChecked();
  await cancel.click();
  await expect(dialog).toBeHidden();
  await interrupt(page, /\/iam\/permissions$/, 'send', 'GET');
  await open('临时同步');
  await expect(dialog).toContainText('权限列表加载失败');
  await expect(ok).toBeDisabled();
  await expect(view).toBeHidden();
  await expect(dialog).not.toContainText('暂无可用');
  const retry = dialog.getByRole('button', { name: '重新加载权限' });
  await retry.click();
  await expect(view).toBeChecked();
  await expect(retry).toBeHidden();
  await read.check();
  await ok.click();
  await expect(dialog).toBeHidden();
  await open('临时同步');
  await expect(read).toBeChecked();
  await cancel.click();
  await open('回执只读');
  await expect(view).toBeChecked();
  await expect(read).not.toBeChecked();
});

test('关闭加载中的权限框再新建，旧读取不能阻塞下一次打开或覆盖这次选择', async ({ homePage: page }) => {
  const { open, dialog, cancel, ok, read, view } = await permissionPicker(page);
  const resume = await holdRead(page, /\/iam\/permissions$/);
  try {
    await open('回执只读');
    await expect(dialog).toContainText('正在加载权限');
    await expect(ok).toBeDisabled();
    await cancel.click();
    await expect(dialog).toBeHidden();
    await page.getByRole('button', { name: '新建 API Key' }).click();
    const form = page.getByRole('dialog', { name: '新建 API Key' });
    await form.locator('#api-key-name').fill('独立权限验收');
    await form.getByRole('button', { name: /确\s*定/ }).click();
    await expect(view).not.toBeChecked();
    await read.check();
  } finally {
    await resume();
  }
  await expect(view).not.toBeChecked();
  await expect(read).toBeChecked();
  await ok.click();
  await page.getByRole('dialog', { name: '保存 API Key' }).getByText('我已保存').click();
  await open('独立权限验收');
  await expect(view).not.toBeChecked();
  await expect(read).toBeChecked();
});

test('权限写入失败保留勾选并显示行内错误，提交期间冻结选项', async ({ homePage: page }) => {
  const { open, dialog, ok, cancel, read, view } = await permissionPicker(page);
  await open('回执只读');
  await expect(view).toBeChecked();
  await read.check();
  const endpoint = /\/security\/api-keys\/1$/;
  await interrupt(page, endpoint, 'send', 'PATCH');
  await ok.click();
  await expect(dialog.getByRole('alert')).toContainText('网络异常');
  await expect(read).toBeChecked();
  await expect(view).toBeChecked();
  const resume = await holdRequest(page, endpoint, 'PATCH');
  try {
    await ok.click();
    await expect(cancel).toBeDisabled();
    await expect(read).toBeDisabled();
    await expect(dialog.getByRole('checkbox', { name: 'mcp 模块' })).toBeDisabled();
    await expect(dialog.getByRole('alert')).toBeHidden();
  } finally {
    await resume();
  }
  await expect(dialog).toBeHidden();
  await open('回执只读');
  await expect(read).toBeChecked();
  await expect(view).toBeChecked();
});

for (const phase of ['send', 'response'] as const) {
  test('新建结果不明时刷新列表核对，不重复创建或补显示一次性内容 · ' + phase, async ({ homePage: page }) => {
    const { ok, dialog, view } = await permissionPicker(page);
    await page.getByRole('button', { name: '新建 API Key' }).click();
    const form = page.getByRole('dialog', { name: '新建 API Key' });
    await form.locator('#api-key-name').fill('新建结果核对');
    await form.getByRole('button', { name: /确\s*定/ }).click();
    await view.check();
    await interrupt(page, /\/security\/api-keys$/, phase);
    await ok.click();
    await expect(dialog).toBeHidden();
    const main = page.locator('main');
    const warning = main.getByRole('alert').filter({ hasText: '无法确认新建结果' });
    await expect(warning).toContainText('核对');
    const row = main.locator('tr[data-row-key]').filter({ hasText: '新建结果核对' });
    await expect(row).toHaveCount(phase === 'response' ? 1 : 0);
    await expect(page.getByLabel('API Key 明文')).toHaveCount(0);
    await main.getByRole('button', { name: '刷新 API Key' }).click();
    await expect(row).toHaveCount(phase === 'response' ? 1 : 0);
    await warning.getByRole('button', { name: '我已核对' }).click();
    await expect(warning).toBeHidden();
    await expect(page.getByRole('button', { name: '刷新 API Key' })).toBeFocused();
  });
}

test('重置已在本地生效但回执中断，列表反映新状态且不会静默重复重置', async ({ homePage: page }) => {
  await permissionPicker(page);
  const main = page.locator('main');
  const row = main.locator('tr[data-row-key]').filter({ hasText: '临时同步' });
  await expect(row).toContainText('已停用');
  await row.getByRole('button', { name: '重置 临时同步' }).click();
  const dialog = page.getByRole('dialog', { name: /重置 API Key/ });
  await interrupt(page, /\/security\/api-keys\/2\/reset$/, 'response');
  await dialog.getByRole('button', { name: '重置密钥' }).click();
  await expect(dialog).toBeHidden();
  const warning = main.getByRole('alert').filter({ hasText: '无法确认重置结果' });
  await expect(warning).toContainText('临时同步');
  await expect(row).toContainText('已启用');
  await expect(page.getByLabel('API Key 明文')).toHaveCount(0);
  const updated = await row.innerText();
  await main.getByRole('button', { name: '刷新 API Key' }).click();
  await expect(row).toHaveText(updated, { useInnerText: true });
  await warning.getByRole('button', { name: '我已核对' }).click();
  await expect(warning).toBeHidden();
  await expect(main.getByRole('button', { name: '刷新 API Key' })).toBeFocused();
});

test('权限目录逐级收展，修改 API Key 授权后账号安全只列出当前允许的动作', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 1440, height: 540 });
  await openMenu(page, '/platform/permissions');
  const main = page.locator('main');
  const button = (name: string) => main.getByRole('button', { name, exact: true });
  const edit = button('编辑 im:channel:manage');
  const row = main.locator('tr[data-row-key="im:channel:manage"]');
  await button('收起分组 im:channel').press('Enter');
  await expect(edit).toBeHidden();
  await button('收起分组 im').click();
  await expect(button('展开分组 im:channel')).toBeHidden();
  await expect(button('编辑 bi:dashboard:view')).toBeVisible();
  await button('展开分组 im').click();
  await expect(edit).toBeHidden();
  await button('展开分组 im:channel').click();
  await expect(row).toContainText('禁止');
  await edit.click();
  const form = page.getByRole('dialog', { name: '编辑权限点' });
  const allowed = form.getByRole('checkbox', { name: '允许 API Key 授权（仅服务端动作）' });
  const save = form.getByRole('button', { name: '保存' });
  await expect(allowed).not.toBeChecked();
  await allowed.check();
  await form.getByLabel('描述').fill('仅限渠道配置');
  await form.getByLabel('权限名称').fill('  ');
  await save.click();
  await expect(form).toContainText('请输入权限名称');
  await expect(form.getByLabel('权限名称')).toBeFocused();
  await form.getByLabel('权限名称').fill('  维护演示渠道  ');
  await interrupt(page, /\/iam\/permissions\/\d+$/, 'send', 'PUT');
  await save.click();
  await expect(form.getByRole('alert')).toContainText('保存失败');
  await expect(form.getByRole('alert')).toBeInViewport({ ratio: 0.99 });
  await expect(allowed).toBeChecked();
  await save.click();
  await expect(form).toBeHidden();
  await expect(edit).toBeFocused();
  await expect(row).toContainText('允许');
  await main.getByRole('button', { name: '刷新' }).click();
  await expect(row).toContainText('维护演示渠道');
  await edit.click();
  await expect(form.getByLabel('权限名称')).toHaveValue('维护演示渠道');
  await expect(form.getByLabel('描述')).toHaveValue('仅限渠道配置');
  await expect(allowed).toBeChecked();
  await allowed.uncheck();
  await form.getByRole('button', { name: '取消' }).click();
  await page.getByRole('button', { name: '继续编辑' }).click();
  await expect(allowed).not.toBeChecked();
  await form.getByRole('button', { name: '取消' }).click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(edit).toBeFocused();
  await expect(row).toContainText('允许');
  const { open, dialog, cancel, view, ok } = await permissionPicker(page);
  await open('回执只读');
  await expect(view).toBeChecked();
  const channel = dialog.getByRole('checkbox', { name: '维护演示渠道', exact: true });
  await channel.check();
  await ok.click();
  await expect(dialog).toBeHidden();
  await open('回执只读');
  await expect(channel).toBeChecked();
  await cancel.click();
  await page.goBack();
  await expect(edit).toBeVisible();
  await edit.click();
  await allowed.uncheck();
  await save.click();
  await expect(row).toContainText('禁止');
  await permissionPicker(page);
  await open('回执只读');
  await expect(view).toBeChecked();
  await expect(channel).toBeHidden();
  await cancel.click();

  await main.getByRole('button', { name: '编辑 回执只读' }).click();
  const settings = page.getByRole('dialog', { name: '编辑 API Key' });
  await settings.locator('#api-key-name').fill('报表读者');
  await settings.getByRole('button', { name: '确定' }).click();
  await expect(settings).toBeHidden();
  await expect(main.getByRole('button', { name: '编辑 报表读者' })).toBeVisible();
  await page.goBack();
  await edit.click();
  await allowed.check();
  await save.click();
  await expect(row).toContainText('允许');
  await permissionPicker(page);
  await open('报表读者');
  await expect(view).toBeChecked();
  await expect(channel).toBeVisible();
  await expect(channel).not.toBeChecked();
  await cancel.click();
});

test('菜单、数据和文件权限不允许 API Key 授权，搜索空态可恢复，取消回到原权限点', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/permissions');
  const main = page.locator('main');
  const search = main.getByLabel('搜索权限点');
  for (const [tab, code] of [
    ['MENU', 'bi:dashboard:*'],
    ['DATA', 'iam:organization:scope'],
    ['FILE', 'demo:archive:classify']
  ]) {
    await main.getByRole('tab', { name: tab, exact: true }).click();
    const edit = main.getByRole('button', { name: '编辑 ' + code, exact: true });
    await expect(edit).toBeVisible();
    await search.fill('no_such_permission');
    await expect(main).toContainText('没有符合条件的权限点');
    await search.fill('  ' + code + '  ');
    await edit.press('Enter');
    const form = page.getByRole('dialog', { name: '编辑权限点' });
    await expect(form).toContainText(tab + ' · ' + code);
    await expect(form.getByRole('checkbox')).toBeDisabled();
    await expect(form.getByRole('checkbox')).not.toBeChecked();
    await form.getByLabel('描述').press('Escape');
    await expect(edit).toBeFocused();
  }
});

test('窄屏权限目录清除检索、切到文件权限，保存未完成时禁止重复操作和误关', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/permissions');
  await page.setViewportSize({ width: 320, height: 740 });
  const main = page.locator('main');
  const search = main.getByLabel('搜索权限点');
  await search.fill('不匹配的动作');
  await expect(main).toContainText('没有符合条件的权限点');
  await main.getByRole('button', { name: '清除搜索' }).click();
  await expect(search).toBeFocused();
  await expect(search).toHaveValue('');
  const edit = main.getByRole('button', { name: '编辑 bi:dashboard:view' });
  await search.fill('bi:dashboard:view');
  await expect(edit).toBeVisible();
  await search.press('Escape');
  await expect(search).toHaveValue('');
  await main.getByRole('tab', { name: 'FILE', exact: true }).click();
  const file = main.getByRole('button', { name: '编辑 demo:archive:classify' });
  await file.click();
  const dialog = page.getByRole('dialog', { name: '编辑权限点' });
  const name = dialog.getByLabel('权限名称');
  await name.fill('设置归档分类');
  const release = await holdRequest(page, /\/iam\/permissions\/\d+$/, 'PUT');
  try {
    await dialog.getByRole('button', { name: '保存' }).click();
    await expect(name).toBeDisabled();
    await expect(dialog.getByRole('button', { name: '取消' })).toBeDisabled();
    await page.keyboard.press('Escape');
    await expect(dialog).toBeVisible();
    expect(await dialog.evaluate((el) => el.scrollWidth - el.clientWidth)).toBeLessThanOrEqual(1);
  } finally {
    await release();
  }
  await expect(file).toBeFocused();
  await expect(main).toContainText('设置归档分类');
  expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)).toBeLessThanOrEqual(1);
  await page.setViewportSize({ width: 1440, height: 900 });
  await expect(main.getByRole('tab', { name: 'FILE', exact: true })).toHaveAttribute('aria-selected', 'true');
  await main.getByRole('button', { name: '刷新' }).click();
  await expect(main).toContainText('设置归档分类');
  await file.click();
  await expect(name).toHaveValue('设置归档分类');
  await expect(dialog.getByRole('checkbox')).toBeDisabled();
  await dialog.getByRole('button', { name: '取消' }).click();
  await expect(file).toBeFocused();
});

for (const width of [390, 1366]) {
  test(`权限目录批量展开与收起保留键盘焦点，检索和清除恢复分组 ${width}`, async ({ consolePage: page }) => {
    await openMenu(page, '/platform/permissions');
    await page.setViewportSize({ width, height: 900 });
    const main = page.locator('main');
    const button = (name: string) => main.getByRole('button', { name, exact: true });
    const search = main.getByLabel('搜索权限点');
    const edit = button('编辑 bi:dashboard:view');
    await expect(edit).toBeVisible();
    await button('收起分组 bi:dashboard').press('Enter');
    await expect(button('展开分组 bi:dashboard')).toBeFocused();
    for (const name of ['全部收起', '全部展开']) {
      const trigger = button(name);
      await trigger.press('Enter');
      await expect(trigger).toBeDisabled();
      await expect(trigger).toBeFocused();
      await expect(trigger).toBeInViewport();
      await page.keyboard.press('Enter');
      if (name === '全部收起') await expect(edit).toBeHidden();
      else await expect(edit).toBeVisible();
    }
    await search.fill('无此权限点');
    await expect(button('全部收起')).toBeDisabled();
    await expect(button('全部展开')).toBeDisabled();
    await search.press('Escape');
    await expect(search).toBeFocused();
    await expect(edit).toBeVisible();
  });

  test(`权限点修改名称后不再命中筛选回搜索框，改布局仍命中回编辑按钮 ${width}`, async ({ consolePage: page }) => {
    await openMenu(page, '/platform/permissions');
    await page.setViewportSize({ width, height: 900 });
    const main = page.locator('main');
    const search = main.getByLabel('搜索权限点');
    const edit = main.getByRole('button', { name: '编辑 bi:dashboard:view', exact: true });
    const dialog = page.getByRole('dialog', { name: '编辑权限点' });
    await search.fill('查看数据驾驶舱');
    await edit.click();
    await dialog.getByLabel('权限名称').fill('浏览数据看板');
    await dialog.getByRole('button', { name: '保存' }).click();
    await expect(dialog).toBeHidden();
    await expect(main).toContainText('没有符合条件的权限点');
    await expect(search).toHaveValue('查看数据驾驶舱');
    await expect(search).toBeFocused();
    await expect(search).toBeInViewport();
    await page.keyboard.press('Escape');
    await expect(search).toHaveValue('');
    await expect(main).toContainText('浏览数据看板');
    await edit.click();
    await expect(dialog.getByLabel('权限名称')).toHaveValue('浏览数据看板');
    await page.setViewportSize({ width: width === 390 ? 1440 : 390, height: 900 });
    await expect(main.getByRole('columnheader', { name: '权限点', exact: true })).toHaveCount(width === 390 ? 0 : 1);
    await dialog.getByRole('button', { name: '取消' }).click();
    await expect(edit).toBeFocused();
    await expect(edit).toBeInViewport();
    await page.keyboard.press('Enter');
    await expect(dialog.getByLabel('权限名称')).toHaveValue('浏览数据看板');
  });
}

test('权限登记目录保留真实动作分类、独立于菜单的权限及逐项授权状态', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/permissions');
  const main = page.locator('main');
  await expect(main.getByRole('status')).toHaveText('共 322 条');
  const search = main.getByLabel('搜索权限点');
  for (const [code, name, allowed] of [
    ['iam:org:create', '新建下级组织', false],
    ['bi:dashboard:view', '查看数据驾驶舱', false],
    ['mcp:tool:add', 'MCP 加法工具调用', true],
    ['agent:skill:security-retire', '安全退役 Agent Skill', false]
  ] as const) {
    await search.fill(code);
    await main.getByRole('button', { name: '编辑 ' + code, exact: true }).click();
    const dialog = page.getByRole('dialog', { name: '编辑权限点' });
    await expect(dialog).toContainText('API · ' + code);
    await expect(dialog.getByLabel('权限名称')).toHaveValue(name);
    const checkbox = dialog.getByRole('checkbox');
    await expect(checkbox).toBeEnabled();
    await expect(checkbox).toBeChecked({ checked: allowed });
    await dialog.getByRole('button', { name: '取消' }).click();
    await expect(dialog).toBeHidden();
  }
  await main.getByRole('tab', { name: 'MENU', exact: true }).click();
  await expect(main.getByRole('status')).toHaveText('共 62 条');
  await main.getByRole('tab', { name: 'BUTTON', exact: true }).click();
  await expect(main.getByRole('status')).toHaveText('共 0 条');
  await expect(main).toContainText('暂无权限点');
});

test('授权树快速收起再展开模块，保留已选动作及草稿', async ({ homePage: page }) => {
  const { open, dialog, read, view, cancel } = await permissionPicker(page);
  await open('回执只读');
  await expect(view).toBeChecked();
  await read.check();
  const module = dialog.getByRole('treeitem', { name: /mcp 模块/ });
  await expect(module).toHaveAttribute('aria-expanded', 'true');
  await module.locator('.ant-tree-switcher').dblclick();
  await expect(module).toHaveAttribute('aria-expanded', 'true');
  await expect(read).toBeChecked();
  await expect(view).toBeChecked();
  await cancel.click();
  await expect(dialog).toBeHidden();
  await open('回执只读');
  await expect(read).not.toBeChecked();
  await expect(view).toBeChecked();
});

test('账号安全权限树键盘折叠展开，空格勾选不触发提交，取消后清空选择', async ({ homePage: page }) => {
  await page.locator('button[title="常飞"]').click();
  await page.getByRole('menuitem', { name: '账号安全' }).click();
  const create = page.getByRole('button', { name: '新建 API Key' });
  const form = page.getByRole('dialog', { name: '新建 API Key' });
  const scope = page.getByRole('dialog', { name: '配置 API Key 权限' });
  const tree = scope.getByRole('tree', { name: 'API Key 权限' });
  const keyboard = scope.getByRole('textbox', { name: 'API Key 权限' });
  const first = tree.getByRole('treeitem').first();
  const group = first.getByRole('checkbox');
  const open = async () => {
    await create.click();
    await form.locator('#api-key-name').fill('权限树检查');
    await form.getByRole('button', { name: '确定', exact: true }).click();
    await expect(first).toHaveAttribute('aria-expanded', 'true');
    await expect(group).not.toBeChecked();
  };
  await open();
  await keyboard.focus();
  await page.keyboard.press('ArrowDown');
  await expect(scope.locator('[aria-live="assertive"]')).toHaveText((await group.getAttribute('aria-label'))!);
  await page.keyboard.press('Enter');
  await expect(first).toHaveAttribute('aria-expanded', 'false');
  await expect(group).not.toBeChecked();
  await page.keyboard.press('Space');
  await expect(group).toBeChecked();
  // The first dialog can finish closing after the user has entered the tree.
  await expect(form).toBeHidden();
  await expect(keyboard).toBeFocused();
  await page.keyboard.press('ArrowRight');
  await expect(first).toHaveAttribute('aria-expanded', 'true');
  await expect(tree.getByRole('treeitem').nth(1).getByRole('checkbox')).toBeChecked();
  await scope.getByRole('button', { name: '取消', exact: true }).click();
  await expect(scope).toBeHidden();
  await expect(create).toBeFocused();
  await expect(page.getByRole('dialog', { name: '保存 API Key' })).toHaveCount(0);
  await open();
  await page.keyboard.press('Escape');
  await expect(scope).toBeHidden();
  await expect(create).toBeFocused();
});

test('窄屏加载权限目录时先检索，结果出现后编辑按钮不随刷新图标移位', async ({ consolePage: page }) => {
  const main = page.locator('main');
  const edit = main.getByRole('button', { name: '编辑 bi:dashboard:view', exact: true });
  const refresh = main.getByRole('button', { name: '刷新', exact: true });
  const resume = await holdRead(page, /\/iam\/permissions$/);
  try {
    await openMenu(page, '/platform/permissions');
    await page.setViewportSize({ width: 390, height: 900 });
    await expect(main.getByText('正在加载权限点…')).toBeVisible();
    await main.getByLabel('搜索权限点').fill('查看数据驾驶舱');
    await expect(edit).toHaveCount(0);
  } finally {
    await resume();
  }
  // Aim at the first available result. A second layout pass must not move it out from under the pointer.
  const point = await edit.evaluate(button => {
    const rect = button.getBoundingClientRect();
    return { x: rect.left + rect.width / 2, y: rect.top + rect.height / 2 };
  });
  await refresh.evaluate(async button => {
    await new Promise<void>(done => requestAnimationFrame(() => requestAnimationFrame(() => done())));
    await Promise.allSettled(button.getAnimations({ subtree: true })
      .filter(animation => Number.isFinite(animation.effect?.getComputedTiming().endTime))
      .map(animation => animation.finished));
  });
  expect(await edit.evaluate((button, { x, y }) => button.contains(document.elementFromPoint(x, y)), point)).toBe(true);
  await page.mouse.click(point.x, point.y);
  const dialog = page.getByRole('dialog', { name: '编辑权限点' });
  await expect(dialog.getByLabel('权限名称')).toHaveValue('查看数据驾驶舱');
  await dialog.getByRole('button', { name: '取消' }).click();
  await expect(edit).toBeFocused();
});
