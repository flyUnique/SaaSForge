import { expect, type Page } from '@playwright/test';
import { test } from './console';
import { holdRead, interrupt } from './mockTransport';
import { bindTarget, pushRelease, releases } from './releaseFixture';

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
