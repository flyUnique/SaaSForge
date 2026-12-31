import { expect, type Page, type Locator } from '@playwright/test';
import { expectObjectTitle, test, openMenu, choose, mockClipboard } from './console';

function button(parent: Page | Locator, name: string) {
  return parent.getByRole('button', { name, exact: true });
}

test('HTTP 端点校验提交后用回执查看专属任务，普通任务列表不可接管或重复触发', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/http-endpoint-profiles');
  const rows = page.locator('tr[data-row-key]');
  await expect(button(rows.nth(1), '异步调用')).toBeDisabled();
  await button(rows.first(), '异步调用').click();
  const dialog = page.getByRole('dialog');
  await page.getByLabel('请求路径').fill('callbacks');
  await dialog.locator('button').filter({ hasText: '提交调用' }).click();
  await expect(dialog).toContainText('请输入端点下的绝对路径');
  await page.getByLabel('请求路径').fill('/callbacks');
  const start = Date.now();
  await page.clock.setFixedTime(start);
  await page.getByLabel('请求正文').fill('{"event":"order.created"}');
  await dialog.locator('button').filter({ hasText: '提交调用' }).click();
  await expect(dialog).toContainText('调用已提交');
  await expect(dialog).toContainText('8001');
  await dialog.getByRole('link', { name: '查看异步任务' }).click();
  await expect(page).toHaveURL(/prototype-hub\.html#\/platform\/async-jobs\?jobId=8001$/);
  await expect(dialog).toContainText('任务详情');
  await expect(dialog).toContainText('http-callback');
  await expect(dialog).toContainText('http_endpoint_profile / 1');
  await expect(dialog).toContainText('THREAD');
  await expect(dialog).toContainText('8001');
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await page.getByLabel('任务类型').fill('http-callback');
  await page.getByRole('button', { name: '查询' }).click();
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('运行中');
  await expect(rows).toContainText('由所属模块管理');
  await expect(button(rows, '取消')).toHaveCount(0);
  await expect(button(rows, '重试')).toHaveCount(0);
  await page.clock.setFixedTime(start + 5000);
  await button(page, '刷新').click();
  await expect(rows).toContainText('成功');
  await button(rows, '查看').click();
  await expect(dialog).toContainText('"statusCode": 202');
  await expect(dialog).toContainText('"responseDigest"');
  await expect(dialog).not.toContainText('order.created');
});

test('HTTP 端点可选择本地凭据，编辑回显，按名称筛选并切换启停状态', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/http-endpoint-profiles');
  await button(page, '新增端点').click();
  const dialog = page.getByRole('dialog');
  await button(dialog, '保存').click();
  await expect(dialog).toContainText('请输入编码');
  await dialog.getByLabel('Profile 编码').fill('demo-ingress');
  await dialog.getByLabel('Profile 名称').fill('接收事件');
  await dialog.getByLabel('Base URL').fill('https://events.example.com');
  await choose(page, dialog.getByRole('combobox', { name: '认证方式' }), 'BASIC');
  const credential = dialog.getByRole('combobox', { name: '认证凭据' });
  await credential.click();
  await credential.fill('演示服务账号');
  await page
    .locator('.ant-select-dropdown:visible')
    .getByTitle('演示服务账号 · USERNAME_PASSWORD', { exact: true })
    .click();
  await expect(credential).toHaveAttribute('aria-expanded', 'false');
  await expect(dialog).toContainText('演示服务账号');
  await button(dialog, '保存').click();
  await expect(dialog).toBeHidden();
  const rows = page.locator('tr[data-row-key]');
  await expect(rows).toHaveCount(3);
  await page.getByLabel('编码 / 名称').fill('接收事件');
  await button(page, '查询').click();
  await expect(rows).toHaveCount(1);
  await button(rows, '编辑').click();
  await expect(dialog.getByLabel('Profile 编码')).toBeDisabled();
  await expect(dialog).toContainText('演示服务账号');
  await dialog.getByLabel('Profile 名称').fill('接收事件 API');
  await button(dialog, '保存').click();
  await expect(rows).toContainText('接收事件 API');
  await button(rows, '停用').click();
  const pop = page.locator('.ant-popconfirm:visible');
  await expect(button(pop, '取消')).toBeFocused();
  await button(pop, '取消').click();
  await expect(button(rows, '停用')).toBeFocused();
  await button(rows, '停用').press('Enter');
  await button(pop, '确认').click();
  await expect(button(rows, '异步调用')).toBeDisabled();
  await expect(button(rows, '启用')).toBeFocused();
  await button(rows, '启用').click();
  await button(page.locator('.ant-popconfirm'), '确认').click();
  await expect(button(rows, '异步调用')).toBeEnabled();
  await button(page, '重置').click();
  await expect(rows).toHaveCount(3);
});

async function billing(page: Page) {
  await openMenu(page, '/platform/http-endpoint-profiles');
  const row = page.locator('main tr[data-row-key]:visible').filter({ hasText: 'billing-api' });
  const dialog = page.getByRole('dialog').last();
  const edit = () => button(row, '编辑').click();
  const save = () =>
    dialog
      .locator('button')
      .filter({ hasText: /保\s*存/ })
      .click();
  return { row, dialog, edit, save };
}

test('编辑端点拒绝无效地址和保留头，改正后回显允许路径与业务头，取消修改不覆盖', async ({ consolePage: page }) => {
  const { dialog, edit, save } = await billing(page);
  await edit();
  const url = dialog.getByLabel('Base URL');
  const headers = dialog.getByLabel('允许业务请求头');
  const path = dialog.getByLabel('允许路径');
  for (const address of [
    'http://billing.example.invalid',
    'https://billing.example.invalid?region=test',
    'https://localhost/events'
  ]) {
    await url.fill(address);
    await save();
    await expect(dialog).toContainText('保存失败，输入已保留');
    await expect(url).toHaveValue(address);
  }
  await url.fill('https://billing.example.invalid/webhook');
  await headers.fill('Authorization');
  await save();
  await expect(dialog).toContainText('保存失败，输入已保留');
  await headers.fill('X-Review');
  await path.fill('/billing/*');
  await save();
  await expect(dialog).toBeHidden();
  await edit();
  await expect(headers).toHaveValue('X-REVIEW');
  await expect(path).toHaveValue('/billing/*');
  await path.fill('/discard');
  await page.keyboard.press('Escape');
  await button(page, '放弃修改').click();
  await expect(dialog).toBeHidden();
  await edit();
  await expect(path).toHaveValue('/billing/*');
});

test('异步调用拒绝未授权路径与业务头，修改和删除请求头后仅受理一次', async ({ consolePage: page }) => {
  const { row, dialog, edit, save } = await billing(page);
  await edit();
  await dialog.getByLabel('允许路径').fill('/events/*');
  await dialog.getByLabel('允许业务请求头').fill('X-Review');
  await save();
  await expect(dialog).toBeHidden();
  await button(row, '异步调用').click();
  const path = dialog.getByLabel('请求路径');
  const submit = () => dialog.locator('button').filter({ hasText: '提交调用' }).click();
  await path.fill('/receipts/1');
  await submit();
  await expect(dialog).toContainText('调用未被受理');
  await expect(path).toBeEnabled();
  await path.fill('/events/1?source=ui');
  await expectObjectTitle(dialog, '业务请求头', '新增请求头');
  await button(dialog, '新增请求头').click();
  const key = dialog.getByRole('textbox', { name: /业务请求头键/ });
  await key.fill('X-Trace');
  await expectObjectTitle(dialog, '业务请求头', '业务请求头键 1');
  await dialog.getByRole('textbox', { name: /业务请求头值/ }).fill('example');
  await submit();
  await expect(dialog).toContainText('调用未被受理');
  await expect(key).toHaveValue('X-Trace');
  await key.fill('x-review');
  await button(dialog, '新增请求头').click();
  await dialog
    .getByRole('button', { name: /删除业务请求头/ })
    .last()
    .click();
  await expect(key).toHaveCount(1);
  await submit();
  await expect(dialog).toContainText('调用已提交');
  await expect(dialog).toContainText('8001');
  await dialog.getByRole('link', { name: '查看异步任务' }).click();
  await expect(dialog).toContainText('http-callback');
});

test('认证与独立证书绑定可回查，改名不重复，换地址和清空认证分别解绑', async ({ consolePage: page }) => {
  const { dialog, edit, save } = await billing(page);
  const auth = dialog.getByRole('combobox', { name: '认证方式' });
  await edit();
  await choose(page, auth, 'BASIC');
  await choose(page, dialog.getByRole('combobox', { name: '认证凭据' }), '演示服务账号 · USERNAME_PASSWORD');
  await choose(
    page,
    dialog.getByRole('combobox', { name: '独立 mTLS 证书' }),
    '演示 CLIENT_CERTIFICATE · CLIENT_CERTIFICATE'
  );
  await save();
  await expect(dialog).toBeHidden();
  await edit();
  await dialog.getByLabel('Profile 名称').fill('接口回调');
  await save();
  await expect(dialog).toBeHidden();
  await edit();
  await dialog.getByLabel('Base URL').fill('https://billing-new.example.invalid:9443/events');
  await save();
  await expect(dialog).toBeHidden();
  await edit();
  await choose(page, auth, '无认证');
  await save();
  await expect(dialog).toBeHidden();
  await openMenu(page, '/platform/credentials');
  for (const [name, slot, active] of [
    ['演示服务账号', 'HTTP_AUTH', false],
    ['演示 CLIENT_CERTIFICATE', 'HTTP_TLS', true]
  ] as const) {
    await page.locator('main').getByText(name, { exact: true }).click();
    await dialog.getByRole('tab', { name: '资源绑定' }).click();
    const rows = dialog
      .locator('tr[data-row-key]:visible')
      .filter({ hasText: 'HTTP_ENDPOINT_PROFILE · 1' })
      .filter({ hasText: slot });
    await expect(rows).toHaveCount(2);
    await expect(rows.filter({ hasText: 'https://billing.example.com:443' })).toContainText('已解绑');
    await expect(rows.filter({ hasText: 'https://billing-new.example.invalid:9443' })).toContainText(
      active ? '已绑定' : '已解绑'
    );
    await page.keyboard.press('Escape');
    await expect(dialog).toBeHidden();
  }
});

test('计划的端点选择器只列出启用项，搜索停用项为空', async ({ consolePage: page }) => {
  const main = page.locator('main');
  await main.getByText('新增计划').click();
  const dialog = page.getByRole('dialog');
  await choose(page, dialog.getByRole('combobox', { name: '任务模板' }), '调用 HTTP 端点');
  const select = dialog.getByRole('combobox', { name: 'HTTP Profile' });
  await select.press('ArrowDown');
  await expect(select).toHaveAttribute('aria-expanded', 'true');
  const choices = page
    .locator('.ant-select-dropdown:visible')
    .filter({ has: page.locator('[id="' + (await select.getAttribute('aria-controls')) + '"]') });
  await expect(choices).toContainText('Billing API');
  await expect(choices).not.toContainText('Notification API');
  await select.fill('notification-api');
  await expect(choices.locator('.ant-select-item-option')).toHaveCount(0);
  await select.fill('billing-api');
  await choices.getByText('Billing API', { exact: true }).click();
  await expect(dialog).toContainText('Billing API · billing-api');
});

test('HTTP 消息签名拒绝原生签名算法，换用 HMAC 凭据后保留签名配置', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 1440, height: 540 });
  await openMenu(page, '/platform/credentials');
  await button(page.locator('main'), '创建凭据').click();
  const create = page.getByRole('dialog', { name: '创建凭据' });
  await create.getByLabel('凭据编码').fill('http-signing-demo');
  await create.getByLabel('名称', { exact: true }).fill('接口签名');
  await choose(page, create.getByRole('combobox', { name: '材料类型' }), '签名密钥');
  await choose(page, create.getByRole('combobox', { name: '签名算法' }), 'HMAC_SHA256');
  await create.getByLabel('签名密钥', { exact: true }).fill(Buffer.alloc(32).toString('base64'));
  await create.getByText('保存', { exact: true }).click();
  await expect(create).toBeHidden();
  const { dialog, edit, save } = await billing(page);
  await edit();
  await choose(page, dialog.getByRole('combobox', { name: '认证方式' }), 'HTTP_MESSAGE_SIGNATURE');
  const credential = dialog.getByRole('combobox', { name: '认证凭据' });
  await choose(page, credential, '演示 SIGNING_KEY · SIGNING_KEY');
  await dialog.getByLabel('签名 Key ID').fill('demo-key-id');
  const parts = dialog.getByRole('combobox', { name: '签名内容' });
  await parts.press('ArrowDown');
  await page.locator('.ant-select-dropdown:visible').getByTitle('@method', { exact: true }).click();
  await parts.press('Escape');
  await save();
  await expect(dialog.getByRole('alert').filter({ hasText: '保存失败，输入已保留' })).toBeInViewport({ ratio: 0.99 });
  await choose(page, credential, '接口签名 · SIGNING_KEY');
  await save();
  await expect(dialog).toBeHidden();
  await edit();
  await expect(dialog).toContainText('接口签名');
  await expect(dialog.getByLabel('签名 Key ID')).toHaveValue('demo-key-id');
  await expect(dialog).toContainText('@method');
});

test('端点超时拒绝越界与小数，取消保留原值，保存整数边界后列表和编辑器同步', async ({ consolePage: page }) => {
  const { row, dialog, edit, save } = await billing(page);
  await edit();
  const timeout = dialog.getByRole('spinbutton', { name: '超时秒数' });
  const initial = await timeout.inputValue();
  for (const value of ['301', '0', '1.5']) {
    await timeout.fill(value);
    await timeout.press('Tab');
    await expect(timeout).toHaveValue(value);
    await save();
    await expect(dialog.getByText('请输入 1 至 300 的整数')).toBeVisible();
    await expect(timeout).toBeFocused();
  }
  await button(dialog, '取消').click();
  await button(page, '放弃修改').click();
  await expect(dialog).toBeHidden();
  await edit();
  await expect(timeout).toHaveValue(initial);
  await timeout.fill('300');
  await save();
  await expect(dialog).toBeHidden();
  await expect(row).toContainText('300 秒');
  await edit();
  await expect(timeout).toHaveValue('300');
});

for (const width of [1280, 1024, 820, 390]) {
  test('端点地址完整显示并可手动全选复制，重试只使用当前行地址 ' + width, async ({ consolePage: page }) => {
    const copy = await mockClipboard(page, true);
    await openMenu(page, '/platform/http-endpoint-profiles');
    await page.setViewportSize({ width, height: 844 });
    const main = page.locator('main');
    const address = 'https://billing.example.com',
      notify = 'https://notify.example.com';
    const row = (label: string) => main.getByRole('row').or(main.getByRole('article')).filter({ hasText: label });
    const first = row('billing-api');
    const value = first.getByText(address, { exact: true });
    await expect(value).toBeVisible();
    const trigger = button(first, '复制地址');
    if (width === 1280) {
      const cell = first.getByRole('cell').filter({ hasText: address });
      await expect(cell).toBeVisible();
      expect(await value.evaluate((el) => el.getClientRects().length)).toBe(1);
      expect(await trigger.evaluate((el) => el.getBoundingClientRect().top)).toBeLessThan(
        await value.evaluate((el) => el.getBoundingClientRect().bottom)
      );
    }
    await trigger.click({ timeout: 3200 });
    const manual = first.getByRole('textbox', { name: '地址', exact: true });
    await expect(manual).toHaveValue(address);
    await expect(trigger).toBeFocused();
    await trigger.press('Tab');
    await expect(manual).toBeFocused();
    await expect(manual).toBeInViewport({ ratio: 0.98 });
    expect(await manual.evaluate((e: HTMLInputElement) => [e.selectionStart, e.selectionEnd])).toEqual([
      0,
      address.length
    ]);
    await copy(first, '复制地址', address);
    await expect(manual).toBeHidden();
    await copy(row('notification-api'), '复制地址', notify);
    expect(await main.evaluate((el) => el.scrollWidth - el.clientWidth)).toBeLessThanOrEqual(1);
  });
}

test('端点更换为长路径后卡片和表格均可查看、全选和复制完整新地址', async ({ consolePage: page }) => {
  const { dialog, edit, save } = await billing(page);
  const address = 'https://billing.example.invalid/integrations/' + 'long-connection'.repeat(8) + '/callback';
  await edit();
  await dialog.getByLabel('Base URL').fill(address);
  await save();
  await expect(dialog).toBeHidden();
  const copy = await mockClipboard(page, true);
  for (const width of [360, 1440]) {
    await page.setViewportSize({ width, height: 820 });
    const main = page.locator('main');
    const record = main.getByRole(width === 360 ? 'article' : 'row').filter({ hasText: 'billing-api' });
    const text = record.getByText(address, { exact: true });
    await expect(text).toBeVisible();
    await expect.poll(() => record.evaluate((el) => el.scrollWidth - el.clientWidth)).toBeLessThanOrEqual(1);
    const copyButton = button(record, '复制地址');
    if (width === 360) {
      await copyButton.click();
      const manual = record.getByRole('textbox', { name: '地址' });
      await expect(manual).toHaveValue(address);
      await copyButton.press('Tab');
      await expect(manual).toBeFocused();
      expect(await manual.evaluate((input: HTMLInputElement) => input.selectionEnd)).toBe(address.length);
    }
    await copy(record, '复制地址', address);
    await expect(record.getByRole('button', { name: '已复制' })).toBeVisible();
    await expect(dialog).toBeHidden();
  }
});
