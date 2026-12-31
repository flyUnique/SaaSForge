import { expect } from '@playwright/test';
import { holdRead, interrupt } from './mockTransport';
import { expectReadyButton, choose, login, openMenu, platform, test } from './console';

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
  await expect(main.getByRole('region', { name: '来源身份与本地用户' })).toBeFocused();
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
  await openMenu(page, '/platform/async-jobs');
  await main.getByLabel('任务类型').fill('iam-directory-sync');
  await main.getByRole('button', { name: '查询' }).click();
  const job = main.locator('tr[data-row-key]');
  await expect(job).toHaveCount(1);
  await job.getByRole('button', { name: '查看' }).click();
  const task = page.getByRole('dialog', { name: '任务详情' });
  await expect(task).toContainText('iam-directory-sync /');
  await expect(task).toContainText('SCHEDULED');
  await expect(task).toContainText('"status": "COMPLETED_WITH_ISSUES"');
  await expect(task).toContainText('"processedCount": "28"');
});

test('窄屏绑定弹窗能用回车搜索和往返两页，取消与 Esc 回到原行', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/user-sync');
  await page.setViewportSize({ width: 390, height: 740 });
  const main = page.locator('main');
  const row = main.locator('tr[data-row-key]').filter({ hasText: '30100' });
  const trigger = row.getByRole('button', { name: '绑定用户' });
  const dialog = page.getByRole('dialog', { name: '绑定本地用户' });
  const search = dialog.getByRole('textbox', { name: '搜索本地用户' });
  const button = (name: string) => dialog.getByRole('button', { name, exact: true });
  const confirm = button('确认绑定');
  await trigger.press('Enter');
  await expect(search).toBeFocused();
  await search.press('Enter');
  await expect(dialog.getByRole('radio')).toHaveCount(20);
  await expect(confirm).toBeDisabled();
  await expect(dialog).toContainText('第 1 / 2 页');
  await expect(button('下一页')).toBeInViewport({ ratio: 1 });
  await expect(search).toBeInViewport({ ratio: 1 });
  await expect(confirm).toBeInViewport({ ratio: 1 });
  await dialog.getByRole('radio').last().check();
  await expect(confirm).toBeEnabled();
  await button('下一页').press('Enter');
  await expect(dialog.getByRole('radio')).toHaveCount(9);
  await expectReadyButton(button('上一页'));
  await expect(confirm).toBeDisabled();
  await expect(dialog.getByRole('radio').first()).toBeInViewport({ ratio: 1 });
  await page.keyboard.press('Enter');
  await expectReadyButton(button('下一页'));
  await expect(dialog.getByRole('radio')).toHaveCount(20);
  await expect(dialog.getByRole('radio', { checked: true })).toHaveCount(0);
  await button('取消').click();
  await expectReadyButton(trigger);
  await expect(row).toContainText('尚未绑定');
  await page.setViewportSize({ width: 1280, height: 800 });
  await trigger.click();
  await expect(search).toBeFocused();
  await search.fill('admin');
  await search.press('Enter');
  await expect(dialog.getByRole('radio')).toHaveCount(1);
  await page.keyboard.press('Escape');
  await expectReadyButton(trigger);
});

test('来源身份支持回车查询，候选翻页失败可从原页重试，慢请求不会覆盖新关键词', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/user-sync');
  const identities = page.getByRole('region', { name: '来源身份与本地用户' });
  const query = identities.getByLabel('搜索来源身份');
  await query.fill('30100');
  await query.press('Enter');
  const rows = identities.locator('tr[data-row-key]');
  await expect(rows).toHaveCount(1);
  await rows.getByRole('button', { name: '绑定用户' }).click();
  const dialog = page.getByRole('dialog', { name: '绑定本地用户' });
  const search = dialog.getByLabel('搜索本地用户');
  const next = dialog.getByRole('button', { name: '下一页' });
  const candidates = dialog.getByRole('radio');
  await search.press('Enter');
  await expect(candidates).toHaveCount(20);
  const matches = /\/user-candidates$/;
  await interrupt(page, matches, 'send', 'GET');
  await next.click();
  await expect(dialog).toContainText('用户搜索失败，请重试');
  await expect(candidates).toHaveCount(0);
  await expect(dialog.getByRole('button', { name: '确认绑定' })).toBeDisabled();
  const retry = dialog.getByRole('button', { name: '重试' });
  await expectReadyButton(retry);
  await retry.press('Enter');
  await expect(candidates).toHaveCount(9);
  await expect(dialog).toContainText('第 2 / 2 页');
  await expect(search).toBeFocused();
  const resume = await holdRead(page, matches);
  await dialog.getByRole('button', { name: '上一页' }).click();
  await expect(next).toBeDisabled();
  await search.fill('admin');
  await search.press('Enter');
  await expect(candidates).toHaveCount(1);
  await resume();
  await expect(candidates).toHaveAccessibleName('常飞（admin）');
  await expect(search).toBeFocused();
  await dialog.getByRole('button', { name: '取消' }).click();
  await expectReadyButton(rows.getByRole('button', { name: '绑定用户' }));
});

test('身份绑定换关键词清空已选用户与上次分页，取消后重开仍未绑定', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/user-sync');
  const main = page.locator('main');
  const row = main.locator('tr[data-row-key]').filter({ hasText: '30100' });
  await row.getByText('绑定用户').click();
  const dialog = page.getByRole('dialog', { name: '绑定本地用户' });
  const search = dialog.getByLabel('搜索本地用户');
  const find = dialog.getByRole('button', { name: '搜索用户' });
  const next = dialog.getByRole('button', { name: '下一页' });
  const prev = dialog.getByRole('button', { name: '上一页' });
  const confirm = dialog.getByRole('button', { name: '确认绑定' });
  await find.click();
  await expect(dialog.getByRole('radio')).toHaveCount(20);
  await next.click();
  await expect(dialog.getByRole('radio')).toHaveCount(9);
  await expect(dialog.getByRole('radio').last()).toHaveAccessibleName('员工 29（employee28）');
  await dialog.getByText('员工 28（employee27）').click();
  await expect(confirm).toBeEnabled();
  await search.fill('admin');
  await expect(confirm).toBeDisabled();
  await expect(prev).toBeDisabled();
  await expect(next).toBeDisabled();
  await expect(dialog.getByRole('radio')).toHaveCount(0);
  await find.click();
  await dialog.getByText('常飞（admin）').click();
  await expect(confirm).toBeEnabled();
  await dialog.getByText('取消', { exact: true }).click();
  await expect(dialog).toBeHidden();
  await expect(row).toContainText('尚未绑定');
  await row.getByText('绑定用户').click();
  await expect(search).toHaveValue('');
  await expect(confirm).toBeDisabled();
  await search.fill('1001');
  await find.click();
  await expect(dialog).toContainText('未找到匹配的本地用户');
  await expect(dialog.getByRole('radio')).toHaveCount(0);
  await expect(dialog.getByText('常飞（admin）')).toHaveCount(0);
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
});

for (const phase of ['send', 'response'] as const) {
  test('来源身份绑定和解绑中断后以当前关联为准，保留原筛选并且不自动重发 · ' + phase, async ({ consolePage: page }) => {
    await openMenu(page, '/platform/user-sync');
    const main = page.locator('main');
    const identities = main.getByRole('region', { name: '来源身份与本地用户' });
    const query = main.getByLabel('搜索来源身份');
    await query.fill('30100');
    await query.press('Enter');
    const row = identities.locator('tr[data-row-key]');
    await expect(row).toHaveCount(1);
    const attach = row.getByRole('button', { name: '绑定用户' });
    const detach = row.getByRole('button', { name: '解绑' });
    await attach.click();
    const dialog = page.getByRole('dialog', { name: '绑定本地用户' });
    const search = dialog.getByLabel('搜索本地用户');
    await search.fill('employee3');
    await search.press('Enter');
    const selected = dialog.getByRole('radio', { name: '李言（employee3）' });
    await selected.check();
    const confirm = dialog.getByRole('button', { name: '确认绑定' });
    await interrupt(page, /\/identity-sync\/bindings$/, phase);
    await confirm.click();
    if (phase === 'send') {
      await expect(dialog).toContainText('尚未绑定');
      await expect(selected).toBeChecked();
      await expect(confirm).toBeEnabled();
      await expect(row).toContainText('尚未绑定');
      await confirm.click();
    }
    await expect(dialog).toBeHidden();
    await expect(row).toContainText('李言');
    await expect(identities).toBeFocused();
    const unlink = async () => {
      await detach.click();
      await page
        .locator('.ant-popover:visible')
        .getByRole('button', { name: /确\s*定/ })
        .click();
    };
    await interrupt(page, /\/identity-sync\/bindings\/\d+$/, phase, 'DELETE');
    await unlink();
    if (phase === 'send') {
      await expect(main).toContainText('当前仍有关联');
      await expect(row).toContainText('李言');
      await unlink();
    }
    await expect(row).toContainText('尚未绑定');
    await expect(attach).toBeEnabled();
    await expect(query).toHaveValue('30100');
    await expect(main).not.toContainText('解绑失败');
    await expect(main).not.toContainText('当前仍有关联');
  });
}

test('绑定回执与首次回查都中断时返回来源列表，重试只读取不重复绑定', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/user-sync');
  const identities = page.getByRole('region', { name: '来源身份与本地用户' });
  const row = identities.locator('tr[data-row-key]').filter({ hasText: '30100' });
  await row.getByRole('button', { name: '绑定用户' }).click();
  const dialog = page.getByRole('dialog', { name: '绑定本地用户' });
  const search = dialog.getByLabel('搜索本地用户');
  await search.fill('employee3');
  await search.press('Enter');
  await dialog.getByRole('radio', { name: '李言（employee3）' }).check();
  await interrupt(page, /\/identity-sync\/identities$/, 'send', 'GET');
  await interrupt(page, /\/identity-sync\/bindings$/, 'response');
  await dialog.getByRole('button', { name: '确认绑定' }).click();
  await expect(dialog).toBeHidden();
  await expect(page.locator('main')).toContainText('未能确认所选用户的关联');
  await expect(identities).toContainText('来源身份加载失败');
  await expect(identities).toBeFocused();
  await identities.getByRole('button', { name: '重试' }).click();
  await expect(row).toContainText('李言');
  await expect(row.getByRole('button', { name: '解绑' })).toBeEnabled();
  await expect(page.locator('main')).not.toContainText('未能确认所选用户的关联');
});

test('手动重绑为仅登录关联，目录来源独立，来源筛选仅匹配 UUID', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/user-sync');
  const main = page.locator('main');
  const rows = main.getByRole('region', { name: '来源身份与本地用户' }).locator('tr[data-row-key]');
  const keyword = main.getByLabel('搜索来源身份');
  const search = main.getByText('查询', { exact: true });
  await keyword.fill('30101');
  await search.click();
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('目录管理用户');
  await rows.getByText('解绑', { exact: true }).click();
  const pop = page.locator('.ant-popover:visible');
  await pop.getByRole('button', { name: /取\s*消/ }).click();
  await expect(rows).toContainText('周宁');
  await rows.getByText('解绑', { exact: true }).click();
  await pop.getByRole('button', { name: /确\s*定/ }).click();
  await expect(rows).toContainText('尚未绑定');
  await rows.getByText('绑定用户').click();
  const dialog = page.getByRole('dialog', { name: '绑定本地用户' });
  await dialog.getByLabel('搜索本地用户').fill('admin');
  await dialog.getByText('搜索用户').click();
  await dialog.getByText('常飞（admin）').click();
  await dialog.getByText('确认绑定').click();
  await expect(dialog).toBeHidden();
  await expect(rows).toContainText('常飞');
  await expect(rows).toContainText('仅登录身份关联');
  const source = main.getByRole('combobox', { name: '内部员工来源' });
  await choose(page, source, '协作通讯录');
  await expect(rows).toContainText('周宁');
  await choose(page, source, '内部通讯录');
  await expect(rows).toContainText('常飞');
  await keyword.fill('admin');
  await search.click();
  await expect(rows).toHaveCount(0);
  await expect(main).toContainText('未找到匹配的来源身份');
  await keyword.fill('30100');
  await search.click();
  await rows.getByText('绑定用户').click();
  await dialog.getByLabel('搜索本地用户').fill('admin');
  await dialog.getByText('搜索用户').click();
  await dialog.getByText('常飞（admin）').click();
  await dialog.getByText('确认绑定').click();
  await expect(dialog).toBeHidden();
  await expect(rows).toContainText('常飞');
});

test('同步回执中断后手动重试只产生一次任务，确认后可发起新的同步', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/user-sync');
  const main = page.locator('main');
  const start = main.getByRole('button', { name: '开始同步' });
  const records = main.getByRole('region', { name: '同步记录' }).locator('tr[data-row-key]');
  await expect(records).toHaveCount(1);
  await interrupt(page, /\/identity-sync\/runs$/, 'response');
  await start.click();
  await expect(main.getByRole('alert')).toContainText('同步');
  await main.getByRole('button', { name: '重试同步' }).click();
  await expect(main).toContainText('28 / 28');
  await main.getByRole('button', { name: '返回同步列表' }).click();
  await expect(records).toHaveCount(2);
  await expectReadyButton(start);
  await openMenu(page, '/platform/async-jobs');
  await main.getByLabel('任务类型').fill('iam-directory-sync');
  await main.getByRole('button', { name: '查询' }).click();
  await expect(main.locator('tr[data-row-key]')).toHaveCount(1);
  await openMenu(page, '/platform/user-sync');
  await start.click();
  await main.getByRole('button', { name: '返回同步列表' }).click();
  await expect(records).toHaveCount(3);
});

test('未确认同步按来源重试，切换通讯录不会串用或丢失原请求', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/user-sync');
  const main = page.locator('main');
  const source = main.getByRole('combobox', { name: '内部员工来源' });
  const button = (name: string) => main.getByRole('button', { name, exact: true });
  const runs = main.getByRole('region', { name: '同步记录' }).locator('tr[data-row-key]');
  await expect(runs).toHaveCount(1);
  await interrupt(page, /\/identity-sync\/runs$/, 'response');
  await button('开始同步').click();
  await expect(main).toContainText('未收到本次同步的确认');
  await expectReadyButton(button('重试同步'));
  await choose(page, source, '协作通讯录');
  await expect(main).not.toContainText('未收到本次同步的确认');
  await interrupt(page, /\/identity-sync\/runs$/, 'send');
  await button('开始同步').click();
  await button('重试同步').click();
  await expect(main).toContainText('partners');
  await button('返回同步列表').click();
  await expect(runs).toHaveCount(3);
  await choose(page, source, '内部通讯录');
  await expect(main).toContainText('未收到本次同步的确认');
  await button('重试同步').click();
  await expect(main).toContainText('staff');
  await button('返回同步列表').click();
  await expectReadyButton(button('开始同步'));
  await expect(runs).toHaveCount(3);
  await expect(main).not.toContainText('未收到本次同步的确认');
});

test('同步详情窄屏单列展示，返回原页的同一执行记录并保留来源筛选', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await platform(page);
  await openMenu(page, '/platform/user-sync');
  const main = page.locator('main');
  await page.setViewportSize({ width: 390, height: 780 });
  const runs = main.getByRole('region', { name: '同步记录' });
  await runs.locator('.ant-pagination-next').click();
  await expect(runs.locator('tr[data-row-key]')).toHaveCount(2);
  await main.getByLabel('搜索来源身份').fill('30100');
  await main.getByLabel('搜索来源身份').press('Enter');
  const open = runs.getByRole('button', { name: '查看详情' }).last();
  await open.press('Enter');
  const back = main.getByRole('button', { name: '返回同步列表' });
  await expectReadyButton(back);
  const processed = main.getByText('28 / 28', { exact: true });
  await expect(processed).toBeVisible();
  await expect.poll(() => processed.evaluate((cell) => cell.closest('tr')?.cells.length)).toBe(1);
  const outcomes = main.getByRole('region', { name: '逐项处理结果' });
  await outcomes.locator('.ant-pagination-next').click();
  await expect(outcomes).toContainText('30127');
  await back.click();
  await expectReadyButton(open);
  await expect(main.getByLabel('搜索来源身份')).toHaveValue('30100');
  await expect(runs.locator('tr[data-row-key]')).toHaveCount(2);
});

test('研发租户同步记录、身份列表与逐项结果独立翻页，离职身份不能绑定', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await platform(page);
  await openMenu(page, '/platform/user-sync');
  const main = page.locator('main');
  const runs = main.getByRole('region', { name: '同步记录' });
  const identities = main.getByRole('region', { name: '来源身份与本地用户' });
  const runRows = runs.locator('tr[data-row-key]');
  const identityRows = identities.locator('tr[data-row-key]');
  await expect(runRows).toHaveCount(20);
  await expect(runRows.first()).toContainText(/\d{4}-\d{2}-\d{2} \d{2}:\d{2}/);
  await runs.locator('.ant-pagination-next').click();
  await expect(runRows).toHaveCount(2);
  await identities.locator('.ant-pagination-next').click();
  await expect(identityRows).toHaveCount(8);
  const retired = identityRows.filter({ hasText: '30127' });
  await expect(retired).toContainText('已离职');
  await expect(retired.getByRole('button', { name: '绑定用户' })).toHaveCount(0);
  await runRows.first().getByText('查看详情').click();
  const outcomes = main.getByRole('region', { name: '逐项处理结果' });
  await outcomes.locator('.ant-pagination-next').click();
  await expect(outcomes).toContainText('30127');
  await main.getByText('刷新详情').click();
  await expect(outcomes).toContainText('IAM_ACCOUNT_CONFLICT');
  await main.getByText('返回同步列表').click();
  await expect(runRows).toHaveCount(2);
  await expect(identityRows).toHaveCount(8);
  await choose(page, main.getByRole('combobox', { name: '内部员工来源' }), '协作通讯录');
  await expect(identityRows).toHaveCount(20);
  await expect(runRows).toHaveCount(2);
  await main.getByText('开始同步').click();
  await expect(main).toContainText('partners');
  await expect(outcomes.locator('tr[data-row-key]')).toHaveCount(20);
  await main.getByText('返回同步列表').click();
  await expect(runRows).toHaveCount(3);
  await expect(identityRows).toHaveCount(20);
});

test('员工同步切换三处每页条数不混用旧行，关闭详情回到原记录', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await platform(page);
  await openMenu(page, '/platform/user-sync');
  await page.setViewportSize({ width: 320, height: 568 });
  const main = page.locator('main');
  const runs = main.getByRole('region', { name: '同步记录' });
  const identities = main.getByRole('region', { name: '来源身份与本地用户' });
  const outcomes = main.getByRole('region', { name: '逐项处理结果' });
  const rows = (region: typeof runs) => region.locator('tr[data-row-key]');
  const resize = async (region: typeof runs, endpoint: RegExp, total: number) => {
    const size = region.getByRole('combobox', { name: '每页条数' });
    await expect(rows(region)).toHaveCount(20);
    const resume = await holdRead(page, endpoint);
    try {
      await size.press('ArrowDown');
      await page.keyboard.press('ArrowDown');
      await page.keyboard.press('Enter');
      await expect(region).toHaveAttribute('aria-busy', 'true');
      await expect(rows(region)).toHaveCount(0);
    } finally {
      await resume();
    }
    await expect(rows(region)).toHaveCount(total);
    await expect(size).toBeFocused();
    await expect(region.locator('.ant-pagination-options')).toBeInViewport({ ratio: 1 });
  };
  await resize(identities, /\/identity-sync\/identities$/, 28);
  await resize(runs, /\/identity-sync\/runs$/, 22);
  await expect(rows(identities)).toHaveCount(28);
  const open = rows(runs).nth(20).getByRole('button', { name: '查看详情' });
  await open.click();
  await resize(outcomes, /\/identity-sync\/runs\/\d+\/items$/, 28);
  await main.getByText('返回同步列表').click();
  await expect(rows(runs)).toHaveCount(22);
  await expect(rows(identities)).toHaveCount(28);
  await expect(open).toBeFocused();
  await expect(open).toBeInViewport();
});

test('员工同步从第二页返回和切换表格卡片时，焦点跟随原记录', async ({ entryPage: page }) => {
  await login(page, '研发租户');
  await platform(page);
  await openMenu(page, '/platform/user-sync');
  const runs = page.getByRole('region', { name: '同步记录' });
  const rows = runs.locator('tr[data-row-key]');
  await expect(rows).toHaveCount(20);
  await runs.locator('.ant-pagination-next').click();
  await expect(rows).toHaveCount(2);
  const row = rows.last();
  const key = await row.getAttribute('data-row-key');
  if (!key) throw new Error('同步记录缺少行标识');
  const view = row.getByRole('button', { name: '查看详情' });
  await view.click();
  await page.setViewportSize({ width: 820, height: 1024 });
  await page.getByRole('button', { name: '返回同步列表' }).click();
  // The sidebar leaves less room than the viewport suggests on a tablet.
  for (const width of [820, 1440, 390]) {
    await page.setViewportSize({ width, height: 1024 });
    await expect(runs.getByRole('article')).toHaveCount(width === 1440 ? 0 : 2);
    await expect(runs.locator('.ant-pagination-item-active')).toHaveText('2');
    await expect(row).toHaveAttribute('data-row-key', key);
    await expect(view).toBeFocused();
    await expect(view).toBeInViewport();
  }
});

test('等待来源身份第二页时可以查询新关键词，旧响应不会恢复原页或抢走焦点', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/user-sync');
  const identities = page.getByRole('region', { name: '来源身份与本地用户' });
  const search = identities.getByLabel('搜索来源身份');
  const rows = identities.locator('tr[data-row-key]');
  await expect(rows).toHaveCount(20);
  const resume = await holdRead(page, /\/identity-sync\/identities$/);
  try {
    await identities.locator('.ant-pagination-item-2').press('Enter');
    await expect(identities).toHaveAttribute('aria-busy', 'true');
    await expect(rows).toHaveCount(0);
    await search.fill('30100');
    await search.press('Enter');
    await expect(rows).toHaveCount(1);
  } finally {
    await resume();
  }
  await expect(search).toBeFocused();
  await expect(rows).toHaveCount(1);
  await expect(rows.first()).toContainText('30100');
});
