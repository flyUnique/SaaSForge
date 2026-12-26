import { expect, type Page } from '@playwright/test';
import { openMenu, test } from './console';

async function templates(page: Page) {
  await openMenu(page, '/platform/contracts');
  const main = page.locator('main');
  const button = (name: string) => main.getByRole('button', { name, exact: true });
  const confirm = (title: string) => page.getByRole('dialog').filter({ hasText: title });
  const drawer = page.getByRole('dialog', { name: /版本管理/ });
  const editor = page.getByRole('dialog', { name: /版本工作区/ });
  const submit = () => page.getByRole('dialog').getByText('确定', { exact: true }).click();
  await expect(button('管理版本 服务协议')).toBeVisible();
  return { main, button, confirm, drawer, editor, submit };
}

test('模板编辑可继续或放弃，停用时隐藏调试，保留历史的模板删除失败后可重新启用', async ({ consolePage: page }) => {
  const { main, button, confirm, submit } = await templates(page);
  const edit = page.getByRole('dialog', { name: '编辑合同模板' });
  await button('编辑模板 服务协议').click();
  await expect(edit.getByLabel('模板编码')).toBeDisabled();
  const name = edit.getByLabel('模板名称');
  await name.fill('未保存版本');
  const discard = confirm('放弃未保存的修改');
  await edit.getByText('取消', { exact: true }).click();
  await discard.getByText('继续编辑').click();
  await expect(name).toHaveValue('未保存版本');
  await edit.getByText('取消', { exact: true }).click();
  await discard.getByText('放弃修改', { exact: true }).click();
  await expect(edit).toBeHidden();
  await button('编辑模板 服务协议').click();
  await expect(name).toHaveValue('服务协议');
  await name.fill(' 新版协议 ');
  await submit();
  await expect(
    main.locator('tr').filter({ hasText: '新版协议' }).getByText('新版协议', { exact: true })
  ).toHaveJSProperty('textContent', '新版协议');
  await button('停用模板 新版协议').click();
  const disable = confirm('确认停用合同模板');
  await disable.getByText('取消', { exact: true }).click();
  await expect(button('调试签署 新版协议')).toBeVisible();
  await button('停用模板 新版协议').click();
  await disable.getByText('停用', { exact: true }).click();
  await expect(button('调试签署 新版协议')).toHaveCount(0);
  await button('删除模板 新版协议').click();
  const remove = confirm('确认删除停用合同模板');
  await remove.getByText('删除模板', { exact: true }).click();
  await expect(remove).toContainText(/实例引用|已有发布版本/);
  await remove.getByText('取消', { exact: true }).click();
  await button('启用模板 新版协议').click();
  await confirm('确认启用合同模板').getByText('启用', { exact: true }).click();
  await expect(button('调试签署 新版协议')).toBeVisible();
});

test('新增模板发现重复编码后原地改正，未发布模板停用后删除可取消、确认并复用其编码', async ({ consolePage: page }) => {
  const { main, button, confirm, submit } = await templates(page);
  const form = page.getByRole('dialog', { name: '新增合同模板' });
  const add = async (code: string) => {
    await main.getByText('新增模板', { exact: true }).click();
    await form.getByLabel('模板编码').fill(code);
    await form.getByLabel('模板名称').fill('测试授权协议');
    await form.getByLabel('业务场景').fill('LEGAL');
    await submit();
  };
  await add(' service ');
  await expect(form).toContainText('模板编码已存在');
  await form.getByLabel('模板编码').fill('a-');
  await submit();
  await expect(form).toContainText('3');
  await expect(form.getByLabel('模板名称')).toHaveValue('测试授权协议');
  await form.getByLabel('模板编码').fill('legal_test');
  await submit();
  const row = main.locator('tr[data-row-key]').filter({ hasText: '测试授权协议' });
  await expect(row).toContainText('LEGAL_TEST');
  await button('管理版本 测试授权协议').click();
  await page.getByText('新建草稿版本', { exact: true }).click();
  await page.getByRole('button', { name: '关闭版本工作区' }).click();
  await button('停用模板 测试授权协议').click();
  await confirm('确认停用合同模板').getByText('停用', { exact: true }).click();
  await button('启用模板 测试授权协议').click();
  await confirm('确认启用合同模板').getByText('启用', { exact: true }).click();
  await expect(row).toContainText('草稿');
  await expect(button('调试签署 测试授权协议')).toHaveCount(0);
  await button('停用模板 测试授权协议').click();
  await confirm('确认停用合同模板').getByText('停用', { exact: true }).click();
  const remove = confirm('确认删除停用合同模板');
  await button('删除模板 测试授权协议').click();
  await remove.getByText('取消', { exact: true }).click();
  await expect(row).toBeVisible();
  await button('删除模板 测试授权协议').click();
  await remove.getByText('删除模板', { exact: true }).click();
  await expect(row).toHaveCount(0);
  await add('legal_test');
  await expect(row).toHaveCount(1);
  await button('管理版本 测试授权协议').click();
  await expect(page.getByRole('dialog', { name: /版本管理/ }).locator('tr[data-row-key]')).toHaveCount(0);
});

test('新草稿沿用当前发布配置，不采纳未发布的期限和模式。取消再删除旧草稿不影响发布版', async ({
  consolePage: page
}) => {
  const { button, drawer, editor, confirm } = await templates(page);
  await button('管理版本 服务协议').click();
  await drawer.getByRole('button', { name: '编辑版本 2', exact: true }).click();
  const days = editor.getByLabel('签署期限（天）');
  await days.fill('15');
  await editor.getByText('并行签署', { exact: true }).click();
  await editor.getByRole('tab', { name: '签署版面' }).click();
  await editor.getByText('刷新 PDF 预览', { exact: true }).click();
  await expect(editor.getByRole('button', { name: /签署区 OUR_SEAL$/ })).toBeVisible();
  await editor.getByText('保存草稿', { exact: true }).click();
  await expect(editor.getByRole('button', { name: '后端校验' })).toBeEnabled();
  await editor.getByText('返回版本列表', { exact: true }).click();
  await drawer.getByText('新建草稿版本', { exact: true }).click();
  await expect(days).toHaveValue('7');
  await expect(editor.getByRole('radio', { name: '顺序签署' })).toBeChecked();
  await editor.getByText('返回版本列表', { exact: true }).click();
  const drop = drawer.getByRole('button', { name: '删除草稿版本 服务协议修订' });
  await drop.click();
  const modal = confirm('确认删除草稿版本');
  await modal.getByText('取消', { exact: true }).click();
  await expect(drop).toBeVisible();
  await drop.click();
  await modal.getByText('删除草稿', { exact: true }).click();
  await expect(drop).toHaveCount(0);
  await expect(drawer.locator('tr[data-row-key]').filter({ hasText: '标准服务协议' })).toContainText('已发布');
  await expect(drawer.locator('tr[data-row-key]').filter({ hasText: 'v3' })).toContainText('草稿');
  await drawer.getByRole('button', { name: '查看版本 1', exact: true }).click();
  await expect(editor).toContainText('已发布版本只读');
  const toggle = editor.getByRole('button', { name: '查看签署区域 JSON' });
  const source = editor.getByLabel('签署区域 JSON', { exact: true });
  await toggle.click();
  await expect(source).toHaveJSProperty('readOnly', true);
  expect(JSON.parse(await source.inputValue())[0].fieldKey).toBe('OUR_SEAL');
  await toggle.click();
  await expect(source).toBeHidden();
  await editor.getByRole('button', { name: '刷新 PDF 预览' }).click();
  const signature = editor.getByRole('button', { name: /签署区 OUR_SEAL$/ });
  await expect(signature).toBeVisible();
  await signature.click();
  await expect(editor.getByRole('button', { name: '新增坐标签署区' })).toBeDisabled();
  await expect(editor.getByRole('button', { name: '保存草稿' })).toHaveCount(0);
});
