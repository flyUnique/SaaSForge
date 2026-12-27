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

test('验证码预设贯通已发布模板和规则，切换事件时提示策略不适用，干跑按真实上下文返回空收件人', async ({
  consolePage: page
}) => {
  await openMenu(page, '/platform/messages');
  const main = page.locator('main');
  const tab = (name: string) => main.getByRole('tab', { name, exact: true }).click();
  const editor = page.getByRole('dialog').last();
  const row = (code: string) => main.locator('tr[data-row-key]:visible').filter({ hasText: code });
  const section = (name: string) => editor.getByRole('tab', { name, exact: true }).click();
  const select = (name: RegExp, value: string) => choose(page, editor.getByRole('combobox', { name }), value);
  const preset = () => select(/快速预设/, '香港验证码短信 · verification.sms-code-requested');
  await tab('消息模板');
  await main.getByText('新增模板', { exact: true }).click();
  await preset();
  await editor.getByText('保存', { exact: true }).click();
  await expect(editor).toBeHidden();
  const template = row('verification_sms_code_hk');
  await template.getByText('发布', { exact: true }).click();
  await expect(template).toContainText('已发布');
  await tab('事件规则');
  await main.getByText('新增规则', { exact: true }).click();
  await preset();
  await section('触发与上下文');
  await expect(editor).toContainText('验证码短信请求 (verification.sms-code-requested · v1)');
  await expect(editor.getByRole('spinbutton', { name: /限流秒数/ })).toHaveValue('60');
  await section('模板绑定');
  await expect(editor.getByRole('combobox', { name: /模板编码/ })).toHaveValue('verification_sms_code_hk');
  await section('收件人策略');
  await expect(editor).toContainText('Verification challenge recipient');
  await expect(editor).toContainText('该策略无需配置，会根据触发上下文解析收件人');
  await expect(editor.getByText('新增配置项')).toHaveCount(0);
  await section('触发与上下文');
  await select(/触发定义/, '任务完成 (task.completed · v1)');
  await editor.getByText('保存草稿', { exact: true }).click();
  await expect(editor.getByText(/该策略不适用于当前触发定义/)).toBeVisible();
  await section('触发与上下文');
  await select(/触发定义/, '验证码短信请求 (verification.sms-code-requested · v1)');
  await editor.getByText('保存草稿', { exact: true }).click();
  await expect(editor).toBeHidden();
  const rule = row('verification_sms_code_hk');
  await expect(rule).toContainText('未发布');
  await rule.getByText('链路调试').click();
  await editor.getByLabel('验证码 code').fill('654321');
  await editor.getByText('干跑校验').click();
  await expect(editor.getByRole('region', { name: '短信预览' })).toContainText('您的驗證碼是 654321');
  await expect(editor).toContainText('VERIFICATION_CHALLENGE_RECIPIENT · EMPTY');
  await expect(editor).toContainText('干跑未解析到收件人');
  await editor.getByText('关闭', { exact: true }).click();
  await page.getByRole('button', { name: '放弃修改' }).click();
  await expect(editor).toBeHidden();
  await tab('发送消息记录');
  await expect(main).toContainText('共 29 条');
});

test('验证码邮件事件自动推荐无需配置的收件人，手动发送不展示受事件限制的策略', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/messages');
  const main = page.locator('main');
  const editor = page.getByRole('dialog').last();
  const section = (name: string) => editor.getByRole('tab', { name, exact: true }).click();
  const strategy = editor.getByRole('combobox', { name: /策略类型/ });
  const openStrategies = async () => {
    await section('收件人策略');
    await strategy.press('ArrowDown');
    return selectMenu(page, strategy);
  };
  await main.getByRole('button', { name: '手动发送' }).click();
  const manual = await openStrategies();
  await expect(manual).toContainText('固定收件人');
  await expect(manual).not.toContainText('VERIFICATION_CHALLENGE_RECIPIENT');
  await strategy.press('Escape');
  await editor.getByText('取消', { exact: true }).click();
  await expect(editor).toBeHidden();
  await main.getByRole('tab', { name: '事件规则' }).click();
  await main.getByText('新增规则', { exact: true }).click();
  await section('触发与上下文');
  await choose(
    page,
    editor.getByRole('combobox', { name: /触发定义/ }),
    '验证码邮件请求 (verification.email-code-requested · v1)'
  );
  await expect(editor.getByRole('textbox', { name: /触发编码/ })).toHaveValue('verification.email-code-requested');
  const scoped = await openStrategies();
  await expect(scoped).toContainText('VERIFICATION_CHALLENGE_RECIPIENT');
  await expect(scoped).not.toContainText('固定收件人');
  await strategy.press('Escape');
  await expect(strategy).not.toHaveAttribute('aria-invalid', 'true');
  await expect(editor).toContainText('该策略无需配置，会根据触发上下文解析收件人');
  await expect(editor.getByText('新增配置项')).toHaveCount(0);
});

async function editTriggerRecipient(page: Page) {
  await openMenu(page, '/platform/messages');
  const main = page.locator('main');
  const rule = main.locator('tr[data-row-key]:visible').filter({ hasText: '任务完成提醒' });
  const dialog = page.getByRole('dialog').last();
  const section = (name: string) => dialog.getByRole('tab', { name, exact: true }).click();
  const chooseValue = (label: RegExp, value: string) =>
    choose(page, dialog.getByRole('combobox', { name: label }), value);
  const save = () => dialog.getByText('保存草稿', { exact: true }).click();
  const field = dialog.getByRole('combobox', { name: '收件人 ID 变量名' });
  const direct = dialog.getByRole('switch', { name: '字段为明文地址' });
  const debug = async () => {
    await expect(dialog).toBeHidden();
    await rule.getByText('链路调试').click();
    return () => dialog.getByRole('button', { name: '干跑校验' }).click();
  };
  await main.getByRole('tab', { name: '事件规则' }).click();
  await rule.getByText('编辑', { exact: true }).click();
  await section('收件人策略');
  await chooseValue(/策略类型/, '触发字段收件人 (TRIGGER_FIELD_RECIPIENT)');
  return { dialog, section, save, field, direct, chooseValue, debug };
}

test('触发字段策略校验变量名和渠道，收件人类型切换时重置明文开关，干跑清空变量不会复用示例', async ({
  consolePage: page
}) => {
  const { dialog, field, direct, chooseValue, save, debug } = await editTriggerRecipient(page);
  await expect(direct).toBeDisabled();
  await save();
  await expect(field).toBeFocused();
  await field.fill('owner-id');
  await save();
  await expect(field).toBeFocused();
  await expect(dialog).toContainText('变量名须以字母开头');
  await field.fill('ownerId');
  await field.press('Tab');
  await chooseValue(/收件人类型/, '手机号');
  await expect(dialog.getByText('短信', { exact: true })).toBeVisible();
  await expect(direct).toBeEnabled();
  await direct.click();
  await expect(direct).toBeChecked();
  await chooseValue(/收件人类型/, '系统用户');
  await expect(direct).not.toBeChecked();
  await expect(direct).toBeDisabled();
  await expect(field).toHaveValue('ownerId');
  await save();
  const run = await debug();
  await run();
  await expect(dialog).toContainText('TRIGGER_FIELD_RECIPIENT · RESOLVED');
  await dialog.getByText('高级选项（一般不用改）').click();
  const json = dialog.getByRole('textbox', { name: '额外变量 JSON' });
  await json.fill('{}');
  await run();
  await expect(dialog).toContainText('TRIGGER_FIELD_RECIPIENT_FIELD_MISSING');
  await expect(dialog).not.toContainText('TRIGGER_FIELD_RECIPIENT · RESOLVED');
  await json.fill('{"ownerId":"1002"}');
  await run();
  await expect(dialog).toContainText('TRIGGER_FIELD_RECIPIENT · RESOLVED');
  await expect(dialog).not.toContainText('FIELD_MISSING');
});

test('邮箱触发字段在未开启明文时要求地址摘要，诊断后补充关联字段可重试', async ({ consolePage: page }) => {
  const { dialog, section, save, field, direct, chooseValue, debug } = await editTriggerRecipient(page);
  await chooseValue(/收件人类型/, '邮箱地址');
  await field.fill('ownerId');
  await field.press('Tab');
  await expect(direct).not.toBeChecked();
  await section('模板绑定');
  await chooseValue(/渠道/, '邮件');
  await save();
  const run = await debug();
  await run();
  await expect(dialog).toContainText('TRIGGER_FIELD_RECIPIENT_HASH_FIELD_MISSING');
  await dialog.getByText('高级选项（一般不用改）').click();
  await dialog
    .getByRole('textbox', { name: '额外变量 JSON' })
    .fill('{"ownerId":"1002","ownerIdHash":"mock-address-reference"}');
  await run();
  await expect(dialog).toContainText('TRIGGER_FIELD_RECIPIENT · RESOLVED');
  await expect(dialog).not.toContainText('HASH_FIELD_MISSING');
});

test('收件人类型与渠道冲突时拒绝保存，修正策略后无对应模板的通道在干跑中跳过', async ({ consolePage: page }) => {
  const { dialog, field, chooseValue, save, debug } = await editTriggerRecipient(page);
  await chooseValue(/收件人类型/, '邮箱地址');
  await field.fill('ownerId');
  await field.press('Tab');
  const channels = dialog.getByRole('combobox', { name: /^\*?\s*渠道$/ });
  await channels.press('ArrowDown');
  const menu = await selectMenu(page, channels);
  await menu.getByTitle('站内信', { exact: true }).click();
  await menu.getByTitle('邮件', { exact: true }).click();
  await channels.press('Escape');
  await save();
  await expect(channels).toBeFocused();
  await expect(dialog.getByText('请为当前收件人类型选择匹配的渠道')).toBeVisible();
  await channels.press('ArrowDown');
  const retry = await selectMenu(page, channels);
  await retry.getByTitle('邮件', { exact: true }).click();
  await retry.getByTitle('站内信', { exact: true }).click();
  await channels.press('Escape');
  await save();
  const run = await debug();
  await run();
  await expect(dialog).toContainText('TRIGGER_FIELD_RECIPIENT · SKIPPED');
  await expect(dialog).not.toContainText('TRIGGER_FIELD_RECIPIENT · RESOLVED');
});
