import { expect, type Locator, type Page } from '@playwright/test';
import { openMenu, choose, selectMenu, mockClipboard } from './console';

export async function releases(page: Page, status = '已接收') {
  await openMenu(page, '/platform/metadata-releases');
  const main = page.locator('main');
  const history = main.locator('.ant-card').filter({ hasText: '目标安装记录' }).last();
  await expect(history).toContainText(status);
  return { main, history, dialog: page.getByRole('dialog').last() };
}

export async function chooseRevision(page: Page, field: Locator, revision: number) {
  await expect(field).toBeEnabled();
  await field.press('ArrowDown');
  const menu = await selectMenu(page, field);
  await menu.getByTitle(new RegExp('^修订 ' + revision + ' · [0-9]+$')).click();
  await expect(field).toHaveAttribute('aria-expanded', 'false');
}

export async function chooseReleaseType(page: Page, dialog: Locator, type: string) {
  // 后半段资源类型按需渲染，逐项移动后再点击实际选项。
  const field = dialog.getByRole('combobox', { name: '资源类型' });
  await field.press('ArrowDown');
  const option = (await selectMenu(page, field)).getByTitle(type, { exact: true });
  for (let i = 0; i < 25 && !(await option.count()); i++) await field.press('ArrowDown');
  await option.click();
}

export async function pushRelease(
  page: Page,
  type: string,
  name: string,
  code: string,
  revision: number,
  scope: '当前应用' | '当前租户' | '全局'
) {
  const context = await releases(page);
  const { main, dialog } = context;
  await main.getByText('创建跨环境发布').click();
  const select = (name: string, value: string) =>
    choose(page, dialog.getByRole('combobox', { name, exact: true }), value);
  await chooseReleaseType(page, dialog, type);
  if (scope !== '当前应用') await select('资源归属', scope);
  await select('资源', name + ' (' + code + ')');
  await chooseRevision(page, dialog.getByRole('combobox', { name: '已发布版本' }), revision);
  await dialog.getByText('生成发布包并检查依赖').click();
  if (type === '缓存策略') await expect(dialog.getByText(code + ':2', { exact: true })).toBeVisible();
  if (type === '工作流模板') await expect(dialog.getByText('GRAPH:1', { exact: true })).toBeVisible();
  if (type === '文件解析配置') await expect(dialog.getByText('PROFILE:1', { exact: true })).toBeVisible();
  if (type === '合同模板') {
    const contract = dialog.getByRole('row').filter({ hasText: 'CONTRACT_TEMPLATE' });
    for (const dependency of ['SERVICE_DOC / v1@1', '签署主体', '签署人', '印章', 'DOCX_TEXT:1'])
      await expect(contract).toContainText(dependency);
    await expect(dialog.getByRole('row').filter({ hasText: 'DOCUMENT_TEMPLATE' })).toContainText('DOCX_TEXT:1');
  }
  if (type === '文档模板') await expect(dialog.getByText('DOCX_TEXT:1', { exact: true })).toBeVisible();
  if (type.startsWith('消息')) {
    const templateRow = dialog.getByRole('row').filter({ hasText: 'MESSAGE_TEMPLATE' });
    await expect(templateRow).toContainText('站内信通道');
    await expect(templateRow).toContainText('邮件通道');
    if (type === '消息事件规则')
      await expect(dialog.getByRole('row').filter({ hasText: 'MESSAGE_EVENT_RULE' })).toContainText('task-notice@1');
  }
  await select('已登记目标', 'test · demo');
  await dialog.getByText('推送到目标').click();
  await expect(dialog).toContainText('安装 ID：2');
  await dialog.getByText('关闭', { exact: true }).last().click();
  await expect(dialog).toBeHidden();
  return context;
}

export async function bindTarget(page: Page, key: RegExp, label: string) {
  const main = page.locator('main');
  await main.getByRole('button', { name: '修改环境绑定' }).click();
  const selection = main.getByRole('combobox', { name: /待绑定依赖/ });
  await selection.press('ArrowDown');
  await (await selectMenu(page, selection)).getByTitle(key).click();
  await main.getByRole('radio', { name: label, exact: true }).check();
  await main.getByRole('button', { name: '保存绑定修订' }).click();
  await expect(main).toContainText('环境绑定已变更');
  await expect(main.getByRole('button', { name: '重新预检' })).toBeFocused();
}

export async function previewRelease(
  page: Page,
  type: string,
  name: string,
  code: string,
  revision = 1,
  afterPush?: () => Promise<void>,
  scope: '当前应用' | '当前租户' | '全局' = '当前应用'
) {
  const { main, history, dialog } = await pushRelease(page, type, name, code, revision, scope);
  if (afterPush) await afterPush();
  await history.getByText('刷新').click();
  await history.getByRole('row').filter({ hasText: code }).getByText('查看').click();
  if (type.startsWith('消息')) {
    const check = main.getByRole('button', { name: '重新预检' });
    await check.click();
    await expect(main).toContainText('待处理依赖 · 站内信通道');
    await expect(main).toContainText('待处理依赖 · 邮件通道');
    await bindTarget(page, /^message-provider\.inbox\./, 'local-inbox');
    await bindTarget(page, /^message-provider\.email\./, 'SMTP');
    if (scope === '当前租户') {
      await check.click();
      await expect(main).toContainText('待处理依赖 · 目标租户');
      await expect(main.getByRole('button', { name: '开始安装' })).toBeDisabled();
      await bindTarget(page, /^owner:tenant:/, '演示租户');
    }
    await check.click();
  } else if (type === 'Agent 能力') {
    const check = main.getByRole('button', { name: '重新预检' });
    await expect(main.getByRole('button', { name: '开始安装' })).toBeDisabled();
    await check.click();
    await expect(main).toContainText('需要配置环境依赖');
    await expect(main).toContainText('待处理依赖 · 本地执行器');
    await expect(main).toContainText('待处理依赖 · 能力权限 1');
    await bindTarget(page, /^agent\.capability\.executor\./, code);
    await expect(main).toContainText('当前绑定 · 本地执行器');
    const details = main.getByText('查看绑定详情', { exact: true });
    const desktop = page.viewportSize()!;
    await page.setViewportSize({ width: 360, height: 780 });
    await details.click();
    const key = main.getByText(/^agent\.capability\.executor\.[a-f0-9]{64}$/);
    await expect(key).toBeVisible();
    const table = main.locator('table').filter({ has: page.getByText('查看绑定详情', { exact: true }) });
    const header = table.locator('th').filter({ hasText: '目标版本' });
    const width = await header.evaluate((cell) => {
      const style = getComputedStyle(cell);
      const padding = parseFloat(style.paddingInlineStart) + parseFloat(style.paddingInlineEnd);
      return (cell.clientWidth - padding) / parseFloat(style.fontSize);
    });
    expect(width).toBeGreaterThanOrEqual(4);
    expect(await table.evaluate((element) => element.getBoundingClientRect().right <= innerWidth)).toBe(true);
    const copy = await mockClipboard(page);
    await copy(main, '复制依赖标识', await key.innerText());
    await details.click();
    await page.setViewportSize(desktop);
    await check.click();
    await expect(main).toContainText('需要配置环境依赖');
    await expect(main.getByRole('button', { name: '开始安装' })).toBeDisabled();
    const modify = main.getByRole('button', { name: '修改环境绑定' });
    await modify.click();
    const permission = main.getByRole('radio', { name: 'document:template:read' });
    await permission.check();
    await main.getByRole('button', { name: '取消', exact: true }).click();
    await expect(modify).toBeFocused();
    await modify.click();
    await expect(permission).not.toBeChecked();
    await permission.check();
    await main.getByRole('button', { name: '保存绑定修订' }).click();
    await expect(main).toContainText('当前绑定 · 能力权限 1');
    await check.click();
  } else if (type === '沙箱供应商路由') {
    const check = main.getByRole('button', { name: '重新预检' });
    await expect(main.getByRole('button', { name: '开始安装' })).toBeDisabled();
    await check.click();
    await expect(main).toContainText('需要配置环境依赖');
    await expect(main).toContainText('此依赖尚未绑定，请选择目标资源并保存绑定修订。');
    await bindTarget(page, /^sandbox\.route\.configuration\./, 'local / 1');
    await expect(main.getByRole('row').filter({ hasText: '目标版本' })).toContainText('local / 1');
    await expect(check).toBeFocused();
    await check.click();
  } else await main.getByText('保存并检查', { exact: true }).click();
  await main.getByText('开始安装', { exact: true }).click();
  await main.getByRole('tab', { name: '正式应用' }).click();
  await main.getByText('预览正式应用').click();
  return { main, dialog };
}
