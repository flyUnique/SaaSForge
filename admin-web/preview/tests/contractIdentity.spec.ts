import { expect, type Page } from '@playwright/test';
import { choose, openMenu, test } from './console';

async function identities(page: Page) {
  await openMenu(page, '/platform/contracts');
  const main = page.locator('main');
  await main.getByRole('tab', { name: '签署身份' }).click();
  const button = (name: string) => main.getByRole('button', { name: new RegExp(name + '$') });
  const row = (...values: string[]) =>
    values.reduce((result, hasText) => result.filter({ hasText }), main.locator('tr[data-row-key]'));
  const dialog = page.getByRole('dialog');
  const submit = () => dialog.getByText('确定', { exact: true }).click();
  const fill = (key: string, value: string) => dialog.locator('#' + key).fill(value);
  const confirmDisable = () => page.getByText('确认停用', { exact: true }).click();
  const ready = button('检查就绪状态');
  await expect(ready).toBeEnabled();
  return { main, button, row, dialog, submit, fill, ready, confirmDisable };
}

test('签署人新增、重名编辑重试与脱敏，改用新授权后停用并刷新', async ({ consolePage: page }) => {
  const { main, button, row, dialog, submit, fill, confirmDisable } = await identities(page);
  await button('新增签署人').click();
  await dialog.getByText('取消', { exact: true }).click();
  await expect(dialog).toBeHidden();
  await button('新增签署人').click();
  await fill('signerCode', ' tester_a ');
  await fill('signerName', ' 新签署人 ');
  await fill('email', 'tester@example.invalid');
  await submit();
  const signer = row('新签署人');
  await expect(signer).toContainText('TESTER_A');
  await expect(main).not.toContainText('tester@example.invalid');
  await signer.getByText('编辑').click();
  await expect(dialog.locator('#email')).toHaveValue('');
  await fill('signerCode', 'operator');
  await submit();
  await expect(dialog).toContainText('编码已存在');
  await expect(dialog.locator('#signerName')).toHaveValue('新签署人');
  await fill('signerCode', 'tester_b');
  await submit();
  await expect(signer).toContainText('TESTER_B');
  await button('新增授权').click();
  await choose(page, dialog.getByRole('combobox', { name: '签署人档案' }), '新签署人', '新签署');
  await submit();
  const grant = row('新签署人', '经办人');
  await expect(grant).toBeVisible();
  await grant.getByText('编辑').click();
  await choose(page, dialog.getByRole('combobox', { name: '授权身份' }), '授权代表');
  await submit();
  const edited = row('新签署人', '授权代表');
  await edited.getByText('停用').click();
  await confirmDisable();
  await expect(edited).toHaveCount(0);
  await signer.getByText('停用').click();
  await confirmDisable();
  await expect(signer).toHaveCount(0);
  await button('刷新').click();
  await expect(row('李言', '经办人')).toBeVisible();
  await expect(signer).toHaveCount(0);
});

test('签署授权拒绝重叠有效期，不同身份可并存，停用原授权后可以再授权', async ({ consolePage: page }) => {
  const { button, row, dialog, submit, confirmDisable } = await identities(page);
  await button('新增授权').click();
  await submit();
  await expect(dialog).toContainText('授权有效期重叠');
  await choose(page, dialog.getByRole('combobox', { name: '授权身份' }), '法定代表人');
  await submit();
  const other = row('李言', '法定代表人');
  await expect(other).toBeVisible();
  await other.getByText('编辑').click();
  await choose(page, dialog.getByRole('combobox', { name: '授权身份' }), '经办人');
  await submit();
  await expect(dialog).toContainText('授权有效期重叠');
  await choose(page, dialog.getByRole('combobox', { name: '授权身份' }), '授权代表');
  await submit();
  await expect(row('李言', '授权代表')).toBeVisible();
  const operator = row('李言', '经办人');
  await operator.getByText('停用').click();
  await confirmDisable();
  await expect(operator).toHaveCount(0);
  await button('新增授权').click();
  await submit();
  await expect(operator).toHaveCount(1);
});

test('印章用途必填，编码在同一主体下唯一，另一主体可复用。停用印章或主体会重算就绪选项', async ({
  consolePage: page
}) => {
  const { main, button, row, dialog, submit, fill, ready, confirmDisable } = await identities(page);
  await button('新增主体').click();
  await fill('entityCode', 'partner_b');
  await fill('entityName', '合作主体');
  await submit();
  await expect(row('合作主体')).toBeVisible();
  await button('新增印章').click();
  await fill('sealCode', 'company');
  await fill('sealName', '合同章');
  await submit();
  await expect(dialog).toContainText('请输入用途');
  await fill('purpose', '签约');
  await submit();
  await expect(dialog).toContainText('编码已存在');
  await choose(page, dialog.getByRole('combobox', { name: '签署主体' }), '合作主体');
  await submit();
  const partnerSeal = row('合作主体', '合同章');
  await expect(partnerSeal).toContainText('COMPANY');
  await partnerSeal.getByText('编辑').click();
  await expect(dialog.locator('#sealCode')).toHaveValue('COMPANY');
  await fill('purpose', '续约');
  await submit();
  await expect(partnerSeal).toContainText('续约');
  await ready.click();
  await expect(main).toContainText('eSign 配置已就绪');
  await button('停用印章 公司印').click();
  await page.getByText('取消', { exact: true }).click();
  await expect(ready).toBeEnabled();
  await button('停用印章 公司印').click();
  await confirmDisable();
  await expect(button('停用印章 公司印')).toHaveCount(0);
  await expect(ready).toBeDisabled();
  await expect(main).not.toContainText('eSign 配置已就绪');
  await button('停用签署主体 示例技术有限公司').click();
  await confirmDisable();
  await expect(button('停用签署主体 示例技术有限公司')).toHaveCount(0);
  await expect(
    main.getByRole('combobox', { name: '签署主体' }).locator('xpath=ancestor::*[contains(@class,"ant-select ")][1]')
  ).toContainText('合作主体');
  await expect(ready).toBeDisabled();
});

test('已停用档案的历史授权仍可撤销，但不能拿来检查就绪或创建新绑定', async ({ consolePage: page }) => {
  const { main, button, ready, dialog, confirmDisable } = await identities(page);
  await button('停用签署人档案 李言').click();
  await confirmDisable();
  await expect(button('停用签署人档案 李言')).toHaveCount(0);
  await expect(main.getByRole('combobox', { name: '签署人授权' })).toBeDisabled();
  await expect(ready).toBeDisabled();
  await button('配置 eSign 绑定').click();
  await expect(dialog).not.toContainText('签署人已绑定');
  await expect(dialog).not.toContainText('1201');
  await dialog.getByText('取消', { exact: true }).click();
  await main.getByRole('tab', { name: '合同模板' }).click();
  await button('调试签署 服务协议').click();
  await expect(dialog).toContainText('发布版本缺少默认我方签署人授权');
  await dialog.press('Escape');
  await expect(dialog).toBeHidden();
  await main.getByRole('tab', { name: '签署身份' }).click();
  await main.getByRole('button', { name: /停用签署授权/ }).click();
  await confirmDisable();
  await expect(main.getByRole('button', { name: /停用签署授权/ })).toHaveCount(0);
});

test('授权有效期到点自动开放就绪检查，失效撤下结果并可编辑解除限制', async ({ consolePage: page }) => {
  await page.clock.install({ time: new Date('2027-01-03T01:00:00Z') });
  const { main, row, dialog, submit, ready } = await identities(page);
  const operator = row('李言', '经办人');
  await operator.getByText('编辑').click();
  const start = dialog.getByRole('textbox', { name: '生效时间' });
  const end = dialog.getByRole('textbox', { name: '失效时间' });
  await start.fill('2027-01-03 09:02:00');
  await start.press('Tab');
  await end.fill('2027-01-03 09:04:00');
  await end.press('Tab');
  await submit();
  await expect(dialog).toBeHidden();
  await expect(ready).toBeDisabled();
  await page.clock.fastForward(135000);
  await expect(ready).toBeEnabled();
  await ready.click();
  const result = main.getByText('eSign 配置已就绪', { exact: true });
  await expect(result).toBeVisible();
  await page.clock.fastForward(120000);
  await expect(ready).toBeDisabled();
  await expect(result).toBeHidden();
  await operator.getByText('编辑').click();
  await expect(start).toHaveValue('2027-01-03 09:02:00');
  await expect(end).toHaveValue('2027-01-03 09:04:00');
  await end.fill('');
  await end.press('Tab');
  await submit();
  await expect(dialog).toBeHidden();
  await expect(ready).toBeEnabled();
  await expect(result).toBeHidden();
});
