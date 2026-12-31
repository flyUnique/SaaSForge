import { expect, type Locator, type Page } from '@playwright/test';
import { choose, expectChoiceTitle, openMenu, switchTenant, test, watchDrawerExit } from './console';
import { interrupt } from './mockTransport';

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

async function placeFirstSigners(page: Page, editor: Locator) {
  await editor.getByRole('tab', { name: '签署版面' }).click();
  await editor.getByRole('button', { name: '刷新 PDF 预览' }).click();
  const add = editor.getByRole('button', { name: '新增坐标签署区' });
  await add.click();
  await add.click();
  await choose(page, editor.getByRole('combobox', { name: '签署角色', exact: true }), '客户方');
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
  async function checkHistory(active: boolean) {
    const trigger = button('版本历史');
    await trigger.click();
    const history = page.getByRole('dialog', { name: /合同模板版本/ });
    const rows = history.locator('.metadata-version-list li');
    await expect(rows).toHaveCount(2);
    await expect(rows.filter({ hasText: '当前生效' })).toHaveCount(active ? 1 : 0);
    await expect(rows.last()).toContainText('已发布');
    await expect(rows.first()).toContainText('草稿');
    await expect(history.getByText('文档修订', { exact: true })).toBeVisible();
    await expect(history.getByRole('button', { name: '发布', exact: true })).toBeDisabled();
    if (active) {
      await history.getByRole('checkbox', { name: '选择版本 2 参与比较' }).check();
      await history.getByRole('checkbox', { name: '选择版本 1 参与比较' }).check();
      await history.getByRole('button', { name: '比较所选版本' }).click();
      const diff = history.getByRole('region', { name: '版本差异' });
      await expect(diff.locator('tr[data-row-key]')).toHaveCount(1);
      await expect(diff.getByRole('row', { name: '版本名称 标准服务协议 服务协议修订' })).toBeVisible();
    }
    await page.keyboard.press('Escape');
    await expect(history).toBeHidden();
    await expect(trigger).toBeFocused();
  }
  await checkHistory(false);
  await button('删除模板 新版协议').click();
  const remove = confirm('确认删除停用合同模板');
  await remove.getByText('删除模板', { exact: true }).click();
  await expect(remove).toContainText(/实例引用|已有发布版本/);
  await remove.getByText('取消', { exact: true }).click();
  await button('启用模板 新版协议').click();
  await confirm('确认启用合同模板').getByText('启用', { exact: true }).click();
  await expect(button('调试签署 新版协议')).toBeVisible();
  await checkHistory(true);
});

test('从合同历史发布校验通过的修订，取消恢复后再确认，版本管理同步显示生效版本', async ({ consolePage: page }) => {
  const { button, drawer, editor } = await templates(page);
  await button('管理版本 服务协议').click();
  await drawer.getByRole('button', { name: '编辑版本 2', exact: true }).click();
  await editor.getByRole('tab', { name: '签署版面' }).click();
  await editor.getByText('刷新 PDF 预览', { exact: true }).click();
  await expect(editor.getByRole('button', { name: /签署区 OUR_SEAL$/ })).toBeVisible();
  await editor.getByRole('button', { name: '保存草稿' }).click();
  await editor.getByRole('button', { name: '后端校验' }).click();
  await expect(editor.getByRole('button', { name: '发布版本' })).toBeEnabled();
  await editor.getByRole('button', { name: '关闭版本工作区' }).click();
  await expect(editor).toBeHidden();
  const trigger = button('版本历史');
  await trigger.click();
  const history = page.getByRole('dialog', { name: /合同模板版本/ });
  const old = history.getByRole('button', { name: '查看版本 1' });
  const current = history.getByRole('button', { name: '查看版本 2' });
  await expect(current).toContainText('校验通过');
  await expect(old).toContainText('当前生效');
  const publish = history.getByRole('button', { name: '发布', exact: true });
  const restore = history.getByRole('button', { name: '恢复生效' });
  await expect(restore).toBeDisabled();
  await publish.click();
  const confirmation = page.getByRole('dialog', { name: '确认发布' });
  await confirmation.getByLabel('操作原因').fill('核对服务协议修订');
  await confirmation.getByRole('button', { name: '确认发布' }).click();
  await expect(confirmation).toBeHidden();
  await expect(current).toContainText('当前生效');
  await expect(current).toBeFocused();
  await expect(old).toContainText('已退役');
  await old.click();
  await expect(publish).toBeDisabled();
  await restore.click();
  const revert = page.getByRole('dialog', { name: '确认恢复生效' });
  const confirm = revert.getByRole('button', { name: '确认恢复生效' });
  await expect(confirm).toBeDisabled();
  await revert.getByRole('button', { name: '取消' }).click();
  await expect(revert).toBeHidden();
  await expect(restore).toBeFocused();
  await expect(current).toContainText('当前生效');
  await restore.click();
  await revert.getByLabel('操作原因').fill('恢复首版服务协议');
  await confirm.click();
  await expect(revert).toBeHidden();
  await expect(current).toContainText('已退役');
  await expect(old).toContainText('当前生效');
  await expect(old).toBeFocused();
  await expect(restore).toBeDisabled();
  await page.keyboard.press('Escape');
  await expect(trigger).toBeFocused();
  await button('管理版本 服务协议').click();
  const versions = drawer.locator('tr[data-row-key]');
  await expect(versions.filter({ hasText: '标准服务协议' })).toContainText('已发布');
  await expect(versions.filter({ hasText: '服务协议修订' })).toContainText('已退役');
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
  await expectChoiceTitle(editor, '签署模式', 'radiogroup');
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

async function contentDraft(page: Page) {
  const { button, drawer, editor } = await templates(page);
  await button('管理版本 服务协议').click();
  await drawer.getByText('新建草稿版本', { exact: true }).click();
  const content = editor.getByRole('tab', { name: '变量与样例' });
  await content.click();
  const edit = (name: string) => editor.getByLabel(name, { exact: true });
  const act = (name: string) => editor.getByRole('button', { name, exact: true });
  const mode = editor.getByRole('checkbox', { name: '高级 JSON 模式' });
  async function rename(label: string, key: string) {
    const input = edit(label);
    await input.selectText();
    await input.pressSequentially(key);
    await expect(input).toBeFocused({ timeout: 2500 });
    await expect(input).toHaveValue(key);
  }
  async function reopen() {
    await editor.getByRole('tab', { name: '签署版面' }).click();
    await act('刷新 PDF 预览').click();
    await expect(act('签署区 OUR_SEAL').or(act('最终签署区 OUR_SEAL'))).toBeVisible();
    await act('保存草稿').click();
    await expect(act('后端校验')).toBeEnabled();
    await act('返回版本列表').click();
    await drawer.getByRole('button', { name: '编辑版本 3', exact: true }).click();
    await content.click();
  }
  return { editor, edit, act, mode, rename, reopen };
}

test('窄屏增删业务变量和签署角色可继续键盘编辑，不会跳到其他组或触发连删', async ({ consolePage: page }) => {
  const { editor, edit, act } = await contentDraft(page);
  await page.setViewportSize({ width: 390, height: 740 });
  for (const [field, add] of [
    ['变量', '新增变量'],
    ['角色', '新增签署角色']
  ] as const) {
    const id = (number: number) => edit(field + ' ' + number + ' 标识');
    const remove = async (number: number) => {
      const card = editor
        .locator('.ant-card-small')
        .filter({ has: page.getByLabel(field + ' ' + number + ' 标识', { exact: true }) })
        .last();
      await card.getByRole('button', { name: '删除', exact: true }).press('Enter');
    };
    const original = await id(1).inputValue();
    await act(add).press('Enter');
    await expect(id(2)).toBeFocused();
    await expect(id(2)).toBeInViewport({ ratio: 0.99 });
    await act(add).click();
    await expect(id(3)).toBeFocused();
    const last = await id(3).inputValue();
    await remove(2);
    await expect(id(2)).toHaveValue(last);
    await expect(id(2)).toBeFocused();
    await remove(2);
    await expect(id(1)).toHaveValue(original);
    await expect(id(1)).toBeFocused();
    await remove(1);
    await expect(act(add)).toBeFocused();
    await expect(act(add)).toBeInViewport({ ratio: 0.99 });
  }
});

test('长角色名称和顺序操作在窄屏分行显示，移动后焦点跟随原角色', async ({ consolePage: page }) => {
  const { editor, edit, act } = await contentDraft(page);
  await page.setViewportSize({ width: 390, height: 740 });
  await act('新增签署角色').click();
  const name = '合同签署代理机构LongCompanyNameWithoutSpaces0123456789';
  await edit('SIGNER_2 角色名称').fill(name);
  await expect(editor.getByText(name, { exact: true })).toBeVisible();
  async function stacked() {
    const label = editor.locator('.ant-card-head-wrapper').filter({ hasText: name });
    const rect = await label.evaluate((el) => {
      const heading = el.querySelector('.ant-card-head-title')!;
      const actions = el.querySelector('.ant-card-extra')!;
      return {
        overflow: heading.scrollWidth - heading.clientWidth,
        bottom: heading.getBoundingClientRect().bottom,
        top: actions.getBoundingClientRect().top
      };
    });
    expect(rect.overflow).toBeLessThanOrEqual(1);
    expect(rect.bottom).toBeLessThanOrEqual(rect.top);
  }
  await stacked();
  await act('上移').last().press('Enter');
  await expect(act('上移').first()).toBeFocused();
  await expect(edit('角色 1 标识')).toHaveValue('SIGNER_2');
  await stacked();
});

test('逐字输入业务变量名称和说明保留单词之间的空格，重开后与预览样例一致', async ({ consolePage: page }) => {
  const { edit, rename, reopen } = await contentDraft(page);
  await rename('customerName 显示名称', 'Customer Name');
  await rename('customerName 说明', 'Customer name in PDF');
  await expect(edit('customerName 样例值')).toHaveValue('演示企业');
  await reopen();
  await expect(edit('customerName 显示名称')).toHaveValue('Customer Name');
  await expect(edit('customerName 说明')).toHaveValue('Customer name in PDF');
  await expect(edit('customerName 样例值')).toHaveValue('演示企业');
});

test('整数样例不自动取整，从其他标签保存回到出错位置，保留零和负数', async ({ consolePage: page }) => {
  const { editor, edit, act, mode, reopen } = await contentDraft(page);
  await act('新增变量').click();
  await choose(page, editor.getByRole('combobox', { name: 'variable2 类型', exact: true }), '整数');
  const sample = editor.getByRole('spinbutton', { name: 'variable2 样例值' });
  await sample.fill('12.7');
  await sample.press('Tab');
  await expect(sample).toHaveValue('12.7');
  await page.setViewportSize({ width: 390, height: 740 });
  await editor.getByRole('tab', { name: '基础配置' }).click();
  await act('保存草稿').click();
  await expect(sample).toBeFocused();
  await expect(sample).toBeInViewport({ ratio: 1 });
  await expect(sample).toHaveAccessibleDescription(/样例数据必须是整数/);
  await sample.fill('0');
  await expect(sample).not.toHaveAttribute('aria-invalid', 'true');
  await mode.check();
  await expect(edit('校验样例 JSON')).toHaveValue(/"variable2": 0/);
  await mode.uncheck();
  await sample.fill('-7');
  await page.setViewportSize({ width: 1280, height: 800 });
  await reopen();
  await expect(sample).toHaveValue('-7');
});

test('清空可选样例后移除字段，设为必填时阻止预览，改回可选后能保存', async ({ consolePage: page }) => {
  const { editor, edit, act, mode, reopen } = await contentDraft(page);
  await act('新增变量').click();
  await choose(page, editor.getByRole('combobox', { name: 'variable2 类型', exact: true }), '数字');
  const sample = editor.getByRole('spinbutton', { name: 'variable2 样例值' });
  await sample.fill('0.15');
  await sample.clear();
  await mode.check();
  expect(JSON.parse(await edit('校验样例 JSON').inputValue())).toEqual({ customerName: '演示企业' });
  await mode.uncheck();
  const required = editor.getByRole('checkbox', { name: '必填', exact: true }).last();
  await required.check();
  await editor.getByRole('tab', { name: '签署版面' }).click();
  await act('刷新 PDF 预览').click();
  await expect(sample).toBeFocused();
  await expect(sample).toHaveAccessibleDescription(/必填变量缺少样例数据/);
  await required.uncheck();
  await reopen();
  await expect(sample).toHaveValue('');
  await mode.check();
  expect(JSON.parse(await edit('校验样例 JSON').inputValue())).not.toHaveProperty('variable2');
});

test('数字样例超出可序列化精度时保留原文，切换类型仍可清空不兼容的样例', async ({ consolePage: page }) => {
  const { editor, edit, act, mode } = await contentDraft(page);
  await act('新增变量').click();
  await choose(page, editor.getByRole('combobox', { name: 'variable2 类型', exact: true }), '数字');
  const sample = editor.getByRole('spinbutton', { name: 'variable2 样例值' });
  await sample.fill('0.1234567890123456789');
  await sample.press('Tab');
  await expect(sample).toHaveValue('0.1234567890123456789');
  await act('保存草稿').click();
  await expect(sample).toBeFocused();
  await expect(sample).toHaveAccessibleDescription(/精度/);
  await sample.fill('1.25');
  await choose(page, editor.getByRole('combobox', { name: 'variable2 类型', exact: true }), '是/否');
  const choice = editor.getByRole('combobox', { name: 'variable2 样例值' });
  await expect(choice).toHaveAttribute('aria-invalid', 'true');
  await act('清空 variable2 样例值').click();
  await expect(choice).toBeFocused();
  await choose(page, choice, '否');
  await mode.check();
  expect(JSON.parse(await edit('校验样例 JSON').inputValue()).variable2).toBe(false);
});

test('数字样例逐字录入和键盘步进同步到 JSON，错误样例从基础配置回到高级编辑框', async ({ consolePage: page }) => {
  const { editor, edit, act, mode } = await contentDraft(page);
  await act('新增变量').click();
  await choose(page, editor.getByRole('combobox', { name: 'variable2 类型', exact: true }), '数字');
  const sample = editor.getByRole('spinbutton', { name: 'variable2 样例值' });
  await sample.pressSequentially('-1.25');
  await sample.press('ArrowUp');
  await expect(sample).toHaveValue('-0.25');
  await mode.check();
  const json = edit('校验样例 JSON');
  expect(JSON.parse(await json.inputValue()).variable2).toBe(-0.25);
  await json.fill('{"customerName":"演示企业","variable2":"1"}');
  await editor.getByRole('tab', { name: '基础配置' }).click();
  await act('保存草稿').click();
  await expect(json).toBeFocused();
  await expect(json).toHaveAttribute('aria-invalid', 'true');
  await json.fill('{"customerName":"演示企业","variable2":1}');
  await mode.uncheck();
  await expect(sample).toHaveValue('1');
  await sample.fill('12x');
  await sample.press('Tab');
  await expect(sample).toHaveValue('12x');
  await act('保存草稿').click();
  await expect(sample).toBeFocused();
});

test('业务变量连续键入不失焦，改名保留样例，重复标识修正后保存并重开', async ({ consolePage: page }) => {
  const { editor, edit, act, mode, rename, reopen } = await contentDraft(page);
  await act('新增变量').click();
  const key = edit('变量 2 标识');
  await rename('变量 2 标识', 'orderCode');
  await expect(edit('变量 1 标识')).toHaveValue('customerName');
  await expect(edit('customerName 样例值')).toHaveValue('演示企业');
  await edit('orderCode 样例值').fill('XYZ2026');
  await key.fill('customerName');
  await expect(editor).toContainText('变量标识 customerName 已存在');
  await editor.getByRole('tab', { name: '基础配置' }).click();
  await act('保存草稿').click();
  await expect(key).toBeFocused({ timeout: 3000 });
  await expect(key).toHaveValue('customerName');
  await expect(key).toHaveAttribute('aria-invalid', 'true');
  await expect(mode).toBeDisabled();
  await expect(act('后端校验')).toBeDisabled();
  await act('返回版本列表').click();
  await page.getByRole('button', { name: '继续编辑' }).click();
  await expect(key).toHaveValue('customerName');
  await rename('变量 2 标识', 'customerNameExtra');
  await key.clear();
  await key.pressSequentially('orderNumber');
  await expect(editor).not.toContainText('变量标识 customerName 已存在');
  await expect(edit('orderNumber 样例值')).toHaveValue('XYZ2026');
  await mode.check();
  const sample = JSON.parse(await edit('校验样例 JSON').inputValue());
  expect(sample).toEqual({ customerName: '演示企业', orderNumber: 'XYZ2026' });
  await mode.uncheck();
  await reopen();
  await expect(edit('变量 2 标识')).toHaveValue('orderNumber');
  await expect(edit('orderNumber 样例值')).toHaveValue('XYZ2026');
});

test('签署角色改名、下移再上移后顺序连续，签署区始终引用原角色，删除新角色可保存重开', async ({
  consolePage: page
}) => {
  const { editor, edit, act, mode, rename, reopen } = await contentDraft(page);
  await editor.getByRole('tab', { name: '签署版面' }).click();
  await act('刷新 PDF 预览').click();
  await act('签署区 OUR_SEAL').or(act('最终签署区 OUR_SEAL')).click();
  await choose(page, editor.getByRole('combobox', { name: '签署用途' }), '合同签署章');
  await editor.getByRole('tab', { name: '变量与样例' }).click();
  await rename('角色 1 标识', 'ISSUER');
  await act('新增签署角色').click();
  await expect(edit('角色 2 标识')).toHaveValue('SIGNER_2');
  await edit('角色 2 标识').fill('ISSUER');
  await editor.getByRole('tab', { name: '签署版面' }).click();
  await expect(edit('角色 2 标识')).toBeFocused({ timeout: 3000 });
  await expect(editor).toContainText('角色标识 ISSUER 已存在');
  await rename('角色 2 标识', 'SIGNER_2');
  await expect(act('上移').first()).toBeDisabled();
  await expect(act('下移').last()).toBeDisabled();
  await act('下移').first().click();
  await expect(act('下移').last()).toBeFocused({ timeout: 2300 });
  await expect(act('下移').last()).toBeInViewport({ ratio: 1 });
  await page.keyboard.press('Enter');
  await expect(edit('角色 2 标识')).toHaveValue('ISSUER');
  await mode.check();
  const roles = JSON.parse(await edit('签署角色定义 JSON').inputValue());
  expect(roles).toEqual([
    expect.objectContaining({ signerKey: 'SIGNER_2', signOrder: 1 }),
    expect.objectContaining({ signerKey: 'ISSUER', signOrder: 2 })
  ]);
  expect(JSON.parse(await edit('签署区域定义 JSON').inputValue())[0]).toMatchObject({
    signerKey: 'ISSUER',
    sealPurpose: 'CONTRACT_SEAL'
  });
  await mode.uncheck();
  await act('上移').last().click();
  await expect(act('上移').first()).toBeFocused();
  await expect(act('上移').first()).toBeInViewport({ ratio: 1 });
  await expect(edit('角色 1 标识')).toHaveValue('ISSUER');
  await edit('角色 2 标识').fill('ISSUER');
  await expect(mode).toBeDisabled();
  await editor
    .locator('.ant-card-small')
    .filter({ has: page.getByLabel('角色 2 标识', { exact: true }) })
    .last()
    .getByText('删除', { exact: true })
    .click();
  await expect(edit('角色 2 标识')).toBeHidden();
  await expect(mode).toBeEnabled();
  await reopen();
  await mode.check();
  expect(JSON.parse(await edit('签署角色定义 JSON').inputValue())).toEqual([
    expect.objectContaining({ signerKey: 'ISSUER', signOrder: 1 })
  ]);
  expect(JSON.parse(await edit('签署区域定义 JSON').inputValue())[0]).toMatchObject({
    signerKey: 'ISSUER',
    sealPurpose: 'CONTRACT_SEAL'
  });
});

for (const kind of ['复制草稿', '新模板首版']) {
  test(kind + '取消主体后回焦主体，恢复默认签署配置后可保存并从目录重新读回', async ({ consolePage: page }) => {
    const { main, button, submit, drawer, editor } = await templates(page);
    const fresh = kind === '新模板首版';
    if (fresh) {
      await main.getByText('新增模板', { exact: true }).click();
      const form = page.getByRole('dialog', { name: '新增合同模板' });
      await form.getByLabel('模板编码').fill('CHOICES');
      await form.getByLabel('模板名称').fill('首版签署测试');
      await form.getByLabel('业务场景').fill('LEGAL');
      await submit();
    }
    const manage = button(fresh ? '管理版本 首版签署测试' : '管理版本 服务协议');
    await manage.click();
    await drawer.getByText('新建草稿版本', { exact: true }).click();
    const entity = editor.getByRole('checkbox', { name: '示例技术有限公司', exact: true });
    const primary = editor.getByRole('radio', { name: '示例技术有限公司' });
    const save = editor.getByRole('button', { name: '保存草稿' });
    await expect(entity).toBeChecked();
    await expectChoiceTitle(editor, '允许的签署主体', 'group');
    await expectChoiceTitle(editor, '默认签署主体', 'radiogroup');
    await entity.click();
    await expect(entity).not.toBeChecked();
    await editor.getByRole('tab', { name: '签署版面' }).click();
    await save.click();
    await expect(editor).toContainText('请至少选择一个签署主体');
    await expect(entity).toBeFocused();
    await expect(primary).toBeDisabled();
    await expect(primary).not.toBeChecked();
    await entity.click();
    await expect(entity).toBeChecked();
    await save.click();
    await expect(editor).toContainText('请选择默认签署主体');
    await expect(primary).toBeFocused();
    await primary.click();
    await expect(primary).toBeChecked();
    await expect(editor).not.toContainText('请选择默认签署主体');
    const signer = editor.getByRole('checkbox', { name: /李言/ });
    const seal = editor.getByRole('checkbox', { name: /公司印/ });
    await expectChoiceTitle(editor, '允许的签署人授权', 'group');
    await expectChoiceTitle(editor, '允许的印章', 'group');
    await expect(signer).not.toBeChecked();
    await expect(seal).not.toBeChecked();
    await signer.click();
    await expect(signer).toBeChecked();
    await seal.click();
    await expect(seal).toBeChecked();
    await editor.getByLabel('版本名称').fill('恢复后的选择');
    await save.click();

    if (fresh) {
      await expect(editor).toContainText('必须签署角色需要至少一个兼容的签署区');
      await placeFirstSigners(page, editor);
      await save.click();
    }
    await expect(editor.getByRole('button', { name: '后端校验' })).toBeEnabled();
    await editor.getByRole('button', { name: '关闭版本工作区' }).click();
    await expect(editor).toBeHidden();
    await manage.click();
    await drawer.getByRole('button', { name: fresh ? '编辑版本 1' : '编辑版本 3' }).click();
    await expect(editor.getByLabel('版本名称')).toHaveValue('恢复后的选择');
    for (const choice of [entity, primary, signer, seal]) await expect(choice).toBeChecked();
  });
}

test('签署期限清空或输入小数时保留原稿，改为整天并保存可重新读取', async ({ consolePage: page }) => {
  const { button, drawer, editor } = await templates(page);
  await button('管理版本 服务协议').click();
  await drawer.getByText('新建草稿版本', { exact: true }).click();
  const days = editor.getByRole('spinbutton', { name: /签署期限/ });
  const save = editor.getByRole('button', { name: '保存草稿' });
  for (const text of ['', '3.5', '0', '-1', '2147483648']) {
    await days.fill(text);
    await save.click();
    await expect(editor).toContainText('签署期限必须为正整数');
    await expect(days).toBeFocused();
    await expect(days).toHaveValue(text);
  }
  await days.fill('12');
  await save.click();
  await expect(editor.getByRole('button', { name: '后端校验' })).toBeEnabled();
  await editor.getByText('返回版本列表').click();
  await drawer.getByRole('button', { name: '编辑版本 3' }).click();
  await expect(days).toHaveValue('12');
});

test('复制合同需保存自己的预览记录，只修改签署策略再次保存保留原预览，随后可校验发布', async ({
  consolePage: page
}) => {
  const { button, drawer, editor } = await templates(page);
  await button('管理版本 服务协议').click();
  await drawer.getByText('新建草稿版本', { exact: true }).click();
  const save = editor.getByRole('button', { name: '保存草稿' });
  const validate = editor.getByRole('button', { name: '后端校验' });
  await expect(validate).toBeDisabled();
  await expect(editor).toContainText('保存草稿时会自动生成 PDF 预览');
  await save.click();
  await expect(validate).toBeEnabled();
  await expect(editor).not.toContainText('保存草稿时会自动生成 PDF 预览');
  await editor.getByText('并行签署', { exact: true }).click();
  await editor.getByRole('checkbox', { name: /允许业务发起/ }).click();
  await editor.getByLabel('签署期限（天）').fill('11');
  await expect(validate).toBeDisabled();
  await save.click();
  await expect(validate).toBeEnabled();
  await validate.click();
  await editor.getByRole('button', { name: '发布版本' }).click();
  await expect(editor).toContainText('已发布版本只读');
  await expect(editor).toContainText('并行签署');
  await expect(editor).toContainText('11 天');
  const cell = (label: string) =>
    editor.locator('.ant-descriptions-item-label:has-text("' + label + '") + .ant-descriptions-item-content');
  await expect(cell('运行时可选')).toHaveText('不允许');
  await expect(cell('预览页数')).toHaveText('2');
  await expect(cell('预览校验值')).toContainText(/[a-f0-9]{64}/i);
  await page.setViewportSize({ width: 390, height: 844 });
  await expect(editor.getByText('版本 3 · v3', { exact: true })).toHaveCount(1);
  await expect(cell('校验状态')).toHaveText('通过');
  for (const key of ['创建时间', '更新时间', '发布时间', '预览时间']) {
    await expect(cell(key)).toHaveText(/^\d{4}-\d\d-\d\d \d\d:\d\d:\d\d$/);
  }
  const summary = editor.locator('.ant-descriptions').filter({ hasText: '预览校验值' });
  await expect(summary.locator('tr').filter({ hasText: '发布时间' }).locator('td')).toHaveCount(1);
  await expect.poll(() => summary.evaluate((node) => node.scrollWidth - node.clientWidth)).toBeLessThanOrEqual(1);
});

test('发布后返回列表只有一个已发布版本，历史版本取消切换后仍可确认恢复，旧版草稿策略随之恢复', async ({
  consolePage: page
}) => {
  const { button, confirm, drawer, editor } = await templates(page);
  await page.setViewportSize({ width: 657, height: 989 });
  const manage = button('管理版本 服务协议');
  await manage.click();
  const current = drawer.getByText('已发布', { exact: true });
  const retired = drawer.getByText('已退役', { exact: true });
  const create = drawer.getByText('新建草稿版本', { exact: true });
  const back = editor.getByText('返回版本列表', { exact: true });
  const switchTo = editor.getByRole('button', { name: '切换为当前版本', exact: true });
  const change = confirm('确认切换为当前版本');
  const view = (version: number) => drawer.getByRole('button', { name: '查看版本 ' + version, exact: true });
  const days = editor.getByLabel('签署期限（天）');
  await create.click();
  await days.fill('14');
  await editor.getByRole('button', { name: '保存草稿' }).click();
  await editor.getByRole('button', { name: '后端校验' }).click();
  await editor.getByRole('button', { name: '发布版本' }).click();
  await expect(editor).toContainText('14 天');
  await back.click();
  await expect(current).toHaveCount(1);
  await expect(retired).toHaveCount(1);
  await view(1).click();
  await expect(editor).toContainText('已退役版本只读');
  await switchTo.click();
  await change.getByText('取消', { exact: true }).click();
  await expect(change).toBeHidden();
  await expect(switchTo).toBeFocused();
  await switchTo.click();
  await change.getByText('切换', { exact: true }).click();
  await expect(change).toBeHidden();
  await expect(switchTo).toBeHidden();
  await expect(editor).toContainText('已发布');
  await back.click();
  await expect(current).toHaveCount(1);
  await expect(retired).toHaveCount(1);
  await drawer.getByRole('button', { name: '关闭版本工作区' }).click();
  await expect(drawer).toBeHidden();
  await expect(manage).toBeFocused();
  await manage.click();
  await view(3).click();
  await expect(switchTo).toBeEnabled();
  await back.click();
  await create.click();
  await expect(days).toHaveValue('7');
});

test('合同版本列表首次加载和发布后回读失败能重试，已成功的发布不会重复提交', async ({ consolePage: page }) => {
  const { button, drawer, editor } = await templates(page);
  const failOnce = () => interrupt(page, /\/contracts\/templates\/\d+\/versions$/, 'send', 'GET');
  const retry = page.getByRole('button', { name: '重新加载版本列表' });
  await failOnce();
  await button('管理版本 服务协议').click();
  await expect(drawer).toContainText('模板版本加载失败');
  await expect(drawer.getByText('新建草稿版本', { exact: true })).toHaveCount(0);
  await retry.click();
  await drawer.getByText('新建草稿版本', { exact: true }).click();
  await editor.getByRole('button', { name: '保存草稿' }).click();
  await editor.getByRole('button', { name: '后端校验' }).click();
  const publish = editor.getByRole('button', { name: '发布版本' });
  await expect(publish).toBeEnabled();
  await failOnce();
  await publish.click();
  await expect(editor).toContainText('当前版本已切换，版本列表刷新失败');
  await expect(editor).toContainText('已发布版本只读');
  await expect(publish).toHaveCount(0);
  await retry.click();
  await expect(drawer.getByText('已发布', { exact: true })).toHaveCount(1);
  await expect(drawer.getByText('已退役', { exact: true })).toHaveCount(1);
  await expect(drawer.getByRole('row').filter({ hasText: 'v3' })).toContainText('已发布');
});

test('预置发布版的预览记录来自合同 PDF，刷新只读预览和重开抽屉不会改写已发布校验值', async ({ consolePage: page }) => {
  const { button, drawer, editor } = await templates(page);
  const view = async () => {
    await button('管理版本 服务协议').click();
    await drawer.getByRole('button', { name: '查看版本 1' }).click();
    await expect(editor).toContainText('标准服务协议');
  };
  await view();
  const cell = (label: string) =>
    editor.locator('.ant-descriptions-item-label:has-text("' + label + '") + .ant-descriptions-item-content');
  await expect(cell('预览页数')).toHaveText('2');
  await expect(cell('预览时间')).toHaveText(await cell('发布时间').innerText());
  const digest = cell('预览校验值');
  await expect(digest).toHaveText(/^[a-f0-9]{64}$/);
  const expected = await digest.innerText();
  await editor.getByRole('button', { name: '刷新 PDF 预览' }).click();
  await expect(editor.getByRole('button', { name: '第 2 页 · 0 个签署区' })).toBeVisible();
  await editor.getByRole('button', { name: '关闭版本工作区' }).click();
  await expect(editor).toBeHidden();
  await view();
  await expect(digest).toHaveText(expected);
  await expect(cell('行版本')).toHaveText('3');
});

async function savedVersion(page: Page) {
  const controls = await templates(page);
  const { button, drawer, editor } = controls;
  await button('管理版本 服务协议').click();
  await drawer.getByText('新建草稿版本', { exact: true }).click();
  await editor.getByRole('button', { name: '保存草稿' }).click();
  const validate = editor.getByRole('button', { name: '后端校验' });
  await expect(validate).toBeEnabled();
  return { ...controls, validate, publish: editor.getByRole('button', { name: '发布版本' }) };
}

test('校验、发布和历史切换响应中断后按同一版本回读，列表始终只有一个当前版本', async ({ consolePage: page }) => {
  const { validate, publish, editor, drawer, confirm } = await savedVersion(page);
  const back = editor.getByText('返回版本列表', { exact: true });
  const current = drawer.getByText('已发布', { exact: true });
  await interrupt(page, /\/contracts\/templates\/\d+\/versions\/\d+\/validate$/, 'response');
  await validate.click();
  await expect(publish).toBeEnabled();
  await expect(validate).toBeHidden();
  await interrupt(page, /\/contracts\/templates\/\d+\/versions\/\d+\/publish$/, 'response');
  await publish.click();
  await expect(editor).toContainText('已发布版本只读');
  await expect(publish).toBeHidden();
  await back.click();
  await expect(current).toHaveCount(1);
  await expect(drawer.getByRole('row').filter({ hasText: 'v3' })).toContainText('已发布');
  await drawer.getByRole('button', { name: '查看版本 1' }).click();
  const restore = editor.getByRole('button', { name: '切换为当前版本' });
  await restore.click();
  const dialog = confirm('确认切换为当前版本');
  await interrupt(page, /\/contracts\/templates\/\d+\/versions\/\d+\/restore$/, 'response');
  await dialog.getByText('切换', { exact: true }).click();
  await expect(dialog).toBeHidden();
  await expect(editor).toContainText('已发布版本只读');
  await expect(restore).toBeHidden();
  await back.click();
  await expect(current).toHaveCount(1);
  await expect(drawer.getByRole('row').filter({ hasText: 'v3' })).toContainText('已退役');
});

test('校验成功但列表回读失败时锁住旧草稿，重新加载后可发布，未发出的发布可安全重试', async ({ consolePage: page }) => {
  const { validate, publish, editor, drawer } = await savedVersion(page);
  await interrupt(page, /\/contracts\/templates\/\d+\/versions$/, 'send', 'GET');
  await validate.click();
  await expect(editor).toContainText('校验已完成，版本列表刷新失败');
  await expect(validate).toBeDisabled();
  await expect(editor.getByRole('button', { name: '保存草稿' })).toBeDisabled();
  await expect(editor.getByLabel('签署期限（天）')).toBeDisabled();
  await editor.getByRole('button', { name: '重新加载版本列表' }).click();
  await drawer.getByRole('button', { name: '查看版本 3' }).click();
  await expect(publish).toBeEnabled();
  await interrupt(page, /\/contracts\/templates\/\d+\/versions\/\d+\/publish$/, 'send');
  await publish.click();
  await expect(editor).toContainText('暂未查到发布结果');
  await expect(publish).toBeEnabled();
  await publish.click();
  await expect(editor).toContainText('已发布版本只读');
});

test('空白首版关闭重开和从空稿复制时仍按原文档映射初始化，保存后重开以实际选项为准', async ({ consolePage: page }) => {
  const { main, button, submit, drawer, editor } = await templates(page);
  await main.getByText('新增模板', { exact: true }).click();
  const form = page.getByRole('dialog', { name: '新增合同模板' });
  await form.getByLabel('模板编码').fill('INITIAL_REVIEW');
  await form.getByLabel('模板名称').fill('首版回读验收');
  await form.getByLabel('业务场景').fill('MOCK_REVIEW');
  await submit();
  const manage = button('管理版本 首版回读验收');
  const create = drawer.getByText('新建草稿版本', { exact: true });
  const close = async () => {
    await editor.getByRole('button', { name: '关闭版本工作区' }).click();
    await expect(editor).toBeHidden();
    await expect(manage).toBeFocused();
  };
  const seal = editor.getByRole('checkbox', { name: '公司印', exact: true });
  const edit = (name: string) => editor.getByRole('textbox', { name, exact: true });
  const content = editor.getByRole('tab', { name: '变量与样例' });
  async function checkInitial() {
    await expect(editor.getByRole('checkbox', { name: '示例技术有限公司', exact: true })).toBeChecked();
    await expect(editor.getByRole('checkbox', { name: '李言 / 经办人' })).toBeChecked();
    await expect(seal).toBeChecked();
    await content.click();
    await expect(edit('变量 1 标识')).toHaveValue('customerName');
    await expect(edit('角色 1 标识')).toHaveValue('OUR_COMPANY');
    await expect(edit('角色 2 标识')).toHaveValue('CUSTOMER');
    await editor.getByRole('tab', { name: '基础配置' }).click();
  }
  await manage.click();
  await create.click();
  await checkInitial();
  await close();
  await manage.click();
  await drawer.getByRole('button', { name: '编辑版本 1' }).click();
  await checkInitial();
  await editor.getByText('返回版本列表', { exact: true }).click();
  await create.click();
  await checkInitial();
  await seal.click();
  await expect(seal).not.toBeChecked();
  await content.click();
  await edit('customerName 样例值').fill('首版演示企业');
  await placeFirstSigners(page, editor);
  await editor.getByRole('button', { name: '保存草稿' }).click();
  await expect(editor.getByRole('button', { name: '后端校验' })).toBeEnabled();
  await close();
  await manage.click();
  await drawer.getByRole('button', { name: '编辑版本 2' }).click();
  await expect(seal).not.toBeChecked();
  await content.click();
  await expect(edit('customerName 样例值')).toHaveValue('首版演示企业');
});

test('模板目录翻页后打开并关闭管理抽屉能回到原行，新建后回到首页且末页仍可切换', async ({ consolePage: page }) => {
  test.setTimeout(120000);
  const { main, button, drawer, submit } = await templates(page);
  const form = page.getByRole('dialog', { name: '新增合同模板' });
  async function add(i: number) {
    await main.getByText('新增模板', { exact: true }).click();
    await form.getByLabel('模板编码').fill('LIST_' + i);
    await form.getByLabel('模板名称').fill('翻页测试 ' + i);
    await form.getByLabel('业务场景').fill('PAGING');
    await submit();
    await expect(form).toBeHidden();
    await expect(button('管理版本 翻页测试 ' + i)).toBeVisible();
  }
  for (let index = 1; index <= 20; index++) await add(index);
  const service = button('管理版本 服务协议');
  await expect(service).toBeHidden();
  await main.locator('.ant-pagination-next').click();
  await service.click();
  await expect(drawer.getByRole('button', { name: '查看版本 1' })).toBeVisible();
  await drawer.getByRole('button', { name: '关闭版本工作区' }).click();
  await expect(service).toBeFocused();
  await expect(main.locator('.ant-pagination-next')).toHaveClass(/disabled/);
  await add(21);
  await expect(main.locator('.ant-pagination-item-active')).toHaveText('1');
  await main.locator('.ant-pagination-next').click();
  await expect(service).toBeVisible();
  await expect(button('管理版本 翻页测试 1')).toBeVisible();
  await main.locator('.ant-pagination-prev').click();
  await expect(button('管理版本 翻页测试 21')).toBeVisible();
});

test('版本管理翻页查看发布版并回焦，从末页创建按最新版本编号，删除后补齐本页且可调试旧发布版', async ({
  consolePage: page
}) => {
  test.setTimeout(120000);
  const { button, drawer, editor, confirm } = await templates(page);
  await button('管理版本 服务协议').click();
  const create = drawer.getByText('新建草稿版本', { exact: true });
  const back = editor.getByText('返回版本列表', { exact: true });
  async function add(i: number) {
    await create.click();
    await expect(editor.getByLabel('版本名称')).toHaveValue('v' + i);
    await back.click();
    await expect(drawer.getByRole('button', { name: /新建草稿版本/ })).toBeFocused();
    await expect(drawer.getByRole('button', { name: '编辑版本 ' + i, exact: true })).toBeVisible();
  }
  for (let i = 3; i <= 21; i++) await add(i);
  const view = drawer.getByRole('button', { name: '查看版本 1', exact: true });
  const next = drawer.locator('.ant-pagination-next');
  await expect(view).toBeHidden();
  await next.click();
  await view.click();
  await expect(editor).toContainText('已发布版本只读');
  await back.click();
  await expect(view).toBeFocused();
  await add(22);
  await expect(view).toBeHidden();
  await next.click();
  await expect(view).toBeVisible();
  const remove = async (name: string) => {
    await drawer.getByRole('button', { name: '删除草稿版本 ' + name, exact: true }).click();
    const prompt = confirm('确认删除草稿版本');
    await prompt.getByText('删除草稿', { exact: true }).click();
    await expect(prompt).toBeHidden();
  };
  await remove('服务协议修订');
  await expect(view).toBeVisible();
  await drawer.locator('.ant-pagination-prev').click();
  await remove('v22');
  await expect(view).toBeVisible();
  await expect(drawer.getByRole('button', { name: '编辑版本 21' })).toBeVisible();
  await drawer.getByRole('button', { name: '关闭版本工作区' }).click();
  await button('调试签署 服务协议').click();
  await expect(page.getByRole('dialog', { name: '调试签署流程' }).getByText('开始调试签署')).toBeEnabled();
});

const draftUpdate = /\/contracts\/templates\/\d+\/versions\/\d+$/;

test('保存草稿的响应中断后按内容核对已保存版本，二次核对只读回且保留签署配置', async ({ consolePage: page }) => {
  const { button, drawer, editor } = await templates(page);
  await button('管理版本 服务协议').click();
  await drawer.getByText('新建草稿版本', { exact: true }).click();
  const name = editor.getByLabel('版本名称');
  const save = editor.getByRole('button', { name: '保存草稿' });
  const validate = editor.getByRole('button', { name: '后端校验' });
  const days = editor.getByLabel('签署期限（天）');
  await name.fill('先核对再发布');
  await days.fill('16');
  await editor.getByText('并行签署', { exact: true }).click();
  await interrupt(page, draftUpdate, 'response', 'PUT');
  await save.click();
  await expect(validate).toBeEnabled();
  await expect(name).toHaveValue('先核对再发布');
  await expect(editor.getByRole('radio', { name: '并行签署' })).toBeChecked();
  await days.fill('19');
  await interrupt(page, /\/contracts\/templates\/\d+\/versions$/, 'send', 'GET');
  await interrupt(page, draftUpdate, 'response', 'PUT');
  await save.click();
  const read = editor.getByRole('button', { name: '重新核对保存结果' });
  await expect(read).toBeEnabled();
  await expect(save).toBeDisabled();
  await expect(days).toHaveValue('19');
  await expect(days).toBeDisabled();
  await read.click();
  await expect(read).toBeHidden();
  await expect(validate).toBeEnabled();
  await expect(days).toHaveValue('19');
  await validate.click();
  await editor.getByRole('button', { name: '发布版本' }).click();
  await expect(editor).toContainText('已发布版本只读');
  await expect(editor).toContainText('19 天');
  await expect(editor).toContainText('并行签署');
  await expect(
    editor.locator('.ant-descriptions-item-label:has-text("行版本") + .ant-descriptions-item-content')
  ).toHaveText('5');
});

test('未送达的草稿保留原表单和预览，确认行版本未变后允许手动保存', async ({ consolePage: page }) => {
  const { validate, editor } = await savedVersion(page);
  const name = editor.getByLabel('版本名称');
  const save = editor.getByRole('button', { name: '保存草稿' });
  await name.fill('保留待保存草稿');
  await interrupt(page, draftUpdate, 'send', 'PUT');
  await save.click();
  await expect(editor).toContainText('暂未查到保存结果');
  await expect(name).toHaveValue('保留待保存草稿');
  await expect(validate).toBeDisabled();
  await expect(save).toBeEnabled();
  await save.click();
  await expect(validate).toBeEnabled();
  await expect(name).toHaveValue('保留待保存草稿');
});

test('新建和删除草稿响应中断时重新读取版本列表，不重复建稿或重复删除，查询失败可单独重试', async ({
  consolePage: page
}) => {
  const { button, drawer, editor, confirm } = await templates(page);
  const versions = /\/contracts\/templates\/\d+\/versions$/;
  await button('管理版本 服务协议').click();
  const create = drawer.getByText('新建草稿版本', { exact: true });
  const third = drawer.getByRole('button', { name: '编辑版本 3', exact: true });
  await expect(create).toBeVisible();
  await interrupt(page, versions, 'response');
  await create.click();
  await expect(third).toBeVisible();
  await expect(drawer.getByText('v3', { exact: true })).toHaveCount(1);
  await expect(drawer.getByText('v4', { exact: true })).toHaveCount(0);
  await expect(editor).toBeHidden();
  const del = drawer.getByRole('button', { name: '删除草稿版本 v3', exact: true });
  const dialog = confirm('确认删除草稿版本');
  await del.click();
  await interrupt(page, draftUpdate, 'send', 'DELETE');
  await dialog.getByText('删除草稿', { exact: true }).click();
  await expect(dialog).toBeHidden();
  await expect(third).toBeVisible();
  await del.click();
  await interrupt(page, versions, 'send', 'GET');
  await interrupt(page, draftUpdate, 'response', 'DELETE');
  await dialog.getByText('删除草稿', { exact: true }).click();
  await expect(dialog).toBeHidden();
  await expect(create).toBeHidden();
  await drawer.getByRole('button', { name: '重新加载版本列表' }).click();
  await expect(drawer.getByRole('button', { name: '查看版本 1', exact: true })).toBeVisible();
  await expect(third).toBeHidden();
  await expect(drawer.getByRole('button', { name: '编辑版本 2', exact: true })).toBeVisible();
});

test('首次建稿从行版本零起步，绑定样例和签署区后保存校验发布各推进一次', async ({ consolePage: page }) => {
  const { main, button, submit, drawer, editor } = await templates(page);
  await main.getByText('新增模板', { exact: true }).click();
  const form = page.getByRole('dialog', { name: '新增合同模板' });
  await form.getByLabel('模板编码').fill('RELEASE_HISTORY');
  await form.getByLabel('模板名称').fill('首版发布验收');
  await form.getByLabel('业务场景').fill('MOCK_REVIEW');
  await submit();
  await button('管理版本 首版发布验收').click();
  await drawer.getByText('新建草稿版本', { exact: true }).click();
  await expect(editor.getByLabel('变更说明')).toHaveValue('');
  await editor.getByLabel('变更说明').fill('首版发布说明');
  await editor.getByRole('tab', { name: '变量与样例' }).click();
  await editor.getByRole('textbox', { name: 'customerName 样例值' }).fill('首版演示企业');
  await placeFirstSigners(page, editor);
  await editor.getByRole('button', { name: '保存草稿' }).click();
  await editor.getByRole('button', { name: '后端校验' }).click();
  await editor.getByRole('button', { name: '发布版本' }).click();
  await expect(editor).toContainText('已发布版本只读');
  await expect(
    editor.locator('.ant-descriptions-item-label:has-text("行版本") + .ant-descriptions-item-content')
  ).toHaveText('3');
  await expect(editor).toContainText('首版发布说明');
});

test('同一应用共享合同模板停启与历史，合同实例和签署进度只属于签约租户', async ({ consolePage: page }) => {
  const { main, button, confirm } = await templates(page);
  await button('调试签署 服务协议').click();
  const debug = page.getByRole('dialog', { name: '调试签署流程' });
  await debug.getByText('开始调试签署').click();
  await expect(debug).toContainText('签署中');
  await debug.getByRole('button', { name: '关闭' }).last().click();
  await button('停用模板 服务协议').click();
  await confirm('确认停用合同模板').getByText('停用', { exact: true }).click();
  await expect(button('启用模板 服务协议')).toBeVisible();
  await switchTenant(page, '研发租户');
  await expect(button('启用模板 服务协议')).toBeVisible();
  await expect(button('调试签署 服务协议')).toHaveCount(0);
  await button('版本历史').click();
  const history = page.getByRole('dialog', { name: /合同模板版本/ });
  await expect(history.locator('.metadata-version-list li')).toHaveCount(2);
  await expect(history.locator('.metadata-version-list li').filter({ hasText: '当前生效' })).toHaveCount(0);
  await page.keyboard.press('Escape');
  await expect(history).toBeHidden();
  await button('启用模板 服务协议').click();
  await confirm('确认启用合同模板').getByText('启用', { exact: true }).click();
  await expect(button('调试签署 服务协议')).toBeVisible();
  const checkDebug = async () => {
    await main.getByRole('tab', { name: '合同实例' }).click();
    await main.locator('#bizType').fill('CONTRACT_TEMPLATE_DEBUG');
    await main.getByText('查询', { exact: true }).click();
  };
  const list = main.locator('tr[data-row-key]:visible');
  await checkDebug();
  await expect(list).toHaveCount(0);
  await switchTenant(page, '演示租户');
  await main.getByRole('tab', { name: '合同模板' }).click();
  await expect(button('调试签署 服务协议')).toBeVisible();
  await checkDebug();
  await expect(list).toHaveCount(1);
  await expect(list).toContainText('签署中');
  await list.getByText('查看', { exact: true }).click();
  await expect(page.getByRole('dialog', { name: /合同 CT/ })).toContainText('CT-6003');
});

test('服务协议版本管理退场保留合同名称，焦点回到该模板', async ({ consolePage: page }) => {
  const { button, drawer } = await templates(page);
  const trigger = button('管理版本 服务协议');
  await trigger.click();
  await expect(drawer).toContainText('标准服务协议');
  const stable = await watchDrawerExit(drawer);
  await drawer.getByRole('button', { name: '关闭版本工作区' }).click();
  await expect(page.locator('.ant-drawer-content:visible')).toHaveCount(0);
  await expect(trigger).toBeFocused();
  await stable();
});

test('合同模板编辑切换卡片视图后可取消并回到原模板', async ({ consolePage: page }) => {
  const { button } = await templates(page);
  const trigger = button('编辑模板 服务协议');
  await trigger.click();
  const edit = page.getByRole('dialog', { name: '编辑合同模板' });
  await expect(edit.getByLabel('模板名称')).toHaveValue('服务协议');
  await page.setViewportSize({ width: 390, height: 844 });
  await expect(page.locator('main .record-card').first()).toBeVisible();
  await edit.getByRole('button', { name: /取\s*消/ }).click();
  await expect(edit).toBeHidden();
  await expect(trigger).toBeFocused();
  await expect(trigger).toBeInViewport();
});
