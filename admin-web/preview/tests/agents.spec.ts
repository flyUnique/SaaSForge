import { expect } from '@playwright/test';
import { test, openMenu, choose, selectMenu } from './console';

test('创建向导校验必填项，发布后只绑定新版本，查看详情与版本历史', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/agents');
  const main = page.locator('main');
  const drawer = page.getByRole('dialog').last();
  await main.getByText('创建 Agent', { exact: true }).click();
  const next = drawer.getByText('下一步', { exact: true });
  await next.click();
  await expect(drawer.locator('.ant-form-item-has-error')).toHaveCount(2);
  await expect(drawer.getByLabel('编码', { exact: true })).toBeFocused();
  await drawer.getByLabel('编码', { exact: true }).fill('  ');
  await drawer.getByLabel('名称', { exact: true }).fill('  ');
  await next.click();
  await expect(drawer.getByLabel('编码', { exact: true })).toBeFocused();
  await drawer.getByLabel('编码', { exact: true }).fill('demo-writer');
  await drawer.getByLabel('名称', { exact: true }).fill('写作助手');
  await next.click();
  const instruction = drawer.getByLabel('系统指令');
  await instruction.fill('   ');
  await next.click();
  await expect(instruction).toBeFocused();
  await instruction.fill('通过摘要说明关键信息');
  await next.click();

  const action = (name: string) => drawer.getByRole('button', { name, exact: true });
  const combo = (name: string) => drawer.getByRole('combobox', { name, exact: true });
  await action('添加能力').click();
  await choose(page, combo('能力 1'), 'tenant.task.lookup / v1', 'tenant.task');
  await action('添加能力').click();
  await expect(combo('能力 2')).toBeVisible();
  await action('移除能力 2').click();
  await expect(combo('能力 2')).toHaveCount(0);
  await action('添加 Skill').click();
  await choose(page, combo('Skill 1'), 'office-8', 'office-8');
  await expect(action('预览 Skill')).toBeDisabled();
  await next.click();
  await expect(combo('Skill 版本 1')).toBeFocused();
  await expect(drawer).toContainText('请选择 Skill 版本');
  await expect(drawer).toContainText('tenant.task.lookup / v1');
  await choose(page, combo('Skill 版本 1'), 'r1');
  await action('预览 Skill').click();
  await expect(page.getByRole('dialog')).toHaveCount(2);
  await expect(drawer).toContainText('发票核验');
  await page.keyboard.press('Escape');
  await expect(page.getByRole('dialog')).toHaveCount(1);
  await expect(action('预览 Skill')).toBeFocused();
  await action('添加 Skill').click();
  await action('移除 Skill 2').click();
  await expect(combo('Skill 2')).toHaveCount(0);
  await next.click();
  await drawer.getByText('上一步', { exact: true }).click();
  await expect(drawer).toContainText('tenant.task.lookup / v1');
  await expect(action('预览 Skill')).toBeEnabled();
  await page.setViewportSize({ width: 390, height: 844 });
  const remove = action('移除能力 1');
  await expect
    .poll(() =>
      remove.evaluate((button) => {
        const dialog = button.closest('[role="dialog"]')!.getBoundingClientRect();
        const rect = button.getBoundingClientRect();
        return rect.left >= dialog.left && rect.right <= Math.min(innerWidth, dialog.right);
      })
    )
    .toBe(true);
  await page.setViewportSize({ width: 1366, height: 900 });
  await next.click();
  const audience = drawer.getByLabel('受众');
  await choose(page, drawer.getByLabel('输入分级'), '受限');
  await choose(page, drawer.getByLabel('输出分级'), '机密');
  await audience.press('Backspace');
  await next.click();
  await expect(audience).toBeFocused();
  await audience.click();
  await audience.fill('review-team,    ,');
  await audience.press('Tab');
  await expect(drawer).toContainText('review-team');
  await next.click();
  await expect(audience).toBeFocused();
  await expect(drawer).toContainText('受众不能只包含空白字符');
  await audience.press('Backspace');
  await audience.press('ArrowDown');
  await audience.fill('quality-team');
  await (await selectMenu(page, audience)).getByTitle('quality-team', { exact: true }).click();
  await audience.press('Escape');
  await action('上一步').click();
  await expect(combo('能力 1')).toBeVisible();
  await next.click();
  await expect(drawer).toContainText('review-team');
  await expect(drawer).toContainText('quality-team');
  await expect(drawer).toContainText('受限');
  await expect(drawer).toContainText('机密');
  const advanced = drawer.getByText('高级', { exact: true });
  await advanced.click();
  const duration = drawer.getByLabel('最大耗时 ms');
  const bytes = drawer.getByLabel('最大输出字节');
  await duration.fill('');
  await bytes.fill('9223372036854775808');
  await advanced.click();
  await expect(duration).toBeHidden();
  await next.click();
  await expect(duration).toBeFocused();
  await expect(bytes).toHaveValue('9223372036854775808');
  await duration.fill('300000');
  await next.click();
  await expect(bytes).toBeFocused();
  await bytes.fill('65536');
  await action('新增字段').click();
  await drawer.getByLabel('输出 Schema键 2').fill('type');
  await drawer.getByLabel('输出 Schema值 2').fill('string');
  await advanced.click();
  await next.click();
  await expect(drawer).toContainText('配置 key 不能重复');
  await action('删除输出 Schema 2').click();
  await expect(drawer.getByLabel('输出 Schema键 2')).toHaveCount(0);
  await next.click();
  const alias = drawer.getByLabel('Alias Code');
  await expect(alias).toHaveValue('prod');
  await alias.fill('  ');
  await drawer.getByText('完成', { exact: true }).click();
  await expect(drawer).toContainText('请输入发布别名');
  await expect(alias).toBeFocused();
  await alias.fill('x'.repeat(81));
  await drawer.getByText('完成', { exact: true }).click();
  await expect(drawer).toContainText('发布别名最多 80 个字符');
  await expect(alias).toBeFocused();
  await alias.fill(' prod ');
  await drawer.getByText('完成', { exact: true }).click();
  await expect(drawer).toBeHidden();
  const row = main.locator('tr[data-row-key]').filter({ hasText: 'demo-writer' });
  await row.getByText('查看', { exact: true }).click();
  await expect(drawer).toContainText('prod');
  await expect(drawer).toContainText('写作助手');
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await row.getByText('版本历史').click();
  await expect(drawer).toHaveAccessibleName(/^Agent 发布版本 · \d+$/);
  const released = drawer.getByRole('button', { name: '查看版本 1' });
  await expect(released).toContainText('已启用');
  await expect(released).not.toContainText('当前生效');
  await expect(drawer.getByRole('button', { name: '发布版本' })).toBeDisabled();
  await expect(drawer).toContainText('指令内容指纹');
  await expect(drawer).toContainText('输出定义指纹');
  await drawer.getByText('查看原始 JSON').click();
  const raw = drawer.locator('details pre');
  await expect(raw).not.toContainText('通过摘要说明关键信息');
  const fields = JSON.parse(await raw.innerText());
  expect(fields).toMatchObject({
    systemInstructionBytes: Buffer.byteLength('通过摘要说明关键信息'),
    systemInstructionDigest: expect.stringMatching(/^[0-9a-f]{64}$/),
    outputSchemaDigest: expect.stringMatching(/^[0-9a-f]{64}$/),
    inputMessageClassification: 'RESTRICTED'
  });
  for (const key of ['systemInstruction', 'outputSchema', 'versionNo', 'contentHash', 'content', 'status']) {
    expect(fields).not.toHaveProperty(key);
  }
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await main.getByRole('tab', { name: '运行调试' }).click();
  await main.getByText('发起 Agent Run').click();
  await choose(page, drawer.getByRole('combobox', { name: 'Agent Definition' }), '写作助手 (demo-writer)');
  await expect(drawer).toContainText('prod');
  await drawer.getByLabel('用户消息').fill('整理摘要');
  // 会话页面只展示正文。核对同一次本地响应中的分级，不补发请求。
  const classifications = await page.evaluateHandle(() => {
    const local = window.fetch;
    const seen: Record<string, string> = {};
    window.fetch = async (input, init) => {
      const response = await local(input, init);
      const path = new URL(input instanceof Request ? input.url : input, location.href).pathname;
      if (response.ok && /\/agent-threads\/\d+\/conversation$/.test(path)) {
        const { data } = await response.clone().json();
        for (const { summary } of data.messages) seen[summary.role] = summary.dataClassification;
        if (seen.ASSISTANT) window.fetch = local;
      }
      return response;
    };
    return seen;
  });
  await action('提交运行').click();
  await expect(drawer).toContainText('本次输入：整理摘要');
  await expect.poll(() => classifications.jsonValue()).toEqual({ USER: 'RESTRICTED', ASSISTANT: 'CONFIDENTIAL' });
  await classifications.dispose();
});
