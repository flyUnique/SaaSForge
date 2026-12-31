import { expect } from '@playwright/test';
import { openMenu, platform, test } from './console';
import { holdRequest } from './mockTransport';

const drafts = [
  ['/platform/reports', '新建报表', '名称'],
  ['/platform/scheduled-tasks', '新增计划', '计划编码'],
  ['/platform/workflow-templates', '新增模板', '模板编码'],
  ['/platform/workflow-templates', '导入模板', '模板 JSON'],
  ['/platform/contracts', '新增模板', '模板编码'],
  ['/platform/data-retention', '创建法律保留', '保留原因'],
  ['/platform/document-templates', '新增模板', '模板编码'],
  ['/platform/file-parsing/delivery-subscriptions', '新增订阅', '订阅编码'],
  ['/platform/metadata-releases', '登记目标环境', '目标代码'],
  ['/platform/agents', '创建 Agent', '编码'],
  ['/platform/ai/use-cases', '新建用例', '用例编码'],
  ['/platform/http-endpoint-profiles', '新增端点', 'Profile 编码'],
  ['/account/security', '新建 API Key', 'Key 名称'],
  ['/platform/account/security', '新建 API Key', 'Key 名称'],
  ['/rbac', '新建员工', '账号'],
  ['/platform/rbac', '新建员工', '账号']
] as const;

for (const [path, action, label] of drafts) {
  test('浏览器后退时可以继续编辑，明确离开才丢弃输入 · ' + action + ' ' + path, async ({ homePage: page }) => {
    if (path.startsWith('/platform/')) await platform(page);
    if (path.endsWith('/account/security')) {
      await page.locator('button[title="常飞"]').click();
      await page.getByRole('menuitem', { name: '账号安全' }).click();
    } else if (path !== '/platform/scheduled-tasks') {
      await openMenu(page, path);
    }
    const main = page.getByRole('main');
    const scope = path === '/platform/data-retention'
      ? main.getByRole('region', { name: '保留目标' }).locator('tr[data-row-key]').first()
      : main;
    const open = scope.getByRole('button', { name: action, exact: true });
    await open.click();
    const field = page.getByRole('dialog').getByLabel(label, { exact: true });
    await field.fill('review_draft');
    const current = page.url();
    const prompt = page.getByRole('dialog', { name: '离开当前页面？' });
    await page.goBack();
    await expect(prompt).toBeVisible();
    await prompt.getByRole('button', { name: '继续编辑' }).click();
    await expect(prompt).toBeHidden();
    await expect(page).toHaveURL(current);
    await expect(field).toHaveValue('review_draft');
    await page.goBack();
    await prompt.getByRole('button', { name: '离开', exact: true }).click();
    await expect(field).toBeHidden();
    await expect(page).not.toHaveURL(current);
    await page.goForward();
    await expect(page).toHaveURL(current);
    await open.click();
    await expect(field).toBeVisible();
    await expect(field).not.toHaveValue('review_draft');
  });
}

test('计划内管理 HTTP 端点只在有输入时询问，继续编辑后仍可再次跳转', async ({ consolePage: page }) => {
  const create = page.getByRole('main').getByRole('button', { name: '新增计划' });
  const plan = page.getByRole('dialog', { name: '新增运行计划' });
  const code = plan.getByLabel('计划编码', { exact: true });
  const link = plan.getByRole('link', { name: '管理 HTTP 端点' });
  const prompt = page.getByRole('dialog', { name: '离开当前页面？' });
  const endpoint = page.getByRole('main').getByRole('button', { name: '新增端点' });
  await create.click();
  await link.click();
  await expect(endpoint).toBeVisible();
  await page.goBack();
  await create.click();
  await code.fill('qa_schedule');
  await page.setViewportSize({ width: 390, height: 844 });
  await link.click();
  await prompt.getByRole('button', { name: '继续编辑' }).click();
  await expect(code).toHaveValue('qa_schedule');
  await expect(page).toHaveURL(/#\/platform\/scheduled-tasks/);
  await link.click();
  await prompt.getByRole('button', { name: '离开', exact: true }).click();
  await expect(endpoint).toBeVisible();
  await expect(plan).toBeHidden();
});

test('计划保存期间阻止后退，写入完成后恢复导航', async ({ consolePage: page }) => {
  const main = page.getByRole('main');
  const plan = page.getByRole('dialog', { name: '新增运行计划' });
  await main.getByRole('button', { name: '新增计划' }).click();
  const code = plan.getByLabel('计划编码', { exact: true });
  await code.fill('pending_schedule');
  await plan.getByLabel('计划名称', { exact: true }).fill('待保存计划');
  const release = await holdRequest(page, /\/scheduled-tasks\/schedules$/, 'POST');
  try {
    await plan.getByRole('button', { name: '保存计划' }).click();
    await expect(code).toBeDisabled();
    await page.goBack();
    await expect(page).toHaveURL(/#\/platform\/scheduled-tasks/);
    await expect(code).toHaveValue('pending_schedule');
    await expect(page.getByRole('dialog', { name: '离开当前页面？' })).toBeHidden();
  } finally {
    await release();
  }
  await expect(plan).toBeHidden();
  await main.getByLabel('计划编码 / 名称').fill('pending_schedule');
  await main.getByText('查询', { exact: true }).click();
  await expect(main.getByRole('row').filter({ hasText: '待保存计划' })).toHaveCount(1);
  await page.goBack();
  await expect(page.getByRole('heading', { name: '销售经营分析' })).toBeVisible();
});
