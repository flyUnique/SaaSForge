import { expect, test, type Browser, type Page, type TestInfo } from '@playwright/test';

type LiveConfiguration = {
  sourceBaseUrl: string;
  targetBaseUrl: string;
  sourceAccount: string;
  sourcePassword: string;
  sourceTenantCode?: string;
  targetAccount: string;
  targetPassword: string;
  targetTenantCode?: string;
  targetReviewer?: { account: string; password: string };
  reportCode: string;
  primaryTargetCode: string;
  alternateTargetCode: string;
  bindingLogicalKey: string;
  stableVersionId: string;
  pilotTenantName: string;
};

const runLivePromotion = Object.keys(process.env).some((name) => name.startsWith('REPORT_PROMOTION_'));
const installationTimeout = 150_000;
test.skip(!runLivePromotion, 'Requires two configured local services. Run pnpm test:e2e:report-promotion.');

test('promotes a report between two local services, installs it, activates typed routing, explains the trusted context, and rolls back', async ({ page, browser }, testInfo) => {
  test.setTimeout(120_000 + 2 * installationTimeout);
  page.setDefaultTimeout(10_000);
  const config = liveConfiguration();
  await login(page, config.sourceBaseUrl, config.sourceAccount, config.sourcePassword, config.sourceTenantCode);
  await page.goto(url(config.sourceBaseUrl, '/platform/reports'));

  await page.getByPlaceholder('编码 / 名称').fill(config.reportCode);
  await page.getByRole('button', { name: /^查\s*询$/ }).click();
  const reportRow = page.getByRole('row').filter({ hasText: config.reportCode });
  await expect(reportRow).toHaveCount(1);
  await reportRow.getByRole('button', { name: '更多' }).click();
  await page.getByRole('button', { name: '跨环境发布' }).click();
  await expect(page.getByRole('combobox', { name: '已发布版本' })).toBeEnabled();
  await page.getByRole('button', { name: '生成发布包并检查依赖' }).click();
  for (const dependencyType of ['EXCHANGE_DATA_SOURCE', 'EXCHANGE_QUERY_VERSION', 'BI_DATASET_VERSION', 'BI_METRIC_VERSION', 'REPORT_VERSION']) {
    await expect(page.getByText(new RegExp(dependencyType)).first()).toBeVisible();
  }
  await chooseSelect(page, '已登记目标', config.primaryTargetCode);
  await assertNoSecretRendering(page, config);

  const pushPattern = '**/api/v1/metadata-releases/bundles/*/push';
  const retryKeys: string[] = [];
  let failFirstReply = true;
  await page.route(pushPattern, async (route) => {
    retryKeys.push(route.request().headers()['idempotency-key'] ?? '');
    if (failFirstReply) {
      failFirstReply = false;
      await route.fetch();
      await route.abort('failed');
      return;
    }
    await route.continue();
  });
  await page.getByRole('button', { name: '推送到目标' }).click();
  const failure = page.getByText(/发布包推送失败|Failed to fetch|网络/);
  await expect(failure).toBeVisible();
  await expect(failure).toBeInViewport({ ratio: 0.99 });

  // Browsing another resource must not replace the committed source or the pending push.
  const resource = page.getByRole('combobox', { name: '资源', exact: true });
  await resource.fill('unmatched-' + config.reportCode);
  await expect(resource).toHaveAttribute('aria-expanded', 'true');
  await expect(page.getByRole('button', { name: '推送到目标' })).toBeEnabled();
  await resource.press('Escape');
  await expect(resource).toHaveAttribute('aria-expanded', 'false');
  await expect(resource).toHaveValue('');
  await expect(failure).toBeVisible();
  await page.getByRole('button', { name: '推送到目标' }).click();
  const receipt = page.getByText(/目标已接收，安装 ID：/);
  await expect(receipt).toBeVisible();
  const receiptStatus = page.getByRole('status', { name: /目标已接收/ });
  await expect(receiptStatus).toBeInViewport({ ratio: 0.99 });
  const viewport = page.viewportSize();
  if (viewport && viewport.width > 320) {
    await page.setViewportSize({ width: 320, height: 568 });
    await expect(receiptStatus).toBeInViewport({ ratio: 0.99 });
    await page.setViewportSize(viewport);
    await expect(receiptStatus).toBeInViewport({ ratio: 0.99 });
  }
  const installationId = requiredMatch(await receipt.textContent(), /安装 ID：(\d+)/, 'installation ID');
  expect(retryKeys).toHaveLength(2);
  expect(retryKeys[0]).toBeTruthy();
  expect(retryKeys[0]).toBe(retryKeys[1]);
  await page.unroute(pushPattern);
  await screenshot(page, testInfo, 'source-promotion.png');

  let releaseLateResponse!: () => void;
  const lateResponseGate = new Promise<void>((resolve) => { releaseLateResponse = resolve; });
  let lateRequestReachedServer!: () => void;
  const lateRequestSent = new Promise<void>((resolve) => { lateRequestReachedServer = resolve; });
  await page.route(pushPattern, async (route) => {
    const response = await route.fetch();
    lateRequestReachedServer();
    await lateResponseGate;
    await route.fulfill({ response });
  });
  await chooseSelect(page, '已登记目标', config.alternateTargetCode);
  await page.getByRole('button', { name: '推送到目标' }).click();
  await lateRequestSent;
  await chooseSelect(page, '已登记目标', config.primaryTargetCode);
  const lateResponse = page.waitForResponse(response => response.url().endsWith('/push') && response.request().method() === 'POST');
  releaseLateResponse();
  const delivered = await lateResponse;
  expect(delivered.ok()).toBe(true);
  await delivered.finished();
  await expect(receipt).toHaveCount(0);
  await page.unroute(pushPattern);

  await login(page, config.targetBaseUrl, config.targetAccount, config.targetPassword, config.targetTenantCode);
  await page.goto(url(config.targetBaseUrl, `/platform/metadata-releases/installations/${installationId}`));
  await expect(page.getByText(config.bindingLogicalKey, { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: '保存并检查' })).toBeEnabled();
  await expect(page.getByLabel('逻辑依赖键')).toHaveCount(0);
  await page.getByRole('button', { name: '保存并检查' }).click();
  await expect(page.getByText('可安装').first()).toBeVisible();
  await installAndWait(page, installationId, '开始安装');
  const routeTab = page.getByRole('tab', { name: '验证与放量' });
  const review = page.getByText('数据交换候选审核', { exact: true });
  await expect(routeTab.or(review)).toBeVisible();
  if (await review.isVisible()) {
    await reviewExchangeCandidates(page, browser, config, installationId);
  }
  await expect(routeTab).toBeVisible();
  await screenshot(page, testInfo, 'target-installation-ready.png');

  await routeTab.click();
  await expect(page.getByText('Report · 发布规则')).toBeVisible();
  await page.getByText('配置灰度规则', { exact: true }).click();
  await page.getByLabel('稳定版本', { exact: true }).fill(config.stableVersionId);
  const pilot = page.locator('.ant-card').filter({ has: page.getByText('规则 1', { exact: true }) });
  await pilot.getByRole('button', { name: '添加条件', exact: true }).click();
  await page.getByRole('combobox', { name: '匹配租户' }).click();
  await page.getByRole('combobox', { name: '匹配租户' }).fill(config.pilotTenantName);
  await page.getByText(new RegExp(`^${escapeRegExp(config.pilotTenantName)} ·`)).last().click();
  await page.getByLabel('变更说明').fill('本地双环境浏览器验证精确准备候选');
  const save = page.waitForResponse(response => response.request().method() === 'PUT'
    && response.url().includes('/api/v1/metadata-version-routes/REPORT_VERSION/'));
  await page.getByRole('button', { name: '保存草稿', exact: true }).click();
  const saved = await save;
  expect(saved.ok()).toBe(true);
  const savedPolicy = saved.request().postDataJSON() as { expectedVersion: string; policy: { rules: Array<{ candidates: Array<{ reference: { origin: string; preparation: unknown } }> }> } };
  expect(savedPolicy.expectedVersion).toMatch(/^(0|[1-9]\d*)$/);
  expect(savedPolicy.policy.rules[0].candidates[0].reference.origin).toBe('PREPARED');
  expect(savedPolicy.policy.rules[0].candidates[0].reference.preparation).not.toBeNull();
  const activeRevision = page.getByText(/已激活 · 修订 \d+/);
  const pendingRevision = page.getByText('有待启用修订', { exact: true });
  const activateButton = page.getByRole('button', { name: '激活已保存规则', exact: true });
  const activateConfirm = confirmation(page, '激活已保存规则，影响后续新请求？');
  await activateButton.click();
  await activateConfirm.click();
  await expect(activeRevision).toBeVisible();
  await expect(page.getByText('路由已生效', { exact: true })).toBeVisible();
  await expect(pendingRevision).toBeHidden();
  const pilotRevision = requiredMatch(await activeRevision.textContent(), /修订 (\d+)/, 'pilot route revision');
  await page.getByRole('button', { name: '解释当前上下文', exact: true }).click();
  await expect(page.getByText('实际命中版本', { exact: true })).toBeVisible();
  await expect(page.getByLabel('命中解释租户 ID')).toHaveCount(0);
  await assertNoSecretRendering(page, config);
  await screenshot(page, testInfo, 'target-route-active.png');

  await page.getByLabel('变更说明').fill('冻结当前 App 全量受众，新增租户仍需另行保存');
  const full = page.waitForResponse(response => response.request().method() === 'POST'
    && new URL(response.url()).pathname.endsWith('/full-audience'));
  const fullReadback = page.waitForResponse(response => response.request().method() === 'GET'
    && response.url() === saved.url());
  await page.getByRole('button', { name: '保存当前全量受众草稿', exact: true }).click();
  const fullQuestion = '服务器将当前完整受众冻结为新草稿，未来新增主体不会自动纳入。';
  await confirmation(page, fullQuestion).click();
  const fullAudience = await full;
  expect(fullAudience.ok()).toBe(true);
  const fullCommand = fullAudience.request().postDataJSON() as Record<string, unknown>;
  expect(fullCommand).not.toHaveProperty('tenantIds');
  expect(fullCommand).not.toHaveProperty('includeFutureTenants');
  expect(fullCommand).not.toHaveProperty('actorId');
  // The write returns before the editor reads its new revision and closes the confirmation.
  const readback = await fullReadback;
  expect(readback.ok()).toBe(true);
  const { data: { policy } } = await readback.json() as {
    data: { policy: { currentRevision: string; activeRevision: string; versionNo: string } };
  };
  expect(policy.activeRevision).toBe(pilotRevision);
  expect(BigInt(policy.currentRevision)).toBeGreaterThan(BigInt(pilotRevision));
  await expect(page.getByText(`已保存修订 ${policy.currentRevision}`, { exact: true })).toBeVisible();
  await expect(pendingRevision).toBeVisible();
  await expect(confirmationPopup(page, fullQuestion)).toBeHidden();
  await page.getByLabel('变更说明').fill('激活已保存的当前全量受众规则');
  await expect(activateButton).toBeEnabled();
  await activateButton.click();
  await expect(activateConfirm).toBeVisible();
  const activation = page.waitForResponse(response => response.request().method() === 'POST'
    && new URL(response.url()).pathname.endsWith('/activate'));
  await activateConfirm.click();
  const activated = await activation;
  expect(activated.ok()).toBe(true);
  expect(activated.request().postDataJSON()).toMatchObject({ expectedVersion: policy.versionNo });
  await expect(activeRevision).not.toHaveText(`已激活 · 修订 ${pilotRevision}`);
  await expect(pendingRevision).toBeHidden();
  const fullRevision = requiredMatch(await activeRevision.textContent(), /修订 (\d+)/, 'full route revision');
  await page.getByRole('button', { name: '策略修订', exact: true }).click();
  const revisionRow = page.getByRole('row').filter({ has: page.getByRole('cell', { name: pilotRevision, exact: true }) });
  await revisionRow.getByRole('button', { name: '回滚至此规则', exact: true }).click();
  await confirmation(page, `用修订 ${pilotRevision} 创建并激活新的策略？`).click();
  await expect(activeRevision).not.toHaveText(`已激活 · 修订 ${fullRevision}`);
  const rolledBackRevision = requiredMatch(await activeRevision.textContent(), /修订 (\d+)/, 'rolled back route revision');
  expect(BigInt(rolledBackRevision)).toBeGreaterThan(BigInt(fullRevision));
  await screenshot(page, testInfo, 'target-route-rolled-back.png');
});

function confirmationPopup(page: Page, question: string) {
  return page.locator('.ant-popconfirm').filter({ has: page.getByText(question, { exact: true }) });
}

function confirmation(page: Page, question: string) {
  return confirmationPopup(page, question).getByRole('button', { name: /^确\s*定$/ });
}

async function reviewExchangeCandidates(page: Page, browser: Browser, config: LiveConfiguration, installationId: string) {
  if (!config.targetReviewer) {
    throw new Error('REPORT_PROMOTION_E2E_CONFIGURATION_REQUIRED: set REPORT_PROMOTION_TARGET_REVIEWER_ACCOUNT and REPORT_PROMOTION_TARGET_REVIEWER_PASSWORD for independent candidate approval');
  }
  const candidates = page.getByRole('button', { name: '查看并审核', exact: true });
  await expect(candidates.first()).toBeVisible();
  const count = await candidates.count();
  const submitDrawer = page.getByRole('dialog');
  for (let index = 0; index < count; index++) {
    await candidates.nth(index).click();
    await submitDrawer.getByRole('button', { name: '提交独立审核' }).click();
    await expect(submitDrawer.getByText('待审核', { exact: true })).toBeVisible();
    await submitDrawer.getByLabel('关闭', { exact: true }).click();
  }

  const reviewer = await browser.newPage();
  try {
    await login(reviewer, config.targetBaseUrl, config.targetReviewer.account, config.targetReviewer.password, config.targetTenantCode);
    await reviewer.goto(url(config.targetBaseUrl, `/platform/metadata-releases/installations/${installationId}`));
    const pending = reviewer.getByRole('button', { name: '查看并审核', exact: true });
    await expect(pending).toHaveCount(count);
    const reviewDrawer = reviewer.getByRole('dialog');
    for (let index = 0; index < count; index++) {
      await pending.nth(index).click();
      await reviewDrawer.getByLabel('审核意见').fill('独立核对目标候选内容、目标绑定和校验状态');
      await reviewDrawer.getByRole('button', { name: '审核通过', exact: true }).click();
      await expect(reviewDrawer.getByText(/· 独立审核$/)).toBeVisible();
      await reviewDrawer.getByLabel('关闭', { exact: true }).click();
    }
  } finally {
    await reviewer.close();
  }
  await page.getByRole('button', { name: '刷新候选' }).click();
  await expect(page.getByText('审核通过', { exact: true })).toHaveCount(count);
  await installAndWait(page, installationId, '重新校验并继续安装');
}

async function installAndWait(page: Page, installationId: string, action: '开始安装' | '重新校验并继续安装') {
  const path = `/api/v1/metadata-releases/installations/${installationId}`;
  const submitted = page.waitForResponse(response => response.request().method() === 'POST'
    && new URL(response.url()).pathname === path + '/install');
  await page.getByRole('button', { name: action, exact: true }).click();
  const accepted = await submitted;
  expect(accepted.ok()).toBe(true);
  const { data: job } = await accepted.json() as { data: { jobId: string; installationId: string } };
  expect(job.installationId).toBe(installationId);
  expect(job.jobId).toMatch(/^[1-9]\d*$/);

  // Observe the page's own polling. A yielded job can return to PENDING many times.
  const next = action === '开始安装' ? ['READY', 'APPROVAL_REQUIRED', 'CHECK_REQUIRED', 'PREVIEW_REQUIRED'] : ['READY'];
  const result = await page.waitForResponse(async response => {
    if (response.request().method() !== 'GET') return false;
    const pathname = new URL(response.url()).pathname;
    if (pathname === `/api/v1/async-jobs/${job.jobId}` && response.ok()) {
      const { data } = await response.json() as { data: { status: string } };
      return ['FAILED', 'TIMEOUT', 'CANCELLED'].includes(data.status);
    }
    if (pathname !== path) return false;
    if (!response.ok()) return true;
    const { data } = await response.json() as { data: { state: string } };
    return next.includes(data.state) || ['BLOCKED', 'FAILED', 'BINDING_REQUIRED'].includes(data.state);
  }, { timeout: installationTimeout });
  expect(result.ok()).toBe(true);
  const { data } = await result.json() as { data: { state?: string; status?: string } };
  expect(next, `${action} · 任务 ${job.jobId}`).toContain(data.state ?? data.status);
}

async function login(page: Page, baseUrl: string, account: string, password: string, tenantCode?: string) {
  await page.goto(url(baseUrl, '/login'));
  await page.getByLabel('账号').fill(account);
  await page.getByLabel('密码').fill(password);
  const submitted = page.waitForResponse(response => new URL(response.url()).pathname === '/api/v1/auth/login'
    && response.request().method() === 'POST');
  await page.getByRole('button', { name: '登录' }).click();
  const response = await submitted;
  expect(response.ok()).toBe(true);
  const loginResult = await response.json() as { data?: { status: string } };
  if (loginResult.data?.status === 'TENANT_SELECTION_REQUIRED') {
    if (!tenantCode) throw new Error('REPORT_PROMOTION_E2E_CONFIGURATION_REQUIRED: tenant code is required for a multi-tenant account');
    const tenantSelector = page.getByRole('combobox', { name: '选择租户' });
    await tenantSelector.fill(tenantCode);
    await page.getByText(tenantCode, { exact: true }).click();
    await page.getByRole('button', { name: /进入租户/ }).click();
  }
  await expect(page).not.toHaveURL(/\/login(?:\?|$)/);
}

async function chooseSelect(page: Page, label: string, optionText: string) {
  const select = page.getByRole('combobox', { name: label });
  await select.press('ArrowDown');
  await expect(select).toHaveAttribute('aria-expanded', 'true');
  await page.getByText(new RegExp(`^${escapeRegExp(optionText)} ·`)).last().click();
}

async function assertNoSecretRendering(page: Page, config: LiveConfiguration) {
  await expect(page.locator('input[type="password"]')).toHaveCount(0);
  const text = await page.locator('body').innerText();
  expect(text).not.toContain(config.sourcePassword);
  expect(text).not.toContain(config.targetPassword);
  if (config.targetReviewer) expect(text).not.toContain(config.targetReviewer.password);
}

async function screenshot(page: Page, testInfo: TestInfo, name: string) {
  await page.screenshot({ path: testInfo.outputPath(name), fullPage: true });
}

function liveConfiguration(): LiveConfiguration {
  const required = [
    'REPORT_PROMOTION_SOURCE_BASE_URL', 'REPORT_PROMOTION_TARGET_BASE_URL',
    'REPORT_PROMOTION_SOURCE_ACCOUNT', 'REPORT_PROMOTION_SOURCE_PASSWORD',
    'REPORT_PROMOTION_TARGET_ACCOUNT', 'REPORT_PROMOTION_TARGET_PASSWORD',
    'REPORT_PROMOTION_REPORT_CODE', 'REPORT_PROMOTION_PRIMARY_TARGET_CODE',
    'REPORT_PROMOTION_ALTERNATE_TARGET_CODE', 'REPORT_PROMOTION_BINDING_LOGICAL_KEY',
    'REPORT_PROMOTION_STABLE_VERSION_ID', 'REPORT_PROMOTION_PILOT_TENANT_NAME'
  ] as const;
  const missing = required.filter((name) => !process.env[name]?.trim());
  if (missing.length) {
    throw new Error(`REPORT_PROMOTION_E2E_CONFIGURATION_REQUIRED: missing ${missing.join(', ')}`);
  }
  const sourceBaseUrl = localBaseUrl(process.env.REPORT_PROMOTION_SOURCE_BASE_URL!, 'source');
  const targetBaseUrl = localBaseUrl(process.env.REPORT_PROMOTION_TARGET_BASE_URL!, 'target');
  if (sourceBaseUrl === targetBaseUrl) {
    throw new Error('REPORT_PROMOTION_E2E_CONFIGURATION_REQUIRED: source and target base URLs must be different local services');
  }
  const id = (name: typeof required[number]) => {
    const value = process.env[name]!;
    if (!/^[1-9]\d*$/.test(value)) throw new Error(`REPORT_PROMOTION_E2E_CONFIGURATION_REQUIRED: ${name} must be a positive string ID`);
    return value;
  };
  const reviewerAccount = process.env.REPORT_PROMOTION_TARGET_REVIEWER_ACCOUNT;
  const reviewerPassword = process.env.REPORT_PROMOTION_TARGET_REVIEWER_PASSWORD;
  return {
    sourceBaseUrl, targetBaseUrl,
    sourceAccount: process.env.REPORT_PROMOTION_SOURCE_ACCOUNT!, sourcePassword: process.env.REPORT_PROMOTION_SOURCE_PASSWORD!,
    sourceTenantCode: process.env.REPORT_PROMOTION_SOURCE_TENANT_CODE,
    targetAccount: process.env.REPORT_PROMOTION_TARGET_ACCOUNT!, targetPassword: process.env.REPORT_PROMOTION_TARGET_PASSWORD!,
    targetTenantCode: process.env.REPORT_PROMOTION_TARGET_TENANT_CODE,
    targetReviewer: reviewerAccount && reviewerPassword ? { account: reviewerAccount, password: reviewerPassword } : undefined,
    reportCode: process.env.REPORT_PROMOTION_REPORT_CODE!,
    primaryTargetCode: process.env.REPORT_PROMOTION_PRIMARY_TARGET_CODE!,
    alternateTargetCode: process.env.REPORT_PROMOTION_ALTERNATE_TARGET_CODE!,
    bindingLogicalKey: process.env.REPORT_PROMOTION_BINDING_LOGICAL_KEY!,
    stableVersionId: id('REPORT_PROMOTION_STABLE_VERSION_ID'),
    pilotTenantName: process.env.REPORT_PROMOTION_PILOT_TENANT_NAME!
  };
}

function localBaseUrl(value: string, label: string) {
  const parsed = new URL(value);
  if (parsed.protocol !== 'http:' || !['127.0.0.1', 'localhost', '[::1]'].includes(parsed.hostname)) {
    throw new Error(`REPORT_PROMOTION_E2E_CONFIGURATION_REQUIRED: ${label} base URL must use HTTP on localhost`);
  }
  parsed.pathname = parsed.pathname.replace(/\/$/, '');
  parsed.search = '';
  parsed.hash = '';
  return parsed.toString().replace(/\/$/, '');
}

function url(baseUrl: string, path: string) {
  return `${baseUrl}${path}`;
}

function requiredMatch(value: string | null, pattern: RegExp, label: string) {
  const match = value?.match(pattern)?.[1];
  if (!match) throw new Error(`Could not read ${label} from rendered page`);
  return match;
}

function escapeRegExp(value: string) {
  return value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}
