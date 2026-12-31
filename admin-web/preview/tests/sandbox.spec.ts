import { expect } from '@playwright/test';
import { holdRead, interrupt } from './mockTransport';
import { choose, login, openMenu, test, expectReadyButton } from './console';

test('沙箱配置绑定模板回显，校验与测试执行路由，复制新模板版本并禁用', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/sandbox-configs');
  const main = page.locator('main');
  await main.getByRole('tab', { name: '执行路由' }).click();
  const edit = main.getByRole('row').filter({ hasText: 'local' }).getByRole('button', { name: /编辑/ });
  await edit.click();
  const route = page.getByRole('dialog', { name: '编辑执行路由' });
  await expect(route).toContainText('应用共享 / base / v1');
  await route.getByText('校验配置').click();
  await expect(route).toContainText('配置校验通过');
  await route.getByText('测试连接').click();
  await expect(route).toContainText('OpenSandbox lifecycle API is reachable');
  await route.getByRole('button', { name: '关闭编辑' }).click();
  await expect(route).toBeHidden();
  await expect(edit).toBeFocused();
  await main.getByRole('tab', { name: '模板配置' }).click();
  const row = main.getByRole('row').filter({ hasText: 'base' }).first();
  await row.getByText('新版本', { exact: true }).click();
  const form = page.getByRole('dialog', { name: /新建版本/ });
  await expect(form.locator('#version')).toHaveValue('2');
  await form.getByRole('button', { name: '发布', exact: true }).click();
  await page.getByRole('button', { name: '确认发布' }).click();
  await expect(form).toBeHidden();
  await expect(main.locator('tr[data-row-key]:visible')).toHaveCount(2);
  await row.getByText('版本历史').click();
  const history = page.getByRole('dialog', { name: /沙箱模板版本/ });
  await history.getByRole('button', { name: '查看版本 2' }).click();
  await history.getByText('禁用版本', { exact: true }).click();
  const confirm = page.getByRole('dialog', { name: /确认禁用/ });
  await confirm.locator('#metadata-publication-reason').fill('检查引用');
  await confirm.getByRole('button', { name: /确认禁用/ }).click();
  await expect(history.getByText('启用版本', { exact: true })).toBeVisible();
});

test('沙箱运行时游标翻页、按服务筛选、创建、暂停、恢复、续期和终止后回查', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/sandboxes');
  const main = page.locator('main');
  const rows = main.locator('tr[data-row-key]');
  await main.getByLabel('实例下一页').click();
  await expect(rows).toHaveCount(1);
  await main.getByLabel('实例上一页').click();
  await expect(rows).toHaveCount(20);
  await choose(page, main.locator('#providerCode'), 'OpenSandbox');
  await main.locator('#ownerRef').fill('no-match');
  await main.getByRole('button', { name: '查询' }).click();
  await expect(rows).toHaveCount(0);
  await main.getByRole('button', { name: '重置' }).click();
  await expect(rows).toHaveCount(20);
  const now = Date.now();
  await page.clock.setFixedTime(now);
  await main.getByText('新建沙箱').click();
  await page.getByRole('button', { name: '确认创建' }).click();
  const drawer = page.getByRole('dialog', { name: '沙箱详情' });
  const pause = drawer.getByRole('button', { name: '暂停沙箱' });
  const resume = drawer.getByRole('button', { name: '恢复沙箱' });
  const refresh = drawer.getByRole('button', { name: '刷新详情' });
  await expect(drawer).toContainText('已请求');
  await expect(pause).toBeDisabled();
  await page.clock.setFixedTime(now + 5000);
  await refresh.click();
  await expect(pause).toBeEnabled();
  await pause.click();
  await expect(drawer).toContainText('暂停中');
  await expect(pause).toBeDisabled();
  await expect(resume).toBeDisabled();
  await expect(drawer.getByRole('button', { name: '续期', exact: true })).toBeDisabled();
  await page.clock.setFixedTime(now + 10000);
  await expect(drawer).toContainText('已暂停');
  await resume.click();
  await expect(drawer).toContainText('恢复中');
  await expect(resume).toBeDisabled();
  await page.clock.setFixedTime(now + 15000);
  await refresh.click();
  await expect(drawer).toContainText('运行中');
  await drawer.getByLabel('续期秒数').fill('7200');
  await drawer.getByText('续期', { exact: true }).click();
  await drawer.getByText('刷新详情').click();
  await expect(drawer).toContainText('SANDBOX_RENEW');
  await drawer.getByRole('tab', { name: '事件' }).click();
  await expect(drawer).toContainText('SANDBOX_PAUSE');
  await drawer.getByText('终止沙箱', { exact: true }).click();
  const form = page.getByRole('dialog', { name: '确认终止沙箱' });
  await form.getByText('取消', { exact: true }).click();
  await expect(form).toBeHidden();
  const terminate = drawer.getByRole('button', { name: '终止沙箱', exact: true });
  await expectReadyButton(terminate);
  await terminate.click();
  await form.locator('#sandbox-termination-reason').fill('验收完成');
  await form.getByRole('button', { name: '确认终止' }).click();
  await expect(drawer).toContainText('终止中');
  await expect(drawer.getByRole('button', { name: '终止沙箱', exact: true })).toBeDisabled();
  await page.clock.setFixedTime(now + 20000);
  await refresh.click();
  await expect(drawer).toContainText('已终止');
  await drawer.getByRole('button', { name: '关闭' }).last().click();
  await expect(rows.first()).toContainText('已终止');
  await expectReadyButton(main.getByRole('button', { name: '新建沙箱' }));
});

test('沙箱命令输入输出、文件写入回读与端口租约均留在当前实例内', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/sandboxes');
  await page.locator('main tr[data-row-key]').first().getByText('查看').click();
  const drawer = page.getByRole('dialog', { name: '沙箱详情' });
  await drawer.getByRole('tab', { name: '交互' }).click();
  await drawer.locator('#executable').fill('preview');
  await drawer.getByText('启动进程').click();
  await drawer.getByText('读取输出', { exact: true }).click();
  await expect(drawer).toContainText('模拟进程已启动 · preview');
  await drawer.getByLabel('标准输入').fill('输入测试');
  await drawer.getByText('发送输入').click();
  await expect(drawer.getByLabel('标准输入')).toHaveValue('');
  await drawer.getByText('读取输出', { exact: true }).click();
  await expect(drawer).toContainText('输入测试');
  await drawer.getByText('终止进程').click();
  await drawer.getByText('文件', { exact: true }).click();
  await drawer.getByText('执行文件操作').click();
  await expect(drawer.getByLabel('文件结果')).toContainText('README.txt');
  const action = drawer.locator('#action');
  await choose(page, action, '写入文件');
  await drawer.locator('#path').fill('demo.txt');
  await drawer.getByLabel('文件编辑内容').fill('本地内容');
  await drawer.getByText('执行文件操作').click();
  await page
    .getByRole('dialog', { name: /确认修改沙箱文件/ })
    .getByRole('button', { name: /确\s*定/ })
    .click();
  await expect(drawer.getByLabel('文件结果')).toContainText('demo.txt');
  await drawer.getByLabel('文件编辑内容').fill('');
  await choose(page, action, '读取文件');
  await drawer.getByText('执行文件操作').click();
  await expect(drawer.getByLabel('文件编辑内容')).toHaveValue('本地内容');
  await drawer.getByText('端口访问', { exact: true }).click();
  await drawer.getByText('暴露端口').click();
  await drawer.getByText('检查租约').click();
  await drawer.getByText('访问端口').click();
  await expect(drawer).toContainText('HTTP 200');
  await expect(drawer.getByLabel('端口响应')).toContainText('8080');
  await drawer.getByText('撤销租约').click();
  await expect(drawer).toContainText('端口租约已撤销');
});

test('沙箱关闭输入或中断后能回看进程、事件内容和操作记录', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/sandboxes');
  await page.locator('main tr[data-row-key]').first().getByText('查看').click();
  const drawer = page.getByRole('dialog', { name: '沙箱详情' });
  for (const [action, status, operation] of [
    ['关闭输入', '已退出', 'PROCESS_CLOSE_INPUT'],
    ['中断进程', '已取消', 'PROCESS_SIGNAL']
  ]) {
    await drawer.getByRole('tab', { name: '交互' }).click();
    await drawer.locator('#executable').fill('preview');
    await drawer.getByText('启动进程').click();
    await drawer.getByText(action, { exact: true }).click();
    await drawer.getByRole('tab', { name: '进程', exact: true }).click();
    await expect(drawer.getByText(status, { exact: true })).toBeVisible();
    await drawer.getByRole('tab', { name: '事件', exact: true }).click();
    await expect(drawer.getByText(operation, { exact: true })).toBeVisible();
    await drawer.getByText('查看事件内容', { exact: true }).last().click();
    await expect(drawer.locator('details[open] pre:visible').last()).toContainText(operation);
    await drawer.getByRole('tab', { name: '操作记录' }).click();
    await expect(
      drawer.getByRole('tabpanel', { name: '操作记录' }).getByText(operation, { exact: true })
    ).toBeVisible();
  }
  await drawer.getByRole('tab', { name: '只读诊断' }).click();
  await expect(drawer.getByRole('tabpanel', { name: '只读诊断' })).toContainText('opensandbox');
  await drawer.getByRole('button', { name: '关闭' }).last().click();
  await expect(drawer).toBeHidden();
});

test('沙箱列表和详情手动刷新时保留内容与焦点，等待期间连续回车不重复刷新', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/sandboxes');
  const rows = page.locator('main tr[data-row-key]');
  await expect(rows).toHaveCount(20);
  const drawer = page.getByRole('dialog', { name: '沙箱详情' });
  for (const [name, endpoint] of [['刷新', /\/sandboxes$/], ['刷新详情', /\/sandboxes\/\d+$/]] as const) {
    if (name === '刷新详情') {
      await rows.first().getByText('查看', { exact: true }).click();
      await expect(drawer.getByRole('tab', { name: '操作记录' })).toBeVisible();
    }
    const button = page.getByRole('button', { name, exact: true });
    const resume = await holdRead(page, endpoint);
    try {
      await button.press('Enter');
      await expect(button).toHaveAttribute('aria-busy', 'true');
      await expect(button).toHaveClass(/ant-btn-loading/);
      await button.press('Enter');
      if (name === '刷新') await expect(rows).toHaveCount(20);
      else await expect(drawer.getByRole('tab', { name: '操作记录' })).toBeVisible();
      await expect(button).toBeFocused();
    } finally {
      await resume();
    }
    await expect(button).not.toHaveAttribute('aria-busy', 'true');
    await expectReadyButton(button);
  }
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await expectReadyButton(rows.first().getByRole('button', { name: '查看' }));
});

test('沙箱实例、操作和事件在首末页回焦，慢请求不打断操作筛选', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/sandboxes');
  const button = (name: string) => page.getByRole('button', { name, exact: true });
  await button('实例下一页').press('Enter');
  await expect(page.locator('main tr[data-row-key]')).toHaveCount(1);
  await expectReadyButton(button('实例上一页'));
  await page.keyboard.press('Enter');
  await expect(page.locator('main tr[data-row-key]')).toHaveCount(20);
  await expectReadyButton(button('实例下一页'));
  await page.locator('main tr[data-row-key]').nth(1).getByText('查看').click();
  const drawer = page.getByRole('dialog', { name: '沙箱详情' });
  const operations = drawer.getByRole('tabpanel', { name: '操作记录' });
  await expect(operations.getByRole('article')).toHaveCount(20);
  await button('操作下一页').press('Enter');
  await expect(operations.getByRole('article')).toHaveCount(2);
  await expectReadyButton(button('操作上一页'));
  await page.keyboard.press('Enter');
  await expectReadyButton(button('操作下一页'));
  const resume = await holdRead(page, /\/sandboxes\/\d+\/operations$/);
  await button('操作下一页').press('Enter');
  await expect(button('操作上一页')).toBeDisabled();
  const search = drawer.getByRole('textbox', { name: '操作 ID' });
  await search.fill('100');
  await resume();
  await expect(operations.getByRole('article')).toHaveCount(2);
  await expect(search).toBeFocused();
  await drawer.getByRole('tab', { name: '事件' }).click();
  await button('事件下一页').press('Enter');
  await expectReadyButton(button('事件上一页'));
  await page.keyboard.press('Enter');
  await expectReadyButton(button('事件下一页'));
  await drawer.getByRole('tab', { name: '操作记录' }).click();
  await expect(operations.getByRole('article')).toHaveCount(2);
  await expect(search).toHaveValue('100');
});

test('沙箱操作分页中断可原页重试，不把失败当空记录', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/sandboxes');
  await page.locator('main tr[data-row-key]').nth(1).getByText('查看').click();
  const operations = page.getByRole('tabpanel', { name: '操作记录' });
  const rows = operations.getByRole('article');
  await expect(rows).toHaveCount(20);
  await interrupt(page, /\/sandboxes\/\d+\/operations$/, 'send', 'GET');
  await operations.getByLabel('操作下一页').click();
  await expect(operations.getByRole('alert')).toBeVisible();
  await expect(operations.getByText('暂无操作')).toHaveCount(0);
  await operations.getByRole('button', { name: '重试' }).click();
  await expect(rows).toHaveCount(2);
  await expect(operations).toContainText('第 2 页');
  await expect(operations).toContainText('SANDBOX_ACCEPTANCE_UNKNOWN');
  await expect(operations.getByRole('region')).toBeFocused();
});

test('切回操作记录刷新失败保留当前页和筛选，重试后提示消失且不丢焦点', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/sandboxes');
  await page.locator('main tr[data-row-key]').nth(1).getByText('查看').click();
  const drawer = page.getByRole('dialog', { name: '沙箱详情' });
  const operations = drawer.getByRole('tabpanel', { name: '操作记录' });
  await operations.getByLabel('操作下一页').click();
  const rows = operations.getByRole('article');
  await expect(rows).toHaveCount(2);
  await operations.getByRole('textbox', { name: '操作 ID' }).fill('888');
  await drawer.getByRole('tab', { name: '事件' }).click();
  await interrupt(page, /\/sandboxes\/\d+\/operations$/, 'send', 'GET');
  await drawer.getByRole('tab', { name: '操作记录' }).click();
  const warning = operations.getByRole('alert');
  await expect(warning).toContainText('刷新失败，仍显示上次查询的结果');
  await expect(rows).toHaveCount(2);
  await expect(operations).toContainText('第 2 页');
  await warning.getByRole('button', { name: '重试' }).press('Enter');
  await expect(warning).toHaveCount(0);
  await expect(operations.getByRole('region')).toBeFocused();
  await expect(operations.getByRole('textbox', { name: '操作 ID' })).toHaveValue('888');
  await expect(rows).toHaveCount(2);
});

test('沙箱操作和事件独立翻页，定位待确认记录并对账后回查最终状态', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/sandboxes');
  await page.locator('main tr[data-row-key]').nth(1).getByText('查看').click();
  const drawer = page.getByRole('dialog', { name: '沙箱详情' });
  const operations = drawer.getByRole('tabpanel', { name: '操作记录' });
  const rows = operations.getByRole('article');
  await expect(rows).toHaveCount(20);
  await operations.getByLabel('操作下一页').click();
  await expect(rows).toHaveCount(2);
  await expect(operations.getByLabel('操作下一页')).toBeDisabled();
  const pending = rows.filter({ hasText: '结果待确认' });
  await expect(pending).toContainText('SANDBOX_ACCEPTANCE_UNKNOWN');
  await pending.getByRole('button', { name: '更多字段' }).click();
  await pending.getByText('查看来源').click();
  await expect(pending).toContainText('主体类型：SYS_USER');
  const operationId = await pending.getByRole('button', { name: /^\d+$/ }).innerText();
  await operations.getByLabel('操作 ID').fill('no-id');
  const find = operations.getByRole('button', { name: '定位操作', exact: true });
  await expect(find).toBeDisabled();
  const search = operations.getByLabel('操作 ID');
  await search.fill('9223372036854775808');
  await expect(find).toBeDisabled();
  await expect(search).toHaveAttribute('aria-invalid', 'true');
  await search.press('Enter');
  await expect(rows).toHaveCount(2);
  await search.fill(operationId);
  await search.press('Enter');
  await expect(operations.getByRole('button', { name: '返回全部操作' })).toBeFocused();
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('执行结果尚未确认');
  await rows.getByRole('button', { name: '对账' }).click();
  await expect(rows).toContainText('成功');
  await expect(rows).not.toContainText('SANDBOX_ACCEPTANCE_UNKNOWN');
  await expect(rows.getByRole('button', { name: '对账' })).toBeDisabled();
  await operations.getByText('返回全部操作').click();
  await expect(search).toBeFocused();
  await expect(rows).toHaveCount(2);
  await find.click();
  await expect(rows).toHaveCount(1);
  await operations.getByText('返回全部操作').click();
  await expect(rows).toHaveCount(2);
  await expect(rows.filter({ hasText: operationId })).toContainText('成功');
  await operations.getByLabel('操作上一页').click();
  await expect(rows).toHaveCount(20);
  await drawer.getByRole('tab', { name: '事件', exact: true }).click();
  const events = drawer.getByRole('tabpanel', { name: '事件' });
  await events.getByLabel('事件下一页').click();
  await expect(events.getByLabel('事件下一页')).toBeDisabled();
  const result = events.getByRole('row').filter({ hasText: operationId });
  await result.getByText('查看事件内容').click();
  await expect(result.locator('pre')).toContainText('SUCCEEDED');
  await events.getByLabel('事件上一页').click();
  await expect(events.getByLabel('事件上一页')).toBeDisabled();
});

test('从实例列表、查询框和手机筛选打开沙箱，关闭后回到对应入口', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/sandboxes');
  const main = page.locator('main');
  const row = main.locator('tr[data-row-key]').first();
  const view = row.getByRole('button', { name: '查看', exact: true });
  await view.click();
  const detail = page.getByRole('dialog', { name: '沙箱详情' });
  const close = async () => {
    await detail.getByRole('button', { name: '关闭', exact: true }).last().click();
    await expect(detail).toBeHidden();
  };
  await expect(detail).toBeVisible();
  const id = new URLSearchParams(new URL(page.url()).hash.split('?')[1]).get('sandboxId')!;
  await close();
  await expectReadyButton(view);
  const input = main.getByPlaceholder('按 ID 直接打开');
  await input.fill(id);
  await input.press('Enter');
  await close();
  await expect(input).toBeFocused();
  await page.setViewportSize({ width: 390, height: 810 });
  const filters = main.getByRole('button', { name: /筛选条件/ });
  await filters.click();
  await input.fill(id);
  await main.getByRole('button', { name: '查询', exact: true }).click();
  await close();
  await expectReadyButton(filters);
  await filters.click();
  await expect(input).toHaveValue(id);
});

test('登录回跳到沙箱交互后无原按钮，关闭直接定位实例列表，再查看时恢复原行', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/sandboxes');
  const list = page.getByRole('region', { name: '沙箱实例' });
  const view = list.getByRole('button', { name: '查看', exact: true }).first();
  const detail = page.getByRole('dialog', { name: '沙箱详情' });
  const interaction = detail.getByRole('tab', { name: '交互', exact: true });
  await view.click();
  await interaction.click();
  await expect(interaction).toHaveAttribute('aria-selected', 'true');
  await page.reload();
  await login(page);
  await expect(interaction).toHaveAttribute('aria-selected', 'true');
  await page.keyboard.press('Escape');
  await expect(detail).toBeHidden();
  await expect(list).toBeFocused({ timeout: 2400 });
  await expect(list).toBeInViewport();
  await view.click();
  await detail.getByRole('button', { name: '关闭', exact: true }).last().click();
  await expect(detail).toBeHidden();
  await expectReadyButton(view);
});
