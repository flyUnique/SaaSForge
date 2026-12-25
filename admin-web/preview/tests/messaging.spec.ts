import { expect } from '@playwright/test';
import { choose, openMenu, test } from './console';

test('消息集群筛选与作用域隔离，新增修订、测试连接、激活后查看动作历史', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/messaging');
  const main = page.locator('main');
  const row = main.locator('tr[data-row-key]:visible').first();
  await main.getByLabel('名称 / 编码').fill('unknown');
  await main.getByText('查询', { exact: true }).click();
  await expect(row).toHaveCount(0);
  await main.getByText('重置', { exact: true }).click();
  const scope = main.getByRole('combobox', { name: '配置范围' });
  await choose(page, scope, '全局（ADMIN）');
  await expect(row).toContainText('全局事件集群');
  await choose(page, scope, '当前应用');
  await expect(row).toContainText('应用事件集群');
  await row.getByText('新增修订').click();
  const editor = page.getByRole('dialog', { name: /新增修订/ });
  await editor.getByLabel('显示名称').fill('修订后的事件集群');
  await editor.getByLabel('连接地址').fill('jobs.example.invalid:9092');
  await editor.getByText('保存草稿').click();
  await expect(editor).toBeHidden();
  await expect(row).toContainText('修订后的事件集群');
  await row.getByText('详情').click();
  const drawer = page.getByRole('dialog');
  await expect(drawer).toContainText('jobs.example.invalid:9092');
  await drawer.getByText('测试连接', { exact: true }).first().click();
  await expect(drawer).toContainText('连接成功');
  await drawer.getByText('激活', { exact: true }).click();
  await page.locator('.ant-popover:visible').getByText('激活', { exact: true }).click();
  await expect(drawer.getByText('当前激活', { exact: true })).toHaveCount(1);
  await drawer.getByText('动作历史', { exact: true }).click();
  await expect(drawer).toContainText('ACTIVATE');
  await drawer.getByText('返回列表').click();
  await expect(drawer).toBeHidden();
  const refresh = main.getByRole('button', { name: '刷新', exact: true });
  await refresh.click();
  await expect(refresh).toBeEnabled();
  await expect(row).toContainText('修订后的事件集群');
});

test('发送目标取消默认、重新设为默认，消费订阅排空、观察、停用和归档', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/messaging');
  const main = page.locator('main');
  const pop = page.locator('.ant-popover:visible');
  await main.getByText('发送目标', { exact: true }).click();
  await main.locator('tr[data-row-key]:visible').getByText('详情').click();
  const drawer = page.getByRole('dialog', { name: /应用任务投递/ });
  await drawer.getByText('取消默认', { exact: true }).click();
  await page.getByText('确认取消默认', { exact: true }).click();
  await drawer.getByText('设为默认', { exact: true }).click();
  await pop.getByText('确认', { exact: true }).click();
  await expect(drawer.getByText('取消默认', { exact: true })).toBeVisible();
  await drawer.getByText('返回列表').click();
  await main.getByText('消费订阅', { exact: true }).click();
  await main.locator('tr[data-row-key]:visible').getByText('详情').click();
  const details = page.getByRole('dialog', { name: /应用任务订阅/ });
  await details.getByText('请求排空').click();
  await pop.getByText('确认', { exact: true }).click();
  await expect(details).toContainText('排空中（继续消费）');
  await details.getByText('节点观察').click();
  await expect(details).toContainText('preview-worker');
  for (const action of ['停用', '归档']) {
    await details.getByRole('button', { name: action, exact: true }).click();
    await pop.getByText('确认', { exact: true }).click();
  }
  await expect(details.getByRole('button', { name: '归档', exact: true })).toBeHidden();
  await expect(details).toContainText('期望状态归档');
});

test('内部员工同步身份绑定与解绑，发起同步后按页回查逐项结果', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/user-sync');
  const main = page.locator('main');
  const keyword = main.getByLabel('搜索来源身份');
  await keyword.fill('30100');
  await main.getByText('查询', { exact: true }).click();
  const row = main.locator('tr[data-row-key]').filter({ hasText: '30100' });
  await row.getByText('绑定用户').click();
  const dialog = page.getByRole('dialog', { name: '绑定本地用户' });
  await dialog.getByLabel('搜索本地用户').fill('admin');
  await dialog.getByText('搜索用户').click();
  await dialog.getByText('常飞（admin）').click();
  await dialog.getByText('确认绑定').click();
  await expect(row).toContainText('常飞');
  await row.getByText('解绑', { exact: true }).click();
  await page
    .locator('.ant-popover:visible')
    .getByRole('button', { name: /确\s*定/ })
    .click();
  await expect(row).toContainText('尚未绑定');
  await main.getByText('开始同步').click();
  await expect(main).toContainText('28 / 28');
  await expect(row).toContainText('身份冲突');
  await main.locator('.ant-pagination-next').click();
  await expect(main).toContainText('30127');
  await main.getByText('刷新详情').click();
  await main.getByText('返回同步列表').click();
  await expect(main.getByText('查看详情', { exact: true })).toHaveCount(2);
});
