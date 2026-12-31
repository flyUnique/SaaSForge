import { expect } from '@playwright/test';
import { test, openMenu, choose, selectMenu, switchTenant } from './console';
import { resources } from './agentResourceFixture';
import { holdRead, interrupt } from './mockTransport';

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
  await expect(combo('能力 1')).toBeFocused();
  await choose(page, combo('能力 1'), 'tenant.task.lookup / v1', 'tenant.task');
  await action('添加能力').click();
  await expect(combo('能力 2')).toBeVisible();
  await action('移除能力 2').click();
  await expect(combo('能力 2')).toHaveCount(0);
  await expect(combo('能力 1')).toBeFocused();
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
  await expect(combo('Skill 1')).toBeFocused();
  await expect(combo('Skill 2')).toHaveCount(0);
  await next.click();
  await drawer.getByText('上一步', { exact: true }).click();
  await expect(drawer).toContainText('tenant.task.lookup / v1');
  await expect(action('预览 Skill')).toBeEnabled();
  for (const width of [390, 320]) {
    await page.setViewportSize({ width, height: 844 });
    for (const name of ['移除能力 1', '预览 Skill', '移除 Skill 1']) {
      const control = action(name);
      await expect
        .poll(() =>
          control.evaluate((button) => {
            const dialog = button.closest('[role="dialog"]')!.getBoundingClientRect();
            const rect = button.getBoundingClientRect();
            return rect.left >= dialog.left && rect.right <= Math.min(innerWidth, dialog.right);
          })
        )
        .toBe(true);
      await control.click({ trial: true });
    }
  }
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
  await expect(duration).toBeHidden();
  await next.click();
  await expect(drawer.getByLabel('输出 Schema键 2')).toBeFocused();
  await expect(drawer.getByLabel('输出 Schema键 2')).toHaveAccessibleDescription('配置 key 不能重复');
  await expect(drawer.getByText('配置 key 不能重复', { exact: true }).last()).toBeInViewport({ ratio: 0.99 });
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

test('模型目录晚于创建到达，已进入发布步骤的名称、系统指令和进度不应重置', async ({ consolePage: page }) => {
  const { main, section, action } = await resources(page, '定义与发布');
  const resume = await holdRead(page, /\/agent-model-profiles$/);
  await main.getByText('创建 Agent', { exact: true }).click();
  const code = section.getByLabel('编码', { exact: true });
  await code.fill('slow-release');
  await section.getByLabel('名称', { exact: true }).fill('延时加载助手');
  await action('下一步').click();
  const instruction = section.getByLabel('系统指令');
  await instruction.fill('保留发布指令');
  await resume();
  await expect(section.getByTitle('structured-default')).toHaveCount(0);
  await expect(instruction).toBeVisible();
  await expect(instruction).toHaveValue('保留发布指令');
  await expect(code).toHaveValue('slow-release');
  await action('下一步').click();
  await expect(action('添加能力')).toBeVisible();
  await action('上一步').click();
  await expect(instruction).toHaveValue('保留发布指令');
  await expect(section.getByLabel('Model Profile')).toBeEnabled();
});

test('绑定 Alias 加载失败时保留输入，重试成功后按当前版本选择和确认', async ({ consolePage: page }) => {
  const { section, action, find } = await resources(page, '定义与发布');
  const row = find('document-reviewer');
  await interrupt(page, /\/agents\/1$/, 'send', 'GET');
  await row.getByText('绑定 Alias', { exact: true }).click();
  const alias = section.getByLabel('Alias Code');
  await alias.fill('audit');
  await expect(action('完成')).toBeDisabled();
  const release = section.getByRole('combobox', { name: 'Release', exact: true });
  await expect(release).toBeDisabled();
  await action('重试读取发布版本').press('Enter');
  await expect(release).toBeEnabled();
  await expect(release).toBeFocused();
  await expect(alias).toHaveValue('audit');
  await expect(section).toContainText('101 / #1');
  await action('完成').click();
  await expect(section).toBeHidden();
  await row.getByText('查看', { exact: true }).click();
  await expect(section).toContainText('audit');
  await expect(section).toContainText('main');
});

test('跳过绑定后不能误用上一助手入口，补绑可运行，停用再启用后同步更新', async ({ consolePage: page }) => {
  const { main, section, action, find, pick, confirm } = await resources(page, '定义与发布');
  const go = (name: string) => main.getByRole('tab', { name, exact: true }).click();
  const next = action('下一步');
  await main.getByText('创建 Agent', { exact: true }).click();
  await section.getByLabel('编码', { exact: true }).fill('skip-entry');
  await section.getByLabel('名称', { exact: true }).fill('结论核对助手');
  await next.click();
  await section.getByLabel('系统指令').fill('标出待核对的结论');
  await next.click();
  await next.click();
  await next.click();
  await expect(section.getByLabel('Alias Code')).toHaveValue('prod');
  await action('跳过').click();
  await expect(section).toBeHidden();
  const row = find('skip-entry');
  const run = async () => {
    await go('运行调试');
    await main.getByText('发起 Agent Run', { exact: true }).click();
    await expect(section).toContainText('main');
    await choose(page, section.getByRole('combobox', { name: 'Agent Definition' }), '结论核对助手 (skip-entry)');
  };
  const submit = action('提交运行');
  const entry = section.getByRole('combobox', { name: '运行入口' });
  const blocked = async () => {
    await run();
    await expect(section).toContainText('没有可运行的已发布入口');
    await expect(section).not.toContainText('main');
    await expect(submit).toBeDisabled();
    await expect(entry).toBeDisabled();
    await action('取消').click();
    await page.getByRole('button', { name: '放弃修改' }).click();
    await expect(section).toBeHidden();
  };
  await blocked();
  await go('定义与发布');
  await row.getByText('绑定 Alias', { exact: true }).click();
  await expect(section).toContainText('/ #1');
  await section.getByLabel('Alias Code').fill('audit');
  await action('完成').click();
  await expect(section).toBeHidden();
  await run();
  await expect(section).toContainText('audit');
  await expect(entry).toBeEnabled();
  await section.getByLabel('用户消息').fill('检查结论一致性');
  await submit.click();
  await expect(section).toContainText('本次输入：检查结论一致性');
  await expect(section.getByRole('button', { name: '继续对话', exact: true })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(section).toBeHidden();
  const lifecycle = async (verb: string) => {
    await go('资源与版本');
    await pick('资源类型', 'Agent 别名');
    const alias = find('结论核对助手').filter({ hasText: 'audit' });
    await alias.getByText('检查' + verb).click();
    await confirm(verb);
    await expect(alias).toContainText('已' + verb);
  };
  await lifecycle('停用');
  await blocked();
  await lifecycle('启用');
  await run();
  await expect(section).toContainText('audit');
  await expect(submit).toBeEnabled();
});

test('没有可运行入口时可重新读取，保留草稿和键盘焦点，改选后才能提交', async ({ consolePage: page }) => {
  await switchTenant(page, '研发租户');
  const { main, section, action } = await resources(page, '运行调试');
  await main.getByText('发起 Agent Run', { exact: true }).click();
  const definition = section.getByRole('combobox', { name: 'Agent Definition' });
  const draft = section.getByLabel('用户消息');
  const retry = action('重新读取入口');
  const submit = action('提交运行');
  await draft.fill('等待可用入口');
  await choose(page, definition, '发布复核助手 (release-review)');
  await expect(retry).toBeVisible();
  await expect(submit).toBeDisabled();
  const resume = await holdRead(page, /\/agents\/73$/);
  await retry.press('Enter');
  await expect(retry).toBeHidden();
  await expect(submit).toBeDisabled();
  await resume();
  await expect(retry).toBeFocused();
  await expect(submit).toBeDisabled();
  await choose(page, definition, '资料核对助手 (document-reviewer)');
  await expect(submit).toBeEnabled();
  await expect(retry).toHaveCount(0);
  await expect(draft).toHaveValue('等待可用入口');
});

test('切换助手后入口读取失败，不能残留上一条别名，重试保留草稿并返回入口', async ({ consolePage: page }) => {
  const { main, section, action } = await resources(page, '运行调试');
  await main.getByText('发起 Agent Run', { exact: true }).click();
  await expect(section).toContainText('main');
  const target = section.getByRole('combobox', { name: 'Agent Definition' });
  const alias = section.getByRole('combobox', { name: '运行入口' });
  const draft = section.getByLabel('用户消息');
  await draft.fill('保留输入等待重试');
  await interrupt(page, /\/agents\/2$/, 'send', 'GET');
  await choose(page, target, '待办助手 (task-assistant)');
  const retry = action('重试读取入口');
  await expect(retry).toBeVisible();
  await expect(alias).toBeDisabled();
  await expect(section).not.toContainText('main');
  await expect(action('提交运行')).toBeDisabled();
  await retry.press('Enter');
  await expect(alias).toBeEnabled();
  await expect(alias).toBeFocused();
  await expect(section).toContainText('main');
  await expect(draft).toHaveValue('保留输入等待重试');
  await expect(action('提交运行')).toBeEnabled();
  await interrupt(page, /\/agents\/1$/, 'send', 'GET');
  await choose(page, target, '资料核对助手 (document-reviewer)');
  await expect(retry).toBeVisible();
  const resume = await holdRead(page, /\/agents\/1$/);
  await retry.click();
  await draft.fill('仍在修改输入');
  await resume();
  await expect(alias).toBeEnabled();
  await expect(draft).toBeFocused();
  await expect(draft).toHaveValue('仍在修改输入');
});

for (const [kind, tab, fieldLabel, endpoint] of [
  ['Agent', '定义与发布', '系统指令', /\/agents$/],
  ['Skill', 'Skill 与 MCP', 'Skill Body', /\/agent-skills$/]
] as const) {
  test(kind + ' 分步保存后放弃后续输入，列表立即显示定义并能继续新建版本', async ({ consolePage: page }) => {
    const { main, section, action, field, find } = await resources(page, tab);
    if (kind === 'Skill') await page.setViewportSize({ width: 390, height: 760 });
    const open = main.getByRole('button', { name: '创建 ' + kind, exact: true });
    const code = 'partial-' + kind.toLowerCase();
    await open.click();
    await expect(section).toContainText('下一步将保存基本信息');
    await action('下一步').click();
    await expect(field('code')).toBeFocused();
    await field('code').fill(code);
    await field('name').fill('分步保存示例');
    await action('下一步').click();
    const body = section.getByLabel(fieldLabel, { exact: true });
    await expect(section).toContainText('基本信息已保存');
    if (kind === 'Skill') {
      await body.fill('   ');
      await action('完成').click();
      await expect(body).toBeFocused();
      await expect(section.getByText('请填写 Skill Body')).toBeInViewport();
    }
    await body.fill('本次输入不应保存');
    await action('上一步').click();
    await expect(field('code')).toHaveValue(code);
    await expect(field('code')).toBeDisabled();
    await action('下一步').click();
    await expect(body).toHaveValue('本次输入不应保存');
    await action('取消').click();
    await page.getByRole('button', { name: '继续编辑' }).click();
    await expect(body).toHaveValue('本次输入不应保存');
    await body.press('Escape');
    await page.getByRole('button', { name: '放弃修改' }).click();
    await expect(section).toBeHidden();
    const row = find(code);
    await expect(row).toHaveCount(1);
    await expect(open).toBeFocused();
    await row.getByRole('button', { name: '新建 Release' }).click();
    await expect(body).toBeEditable();
    await expect(body).not.toHaveValue('本次输入不应保存');
    await action('取消').click();
    await expect(section).toBeHidden();
  });

  test(kind + ' 基本信息回执中断，退出后自动回查且不重复提交', async ({ consolePage: page }) => {
    const { main, section, action, field, find } = await resources(page, tab);
    const code = 'check-' + kind.toLowerCase() + '-receipt';
    await main.getByRole('button', { name: '创建 ' + kind, exact: true }).click();
    await field('code').fill(code);
    await field('name').fill('回执核对示例');
    await interrupt(page, endpoint, 'response');
    await action('下一步').click();
    await expect(section).toContainText('创建结果未知');
    await expect(action('下一步')).toBeDisabled();
    await action('关闭').click();
    await page.getByRole('button', { name: '放弃修改' }).click();
    await expect(section).toBeHidden();
    await expect(find(code)).toHaveCount(1);
  });
}

test('新建 Release 发布完成后关闭绑定步骤，定义行版本号立即更新', async ({ consolePage: page }) => {
  const { section, action, find } = await resources(page, '定义与发布');
  const row = find('document-reviewer');
  const version = row.getByRole('cell').nth(4);
  const previous = Number(await version.innerText());
  await row.getByRole('button', { name: '新建 Release' }).click();
  for (let step = 0; step < 3; step++) await action('下一步').click();
  await expect(section.getByLabel('Alias Code')).toBeEditable();
  await expect(section).toContainText('Release 已发布');
  await action('取消').click();
  await expect(section).toBeHidden();
  await expect(version).toHaveText(String(previous + 1));
});
