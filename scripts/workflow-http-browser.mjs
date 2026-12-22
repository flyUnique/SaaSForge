import assert from 'node:assert/strict';
import { readFileSync, statSync } from 'node:fs';
import { createRequire } from 'node:module';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const require = createRequire(new URL('../admin-web/package.json', import.meta.url));
const { chromium, expect } = require('@playwright/test');
const { build, preview } = require('vite');
const [action, directory] = process.argv.slice(2);
const origin = 'http://127.0.0.1:18963'; // Allowed only by WorkflowHttpApplicationPostgresTest.
const root = fileURLToPath(new URL('../admin-web/', import.meta.url));
const ui = { root, envDir: directory, build: { outDir: join(directory, 'web') }, logLevel: 'warn' };
const launch = () => chromium.launch({ executablePath: process.env.PW_CHROMIUM_EXECUTABLE_PATH });
const button = (scope, name) => scope.getByRole('button', { name: new RegExp(`${name}$`) });
const manual = '/api/v1/workflows/runs/manual';

async function responseTo(page, method, path, trigger) {
  const [response] = await Promise.all([
    page.waitForResponse(r => r.request().method() === method && new URL(r.url()).pathname === path),
    trigger()
  ]);
  assert(response.ok());
  return (await response.json()).data;
}

async function checkRun(page, fixture) {
  await page.goto(`${origin}/platform/workflow-runs`);
  await button(page, '启动工作流').click();
  const form = page.getByRole('dialog', { name: '启动工作流', exact: true });
  await form.getByLabel('流程编码', { exact: true }).fill(fixture.flowCode);
  await button(form, '检查版本').click();
  await expect(form.getByText('此版本无启动参数。', { exact: true })).toBeVisible();
  await button(form, '确认启动').click();
  const run = await responseTo(page, 'POST', manual, () => button(page, '确定启动').click());
  assert.equal(run.flowCode, fixture.flowCode);
  assert.equal(run.version, fixture.version);
  assert.match(run.runId, /^[1-9]\d*$/);
  await expect(form.getByText('工作流已启动', { exact: true })).toBeVisible();

  const path = `/api/v1/workflows/runs/${run.runId}/runtime/summary`;
  const details = form.getByRole('link', { name: '查看运行详情' });
  let summary = await responseTo(page, 'GET', path, () => details.click());
  if (summary.run.status !== 'COMPLETED') {
    await expect.poll(async () => {
      summary = await responseTo(page, 'GET', path, () => page.reload());
      return summary.run.status;
    }, { timeout: 45_000, intervals: [500, 1000, 2000] }).toBe('COMPLETED');
  }
  const node = summary.nodeRuns.find(item => item.nodeKey === 'request');
  assert.equal(node.status, 'SUCCEEDED');
  assert.equal(node.outputRefs.outcome, 'SUCCEEDED');
  assert.equal(node.outputRefs.statusCode, 202);
}

async function checkRole(browser, fixture, reviewer) {
  const context = await browser.newContext({
    viewport: { width: 1536, height: 998 }, locale: 'zh-CN', reducedMotion: 'reduce', serviceWorkers: 'block'
  });
  const version = `${encodeURIComponent(fixture.flowCode)}/versions/${fixture.version}`;
  const publish = `/api/v1/workflow/templates/${version}/publish`;
  const profiles = '/api/v1/http-endpoint-profiles';
  const requests = [];
  let pageErrors = 0;
  try {
    await context.route('**/*', route => {
      const url = new URL(route.request().url());
      if (url.origin !== origin && url.protocol !== 'data:') return route.abort();
      if (url.pathname.startsWith('/api/')) requests.push(`${route.request().method()} ${url.pathname}`);
      return route.continue();
    });
    const page = await context.newPage();
    page.on('pageerror', () => pageErrors++);
    await page.goto(`${origin}/platform/workflow-templates/${version}/designer?metadataScope=TENANT`);
    await page.getByLabel('账号', { exact: true }).fill(reviewer ? 'native_review_fixture' : 'admin');
    await page.getByLabel('密码', { exact: true }).fill(fixture.password);
    await button(page, '登录').click();
    const frame = page.frameLocator('iframe[title="Coze Studio 工作流画布"]');
    await frame.locator('[data-saasforge-node="request"]').click();
    const selector = frame.getByRole('combobox', { name: 'HTTP Profile' });
    const input = frame.getByLabel('相对路径', { exact: true });
    if (reviewer) {
      await expect(selector).toBeDisabled();
      await expect(input).toBeDisabled();
      await expect(frame.getByRole('status').filter({ hasText: '全部端点的数据范围' })).toBeVisible();
      await expect(button(page, '保存草稿')).toBeEnabled();
      assert(!requests.some(item => item.includes(profiles)));
    } else {
      await expect(selector).toBeEnabled();
      await expect(input).toBeEnabled();
      await expect(input).toHaveValue('/invoke');
      await selector.click();
      // Multiple endpoint profiles can share a display name when the full class runs.
      const [search] = await Promise.all([
        page.waitForResponse(response => {
          const url = new URL(response.url());
          return url.pathname === profiles && url.searchParams.get('keyword') === fixture.profileCode;
        }),
        selector.fill(fixture.profileCode)
      ]);
      assert(search.ok());
      const option = frame.getByRole('option').filter({ hasText: fixture.profileCode });
      await expect(option).toHaveCount(1);
      const selected = await responseTo(page, 'GET', `${profiles}/${fixture.profileId}`, () => option.click());
      assert.equal(selected.profileCode, fixture.profileCode);
      assert.equal(selected.id, fixture.profileId);
      await button(page, '发布版本').click();
      await expect(page.getByRole('dialog', { name: '确认发布版本' })).toBeVisible();
      await button(page, '确定发布').click();
      await expect(button(page, '创建新版本')).toBeVisible({ timeout: 20_000 });
      await checkRun(page, fixture);
      assert(requests.includes(`GET ${profiles}/${fixture.profileId}`));
      for (const path of [publish, manual]) assert.equal(requests.filter(item => item === `POST ${path}`).length, 1);
    }
    assert.equal(pageErrors, 0);
  } finally {
    await context.close();
  }
}

async function verify() {
  const file = join(directory, 'fixture');
  assert.equal(statSync(file).mode & 0o077, 0);
  const fixture = JSON.parse(readFileSync(file, 'utf8'));
  assert(Number.isInteger(fixture.port) && fixture.port > 0 && fixture.port < 65536);
  const server = await preview({
    ...ui, configFile: false,
    preview: {
      host: '127.0.0.1', port: 18963, strictPort: true, open: false,
      proxy: { '/api/v1': { target: `http://127.0.0.1:${fixture.port}`, changeOrigin: true } }
    }
  });
  try {
    const browser = await launch();
    try {
      for (const reviewer of [true, false]) {
        console.log(`[workflow-http] Checking ${reviewer ? 'restricted editor' : 'publisher and runtime'}`);
        await checkRole(browser, fixture, reviewer);
      }
    } finally {
      await browser.close();
    }
  } finally {
    server.httpServer.close();
  }
}

if (action === '--build') {
  await (await launch()).close();
  await build(ui);
} else {
  assert.equal(action, '--verify');
  try {
    await verify();
  } catch (error) {
    // Playwright's call log can include the temporary password. Report locations only.
    const location = error.stack?.split('\n').find(line => line.includes('workflow-http-browser.mjs:'));
    console.error('[workflow-http] Browser acceptance failed', error.name, location?.trim() ?? '');
    process.exitCode = 1;
  }
}
