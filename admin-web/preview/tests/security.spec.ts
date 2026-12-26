import { expect } from '@playwright/test';
import { choose, openMenu, platform, test } from './console';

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
  await scope.getByRole('checkbox', { name: '查看数据驾驶舱' }).check();
  await scope.getByRole('button', { name: /确\s*定/ }).click();
  const secret = page.getByLabel('API Key 明文');
  await expect(secret).toHaveValue(/^demo_/);
  const first = await secret.inputValue();
  await page.getByText('我已保存').click();
  await expect(secret).toBeHidden();
  const row = page.locator('tr[data-row-key]').filter({ hasText: '订单运营' });
  await expect(row).toContainText(first.slice(-4));
  await expect(row).not.toContainText(first);
  await row.getByRole('button', { name: '配置权限 订单运营' }).click();
  await expect(scope.getByRole('checkbox', { name: '查看数据驾驶舱' })).toBeChecked();
  await scope.getByRole('button', { name: /取\s*消/ }).click();
  for (const action of ['停用', '启用', '重置', '撤销']) {
    await row.getByRole('button', { name: action + ' 订单运营' }).click();
    if (action !== '启用') await page.getByRole('button', { name: action + '密钥' }).click();
    if (action === '重置') {
      await expect(secret).toHaveValue(/^demo_/);
      await expect(secret).not.toHaveValue(first);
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
  await scope.getByRole('checkbox', { name: '查看数据驾驶舱' }).check();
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
  await main.getByRole('button', { name: '编辑 报表只读' }).click();
  const form = page.getByRole('dialog', { name: '编辑 API Key' });
  const address = form.getByPlaceholder('添加 IPv4 或 CIDR');
  const save = form.getByRole('button', { name: /确\s*定/ });
  await expect(form.locator('#api-key-type')).toBeDisabled();
  await form.locator('#api-key-name').fill('报表集成');
  await form.getByText('30 天', { exact: true }).click();
  await expect(form.getByRole('radio', { name: '30 天' })).toBeChecked();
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
