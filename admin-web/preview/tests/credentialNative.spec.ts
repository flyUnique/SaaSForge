import { generateKeyPairSync } from 'node:crypto';
import { expect, type Page } from '@playwright/test';
import { choose, mockClipboard, selectMenu, test } from './console';
import { openProviders, settings } from './credentialSettings';

test.beforeEach(async ({ consolePage: page }) => openProviders(page));

async function nativeProvider(page: Page, name: string) {
  const drawer = await settings(page, '原生供应商凭据');
  await drawer.getByText(name, { exact: true }).click();
  return drawer;
}

test('短信供应商登记校验和取消，连续新增修订从最新配置继承，取消新修订不影响历史', async ({ consolePage: page }) => {
  const drawer = await nativeProvider(page, '腾讯云短信');
  const register = drawer.getByRole('button', { name: '登记短信供应商' });
  const form = page.getByRole('dialog', { name: '登记短信供应商', exact: true });
  await register.click();
  await form.getByLabel('短信供应商编码').fill('draft-only');
  await form.getByText('取消', { exact: true }).click();
  await page.getByText('放弃修改', { exact: true }).click();
  await expect(register).toBeFocused();
  await register.click();
  const code = form.getByLabel('短信供应商编码');
  await expect(code).toHaveValue('');
  await code.fill('regional');
  await form.getByLabel('短信 SDK AppID').fill('1400000001');
  const template = form.getByLabel('供应商模板 ID（逗号分隔）');
  await template.fill('10，x');
  const save = form.getByText('登记', { exact: true });
  await save.click();
  await expect(template).toBeFocused();
  await template.fill('1200，1200');
  const region = form.getByLabel('腾讯云地域');
  await region.fill('ap Shanghai');
  await save.click();
  await expect(region).toBeFocused();
  await region.fill('ap-shanghai');
  await form.getByLabel('短信签名').fill('模拟消息');
  await save.click();
  await expect(form).toBeHidden();
  const open = drawer.getByRole('button', { name: '配置供应商 · regional' });
  await open.click();
  const detail = page.getByRole('dialog', { name: '配置供应商 · regional' });
  const add = detail.getByText('新增供应商修订', { exact: true });
  const editor = page.getByRole('dialog', { name: '新增供应商修订', exact: true });
  for (const [from, to] of [
    ['1200', '1201'],
    ['1201', '1202']
  ]) {
    await add.click();
    await expect(editor.getByLabel('短信供应商编码')).toBeDisabled();
    await expect(editor.getByLabel('短信签名')).toHaveValue('模拟消息');
    const field = editor.getByLabel('供应商模板 ID（逗号分隔）');
    await expect(field).toHaveValue(from);
    await field.fill(to);
    await editor.getByText('保存新修订').click();
    await expect(editor).toBeHidden();
    await expect(detail.locator('.ant-list-item').first()).toContainText('模板 ' + to);
  }
  await add.click();
  await expect(editor.getByLabel('供应商模板 ID（逗号分隔）')).toHaveValue('1202');
  await editor.getByLabel('腾讯云地域').fill('ap-nanjing');
  await editor.getByText('取消', { exact: true }).click();
  await page.getByText('放弃修改', { exact: true }).click();
  await expect(editor).toBeHidden();
  await expect(detail).not.toContainText('ap-nanjing');
  await expect(detail.getByText('待绑定凭据')).toHaveCount(3);
  await detail.getByRole('button', { name: '关闭' }).last().click();
  await expect(open).toBeFocused();
});

test('短信派发选择随解绑和撤销授权失效，重开可重新绑定并重新授权', async ({ consolePage: page }) => {
  const drawer = await nativeProvider(page, '腾讯云短信');
  const open = drawer.getByRole('button', { name: /配置供应商 · notification/ });
  await open.click();
  const detail = page.getByRole('dialog', { name: /配置供应商 · notification/ });
  const bind = async () => {
    await choose(page, detail.getByRole('combobox', { name: /腾讯云短信凭据/ }), '云服务 TENCENT · TENCENT');
    await detail.getByText('绑定短信凭据').click();
    await expect(detail.getByText('解除绑定', { exact: true })).toBeVisible();
  };
  await bind();
  const app = detail.getByRole('combobox', { name: '短信授权 App' });
  await choose(page, app, '管理后台');
  await detail.getByText('授权使用').click();
  const revision = detail.getByRole('combobox', { name: '短信派发修订' });
  const select = detail.getByRole('button', { name: '设为 App 当前修订' });
  await choose(page, revision, '修订 1');
  await select.click();
  await expect(detail).toContainText('使用修订 1');
  await detail.getByText('解除绑定', { exact: true }).click();
  const pop = page.locator('.ant-popover:visible');
  await pop.getByText('确定', { exact: true }).click();
  await expect(detail).toContainText('待绑定凭据');
  await expect(detail).not.toContainText('使用修订 1');
  await expect(select).toBeDisabled();
  await detail.getByText('撤销授权', { exact: true }).click();
  await pop.getByText('取消', { exact: true }).click();
  await expect(revision).toBeVisible();
  await detail.getByText('撤销授权', { exact: true }).click();
  await pop.getByText('确定', { exact: true }).click();
  await expect(detail).toContainText('暂无授权 App');
  await expect(revision).toBeHidden();
  await detail.getByRole('button', { name: '关闭' }).last().click();
  await expect(open).toBeFocused();
  await open.click();
  await bind();
  await choose(page, app, '管理后台');
  await detail.getByText('授权使用').click();
  await expect(detail).toContainText('使用修订 1');
  await expect(select).toBeDisabled();
});

test('短信已选修订在全局凭据停用期间不可用，启用后恢复，保留 App 和绑定关系', async ({ consolePage: page }) => {
  const drawer = await nativeProvider(page, '腾讯云短信');
  const open = drawer.getByRole('button', { name: /配置供应商 · notification/ });
  await open.click();
  const detail = page.getByRole('dialog', { name: /配置供应商 · notification/ });
  await choose(page, detail.getByRole('combobox', { name: /腾讯云短信凭据/ }), '云服务 TENCENT · TENCENT');
  await detail.getByText('绑定短信凭据').click();
  await choose(page, detail.getByRole('combobox', { name: '短信授权 App' }), '管理后台');
  await detail.getByText('授权使用').click();
  await choose(page, detail.getByRole('combobox', { name: '短信派发修订' }), '修订 1');
  await detail.getByText('设为 App 当前修订').click();
  await expect(detail).toContainText('使用修订 1');
  for (const action of ['停用', '启用']) {
    for (const d of [detail, drawer]) {
      await d.getByRole('button', { name: '关闭' }).last().click();
      await expect(d).toBeHidden();
    }
    const row = page.locator('main tr[data-row-key]:visible').filter({ hasText: 'cloud-tencent' });
    await row.getByText(action, { exact: true }).click();
    await page.getByText(action + '凭据', { exact: true }).click();
    await expect(row).toContainText('已' + action);
    await nativeProvider(page, '腾讯云短信');
    await expect(drawer).toContainText(action === '停用' ? '最新修订凭据不可用' : '最新修订可用');
    await open.click();
    await expect(detail).toContainText(action === '停用' ? '修订 1 不可用' : '使用修订 1');
    await expect(detail).toContainText('凭据 710');
  }
});

test('华为云 OCR 登记校验地域、主机和项目，激活后回查独立部署参数', async ({ consolePage: page }) => {
  const drawer = await nativeProvider(page, '原生 OCR 供应商');
  const register = drawer.getByRole('button', { name: '登记 OCR 供应商修订' });
  await register.click();
  const form = page.getByRole('dialog', { name: '登记 OCR 供应商修订' });
  await choose(page, form.getByLabel('OCR 供应商'), '华为云');
  const origin = form.getByLabel('供应商 HTTPS 地址');
  await origin.fill('https://ocr.cn-north-4.myhuaweicloud.com');
  await form.getByLabel('OCR 地域').fill('cn-north-1');
  const project = form.getByLabel('华为云项目 ID');
  await project.fill('bad name');
  const save = form.getByText('登记', { exact: true });
  await save.click();
  await expect(origin).toBeFocused();
  await expect(form).toContainText('ocr.cn-north-1.myhuaweicloud.com');
  await origin.fill('https://ocr.cn-north-1.myhuaweicloud.com');
  await save.click();
  await expect(project).toBeFocused();
  await project.fill('qa-huawei');
  await choose(page, form.getByLabel('文字识别方式'), '银行回单');
  await form.getByRole('switch', { name: '单一方向识别' }).click();
  await form.getByRole('switch', { name: '去除印章' }).click();
  await save.click();
  await expect(form).toBeHidden();
  await expect(register).toBeFocused();
  const card = drawer.locator('.ant-list-item').first();
  await expect(card).toContainText('华为云');
  await expect(card).toContainText('https://ocr.cn-north-1.myhuaweicloud.com:443');
  const open = card.getByRole('button', { name: /配置修订/ });
  await open.click();
  const detail = page.getByRole('dialog', { name: /配置修订 · 华为云/ });
  const bind = detail.getByRole('button', { name: '绑定 OCR 凭据' });
  await choose(page, detail.getByRole('combobox', { name: '华为云 OCR 凭据' }), '云服务 HUAWEI · HUAWEI');
  await bind.click();
  await expect(bind).toBeHidden();
  const activate = detail.getByRole('button', { name: '激活修订' });
  await expect(activate).toBeDisabled();
  await choose(page, detail.getByRole('combobox', { name: 'OCR 授权 App' }), '管理后台');
  await detail.getByText('添加 OCR App 授权').click();
  await activate.click();
  for (const line of [
    'project-id=qa-huawei',
    'text-operation=BANK_RECEIPT',
    'single-orientation-mode=true',
    'erase-seal=false'
  ])
    await expect(detail).toContainText('saasforge.ocr.huawei.' + line);
  await page.keyboard.press('Escape');
  await expect(open).toBeFocused();
  await open.click();
  await expect(detail).toContainText('project-id=qa-huawei');
  await expect(activate).toBeHidden();
  await expect(bind).toBeHidden();
});

test('同厂商多个 OCR 供应商分别激活，独立保留授权与部署状态', async ({ consolePage: page }) => {
  const drawer = await nativeProvider(page, '原生 OCR 供应商');
  const open = drawer.getByRole('button', { name: /配置修订 · 阿里云/ });
  const copy = await mockClipboard(page);
  async function activate(first: boolean) {
    await open.first().click();
    const detail = page.getByRole('dialog', { name: /配置修订 · 阿里云/ });
    await choose(page, detail.getByRole('combobox', { name: '阿里云 OCR 凭据' }), '演示 CLOUD_ACCESS_KEY · ALIYUN');
    await detail.getByText('绑定 OCR 凭据').click();
    if (!first) {
      await choose(page, detail.getByRole('combobox', { name: 'OCR 授权 App' }), '协作中心');
      await detail.getByText('添加 OCR App 授权').click();
    }
    await detail.getByText('激活修订').click();
    await expect(detail).toContainText('部署选择参数');
    const config = await detail.locator('pre').innerText();
    expect(config).toContain('\nsaasforge.ocr.aliyun.provider-id=');
    await copy(detail, '复制部署选择参数', config);
    await detail.getByRole('button', { name: '关闭' }).last().click();
    await expect(detail).toBeHidden();
  }
  await activate(true);
  await drawer.getByText('登记 OCR 供应商修订').click();
  const form = page.getByRole('dialog', { name: '登记 OCR 供应商修订' });
  await choose(page, form.getByLabel('OCR 供应商'), '阿里云');
  await form.getByLabel('供应商 HTTPS 地址').fill('https://ocr-api.cn-hangzhou.aliyuncs.com');
  await form.getByLabel('OCR 地域').fill('cn-hangzhou');
  await form.getByText('登记', { exact: true }).click();
  await expect(form).toBeHidden();
  await activate(false);
  await expect(drawer.getByText('可用于部署', { exact: true })).toHaveCount(2);
  await expect(open).toHaveCount(2);
  await open.last().click();
  const previous = page.getByRole('dialog', { name: /配置修订 · 阿里云/ });
  await expect(previous).toContainText('saasforge.ocr.aliyun.provider-id=41');
  await expect(previous).toContainText('管理后台');
  await expect(previous).not.toContainText('协作中心');
});

async function wechatRegistration(page: Page) {
  const drawer = await nativeProvider(page, '微信支付商户');
  await drawer.getByRole('button', { name: '登记微信支付修订' }).click();
  const form = page.getByRole('dialog', { name: '登记微信支付修订' });
  const save = form.getByText('登记', { exact: true });
  await form.getByLabel('商户号').fill('500001');
  await form.getByLabel('微信 AppID').fill('mock-mobile');
  await choose(page, form.getByLabel('服务端点'), '中国香港');
  const url = form.getByLabel('HTTPS 回调地址');
  const callback = 'https://payment.example.invalid/api/v1/payment/notifications/wechat';
  await url.fill(callback);
  await form.getByLabel('商户证书序列号').fill('MOCK_SIGNING_1');
  await form.getByLabel('微信支付公钥 ID').fill('MOCK_CALLBACK_1');
  const publicKey = form.getByLabel('微信支付公钥（Base64）');
  const key = generateKeyPairSync('rsa', { modulusLength: 2048 })
    .publicKey.export({ format: 'der', type: 'spki' })
    .toString('base64');
  await publicKey.fill(key);
  return { drawer, form, save, url, callback, publicKey, key };
}

test('微信支付登记限制回调路径、公钥和过渡截止时间，改正后修订回显不暴露材料', async ({ consolePage: page }) => {
  const { drawer, form, save, url, callback, publicKey, key } = await wechatRegistration(page);
  await url.fill('https://payment.example.invalid/notify');
  await save.click();
  await expect(url).toBeFocused();
  await expect(form).toContainText('/api/v1/payment/notifications/wechat');
  await url.fill(callback);
  await publicKey.fill('bm90LWEta2V5');
  await save.click();
  await expect(publicKey).toBeFocused();
  await publicKey.fill(key);
  const expiry = form.getByLabel('旧 AES 解密截止时间');
  await expiry.fill('2020-01-01 12:00:00');
  await expiry.press('Enter');
  await expiry.hover();
  await form.locator('.ant-picker-clear').click();
  await expect(expiry).toHaveValue('');
  await expiry.fill('2020-01-01 12:00:00');
  await expiry.press('Enter');
  await save.click();
  await expect(form).toContainText('10 分钟');
  await expiry.press('ControlOrMeta+a');
  await expiry.press('Backspace');
  await expiry.press('Tab');
  await expect(expiry).toHaveValue('');
  await save.click();
  await expect(form).toBeHidden();
  const first = drawer.locator('.ant-list-item').first();
  await expect(first).toContainText('500001');
  await expect(first).toContainText('中国香港');
  await expect(first).toContainText(callback);
  await expect(drawer).not.toContainText(key);
  await expect(first).not.toContainText('当前选择');
});

test('微信支付先授权 App 再按用途绑定两种凭据，条件不足时保留原选择，成功后重新进入核对', async ({
  consolePage: page
}) => {
  await page.setViewportSize({ width: 1440, height: 540 });
  const { drawer, form, save } = await wechatRegistration(page);
  await save.click();
  await expect(form).toBeHidden();
  const card = drawer.locator('.ant-list-item').first();
  const open = card.getByRole('button', { name: /配置修订 · 500001/ });
  await open.click();
  const detail = page.getByRole('dialog', { name: /配置修订 · 500001/ });
  const select = detail.getByRole('button', { name: '设为当前商户' });
  await select.click();
  await expect(detail.getByRole('alert').filter({ hasText: '供应商配置保存失败' })).toBeInViewport({ ratio: 0.99 });
  await expect(drawer.locator('.ant-list-item').filter({ hasText: '100001' })).toContainText('当前选择');
  await choose(page, detail.getByLabel('授权 App'), '管理后台');
  const profile = detail.getByLabel('商户配置码');
  await profile.fill('demo shop');
  await detail.getByText('添加 App 授权').click();
  await expect(profile).toBeFocused();
  await profile.fill('demo-mobile');
  await detail.getByText('添加 App 授权').click();
  await expect(profile).toHaveValue('');
  await expect(detail).toContainText('demo-mobile');
  const bind = detail.getByRole('button', { name: '绑定凭据', exact: true });
  const signing = detail.getByRole('combobox', { name: '商户签名 RSA' });
  await choose(page, signing, '演示 SIGNING_KEY · SIGNING_KEY');
  await bind.click();
  await expect(detail.getByRole('alert').filter({ hasText: '供应商配置保存失败' })).toBeInViewport({ ratio: 0.99 });
  await choose(page, signing, '商户签名演示 · SIGNING_KEY');
  await bind.click();
  await expect(detail).toContainText('已绑定商户签名 RSA');
  await select.click();
  await expect(detail.getByRole('alert').filter({ hasText: '供应商配置保存失败' })).toBeInViewport({ ratio: 0.99 });
  await choose(page, detail.getByRole('combobox', { name: '绑定用途' }), '回调解密 AES');
  await expect(bind).toBeDisabled();
  await choose(page, detail.getByRole('combobox', { name: '回调解密 AES' }), '演示 AES_256_GCM_KEY · AES_256_GCM_KEY');
  await bind.click();
  await expect(detail).toContainText('已绑定回调解密 AES');
  const previous = detail.getByLabel('原回调公钥截止时间');
  await previous.fill('2020-01-01 12:00:00');
  await previous.press('Enter');
  await expect(select).toBeDisabled();
  await previous.press('ControlOrMeta+a');
  await previous.press('Backspace');
  await previous.press('Tab');
  await expect(select).toBeEnabled();
  await expect(previous).toHaveValue('');
  await select.click();
  await expect(select).toBeHidden();
  await expect(card).toContainText('当前选择');
  await detail.getByRole('button', { name: '关闭' }).last().click();
  await expect(open).toBeFocused();
  await drawer.getByRole('button', { name: '关闭' }).last().click();
  await expect(drawer).toBeHidden();
  await nativeProvider(page, '微信支付商户');
  await expect(card).toContainText('当前选择');
  await expect(drawer.locator('.ant-list-item').filter({ hasText: '100001' })).not.toContainText('当前选择');
});

async function signRegistration(page: Page, provider = 'demo-sign') {
  await page.getByRole('button', { name: '登记电子签章修订' }).click();
  const form = page.getByRole('dialog', { name: '登记电子签章修订' });
  const save = form.getByText('登记', { exact: true });
  await form.getByLabel('供应商 AppID').fill(provider);
  const origin = form.getByLabel('HTTPS API 地址');
  const callback = form.getByLabel('HTTPS 回调地址');
  const timeout = form.getByLabel('请求超时（毫秒）');
  const download = form.getByLabel('下载主机（逗号分隔）');
  await origin.fill('https://Sign.example.com/');
  await callback.fill('https://callback.example.com/api/v1/esign/providers/esignbao/callback');
  const apps = form.getByLabel('授权 App');
  await apps.press('ArrowDown');
  const options = await selectMenu(page, apps);
  await options.getByTitle('管理后台', { exact: true }).click();
  await options.getByTitle('协作中心', { exact: true }).click();
  await apps.press('Escape');
  await timeout.fill('300000');
  await form.getByLabel('TLS 超时（毫秒）').fill('8000');
  await form.getByLabel('预签名地址有效期（毫秒）').fill('1800000');
  await form.getByLabel('下载大小上限（字节）').fill('1048576');
  await download.fill('Files.example.com，cdn.example.com');
  await form.getByLabel('上传主机（逗号分隔）').fill('uploads.example.com');
  await form.getByRole('switch').click();
  return { form, save, origin, callback, timeout, download };
}

test('签章登记在表单校验来源、回调、超时和域名，改正后可查看生效配置，取消不加版本', async ({ consolePage: page }) => {
  const drawer = await nativeProvider(page, '电子签章供应商');
  const { form, save, origin, callback, timeout, download } = await signRegistration(page);
  await origin.fill('https://sign.example.com/v1');
  await callback.fill('https://callback.example.com/sign');
  await timeout.fill('300001');
  await download.fill('https://files.example.com');
  await save.click();
  await expect(origin).toBeFocused();
  await expect(callback).toHaveAttribute('aria-invalid', 'true');
  await expect(timeout).toHaveAttribute('aria-invalid', 'true');
  await expect(download).toHaveAttribute('aria-invalid', 'true');
  await origin.fill('https://Sign.example.com/');
  await callback.fill('https://callback.example.com/api/v1/esign/providers/esignbao/callback');
  await timeout.fill('300000');
  await download.fill('Files.example.com，cdn.example.com');
  await save.click();
  await expect(form).toBeHidden();
  const rows = drawer.locator('.ant-list-item');
  await expect(rows).toHaveCount(2);
  const row = rows.first();
  await expect(row).toContainText('https://sign.example.com:443');
  await expect(row).toContainText('/api/v1/esign/providers/esignbao/callback');
  await expect(row).toContainText('300000');
  await expect(row).toContainText('cdn.example.com');
  await expect(row).toContainText('uploads.example.com');
  await expect(row).toContainText('已启用');
  await expect(row).not.toContainText('当前选择');
  await drawer.getByRole('button', { name: '登记电子签章修订' }).click();
  await expect(origin).toHaveValue('');
  await expect(form.getByRole('switch')).toHaveAttribute('aria-checked', 'false');
  await form.getByText('取消', { exact: true }).click();
  await expect(form).toBeHidden();
  await expect(rows).toHaveCount(2);
});

test('签章按供应商递增修订，出站和回调要分开绑定，过渡失败不改变原选择，切换后保护过渡期', async ({
  consolePage: page
}) => {
  const drawer = await nativeProvider(page, '电子签章供应商');
  for (const provider of ['demo-sign', 'third-party', 'demo-sign']) {
    const { form, save } = await signRegistration(page, provider);
    await save.click();
    await expect(form).toBeHidden();
  }
  const rows = drawer.locator('.ant-list-item');
  await expect(rows).toHaveCount(4);
  const open = (version: string) =>
    drawer.getByRole('button', { name: '配置修订 · demo-sign · 修订 ' + version, exact: true });
  const detail = page.getByRole('dialog', { name: /配置修订 · demo-sign/ });
  const bind = detail.getByRole('button', { name: '绑定凭据', exact: true });
  const select = detail.getByRole('button', { name: '设为当前供应商' });
  const overlap = detail.getByRole('switch', { name: '允许原回调凭据过渡' });
  const close = async (version: string) => {
    await detail.getByRole('button', { name: '关闭' }).last().click();
    await expect(open(version)).toBeFocused();
  };
  await expect(rows.first()).toContainText('demo-sign');
  await expect(rows.last()).toContainText('third-party');
  await expect(open('3')).toBeVisible();
  await expect(rows.last().getByRole('button', { name: /third-party · 修订 1/ })).toBeVisible();
  const activation = Date.now();
  await page.clock.setFixedTime(activation);
  for (const version of ['2', '3']) {
    await open(version).click();
    const outbound = detail.getByRole('combobox', { name: '出站签名 HMAC' });
    await choose(page, outbound, '演示 SIGNING_KEY · SIGNING_KEY');
    await bind.click();
    await expect(detail).toContainText('已绑定出站签名 HMAC');
    await expect(bind).toBeDisabled();
    await expect(select).toBeHidden();
    await choose(page, detail.getByRole('combobox', { name: '绑定用途' }), '回调验签 HMAC');
    const inbound = detail.getByRole('combobox', { name: '回调验签 HMAC' });
    await choose(page, inbound, '演示 SIGNING_KEY · SIGNING_KEY');
    await expect(detail).toContainText('出站和回调必须使用不同凭据');
    await expect(bind).toBeDisabled();
    await choose(page, inbound, '签章回调演示 · SIGNING_KEY');
    await bind.click();
    await expect(detail).toContainText('已绑定回调验签 HMAC');
    await expect(select).toBeEnabled();
    await overlap.click();
    await select.click();
    if (version === '2') {
      await expect(detail).toContainText('供应商配置保存失败');
      await expect(overlap).toBeChecked();
      await expect(rows.nth(2)).toContainText('当前选择');
      await overlap.click();
      await select.click();
    }
    await expect(select).toBeHidden();
    await close(version);
    await expect(rows.nth(version === '2' ? 1 : 0)).toContainText('当前选择');
  }
  await expect(rows.first()).toContainText('原回调凭据截止');
  await expect(rows.nth(1)).not.toContainText('原回调凭据截止');
  await page.clock.setFixedTime(activation + 299999);
  await open('2').click();
  await select.click();
  await expect(detail).toContainText('配置已变化或仍有原任务');
  await expect(rows.first()).toContainText('当前选择');
  await close('2');
  await drawer.getByRole('button', { name: '关闭' }).last().click();
  await expect(drawer).toBeHidden();
  await nativeProvider(page, '电子签章供应商');
  await expect(rows.first()).toContainText('当前选择');
  await expect(rows.first()).toContainText('原回调凭据截止');
  await page.clock.setFixedTime(activation + 300000);
  await open('2').click();
  await select.click();
  await expect(select).toBeHidden();
  await close('2');
  await expect(rows.nth(1)).toContainText('当前选择');
  await expect(rows.nth(1)).not.toContainText('原回调凭据截止');
});
