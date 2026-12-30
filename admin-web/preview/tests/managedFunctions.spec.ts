import { expect, type Page } from '@playwright/test';
import { expectChoiceTitle, choose, openMenu, test } from './console';
import { interrupt } from './mockTransport';

async function routes(page: Page) {
  await openMenu(page, '/platform/managed-function-routes');
  const main = page.locator('main');
  const edit = main.getByRole('button', { name: '编辑 document-render' });
  const editor = page.getByRole('dialog', { name: /^(新建|编辑)受控函数路由/ });
  const confirmation = page.getByRole('dialog', { name: /^确认.*路由/ });
  const publish = async (action = '发布') => {
    await editor.getByRole('button').filter({ hasText: action }).click();
    await confirmation.getByRole('button', { name: action, exact: true }).click();
  };
  const code = editor.getByPlaceholder('direct-http');
  const endpoint = editor.getByPlaceholder('https://example.com/invoke');
  return { main, edit, editor, confirmation, publish, code, endpoint };
}

test('受控函数路由不允许重复目标，修正后整单发布，重新打开可删除新目标并取消修改', async ({ consolePage: page }) => {
  const { edit, editor, confirmation, publish, code, endpoint } = await routes(page);
  await edit.click();
  await editor.getByText('添加 Target').click();
  await code.last().fill('render-http');
  await endpoint.last().fill('https://render.example.invalid/fallback');
  await publish();
  await expect(confirmation).toContainText('Target 编码不能重复');
  await confirmation.getByText('取消', { exact: true }).click();
  await expect(code.first()).toHaveValue('render-http');
  await expect(endpoint.last()).toHaveValue('https://render.example.invalid/fallback');
  await code.last().fill('fallback');
  await publish();
  await expect(editor).toBeHidden();
  await edit.click();
  await expect(code).toHaveCount(2);
  await expect(code.last()).toHaveValue('fallback');
  await editor.getByRole('button', { name: '删除 Target' }).last().click();
  await expect(code).toHaveCount(1);
  await editor.getByRole('button', { name: '取消发布' }).click();
  await page.getByText('放弃修改', { exact: true }).click();
  await expect(editor).toBeHidden();
  await edit.click();
  await expect(code).toHaveCount(2);
  await expect(code.last()).toHaveValue('fallback');
});

test('全局函数路由新建先校验 endpoint，取消确认后可以改为 App 共享并按新作用域回显', async ({ consolePage: page }) => {
  const { main, editor, confirmation, code, endpoint, publish } = await routes(page);
  await main.getByRole('button', { name: '新建路由' }).click();
  await editor.getByPlaceholder('external.site-operation').fill('archive');
  await code.fill('primary');
  await endpoint.fill('https://archive.example.invalid/run?x=1');
  await editor.getByRole('button', { name: '新建', exact: true }).click();
  await expect(editor).toContainText('绝对 http/https URI');
  await endpoint.fill('https://archive.example.invalid/run');
  await editor.getByRole('button', { name: '新建', exact: true }).click();
  await confirmation.getByText('取消', { exact: true }).click();
  await expect(editor).toBeVisible();
  await expect(main.getByRole('button', { name: '编辑 archive' })).toHaveCount(0);
  await editor.getByText('App 共享', { exact: true }).click();
  await expectChoiceTitle(editor, '作用域', 'radiogroup');
  await publish('新建');
  await expect(editor).toBeHidden();
  await main.getByRole('button', { name: '编辑 archive' }).click();
  await expect(editor.getByLabel('App 共享', { exact: true })).toBeChecked();
  await expect(code).toHaveValue('primary');
  await expect(endpoint).toHaveValue('https://archive.example.invalid/run');
});

test('路由超时清空后拦截发布，取消确认保留输入，发布后按等效单位回显组合时长', async ({ consolePage: page }) => {
  const { edit, editor, confirmation, publish } = await routes(page);
  const amount = editor.getByRole('spinbutton', { name: '超时数值' });
  const unit = editor.getByRole('combobox', { name: '超时单位' });
  const submit = editor.getByRole('button', { name: '发布', exact: true });
  await edit.click();
  await amount.clear();
  await submit.click();
  await expect(editor.getByText('请设置超时时间')).toBeVisible();
  await expect(confirmation).toBeHidden();
  await expect(amount).toBeFocused();
  await choose(page, unit, '秒');
  await amount.fill('0');
  await submit.click();
  await expect(editor.getByText('超时时间必须大于 0')).toBeVisible();
  await amount.fill('1.2345');
  await submit.click();
  await expect(editor.getByText('秒数最多保留三位小数')).toBeVisible();
  await choose(page, unit, '分钟');
  await submit.click();
  await expect(editor.getByText('分钟和小时必须是整数')).toBeVisible();
  await choose(page, unit, '秒');
  await amount.fill('75');
  await submit.click();
  await confirmation.getByText('取消', { exact: true }).click();
  await expect(amount).toHaveValue('75');
  for (const [duration, label] of [
    ['75', '秒'],
    ['90', '分钟'],
    ['2', '小时'],
    ['60.125', '秒']
  ]) {
    await choose(page, unit, label);
    await amount.fill(duration);
    await publish();
    await expect(editor).toBeHidden();
    await edit.click();
    await expect(amount).toHaveValue(duration);
    await expect(editor.getByText(label, { exact: true })).toBeVisible();
  }
});

test('云函数会话路由按平台校验配置、保留请求头和 Cookie 名，切回无状态后清理隐藏字段', async ({
  consolePage: page
}) => {
  const { edit, editor, confirmation, publish, endpoint } = await routes(page);
  const select = (name: string, option: string) =>
    choose(page, editor.getByRole('combobox', { name: new RegExp(name + '$') }), option);
  const submit = editor.getByRole('button', { name: '发布', exact: true });
  const key = editor.getByRole('textbox', { name: /sessionRouting.keyName/ });
  const region = editor.getByPlaceholder('ap-hongkong');
  const profile = editor.getByPlaceholder('aliyun-sandbox');
  const fn = editor.getByRole('textbox', { name: /functionName/ });
  const qualifier = editor.getByPlaceholder('可选', { exact: true });
  await edit.click();
  await select('platform', 'TENCENT_SCF');
  await select('transport', 'TENCENT_SCF');
  await expect(endpoint).toBeHidden();
  await select('invocationMode', 'ASYNC');
  await select('sessionRouting.type', 'HEADER');
  await submit.click();
  await expect(editor).toContainText('实例 Session 路由需要控制面凭据配置');
  await expect(editor).toContainText('云厂商目标需要 region');
  await expect(editor).toContainText('云厂商目标需要 functionName');
  await expect(editor).toContainText('请输入实例 Session 路由键名');
  await profile.fill('scf-demo');
  await region.fill('ap-shanghai');
  await fn.fill('demo-render');
  await qualifier.fill('release');
  await key.fill('invalid name');
  await submit.click();
  await expect(editor).toContainText('必须是合法的 Header/Cookie 键名');
  for (const reserved of ['Host', 'X-Forwarded-For']) {
    await key.fill(reserved);
    await submit.click();
    await expect(confirmation).toBeHidden();
    await expect(editor).toContainText('不能使用保留的 Header 名称');
    await expect(key).toBeFocused();
  }
  await key.fill('X-SCF-Instance-Key');
  await publish();
  await expect(editor).toBeHidden();
  await edit.click();
  await expect(key).toHaveValue('X-SCF-Instance-Key');
  await expect(profile).toHaveValue('scf-demo');
  await expect(qualifier).toHaveValue('release');
  await expect(editor.getByText('ASYNC', { exact: true })).toBeVisible();
  await select('sessionRouting.type', 'COOKIE');
  await key.fill('scf-session');
  await publish();
  await expect(editor).toBeHidden();
  await edit.click();
  await expect(key).toHaveValue('scf-session');
  await select('sessionRouting.type', 'NONE');
  await select('platform', 'GENERIC');
  await select('transport', 'LOCAL');
  await expect(key).toBeHidden();
  await expect(profile).toBeHidden();
  await publish();
  await expect(editor).toBeHidden();
  await edit.click();
  await select('sessionRouting.type', 'COOKIE');
  await select('platform', 'ALIYUN_FC');
  await select('transport', 'DIRECT_HTTP');
  for (const input of [key, profile, region, fn, qualifier, endpoint]) await expect(input).toHaveValue('');
});

test('路由刷新和详情读取失败就地重试，取消后返回原行，删除失败保持确认可重试', async ({ consolePage: page }) => {
  const { edit, editor, main, code } = await routes(page);
  await expect(edit).toBeVisible();
  const list = /\/managed-functions\/routes$/;
  const detail = /\/managed-functions\/routes\/document-render$/;
  const keyword = main.getByPlaceholder('external.site-operation');
  await keyword.fill('  RENDER ');
  await keyword.press('Enter');
  await interrupt(page, list, 'send', 'GET');
  await main.getByRole('button', { name: '刷新路由列表' }).click();
  await expect(main).toContainText('网络异常');
  await main.getByRole('button', { name: /重试/ }).click();
  await expect(keyword).toHaveValue('  RENDER ');
  await expect(edit).toBeVisible();
  await interrupt(page, detail, 'send', 'GET');
  await edit.click();
  await expect(editor).toContainText('网络异常');
  await expect(editor.getByRole('button', { name: '发布', exact: true })).toBeDisabled();
  await editor.getByRole('button', { name: '重试加载' }).click();
  await expect(code).toHaveValue('render-http');
  await editor.getByRole('button', { name: '取消发布' }).click();
  await expect(edit).toBeFocused();
  const remove = main.getByRole('button', { name: '删除 document-render' });
  await remove.click();
  const dialog = page.getByRole('dialog', { name: /删除路由/ });
  const confirm = dialog.getByRole('button', { name: '删除路由', exact: true });
  await interrupt(page, detail, 'send', 'DELETE');
  await confirm.click();
  await expect(dialog).toContainText('网络异常');
  await expect(edit).toBeVisible();
  await confirm.click();
  await expect(dialog).toBeHidden();
  await expect(edit).toHaveCount(0);
  await main.getByText('重置', { exact: true }).click();
  await expect(keyword).toHaveValue('');
  await expect(edit).toHaveCount(0);
});

test('受控函数路由校验版本和启用权重，发布响应丢失后提示冲突并读回唯一修订', async ({ consolePage: page }) => {
  const { main, editor, edit, publish, confirmation, code } = await routes(page);
  const version = editor.getByPlaceholder('v1', { exact: true });
  const weight = editor.getByRole('spinbutton', { name: /weight/ });
  const enabled = editor.getByRole('switch', { name: /enabled/ });
  const submit = editor.getByRole('button', { name: '发布', exact: true });
  await edit.click();
  await expect(version).toHaveValue('v2');
  for (const [input, message] of [
    ['   ', '请输入配置版本'],
    ['v1', 'routeConfigVersion 必须与当前版本不同']
  ]) {
    await version.fill(input);
    await submit.click();
    await expect(editor).toContainText(message);
    await expect(version).toBeFocused();
  }
  await version.fill('v9007199254740993');
  await weight.fill('1.5');
  await submit.click();
  await expect(editor).toContainText('权重必须为 0 至 2147483647 的整数');
  await weight.fill('0');
  await submit.click();
  await expect(editor).toContainText('请至少启用一个权重大于 0 的目标');
  await expect(weight).toBeFocused();
  await weight.fill('2');
  await enabled.click();
  await submit.click();
  await expect(editor).toContainText('请至少启用一个权重大于 0 的目标');
  await enabled.click();
  await code.fill('new-render');
  const detail = /\/managed-functions\/routes\/document-render$/;
  await interrupt(page, detail, 'response', 'PUT');
  await publish();
  await expect(confirmation).toContainText('网络异常');
  const retry = confirmation.getByRole('button', { name: '发布', exact: true });
  await retry.click();
  await expect(confirmation).toContainText('路由已被他人更新或本次发布已生效');
  await expect(retry).toBeDisabled();
  await confirmation.getByText('取消', { exact: true }).click();
  await expect(code).toHaveValue('new-render');
  await expect(weight).toHaveValue('2');
  await expect(version).toHaveValue('v9007199254740994');
  await editor.getByRole('button', { name: '取消发布' }).click();
  await expect(editor).toBeHidden();
  const row = main.locator('tr[data-row-key]');
  await expect(row).toHaveCount(1);
  await expect(row).toContainText('v9007199254740993');
  await expect(row.getByText('2', { exact: true })).toBeVisible();
});
