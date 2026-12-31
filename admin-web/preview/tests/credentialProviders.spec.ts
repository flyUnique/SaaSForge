import { expect, type Locator, type Page } from '@playwright/test';
import { choose, mockClipboard, selectMenu, test, expectReadyButton } from './console';
import { openProviders, settings } from './credentialSettings';

test.beforeEach(async ({ consolePage: page }) => openProviders(page));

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

test('存储修订切换 MinIO 和 COS 时清除独立区域，地址无效保留草稿，绑定后不可再次绑定', async ({
  consolePage: page
}) => {
  const drawer = await settings(page, '对象存储目标');
  const register = drawer.getByRole('button', { name: '登记存储修订' });
  await register.click();
  const form = page.getByRole('dialog', { name: '登记存储修订', exact: true });
  const save = form.getByRole('button', { name: /^登\s*记$/ });
  await save.click();
  const bucket = form.getByLabel('存储桶');
  await expect(bucket).toBeFocused();
  await bucket.fill('qa-assets-1250000011');
  const provider = form.getByLabel('存储服务商');
  const bounded = form.getByLabel('MinIO 有界读签名区域');
  await bounded.fill('read-test');
  await choose(page, provider, '腾讯云 COS');
  await expect(bounded).toBeHidden();
  await choose(page, provider, 'MinIO');
  await expect(bounded).toHaveValue('');
  await choose(page, provider, '腾讯云 COS');
  const endpoint = form.getByLabel('存储端点');
  await endpoint.fill('https://cos.ap-guangzhou.myqcloud.com/folder');
  await form.getByLabel('SDK 区域').fill('ap-guangzhou');
  await save.click();
  await expect(form).toContainText('存储目标参数无效，请核对后重试');
  await expect(bucket).toHaveValue('qa-assets-1250000011');
  await endpoint.fill('https://cos.ap-guangzhou.myqcloud.com');
  await save.click();
  await expect(form).toBeHidden();
  const card = drawer.locator('.ant-list-item').first();
  await expect(card).toContainText('腾讯云 COS · qa-assets-1250000011');
  await expect(card).not.toContainText('read-test');
  const open = card.getByRole('button', { name: /配置修订/ });
  await open.click();
  const revision = page.getByRole('dialog', { name: /配置修订 · 腾讯云 COS/ });
  await choose(page, revision.getByRole('combobox', { name: /存储修订/ }), '云服务 TENCENT · TENCENT');
  await revision.getByText('绑定凭据', { exact: true }).click();
  await expect(revision.getByText('选择当前修订')).toBeVisible();
  await expect(revision.getByRole('combobox')).toHaveCount(0);
  await revision.getByText('解除凭据绑定').click();
  const pop = page.locator('.ant-popover:visible');
  await pop.getByText('取消', { exact: true }).click();
  await expect(revision.getByRole('button', { name: '解除凭据绑定' })).toBeFocused();
  await revision.getByText('解除凭据绑定').click();
  await pop.getByText('确认解除').click();
  await expect(revision).toBeHidden();
  await expect(open).toHaveCount(0);
  await expect(card).toContainText('暂无可用绑定');
  await drawer.getByRole('button', { name: '关闭' }).last().click();
  await expect(drawer).toBeHidden();
  await settings(page, '对象存储目标');
  await expect(card).toContainText('暂无可用绑定');
  await expect(open).toHaveCount(0);
});

test('绑定材料已停用时不能切换当前存储目标，恢复后可重新选择', async ({ consolePage: page }) => {
  const drawer = await settings(page, '对象存储目标');
  const open = drawer.getByRole('button', { name: '配置修订 · MinIO · archive · 修订 12' });
  await open.click();
  const detail = page.getByRole('dialog', { name: '配置修订 · MinIO · archive · 修订 12' });
  await choose(
    page,
    detail.getByRole('combobox', { name: '存储修订 12 凭据' }),
    '演示 AWS_ACCESS_KEY · AWS_ACCESS_KEY'
  );
  await detail.getByText('绑定凭据', { exact: true }).click();
  await expect(detail.getByText('选择当前修订')).toBeVisible();
  const row = page.locator('main tr[data-row-key]:visible').filter({ hasText: 'platform-aws-access-key' });
  for (const action of ['停用', '启用']) {
    await detail.getByRole('button', { name: '关闭' }).last().click();
    await expect(detail).toBeHidden();
    await drawer.getByRole('button', { name: '关闭' }).last().click();
    await expect(drawer).toBeHidden();
    await row.getByText(action, { exact: true }).click();
    await page.getByText(action + '凭据', { exact: true }).click();
    await expect(row).toContainText('已' + action);
    await settings(page, '对象存储目标');
    await open.click();
    await detail.getByText('选择当前修订').click();
    await page.locator('.ant-popover:visible').getByText('确认选择').click();
    if (action === '停用') {
      await expect(detail).toContainText('此修订绑定的凭据不可用');
      await expect(drawer.locator('.ant-list-item').filter({ hasText: 'documents' })).toContainText('当前选择');
    }
  }
  await expect(detail).toBeHidden();
  await expect(open).toHaveCount(0);
  await expect(drawer.locator('.ant-list-item').filter({ hasText: 'archive' })).toContainText('当前选择');
});

test('当前存储引用阻止轮换，取消后材料不变，仍可按现有绑定查看', async ({ consolePage: page }) => {
  await page.setViewportSize({ width: 1440, height: 540 });
  const row = page.locator('main tr[data-row-key]:visible').filter({ hasText: 'platform-aws-access-key' });
  await row.getByText('替换材料').click();
  const form = page.getByRole('dialog', { name: '整体替换材料' });
  await form.getByLabel('Access Key ID', { exact: true }).fill('local-storage');
  await form.getByLabel('Secret Access Key', { exact: true }).fill('local-mock-material');
  await form.getByRole('button', { name: /保\s*存/ }).click();
  const error = form.getByRole('alert').filter({ hasText: '输入已保留' });
  await expect(error).toBeInViewport({ ratio: 0.99 });
  await expect(error).toBeFocused();
  await form.getByText('取消', { exact: true }).click();
  await page.getByText('放弃修改', { exact: true }).click();
  await expect(form).toBeHidden();
  await row.getByText('演示 AWS_ACCESS_KEY').click();
  const detail = page.getByRole('dialog', { name: '演示 AWS_ACCESS_KEY' });
  await expect(detail.getByRole('article')).toHaveCount(1);
  await detail.getByRole('button', { name: '关闭' }).last().click();
  const drawer = await settings(page, '对象存储目标');
  await expect(drawer.locator('.ant-list-item').filter({ hasText: 'documents' })).toContainText('材料版本 1');
});

test('登记 MinIO 保留独立区域，重新进入后选择凭据再放弃，目标仍待绑定', async ({ consolePage: page }) => {
  const drawer = await settings(page, '对象存储目标');
  await drawer.getByRole('button', { name: '登记存储修订' }).click();
  const form = page.getByRole('dialog', { name: '登记存储修订', exact: true });
  await form.getByLabel('存储桶').fill('qa-inbox');
  await form.getByLabel('存储端点').fill('https://storage.example.invalid');
  await form.getByLabel('SDK 区域').fill('us-east-1');
  await form.getByLabel('MinIO 有界读签名区域').fill('us-west-2');
  await form.getByRole('button', { name: /^登\s*记$/ }).click();
  await expect(form).toBeHidden();
  await drawer.getByRole('button', { name: '关闭' }).last().click();
  await expect(drawer).toBeHidden();
  await settings(page, '对象存储目标');
  const card = drawer.locator('.ant-list-item').first();
  await expect(card).toContainText('qa-inbox');
  await expect(card).toContainText('us-west-2');
  const open = card.getByRole('button', { name: /配置修订 · MinIO · qa-inbox/ });
  await open.click();
  const revision = page.getByRole('dialog', { name: /配置修订 · MinIO · qa-inbox/ });
  await choose(page, revision.getByRole('combobox', { name: /存储修订/ }), '演示 AWS_ACCESS_KEY · AWS_ACCESS_KEY');
  await revision.getByRole('button', { name: '关闭' }).last().click();
  await page.getByText('继续编辑', { exact: true }).click();
  await expect(revision.getByText('绑定凭据', { exact: true })).toBeVisible();
  await expect(revision.getByRole('button', { name: '绑定凭据', exact: true })).toBeEnabled();
  await revision.getByRole('button', { name: '关闭' }).last().click();
  await page.getByText('放弃修改', { exact: true }).click();
  await expect(open).toBeFocused();
  await open.click();
  await expect(revision.getByRole('button', { name: '绑定凭据', exact: true })).toBeDisabled();
});

for (const width of [390, 1366]) {
  test('服务配置菜单按键浏览、Esc 和三类抽屉逐层关闭均回到原按钮 ' + width, async ({ consolePage: page }) => {
    await page.setViewportSize({ width, height: 810 });
    const trigger = page.getByRole('button', { name: '服务配置', exact: true });
    const item = (name: string) => page.getByRole('menuitem', { name, exact: true });
    const areas = ['HTTP 服务商', '对象存储目标', '原生供应商凭据'];
    const first = item(areas[0]);
    await trigger.press('ArrowDown');
    await expect(first).toBeFocused();
    await expect(trigger).toHaveAttribute('aria-expanded', 'true');
    await page.keyboard.press('Escape');
    await expect(first).toBeHidden();
    await expect(trigger).toBeFocused();
    for (const [index, area] of areas.entries()) {
      await trigger.press('Enter');
      await expect(first).toBeFocused();
      for (let step = 0; step < index; step++) await page.keyboard.press('ArrowDown');
      await expect(item(area)).toBeFocused();
      await page.keyboard.press('Enter');
      const drawer = page.getByRole('dialog', { name: area, exact: true });
      await expect(drawer).toBeVisible();
      await expect(first).toBeHidden();
      if (index === 1) await drawer.getByText('关闭', { exact: true }).click();
      else if (index === 2) await drawer.getByLabel('关闭', { exact: true }).click();
      else await page.keyboard.press('Escape');
      await expect(drawer).toBeHidden();
      await expectReadyButton(trigger);
      await expect(trigger).toHaveAttribute('aria-expanded', 'false');
    }
  });
}

async function openCloudCredential(page: Page) {
  await page.setViewportSize({ width: 657, height: 989 });
  const create = page.getByRole('button', { name: '创建凭据', exact: true });
  const dialog = page.getByRole('dialog', { name: '创建凭据' });
  await create.click();
  await dialog.getByLabel('凭据编码').fill('check-expiry');
  await dialog.getByLabel('名称', { exact: true }).fill('时间核对演示');
  await choose(page, dialog.getByRole('combobox', { name: '材料类型', exact: true }), '云服务 Access Key');
  await choose(page, dialog.getByRole('combobox', { name: '云厂商', exact: true }), 'ALIYUN');
  const active = page.getByRole('dialog');
  const sts = active.getByRole('textbox', { name: 'STS 到期时间', exact: true });
  const expiry = active.getByRole('textbox', { name: '材料到期时间', exact: true });
  const save = active.getByRole('button', { name: '保存', exact: true });
  const fill = async () => {
    await active.getByRole('textbox', { name: 'Access Key ID', exact: true }).fill('demo-only-id');
    await active.getByRole('textbox', { name: 'Secret Access Key', exact: true }).fill('demo-only-value');
    await active.getByRole('textbox', { name: 'STS Session Token', exact: true }).fill('demo-only-session');
    await sts.fill('2096-02-12T09:00:00+08:00');
    await expiry.fill('2099-12-03T00:00:00Z');
  };
  await fill();
  const row = page.getByRole('article', { name: '时间核对演示', exact: true });
  const rotate = row.getByRole('button', { name: '替换材料', exact: true });
  return { create, dialog, row, rotate, sts, expiry, save, fill };
}

test('云凭据到期取材料和 STS 中较早的时间，轮换只影响新版本，关闭返回原行', async ({ consolePage: page }) => {
  const { create, dialog, row, rotate, expiry, save, fill } = await openCloudCredential(page);
  await save.click();
  await expect(dialog).toBeHidden();
  await expect(create).toBeFocused();
  await expect(row).toContainText('2096-02-');
  await rotate.click();
  await expect(expiry).toHaveValue('');
  await fill();
  await expiry.fill('2094-11-25T14:30:00Z');
  await save.click();
  await expect(rotate).toBeFocused();
  await expect(row).toContainText('2094-11-');
  const name = row.getByRole('button', { name: '时间核对演示', exact: true });
  await name.click();
  const detail = page.getByRole('dialog', { name: '时间核对演示' });
  await expect(detail.getByRole('article', { name: '材料版本 1' })).toContainText('2096-02-');
  await expect(detail.getByRole('article', { name: '材料版本 2' })).toContainText('2094-11-');
  await detail.getByRole('button', { name: '切换为表格视图' }).click();
  const versions = detail.getByRole('tabpanel', { name: '版本' });
  await expect(versions.getByRole('row').filter({ hasText: 'CLOUD_ACCESS_KEY' })).toHaveCount(2);
  await expect(versions).toContainText('2096-02-');
  await expect(versions).toContainText('2094-11-');
  await page.keyboard.press('Escape');
  await expect(name).toBeFocused();
});

test('错误日历、无时区或过期不能新建或替换，修正后可继续填写，取消不产生新版本', async ({ consolePage: page }) => {
  const { dialog, row, rotate, sts, expiry, save, fill } = await openCloudCredential(page);
  await sts.fill('2099-02-29T08:10:00Z');
  await expiry.fill('2020-01-01');
  await save.click();
  await expect(dialog.getByText('请输入含时区的 ISO 时间', { exact: true })).toHaveCount(2);
  await expect(sts).toBeFocused();
  await expect(row).toHaveCount(0);
  await sts.fill('2020-01-01T09:00:00+08:00');
  await expiry.fill('2099-01-01T00:00:00+18:30');
  await save.click();
  await expect(dialog).toContainText('到期时间必须晚于当前时间');
  await expect(dialog.getByText('请输入含时区的 ISO 时间', { exact: true })).toHaveCount(1);
  await expect(sts).toBeFocused();
  await sts.fill('2098-01-01T00:00:00Z');
  await expiry.clear();
  await save.click();
  await expect(row).toContainText('2098-01-');
  await rotate.click();
  await fill();
  await expiry.fill('2020-01-01');
  await save.click();
  const edit = page.getByRole('dialog', { name: '整体替换材料' });
  await expect(edit).toContainText('请输入含时区的 ISO 时间');
  await expect(expiry).toBeFocused();
  await expiry.fill('2020-01-01T00:00:00Z');
  await save.click();
  await expect(edit).toContainText('到期时间必须晚于当前时间');
  await expect(expiry).toBeFocused();
  await edit.getByRole('button', { name: '取消' }).click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(rotate).toBeFocused();
  await expect(row).toContainText('2098-01-');
  await row.getByRole('button', { name: '时间核对演示', exact: true }).click();
  await expect(page.getByRole('article', { name: '材料版本 1' })).toContainText('2098-01-');
  await expect(page.getByRole('article', { name: '材料版本 2' })).toHaveCount(0);
});

async function checkManualCopy(page: Page, drawer: Locator, card: Locator, label: string, expected: string) {
  const copy = await mockClipboard(page, true);
  await card.getByRole('button', { name: '复制' + label, exact: true }).click();
  const field = card.getByRole('textbox', { name: label, exact: true });
  await expect(field).toHaveValue(expected);
  await expect(drawer.getByText('无法自动复制，请选择下方内容手动复制')).toHaveCount(1);
  await field.click();
  expect(
    await field.evaluate((input: HTMLInputElement) => input.value.slice(input.selectionStart!, input.selectionEnd!))
  ).toBe(expected);
  await expect
    .poll(() => drawer.locator('.ant-drawer-body').evaluate((node) => node.scrollWidth - node.clientWidth))
    .toBeLessThanOrEqual(1);
  await copy(card, '复制' + label, expected);
  await expect(field).toBeHidden();
  return copy;
}

for (const width of [320, 1366]) {
  test('复制服务商地址、ID 和绑定后的凭据 ID，解除后即时收回凭据入口 ' + width, async ({ consolePage: page }) => {
    await page.setViewportSize({ width, height: 808 });
    const drawer = await settings(page, 'HTTP 服务商');
    const card = drawer.locator('.ant-list-item').filter({ hasText: 'chat.example.com' });
    const copy = await checkManualCopy(page, drawer, card, '服务地址', 'https://chat.example.com/v1');
    await copy(card, '复制服务商 ID', '5803');
    const credential = card.getByRole('button', { name: '复制凭据 ID' });
    await expect(credential).toBeHidden();
    await card.getByText('绑定凭据', { exact: true }).click();
    const bind = page.getByRole('dialog', { name: '绑定凭据', exact: true });
    const field = bind.getByRole('combobox', { name: 'chat 凭据' });
    await choose(page, field, '演示 BEARER_TOKEN · BEARER_TOKEN');
    await bind.getByText('确认绑定').click();
    await expect(bind).toBeHidden();
    await copy(card, '复制凭据 ID', '702');
    await card.getByText('解除凭据绑定').click();
    const confirm = page.locator('.ant-popover:visible');
    await confirm.getByText('取消', { exact: true }).click();
    await expect(card.getByText('已绑定', { exact: true })).toBeVisible();
    await card.getByText('解除凭据绑定').click();
    await confirm.getByText('解除绑定', { exact: true }).click();
    await expect(credential).toBeHidden();
    await expect(card.getByText('待绑定', { exact: true })).toBeVisible();
    await card.getByText('修订连接').click();
    const editor = page.getByRole('dialog', { name: '修订连接', exact: true });
    await choose(page, editor.getByLabel('凭据类型'), 'API Key');
    await editor.getByText('保存新修订').click();
    await expect(editor).toBeHidden();
    await card.getByText('绑定凭据', { exact: true }).click();
    await field.press('ArrowDown');
    const dropdown = await selectMenu(page, field);
    await expect(dropdown.getByTitle('演示 BEARER_TOKEN · BEARER_TOKEN')).toHaveCount(0);
    await dropdown.getByTitle('演示 API_KEY · API_KEY').click();
    await bind.getByText('确认绑定').click();
    await expect(bind).toBeHidden();
    await copy(card, '复制凭据 ID', '703');
  });

  test('多条存储修订手动复制只展开当前端点，重试和切换修订取各自完整地址 ' + width, async ({ consolePage: page }) => {
    await page.setViewportSize({ width, height: 808 });
    const drawer = await settings(page, '对象存储目标');
    const cards = drawer.locator('.ant-card');
    const archive = cards.filter({ hasText: 'archive.example.com' });
    const storage = cards.filter({ hasText: 'storage.example.com' });
    const copy = await checkManualCopy(page, drawer, archive, '存储端点', 'https://archive.example.com');
    await copy(storage, '复制存储端点', 'https://storage.example.com');
    await drawer.getByRole('button', { name: '关闭' }).last().click();
    await expect(drawer).toBeHidden();
    await expect(page.getByRole('button', { name: '服务配置' })).toBeFocused();
  });
}

for (const afterSelection of [false, true]) {
  test(
    afterSelection
      ? '选择后绑定前到期不落库，更换有效凭据可完成绑定'
      : '启用但已过期凭据仍可查看，在服务商选择器中禁用',
    async ({ consolePage: page }) => {
      const now = Date.now();
      await page.clock.setFixedTime(now);
      await page.getByRole('button', { name: '创建凭据', exact: true }).click();
      const editor = page.getByRole('dialog', { name: '创建凭据' });
      await editor.getByLabel('凭据编码').fill('expiry-selection');
      await editor.getByLabel('名称', { exact: true }).fill('有效期测试');
      await choose(page, editor.getByRole('combobox', { name: '材料类型', exact: true }), 'Bearer Token');
      await editor.getByLabel('Token', { exact: true }).fill('demo-only-value');
      await editor
        .getByRole('textbox', { name: '材料到期时间', exact: true })
        .fill(new Date(now + 60000).toISOString());
      await editor.getByRole('button', { name: '保存', exact: true }).click();
      await expect(editor).toBeHidden();
      await expect(page.getByRole('button', { name: '有效期测试', exact: true })).toBeVisible();
      if (!afterSelection) await page.clock.setFixedTime(now + 60000);
      const drawer = await settings(page, 'HTTP 服务商');
      await drawer.getByText('绑定凭据', { exact: true }).click();
      const bind = page.getByRole('dialog', { name: '绑定凭据', exact: true });
      const field = bind.getByRole('combobox', { name: 'chat 凭据' });
      const submit = bind.getByText('确认绑定');
      if (afterSelection) {
        await choose(page, field, '有效期测试 · BEARER_TOKEN');
        await page.clock.setFixedTime(now + 60000);
        await submit.click();
        await expect(bind.getByText('当前凭据已停用或过期，请重新选择')).toBeVisible();
        await expect(field).toBeFocused();
        await expect(drawer.getByText('待绑定', { exact: true })).toBeVisible();
      }
      await field.press('ArrowDown');
      const dropdown = await selectMenu(page, field);
      await expect(dropdown.getByTitle('有效期测试 · BEARER_TOKEN（不可用）')).toHaveClass(/option-disabled/);
      await dropdown.getByTitle('演示 BEARER_TOKEN · BEARER_TOKEN').click();
      await submit.click();
      await expect(bind).toBeHidden();
      await expect(drawer.getByText('已绑定', { exact: true })).toBeVisible();
      await expect(drawer.getByText('702', { exact: true })).toBeVisible();
    }
  );
}
