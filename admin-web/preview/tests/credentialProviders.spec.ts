import { expect, type Page } from '@playwright/test';
import { choose, openMenu, test } from './console';

test.beforeEach(async ({ consolePage: page }) => {
  await openMenu(page, '/platform/credentials');
  await page.getByRole('tab', { name: '平台全局凭据' }).click();
});
async function settings(page: Page, area: string) {
  await page.getByText('服务配置').click();
  await page.getByRole('menuitem', { name: area, exact: true }).click();
  return page.getByRole('dialog', { name: area, exact: true });
}

async function httpEditor(page: Page, protocol?: string) {
  const drawer = await settings(page, 'HTTP 服务商');
  const register = drawer.getByRole('button', { name: '登记服务商' });
  await register.click();
  const form = page.getByRole('dialog', { name: '登记服务商', exact: true });
  const save = form.getByText('保存', { exact: true });
  if (protocol) await choose(page, form.getByLabel('协议'), protocol);
  const endpoint = form.locator('#endpoint');
  const code = form.locator('#providerCode');
  const cards = drawer.locator('.ant-list-item');
  return { drawer, register, form, code, endpoint, save, cards };
}

test('模型目录按完整 GET 地址登记，取消不写入，关闭后顺序与地址保持', async ({ consolePage: page }) => {
  const { drawer, register, form, code, endpoint, save, cards } = await httpEditor(page, 'OpenAI 模型目录');
  await expect(form.getByLabel('完整 GET 地址')).toBeVisible();
  await code.fill('models-demo');
  await endpoint.fill('https://models.example.invalid/v1/models');
  await form.getByText('取消', { exact: true }).click();
  await page.getByText('放弃修改', { exact: true }).click();
  await expect(form).toBeHidden();
  await expect(register).toBeFocused();
  await expect(cards).toHaveCount(1);
  await register.click();
  await expect(code).toHaveValue('');
  await choose(page, form.getByLabel('协议'), 'OpenAI 模型目录');
  await code.fill('invalid code');
  await endpoint.fill('https://models.example.invalid/v1');
  await save.click();
  await expect(code).toBeFocused();
  await code.fill('models-demo');
  await save.click();
  await expect(endpoint).toBeFocused();
  await expect(form).toContainText('/models');
  await endpoint.fill('HTTPS://Models.Example.Invalid:443/v1/models');
  await save.click();
  await expect(form).toBeHidden();
  await expect(cards).toHaveCount(2);
  await expect(cards.last()).toContainText('models-demo');
  await expect(cards.last()).toContainText('GET 地址');
  await expect(cards.last()).toContainText('https://models.example.invalid/v1/models');
  await drawer.getByRole('button', { name: '关闭' }).last().click();
  await expect(drawer).toBeHidden();
  await settings(page, 'HTTP 服务商');
  await expect(cards.first()).toContainText('chat');
  await expect(cards.last()).toContainText('GET 地址');
});

test('同一服务商可登记不同端点，规范化后重复登记保留输入，原样修订保留绑定', async ({ consolePage: page }) => {
  const { drawer, form, code, endpoint, save, cards } = await httpEditor(page);
  await code.fill('chat');
  await endpoint.fill('https://CHAT.example.com:443/v1');
  await save.click();
  await expect(form).toContainText('输入已保留');
  await expect(code).toHaveValue('chat');
  await endpoint.fill('https://chat.example.invalid/v2');
  await save.click();
  await expect(form).toBeHidden();
  await expect(cards).toHaveCount(2);
  const card = cards.filter({ hasText: 'https://chat.example.invalid/v2' });
  await card.getByText('绑定凭据', { exact: true }).click();
  const bind = page.getByRole('dialog', { name: '绑定凭据', exact: true });
  await bind.getByText('确认绑定').click();
  await expect(bind).toContainText('请选择凭据');
  await choose(page, bind.getByRole('combobox', { name: 'chat 凭据' }), '演示 API_KEY · API_KEY');
  await bind.getByText('确认绑定').click();
  await expect(card).toContainText('已绑定');
  const edit = page.getByRole('dialog', { name: '修订连接', exact: true });
  await card.getByText('修订连接').click();
  await edit.getByLabel('完整 POST 地址').fill('https://CHAT.example.invalid:443/v2');
  await edit.getByText('保存新修订').click();
  await expect(edit).toBeHidden();
  await expect(card).toContainText('已绑定');
  await expect(cards.first()).toContainText('待绑定');
  await card.getByText('修订连接').click();
  await edit.getByLabel('完整 POST 地址').fill('https://chat.example.invalid/v3');
  await edit.getByText('保存新修订').click();
  await expect(cards.last()).toContainText('https://chat.example.invalid/v3');
  await expect(cards.last()).toContainText('待绑定');
  await drawer.getByRole('button', { name: '关闭' }).last().click();
  await expect(drawer).toBeHidden();
  await settings(page, 'HTTP 服务商');
  await expect(cards.last()).toContainText('https://chat.example.invalid/v3');
});

test('自定义 OCR 锁定服务商编码，限制查询参数，修订时继续按 OCR 规则校验', async ({ consolePage: page }) => {
  const { form, code, endpoint, save, cards } = await httpEditor(page, '自定义 HTTP OCR');
  await expect(code).toHaveCount(0);
  for (const address of [
    'http://ocr.example.invalid/read',
    'https://ocr.example.invalid/read?unknown=value',
    'https://ocr.example.invalid/read?language=zh&language=en'
  ]) {
    await endpoint.fill(address);
    await save.click();
    await expect(endpoint).toBeFocused();
    await expect(endpoint).toHaveAttribute('aria-invalid', 'true');
  }
  const valid = 'https://ocr.example.invalid/read?language=zh&version=2';
  await endpoint.fill(valid);
  await save.click();
  await expect(form).toBeHidden();
  const card = cards.filter({ hasText: 'custom-http' });
  await expect(card).toContainText(valid);
  await card.getByText('修订连接').click();
  const editor = page.getByRole('dialog', { name: '修订连接' });
  await expect(editor.getByLabel('协议')).toBeDisabled();
  await editor.getByLabel('完整 POST 地址').fill('https://ocr.example.invalid/read?format=pdf');
  await editor.getByText('保存新修订').click();
  await expect(card).toContainText('format=pdf');
  await expect(card.getByRole('button', { name: '修订连接' })).toBeFocused();
});
