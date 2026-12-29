import { expect, type Page, type Locator } from '@playwright/test';
import { readFile } from 'node:fs/promises';
import { PDFDocument } from 'pdf-lib';
import { test, openMenu, login } from './console';

async function startSigning(page: Page) {
  await openMenu(page, '/platform/contracts');
  const main = page.locator('main');
  await main.getByRole('tab', { name: '合同实例' }).click();
  const row = main.locator('tr[data-row-key]').filter({ hasText: 'CT-6002' });
  await row.getByText('发起签署', { exact: true }).click();
  await page.getByText('确认发起签署', { exact: true }).click();
  await expect(row).toContainText('签署中');
  const view = () => row.getByRole('button', { name: '查看合同 CT-6002' }).click();
  const detail = page.getByRole('dialog', { name: /合同 CT-6002/ });
  await view();
  const close = async () => {
    await detail.getByRole('button', { name: '关闭' }).last().click();
    await expect(detail).toBeHidden();
  };
  return { main, row, view, detail, close };
}

async function openLink(page: Page, detail: Locator) {
  const link = detail.getByRole('link', { name: '打开签署链接' });
  await expect(link).toHaveAttribute('href', /\/preview\/signing\.html#signing-/);
  const opened = page.context().waitForEvent('page');
  await link.click();
  const signer = await opened;
  await expect(signer.getByRole('heading', { name: '签署确认' })).toBeVisible();
  await expect(signer.locator('main')).toContainText('示例技术有限公司');
  await expect(signer.locator('main')).toContainText('李言');
  return signer;
}

test('合同签署链接可取消确认、模拟签署并回查归档 PDF，完成后旧链接不再开放', async ({ consolePage: page }) => {
  const { main, row, view, detail, close } = await startSigning(page);
  const now = Date.now();
  await page.clock.setFixedTime(now);
  const signer = await openLink(page, detail);
  await expect(signer.locator('main')).toContainText('CT-6002');
  const downloading = signer.waitForEvent('download');
  await signer.getByRole('link', { name: '下载待签合同' }).click();
  const download = await downloading;
  expect(download.suggestedFilename()).toBe('CT-6002.pdf');
  expect(await download.failure()).toBeNull();
  const pdf = await PDFDocument.load(await readFile(await download.path()));
  expect(pdf.getPageCount()).toBe(2);
  expect(pdf.getTitle()).toBe('服务协议');
  const stale = await openLink(page, detail);
  await stale.getByRole('button', { name: '模拟签署' }).click();
  await signer.getByRole('button', { name: '模拟签署' }).click();
  await signer.getByRole('button', { name: '暂不签署' }).click();
  await signer.getByRole('button', { name: '模拟签署' }).click();
  await signer.getByRole('button', { name: '确认签署' }).click();
  await expect(signer.locator('main')).toContainText('模拟签署已完成');
  await stale.getByRole('button', { name: '确认签署' }).click();
  await expect(stale.locator('main')).toContainText('签署链接已失效');
  await stale.close();
  await signer.reload();
  await expect(signer.locator('main')).toContainText('签署链接已失效');
  await expect(signer.getByRole('button', { name: '模拟签署' })).toBeHidden();
  await signer.close();
  await close();
  await main.getByText('查询', { exact: true }).click();
  await expect(row).toContainText('已签署');
  await expect(row.getByText('取消合同')).toBeHidden();
  await view();
  await expect(detail).toContainText('签署已完成，签后文件归档中');
  await expect(detail.getByText('查看已签合同', { exact: true })).toBeHidden();
  await close();
  await page.clock.setFixedTime(now + 5000);
  await view();
  await expect(detail.getByText('查看已签合同', { exact: true })).toBeVisible();
  await expect(detail.getByRole('link', { name: '打开签署链接' })).toHaveCount(0);
  for (const name of ['查看生成合同', '查看已签合同']) {
    const pending = page.context().waitForEvent('page');
    await detail.getByRole('button', { name }).click();
    const preview = await pending;
    await expect(preview).toHaveURL(/^blob:/);
    await preview.close();
  }
  await close();
});

test('调试签署从链接拒签，原窗口刷新显示拒签，实例列表和签约快照一致', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/contracts');
  const main = page.locator('main');
  await main.getByRole('button', { name: '调试签署 服务协议' }).click();
  const debug = page.getByRole('dialog', { name: '调试签署流程' });
  await debug.getByText('开始调试签署').click();
  await expect(debug).toContainText('签署中');
  await debug.getByText('刷新状态').click();
  const signer = await openLink(page, debug);
  await signer.setViewportSize({ width: 390, height: 844 });
  await signer.getByRole('button', { name: '拒绝签署' }).click();
  const reason = signer.getByLabel('拒签原因');
  const reject = signer.getByRole('button', { name: '确认拒签' });
  await reason.fill('取消后清空');
  await signer.getByRole('button', { name: '暂不拒签' }).click();
  await signer.getByRole('button', { name: '拒绝签署' }).click();
  await expect(reason).toHaveValue('');
  expect(await signer.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await reason.fill('   ');
  await expect(reject).toBeDisabled();
  await reason.fill('请复核签署主体');
  await reject.click();
  await expect(signer.locator('main')).toContainText('已拒绝本次签署');
  await signer.close();
  await debug.getByText('刷新状态').click();
  await expect(debug).toContainText('已拒签');
  await expect(debug.getByRole('link', { name: '打开签署链接' })).toHaveCount(0);
  await debug.getByRole('button', { name: '关闭' }).last().click();
  await main.getByRole('tab', { name: '合同实例' }).click();
  const row = main.locator('tr[data-row-key]').filter({ hasText: 'CONTRACT_TEMPLATE_DEBUG' });
  await expect(row).toContainText('已拒签');
  await row.getByText('查看', { exact: true }).click();
  const detail = page.getByRole('dialog', { name: /合同 CT/ });
  await expect(detail).toContainText('已拒签');
  await expect(detail.getByText('查看已签合同')).toBeHidden();
});

test('取消合同后已经打开的签署页无法确认，原状态和快照保持已取消', async ({ consolePage: page }) => {
  const { row, view, detail, close } = await startSigning(page);
  const signer = await openLink(page, detail);
  await signer.getByRole('button', { name: '模拟签署' }).click();
  await close();
  await row.getByText('取消合同').click();
  await page.getByText('确认取消合同', { exact: true }).click();
  await expect(row).toContainText('已取消');
  await signer.getByRole('button', { name: '确认签署' }).click();
  await expect(signer.locator('main')).toContainText('签署链接已失效');
  await signer.close();
  await view();
  await expect(detail).toContainText('已取消');
  await expect(detail.getByRole('link', { name: '打开签署链接' })).toBeHidden();
  await expect(detail.getByText('查看已签合同')).toBeHidden();
});
test('签署链接过期后无法再签，查询与详情均展示签署已过期', async ({ consolePage: page }) => {
  const { main, row, view, detail, close } = await startSigning(page);
  const signer = await openLink(page, detail);
  await close();
  await page.clock.setFixedTime(Date.now() + 8 * 86400000);
  await signer.getByRole('button', { name: '模拟签署' }).click();
  await signer.getByRole('button', { name: '确认签署' }).click();
  await expect(signer.locator('main')).toContainText('签署链接已失效');
  await signer.close();
  await main.getByText('查询', { exact: true }).click();
  await expect(row).toContainText('签署已过期');
  await view();
  await expect(detail).toContainText('签署已过期');
  await expect(detail.getByRole('link', { name: '打开签署链接' })).toBeHidden();
});

test('退出原型后打开的签署链接失效，新登录的同编号合同仍为初始状态', async ({ consolePage: page }) => {
  const { detail, close } = await startSigning(page);
  const signer = await openLink(page, detail);
  await close();
  await page.getByText('退出', { exact: true }).click();
  await expect(page.getByRole('button', { name: '登录', exact: true })).toBeVisible();
  await login(page);
  await expect(page).toHaveURL(/\/platform\/contracts/);
  await expect(page.getByRole('tab', { name: '合同实例' })).toHaveAttribute('aria-selected', 'true');
  await signer.getByRole('button', { name: '模拟签署' }).click();
  await signer.getByRole('button', { name: '确认签署' }).click();
  await expect(signer.locator('main')).toContainText('签署链接已失效');
  await signer.close();
  await expect(page.locator('tr[data-row-key]').filter({ hasText: 'CT-6002' })).toContainText('已生成');
});
test('停用印章绑定后发起签署失败，补绑定后同一实例可以重试', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/contracts');
  const main = page.locator('main');
  const tab = (name: string) => main.getByRole('tab', { name }).click();
  await tab('签署身份');
  const seal = main.getByRole('row').filter({ hasText: 'de****03' }).filter({ hasText: '1301' });
  await seal.getByText('停用', { exact: true }).click();
  await page.getByText('确认停用', { exact: true }).click();
  await expect(seal).toContainText('DISABLED');
  await tab('合同实例');
  const row = main.locator('tr[data-row-key]').filter({ hasText: 'CT-6002' });
  const start = async () => {
    await row.getByText('发起签署', { exact: true }).click();
    await page.getByText('确认发起签署', { exact: true }).click();
  };
  await start();
  await expect(row).toContainText('签署失败（可重试）');
  await row.getByText('查看', { exact: true }).click();
  const detail = page.getByRole('dialog', { name: /合同 CT-6002/ });
  await expect(detail).toContainText('失败');
  await expect(detail.getByRole('link', { name: '打开签署链接' })).toHaveCount(0);
  await detail.getByRole('button', { name: '关闭' }).last().click();
  await tab('签署身份');
  await main.getByText('配置 eSign 绑定').click();
  const setup = page.getByRole('dialog', { name: '配置 eSign 绑定' });
  await setup.locator('#providerSealId').fill('demo-restore-7');
  await setup.getByText('确定', { exact: true }).click();
  await expect(main.getByRole('row').filter({ hasText: 'de****-7' }).filter({ hasText: '1301' })).toContainText('ACTIVE');
  await tab('合同实例');
  await start();
  await expect(row).toContainText('签署中');
  await row.getByText('查看', { exact: true }).click();
  const signer = await openLink(page, detail);
  await signer.close();
});
