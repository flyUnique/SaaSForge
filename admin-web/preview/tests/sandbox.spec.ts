import { expect } from '@playwright/test';
import { choose, openMenu, test } from './console';

test('沙箱配置绑定模板回显，校验与测试执行路由，复制新模板版本并禁用', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/sandbox-configs');
  const main = page.locator('main');
  const row = main.locator('tr[data-row-key]:visible').first();
  await main.getByRole('tab', { name: '执行路由' }).click();
  await row.getByText('编辑', { exact: true }).click();
  const route = page.getByRole('dialog', { name: '编辑执行路由' });
  await expect(route).toContainText('应用共享 / base / v1');
  await route.getByText('校验配置').click();
  await expect(route).toContainText('配置校验通过');
  await route.getByText('测试连接').click();
  await expect(route).toContainText('OpenSandbox lifecycle API is reachable');
  await route.getByRole('button', { name: '关闭编辑' }).click();
  await main.getByRole('tab', { name: '模板配置' }).click();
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
  await drawer.getByText('终止沙箱', { exact: true }).click();
  await form.locator('#sandbox-termination-reason').fill('验收完成');
  await form.getByRole('button', { name: '确认终止' }).click();
  await expect(drawer).toContainText('终止中');
  await expect(drawer.getByRole('button', { name: '终止沙箱', exact: true })).toBeDisabled();
  await page.clock.setFixedTime(now + 20000);
  await refresh.click();
  await expect(drawer).toContainText('已终止');
  await drawer.getByRole('button', { name: '关闭' }).last().click();
  await expect(rows.first()).toContainText('已终止');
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
  await expect(drawer).toContainText('"revoked": true');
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
  await operations.getByLabel('操作 ID').fill(operationId);
  await find.click();
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('执行结果尚未确认');
  await rows.getByRole('button', { name: '对账' }).click();
  await expect(rows).toContainText('成功');
  await expect(rows).not.toContainText('SANDBOX_ACCEPTANCE_UNKNOWN');
  await expect(rows.getByRole('button', { name: '对账' })).toBeDisabled();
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
