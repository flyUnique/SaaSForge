import { expect, type Page } from '@playwright/test';
import { test, choose, openMenu, expectReadyButton } from './console';
import { holdRead, interrupt } from './mockTransport';

const button = (page: Page, name: string | RegExp) => page.getByRole('button', { name, exact: true });

async function requestDiagnosis(page: Page, id: string) {
  await openMenu(page, '/platform/file-parsing/requests');
  const request = page.locator('tr[data-row-key]:visible').filter({ hasText: 'DOC-' + id });
  await request.getByText('详情').click();
  const dialog = page.getByRole('dialog').last();
  await dialog.getByText('执行与恢复').click();
  await dialog.getByText('回执诊断').last().click();
  await dialog.getByText('打开 Flow ' + id + '0301').click();
  await button(page, '查看节点 ' + id + '03011').click();
  return dialog;
}

test('解析回执逐页查看冻结集合、决策依据、子节点和各自的来源与正文', async ({ consolePage: page }) => {
  const dialog = await requestDiagnosis(page, '101');
  await expect(dialog).toContainText('FOREACH_MANIFEST');
  const manifest = button(page, /读取决策依据 /);
  await manifest.click();
  const proof = page.getByRole('region', { name: '受保护决策依据' });
  await expect(proof).toContainText('10101');
  await expect(proof).toContainText('10106');
  await proof.getByText('关闭正文').click();
  await expect(proof).toBeHidden();
  await expect(button(page, '下一页集合项')).toBeDisabled();
  await button(page, '查看集合项 1 的节点').click();
  const nodes = button(page, /^查看节点 /);
  await expect(nodes).toHaveCount(1);
  await nodes.click();
  await expect(dialog).toContainText('实例顺序 1');
  await expect(dialog).toContainText('ARTIFACT 10106');
  await expect(dialog).not.toContainText('ARTIFACT 10101');
  await button(page, '读取节点正文').click();
  const output = page.getByRole('region', { name: '受保护节点正文' });
  await expect(output).toContainText('附件清单');
  await output.getByText('关闭正文').click();
  await expect(output).toBeHidden();
  await button(page, '返回根节点').click();
  await button(page, '展开子节点 10103011').click();
  await expect(nodes).toHaveCount(2);
  await nodes.first().click();
  await expect(dialog).toContainText('ARTIFACT 10101');
  await button(page, '刷新执行状态').click();
  await expect(nodes).toHaveCount(2);
  await button(page, '返回根节点').click();
  await expect(nodes).toHaveCount(1);
  await button(page, 'extract · TOOL').click();
  await expect(nodes).toHaveCount(2);
  await dialog.getByText('返回列表').click();
  await expect(dialog).toBeHidden();
});

test('失败回执不能读取成功正文，可查失败尝试与依据，重试后历史仍为失败', async ({ consolePage: page }) => {
  const dialog = await requestDiagnosis(page, '102');
  await expect(dialog).toContainText('KNOWN_FAILED');
  await expect(button(page, '读取节点正文')).toBeDisabled();
  await button(page, /读取决策依据 /).click();
  const proof = page.getByRole('region', { name: '受保护决策依据' });
  await expect(proof).toContainText('FORMAT_UNSUPPORTED');
  await proof.getByText('关闭正文').click();
  await dialog.getByText('返回列表').click();
  await page.locator('tr[data-row-key]:visible').filter({ hasText: 'DOC-102' }).getByText('重试').click();
  await page.locator('tr[data-row-key]:visible').filter({ hasText: 'DOC-102' }).getByText('详情').click();
  await dialog.getByText('执行与恢复').click();
  await dialog.getByText('回执诊断').first().click();
  await dialog.getByText('打开 Flow 1020301').click();
  await button(page, '查看节点 10203011').click();
  await expect(dialog).toContainText('KNOWN_FAILED');
  await expect(button(page, '读取节点正文')).toBeDisabled();
});

test('Golden 执行诊断按集合项定位来源，验证并定位结果字段', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/file-parsing/debug');
  const main = page.locator('main');
  await main.getByText('运行记录', { exact: true }).click();
  await button(page, '查看运行 6105').click();
  await button(page, '查看执行项 6107').click();
  await main.getByText('执行诊断', { exact: true }).click();
  await button(page, '打开 Flow 610701').click();
  await button(page, '查看节点 6107011').click();
  await button(page, '定位来源 10106').click();
  await expect(main.getByRole('region', { name: '原文与差异' })).toBeFocused();
  await expect(main).toContainText('原页 2 · 720 × 920');
  await expect(button(page, '选择字段 /fields/department')).toHaveClass(/is-selected/);
  await main.getByText('执行诊断', { exact: true }).click();
  await button(page, '定位来源 10101').click();
  await expect(main.getByRole('region', { name: '原文与差异' })).toBeFocused();
  await expect(main).toContainText('原页 1 · 720 × 920');
  await expect(button(page, '选择字段 /fields/code')).toHaveClass(/is-selected/);
  await main.getByText('执行诊断', { exact: true }).click();
  await button(page, '读取节点正文').click();
  const output = page.getByRole('region', { name: '受保护节点正文' });
  await expect(output).toContainText('运营组');
  const pointer = output.getByLabel('结果字段 JSON Pointer');
  const locate = button(page, '定位结果字段');
  for (const bad of ['code', '/fields/code~', '/fields/~2name']) {
    await pointer.fill(bad);
    await expect(locate).toBeDisabled();
    await expect(pointer).toHaveAccessibleDescription(/以 \/ 开头/);
    await expect(pointer).toHaveAttribute('aria-invalid', 'true');
  }
  await pointer.fill('/fake');
  await expect(locate).toBeEnabled();
  await locate.click();
  await expect(output).toContainText('当前结果不存在此字段路径');
  await expect(pointer).toBeInViewport({ ratio: 0.99 });
  await expect(pointer).toBeFocused();
  await expect(pointer).toHaveAccessibleDescription(/当前结果不存在此字段路径/);
  await pointer.fill('/fields/department');
  await expect(main).not.toContainText('当前结果不存在此字段路径');
  await expect(pointer).not.toHaveAttribute('aria-invalid', 'true');
  await pointer.press('Enter');
  await expect(button(page, '选择字段 /fields/department')).toBeFocused();
  await expect(button(page, '选择字段 /fields/department')).toHaveClass(/is-selected/);
  await main.getByText('原文联动', { exact: true }).click();
  await expect(main).toContainText('原页 2 · 720 × 920');
  await button(page, '选择字段 /fields/code').click();
  await expect(main).toContainText('原页 1 · 720 × 920');
});

test('回执刷新、失败和重读都不会沿用旧节点正文，恢复后保留当前子节点条件', async ({ consolePage: page }) => {
  const dialog = await requestDiagnosis(page, '101');
  await button(page, '查看集合项 1 的节点').click();
  const node = button(page, /^查看节点 /);
  await expect(node).toHaveCount(1);
  await node.click();
  const read = button(page, '读取节点正文');
  const body = page.getByRole('region', { name: '受保护节点正文' });
  const refresh = button(page, '刷新执行状态');
  const retry = dialog.getByRole('button', { name: '重试读取', exact: true });
  await read.click();
  await expect(body).toContainText('附件清单');
  const resume = await holdRead(page, /\/stages\/\d+\/flows$/);
  try {
    await refresh.press('Enter');
    await expect(body).toHaveCount(0);
    await expect(read).toHaveCount(0);
    await expect(refresh).toBeDisabled();
    await expect(node).toHaveCount(0);
  } finally {
    await resume();
  }
  await expectReadyButton(refresh);
  await expect(node).toHaveCount(1);
  await expect(node).toHaveAttribute('aria-pressed', 'true');
  await expect(dialog).toContainText('实例顺序 1');
  await expect(body).toHaveCount(0);
  await read.click();
  await expect(body).toContainText('附件清单');
  await interrupt(page, /\/stages\/\d+\/flows$/, 'send', 'GET');
  await refresh.press('Enter');
  await expectReadyButton(retry);
  await expect(node).toHaveCount(0);
  await expect(read).toHaveCount(0);
  await expect(body).toHaveCount(0);
  await retry.press('Enter');
  await expectReadyButton(refresh);
  await expect(node).toHaveCount(1);
  await expect(node).toHaveAttribute('aria-pressed', 'true');
  await expect(dialog).toContainText('实例顺序 1');
  await expect(body).toHaveCount(0);
  await read.click();
  await expect(body).toContainText('附件清单');
  await interrupt(page, /\/flows\/\d+\/nodes$/, 'send', 'GET');
  await refresh.press('Enter');
  await expect(retry).toBeVisible();
  await expect(body).toHaveCount(0);
  await expect(read).toHaveCount(0);
  await retry.click();
  await expect(node).toHaveCount(1);
  await expect(node).toHaveAttribute('aria-pressed', 'true');
  await expect(dialog).toContainText('实例顺序 1');
  await expect(body).toHaveCount(0);
});

for (const width of [390, 1280]) {
  test('回执集合、依赖和子节点逐条独立翻页，失败可回退且正文跟随当前节点 ' + width, async ({ consolePage: page }) => {
    const dialog = await requestDiagnosis(page, '101');
    await page.setViewportSize({ width, height: 830 });
    const group = (label: string) => dialog.getByRole('region', { name: label + '分页', exact: true });
    const single = async (label: string) => {
      const region = group(label);
      await choose(page, region.getByRole('combobox'), '1 条 / 页');
      await expect(region.getByRole('button', { name: '下一页' + label })).toBeEnabled();
    };
    const item = (order: number) => button(page, '查看集合项 ' + order + ' 的节点');
    await single('集合项');
    await expect(item(0)).toBeVisible();
    await expect(item(1)).toHaveCount(0);
    const back = button(page, '上一页集合项');
    const next = button(page, '下一页集合项');
    const retry = group('集合项').getByRole('button', { name: '重试读取' });
    await interrupt(page, /\/nodes\/\d+\/items$/, 'send', 'GET');
    await next.press('Enter');
    await expectReadyButton(retry);
    await expect(back).toBeEnabled();
    await expect(item(0)).toHaveCount(0);
    await retry.press('Enter');
    await expectReadyButton(back);
    await expect(item(1)).toBeVisible();
    await expect(group('集合项')).toContainText('集合项第 2 页 · 共 2 条');
    await single('依赖');
    await button(page, '下一页依赖').press('Enter');
    await expectReadyButton(button(page, '上一页依赖'));
    await expect(group('依赖')).toContainText('依赖第 2 页 · 共 2 条');
    await back.press('Enter');
    await expectReadyButton(next);
    await expect(group('依赖')).toContainText('依赖第 2 页 · 共 2 条');
    await expect(item(0)).toBeVisible();
    await button(page, '展开子节点 10103011').click();
    await single('节点');
    const read = button(page, '读取节点正文');
    const nodes = button(page, /^查看节点 /);
    await expect(nodes).toHaveCount(1);
    await nodes.click();
    await read.click();
    const body = page.getByRole('region', { name: '受保护节点正文' });
    await expect(body).toContainText('10101');
    const prev = button(page, '上一页节点');
    const forward = button(page, '下一页节点');
    await interrupt(page, /\/flows\/\d+\/nodes$/, 'send', 'GET');
    await forward.press('Enter');
    await expectReadyButton(group('节点').getByRole('button', { name: '重试读取' }));
    await expect(body).toHaveCount(0);
    await expect(read).toHaveCount(0);
    await prev.press('Enter');
    await expectReadyButton(forward);
    await forward.press('Enter');
    await expectReadyButton(prev);
    await expect(nodes).toHaveCount(1);
    await expect(nodes).toHaveAttribute('aria-pressed', 'false');
    await nodes.click();
    await read.click();
    await expect(body).toContainText('附件清单');
    await expect(body).not.toContainText('10101');
    await button(page, '返回根节点').click();
    await expect(button(page, '查看节点 10103011')).toBeVisible();
    await expect(body).toHaveCount(0);
    await expect(group('节点')).toContainText('节点第 1 页 · 共 1 条');
  });
}

for (const width of [390, 1280]) {
  test('读取节点和决策正文自动定位，关闭或 Escape 先收起正文并回原按钮 ' + width, async ({ consolePage: page }) => {
    const dialog = await requestDiagnosis(page, '101');
    await page.setViewportSize({ width, height: 740 });
    for (const [label, title] of [
      ['读取决策依据 101030111', '受保护决策依据'],
      ['读取节点正文', '受保护节点正文']
    ]) {
      const read = button(page, label);
      const region = page.getByRole('region', { name: title });
      const heading = region.getByText(title, { exact: true });
      await read.press('Enter');
      await expect(heading).toBeFocused({ timeout: 2500 });
      await expect(heading).toBeInViewport({ ratio: 0.99 });
      await expect(read).toHaveAttribute('aria-expanded', 'true');
      await expect(region.getByRole('button', { name: '关闭正文' })).toBeInViewport({ ratio: 0.99 });
      await expect(region.locator('pre')).toBeInViewport({ ratio: 0.99 });
      await expect(region.locator('pre')).toBeVisible();
      await page.keyboard.press('Escape');
      await expect(region).toHaveCount(0);
      await expect(dialog).toBeVisible();
      await expectReadyButton(read);
      await expect(read).toHaveAttribute('aria-expanded', 'false');
      await read.click();
      await expect(heading).toBeFocused();
      await read.press('Enter');
      await expect(heading).toBeFocused();
      await page.keyboard.press('Tab');
      const close = region.getByRole('button', { name: '关闭正文' });
      await expectReadyButton(close);
      await close.press('Enter');
      await expectReadyButton(read);
      await expect(region).toHaveCount(0);
    }
  });
}

test('决策正文重试后展示内容，等待读取时转向别处不再抢焦点', async ({ consolePage: page }) => {
  const dialog = await requestDiagnosis(page, '101');
  const reader = button(page, /读取决策依据 /);
  const evidence = /\/decisions\/\d+\/evidence$/;
  const body = dialog.getByRole('region', { name: '受保护决策依据' });
  const title = body.getByText('受保护决策依据', { exact: true });
  await interrupt(page, evidence, 'send', 'GET');
  await reader.press('Enter');
  const retry = body.getByRole('button', { name: '重试读取' });
  await expect(retry).toBeInViewport({ ratio: 0.99 });
  await retry.press('Enter');
  await expect(title).toBeFocused();
  await expect(body.locator('pre')).toBeInViewport({ ratio: 0.99 });
  await page.keyboard.press('Escape');
  await expectReadyButton(reader);
  const returnToRoot = button(page, '返回根节点');
  const resume = await holdRead(page, evidence);
  try {
    await reader.press('Enter');
    await expect(title).toBeFocused();
    await returnToRoot.focus();
    await expectReadyButton(returnToRoot);
  } finally {
    await resume();
  }
  await expect(body).toContainText('10106');
  await expectReadyButton(returnToRoot);
  await reader.click();
  await expect(title).toBeFocused();
  await expect(body.locator('pre')).toBeInViewport({ ratio: 0.99 });
});

test('Golden 跨页定位集合来源保留目标，翻页后可确认、取消和重新定位', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/file-parsing/debug');
  const main = page.locator('main');
  const tab = (name: string) => main.getByRole('tab', { name, exact: true });
  await tab('运行记录').click();
  await button(page, '查看运行 6105').click();
  await button(page, '查看执行项 6107').click();
  await tab('原文联动').click();
  const pager = main.getByRole('region', { name: '诊断分页', exact: true });
  await choose(page, pager.getByRole('combobox'), '1 条 / 页');
  await expect(button(page, '下一页诊断')).toBeEnabled();
  await button(page, '选择字段 /fields/code').click();
  await expect(main).toContainText('原页 1 · 720 × 920');
  await tab('执行诊断').click();
  await button(page, '打开 Flow 610701').click();
  await button(page, '查看节点 6107011').click();
  const missing = button(page, '定位来源 10106');
  await missing.click();
  await expect(tab('原文联动')).toHaveAttribute('aria-selected', 'true');
  const lookup = main.getByRole('region', { name: '查找来源 10106' });
  await expect(lookup).toContainText('当前诊断页没有此来源');
  await expect(lookup).toBeInViewport();
  await expect(pager).toBeInViewport();
  await button(page, '取消查找').click();
  await expect(lookup).toBeHidden();
  await expect(main).toContainText('原页 1 · 720 × 920');
  await page.setViewportSize({ width: 390, height: 844 });
  await tab('执行诊断').click();
  await missing.press('Enter');
  await expect(lookup).toBeFocused();
  await button(page, '下一页诊断').click();
  const found = button(page, '定位到来源 10106');
  await expect(found).toBeVisible();
  await expect(found).toBeInViewport();
  await found.click();
  await expect(lookup).toBeHidden();
  await expect(main.getByRole('region', { name: '原文与差异' })).toBeFocused();
  await expect(main).toContainText('原页 2 · 720 × 920');
  await main.getByText('字段、规则与来源', { exact: true }).click();
  await expect(button(page, '选择字段 /fields/department')).toHaveClass(/is-selected/);
});
