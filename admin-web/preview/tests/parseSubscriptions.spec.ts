import { expect, type Page } from '@playwright/test';
import { choose, openMenu, selectMenu, test } from './console';

async function subscriptions(page: Page) {
  await openMenu(page, '/platform/file-parsing/delivery-subscriptions');
  const main = page.locator('main');
  const rows = main.locator('tr[data-row-key]:visible');
  const form = page.getByRole('dialog').last();
  const address = form.getByLabel('投递地址');
  const toggle = form.getByRole('switch', { name: '启用订阅' });
  const save = () => form.getByText('保存', { exact: true }).click();
  const select = (name: string) =>
    choose(page, form.getByRole('combobox', { name: '签名凭据' }), name + ' · SIGNING_KEY');
  const row = rows.filter({ has: page.getByText('file-events-2', { exact: true }) });
  const edit = () => row.getByText('编辑', { exact: true }).click();
  return { main, rows, form, address, toggle, save, select, row, edit };
}

test('完成订阅校验、关联本地凭据，新增后按编号翻页并复查', async ({ consolePage: page }) => {
  const { main, rows, form, address, save, select } = await subscriptions(page);
  await main.locator('.ant-pagination-next').click();
  await expect(rows).toHaveCount(4);
  await main.locator('.ant-pagination-prev').click();
  await main.getByText('新增订阅').click();
  await save();
  await expect(form.locator('.ant-form-item-explain-error').first()).toBeVisible();
  await form.getByLabel('订阅编码').fill('parse-notice');
  await address.fill('HTTPS://HOOKS.example.invalid:443/files/../parse');
  await select('演示 SIGNING_KEY');
  await save();
  await expect(form).toBeHidden();
  await expect(rows.first()).toContainText('file-events-1');
  await main.locator('.ant-pagination-next').click();
  await expect(rows).toHaveCount(5);
  await expect(rows.last()).toContainText('parse-notice');
  await rows.last().getByText('编辑').click();
  await expect(address).toHaveValue('https://hooks.example.invalid/parse');
  await expect(form.getByLabel('订阅编码')).toBeDisabled();
  await form.getByText('取消', { exact: true }).click();
  await expect(form).toBeHidden();
});

test('未批准回环和无效地址留在编辑框，编码冲突后可修正', async ({ consolePage: page }) => {
  const { main, rows, form, address, toggle, save } = await subscriptions(page);
  await main.getByText('新增订阅').click();
  const code = form.getByLabel('订阅编码');
  await code.fill('delivery-corrected');
  await toggle.click();
  for (const endpoint of [
    'http://localhost:9999/events',
    'http://hooks.example.invalid/files',
    'https://hooks.example.invalid/events#bad',
    'https://hooks.example.invalid/events?api_key=demo'
  ]) {
    await address.fill(endpoint);
    await expect(form.getByRole('alert')).toHaveCount(0);
    await save();
    await expect(form).toContainText(
      endpoint.includes('localhost') ? '此回环地址需要服务器批准的完整地址' : '保存失败，请检查目标地址'
    );
    await expect(address).toHaveValue(endpoint);
    await expect(code).toHaveValue('delivery-corrected');
  }
  await code.fill('file-events-1');
  await address.fill('https://hooks.example.invalid/fixed');
  await save();
  await expect(form).toContainText('订阅编码已存在或配置已变更');
  await code.fill('delivery-corrected');
  await save();
  await expect(form).toBeHidden();
  await main.locator('.ant-pagination-next').click();
  await expect(rows.last()).toContainText('delivery-corrected');
  await expect(rows.last()).toContainText('停用');
});

async function bindingHistory(page: Page) {
  await openMenu(page, '/platform/credentials');
  await page.locator('main').getByText('消息出站', { exact: true }).click();
  const detail = page.getByRole('dialog', { name: '消息出站' });
  await detail.getByRole('tab', { name: '资源绑定' }).click();
  return {
    detail,
    bindings: detail.locator('tr[data-row-key]:visible').filter({ hasText: 'FILE_PARSE_DELIVERY_HMAC' })
  };
}

test('启用订阅后凭据能回查资源，无修改保存不重复绑定，取消停用不产生解绑', async ({ consolePage: page }) => {
  const { form, toggle, row, edit, save, select } = await subscriptions(page);
  await edit();
  await toggle.click();
  await save();
  await expect(form).toContainText('启用订阅时请选择签名凭据');
  await select('消息出站');
  await save();
  await expect(row).toContainText('启用');
  await edit();
  await expect(toggle).toBeChecked();
  await save();
  await expect(form).toBeHidden();
  await edit();
  await toggle.click();
  await form.getByText('取消', { exact: true }).click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(form).toBeHidden();
  await expect(row).toContainText('启用');
  const { bindings } = await bindingHistory(page);
  await expect(bindings).toHaveCount(1);
  await expect(bindings).toContainText('FILE_PARSE_DELIVERY_SUBSCRIPTION · 102');
  await expect(bindings).toContainText('已绑定');
});

test('修改地址保留旧绑定历史，停用并清空凭据后重开为空', async ({ consolePage: page }) => {
  const { form, toggle, row, edit, save, address, select } = await subscriptions(page);
  await edit();
  await toggle.click();
  await select('消息出站');
  await save();
  await expect(row).toContainText('启用');
  await edit();
  await address.fill('https://updated.example.invalid/events');
  await save();
  await expect(row).toContainText('updated.example.invalid');
  await edit();
  await toggle.click();
  const control = form.locator('.ant-select').filter({ has: page.getByRole('combobox', { name: '签名凭据' }) });
  await control.hover();
  await control.locator('.ant-select-clear').click();
  await save();
  await expect(row).toContainText('停用');
  await edit();
  await expect(toggle).not.toBeChecked();
  await expect(form).toContainText('请选择通用凭据');
  await form.getByText('取消', { exact: true }).click();
  await expect(form).toBeHidden();
  const { bindings } = await bindingHistory(page);
  await expect(bindings).toHaveCount(2);
  await expect(bindings.filter({ hasText: '已解绑' })).toHaveCount(2);
  await expect(bindings.filter({ hasText: 'updated.example.invalid' })).toHaveCount(1);
});

test('切换签名算法和材料长度会触发不同错误，重新选择合格的凭据后可保存', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/credentials');
  const create = page.getByRole('dialog', { name: '创建凭据' });
  for (const [name, code, algorithm, size] of [
    ['普通签名', 'delivery-wrong', 'HMAC_SHA256', 32],
    ['短签名', 'delivery-short', 'NATIVE_HMAC_SHA256', 8]
  ] as const) {
    await page.locator('main').getByText('创建凭据').click();
    await create.getByLabel('凭据编码').fill(code);
    await create.getByLabel('名称', { exact: true }).fill(name);
    await choose(page, create.getByRole('combobox', { name: '材料类型' }), '签名密钥');
    await choose(page, create.getByRole('combobox', { name: '签名算法' }), algorithm);
    await create.getByLabel('签名密钥', { exact: true }).fill(Buffer.alloc(size).toString('base64'));
    await create.getByText('保存', { exact: true }).click();
    await expect(create).toBeHidden();
  }
  const { form, toggle, row, edit, save, select } = await subscriptions(page);
  await edit();
  await toggle.click();
  await select('普通签名');
  await save();
  await expect(form).toContainText('请选择原生 HMAC-SHA256 签名凭据');
  await select('短签名');
  await save();
  await expect(form).toContainText('签名凭据需要至少 16 字节');
  await expect(row).toContainText('停用');
  await select('消息出站');
  await save();
  await expect(form).toBeHidden();
  await expect(row).toContainText('启用');
});

test('空白投递地址在表单内拦截，订阅编码冲突改正后不再显示旧错误', async ({ consolePage: page }) => {
  const { main, form, toggle, address, save } = await subscriptions(page);
  await main.getByText('新增订阅').click();
  const code = form.getByLabel('订阅编码');
  await toggle.click();
  await code.fill('file-events-1');
  await address.fill('   ');
  await save();
  await expect(address).toBeFocused();
  await expect(address).toHaveAttribute('aria-invalid', 'true');
  await expect(form).toContainText('请填写投递地址');
  await address.fill('https://hooks.example.invalid/valid');
  await save();
  await expect(form).toContainText('订阅编码已存在');
  await code.fill('file-events-25');
  await expect(form).not.toContainText('订阅编码已存在');
  await expect(toggle).not.toBeChecked();
  await expect(address).toHaveValue('https://hooks.example.invalid/valid');
  await form.getByText('取消', { exact: true }).click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(main.getByRole('button', { name: '新增订阅' })).toBeFocused();
});

test('末页更换事件和启停后原位查看，切换视图和放弃修改不改变保存的事件', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 657, height: 989 });
  await page.getByRole('button', { name: '打开导航' }).click();
  const { main, form, toggle, save, select } = await subscriptions(page);
  await main.getByRole('button', { name: 'right', exact: true }).click();
  const card = main.getByRole('article', { name: 'file-events-22', exact: true });
  const edit = card.getByRole('button', { name: '编辑' });
  await edit.click();
  const events = form.getByRole('combobox', { name: '事件', exact: true });
  await events.press('Backspace');
  await events.press('Backspace');
  await save();
  await expect(events).toBeFocused();
  await expect(form).toContainText('请至少选择一个事件');
  await events.press('ArrowDown');
  await (await selectMenu(page, events)).getByTitle('结果已采纳', { exact: true }).click();
  await events.press('Escape');
  await toggle.click();
  await save();
  await expect(form.getByRole('combobox', { name: '签名凭据' })).toBeFocused();
  await select('演示 SIGNING_KEY');
  await save();
  await expect(edit).toBeFocused();
  await expect(card).toContainText('结果已采纳');
  await expect(card).not.toContainText('解析失败');
  await expect(card).toContainText('启用');
  await main.getByRole('button', { name: '切换为表格视图' }).click();
  const record = main.getByRole('row').filter({ hasText: 'file-events-22' });
  await expect(record).toContainText('结果已采纳');
  await main.getByRole('button', { name: '切换为卡片视图' }).click();
  await edit.click();
  await expect(form).toContainText('结果已采纳');
  await expect(toggle).toBeChecked();
  await toggle.click();
  await form.getByText('取消', { exact: true }).click();
  await page.getByRole('button', { name: '继续编辑' }).click();
  await expect(toggle).not.toBeChecked();
  await form.getByText('取消', { exact: true }).click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(edit).toBeFocused();
  await expect(card).toContainText('启用');
  await expect(main.getByRole('status')).toContainText('21–24 条，共 24 条');
});

test('订阅卡片跳到分页，键盘翻页和返回开头后仍可接着操作', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 657, height: 989 });
  await page.getByRole('button', { name: '打开导航' }).click();
  const { main } = await subscriptions(page);
  const jump = main.getByRole('button', { name: '跳到分页' });
  const back = main.getByRole('button', { name: '返回本页开头' });
  const current = main.locator('.ant-pagination-item-active');
  await jump.press('Enter');
  await expect(current).toBeFocused();
  await page.keyboard.press('Tab');
  await expect(main.locator('.ant-pagination-item-2')).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(main.getByRole('status')).toContainText('21–24');
  await expect(current).toBeFocused();
  await back.press('Enter');
  await expect(jump).toBeFocused();
  await main.getByRole('button', { name: 'left', exact: true }).click();
  await expect(main.getByRole('status')).toContainText('1–20');
  await expect(main.getByRole('article', { name: 'file-events-1', exact: true })).toBeInViewport();
});
