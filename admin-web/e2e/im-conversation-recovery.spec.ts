import { expect, test, type Locator, type Page } from '@playwright/test';
import { tabThroughControls } from './keyboard';
import wire from '../../packages/platform-console/src/entities/im/wire-fixtures.json' with { type: 'json' };

const { fixtures, preview, decisionResult } = wire;
const tenant = { tenantId: '11', tenantCode: 'admin', tenantType: 'ADMIN', tenantName: '管理租户', tenantVersion: '0' };
const expiry = '2099-01-01T00:00:00Z';

function messagePage(total: number, url: URL) {
  const end = url.searchParams.has('after') ? total : (Number(url.searchParams.get('before')) || total + 1) - 1;
  const size = url.searchParams.has('after') ? 0 : Math.min(end, Number(url.searchParams.get('limit')));
  return Array.from({ length: size }, (_, index) => {
    const sequence = end - size + index + 1;
    const id = String(BigInt('9007199254740991') + BigInt(sequence));
    const message = {
      ...fixtures.message, id, conversationId: '21', sequenceNo: String(sequence), role: 'BOT', runId: null,
      senderId: null, recipientId: null, replyToId: null, visibility: 'PUBLIC',
      content: { parts: [{ ...wire.textContent.parts[0], text: `第 ${sequence} 条记录` }] }
    };
    return { id, role: 'assistant', content: '', metadata: { 'saasforge.im': message } };
  });
}

type ConversationOptions = {
  prepareDetails?: () => Promise<void>;
  beforeOpen?: () => Promise<void>;
  canSend?: boolean;
};

async function conversationFixture(page: Page, total: number, { prepareDetails, canSend = false }: ConversationOptions) {
  const decisions: string[] = [];
  const retries: string[] = [];
  const modes: { mode: string; version: string }[] = [];
  const seeks: string[] = [];
  const unexpected: string[] = [];
  let mode = 'BOT';
  let used = false;
  let version = '9007199254740993';
  const conversation = () => ({
    ...fixtures.conversation, id: '21', mode, version, handlerId: mode === 'HUMAN' ? '31' : null, activeDispatchId: null
  });
  await page.route('**/api/v1/**', async route => {
    const request = route.request();
    const url = new URL(request.url());
    const path = url.pathname.slice('/api/v1'.length);
    const ok = (data: unknown) => route.fulfill({ json: { success: true, data }, headers: { 'Cache-Control': 'no-store' } });
    switch (request.method() + ' ' + path) {
      case 'GET /auth/bootstrap': return ok({ externalLoginProviders: [] });
      case 'POST /auth/login': return ok({
        status: 'AUTHENTICATED', tokenType: 'Bearer', sessionId: '9001', accessToken: 'im-session-fixture',
        accessTokenExpiresAt: expiry, refreshToken: 'im-refresh-fixture', refreshTokenExpiresAt: expiry
      });
      case 'GET /auth/me': return ok({
        app: { appId: '12', appCode: 'platform', appName: '平台', appVersion: '0' }, tenant,
        principal: { principalType: 'SYS_USER', principalId: '31', displayName: '测试处理人', userType: 'INTERNAL' },
        permissionCodes: ['im:conversation:read', 'im:conversation:handle', 'im:delivery:manage',
          'im:action:read', 'im:action:decide', 'agent:approval:read', 'agent:approval:decide'],
        roleCodes: ['SUPER_ADMIN'], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [],
        traceId: null, authMethod: 'BEARER'
      });
      case 'GET /auth/tenants': return ok([tenant]);
      case 'GET /im/availability': return ok({
        ...fixtures.availability, canHandle: true, canDecide: true, canReadDiagnostics: Boolean(prepareDetails), canSend
      });
      case 'GET /im/conversations': return ok([conversation()]);
      case 'GET /im/conversations/21': return ok(conversation());
      case 'GET /im/conversations/21/read-state':
        return ok({ conversationId: '21', readSequence: String(total), latestVisibleSequence: String(total), unreadCount: '0' });
      case 'POST /im/conversations/21/read': return ok(request.postDataJSON().sequence);
      case 'GET /im/conversations/21/members':
        return ok([{ ...fixtures.member, id: '41', conversationId: '21', principalId: '31', active: true, handler: true }]);
      case 'GET /im/conversations/21/dispatches':
      case 'GET /im/conversations/21/history': return ok([]);
      case 'GET /im/conversations/21/ag-ui/messages': return ok({ type: 'MESSAGES_SNAPSHOT', messages: messagePage(total, url) });
      case 'GET /im/conversations/21/ag-ui/stream':
        return route.fulfill({ contentType: 'text/event-stream', body: 'id: 0\ndata: {"type":"CUSTOM","name":"saasforge.im.heartbeat","value":{}}\n\n' });
      case 'POST /im/conversations/21/mode': {
        const change = request.postDataJSON();
        modes.push(change);
        mode = change.mode;
        version = String(BigInt(version) + BigInt(1));
        return ok(conversation());
      }
      case 'GET /im/conversations/21/delivery-diagnostics':
        if (url.searchParams.get('limit') === '1') seeks.push(path + ':' + url.searchParams.get('after'));
        return ok([{ ...fixtures.delivery, state: 'RETRYABLE' }]);
      case 'POST /im/deliveries/' + fixtures.delivery.id + '/retry':
        retries.push(path);
        return route.abort('failed');
      case 'GET /im/conversations/21/actions':
        if (url.searchParams.get('limit') === '1') seeks.push(path + ':' + url.searchParams.get('after'));
        return ok([{ ...fixtures.card, used }]);
      case 'GET /im/actions/' + fixtures.card.actionId + '/preview': return ok({ ...preview, canDecide: true });
      case 'POST /im/actions/' + fixtures.card.actionId + '/decision':
        decisions.push(request.postData() ?? '');
        if (decisions.length === 1) return route.abort('failed');
        used = true;
        return ok(decisionResult);
      default:
        unexpected.push(request.method() + ' ' + path);
        return route.fulfill({ status: 404, json: { success: false, message: '未配置测试数据' } });
    }
  });
  return { decisions, retries, modes, seeks, unexpected };
}

async function openConversation(page: Page, width: number, total = 0, options: ConversationOptions = {}) {
  const errors: string[] = [];
  page.on('pageerror', error => errors.push(error.message));
  await page.setViewportSize({ width, height: 844 });
  await page.emulateMedia({ reducedMotion: 'reduce' });
  const requests = await conversationFixture(page, total, options);
  await options.prepareDetails?.();
  const button = (name: string) => page.getByRole('button', { name, exact: true });
  await page.goto('/platform/im');
  await page.getByLabel('账号', { exact: true }).fill('im-handler');
  await page.getByLabel('密码', { exact: true }).fill('fixture-password');
  await button('登录').press('Enter');
  const open = page.getByRole('button', { name: /打开会话/ });
  await expect(open).toBeVisible();
  await options.beforeOpen?.();
  await open.click();
  return { errors, requests, button };
}

for (const width of [320, 1440]) {
  test(`IM opens private details on demand and restores focus at ${width}px`, async ({ page }) => {
    const files = ['a'.repeat(86) + '.pdf', '帮助.txt'];
    const feedback: string[] = [];
    const reads: string[] = [];
    const fileRequests: string[] = [];
    const onDetails = async () => {
      const id = fixtures.message.id;
      const citationId = fixtures.citation.id;
      const parts = [
        { ...wire.textContent.parts[0], text: '可见的历史正文' },
        { ...wire.textContent.parts[0], kind: 'CITATION', text: null, referenceId: citationId },
        ...files.map((filename, i) => ({
          ...wire.textContent.parts[0], kind: 'ATTACHMENT', text: null, fileCode: 'FILE-' + i, filename,
          bizType: 'IM_ATTACHMENT_DRAFT', bizId: '31'
        }))
      ];
      await page.route('**/api/v1/im/conversations/21/ag-ui/messages?*', route => {
        const message = { ...fixtures.message, conversationId: '21', sequenceNo: '1', visibility: 'PUBLIC', recipientId: null, content: { parts } };
        return route.fulfill({ json: { success: true, data: { type: 'MESSAGES_SNAPSHOT',
          messages: [{ id, role: 'assistant', content: '', metadata: { 'saasforge.im': message } }] } } });
      });
      await page.route('**/api/v1/im/conversations/21/citations/' + citationId, route => {
        reads.push('citation');
        return route.fulfill({ json: { success: true, data: fixtures.citation } });
      });
      await page.route('**/api/v1/im/messages/' + id + '/diagnostics?*', route => {
        reads.push('diagnostics');
        return route.fulfill({ json: { success: true, data: { ...fixtures.diagnostics, conversationId: '21', messageId: id } } });
      });
      await page.route('**/api/v1/im/messages/' + id + '/feedback*', route => {
        const value = { ...fixtures.feedback, messageId: id, submittedBy: '31', rating: 'POSITIVE', reason: 'HELPFUL' };
        if (route.request().method() === 'POST') {
          feedback.push(route.request().postData()!);
          if (feedback.length === 1) return route.abort('failed');
          return route.fulfill({ json: { success: true, data: value } });
        }
        reads.push('feedback');
        return route.fulfill({ json: { success: true, data: feedback.length === 2 ? [value] : [] } });
      });
      await page.route('**/api/v1/files/*/access-urls', route => {
        const fileCode = new URL(route.request().url()).pathname.split('/').at(-2)!;
        fileRequests.push(fileCode);
        return route.fulfill({ json: { success: true, data: {
          fileCode, action: 'PREVIEW', method: 'GET', headers: {}, filename: files[Number(fileCode.at(-1))],
          url: 'https://downloads.example.test/' + fileCode, expiresAt: expiry, contentType: 'application/octet-stream'
        } } });
      });
    };
    const { errors, requests, button } = await openConversation(page, width, 1, { prepareDetails: onDetails });
    await expect(page.getByText('可见的历史正文')).toBeVisible();
    expect(reads).toEqual([]);
    expect(fileRequests).toEqual([]);
    for (const i of [1, 0]) {
      await button('预览附件 ' + files[i]).press('Enter');
      await expect(page.getByRole('link', { name: '打开授权附件 ' + files[i] })).toHaveAttribute('href', 'https://downloads.example.test/FILE-' + i);
    }
    expect(fileRequests).toEqual(['FILE-1', 'FILE-0']);
    expect(await button('预览附件 ' + files[0]).evaluate(node => node.clientHeight)).toBeLessThanOrEqual(48);
    await expect(page.getByRole('region', { name: '消息记录' }).getByRole('link')).toHaveCount(2);
    await button('查看引用 2').press('Enter');
    await expect(page.getByText(fixtures.citation.text, { exact: true })).toBeVisible();
    await button('关闭引用').press('Enter');
    await expect(button('查看引用 2')).toBeFocused();
    await button('消息诊断').press('Enter');
    await expect(page.getByText('处理完成', { exact: true })).toBeVisible();
    await expect(page.getByText('运行失败', { exact: true })).toBeVisible();
    await expect(page.getByText('接受结果未知', { exact: true })).toBeVisible();
    await button('关闭消息详情').press('Enter');
    await expect(button('消息诊断')).toBeFocused();
    await button('评价回答').press('Enter');
    await expect(page.getByText('暂无评价')).toBeVisible();
    await button('提交评价').press('Enter');
    await expect(button('重试原评价')).toBeEnabled();
    await expect(button('重试原评价')).toBeFocused();
    await button('关闭消息详情').press('Enter');
    await expect(button('评价回答')).toBeFocused();
    await button('评价回答').press('Enter');
    await expect(page.getByText('评价结果未知')).toBeVisible();
    await expect(page.getByText('暂无评价')).toBeVisible();
    expect(feedback).toHaveLength(1);
    await button('重试原评价').press('Enter');
    await expect(page.getByText(/满意.*有帮助.*修订 1/)).toBeVisible();
    await expect(button('提交评价')).toBeFocused();
    expect(feedback).toHaveLength(2);
    expect(feedback[1]).toBe(feedback[0]);
    expect(reads).toEqual(['citation', 'diagnostics', 'feedback', 'feedback', 'feedback']);
    await button('关闭消息详情').press('Enter');
    await expect(button('评价回答')).toBeFocused();
    expect(await page.locator('.im-message-timeline, .im-message-body, .im-attachment-preview')
      .evaluateAll(items => items.filter(item => item.scrollWidth > item.clientWidth + 1).length)).toBe(0);
    expect(requests.unexpected).toEqual([]);
    expect(errors).toEqual([]);
  });

  test(`IM opens on the latest messages and anchors earlier pages at ${width}px`, async ({ page }) => {
    const { errors, requests } = await openConversation(page, width, 40);
    const timeline = page.getByRole('region', { name: '消息记录' });
    const articles = timeline.locator('article[data-message-id]');
    const tail = () => timeline.evaluate(node => Math.abs(node.scrollHeight - node.clientHeight - node.scrollTop));
    await expect(articles).toHaveCount(20);
    await expect.poll(tail).toBeLessThanOrEqual(1);
    await expect(timeline.getByText('第 40 条记录', { exact: true })).toBeInViewport();
    const top = await timeline.evaluate(node => {
      node.scrollTop = 0;
      return node.querySelector('article[data-message-id]')!.getBoundingClientRect().top;
    });
    await expect(articles).toHaveCount(40);
    await expect(timeline.getByText('已到最早可见消息')).toBeAttached();
    await expect(timeline.getByRole('button', { name: '加载更早消息' })).toHaveCount(0);
    await expect.poll(() => articles.nth(20).evaluate((item, previous) => Math.abs(item.getBoundingClientRect().top - previous), top)).toBeLessThanOrEqual(1);
    await expect(articles.nth(20)).toContainText('第 21 条记录');
    await page.getByRole('button', { name: /回到最新消息/ }).click();
    await expect.poll(tail).toBeLessThanOrEqual(1);
    expect(requests.unexpected).toEqual([]);
    expect(errors).toEqual([]);
  });

  test(`IM keeps the reply target and keyboard focus across repair, rejection and retry at ${width}px`, async ({ page }) => {
    const bodies: string[] = [];
    const { errors, requests, button } = await openConversation(page, width, 1, {
      canSend: true,
      beforeOpen: async () => {
        await page.evaluate(() => {
          const revision = localStorage.getItem('saasforge.admin.authSessionRevision');
          if (!revision) throw new Error('Missing test session');
          sessionStorage.setItem('saasforge.im.pending:' + revision + ':21', JSON.stringify(['invalid']));
        });
        await page.route('**/api/v1/im/conversations/21/ag-ui/runs?*', route => {
          bodies.push(route.request().postData() ?? '');
          if (bodies.length === 1) return route.fulfill({
            status: 422, json: { success: false, code: 'VALIDATION_FAILED', message: '输入未通过校验，请修改后重试' }
          });
          return route.abort('failed');
        });
      }
    });
    const editor = page.getByRole('textbox', { name: '消息', exact: true });
    await button('回复此消息').press('Enter');
    await expect(editor).toBeFocused();
    await editor.fill('保留草稿和原始回复对象');
    await expect(button('发送')).toBeDisabled();
    await button('检查核对记录').press('Enter');
    await expect(button('保留并关闭')).toBeFocused();
    await page.keyboard.press('Enter');
    await expect(button('保留并关闭')).toHaveCount(0);
    await expect(button('检查核对记录')).toBeFocused();
    await page.keyboard.press('Enter');
    await expect(button('保留并关闭')).toBeFocused();
    await tabThroughControls(page);
    await expect(button('仅清除损坏记录')).toBeFocused();
    await page.keyboard.press('Enter');
    await expect(button('发送')).toBeEnabled();
    await expect(editor).toBeFocused();
    await expect(editor).toHaveValue('保留草稿和原始回复对象');
    await expect(button('发送')).toBeInViewport({ ratio: 1 });
    expect(bodies).toHaveLength(0);
    await editor.press('Control+Enter');
    await button('返回草稿修改').press('Enter');
    await expect(editor).toHaveValue('保留草稿和原始回复对象');
    await expect(editor).toBeFocused();
    await expect(button('取消回复')).toBeVisible();
    await expect(button('发送')).toBeInViewport({ ratio: 1 });
    await editor.fill('更新回复');
    await button('发送').press('Enter');
    const retry = button('重试原请求');
    await expect(retry).toBeEnabled();
    expect(bodies).toHaveLength(2);
    for (const body of bodies) expect(JSON.parse(body).forwardedProps.saasforge.replyToId).toBe('9007199254740992');
    await retry.press('Enter');
    await expect.poll(() => bodies.length).toBe(3);
    await expect(page.getByText('发送结果未知')).toBeVisible();
    await expect(retry).toBeFocused();
    expect(bodies[2]).toBe(bodies[1]);
    expect(requests.unexpected).toEqual([]);
    expect(errors).toEqual([]);
  });
}

async function expectUnobscured(control: Locator) {
  // Intersection alone misses controls underneath the sticky header.
  await expect.poll(() => control.evaluate(element => {
    const field = element.closest('.ant-select') ?? element;
    const rect = field.getBoundingClientRect();
    return [rect.top + 1, rect.bottom - 1].every(y =>
      field.contains(document.elementFromPoint(rect.left + rect.width / 2, y)));
  })).toBe(true);
}

for (const [width, height] of [[320, 450], [320, 844], [768, 560], [1440, 844]]) {
  test(`IM keeps keyboard focus clear of the details header and footer at ${width}x${height}`, async ({ page }) => {
    const { errors, requests, button } = await openConversation(page, width);
    await page.setViewportSize({ width, height });
    await button('会话详情').click();
    await button('请求人工处理').press('Enter');
    await button('认领会话').press('Enter');
    await expect(button('恢复 Agent 处理')).toBeVisible();
    const handler = page.getByRole('region', { name: '人工处理' });
    await expect(handler).toBeFocused();
    const controls = [
      page.getByRole('combobox', { name: '转交处理人' }),
      button('恢复 Agent 处理'),
      button('处理人历史'),
      page.getByRole('combobox', { name: '回复输入' }),
      page.getByRole('textbox', { name: '人工回复正文' })
    ];
    for (const [index, control] of [...controls, ...controls.slice(0, -1).reverse()].entries()) {
      await tabThroughControls(page, index >= controls.length);
      await expect(control).toBeFocused();
      await expectUnobscured(control);
    }
    await tabThroughControls(page);
    const resume = button('恢复 Agent 处理');
    await expect(resume).toBeFocused();
    await page.keyboard.press('Enter');
    const request = button('请求人工处理');
    await expect(request).toBeVisible();
    await expect(handler).toBeFocused();
    await expectUnobscured(handler.getByText('人工处理', { exact: true }));
    await tabThroughControls(page);
    await expect(request).toBeFocused();
    await expectUnobscured(request);
    expect(requests.unexpected).toEqual([]);
    expect(errors).toEqual([]);
  });
}

for (const width of [320, 390, 1440]) {
  test(`IM rechecks a lost delivery and approval before an explicit retry at ${width}px`, async ({ page }) => {
    const { errors, requests, button } = await openConversation(page, width);
    await button('会话详情').click();
    await button('请求人工处理').press('Enter');
    await button('认领会话').press('Enter');
    await expect(button('恢复 Agent 处理')).toBeVisible();
    await expect(page.getByRole('region', { name: '人工处理' })).toBeFocused();

    await button('投递状态').click();
    await button('重试投递').press('Enter');
    await expect(button('核对本条投递')).toBeFocused();
    await expect(button('核对本条投递')).toBeInViewport();
    await button('关闭投递记录').click();
    await button('投递状态').click();
    await button('核对本条投递').press('Enter');
    await expect(button('已核对，使用当前状态')).toBeEnabled();
    await expect(button('核对本条投递')).toBeFocused();
    await button('已核对，使用当前状态').press('Enter');
    await expect(button('重试投递')).toBeEnabled();
    await expect(page.getByRole('region', { name: '投递记录' }).locator('.im-queue-row > :focus')).toHaveCount(1);
    expect(requests.retries).toHaveLength(1);

    await button('审批事项').click();
    let releasePreview!: () => void;
    const previewReady = new Promise<void>(resolve => { releasePreview = resolve; });
    await page.route('**/im/actions/*/preview', async route => {
      await previewReady;
      await route.fallback();
    }, { times: 1 });
    const reason = page.getByRole('textbox', { name: '审批理由' });
    try {
      await page.getByRole('button', { name: /查看审批/ }).click();
      await expect(page.getByText('正在核对审批内容')).toBeVisible();
      await reason.fill('请先核对来源');
      await expect(button('拒绝')).toBeDisabled();
      await expect(button('批准')).toBeDisabled();
      expect(requests.decisions).toHaveLength(0);
    } finally {
      releasePreview();
    }
    await expect(button('拒绝')).toBeEnabled();
    await expect(reason).toHaveValue('请先核对来源');
    await button('拒绝').press('Enter');
    await expect(page.getByText('审批结果未知，保留原决定')).toBeVisible();
    await expect(button('核对原审批')).toBeFocused();
    await button('稍后核对').click();
    await expect(button('继续核对审批')).toBeFocused();
    const notice = page.getByText('有一条审批决定待核对', { exact: true });
    await expect(notice).toBeVisible();
    expect(await notice.evaluate(element => element.clientHeight)).toBeLessThan(80);
    await button('继续核对审批').click();
    await button('核对原审批').press('Enter');
    await expect(button('重试原拒绝决定')).toBeEnabled();
    await expect(button('核对原审批')).toBeFocused();
    await expect(page.getByText('请先核对来源', { exact: true })).toBeVisible();
    expect(requests.decisions).toHaveLength(1);
    await button('重试原拒绝决定').click();
    await expect(page.getByText('审批决定已接收')).toBeVisible();
    await expect(button('关闭审批列表')).toBeFocused();
    expect(requests.decisions).toEqual(Array(2).fill(JSON.stringify({ decision: 'REJECT', reason: '请先核对来源' })));
    expect(requests.seeks).toEqual([
      '/im/conversations/21/delivery-diagnostics:9007199254740992',
      '/im/conversations/21/actions:9007199254740992'
    ]);
    await button('恢复 Agent 处理').click();
    await expect(button('请求人工处理')).toBeVisible();
    await expect(button('恢复 Agent 处理')).toHaveCount(0);
    await expect(page.getByRole('region', { name: '人工处理' })).toBeFocused();
    expect(requests.modes).toEqual([
      { mode: 'WAIT_HUMAN', version: '9007199254740993' },
      { mode: 'HUMAN', version: '9007199254740994' },
      { mode: 'BOT', version: '9007199254740995' }
    ]);
    expect(requests.unexpected).toEqual([]);
    expect(errors).toEqual([]);
    await expect.poll(() => page.locator('.im-conversation-sidebar .ant-card-body:visible, .im-conversation-sidebar .ant-alert:visible')
      .evaluateAll(items => items.filter(item => item.scrollWidth > item.clientWidth + 1).length)).toBe(0);
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(width);
  });
}
