import { expect, type Locator, type Page } from '@playwright/test';
import { openMenu, test } from './console';
import { interrupt } from './mockTransport';

const manual = /\/workflows\/runs\/manual$/;
const receipt = /\/workflows\/runs\/manual\/receipts\/[^/]+$/;

async function launch(page: Page) {
  await openMenu(page, '/platform/workflow-runs');
  const main = page.locator('main');
  await expect(main.getByRole('heading', { name: '运行记录', exact: true })).toBeVisible();
  const open = main.getByRole('button', { name: '启动工作流', exact: true });
  const dialog = page.getByRole('dialog', { name: '启动工作流', exact: true });
  await open.click();
  const action = (name: string) => dialog.getByRole('button', { name, exact: true });
  const code = dialog.getByRole('textbox', { name: /流程编码/ });
  const version = dialog.getByRole('textbox', { name: /指定版本/ });
  const title = dialog.getByLabel('title');
  const check = action('检查版本');
  const confirm = page.getByRole('dialog', { name: '确认启动工作流？' });
  async function submit(button: Locator = action('确认启动')) {
    await button.click();
    await confirm.getByRole('button', { name: '确定启动' }).click();
  }
  return { main, dialog, open, code, version, check, action, title, submit };
}

test('手动启动先定位流程编码和指定版本，草稿不可启动，修正后回车查看有效版本', async ({ consolePage: page }) => {
  const { dialog, open, code, version, check, action } = await launch(page);
  await check.click();
  await expect(code).toBeFocused();
  await expect(dialog).toContainText('请输入流程编码');
  await code.fill('quick-check');
  await version.fill('01');
  await check.click();
  await expect(version).toBeFocused();
  await expect(dialog).toContainText('整数版本号');
  await version.fill('1');
  await version.press('Enter');
  await expect(dialog).toContainText('当前租户没有此流程的有效发布版本');
  await expect(code).toBeFocused();
  await expect(version).toHaveValue('1');
  await code.fill(' request-review ');
  await version.fill('2');
  await code.press('Enter');
  await expect(dialog).toContainText('当前有效版本为 v1');
  await expect(version).toBeFocused();
  await version.fill('');
  await version.press('Enter');
  await expect(dialog).toContainText('申请审批（request-review）');
  await expect(dialog).toContainText('应用共享版本');
  await action('修改流程或版本').click();
  await version.fill('1');
  await check.click();
  await expect(action('确认启动')).toBeVisible();
  await action('关闭').last().click();
  await expect(dialog).toBeHidden();
  await expect(open).toBeFocused();
});

test('手动启动提交未发出时区分核对失败和无回执，保留原请求，重试只创建一条运行', async ({ consolePage: page }) => {
  const { dialog, code, title, check, action, submit } = await launch(page);
  await code.fill('request-review');
  await check.click();
  await title.fill('手动启动回执验收');
  await interrupt(page, manual, 'send');
  await submit();
  await expect(dialog).toContainText('启动结果待核对');
  const verify = action('核对结果');
  const retry = action('重试原请求');
  await interrupt(page, receipt, 'send', 'GET');
  await verify.click();
  await expect(dialog).toContainText('未能核对结果');
  await expect(retry).toHaveCount(0);
  await verify.click();
  await expect(dialog).toContainText('暂未查到回执');
  await action('结束核对').click();
  await page.getByRole('button', { name: '继续核对' }).click();
  await expect(retry).toBeEnabled();
  await submit(retry);
  await expect(dialog).toContainText('工作流已启动');
  await expect(dialog).toContainText('运行 ID 27');
  await dialog.getByText('查看运行详情', { exact: true }).click();
  await expect(page).toHaveURL(/workflow-runs\/27\/runtime/);
  await expect(page.locator('main')).toContainText('等待填写表单');
});

test('手动启动已受理后丢失回执，关闭再开只核对原请求并回到运行列表', async ({ consolePage: page }) => {
  const { main, dialog, open, code, title, check, action, submit } = await launch(page);
  await code.fill('request-review');
  await check.click();
  await title.fill('启动后核对');
  await interrupt(page, manual, 'response');
  await submit();
  await expect(dialog).toContainText('启动结果待核对');
  const request = await dialog.getByText(/请求编号 /).innerText();
  await action('关闭').last().click();
  await page.getByRole('button', { name: '继续填写' }).click();
  await expect(dialog).toContainText(request);
  await action('关闭').last().click();
  await page.getByRole('button', { name: '放弃填写' }).click();
  await expect(dialog).toBeHidden();
  await expect(open).toBeFocused();
  await open.click();
  await expect(dialog).toContainText(request);
  await expect(action('确认启动')).toHaveCount(0);
  await action('核对结果').click();
  await expect(dialog).toContainText('运行 ID 27');
  await action('关闭').last().click();
  await expect(main.getByRole('button', { name: '更多操作：运行 27', exact: true })).toBeVisible();
  await expect(main.getByRole('button', { name: '更多操作：运行 28', exact: true })).toHaveCount(0);
  await open.click();
  await expect(code).toHaveValue('');
  await expect(action('核对结果')).toHaveCount(0);
});

test('同编码模板优先使用当前租户发布版，应用版入口说明不可用，租户版仍可启动', async ({ consolePage: page }) => {
  await openMenu(page, '/platform/workflow-templates');
  const main = page.locator('main');
  const create = page.getByRole('dialog', { name: '新增工作流模板' });
  await main.getByText('新增模板', { exact: true }).click();
  await create.getByLabel('模板编码', { exact: true }).fill('team-request');
  await create.getByLabel('模板名称', { exact: true }).fill('同编码应用申请');
  await create.getByText('创建草稿', { exact: true }).click();
  await expect(page).toHaveURL(/team-request\/versions\/1\/designer\?metadataScope=APP/);
  await main.getByRole('button', { name: '返回', exact: true }).click();
  const shared = main.locator('tr[data-row-key]').filter({ hasText: '同编码应用申请' });
  await shared.getByRole('button', { name: '更多操作：同编码应用申请' }).click();
  await page.getByRole('menuitem', { name: /发布/ }).click();
  await page.getByRole('button', { name: '确定发布' }).click();
  await expect(shared).toContainText('已发布 v1');
  await shared.getByRole('button', { name: '启动工作流' }).click();
  const start = page.getByRole('dialog', { name: '启动工作流' });
  await start.getByRole('button', { name: '检查版本' }).click();
  await expect(start).toContainText('所选范围的版本未生效');
  await expect(start.getByRole('button', { name: '确认启动' })).toHaveCount(0);
  await start.getByRole('button', { name: '关闭' }).last().click();
  const { code, version, dialog, title, check, submit } = await launch(page);
  await code.fill('team-request');
  await version.fill('1');
  await check.click();
  await expect(dialog).toContainText('团队申请（team-request）');
  await expect(dialog).toContainText('租户版本');
  await title.fill('租户范围回查');
  await submit();
  await expect(dialog).toContainText('运行 ID 27');
});
