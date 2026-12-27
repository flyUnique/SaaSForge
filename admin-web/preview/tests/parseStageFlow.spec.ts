import { expect, type Page } from '@playwright/test';
import { test, choose, openMenu } from './console';
import { interrupt } from './mockTransport';

async function editFlow(page: Page, narrow: boolean) {
  if (narrow) {
    await page.setViewportSize({ width: 657, height: 989 });
    await page.getByRole('button', { name: '打开导航' }).click();
  }
  await openMenu(page, '/platform/file-parsing/profiles');
  const rows = narrow
    ? page.getByRole('region', { name: '解析配置列表' }).getByRole('listitem')
    : page.locator('main tr[data-row-key]');
  const edit = rows.filter({ hasText: '批量文档解析' }).getByRole('button', { name: '编辑', exact: true });
  const drawer = page.getByRole('dialog', { name: /编辑解析配置/ });
  const stageTab = drawer.getByRole('tab', { name: '阶段处理' });
  const open = drawer.getByRole('button', { name: '编排输入校验 Flow' });
  const flow = page.getByRole('dialog', { name: /Flow 编排 · 输入校验/ });
  const button = (name: string) => flow.getByRole('button', { name, exact: true });
  const preview = button('预览 Tool Flow');
  await edit.click();
  await drawer.getByRole('button', { name: '创建草稿' }).click();
  await expect(drawer).toContainText('草稿 v2');
  await stageTab.click();
  await choose(page, drawer.getByRole('combobox', { name: '处理器', exact: true }), 'flow.input-validate@1');
  await open.click();
  await expect(flow).toBeVisible();
  return { edit, drawer, stageTab, open, flow, button, preview };
}

test('窄屏节点库收起回到画布，预览主动展示成功与错误，重试清除错误', async ({ consolePage: page }) => {
  const { flow, button, preview, open, drawer, edit } = await editFlow(page, true);
  const library = flow.getByRole('region', { name: 'Flow 节点库' });
  const panel = (name: string) => flow.getByRole('radio', { name });
  await expect(panel('画布')).toBeChecked();
  await button('展开节点库').click();
  await expect(library).toBeVisible();
  await expect(panel('节点库')).toBeChecked();
  await button('收起节点库').click();
  await expect(library).toBeHidden();
  await expect(panel('画布')).toBeChecked();
  await preview.click();
  await expect(panel('属性')).toBeChecked();
  const result = flow.getByRole('region', { name: 'Flow 预览结果' });
  await expect(result).toBeFocused();
  await expect(result).toBeInViewport();
  await expect(result).toContainText('编译预览通过');
  await flow.getByText('节点库', { exact: true }).click();
  await expect(button('收起节点库')).toBeVisible();
  await interrupt(page, /\/tool-flows\/INPUT_VALIDATE\/preview$/, 'send');
  await preview.click();
  await expect(result).toContainText('网络异常');
  await expect(result).not.toContainText('编译预览通过');
  await expect(panel('属性')).toBeChecked();
  await expect(result).toBeFocused();
  await preview.click();
  await expect(result).toContainText('编译预览通过');
  await expect(result).not.toContainText('网络异常');
  await result.press('Escape');
  await expect(flow).toBeHidden();
  await expect(open).toBeFocused();
  await drawer.getByRole('button', { name: '取消' }).click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(edit).toBeFocused();
});

test('桌面添加节点、重复 ID 阻止完成并清除旧预览，返回再保存定位错误，撤销与重做后完成', async ({
  consolePage: page
}) => {
  const { flow, button, preview, drawer, open } = await editFlow(page, false);
  const library = flow.getByRole('region', { name: 'Flow 节点库' });
  await expect(library).toBeVisible();
  await button('收起节点库').click();
  await expect(library).toBeHidden();
  await button('展开节点库').click();
  await expect(library).toBeVisible();
  const add = button('添加节点');
  await add.click();
  const search = flow.getByRole('searchbox', { name: '搜索可添加的 Flow 节点' });
  await search.fill('没有的节点');
  await expect(flow).toContainText('没有匹配的节点或已加载工具');
  await search.press('Escape');
  await expect(add).toBeFocused();
  await add.click();
  await button('选择 SEQUENCE 节点').click();
  const id = flow.getByRole('textbox', { name: '节点 ID' });
  await expect(id).toHaveValue('sequence_1');
  await preview.click();
  await expect(flow).toContainText('编译预览通过');
  await id.fill('root');
  await expect(preview).toBeDisabled();
  await expect(flow).not.toContainText('编译预览通过');
  await button('完成编排').click();
  await expect(flow).toContainText('节点 ID 重复');
  await expect(id).toBeFocused();
  await button('检查问题').click();
  await button('定位问题 节点 ID 重复：root').click();
  await expect(id).toBeFocused();
  await button('返回配置').click();
  await expect(open).toBeFocused();
  await drawer.getByRole('button', { name: '保存草稿' }).click();
  await expect(flow).toBeVisible();
  await expect(id).toHaveValue('root');
  await id.fill('step_review');
  await button('撤销').click();
  await expect(id).toHaveValue('root');
  await button('重做').click();
  await expect(id).toHaveValue('step_review');
  await button('完成编排').click();
  await expect(flow).toBeHidden();
  await expect(drawer).toContainText('2 个节点');
});
