import { expect, type Page } from '@playwright/test';
import { test, openMenu, choose } from './console';

async function prepare(page: Page, mode: '顺序签署' | '并行签署', optional = false) {
  await openMenu(page, '/platform/contracts');
  await page.getByRole('button', { name: '管理版本 服务协议' }).click();
  await page.getByText('新建草稿版本', { exact: true }).click();
  const editor = page.getByRole('dialog', { name: /版本工作区/ });
  if (mode === '并行签署') await editor.getByText('并行签署', { exact: true }).click();
  await editor.getByRole('tab', { name: '变量与样例' }).click();
  await editor.getByText('新增签署角色', { exact: true }).click();
  await editor.getByLabel('SIGNER_2 角色名称', { exact: true }).fill('乙方');
  await choose(page, editor.getByRole('combobox', { name: 'SIGNER_2 签署来源' }), '业务相对方');
  if (optional) await editor.getByRole('checkbox', { name: '必须签署' }).last().uncheck();
  await editor.getByRole('tab', { name: '签署版面' }).click();
  await editor.getByRole('button', { name: '刷新 PDF 预览' }).click();
  await expect(editor.getByRole('button', { name: '签署区 OUR_SEAL', exact: true })).toBeVisible();
  await editor.getByRole('button', { name: '新增坐标签署区' }).click();
  await choose(page, editor.getByRole('combobox', { name: '签署角色', exact: true }), '乙方');
  await editor.getByText('保存草稿', { exact: true }).click();
  await editor.getByRole('button', { name: '后端校验' }).click();
  await editor.getByRole('button', { name: '发布版本' }).click();
  await expect(editor).toContainText('已发布版本只读');
  await editor.getByRole('button', { name: '关闭版本工作区' }).click();
  await page.getByRole('button', { name: '调试签署 服务协议' }).click();
  const debug = page.getByRole('dialog', { name: '调试签署流程' });
  const start = debug.getByRole('button', { name: '开始调试签署' });
  const name = debug.getByLabel('乙方姓名');
  const company = debug.getByLabel('乙方机构名称');
  const email = debug.getByLabel('乙方邮箱');
  const phone = debug.getByLabel('乙方手机号');
  await expect(debug).toContainText('本次调试只创建模拟合同实例');
  await expect(debug).not.toContainText('真实签署账号');
  await expect(name).toHaveAttribute('placeholder', /虚构/);
  await start.click();
  await expect(name).toBeFocused();
  await expect(name).toHaveAccessibleDescription('请填写调试运行时业务相对方签署人姓名。');
  await name.fill('演示签署人');
  await email.fill('demo-signer@example.invalid');
  await start.click();
  await expect(company).toBeFocused();
  await expect(company).toHaveAccessibleDescription('请填写调试运行时业务相对方机构名称。');
  await expect(company).toHaveAttribute('aria-invalid', 'true');
  await expect(debug.getByRole('link', { name: '打开签署链接' })).toHaveCount(0);
  await company.fill('演示相对方');
  await expect(company).not.toHaveAttribute('aria-invalid', 'true');
  if (mode === '顺序签署') {
    const viewport = page.viewportSize();
    await page.setViewportSize({ width: 390, height: 720 });
    await email.clear();
    await start.click();
    await expect(phone).toBeFocused();
    await expect(phone).toBeInViewport({ ratio: 0.99 });
    await email.fill('demo-signer@example.invalid');
    await expect(phone).not.toHaveAttribute('aria-invalid', 'true');
    await phone.fill('+85290000000');
    await email.fill('partner@example.com');
    await start.click();
    await expect(phone).toBeFocused();
    await phone.clear();
    await start.click();
    await expect(email).toBeFocused();
    await expect(email).toHaveAccessibleDescription(/虚构手机号或邮箱/);
    await expect(name).toHaveValue('演示签署人');
    await expect(company).toHaveValue('演示相对方');
    await email.fill('demo-signer@example.invalid');
    if (viewport) await page.setViewportSize(viewport);
  }
  await start.click();
  await expect(debug).toContainText('签署中');
  await debug.getByText('刷新状态').click();
  await expect(debug).toContainText('乙方（SIGNER_2）');
  return debug;
}
for (const mode of ['顺序签署', '并行签署'] as const) {
  test('合同模板增加业务相对方，' + mode + '按角色显示链接，全部完成后才能归档', async ({ consolePage: page }) => {
    const debug = await prepare(page, mode);
    const links = debug.getByRole('link', { name: '打开签署链接' });
    await expect(links).toHaveCount(mode === '顺序签署' ? 1 : 2);
    const sign = async (name: string) => {
      const pending = page.context().waitForEvent('page');
      await links.first().click();
      const tab = await pending;
      await expect(tab.locator('main')).toContainText(name);
      await tab.getByText('模拟签署', { exact: true }).click();
      await tab.getByText('确认签署', { exact: true }).click();
      await expect(tab.locator('main')).toContainText('模拟签署已完成');
      await tab.close();
      await debug.getByText('刷新状态').click();
    };
    const now = Date.now();
    await page.clock.setFixedTime(now);
    await sign('李言');
    await expect(debug).toContainText('签署中');
    await expect(links).toHaveCount(1);
    await expect(debug.getByRole('button', { name: '查看已签合同' })).toBeHidden();
    await sign('演示相对方');
    await expect(links).toHaveCount(0);
    await expect(debug).toContainText('签署已完成，签后文件归档中');
    await page.clock.setFixedTime(now + 5000);
    await debug.getByText('刷新状态').click();
    await expect(debug.getByRole('button', { name: '查看已签合同' })).toBeVisible();
    await debug.getByRole('button', { name: '关闭' }).last().click();
    await page.getByRole('tab', { name: '合同实例' }).click();
    const row = page.locator('tr[data-row-key]').filter({ hasText: 'CONTRACT_TEMPLATE_DEBUG' });
    await expect(row).toContainText('已签署');
    await row.getByText('查看', { exact: true }).click();
    const detail = page.getByRole('dialog', { name: /合同 CT/ });
    await detail.getByText('签约时签署人').click();
    await expect(detail).toContainText('演示相对方');
    await expect(detail).not.toContainText('demo-signer@example.invalid');
  });
}
for (const optional of [true, false]) {
  test(
    '并行签署中' + (optional ? '非必签方拒签后必签方可以继续签署' : '必签方拒签，其他已打开页面无法继续签署'),
    async ({ consolePage: page }) => {
      const debug = await prepare(page, '并行签署', optional);
      const links = debug.getByRole('link', { name: '打开签署链接' });
      await expect(links).toHaveCount(2);
      const open = async (index: number) => {
        const pending = page.context().waitForEvent('page');
        await links.nth(index).click();
        return await pending;
      };
      const initiator = await open(0);
      await initiator.getByRole('button', { name: '模拟签署' }).click();
      const other = await open(1);
      await expect(other.locator('main')).toContainText('演示相对方');
      await other.getByRole('button', { name: '拒绝签署' }).click();
      await other.getByLabel('拒签原因').fill('缺少附件');
      await other.getByRole('button', { name: '确认拒签' }).click();
      await expect(other.locator('main')).toContainText('已拒绝本次签署');
      await other.close();
      await debug.getByText('刷新状态').click();
      await expect(links).toHaveCount(optional ? 1 : 0);
      await initiator.getByRole('button', { name: '确认签署' }).click();
      await expect(initiator.locator('main')).toContainText(optional ? '模拟签署已完成' : '签署链接已失效');
      await initiator.getByRole('button', { name: '返回控制台' }).click();
      await expect.poll(() => initiator.isClosed()).toBe(true);
      await debug.getByText('刷新状态').click();
      await expect(links).toHaveCount(0);
      await debug.getByRole('button', { name: '关闭' }).last().click();
      await page.getByRole('tab', { name: '合同实例' }).click();
      const row = page.locator('tr[data-row-key]').filter({ hasText: 'CONTRACT_TEMPLATE_DEBUG' });
      await expect(row).toContainText(optional ? '已签署' : '已拒签');
      await expect(row.getByText('取消合同')).toBeHidden();
    }
  );
}
