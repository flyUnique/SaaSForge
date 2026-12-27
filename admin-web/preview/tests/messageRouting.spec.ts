import { expect, type Page } from '@playwright/test';
import { deliveryTemplateCode } from '../mocks/notificationTemplates';
import { choose, openMenu, selectMenu, test } from './console';

async function smsRouting(page: Page) {
  await openMenu(page, '/platform/messages');
  const main = page.locator('main');
  const rows = main.locator('tr[data-row-key]:visible');
  const editor = page.getByRole('dialog').last();
  const combo = (name: RegExp) => editor.getByRole('combobox', { name });
  const pick = (name: RegExp, value: string) => choose(page, combo(name), value);
  const tab = (name: string) => main.getByRole('tab', { name, exact: true }).click();
  const section = (name: string) => editor.getByRole('tab', { name, exact: true }).click();
  const row = (key: string) => rows.filter({ hasText: key });
  await tab('消息模板');
  for (const [code, region] of [
    ['notice-cn', '大陆'],
    ['notice-hk', '香港']
  ]) {
    await main.getByText('新增模板', { exact: true }).click();
    await editor.getByLabel('模板名称').fill(region + '短信');
    await editor.getByLabel('模板编码').fill(code);
    await editor.getByLabel('正文模板').fill(region + '任务通知');
    const channels = combo(/渠道/);
    await channels.press('ArrowDown');
    const menu = await selectMenu(page, channels);
    await menu.getByTitle('短信', { exact: true }).click();
    await menu.getByTitle('站内信', { exact: true }).click();
    await channels.press('Escape');
    if (region === '香港') {
      await pick(/短信区域/, '香港');
      await pick(/国际短信类型/, '通知 (NOTIFY)');
    } else {
      await pick(/短信发送模式/, '直发正文 (DIRECT_CONTENT)');
      await editor.getByLabel('短信签名 signName').fill('通知中心');
    }
    await editor.getByText('保存', { exact: true }).click();
    await expect(editor).toBeHidden();
    await row(code).getByText('发布', { exact: true }).click();
    await expect(row(code)).toContainText('已发布');
  }

  const bind = async (phones: string[]) => {
    await section('模板绑定');
    await pick(/渠道/, '短信');
    await combo(/模板编码/).fill('notice-cn');
    await editor.getByRole('switch', { name: '启用模板路由' }).click();
    await expect(combo(/大陆模板/)).toHaveValue('notice-cn');
    await combo(/香港模板/).fill('notice-hk');
    await expect(editor).toContainText('失败并记录');
    await section('收件人策略');
    await pick(/策略类型/, '固定收件人 (FIXED_RECIPIENTS)');
    for (const phone of phones) {
      await editor.getByText('新增固定收件人', { exact: true }).click();
      await choose(page, combo(/收件人类型/).last(), '手机号');
      await editor.getByRole('textbox', { name: '收件人 ID', exact: true }).last().fill(phone);
    }
  };
  return { tab, main, editor, row, bind, pick, section };
}

test('手动发送按手机号逐人匹配地区模板，无法匹配的号码独立记录失败', async ({ consolePage: page }) => {
  const { tab, main, row, bind, editor } = await smsRouting(page);
  await tab('发送消息记录');
  await main.getByRole('button', { name: '手动发送' }).click();
  await bind(['+8613800000011', '+85251230022', '+12025550133']);
  await editor.getByText('发送通知', { exact: true }).click();
  await expect(editor.getByLabel('业务类型 bizType')).toBeFocused();
  await editor.getByLabel('业务类型 bizType').fill('task');
  await editor.getByLabel('业务 ID bizId').fill('task-1');
  await editor.getByText('发送通知', { exact: true }).click();
  await expect(editor).toBeHidden();
  await expect(main).toContainText('共 32 条');
  const cn = row('***11'),
    hk = row('***22'),
    unknown = row('***33');
  await expect(cn).toContainText('notice-cn');
  await expect(cn).toContainText('已发送');
  await expect(hk).toContainText('notice-hk');
  await expect(hk).toContainText('已发送');
  await hk.getByText('详情').click();
  await expect(editor).toContainText('香港任务通知');
  await expect(editor).not.toContainText('+85251230022');
  await editor.getByText('关闭', { exact: true }).click();
  await expect(unknown).toContainText('失败');
  await unknown.getByText('详情').click();
  await expect(editor).toContainText('NOTIFICATION_TEMPLATE_ROUTE_UNRESOLVED');
  await expect(editor).not.toContainText('+12025550133');
  await expect(editor).toContainText('0 / 3');
  await editor.getByText('重发', { exact: true }).click();
  await editor.getByText('取消', { exact: true }).click();
  await expect(editor).toContainText('0 / 3');
  await editor.getByText('关闭', { exact: true }).click();
  await expect(unknown).toContainText('失败');
});

test('规则干跑和调试预览使用默认模板，模拟试发取消不落记录，确认后按测试号码投递香港模板', async ({
  consolePage: page
}) => {
  const { tab, main, row, bind, editor, section, pick } = await smsRouting(page);
  await tab('事件规则');
  await row('任务完成提醒').getByText('编辑', { exact: true }).click();
  await bind(['+8613800000011']);
  await editor.getByText('保存草稿', { exact: true }).click();
  await expect(editor).toBeHidden();
  const rule = row('任务完成提醒');
  await rule.getByText('链路调试').click();
  await editor.getByText('干跑校验').click();
  const preview = editor.getByRole('region', { name: '短信预览' });
  await expect(preview).toContainText('大陆任务通知');
  await editor.getByLabel('真实发送到测试通道').check();
  await pick(/测试通道/, '短信');
  await pick(/电话国家或地区代码/, '+852 香港');
  const phone = editor.getByLabel('接收手机号码');
  await phone.fill('51230022');
  const send = () => editor.getByText('真实发送', { exact: true }).click();
  const confirm = page.getByRole('dialog', { name: '确认规则链路真实发送？' });
  await send();
  await confirm.getByRole('button', { name: '取消', exact: true }).click();
  await expect(confirm).toBeHidden();
  await expect(phone).toHaveValue('51230022');
  await send();
  await confirm.getByRole('button', { name: '确认发送', exact: true }).click();
  await expect(confirm).toBeHidden();
  await expect(editor).toContainText('+852****0022');
  await expect(preview).toContainText('大陆任务通知');
  await editor.getByText('关闭', { exact: true }).click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(editor).toBeHidden();
  await tab('发送消息记录');
  await expect(main).toContainText('共 30 条');
  await expect(row('+852****0022')).toContainText('notice-hk');
  await expect(main).not.toContainText('+85251230022');
  await tab('事件规则');
  await rule.getByText('编辑', { exact: true }).click();
  await section('收件人策略');
  await expect(editor.getByRole('textbox', { name: '收件人 ID', exact: true })).toHaveValue('+8613800000011');
});

test('切到联系人地区识别，使用默认模板只影响未匹配的号码', async ({ consolePage: page }) => {
  const { tab, main, row, bind, editor, pick, section } = await smsRouting(page);
  await tab('发送消息记录');
  await main.getByRole('button', { name: '手动发送' }).click();
  await editor.getByLabel('业务类型 bizType').fill('task');
  await editor.getByLabel('业务 ID bizId').fill('task-2');
  await bind(['+85251230022', '+12025550133']);
  await section('模板绑定');
  await pick(/路由策略/, '联系人地区识别 (CONTACT_REGION)');
  await pick(/未匹配处理/, '使用默认模板');
  await editor.getByText('发送通知', { exact: true }).click();
  await expect(editor).toBeHidden();
  await expect(main).toContainText('共 31 条');
  await expect(row('***22')).toContainText('notice-hk');
  await expect(row('***33')).toContainText('notice-cn');
  await expect(row('***33')).toContainText('已发送');
});

test('手机号分类仅接受受支持的国际区号、号段和位数，非必选策略允许回退', () => {
  const binding = {
    channel: 'SMS' as const,
    required: true,
    templateCode: 'default',
    routeStrategy: { strategyType: 'SMS_REGION', required: true },
    templateRoutes: [
      { routeKey: 'MAINLAND_CN', templateCode: 'cn' },
      { routeKey: 'HONG_KONG', templateCode: 'hk' }
    ]
  };
  expect(deliveryTemplateCode(binding, ' +86 138-0000-0000 ')).toBe('cn');
  expect(deliveryTemplateCode(binding, '+852 4123-0000')).toBe('hk');
  for (const phone of [undefined, '13800000000', '+85231230000', '+8525123000', '+8623800000000', '+12025550133']) {
    expect(deliveryTemplateCode(binding, phone)).toBeUndefined();
    expect(
      deliveryTemplateCode({ ...binding, routeStrategy: { ...binding.routeStrategy, required: false } }, phone)
    ).toBe('default');
  }
  expect(
    deliveryTemplateCode(
      { ...binding, channel: 'EMAIL', routeStrategy: { strategyType: 'CONTACT_REGION', required: true } },
      '+85251230000'
    )
  ).toBeUndefined();
});
