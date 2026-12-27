import { expect, type Page } from '@playwright/test';
import { choose, test, openMenu } from './console';

async function clean(page: Page) {
  await openMenu(page, '/platform/file-parsing/tools');
  await page.locator('main').getByRole('button', { name: '调试 builtin.clean@1', exact: true }).click();
  const panel = page.getByRole('dialog', { name: /在线调试：builtin.clean/ });
  const input = panel.getByRole('region', { name: '测试输入', exact: true });
  const button = (name: string) => (name === '执行工具' ? panel : input).getByRole('button', { name, exact: true });
  const mode = panel.getByLabel('测试输入编辑方式');
  const source = input.getByLabel('测试输入 JSON 源码');
  await input.locator('details summary').click();
  return {
    panel,
    input,
    source,
    button,
    schema: mode.getByRole('radio', { name: 'Schema 表单' }),
    structured: mode.getByRole('radio', { name: '结构化 JSON' })
  };
}

test('源码未完成时避免切到旧表单，修正后切换两种编辑方式保留长整数和小数', async ({ consolePage: page }) => {
  const { source, schema, structured, button, input } = await clean(page);
  const head = '{"candidate":{"id":9007199254740993123,"rate":';
  await source.fill(head);
  await expect(button('执行工具')).toBeDisabled();
  await expect(schema).toBeDisabled();
  await expect(source).toHaveValue(head);
  await source.fill(head + '0.1234567890123456789}}');
  await expect(schema).toBeEnabled();
  await schema.check();
  await expect(schema).toBeChecked();
  await structured.check();
  await input.locator('details summary').click();
  await expect(source).toHaveValue(head + '0.1234567890123456789}}');
  await expect(button('执行工具')).toBeEnabled();
});

test('嵌套 JSON 从空对象新增子参数与数组项，逐个删除后仍可键盘编辑并提交', async ({ consolePage: page }) => {
  const { source, input, button, panel } = await clean(page);
  const field = (name: string) => input.getByLabel(name, { exact: true });
  const key = (path: string) => field('测试输入键 ' + path);
  const value = (path: string) => field('测试输入值 ' + path);
  const type = (path: string, name: string) =>
    choose(page, input.getByRole('combobox', { name: '测试输入类型 ' + path, exact: true }), name);
  await button('新增子参数 1').click();
  await expect(key('1.1')).toBeFocused();
  await key('1.1').fill('candidate');
  await type('1.1', '对象');
  await button('新增子参数 1.1').click();
  await key('1.1.1').fill('tags');
  await type('1.1.1', '数组');
  const add = button('新增数组项 1.1.1');
  await add.click();
  await expect(value('1.1.1.1')).toBeFocused();
  await value('1.1.1.1').fill('研发');
  await add.click();
  await value('1.1.1.2').fill('复核');
  await expect(source).toHaveValue('{"candidate":{"tags":["研发","复核"]}}');
  await button('删除测试输入 1.1.1.2').click();
  await expect(value('1.1.1.1')).toHaveValue('研发');
  await expect(value('1.1.1.1')).toBeFocused();
  await button('删除测试输入 1.1.1.1').click();
  await expect(add).toBeFocused();
  await button('删除测试输入 1.1.1').click();
  await expect(button('新增子参数 1.1')).toBeFocused();
  await button('新增子参数 1.1').click();
  await key('1.1.1').fill('title');
  await value('1.1.1').fill('交互样本');
  await expect(source).toHaveValue('{"candidate":{"title":"交互样本"}}');
  const params = panel.getByRole('region', { name: '工具参数', exact: true });
  await params.locator('details summary').click();
  await params.getByLabel('工具参数 JSON 源码').fill('{"rules":{"version":"v1","trim":true}}');
  await button('执行工具').click();
  await expect(panel.getByLabel('工具 JSON 输出')).toContainText('交互样本');
});

test('Schema 表单内修改开放对象的源码，错误时不能沿用旧参数执行，修正后按新规则清理', async ({ consolePage: page }) => {
  const { panel, source, button } = await clean(page);
  await source.fill('{"candidate":{"name":"  原型  "}}');
  const mode = panel.getByLabel('工具参数编辑方式');
  const schema = mode.getByRole('radio', { name: 'Schema 表单' });
  const structured = mode.getByRole('radio', { name: '结构化 JSON' });
  const params = panel.getByRole('region', { name: '工具参数', exact: true });
  await schema.check();
  await params.locator('details summary').click();
  const raw = params.getByLabel('工具参数 JSON 源码');
  const incomplete = '{"rules":{"version":"v1","trim":';
  await raw.fill(incomplete);
  await expect(button('执行工具')).toBeDisabled();
  await expect(structured).toBeDisabled();
  await expect(raw).toHaveValue(incomplete);
  await raw.fill(incomplete + 'true}}');
  await structured.check();
  await params.locator('details summary').click();
  await expect(raw).toHaveValue(incomplete + 'true}}');
  await button('执行工具').click();
  const output = panel.getByLabel('工具 JSON 输出');
  await expect(output).toContainText('"原型"');
  await expect(output).not.toContainText('"  原型  "');
});

test('同名来源分支按完整路径独立收展，返回页签后保留状态，退出回到入口', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/file-parsing/tools');
  const trigger = page.locator('main').getByRole('button', { name: '查看 document.ai-extract@1' });
  await trigger.click();
  const dialog = page.getByRole('dialog');
  const tab = (name: string) => dialog.getByRole('tab', { name, exact: true });
  await tab('输入').click();
  const fields = dialog.getByRole('region', { name: '输入字段' });
  const branch = (action: '展开' | '收起', path: string) =>
    fields.getByRole('button', { name: action + ' ' + path + ' 字段', exact: true });
  const source = 'page.source（分支 3）';
  const root = 'source（分支 3）';
  const refs = fields.getByText('toolDebugArtifactId', { exact: true });
  const count = await refs.count();
  expect(count).toBeGreaterThanOrEqual(2);
  await branch('收起', source).press('Space');
  await expect(refs).toHaveCount(count - 1);
  await expect(branch('展开', source)).toBeFocused();
  await expect(branch('展开', source)).toHaveAttribute('aria-expanded', 'false');
  await expect(branch('收起', root)).toHaveAttribute('aria-expanded', 'true');
  await branch('收起', 'page.source').click();
  await expect(branch('展开', source)).toBeHidden();
  await branch('收起', root).click();
  await tab('输出').click();
  await tab('输入').click();
  await branch('展开', 'page.source').press('Enter');
  await expect(branch('展开', source)).toBeVisible();
  await expect(branch('展开', root)).toBeVisible();
  await branch('展开', source).click();
  await branch('展开', root).click();
  await expect(refs).toHaveCount(count);
  await page.keyboard.press('Escape');
  await expect(trigger).toBeFocused();
});
