import { expect, type Page } from '@playwright/test';
import { createCredentialCatalog, createCredentialsDemo } from '../mocks/credentials';
import { createReleaseTargets } from '../mocks/releaseTargets';
import { expectObjectTitle, expectLocalFormLabels, choose, openMenu, switchTenant, test } from './console';

test.beforeEach(async ({ consolePage: page }) => {
  await openMenu(page, '/platform/credentials');
  await expect(page.getByRole('tab', { name: '租户凭据' })).toBeVisible();
});

test('替换凭据材料后更新历史及外部账号身份，完成验证后重新可用', async ({ consolePage: page }) => {
  const main = page.locator('main');
  const row = main.locator('tr[data-row-key]:visible').filter({ hasText: 'tenant-username-password' });
  await row.getByText('替换材料').click();
  const form = page.getByRole('dialog', { name: '整体替换材料' });
  await form.getByLabel('用户名', { exact: true }).fill('demo');
  await form.getByLabel('密码', { exact: true }).fill('local-only');
  await form.getByRole('button', { name: /保\s*存/ }).click();
  await expect(form).toBeHidden();
  await row.getByText('演示服务账号').click();
  const detail = page.getByRole('dialog', { name: '演示服务账号' });
  await expect(detail).toContainText('共 2 条');
  await expect(detail).not.toContainText('local-only');
  await detail.getByRole('button', { name: '切换为表格视图' }).click();
  await expect(detail.locator('tr[data-row-key] td:first-child')).toHaveText(['1', '2']);
  await detail.getByRole('tab', { name: '动作历史' }).click();
  await expect(detail).toContainText('ROTATE');
  await detail.getByRole('tab', { name: '资源绑定' }).click();
  await detail.getByText('外部站点账号 · 1', { exact: true }).click();
  const account = main.locator('tr[data-row-key]:visible').filter({ hasText: '采购门户' });
  await expect(account).toContainText('版本 2');
  await expect(account).toContainText('待验证');
  await account.getByText('验证', { exact: true }).click();
  await page.getByText('确认验证', { exact: true }).click();
  await account.getByText('验证记录').click();
  const history = page.getByRole('dialog', { name: /验证记录/ });
  await history.getByText('查看任务 8001').click();
  const receipt = page.getByRole('dialog', { name: '账号验证 · 采购门户' });
  await expect(receipt).toContainText('VERIFIED');
  await receipt.getByRole('button', { name: '关闭' }).last().click();
  await expect(account).toContainText('当前身份已验证');
});

test('站点多因素验证从历史进入，提交演示码后回查任务和账号', async ({ consolePage: page }) => {
  await page.getByRole('tab', { name: '外部站点账号' }).click();
  const row = page.locator('main tr[data-row-key]:visible').filter({ hasText: '协作站点' });
  await row.getByText('验证', { exact: true }).click();
  await page.getByText('确认验证', { exact: true }).click();
  await row.getByText('验证记录').click();
  const history = page.getByRole('dialog', { name: /验证记录/ });
  await expect(history).toContainText('WAITING_INPUT');
  await history.getByText('查看任务 8001').click();
  const detail = page.getByRole('dialog', { name: /账号验证/ });
  const submit = detail.getByText('确认并提交验证码');
  await expect(submit).toBeDisabled();
  await detail.getByLabel('验证码', { exact: true }).fill('123456');
  await submit.click();
  await expect(submit).toBeHidden();
  await detail.getByText('刷新验证状态').click();
  await expect(detail).toContainText('VERIFIED');
  await expect(row).toContainText('当前身份已验证');
});

test('OAuth 授权和拒绝均在同源演示窗口完成，原抽屉可刷新回查结果', async ({ consolePage: page }) => {
  await page.getByRole('button', { name: '演示 OAUTH2_CLIENT', exact: true }).click();
  const drawer = page.getByRole('dialog', { name: '演示 OAUTH2_CLIENT' });
  await drawer.getByRole('tab', { name: 'OAuth2' }).click();
  await drawer.getByRole('tab', { name: '授权连接' }).click();
  for (const decision of ['拒绝', '同意授权']) {
    const opened = page.waitForEvent('popup');
    await drawer.getByText('开始授权').click();
    const popup = await opened;
    await expect(popup).toHaveURL(/\/preview\/consent\.html#/);
    expect(new URL(popup.url()).origin).toBe(new URL(page.url()).origin);
    await popup.getByText(decision).click();
    await popup.getByText('返回控制台').click();
    await drawer.getByText('刷新 OAuth 状态').click();
    await expect(drawer).toContainText(decision === '拒绝' ? /当前授权：.*失败/ : '当前授权：已授权');
  }
});

test('凭据的租户、App、全局页签独立，服务面板可以关闭并重开', async ({ consolePage: page }) => {
  for (const [tab, prefix] of [
    ['租户凭据', 'tenant'],
    ['App 凭据', 'app'],
    ['平台全局凭据', 'platform']
  ]) {
    await page.getByRole('tab', { name: tab }).click();
    const account = page
      .locator('main tr[data-row-key]:visible')
      .filter({ hasText: /(?:tenant|app|platform)-username-password/ });
    await expect(account).toHaveCount(1);
    await expect(account).toContainText(prefix + '-username-password');
  }
  for (const title of ['HTTP 服务商', '对象存储目标', '原生供应商凭据']) {
    await page.getByText('服务配置').click();
    await page.getByRole('menuitem', { name: title }).click();
    const drawer = page.getByRole('dialog', { name: title });
    if (title === '原生供应商凭据') {
      for (const name of ['微信支付商户', '电子签章供应商', '原生 OCR 供应商', '腾讯云短信'])
        await drawer.getByText(name, { exact: true }).click();
    } else await expect(drawer).toContainText(title === '对象存储目标' ? 'archive' : 'chat');
    await drawer.getByRole('button', { name: '关闭' }).last().click();
    await expect(drawer).toBeHidden();
  }
});

async function configure(page: Page, area: string, tab?: string) {
  await page.getByRole('tab', { name: '平台全局凭据' }).click();
  await page.getByText('服务配置').click();
  await page.getByRole('menuitem', { name: area }).click();
  const drawer = page.getByRole('dialog', { name: area, exact: true });
  if (tab) await drawer.getByText(tab, { exact: true }).click();
  return drawer;
}

test('凭据创建校验和取消不写入，停用、启用和撤销后历史完整且不回显材料', async ({ consolePage: page }) => {
  const main = page.locator('main');
  const row = main.locator('tr[data-row-key]').filter({ hasText: 'acceptance-account' });
  const dialog = page.getByRole('dialog', { name: '创建凭据' });
  await main.getByText('创建凭据').click();
  await expectLocalFormLabels(dialog, '材料类型');
  await dialog.getByText('保存', { exact: true }).click();
  await expect(dialog).toContainText('请输入凭据编码');
  await dialog.getByText('取消', { exact: true }).click();
  await expect(dialog).toBeHidden();
  await main.getByText('创建凭据').click();
  await dialog.getByLabel('凭据编码').fill('acceptance-account');
  await dialog.getByLabel('名称', { exact: true }).fill('验收服务账号');
  await dialog.getByLabel('用户名').fill('demo');
  await dialog.getByLabel('密码', { exact: true }).fill('demo-only-value');
  await dialog.getByText('保存', { exact: true }).click();
  await expect(dialog).toBeHidden();
  await expect(row).toContainText('已启用');
  for (const label of ['停用', '启用', '撤销']) {
    await row.getByText(label, { exact: true }).click();
    await page.getByText(label + '凭据', { exact: true }).click();
    await expect(row).toContainText('已' + label);
  }
  await row.getByText('验收服务账号').click();
  const detail = page.getByRole('dialog', { name: '验收服务账号' });
  await detail.getByRole('tab', { name: '动作历史' }).click();
  for (const action of ['CREATE', 'DISABLE', 'ACTIVATE', 'REVOKE']) await expect(detail).toContainText(action);
  await expect(detail).not.toContainText('demo-only-value');
});

test('HTTP 连接绑定、取消解绑、解除后修订连接保留新地址且需重新绑定', async ({ consolePage: page }) => {
  const drawer = await configure(page, 'HTTP 服务商');
  await drawer.getByText('绑定凭据', { exact: true }).click();
  const form = page.getByRole('dialog', { name: '绑定凭据', exact: true });
  await choose(page, form.getByRole('combobox', { name: 'chat 凭据' }), '演示 BEARER_TOKEN · BEARER_TOKEN');
  await form.getByText('确认绑定').click();
  await expect(drawer).toContainText('已绑定');
  const pop = page.locator('.ant-popover:visible');
  await drawer.getByText('解除凭据绑定').click();
  await pop.getByText('取消', { exact: true }).click();
  await expect(drawer).toContainText('已绑定');
  await expect(drawer.getByRole('button', { name: '解除凭据绑定' })).toBeFocused();
  await drawer.getByText('解除凭据绑定').click();
  await pop.getByText('解除绑定', { exact: true }).click();
  await expect(drawer).toContainText('待绑定');
  await drawer.getByText('修订连接').click();
  const editor = page.getByRole('dialog', { name: '修订连接', exact: true });
  await editor.locator('#endpoint').fill('https://chat.example.invalid/v2/completions');
  await editor.getByText('保存新修订').click();
  await expect(editor).toBeHidden();
  await expect(drawer).toContainText('https://chat.example.invalid/v2/completions');
  await expect(drawer).toContainText('待绑定');
  await drawer.getByRole('button', { name: '关闭' }).last().click();
  await page.getByRole('button', { name: '演示 BEARER_TOKEN', exact: true }).click();
  const history = page.getByRole('dialog', { name: '演示 BEARER_TOKEN' });
  await history.getByRole('tab', { name: '资源绑定' }).click();
  await expect(history).toContainText('PROVIDER_AUTHORIZATION');
  await expect(history).toContainText('已解绑');
});

test('存储切换当前修订后保护新目标，旧目标可解除绑定', async ({ consolePage: page }) => {
  const drawer = await configure(page, '对象存储目标');
  await drawer.getByRole('button', { name: '配置修订 · MinIO · archive · 修订 12' }).click();
  const revision = page.getByRole('dialog', { name: '配置修订 · MinIO · archive · 修订 12' });
  const unbind = revision.getByText('解除凭据绑定');
  await expect(revision.getByRole('button', { name: '绑定凭据', exact: true })).toBeDisabled();
  await choose(
    page,
    revision.getByRole('combobox', { name: '存储修订 12 凭据' }),
    '演示 AWS_ACCESS_KEY · AWS_ACCESS_KEY'
  );
  await revision.getByText('绑定凭据', { exact: true }).click();
  await expect(unbind).toBeVisible();
  await revision.getByText('选择当前修订').click();
  const pop = page.locator('.ant-popover:visible');
  await pop.getByText('确认选择', { exact: true }).click();
  await expect(revision).toBeHidden();
  await expect(drawer.locator('.ant-list-item').filter({ hasText: 'archive' })).toContainText('当前选择');
  const original = '配置修订 · MinIO · documents · 修订 11';
  await drawer.getByRole('button', { name: original }).click();
  const previous = page.getByRole('dialog', { name: original });
  await previous.getByText('解除凭据绑定').click();
  await pop.getByText('确认解除', { exact: true }).click();
  await expect(previous).toBeHidden();
  await expect(drawer.getByRole('button', { name: original })).toHaveCount(0);
  await expect(drawer.locator('.ant-list-item').filter({ hasText: 'documents' })).toContainText('暂无可用绑定');
});

test('OCR 修订绑定后撤销再授权其他 App，激活后仅回显当前部署参数', async ({ consolePage: page }) => {
  const drawer = await configure(page, '原生供应商凭据', '原生 OCR 供应商');
  await expect(drawer).toContainText('重启服务后生效');
  await drawer.getByText('配置修订').click();
  const revision = page.getByRole('dialog').last();
  await expect(revision.getByRole('button', { name: '激活修订' })).toBeDisabled();
  await choose(page, revision.getByRole('combobox', { name: '阿里云 OCR 凭据' }), '演示 CLOUD_ACCESS_KEY · ALIYUN');
  await revision.getByText('绑定 OCR 凭据').click();
  await expect(revision.getByText('绑定 OCR 凭据')).toBeHidden();
  await revision.getByText('撤销 App 授权').click();
  await page.locator('.ant-popover:visible').getByText('确定', { exact: true }).click();
  await expect(revision).not.toContainText('管理后台');
  await choose(page, revision.getByRole('combobox', { name: 'OCR 授权 App' }), '协作中心');
  await revision.getByText('添加 OCR App 授权').click();
  await expect(revision.getByText('撤销 App 授权')).toBeVisible();
  await revision.getByText('激活修订').click();
  await expect(revision).toContainText('saasforge.ocr.aliyun.provider-revision=1');
  await expect(revision).toContainText('协作中心');
  await expect(revision.getByText('绑定 OCR 凭据')).toBeHidden();
});

test('短信绑定和 App 修订选择在重开后保留，解除同步更新供应商，不暴露受限绑定', async ({ consolePage: page }) => {
  const open = async () => {
    const drawer = await configure(page, '原生供应商凭据', '腾讯云短信');
    await drawer.getByText('配置供应商', { exact: true }).click();
    return page.getByRole('dialog').last();
  };
  const close = async () => {
    for (const name of [/配置供应商/, /原生供应商凭据/]) {
      const dialog = page.getByRole('dialog', { name });
      await dialog.getByRole('button', { name: '关闭' }).last().click();
      await expect(dialog).toBeHidden();
    }
  };
  const inspect = async () => {
    await page.getByRole('button', { name: '云服务 TENCENT', exact: true }).click();
    const detail = page.getByRole('dialog', { name: '云服务 TENCENT' });
    await detail.getByRole('tab', { name: '资源绑定' }).click();
    return detail;
  };
  const editor = await open();
  await choose(page, editor.getByRole('combobox', { name: /腾讯云短信凭据/ }), '云服务 TENCENT · TENCENT');
  await editor.getByText('绑定短信凭据').click();
  await expect(editor).toContainText('凭据 710');
  await choose(page, editor.getByRole('combobox', { name: '短信授权 App' }), '管理后台');
  await editor.getByText('授权使用').click();
  await choose(page, editor.getByRole('combobox', { name: '短信派发修订' }), '修订 1');
  await editor.getByText('设为 App 当前修订').click();
  await expect(editor).toContainText('使用修订 1');
  await close();
  const detail = await inspect();
  await expect(detail).toContainText('暂无可查看的资源绑定');
  await page.keyboard.press('Escape');
  await expect(detail).toBeHidden();
  await open();
  await expect(editor).toContainText('使用修订 1');
  await editor.getByText('解除绑定').click();
  await page.locator('.ant-popover:visible').getByText('确定', { exact: true }).click();
  await expect(editor).toContainText('待绑定凭据');
  await close();
  await open();
  await expect(editor).toContainText('待绑定凭据');
  await expect(editor.getByText('解除绑定')).toBeHidden();
});

test('App 凭据从绑定定位发布目标，替换后新凭据可回到原目标', async ({ consolePage: page }) => {
  const key = async (name: string) => {
    await page.getByRole('tab', { name: 'App 凭据' }).click();
    await page.getByRole('button', { name, exact: true }).click();
    const detail = page.getByRole('dialog', { name, exact: true });
    await detail.getByRole('tab', { name: '资源绑定' }).click();
    return detail;
  };
  const first = await key('演示 API_KEY');
  await first.getByRole('link', { name: '发布目标 · test' }).click();
  await expect(page).toHaveURL(/#\/platform\/metadata-releases#release-targets$/);
  const target = page.locator('#release-targets').getByRole('row').filter({ hasText: 'testing' });
  await target.getByText('替换 API Key').click();
  const edit = page.getByRole('dialog');
  await choose(page, edit.getByRole('combobox', { name: '新 App API Key' }), '验收环境 API Key · API_KEY');
  await edit.getByText('验证并替换').click();
  await expect(target).toContainText('验收环境 API Key');
  await switchTenant(page, '研发租户');
  await expect(target).toContainText('验收环境 API Key');
  await openMenu(page, '/platform/credentials');
  const old = await key('演示 API_KEY');
  await expect(old).toContainText('已解绑');
  await page.keyboard.press('Escape');
  await expect(old).toBeHidden();
  const next = await key('验收环境 API Key');
  await expect(next).toContainText('RECEIVER_API_KEY');
  await next.getByRole('link', { name: '发布目标 · test' }).click();
  await expect(target).toContainText('验收环境 API Key');
});

test('外部账号停用、重新激活保持验证事实，重新绑定后仅身份待验证', async ({ consolePage: page }) => {
  await page.getByRole('tab', { name: '外部站点账号' }).click();
  const main = page.locator('main');
  const row = main.locator('tr[data-row-key]:visible').filter({ hasText: '采购门户' });
  const popup = page.locator('.ant-popover:visible');
  await row.getByText('停用', { exact: true }).click();
  await popup.getByText('取消', { exact: true }).click();
  await expect(row).toContainText('可用');
  await row.getByText('停用', { exact: true }).click();
  await popup.getByText('确认停用', { exact: true }).click();
  await expect(row).toContainText('已停用');
  await expect(row.getByRole('button', { name: /验\s*证$/ })).toBeDisabled();
  await expect(row.getByRole('button', { name: '验证记录' })).toBeEnabled();
  await row.getByText('激活', { exact: true }).click();
  await popup.getByText('确认激活', { exact: true }).click();
  await expect(row.getByRole('button', { name: /验\s*证$/ })).toBeEnabled();
  await expect(row).toContainText('可用');
  await expect(row).toContainText('当前身份已验证');
  await row.getByText('换密', { exact: true }).click();
  const form = page.getByRole('dialog', { name: /更换凭据绑定/ });
  await choose(page, form.getByRole('combobox', { name: '通用凭据' }), '演示服务账号 · USERNAME_PASSWORD');
  await form.getByText('保存绑定').click();
  await expect(form).toBeHidden();
  await expect(row).toContainText('代次 2 · 待验证');
  await expect(row).toContainText('可用');
});

test('外部账号绑定 OAuth 连接后脱敏显示，按站点筛选、改名、重置和删除', async ({ consolePage: page }) => {
  await page.getByRole('tab', { name: '外部站点账号' }).click();
  const main = page.locator('main');
  const rows = main.locator('tr[data-row-key]:visible');
  await main.getByText('新增账号').click();
  const dialog = page.getByRole('dialog', { name: '新增外部账号' });
  for (const [label, value] of [
    ['归属主体类型', 'SYS_USER'],
    ['归属主体 ID', '1001'],
    ['站点', 'external-demo']
  ]) {
    await dialog.getByText(label, { exact: true }).click();
    const field = dialog.getByLabel(label, { exact: true });
    await expect(field).toBeFocused({ timeout: 3000 });
    await field.fill(value);
    await expect(main.getByLabel(label, { exact: true })).toHaveValue('');
  }
  await dialog.locator('#accountAlias').fill('外部审批');
  await dialog.locator('#loginId').fill('preview-demo');
  await choose(page, dialog.locator('#authMode'), 'OAuth / Token');
  await choose(page, dialog.getByRole('combobox', { name: '通用凭据' }), '演示 OAUTH2_CLIENT · OAUTH2_CLIENT');
  await choose(page, dialog.getByRole('combobox', { name: 'OAuth 授权连接' }), 'demo-authorization · READY');
  await dialog.getByText('保存账号').click();
  await expect(dialog).toBeHidden();
  const row = rows.filter({ hasText: 'external-demo' });
  await expect(row).toContainText('p***');
  await expect(row).not.toContainText('preview-demo');
  await row.getByText('换密', { exact: true }).click();
  const rebind = page.getByRole('dialog', { name: '更换凭据绑定 · 外部审批' });
  const replacement = rebind.getByRole('combobox', { name: '通用凭据' });
  const authorization = rebind.getByRole('combobox', { name: 'OAuth 授权连接' });
  await choose(page, replacement, '演示 OAUTH2_CLIENT · OAUTH2_CLIENT');
  await choose(page, authorization, 'demo-authorization · READY');
  await choose(page, replacement, '演示 BEARER_TOKEN · BEARER_TOKEN');
  await expect(authorization).toBeHidden();
  await rebind.getByRole('button', { name: '保存绑定' }).click();
  await expect(rebind).toBeHidden();
  await expect(row).toContainText('代次 2 · 待验证');
  await main.getByLabel('站点', { exact: true }).fill('external-demo');
  await main.getByRole('button', { name: '查询' }).click();
  await expect(rows).toHaveCount(1);
  await row.getByText('编辑', { exact: true }).click();
  const edit = page.getByRole('dialog', { name: /编辑外部账号/ });
  await edit.locator('#accountAlias').fill('外部审批测试');
  await edit.getByText('保存账号').click();
  await expect(row).toContainText('外部审批测试');
  await main.getByRole('button', { name: '重置' }).click();
  await expect(rows).toHaveCount(3);
  await row.getByText('删除', { exact: true }).click();
  await page.locator('.ant-popover:visible').getByText('确认删除', { exact: true }).click();
  await expect(row).toHaveCount(0);
  await expect(rows).toHaveCount(2);
});

test('OAuth 证书绑定回显、保存配置、创建和撤销连接并保留解绑历史', async ({ consolePage: page }) => {
  const main = page.locator('main');
  await main.getByText('演示 OAUTH2_CLIENT', { exact: true }).click();
  const drawer = page.getByRole('dialog', { name: '演示 OAUTH2_CLIENT' });
  await drawer.getByRole('tab', { name: 'OAuth2' }).click();
  await drawer.getByText('Token、证书与回调设置').click();
  await choose(
    page,
    drawer.getByRole('combobox', { name: 'OAuth Token 客户端证书' }),
    '演示 CLIENT_CERTIFICATE · CLIENT_CERTIFICATE'
  );
  await drawer.getByText('建立 Token 证书绑定').click();
  await expect(drawer.locator('#credential-oauth-client_tlsBindingId')).toHaveValue(/^\d+$/);
  await drawer.getByText('保存 OAuth 配置').click();
  await drawer.getByRole('tab', { name: '授权连接' }).click();
  await expect(drawer).toContainText('需要重新授权');
  await drawer.getByText('创建授权连接').click();
  for (const [field, value] of Object.entries({
    code: 'approval-demo',
    scopes: 'read',
    audiences: 'demo',
    primaryAudience: 'demo'
  })) {
    await drawer.locator('#credential-oauth-connection_' + field).fill(value);
  }
  await drawer.getByText('创建连接', { exact: true }).click();
  const row = drawer.locator('tr[data-row-key]:visible').filter({ hasText: 'approval-demo' });
  await expect(row).toContainText('待授权');
  await row.getByText('撤销', { exact: true }).click();
  await page
    .locator('.ant-popover:visible')
    .getByRole('button', { name: /确\s*定/ })
    .click();
  await expect(row).toContainText('已撤销');
  await drawer.getByRole('button', { name: '关闭' }).last().click();
  await main.getByText('演示 CLIENT_CERTIFICATE', { exact: true }).click();
  const cert = page.getByRole('dialog', { name: '演示 CLIENT_CERTIFICATE' });
  await cert.getByRole('tab', { name: '资源绑定' }).click();
  await expect(cert).toContainText('OAUTH_TOKEN_TLS');
  await cert.getByText('解除绑定', { exact: true }).click();
  await page.getByRole('button', { name: '确认解绑' }).click();
  await expect(cert).toContainText('已解绑');
  await expect(cert.getByText('解除绑定', { exact: true })).toBeHidden();
});

test('电子签章出站绑定从修订和全局凭据双向核对', async ({ consolePage: page }) => {
  const drawer = await configure(page, '原生供应商凭据', '电子签章供应商');
  await drawer.getByText('配置修订', { exact: true }).click();
  const revision = page.getByRole('dialog', { name: /配置修订 · demo-sign/ });
  await choose(page, revision.getByRole('combobox', { name: '出站签名 HMAC' }), '演示 SIGNING_KEY · SIGNING_KEY');
  await revision.getByText('绑定凭据', { exact: true }).click();
  await expect(revision.getByRole('button', { name: '绑定凭据' })).toBeDisabled();
  await revision.getByRole('button', { name: '关闭' }).last().click();
  await expect(drawer).toContainText('705');
  await drawer.getByRole('button', { name: '关闭' }).last().click();
  await page.locator('main').getByText('演示 SIGNING_KEY', { exact: true }).click();
  const detail = page.getByRole('dialog', { name: '演示 SIGNING_KEY' });
  await detail.getByRole('tab', { name: '资源绑定' }).click();
  await expect(detail).toContainText('ESIGNBAO_OUTBOUND_HMAC');
  await expect(detail).toContainText('已绑定');
  await expect(detail).not.toContainText('ESIGNBAO_CALLBACK_HMAC');
});

test('从任务中心取消等待输入的账号验证，验证记录立即失效，重新验证使用新任务', async ({ consolePage: page }) => {
  const accounts = page.getByRole('tab', { name: '外部站点账号' });
  const row = page.locator('main tr[data-row-key]:visible').filter({ hasText: '协作站点' });
  const history = page.getByRole('dialog', { name: /验证记录/ });
  const launch = async () => {
    await row.getByText('验证', { exact: true }).click();
    await page.getByText('确认验证', { exact: true }).click();
    await row.getByText('验证记录').click();
    await expect(history).toContainText('WAITING_INPUT');
    await page.keyboard.press('Escape');
    await expect(history).toBeHidden();
  };
  await accounts.click();
  await launch();
  await openMenu(page, '/platform/async-jobs');
  const job = page.locator('main tr[data-row-key="8001"]');
  await expect(job).toContainText('等待输入');
  await job.getByRole('button', { name: '取消', exact: true }).click();
  const confirm = page.getByRole('dialog', { name: /确认取消任务/ });
  await confirm.getByRole('button', { name: '确认取消' }).click();
  await expect(confirm).toBeHidden();
  await expect(job).toContainText('已取消');
  await openMenu(page, '/platform/credentials');
  await accounts.click();
  await row.getByText('验证记录').click();
  await expect(history).toContainText('CANCELLED');
  await history.getByText('查看任务 8001').click();
  const detail = page.getByRole('dialog', { name: /账号验证/ });
  await expect(detail).toContainText('CANCELLED');
  await expect(detail.getByLabel('验证码', { exact: true })).toHaveCount(0);
  await page.keyboard.press('Escape');
  await expect(detail).toBeHidden();
  await expect(history).toBeHidden();
  await launch();
  await row.getByText('验证记录').click();
  await history.getByText('查看任务 8002').click();
  await detail.getByLabel('验证码', { exact: true }).fill('123456');
  await detail.getByText('确认并提交验证码').click();
  await expect(detail).toContainText('VERIFIED');
  await expect(row).toContainText('当前身份已验证');
});

test('凭据改名先校验，取消不落库，保存和刷新后可查历史且最近修改排在首行', async ({ consolePage: page }) => {
  const main = page.locator('main');
  const rows = main.locator('tr[data-row-key]:visible');
  const row = rows.filter({ hasText: 'im-replacement' });
  await row.getByRole('button', { name: '备用连接', exact: true }).click();
  const detail = page.getByRole('dialog', { name: '备用连接' });
  const rename = detail.getByRole('button', { name: '修改名称' });
  const dialog = page.getByRole('dialog').filter({ hasText: '修改凭据名称' });
  const name = dialog.getByLabel('凭据名称');
  await rename.click();
  await expect(name).toHaveValue('备用连接');
  await name.fill('  ');
  await dialog.getByText('保存名称').click();
  await expect(dialog.getByText('请输入凭据名称')).toBeVisible();
  await expect(name).toBeFocused();
  await name.fill('临时名称');
  await dialog.getByText('取消', { exact: true }).click();
  await expect(dialog).toBeHidden();
  await expect(rename).toBeFocused();
  await rename.click();
  await expect(name).toHaveValue('备用连接');
  await name.fill('  验收备用连接  ');
  await dialog.getByText('保存名称').click();
  await expect(dialog).toBeHidden();
  const updated = page.getByRole('dialog', { name: '验收备用连接' });
  await updated.getByText('刷新详情').click();
  await updated.getByRole('tab', { name: '动作历史' }).click();
  await expect(updated.getByRole('tabpanel')).toHaveText(/CREATE.*RENAME/);
  await updated.getByRole('tab', { name: '版本', exact: true }).click();
  await expect(updated.getByRole('tabpanel').getByText('API_KEY', { exact: true })).toHaveCount(1);
  await page.keyboard.press('Escape');
  await expect(updated).toBeHidden();
  await expect(row.getByRole('button', { name: '验收备用连接', exact: true })).toBeFocused();
  await expect(rows.first()).toContainText('验收备用连接');
});

test('按凭据名称、材料和状态筛选，停用后移出结果并能重新查到和启用', async ({ consolePage: page }) => {
  const main = page.locator('main');
  const rows = main.locator('tr[data-row-key]:visible');
  const keyword = main.getByLabel('搜索凭据');
  const status = main.getByRole('combobox', { name: '凭据状态' });
  await keyword.fill('  备用连接  ');
  await choose(page, main.getByRole('combobox', { name: '按材料类型筛选' }), 'API Key');
  await choose(page, status, '已启用');
  await keyword.press('Enter');
  await expect(rows).toHaveCount(1);
  await rows.getByRole('button', { name: '停用 备用连接' }).click();
  await page.getByText('停用凭据', { exact: true }).click();
  await expect(rows).toHaveCount(0);
  await choose(page, status, '已停用');
  await main.getByRole('button', { name: '查询' }).click();
  await expect(rows).toHaveCount(1);
  await rows.getByRole('button', { name: '启用 备用连接' }).click();
  await page.getByText('启用凭据', { exact: true }).click();
  await expect(rows).toHaveCount(0);
  await main.getByRole('button', { name: '重置' }).click();
  await expect(keyword).toHaveValue('');
  await expect(rows.first()).toContainText('备用连接');
  await expect(rows.first()).toContainText('已启用');
});

test('凭据动作按发生顺序跨页查看，刷新详情保留历史页码', async ({ consolePage: page }) => {
  const row = page.locator('main tr[data-row-key]:visible').filter({ hasText: 'im-replacement' });
  for (let i = 0; i < 5; i++) {
    for (const label of ['停用', '启用']) {
      await row.getByText(label, { exact: true }).click();
      await page.getByText(label + '凭据', { exact: true }).click();
      await expect(row).toContainText('已' + label);
    }
  }
  await row.getByText('备用连接').click();
  const detail = page.getByRole('dialog', { name: '备用连接' });
  await detail.getByRole('tab', { name: '动作历史' }).click();
  const panel = detail.getByRole('tabpanel');
  await expect(panel).toContainText('CREATE');
  await expect(panel.getByRole('article', { name: /DISABLE/ })).toHaveCount(5);
  await panel.getByTitle('2', { exact: true }).click();
  await expect(panel).not.toContainText('CREATE');
  await expect(panel.getByRole('article', { name: /ACTIVATE/ })).toHaveCount(1);
  await panel.getByRole('button', { name: '切换为表格视图' }).click();
  await expect(panel.locator('tr[data-row-key]')).toHaveCount(1);
  await detail.getByText('刷新详情').click();
  await expect(panel.getByText('ACTIVATE', { exact: true })).toHaveCount(1);
  await panel.getByTitle('1', { exact: true }).click();
  await expect(panel).toContainText('CREATE');
});

test('从资源绑定查看验证记录，刷新、关闭后焦点回到原账号，再查看全部与组合筛选', async ({ consolePage: page }) => {
  const main = page.locator('main');
  const rows = main.locator('tr[data-row-key]:visible');
  await main.getByText('演示服务账号', { exact: true }).click();
  const credential = page.getByRole('dialog', { name: '演示服务账号' });
  await credential.getByRole('tab', { name: '资源绑定' }).click();
  await credential.getByText('外部站点账号 · 1', { exact: true }).click();
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('采购门户');
  const all = main.getByRole('link', { name: '查看全部外部站点账号' });
  const open = rows.getByRole('button', { name: '验证记录' });
  const history = page.getByRole('dialog', { name: '验证记录 · 采购门户' });
  const reload = history.getByRole('button', { name: '刷新验证记录' });
  await open.click();
  await expect(history).toContainText('暂无当前账号的验证任务');
  await reload.click();
  await expect(history).toContainText('共 0 条验证任务');
  await page.keyboard.press('Escape');
  await expect(open).toBeFocused();
  await rows.getByText('验证', { exact: true }).click();
  const confirm = page.locator('.ant-popover:visible');
  await confirm.getByText('取消', { exact: true }).click();
  await expect(confirm).toBeHidden();
  await rows.getByText('验证', { exact: true }).click();
  await confirm.getByText('确认验证', { exact: true }).click();
  await open.click();
  await reload.click();
  await expect(history).toContainText('共 1 条验证任务');
  await history.getByRole('button', { name: '查看任务 8001' }).click();
  const detail = page.getByRole('dialog', { name: '账号验证 · 采购门户' });
  await expect(detail).toContainText('账号验证已通过');
  await expect(history).toBeHidden();
  await detail.getByRole('button', { name: '关闭' }).last().click();
  await expect(detail).toBeHidden();
  await expect(open).toBeFocused();
  await all.click();
  await expect(all).toBeHidden();
  await expect(rows).toHaveCount(2);
  await main.getByLabel('归属主体类型').fill(' SYS_USER ');
  const owner = main.getByLabel('归属主体 ID');
  await main.getByRole('button', { name: '查询' }).click();
  await expect(owner).toBeFocused();
  await expect(rows).toHaveCount(2);
  await owner.fill('9223372036854775808');
  await owner.press('Enter');
  await expect(main).toContainText('请输入有效的归属主体 ID');
  await expect(rows).toHaveCount(2);
  await owner.fill('1002');
  const site = main.getByLabel('站点', { exact: true });
  await site.fill(' workspace ');
  await site.press('Enter');
  await expect(rows).toHaveCount(0);
  await owner.fill('1001');
  await main.getByRole('button', { name: '查询' }).click();
  await expect(rows).toHaveCount(1);
  await expect(rows).toContainText('协作站点');
  await open.click();
  const other = page.getByRole('dialog', { name: '验证记录 · 协作站点' });
  await expect(other).toContainText('暂无当前账号的验证任务');
  await other.getByRole('button', { name: '关闭' }).first().click();
  await expect(open).toBeFocused();
  await main.getByRole('button', { name: '重置' }).click();
  await expect(owner).toHaveValue('');
  await expect(site).toHaveValue('');
  await expect(rows).toHaveCount(2);
});

test('验证任务跨页刷新保留第二页，首条任务仍能打开，其他账号不串记录', async ({ consolePage: page }) => {
  await page.getByRole('tab', { name: '外部站点账号' }).click();
  const rows = page.locator('main tr[data-row-key]:visible');
  const account = rows.filter({ hasText: '采购门户' });
  const submit = account.getByText('验证', { exact: true });
  const popup = page.locator('.ant-popover:visible');
  for (let i = 0; i < 21; i++) {
    await submit.click();
    await popup.getByText('确认验证', { exact: true }).click();
    await expect(popup).toBeHidden();
  }
  await account.getByText('验证记录').click();
  const history = page.getByRole('dialog', { name: '验证记录 · 采购门户' });
  await expect(history).toContainText('共 21 条验证任务');
  const jobs = history.getByRole('button', { name: /查看任务/ });
  await expect(jobs).toHaveCount(20);
  await expect(jobs.first()).toHaveText('查看任务 8021');
  await history.locator('.ant-pagination-next').press('Enter');
  await expect(jobs).toHaveCount(1);
  await expect(history.locator('.ant-pagination-item-2')).toBeFocused();
  await history.getByRole('button', { name: '刷新验证记录' }).click();
  await expect(jobs).toHaveText(['查看任务 8001']);
  await jobs.click();
  const detail = page.getByRole('dialog', { name: '账号验证 · 采购门户' });
  await expect(detail).toContainText('VERIFIED');
  await detail.getByText('刷新验证状态').click();
  await expect(detail).toContainText('账号验证已通过');
  await page.keyboard.press('Escape');
  await expect(account.getByRole('button', { name: '验证记录' })).toBeFocused();
  await rows.filter({ hasText: '协作站点' }).getByText('验证记录').click();
  await expect(page.getByRole('dialog', { name: '验证记录 · 协作站点' })).toContainText('共 0 条验证任务');
});

test('切换管理租户后 App、平台凭据状态和动作历史同步，原租户的操作保持隔离', async ({ consolePage: page }) => {
  const entries = [
    ['租户凭据', 'im-replacement', '备用连接'],
    ['App 凭据', 'app-acceptance', '验收环境 API Key'],
    ['平台全局凭据', 'platform-api-key', '演示 API_KEY']
  ] as const;
  const tab = (label: string) => page.getByRole('tab', { name: label, exact: true }).click();
  const row = (code: string) => page.locator('main tr[data-row-key]:visible').filter({ hasText: code });
  const change = async (code: string, label: string) => {
    await row(code).getByText(label, { exact: true }).click();
    await page.getByText(label + '凭据', { exact: true }).click();
    await expect(row(code)).toContainText('已' + label);
  };
  for (const [label, code] of entries) {
    await tab(label);
    await change(code, '停用');
  }
  await switchTenant(page, '研发租户');
  for (const [label, code, name] of entries) {
    await tab(label);
    const local = label === '租户凭据';
    await expect(row(code)).toContainText(local ? '已启用' : '已停用');
    await row(code).getByText(name, { exact: true }).click();
    const drawer = page.getByRole('dialog', { name, exact: true });
    await drawer.getByRole('tab', { name: '动作历史' }).click();
    await expect(drawer.getByRole('tabpanel')).toContainText('CREATE');
    await expect(drawer.getByRole('article', { name: /DISABLE/ })).toHaveCount(local ? 0 : 1);
    await page.keyboard.press('Escape');
    await expect(drawer).toBeHidden();
    if (!local) await change(code, '启用');
  }
  await switchTenant(page, '演示租户');
  for (const [label, code] of entries) {
    await tab(label);
    await expect(row(code)).toContainText(label === '租户凭据' ? '已停用' : '已启用');
  }
});

test('同名 App 凭据和发布目标分属各应用，不可读取另一应用的操作或绑定', () => {
  const catalog = createCredentialCatalog(['10']);
  const one = catalog.forApp('10'),
    other = catalog.forApp('21');
  const a = createReleaseTargets(one, 'demo').targets[0].credential!;
  const b = createReleaseTargets(other, 'second').targets[0].credential!;
  expect(a.credentialId).not.toBe(b.credentialId);
  const make = (app: typeof one) =>
    createCredentialsDemo(() => {
      throw new Error('凭据读写不应派发任务');
    }, app);
  const demo = make(one),
    dev = make(catalog.forApp('10')),
    second = make(other);
  const access = (credentials: typeof demo, id: string, action: string, method = 'GET') =>
    credentials.handle({
      method,
      path: '/app-credentials/' + id + '/' + action,
      headers: new Headers(),
      signal: new AbortController().signal,
      params: new URLSearchParams(),
      body: { versionNo: '1' }
    });
  expect(access(demo, a.credentialId, 'bindings')).toMatchObject([{ purpose: 'RECEIVER_API_KEY' }]);
  for (const action of ['actions', 'versions', 'bindings'])
    expect(() => access(second, a.credentialId, action)).toThrow();
  expect(() => access(demo, b.credentialId, 'disable', 'POST')).toThrow();
  access(demo, a.credentialId, 'disable', 'POST');
  expect(() => dev.appCredential(a.credentialId)).toThrow('发布目标的 App 凭据不可用');
  expect(second.appCredential(b.credentialId)).toEqual(b);
  expect(access(second, b.credentialId, 'actions')).toMatchObject([{ type: 'CREATE' }]);
  expect(access(dev, a.credentialId, 'actions')).toMatchObject([{ type: 'CREATE' }, { type: 'DISABLE' }]);
  expect(() => catalog.forApp('')).toThrow('缺少应用上下文');
});

test('发布目标保留曾使用过的凭据归属，同一来源和环境可重复登记不同代码，冲突不能改变凭据或版本', () => {
  const app = createCredentialCatalog(['10']).forApp('10');
  const registry = createReleaseTargets(app, 'studio');
  const [first, next] = app.app.entries.filter((entry) => entry.kind === 'API_KEY');
  const register = (code: string, targetEnvironmentId: string, serviceBaseUrl: string, credentialId: string) =>
    registry.handle({
      path: '/metadata-releases/targets',
      method: 'POST',
      headers: new Headers(),
      params: new URLSearchParams(),
      signal: new AbortController().signal,
      body: { targetCode: code, targetEnvironmentId, serviceBaseUrl, credentialId }
    });
  const replace = (expectedVersion: string) =>
    registry.handle({
      path: '/metadata-releases/targets/1/credential',
      method: 'PUT',
      headers: new Headers(),
      params: new URLSearchParams(),
      signal: new AbortController().signal,
      body: { credentialId: next.id, expectedVersion }
    });
  const primary = registry.targets[0];
  expect(primary).toMatchObject({ versionNo: '0', targetAppCode: 'studio' });
  replace('0');
  expect(primary).toMatchObject({ versionNo: '1', credential: { credentialId: next.id } });
  expect(() => replace('0')).toThrow('记录已变更');
  expect(() => register('test', 'testing', 'https://testing.example.invalid', first.id)).toThrow('目标代码已存在');
  expect(() => register('qa', 'testing', 'https://qa.example.invalid', first.id)).toThrow('专用凭据');
  expect(() => register('qa', 'qa', 'https://testing.example.invalid', first.id)).toThrow('专用凭据');
  expect(registry.targets).toHaveLength(1);
  expect(app.app.bindings.forCredential(first.id)).toMatchObject([{ status: 'UNBOUND' }]);
  expect(app.app.bindings.forCredential(next.id)).toMatchObject([{ status: 'ACTIVE' }]);
  expect(register('other', 'testing', 'https://TESTING.example.invalid:443/path', first.id)).toMatchObject({
    targetCode: 'other',
    targetAppCode: 'studio',
    credential: { credentialId: first.id },
    versionNo: '0'
  });
});

for (const width of [390, 657, 1280]) {
  test('凭据停用重新排序后同一行的启用按钮应在视口内，撤销后回列表 · ' + width, async ({ consolePage: page }) => {
    await page.setViewportSize({ width, height: 640 });
    await page.getByRole('tab', { name: 'App 凭据' }).click();
    const name = '演示服务账号';
    const button = (action: string) => page.getByRole('button', { name: action + ' ' + name, exact: true });
    const disable = button('停用');
    const enable = button('启用');
    const revoke = button('撤销');
    await disable.click();
    const dialog = page.getByRole('dialog');
    await dialog.getByRole('button', { name: '取消', exact: true }).click();
    await expect(disable).toBeFocused();
    await expect(disable).toBeInViewport();
    await disable.press('Enter');
    await dialog.getByRole('button', { name: '停用凭据' }).press('Enter');
    await expect(dialog).toBeHidden();
    await expect(enable).toBeFocused();
    await expect(enable).toBeInViewport({ ratio: 1 });
    await enable.press('Enter');
    await dialog.getByRole('button', { name: '启用凭据' }).click();
    await expect(disable).toBeFocused();
    await expect(disable).toBeInViewport({ ratio: 1 });
    await revoke.click();
    await dialog.getByRole('button', { name: '撤销凭据' }).click();
    await expect(revoke).toHaveCount(0);
    await expect(page.getByRole('region', { name: '凭据列表' })).toBeFocused();
    await expect(page.getByRole('row').filter({ hasText: name })).toContainText('已撤销');
  });
}

test('外部账号更换通用凭据时移除旧授权连接，切换认证方式会清除绑定，验证后回到列表', async ({ consolePage: page }) => {
  await page.getByRole('tab', { name: '外部站点账号' }).click();
  await page.setViewportSize({ width: 360, height: 820 });
  const main = page.locator('main');
  const create = main.getByText('新增账号', { exact: true });
  await create.click();
  const form = page.getByRole('dialog', { name: '新增外部账号' });
  await expectObjectTitle(form, '站点配置参数', '新增参数');
  const credential = form.getByRole('combobox', { name: '通用凭据' });
  const connection = form.getByRole('combobox', { name: 'OAuth 授权连接' });
  const mode = form.locator('#authMode');
  await form.getByLabel('归属主体类型', { exact: true }).fill('SYS_USER');
  await form.getByLabel('归属主体 ID', { exact: true }).fill('1001');
  await form.getByLabel('站点', { exact: true }).fill('audit-preview');
  await form.locator('#accountAlias').fill('模拟审批站点');
  await form.locator('#loginId').fill('example-login');
  await choose(page, mode, 'OAuth / Token');
  await choose(page, credential, '演示 OAUTH2_CLIENT · OAUTH2_CLIENT');
  await choose(page, connection, 'demo-authorization · READY');
  const selected = form
    .locator('.ant-form-item')
    .filter({ has: page.getByRole('combobox', { name: 'OAuth 授权连接' }) })
    .locator('.ant-select-selection-item');
  await expect(selected).toHaveText('demo-authorization · READY');
  await choose(page, credential, '演示 BEARER_TOKEN · BEARER_TOKEN');
  await expect(connection).toBeHidden();
  await choose(page, credential, '演示 OAUTH2_CLIENT · OAUTH2_CLIENT');
  await expect(connection).toBeVisible();
  await expect(selected).toHaveCount(0);
  await choose(page, connection, 'demo-authorization · READY');
  await choose(page, mode, '密码');
  await expect(connection).toBeHidden();
  await expect(form.locator('.ant-select-selection-item').filter({ hasText: 'OAUTH2_CLIENT' })).toHaveCount(0);
  await choose(page, credential, '演示服务账号 · USERNAME_PASSWORD');
  await form.getByRole('button', { name: '保存账号' }).click();
  await expect(form).toBeHidden();
  const row = main.locator('tr[data-row-key]:visible').filter({ hasText: '模拟审批站点' });
  await expect(row).toContainText('e***');
  await expect(row).not.toContainText('example-login');
  await row.getByRole('button', { name: '更多字段' }).click();
  await expect(row).toContainText('代次 1 · 待验证');
  await row.getByText('验证', { exact: true }).click();
  await page.locator('.ant-popover:visible').getByText('确认验证', { exact: true }).click();
  await expect(row).toContainText('当前身份已验证');
  const open = row.getByRole('button', { name: '验证记录' });
  await open.click();
  const history = page.getByRole('dialog', { name: /验证记录 · 模拟审批站点/ });
  await expect(history).toContainText('共 1 条验证任务');
  await page.keyboard.press('Escape');
  await expect(open).toBeFocused();
});

test('窄屏外部账号表单校验空白项并保留焦点，不产生横向滚动', async ({ consolePage: page }) => {
  await page.getByRole('tab', { name: '外部站点账号' }).click();
  await page.setViewportSize({ width: 320, height: 760 });
  const main = page.locator('main');
  const create = main.getByRole('button', { name: /新增账号/ });
  await create.click();
  const form = page.getByRole('dialog', { name: '新增外部账号' });
  const body = form.locator('.ant-modal-body');
  await expect.poll(() => body.evaluate((el) => el.scrollWidth - el.clientWidth), { timeout: 3000 }).toBe(0);
  await form.locator('#ownerType').fill('SYS_USER');
  await form.locator('#ownerId').fill('1001');
  for (const id of ['siteCode', 'accountAlias', 'loginId']) await form.locator('#' + id).fill('   ');
  await form.getByRole('button', { name: '保存账号' }).click();
  await expect(form.locator('#siteCode')).toBeFocused();
  for (const id of ['siteCode', 'accountAlias', 'loginId'])
    await expect(form.locator('#' + id)).toHaveAttribute('aria-invalid', 'true');
  await expect.poll(() => body.evaluate((el) => el.scrollWidth - el.clientWidth)).toBe(0);
  await form.getByText('取消', { exact: true }).click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(form).toBeHidden();
  await expect(create).toBeFocused();
});
