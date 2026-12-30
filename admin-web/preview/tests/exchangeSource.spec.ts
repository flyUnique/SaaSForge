import { expect } from '@playwright/test';
import { choose, expectSectionMenu, openMenu, selectMenu, test, watchDrawerExit } from './console';

test.beforeEach(async ({ consolePage: page }) => {
  await openMenu(page, '/platform/bi/data-exchange');
  await page.getByRole('tab', { name: '数据源管理' }).click();
});

test('编辑配置保留草稿或放弃，详情抽屉只显示已发布策略，关闭后焦点返回原行', async ({ consolePage: page }) => {
  const edit = page.getByRole('button', { name: '编辑配置 current', exact: true });
  await edit.click();
  const modal = page.getByRole('dialog', { name: '编辑数据源配置' });
  const tables = modal.locator('[aria-label="授权表"]');
  await expect(tables).toHaveValue('');
  await tables.fill('public.weekly_sales');
  await modal.getByText('取消', { exact: true }).click();
  await page.getByText('继续编辑', { exact: true }).click();
  await expect(page.getByRole('dialog', { name: '放弃未保存的修改？' })).toBeHidden();
  await expect(tables).toHaveValue('public.weekly_sales');
  await page.keyboard.press('Escape');
  await page.getByRole('button', { name: '放弃修改', exact: true }).click();
  await expect(page.getByRole('dialog')).toBeHidden();
  await expect(edit).toBeFocused();
  const detail = page.getByRole('button', { name: '查看详情 current', exact: true });
  await detail.click();
  const drawer = page.getByRole('dialog', { name: 'Data Source 详情' });
  await expect(drawer).not.toContainText('public.weekly_sales');
  await drawer.getByText('测试当前发布版本连接').click();
  await expect(drawer).toContainText('演示连接测试通过');
  await drawer.getByRole('button', { name: '关闭', exact: true }).last().click();
  await expect(drawer).toBeHidden();
  await expect(detail).toBeFocused();
});

test('配置新版本必须校验授权表、视图和函数，修正后预审、测试连接、审批、授权并重新查看', async ({
  consolePage: page
}) => {
  const row = page
    .locator('tr[data-row-key]:visible')
    .filter({ has: page.getByRole('button', { name: '编辑配置 current', exact: true }) });
  await row.getByText('打开工作区').click();
  const main = page.locator('main');
  await main.getByText('配置新版本', { exact: true }).click();
  const editor = main.locator('.analytics-editor-shell');
  const tables = editor.locator('[aria-label="授权表"]');
  const views = editor.locator('[aria-label="授权视图"]');
  const functions = editor.locator('[aria-label="授权函数"]');
  const menu = main.getByRole('menu', { name: '配置分区' });
  const desktop = page.viewportSize()!;
  for (const width of [360, 320]) {
    await page.setViewportSize({ width, height: 820 });
    await expectSectionMenu(menu, ['数据库与隔离', '资源权限', '函数权限', '连接配置']);
  }
  const submit = editor.getByText('提交审核数据源', { exact: true });
  await main.getByRole('menuitem', { name: '资源权限' }).click();
  await tables.fill('public.sales.month');
  await main.getByRole('menuitem', { name: '连接配置' }).click();
  await submit.click();
  await expect(tables).toBeFocused();
  await expect(main).toContainText('授权表格式不正确');
  await expect(tables).toHaveValue('public.sales.month');
  await tables.fill('public.sales, public.sales\npublic.orders');
  await views.fill('月度销售');
  await submit.click();
  await expect(views).toBeFocused();
  await expect(main).toContainText('授权视图格式不正确');
  await views.fill('public.sales_view');
  await main.getByRole('menuitem', { name: '函数权限' }).click();
  await functions.fill('sum()');
  await submit.click();
  await expect(functions).toBeFocused();
  await expect(main).toContainText('授权函数格式不正确');
  await expect(menu.getByRole('menuitem', { name: '函数权限' })).toHaveClass(/ant-menu-item-selected/);
  await page.setViewportSize(desktop);
  await expect(functions).toHaveValue('sum()');
  await functions.fill('sum,count');
  await submit.click();
  await expect(editor).toBeHidden();
  await expect(main).toContainText('待审核版本');
  await expect(main).toContainText('public.orders');
  await main.getByText('测试待审核版本连接').click();
  await expect(main).toContainText('演示连接测试通过');
  await main.getByText('审批发布数据源', { exact: true }).click();
  await expect(main.getByText('测试待审核版本连接')).toBeHidden();
  await expect(main).toContainText('public.sales_view');
  await main.getByText('授权当前租户', { exact: true }).click();
  await expect(main.getByText('配置新版本', { exact: true })).toBeEnabled();
  await main.getByText('返回数据接入').click();
  await expect(row).not.toContainText('待审核新版本');
  await expect(row).toContainText('已发布版本');
  await row.getByRole('button', { name: '编辑配置 current', exact: true }).click();
  const modal = page.getByRole('dialog', { name: '编辑数据源配置' });
  await expect(modal.locator('[aria-label="授权表"]')).toHaveValue('public.sales\npublic.orders');
  await expect(modal.locator('[aria-label="授权视图"]')).toHaveValue('public.sales_view');
  await expect(modal.locator('[aria-label="授权函数"]')).toHaveValue('sum\ncount');
  await modal.getByText('取消', { exact: true }).click();
  await expect(modal).toBeHidden();
});

test('PostgreSQL 复用当前系统配置，切换 MySQL 后改用同归属凭据，停用再启用可复测连接', async ({
  consolePage: page
}) => {
  await page.getByRole('button', { name: '新增数据源' }).click();
  const dialog = page.getByRole('dialog');
  const field = (name: string) => dialog.getByRole('combobox', { name, exact: true });
  const source = 'warehouse_m';
  await dialog.getByLabel('Data Source 编码').fill(source);
  const tables = dialog.getByLabel('授权表', { exact: true });
  await tables.fill('sales.orders, analytics.INVALID');
  await choose(page, field('租户隔离'), 'DATABASE_POLICY · 数据库策略');
  const reuse = dialog.getByRole('radio', { name: '复用服务端配置' });
  await reuse.check();
  await expect(dialog).toContainText('当前系统数据库 / saasforge.data-exchange.sources.current');
  const selector = field('服务端配置引用');
  await selector.evaluate((node) => node.scrollIntoView({ block: 'center' }));
  await selector.press('ArrowDown');
  await expect(await selectMenu(page, selector)).toContainText('当前系统数据库');
  await selector.press('Enter');
  await choose(page, field('数据库类型'), 'MySQL');
  await expect(reuse).toBeDisabled();
  await expect(dialog.getByRole('radio', { name: '输入数据库连接' })).toBeChecked();
  await expect(field('租户隔离')).toBeDisabled();
  await expect(dialog).toContainText('SQL_GUARD · SQL 守卫');
  await expect(dialog.getByLabel('Port', { exact: true })).toHaveValue('3306');
  await dialog.getByLabel('Host', { exact: true }).fill('db.example.test');
  await dialog.getByLabel('Database', { exact: true }).fill('sales');
  await choose(page, field('数据库凭据'), '演示服务账号 · USERNAME_PASSWORD');
  const submit = dialog.getByText('创建并提交审核数据源');
  await submit.click();
  await expect(tables).toBeFocused();
  await expect(dialog).toHaveAccessibleName('新增数据源');
  await expect(dialog.getByLabel('Data Source 编码')).toBeEditable();
  await tables.fill('sales.orders');
  await submit.click();
  await expect(dialog).toBeHidden();
  await page.getByRole('button', { name: '审批发布首版 ' + source }).click();
  const detail = page.getByRole('button', { name: '查看详情 ' + source });
  const edit = page.getByRole('button', { name: '编辑配置 ' + source });
  const close = async () => {
    await dialog.getByRole('button', { name: '关闭', exact: true }).last().click();
    await expect(dialog).toBeHidden();
  };
  async function verify(active: boolean) {
    await detail.click();
    await expect(dialog).toContainText('db.example.test');
    await expect(dialog).toContainText('通用凭据');
    await expect(dialog).toContainText(active ? '已配置' : '未配置');
    await dialog.getByText('测试当前发布版本连接', { exact: true }).click();
    await expect(dialog).toContainText(active ? '演示连接测试通过' : '连接测试失败');
    await close();
    await expect(detail).toBeFocused();
  }
  await expect(edit).toBeEnabled();
  await verify(true);
  await edit.click();
  await expect(reuse).toBeDisabled();
  await expect(dialog.getByLabel('授权表', { exact: true })).toHaveValue('sales.orders');
  await expect(dialog.getByLabel('Port', { exact: true })).toHaveValue('3306');
  await expect(
    dialog.locator('.ant-select').filter({ has: page.getByRole('combobox', { name: 'SSL Mode' }) })
  ).toContainText('VERIFY_FULL');
  await expect(dialog.getByLabel('Host', { exact: true })).toHaveValue('db.example.test');
  await expect(dialog).toContainText('请选择通用凭据');
  await dialog.getByText('提交审核数据源', { exact: true }).click();
  await expect(field('数据库凭据')).toBeFocused();
  await dialog.getByText('取消', { exact: true }).click();
  await expect(edit).toBeFocused();
  for (const action of ['停用', '启用']) {
    await openMenu(page, '/platform/credentials');
    await page.getByRole('tab', { name: 'App 凭据', exact: true }).click();
    const row = page.locator('main tr[data-row-key]:visible').filter({ hasText: 'app-username-password' });
    if (action === '停用') {
      await row.getByText('替换材料').click();
      const rotate = page.getByRole('dialog', { name: '整体替换材料' });
      await rotate.getByLabel('用户名', { exact: true }).fill('warehouse');
      await rotate.getByLabel('密码', { exact: true }).fill('mock-only');
      await rotate.getByText('保存', { exact: true }).click();
      await expect(rotate).toContainText('当前材料版本仍被资源固定引用');
      await rotate.getByText('取消', { exact: true }).click();
      await page.getByText('放弃修改', { exact: true }).click();
      await expect(rotate).toBeHidden();
      await expect(row.getByRole('button', { name: '替换材料' })).toBeFocused();
    }
    await row.getByText(action, { exact: true }).click();
    await page.getByText(action + '凭据', { exact: true }).click();
    await expect(row).toContainText('已' + action);
    await openMenu(page, '/platform/bi/data-exchange');
    await page.getByRole('tab', { name: '数据源管理' }).click();
    await verify(action === '启用');
  }
});

test('窄屏创建逐项定位到未填写的字段，纠正端口并选择数据库凭据后可放弃修改', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 657, height: 989 });
  const add = page.getByRole('button', { name: '新增数据源' });
  await add.click();
  const drawer = page.getByRole('dialog', { name: '新增数据源' });
  const submit = drawer.getByText('创建并提交审核数据源', { exact: true });
  async function fix(label: string, error: string, value?: string) {
    await submit.click();
    const input = drawer.getByRole(label === '数据库凭据' ? 'combobox' : 'textbox', { name: label, exact: true });
    await expect(input).toBeFocused();
    await expect(input).toHaveAttribute('aria-invalid', 'true');
    await expect(drawer.getByText(error, { exact: true })).toBeInViewport();
    if (value !== undefined) {
      await input.fill(value);
      await expect(drawer.getByText(error, { exact: true })).toBeHidden();
    }
  }
  await fix('Data Source 编码', '请输入 Data Source 编码', 'custom_reporting');
  await fix('Host', '请输入 Host', 'db.example.test');
  const port = drawer.getByLabel('Port', { exact: true });
  await port.fill('1e2');
  await fix('Port', '请输入有效端口', '8443');
  await choose(page, drawer.getByRole('combobox', { name: '数据库类型' }), 'MySQL');
  await expect(port).toHaveValue('8443');
  await fix('Database', '请输入 Database', 'reporting');
  await fix('数据库凭据', '请选择数据库凭据');
  const identity = drawer.getByRole('combobox', { name: '数据库凭据' });
  await identity.press('ArrowDown');
  await expect(await selectMenu(page, identity)).toContainText('演示服务账号');
  await identity.press('Enter');
  await expect(drawer.getByText('请选择数据库凭据', { exact: true })).toBeHidden();
  await drawer.getByText('取消', { exact: true }).click();
  await page.getByText('继续编辑', { exact: true }).click();
  await expect(port).toHaveValue('8443');
  await drawer.getByText('取消', { exact: true }).click();
  await page.getByText('放弃修改', { exact: true }).click();
  await expect(add).toBeFocused();
  await add.click();
  await expect(port).toHaveValue('5432');
  await expect(drawer.getByLabel('Host', { exact: true })).toHaveValue('');
  await expect(drawer).not.toContainText('演示服务账号');
  await drawer.getByText('取消', { exact: true }).click();
  await expect(add).toBeFocused();
});

test('数据源完整工作区取消配置新版本和丢弃修改都回到可见入口', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 320, height: 820 });
  await page.getByRole('article', { name: 'current App 共享' }).getByRole('button', { name: '打开工作区' }).click();
  const edit = page.getByRole('button', { name: '配置新版本' });
  const cancel = page.getByRole('button', { name: '取消', exact: true });
  await edit.click();
  await cancel.click();
  await expect(edit).toBeFocused({ timeout: 2500 });

  await edit.press('Enter');
  await page.getByRole('menuitem', { name: '资源权限' }).click();
  const tables = page.getByRole('textbox', { name: '授权表', exact: true });
  await tables.fill('public.weekly_sales');
  await cancel.click();
  await page.getByRole('button', { name: '继续编辑' }).click();
  await expect(tables).toHaveValue('public.weekly_sales');
  await cancel.click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(edit).toBeFocused({ timeout: 2500 });
  await expect(edit).toBeInViewport();
  await edit.press('Enter');
  await page.getByRole('menuitem', { name: '资源权限' }).click();
  await expect(tables).toHaveValue('');
});

for (const kind of ['编辑 Query', '编辑数据源配置', 'Data Source 详情'] as const) {
  test(kind + ' 退场保留原标题和操作，重开不继承上次对象', async ({ consolePage: page }) => {
    const main = page.locator('main');
    const button = (name: string) => main.getByRole('button', { name, exact: true });
    const query = kind === '编辑 Query',
      detail = kind === 'Data Source 详情';
    if (query) await main.getByRole('tab', { name: '查询指标管理' }).click();
    const edit = button(query ? '编辑 sales_daily_query' : detail ? '查看详情 current' : '编辑配置 current');
    await edit.click();
    const drawer = page.getByRole('dialog', { name: kind, exact: true });
    await expect(drawer.getByRole('button', { name: '打开完整工作区' })).toBeEnabled();
    if (query) await expect(drawer.getByRole('spinbutton', { name: '最大行数' })).toBeVisible();
    if (detail) await expect(drawer).toContainText('测试当前发布版本连接');
    const stable = await watchDrawerExit(drawer);
    if (detail) await page.keyboard.press('Escape');
    else await drawer.getByRole('button', { name: '取消', exact: true }).click();
    await expect(page.locator('.ant-drawer-content:visible')).toHaveCount(0);
    await expect(edit).toBeFocused();
    await stable();
    const title = query ? '新增 Query' : '新增数据源';
    await button(title).click();
    const create = page.getByRole('dialog', { name: title, exact: true });
    await expect(create).toBeVisible();
    await expect(create.getByRole('button', { name: '打开完整工作区' })).toHaveCount(0);
    await expect(create.getByLabel(query ? 'Query 编码' : 'Data Source 编码', { exact: true })).toHaveValue('');
    await create.getByRole('button', { name: '取消', exact: true }).click();
    await expect(button(title)).toBeFocused();
  });
}
