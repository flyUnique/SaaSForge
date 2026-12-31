import { expect, type Page } from '@playwright/test';
import { choose, openMenu, switchTenant, test } from './console';
import { holdRead, interrupt } from './mockTransport';
import { bindTarget, chooseReleaseType, pushRelease, releases } from './releaseFixture';

async function initialization(page: Page) {
  const code = 'demo_base';
  const { main, history } = await pushRelease(page, 'IAM 初始化模板', '管理后台初始权限', code, 1, '当前应用');
  const action = (name: string) => main.getByRole('button', { name, exact: true });
  const view = history.getByRole('row').filter({ hasText: code }).getByText('查看');
  await history.getByText('刷新').click();
  await view.click();
  await bindTarget(page, /^iam\.permission\.0\./, 'bi:dashboard:view');
  await action('重新预检').click();
  await expect(action('开始安装')).toBeEnabled();
  return { main, action, view };
}

test('预检通过后编辑绑定暂停安装与复检，筛空候选再取消沿用已保存的权限', async ({ consolePage: page }) => {
  const { main, action } = await initialization(page);
  const edit = action('修改环境绑定');
  await edit.click();
  const search = main.getByRole('searchbox', { name: '搜索目标候选' });
  await expect(search).toBeFocused();
  await expect(main.getByRole('radio', { name: 'bi:dashboard:view' })).toBeChecked();
  await search.fill('unrelated-permission');
  await search.press('Enter');
  await expect(main).toContainText('当前候选中没有已选资源');
  await expect(action('保存绑定修订')).toBeDisabled();
  await expect(action('重新预检')).toBeDisabled();
  await expect(action('开始安装')).toBeDisabled();
  await expect(main).not.toContainText('检查通过，可以安装');
  await expect(main).toContainText('请先保存或取消本次绑定修改。');
  await action('取消').click();
  await expect(edit).toBeFocused();
  await expect(main).toContainText('检查通过，可以安装');
  await expect(main).toContainText('bi:dashboard:view');
  await expect(action('开始安装')).toBeEnabled();
  await expect(action('重新预检')).toBeEnabled();
});

test('从列表重开安装需要复检，读取环境绑定失败可原地重试，较晚返回的绑定仍能回填', async ({ consolePage: page }) => {
  const { main, action, view } = await initialization(page);
  const bindings = /\/metadata-releases\/installations\/2\/bindings$/;
  await action('返回发布列表').click();
  await interrupt(page, bindings, 'send', 'GET');
  await view.click();
  await expect(main).toContainText('请重新检查依赖后再安装。');
  await expect(main).not.toContainText('检查通过，可以安装');
  await expect(action('开始安装')).toBeDisabled();
  const edit = action('修改环境绑定');
  await expect(edit).toBeDisabled();
  const done = await holdRead(page, bindings);
  await action('重新读取绑定').click();
  await action('重新预检').click();
  await expect(action('开始安装')).toBeEnabled();
  await expect(edit).toBeDisabled();
  await done();
  await expect(main).toContainText('bi:dashboard:view');
  await edit.click();
  await expect(main.getByRole('radio', { name: 'bi:dashboard:view' })).toBeChecked();
  await action('取消').click();
  await expect(edit).toBeFocused();
  await action('开始安装').click();
  await expect(main.getByRole('tab', { name: '正式应用' })).toBeVisible();
});

test('高级设置编辑时暂停数据源检查，取消后恢复安装', async ({ consolePage: page }) => {
  const { history, main } = await releases(page);
  await history.getByText('查看', { exact: true }).click();
  const action = (name: string) => main.getByRole('button', { name, exact: true });
  await action('保存并检查').click();
  await expect(action('开始安装')).toBeFocused();
  await main.getByText('高级设置', { exact: true }).click();
  await action('修改环境绑定').click();
  await expect(action('保存并检查')).toBeDisabled();
  await expect(action('开始安装')).toBeDisabled();
  await expect(main).not.toContainText('检查通过，可以安装');
  await expect(main).toContainText('请先保存或取消本次绑定修改。');
  await action('取消').click();
  await expect(action('修改环境绑定')).toBeFocused();
  await expect(action('保存并检查')).toBeEnabled();
  await expect(action('开始安装')).toBeEnabled();
});

test('从安装详情返回恢复发起行，等待期间移动焦点后不抢回', async ({ consolePage: page }) => {
  const { main, history } = await releases(page);
  const view = history.getByRole('button', { name: '查看', exact: true });
  const back = main.getByRole('button', { name: '返回发布列表' });
  await view.click();
  await back.click();
  await expect(view).toBeFocused();
  await expect(view).toBeInViewport();
  await view.press('Enter');
  await expect(back).toBeVisible();
  const done = await holdRead(page, /\/metadata-releases\/installations$/);
  await back.click();
  const create = main.getByRole('button', { name: '创建跨环境发布' });
  await create.focus();
  await done();
  await expect(view).toBeVisible();
  await expect(create).toBeFocused();
});

test('研发租户的发布包游标和安装记录页码各自可翻页，返回和浏览器后退保留选中行', async ({ consolePage: page }) => {
  await switchTenant(page, '研发租户');
  const { main, dialog, history } = await releases(page);
  const source = main.locator('.ant-card').filter({ hasText: '源环境发布包' }).last();
  const previous = source.getByRole('button', { name: '上一页' });
  const next = source.getByRole('button', { name: '下一页' });
  await expect(previous).toBeDisabled();
  await expect(next).toBeEnabled();
  await next.click();
  await expect(source).toContainText('第 2 页');
  await expect(next).toBeDisabled();
  await expect(source).toContainText('task-restore');
  await expect(source.getByRole('region', { name: '发布包第 2 页' })).toBeFocused();
  await expect(previous).toBeInViewport();
  const push = source.getByRole('button', { name: '查看并推送' });
  await push.click();
  await expect(dialog).toContainText('task-restore');
  await page.keyboard.press('Escape');
  await expect(push).toBeFocused();
  await previous.click();
  await expect(source).toContainText('第 1 页');
  await expect(source).toContainText('ops-daily');
  await expect(source.getByRole('region', { name: '发布包第 1 页' })).toBeFocused();
  await expect(source.getByRole('row').filter({ hasText: 'ops-daily' })).toBeInViewport();
  await next.click();
  await expect(source).toContainText('第 2 页');
  const item = (name: string) =>
    history.getByRole('row').filter({ hasText: name }).getByRole('button', { name: '查看', exact: true });
  const back = main.getByRole('button', { name: '返回发布列表' });
  await history.getByTitle('2', { exact: true }).click();
  const second = item('task-release');
  await second.click();
  await expect(page).toHaveURL(/installations\/11$/);
  await expect(main).toContainText('task-release');
  await back.click();
  await expect(second).toBeFocused();
  await expect(second).toBeInViewport();
  await expect(source).toContainText('第 2 页');
  await expect(source).toContainText('task-restore');
  await history.getByTitle('3', { exact: true }).click();
  const third = item('task-restore');
  await expect(third).toBeVisible();
  await page.setViewportSize({ width: 360, height: 800 });
  await third.click();
  await expect(page).toHaveURL(/installations\/1$/);
  await expect(main).toContainText('task-restore');
  await page.goBack();
  await expect(third).toBeFocused();
  await expect(third).toBeInViewport();
  await expect(history).not.toContainText('ops-daily');
  await expect(source).toContainText('第 2 页');
  await expect(source).toContainText('task-restore');
  await expect(previous).toBeEnabled();
  await third.press('Enter');
  await back.click();
  await expect(third).toBeFocused();
  await expect(third).toBeInViewport();
  await expect
    .poll(() => page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
    .toBeLessThanOrEqual(1);
});

test('窄屏发布包键盘翻页、网络错误重试和等待期间主动移焦', async ({ consolePage: page }) => {
  await switchTenant(page, '研发租户');
  await page.setViewportSize({ width: 360, height: 800 });
  await openMenu(page, '/platform/metadata-releases', 'drawerSearch');
  const main = page.locator('main');
  const action = (name: string) => main.getByRole('button', { name, exact: true });
  const next = action('下一页'),
    previous = action('上一页');
  const packages = /\/metadata-releases\/bundles$/;
  await expect(next).toBeEnabled();
  await next.press('Enter');
  await expect(main).toContainText('第 2 页');
  await expect(previous).toBeFocused();
  await expect(previous).toBeInViewport();
  await previous.press('Enter');
  await expect(next).toBeFocused();
  await expect(next).toBeInViewport();
  await interrupt(page, packages, 'send', 'GET');
  await next.press('Enter');
  const retry = action('重试加载发布包');
  await expect(retry).toBeFocused();
  await expect(retry).toBeInViewport();
  await retry.press('Enter');
  await expect(main.getByRole('region', { name: '发布包第 2 页' })).toBeFocused();
  await expect(previous).toBeInViewport();
  const done = await holdRead(page, packages);
  await previous.press('Enter');
  const create = action('创建跨环境发布');
  await create.focus();
  await done();
  await expect(next).toBeEnabled();
  await expect(create).toBeFocused();
  await expect(create).toBeInViewport();
});

async function lastPackage(page: Page) {
  await switchTenant(page, '研发租户');
  const { main, dialog } = await releases(page);
  await main.getByRole('button', { name: '下一页', exact: true }).click();
  const last = main.getByRole('region', { name: '发布包第 2 页' });
  await expect(last).toContainText('task-restore');
  return { main, dialog, last };
}
test('取消创建向导不重置发布包页码，生成新包后回到新记录', async ({ consolePage: page }) => {
  const { main, dialog, last } = await lastPackage(page);
  const create = main.getByRole('button', { name: '创建跨环境发布' });
  await create.click();
  await expect(dialog).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(create).toBeFocused();
  await expect(last).toBeVisible();
  await create.click();
  await choose(page, dialog.getByRole('combobox', { name: '资源', exact: true }), '风险周报 (risk-weekly)');
  await choose(page, dialog.getByRole('combobox', { name: '已发布版本' }), '修订 1 · 2');
  await dialog.getByText('生成发布包并检查依赖').click();
  await expect(dialog).toContainText('发布包 ID');
  await chooseReleaseType(page, dialog, 'IAM 初始化模板');
  await dialog.getByRole('button', { name: '关闭', exact: true }).last().click();
  await expect(create).toBeFocused();
  await expect(main.getByRole('region', { name: '发布包第 1 页' })).toContainText('risk-weekly');
});

test('再次推送末页旧包保留页码，关闭后回到原行', async ({ consolePage: page }) => {
  const { dialog, last } = await lastPackage(page);
  const opener = last.getByRole('button', { name: '查看并推送' });
  await opener.click();
  await choose(page, dialog.getByRole('combobox', { name: '已登记目标' }), 'test · demo');
  await dialog.getByText('推送已保存发布包').click();
  await expect(dialog).toContainText('安装 ID：22');
  await dialog.getByRole('button', { name: '关闭', exact: true }).last().click();
  await expect(dialog).toBeHidden();
  await expect(last).toContainText('task-restore');
  await expect(opener).toBeFocused();
  await expect(opener).toBeInViewport();
});

test('向导内登记目标后自动选中，关闭向导列表也能立即维护新目标', async ({ consolePage: page }) => {
  const { main, dialog } = await releases(page);
  await main.getByRole('button', { name: '创建跨环境发布' }).click();
  await choose(page, dialog.getByRole('combobox', { name: '资源', exact: true }), '风险周报 (risk-weekly)');
  await choose(page, dialog.getByRole('combobox', { name: '已发布版本' }), '修订 1 · 2');
  await dialog.getByText('生成发布包并检查依赖').click();
  await dialog.getByRole('button', { name: '登记目标环境' }).click();
  const registration = page.getByRole('dialog', { name: '登记目标环境' });
  await registration.getByLabel('目标代码').fill('verification');
  await registration.getByLabel('目标环境 ID').fill('qa');
  await registration.getByLabel('目标服务地址').fill('https://qa.example.invalid');
  await choose(page, registration.getByRole('combobox', { name: '目标 App API Key' }), '验收环境 API Key · API_KEY');
  await registration.getByText('验证并登记').click();
  await expect(registration).toBeHidden();
  await expect(dialog).toContainText('verification · demo');
  await dialog.getByRole('button', { name: '关闭', exact: true }).last().click();
  await expect(dialog).toBeHidden();
  const row = main.getByRole('row').filter({ hasText: 'verification' });
  await expect(row).toContainText('验收环境 API Key · v1');
  await row.getByRole('button', { name: '替换 API Key' }).click();
  await expect(dialog.getByRole('combobox', { name: '新 App API Key' })).toBeVisible();
  await dialog.getByRole('button', { name: '取消', exact: true }).click();
  await expect(row.getByRole('button', { name: '替换 API Key' })).toBeFocused();
});

for (const name of ['查看并推送', '替换 API Key']) {
  test(`发布列表换为卡片后取消「${name}」回到原操作`, async ({ consolePage: page }) => {
    const { main, dialog } = await releases(page);
    const open = main.getByRole('button', { name, exact: true }).first();
    await open.click();
    await expect(dialog).toBeVisible();
    await page.setViewportSize({ width: 390, height: 844 });
    await expect(main.locator('.record-card').first()).toBeVisible();
    await page.keyboard.press('Escape');
    await expect(dialog).toBeHidden();
    await expect(open).toBeFocused();
    await expect(open).toBeInViewport();
  });
}
