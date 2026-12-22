import { expect, test, type Page } from '@playwright/test';
import { tabThroughControls } from './keyboard';

import { createFixtureState, fixtureResponse } from '../../scripts/frontend-rollout-fixture.mjs';

async function signIn(
  page: Page, width: number, scopes = ['agent:definition', 'agent:run', 'agent:thread'],
  read?: (url: URL) => unknown, canReplay = false
) {
  const state = createFixtureState();
  const unexpected: string[] = [];
  const resources: string[] = [];
  await page.setViewportSize({ width, height: 844 });
  await page.route('**/api/v1/**', async route => {
    const request = route.request();
    const url = new URL(request.url());
    const method = request.method();
    const path = url.pathname;
    if (path.startsWith('/api/v1/agent')) resources.push(`${method} ${path}`);
    const model = method === 'GET' ? read?.(url) : undefined;
    if (model !== undefined) return route.fulfill({ json: { success: true, data: model } });
    if (method === 'GET' && ['/api/v1/agent-threads', '/api/v1/agent-runs', '/api/v1/agent-approvals'].includes(path)) {
      return route.fulfill({ json: { success: true, data: { items: [] } } });
    }
    if (method === 'GET' && path === '/api/v1/agent-usage') {
      return route.fulfill({ json: { success: true, data: { rows: [] } } });
    }
    const response = fixtureResponse(state, {
      path: path + url.search, method, authorization: request.headers().authorization, body: request.postDataJSON() ?? {}
    });
    if (response.status !== 200 || (method !== 'GET' && path !== '/api/v1/auth/login')) {
      unexpected.push(`${method} ${path}`);
      return route.fulfill({ status: 403, json: { success: false, code: 'UNEXPECTED_REQUEST' } });
    }
    let data = response.data;
    if (path === '/api/v1/auth/me' && data && typeof data === 'object' && 'permissionCodes' in data
      && Array.isArray(data.permissionCodes)) {
      const permissions = data.permissionCodes.filter(code => code !== 'agent:run:replay');
      data = {
        ...data, permissionCodes: canReplay ? [...permissions, 'agent:run:replay'] : permissions,
        dataScopes: scopes.map(resourceCode => ({ resourceCode, scopeType: 'ALL', bindingId: null }))
      };
    }
    return route.fulfill({ json: { success: true, data } });
  });
  await page.goto('/platform/agents?tab=runs');
  await page.getByLabel('账号', { exact: true }).fill('editor');
  await page.getByLabel('密码', { exact: true }).fill('fixture');
  await page.getByRole('button', { name: '登录', exact: true }).click();
  await expect(page).toHaveURL(/\/platform\/agents\?tab=runs$/);
  return { unexpected, resources };
}

async function review(page: Page, key: string, label: string) {
  const inspect = page.getByRole('button', { name: '检查核对记录' });
  const keep = page.getByRole('button', { name: '保留并关闭' });
  const input = page.getByLabel(label, { exact: true });
  await expect(input).toBeDisabled();
  await inspect.press('Enter');
  await expect(keep).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(keep).toHaveCount(0);
  await expect(inspect).toBeFocused();
  expect(await page.evaluate(name => sessionStorage.getItem(name), key)).toBe('{');
  await page.keyboard.press('Enter');
  await expect(keep).toBeFocused();
  await tabThroughControls(page);
  await expect(page.getByRole('button', { name: '仅清除损坏记录' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(input).toBeEnabled();
  await expect(input).toBeFocused();
  await expect(input).toBeInViewport();
  expect(await page.evaluate(name => sessionStorage.getItem(name), key)).toBeNull();
}

for (const width of [320, 1440]) {
  for (const preview of [false, true]) {
    test(`Agent ${preview ? 'preview' : 'conversation'} checks retain focus without reading history at ${width}px`, async ({ page }) => {
      const { resources, unexpected } = await signIn(page, width, ['agent:definition', 'agent:thread']);
      const path = preview ? '/agent-definitions/1001/studio/draft/preview-runs' : '/agent-threads/301/runs';
      const checks: (string | null)[] = [];
      const key = 'original-request';
      const text = '断线前保留的消息';
      await page.route(`**/api/v1${path}/receipt?*`, async route => {
        const request = route.request();
        if (request.method() !== 'GET') return route.fallback();
        checks.push(new URL(request.url()).searchParams.get('idempotencyKey'));
        if (checks.length === 2) return route.fulfill({
          status: 503, json: { success: false, code: 'RECEIPT_INTERRUPTED', message: '读取回执中断' }
        });
        const data = checks.length === 1 ? null : { threadId: '301', inputMessageId: '501', runId: '601', asyncJobId: '701',
          messageSequence: '1', status: 'QUEUED', idempotentReplay: true, threadCreated: false };
        return route.fulfill({ json: { success: true, data } });
      });
      const stored = await page.evaluate(({ key, text, preview }) => {
        const version = localStorage.getItem('saasforge.admin.authSessionRevision');
        if (!version) throw new Error('Missing test session');
        const target = preview ? 'preview:1001' : 'thread:301';
        const stored = `saasforge.agent.pending-send:${version}:${target}`;
        sessionStorage.setItem(stored, JSON.stringify({ key, text, ...(preview ? { draftVersion: '0' } : { threadId: '301' }) }));
        return stored;
      }, { key, text, preview });
      await page.goto(preview ? '/platform/agents/1001/studio' : '/platform/agents?tab=runs&thread=301');
      const check = page.getByRole('button', { name: preview ? '核对预览结果' : '核对消息结果', exact: true });
      await expect(page.getByText(/暂未查到消息回执/)).toBeVisible();
      await expect(check).toBeEnabled();
      if (!preview) {
        await expect(page.getByText('当前账号没有读取会话的权限')).toBeVisible();
        await expect(page.getByLabel('继续输入')).toHaveCount(0);
        await expect(page.getByText(text)).toHaveCount(0);
      }
      await check.press('Enter');
      await expect(page.getByText('读取回执中断', { exact: true })).toBeVisible();
      await expect(check).toBeFocused();
      expect(await page.evaluate(name => sessionStorage.getItem(name), stored)).toContain(key);
      await page.keyboard.press('Enter');
      await expect(check).toHaveCount(0);
      const result = preview ? page.getByLabel('预览消息', { exact: true }) : page.getByText('消息已提交', { exact: true });
      await expect(result).toBeFocused();
      await expect(result).toBeInViewport();
      expect(await page.evaluate(name => sessionStorage.getItem(name), stored)).toBeNull();
      expect(checks).toEqual([key, key, key]);
      expect(resources.filter(resource => !resource.startsWith('GET ') || resource.includes('/conversation'))).toEqual([]);
      expect(unexpected).toEqual([]);
    });
  }

  test(`Agent first-send lookup stays read-only until an explicit retry at ${width}px`, async ({ page }) => {
    const creations: Record<string, string>[] = [];
    const receipts: (string | null)[] = [];
    const sends: { idempotencyKey: string; content: unknown }[] = [];
    const { resources, unexpected } = await signIn(page, width, undefined, url => {
      if (url.pathname === '/api/v1/agent-threads/receipt') {
        creations.push(Object.fromEntries(url.searchParams));
        return creations.length === 1 ? null : { agentDefinitionId: '1001', threadId: '301' };
      }
      if (url.pathname === '/api/v1/agent-threads/301/runs/receipt') {
        receipts.push(url.searchParams.get('idempotencyKey'));
        return null;
      }
    });
    await page.route('**/api/v1/agent-threads/301/runs', async route => {
      if (route.request().method() !== 'POST') return route.fallback();
      sends.push(route.request().postDataJSON());
      return route.fulfill({ status: 503, json: { success: false, code: 'SEND_INTERRUPTED', message: '提交响应中断' } });
    });
    const key = await page.evaluate(() => {
      const version = localStorage.getItem('saasforge.admin.authSessionRevision');
      if (!version) throw new Error('Missing test session');
      const key = `saasforge.agent.pending-thread-creation:${version}:console`;
      sessionStorage.setItem(key, JSON.stringify({
        definitionId: '1001', aliasCode: 'prod', text: '保留首次输入', threadKey: 'thread-original'
      }));
      return key;
    });
    await page.reload();
    const check = page.getByRole('button', { name: '查询提交结果', exact: true });
    const retry = page.getByRole('button', { name: '按原请求重试', exact: true });
    await expect(page.getByLabel('用户消息', { exact: true })).toHaveValue('保留首次输入');
    await expect(page.getByText(/没有可运行的已发布入口/)).toHaveCount(0);
    await expect(page.getByRole('button', { name: '提交运行', exact: true })).toHaveCount(0);
    await check.press('Enter');
    await expect(page.getByText(/暂未查到会话回执/)).toBeVisible();
    await expect(check).toBeFocused();
    await page.keyboard.press('Enter');
    await expect(page.getByText(/会话已创建，尚无消息提交记录/)).toBeVisible();
    const original = { definitionId: '1001', aliasCode: 'prod', idempotencyKey: 'thread-original' };
    expect(creations).toEqual([original, original]);
    expect(sends).toHaveLength(0);
    expect(receipts).toHaveLength(0);
    expect(await page.evaluate(name => sessionStorage.getItem(name), key)).toContain('thread-original');
    await retry.press('Enter');
    await expect(page.getByText('提交响应中断', { exact: true })).toBeVisible();
    await expect(retry).toBeFocused();
    await check.press('Enter');
    await expect(page.getByText(/暂未查到消息回执/)).toBeVisible();
    await expect(check).toBeFocused();
    await expect(check).toBeInViewport();
    expect(sends).toHaveLength(1);
    expect(sends[0].content).toEqual({ text: '保留首次输入' });
    expect(sends[0].idempotencyKey).toBeTruthy();
    expect(receipts).toEqual([sends[0].idempotencyKey, sends[0].idempotencyKey]);
    expect(creations).toHaveLength(2);
    expect(resources).not.toContain('GET /api/v1/agents/1001');
    expect(await page.evaluate(name => sessionStorage.getItem(name), key)).toBeNull();
    expect(resources.filter(resource => !resource.startsWith('GET '))).toEqual([]);
    expect(unexpected).toEqual([]);
  });

  test(`Agent run filters fit and recovery returns to the composer at ${width}px`, async ({ page }) => {
    const { unexpected } = await signIn(page, width);
    const filter = page.getByRole('combobox', { name: '运行状态' });
    const fits = () => page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth);
    await expect(filter).toBeVisible();
    await expect.poll(fits).toBe(true);
    await filter.focus();
    await page.keyboard.press('ArrowDown');
    await page.keyboard.press('Enter');
    await page.keyboard.press('Escape');
    await expect.poll(fits).toBe(true);

    const [creation, preview] = await page.evaluate(() => {
      const version = localStorage.getItem('saasforge.admin.authSessionRevision');
      if (!version) throw new Error('Missing test session');
      const keys = [`saasforge.agent.pending-thread-creation:${version}:console`, `saasforge.agent.pending-send:${version}:preview:1001`];
      keys.forEach(key => sessionStorage.setItem(key, '{'));
      return keys;
    });
    await page.reload();
    await review(page, creation, '用户消息');
    expect(await page.evaluate(key => sessionStorage.getItem(key), preview)).toBe('{');

    await page.goto('/platform/agents/1001/studio');
    await review(page, preview, '预览消息');
    await expect(page.getByLabel('预览消息', { exact: true })).toHaveCSS('outline-style', 'solid');
    await expect.poll(fits).toBe(true);
    expect(unexpected).toEqual([]);
  });
}

test('Agent opens the first permitted tab and refreshes only authorized resources', async ({ page }) => {
  const { resources, unexpected } = await signIn(page, 320, ['agent:approval', 'agent:usage']);
  const tabs = page.getByRole('tablist', { name: 'Agent 控制台' });
  await expect(tabs.getByRole('tab', { name: /审批/ })).toHaveAttribute('aria-selected', 'true');
  await expect(tabs.getByRole('tab')).toHaveCount(2);
  await expect(page.getByRole('button', { name: '发起 Agent Run' })).toHaveCount(0);
  await expect.poll(() => resources).toEqual(['GET /api/v1/agent-approvals']);
  await tabs.getByRole('tab', { name: /用量/ }).press('Enter');
  await expect.poll(() => resources).toEqual(['GET /api/v1/agent-approvals', 'GET /api/v1/agent-usage']);
  await expect(page.getByText('Agent 策略', { exact: true })).toHaveCount(0);
  await expect(page.getByRole('button', { name: '新建策略' })).toHaveCount(0);
  await page.getByRole('button', { name: '刷新 Agent 控制台' }).press('Enter');
  await expect.poll(() => resources).toEqual([
    'GET /api/v1/agent-approvals', 'GET /api/v1/agent-usage', 'GET /api/v1/agent-usage'
  ]);
  expect(unexpected).toEqual([]);
});

test('A permission code alone never starts Agent reads or opens the run form', async ({ page }) => {
  const { resources, unexpected } = await signIn(page, 1440, []);
  await expect(page.getByRole('heading', { level: 1, name: 'Agent 控制台' })).toBeVisible();
  await expect(page.getByText('当前账号没有可用的 Agent 数据范围')).toBeVisible();
  await expect(page.getByRole('tablist', { name: 'Agent 控制台' })).toHaveCount(0);
  await expect(page.getByRole('button', { name: '发起 Agent Run' })).toHaveCount(0);
  expect(resources).toEqual([]);
  expect(unexpected).toEqual([]);
});

const createdAt = '2026-10-01T00:00:00Z';
function run(runId: string) {
  return {
    runId, threadId: '30', agentReleaseId: '40', inputMessageId: '50', status: 'SUCCEEDED', approvalNeeded: false,
    lastEventSequence: '1', createdAt, startedAt: createdAt, terminalAt: '2026-10-01T00:00:08Z',
    traceId: 'agent-comparison-fixture', versionNo: '2'
  };
}

for (const width of [320, 1440]) {
  for (const mode of ['REPLAY', 'FORK'] as const) {
    test(`Agent reconciles an interrupted ${mode} after refresh at ${width}px`, async ({ page }) => {
      const fork = mode === 'FORK';
      const source = '/api/v1/agent-runs/60';
      const accepted = { replayId: '77', sourceRunId: '60', replayRunId: '61', mode, createdAt,
        requestedByType: 'SYS_USER', requestedById: '1001' };
      const checks: Array<string | null> = [];
      const writes: { idempotencyKey: string; content?: unknown }[] = [];
      const { unexpected } = await signIn(page, width, ['agent:run'], url => {
        const path = url.pathname;
        if (path === '/api/v1/agent-runs') return { items: [{ ...run('60'), status: 'RUNNING', terminalAt: null }] };
        if (path === source || path === '/api/v1/agent-runs/61') return {
          run: run(path === source ? '60' : '61'), steps: [], toolCalls: []
        };
        if (path === source + '/events') return { items: [] };
        if (path === source + '/replays') return [];
        if (path === source + '/replays/receipt') {
          checks.push(url.searchParams.get('idempotencyKey'));
          return fork ? accepted : null;
        }
      }, true);
      await page.route('**' + source + '/replays', async route => {
        if (route.request().method() !== 'POST') return route.fallback();
        writes.push(route.request().postDataJSON());
        if (writes.length === 1) return route.fulfill({
          status: 503, json: { success: false, code: 'TEMPORARY_FAILURE', message: '连接中断' }
        });
        return route.fulfill({ json: { success: true, data: accepted } });
      });
      const open = page.getByRole('button', { name: /^详\s*情$/ });
      const detail = page.getByRole('dialog', { name: 'Agent Run 详情' });
      const review = page.getByRole('button', { name: fork ? '核对分叉结果' : '核对重放结果' });
      const fits = () => detail.locator('.ant-drawer-body').evaluate(el => el.scrollWidth <= el.clientWidth + 1);
      await open.press('Enter');
      await detail.getByRole('button', { name: fork ? '修改输入后分叉' : '重放此 Run' }).press('Enter');
      if (fork) {
        await page.getByLabel('分叉运行输入').fill('{"text":"recovery fixture"}');
        await page.getByRole('button', { name: '创建分叉 Run' }).press('Enter');
      }
      await expect(review).toBeVisible();
      expect(writes).toHaveLength(1);
      expect(writes[0].content).toEqual(fork ? { text: 'recovery fixture' } : undefined);
      expect(await page.evaluate(() => JSON.stringify(sessionStorage))).not.toContain('recovery fixture');
      await page.reload();
      await open.press('Enter');
      await expect(review).toBeVisible();
      await expect.poll(fits).toBe(true);
      expect(checks).toEqual([]);
      await review.press('Enter');
      if (!fork) {
        const retry = detail.getByRole('button', { name: '按原请求重试' });
        await expect(retry).toBeVisible();
        expect(writes).toHaveLength(1);
        await retry.press('Enter');
      }
      await expect(detail.getByText('结果对比 · 60 → 61')).toBeVisible();
      await expect.poll(fits).toBe(true);
      expect(checks).toEqual([writes[0].idempotencyKey]);
      expect(writes).toHaveLength(fork ? 1 : 2);
      if (!fork) expect(writes[1]).toEqual(writes[0]);
      await expect(review).toHaveCount(0);
      expect(unexpected).toEqual([]);
    });
  }
  for (const canInspect of [false, true]) {
    test(`Agent compares from a replay ${canInspect ? 'with' : 'without'} AI scope at ${width}px`, async ({ page }) => {
      const original = '9007199254740992';
      const replay = '9007199254740993';
      const calls: string[] = [];
      const scopes = canInspect ? ['agent:run', 'ai:invocation'] : ['agent:run'];
      const { unexpected, resources } = await signIn(page, width, scopes, url => {
        const path = url.pathname;
        if (path === '/api/v1/agent-runs') return { items: [{ ...run(replay), status: 'RUNNING', terminalAt: null }] };
        if (path === `/api/v1/agent-runs/${replay}` || path === `/api/v1/agent-runs/${original}`) {
          return { run: run(path.endsWith(replay) ? replay : original), steps: [], toolCalls: [] };
        }
        if (path === `/api/v1/agent-runs/${replay}/events`) return { items: [] };
        if (path === `/api/v1/agent-runs/${replay}/replays`) return [{
          replayId: '70', sourceRunId: original, replayRunId: replay, mode: 'REPLAY', requestedByType: 'SYS_USER',
          requestedById: '1001', createdAt
        }];
        if (path === '/api/v1/ai/invocations') {
          const id = url.searchParams.get('bizId');
          calls.push(`${url.searchParams.get('bizType')}/${id}`);
          return { pageSize: 100, pageNo: 1, total: '1', totalPages: '1', hasNext: false, items: [{
            invocationId: id === replay ? '83' : '82', invocationType: 'AGENT_MODEL_TURN', providerCode: 'local',
            modelName: 'test-model', bizId: id, bizType: 'AGENT_RUN', status: 'SUCCEEDED', attemptCount: 1, createdAt,
            resultSummaryPayload: JSON.stringify({ promptTokens: id === replay ? 17 : 51, completionTokens: 20 })
          }] };
        }
        return undefined;
      });
      const open = page.getByRole('button', { name: /^详\s*情$/ });
      await open.press('Enter');
      const dialog = page.getByRole('dialog', { name: 'Agent Run 详情' });
      const body = dialog.locator('.ant-drawer-body');
      const fits = () => body.evaluate(el => el.scrollWidth <= el.clientWidth + 1);
      await expect(dialog.getByRole('button', { name: /^对\s*比$/ })).toBeVisible();
      await expect(dialog.getByRole('button', { name: '重放此 Run' })).toBeDisabled();
      await expect(dialog.getByRole('button', { name: '修改输入后分叉' })).toBeDisabled();
      await expect.poll(fits).toBe(true);
      await dialog.getByRole('button', { name: /^对\s*比$/ }).press('Enter');
      await expect(dialog.getByText(`结果对比 · ${original} → ${replay}`)).toBeVisible();
      if (canInspect) {
        await expect(dialog.getByText('-34', { exact: true })).toBeVisible();
        expect(calls).toEqual([`AGENT_RUN/${replay}`, `AGENT_RUN/${original}`]);
      } else {
        await expect(dialog.getByText(/模型调用 ·|Token 差/)).toHaveCount(0);
        expect(calls).toEqual([]);
      }
      expect(resources.filter(q => /\/agent-runs\/\d+$/.test(q))).toEqual([
        `GET /api/v1/agent-runs/${replay}`, `GET /api/v1/agent-runs/${original}`
      ]);
      await expect.poll(fits).toBe(true);
      await page.keyboard.press('Escape');
      await expect(open).toBeFocused();
      expect(unexpected).toEqual([]);
    });
  }
}

for (const width of [320, 1440]) {
  test(`Agent history keeps the latest reply, keyboard controls and reading position at ${width}px`, async ({ page }) => {
    const reads: (string | null)[] = [];
    const { unexpected } = await signIn(page, width, undefined, url => {
      if (url.pathname !== '/api/v1/agent-threads/301/conversation') return;
      const before = url.searchParams.get('beforeSequence');
      reads.push(before);
      const start = before ? 1 : 21;
      const messages = Array.from({ length: 20 }, (_, index) => {
        const sequence = start + index;
        return {
          summary: {
            threadId: '301', messageId: String(500 + sequence), messageSequence: String(sequence),
            role: sequence % 2 ? 'USER' : 'ASSISTANT', dataClassification: 'INTERNAL', contentAvailable: true, createdAt
          },
          content: { text: `对话内容 ${sequence}` }
        };
      });
      return {
        head: {
          threadId: '301', cursor: 'a'.repeat(64), executionPurpose: 'PRODUCTION', lastMessageSequence: '40',
          assistantSourceUnavailable: false, approvalReadAllowed: true
        },
        runs: [], messages, nextBeforeSequenceExclusive: before ? null : '21', assistantContentUnavailable: false
      };
    });
    const stream = new Promise<void>(resolve => page.once('close', () => resolve()));
    await page.route('**/api/v1/agent-threads/301/conversation/stream*', () => stream);
    if (width === 320) await page.setViewportSize({ width, height: 568 });
    await page.goto('/platform/agents?thread=301');
    const history = page.getByRole('region', { name: '对话记录' });
    const latest = page.getByText('对话内容 40', { exact: true });
    const input = page.getByLabel('继续输入', { exact: true });
    await expect(latest).toBeInViewport({ ratio: 1 });
    await expect(input).toBeInViewport({ ratio: 1 });

    await page.getByRole('button', { name: '刷新对话' }).focus();
    await tabThroughControls(page);
    const skip = page.getByRole('link', { name: '跳到输入框' });
    await expect(skip).toBeFocused();
    await expect(skip).toBeInViewport({ ratio: 1 });
    await skip.press('Enter');
    await expect(input).toBeFocused();
    await input.fill('正在编辑的草稿');

    const older = page.getByRole('button', { name: '加载更早消息' });
    await older.focus();
    await page.route('**/agent-threads/301/conversation?*', route => {
      reads.push(new URL(route.request().url()).searchParams.get('beforeSequence'));
      return route.fulfill({ status: 400, json: { success: false, code: 'AGENT_SENSITIVE_PAYLOAD_INVALID', message: '旧消息暂时无法读取' } });
    }, { times: 1 });
    await older.press('Enter');
    await expect(page.getByText('旧消息暂时无法读取')).toBeVisible();
    await expect(older).toBeInViewport({ ratio: 1 });
    await expect(history).toBeFocused();
    await tabThroughControls(page);
    await expect(older).toBeFocused();
    await expect(input).toHaveValue('正在编辑的草稿');
    const anchor = page.getByText('对话内容 21', { exact: true });
    const previousTop = await anchor.evaluate(element => element.getBoundingClientRect().top);
    await older.press('Enter');
    await expect(page.getByText('对话内容 1', { exact: true })).toBeAttached();
    await expect(history).toBeFocused();
    await expect.poll(() => anchor.evaluate((element, top) =>
      Math.abs(element.getBoundingClientRect().top - top), previousTop)).toBeLessThan(2);
    await page.getByRole('button', { name: '跳到最新消息' }).press('Enter');
    await expect(history).toBeFocused();
    await expect(latest).toBeInViewport({ ratio: 1 });
    await expect(input).toHaveValue('正在编辑的草稿');
    await expect(page.getByText('旧消息暂时无法读取')).toHaveCount(0);
    expect(reads).toEqual([null, '21', '21']);
    expect(unexpected).toEqual([]);
  });
}
