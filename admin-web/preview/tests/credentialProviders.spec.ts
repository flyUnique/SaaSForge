import { generateKeyPairSync } from 'node:crypto';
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
  const row = page.locator('main tr[data-row-key]:visible').filter({ hasText: 'platform-aws-access-key' });
  await row.getByText('替换材料').click();
  const form = page.getByRole('dialog', { name: '整体替换材料' });
  await form.getByLabel('Access Key ID', { exact: true }).fill('local-storage');
  await form.getByLabel('Secret Access Key', { exact: true }).fill('local-mock-material');
  await form.getByRole('button', { name: /保\s*存/ }).click();
  await expect(form).toContainText('输入已保留');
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
  const { drawer, form, save } = await wechatRegistration(page);
  await save.click();
  await expect(form).toBeHidden();
  const card = drawer.locator('.ant-list-item').first();
  const open = card.getByRole('button', { name: /配置修订 · 500001/ });
  await open.click();
  const detail = page.getByRole('dialog', { name: /配置修订 · 500001/ });
  const select = detail.getByRole('button', { name: '设为当前商户' });
  await select.click();
  await expect(detail).toContainText('供应商配置保存失败');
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
  await expect(detail).toContainText('供应商配置保存失败');
  await choose(page, signing, '商户签名演示 · SIGNING_KEY');
  await bind.click();
  await expect(detail).toContainText('已绑定商户签名 RSA');
  await select.click();
  await expect(detail).toContainText('供应商配置保存失败');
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
