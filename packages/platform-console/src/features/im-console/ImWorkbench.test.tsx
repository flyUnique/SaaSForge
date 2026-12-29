import { agUiAccepted, agUiFact, agUiFrame, agUiHeartbeat, agUiReplay, agUiSnapshot } from '../../shared/api/im/imAgUi.test-support';
import { openSelectOptions, selectOption } from './testSelect';
import { renderWithDesign as render } from '../../test-support/renderWithDesign';
import userEvent from '@testing-library/user-event';
import { StrictMode } from 'react';
import { act, fireEvent, screen, waitFor, within} from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { fixtures, textContent } from '../../entities/im/fixtures.test-support';
import { replaceAuthSession } from '../../shared/api/authSessionStorage';
import { ImWorkbench } from './ImWorkbench';

const availability = { ...fixtures.availability, enabled: true, canRead: true, canSend: true, canManageChannels: false, canManageMembers: false, canHandle: false, canDecide: false };
const conversation = { ...fixtures.conversation, id: '21', mode: 'BOT', handlerId: null, activeDispatchId: null };
const row = { ...fixtures.message, id: '100', conversationId: '21', runId: '72', sequenceNo: '1', content: textContent, draft: false };
let paths: string[]; let sent: string[]; let stream: ReadableStreamDefaultController<Uint8Array> | undefined;
let extra: ((path: string, init?: RequestInit) => Response | Promise<Response> | undefined) | undefined;
let unknown: boolean; let history: () => Promise<unknown[]>;
const json = (data: unknown) => new Response(JSON.stringify({ success: true, data }), { status: 200, headers: { 'Content-Type': 'application/json' } });
const snapshot = (rows: readonly unknown[]) => json(agUiSnapshot(rows));
function event(value: Record<string, unknown>) {
  const e = { ...fixtures.event, ...value };
  stream?.enqueue(new TextEncoder().encode(agUiFrame(e.cursor, agUiFact(e))));
}
beforeEach(() => {
  paths = []; sent = []; extra = undefined; availability.canSend = true; unknown = false; history = async () => [row]; stream = undefined;
  sessionStorage.clear(); replaceAuthSession({ accessToken: 'test-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  vi.stubGlobal('fetch', vi.fn(async (input: string, init?: RequestInit) => {
    const url = new URL(input, 'http://localhost'); const path = url.pathname.replace('/api/v1', ''); paths.push(path + url.search);
    const overridden = extra?.(path + url.search, init); if (overridden) return overridden;
    if (path.endsWith('/stream')) return new Response(new ReadableStream({ start(controller) { stream = controller; }, cancel() {} }), { headers: { 'Content-Type': 'text/event-stream' } });
    if (path === '/im/availability') return json(availability);
    if (path === '/im/conversations') return json([conversation]);
    if (path === '/im/conversations/21') return json(conversation);
    if (path.endsWith('/read-state')) return json({ conversationId: '21', readSequence: '0', latestVisibleSequence: '1', unreadCount: '7' });
    if (path.endsWith('/read')) return json('1');
    if (path.endsWith('/members')) return json([{ ...fixtures.member, conversationId: '21', principalId: '31', displayName: 'Alice' }]);
    if (path.endsWith('/dispatches')) return json([{ ...fixtures.dispatch, id: '65', state: 'ACTIVE', agentState: 'WAITING_APPROVAL' }]);
    if (path.endsWith('/deliveries')) return json([]);
    if (path.endsWith('/ag-ui/runs') && init?.method === 'POST') {
      sent.push(String(init.body));
      if (unknown) throw new TypeError('lost response');
      return agUiAccepted(init?.body, { ...fixtures.acceptance, state: 'QUEUED' });
    }
    if (path.endsWith('/messages')) return snapshot(await history());
    if (path === '/im/conversations/21/ag-ui/messages/100') return snapshot([row]);
    if (path === `/im/conversations/21/ag-ui/messages/${fixtures.acceptance.messageId}`) return snapshot([{ ...row, id: fixtures.acceptance.messageId, role: 'USER', senderId: '31', runId: null, sequenceNo: '2', content: { parts: [{ ...textContent.parts[0], text: JSON.parse(sent.at(-1)!).messages[0].content[0].text }] } }]);
    return new Response(JSON.stringify({ success: false, code: 'IM_PERMISSION_DENIED', message: 'denied' }), { status: 403 });
  }));
});
afterEach(() => { vi.unstubAllGlobals(); });
async function open() {
  render(<ImWorkbench userId="31" />);
  fireEvent.click(await screen.findByRole('button', { name: /打开会话/ }));
  await screen.findByRole('textbox', { name: '消息' }, { timeout: 5_000 });
}
describe('ordinary IM workbench', () => {
  it('opens a nonmodal detail sidebar beside messages and preserves the composer when it closes', async () => {
    await open();
    const composer = screen.getByRole('textbox', { name: '消息' });
    fireEvent.change(composer, { target: { value: '尚未发送' } });
    const details = screen.getByRole('button', { name: '会话详情' });
    expect(details).toHaveAttribute('aria-expanded', 'false');
    fireEvent.click(details);
    const sidebar = await screen.findByRole('complementary', { name: '会话管理与处理状态' });
    expect(screen.queryByRole('dialog', { name: '会话详情' })).not.toBeInTheDocument();
    expect(screen.getByRole('region', { name: '消息记录' })).toBeVisible();
    const close = within(sidebar).getByRole('button', { name: '收起会话详情' });
    expect(close).toHaveFocus();
    fireEvent.keyDown(close, { key: 'Escape' });
    expect(details).toHaveAttribute('aria-expanded', 'false');
    expect(details).toHaveFocus();
    expect(composer).toHaveValue('尚未发送');
  });

  it('retries a concurrent member snapshot once at the same cursor without replaying writes', async () => {
    const memberReads: string[] = [];
    extra = path => {
      if (!path.includes('/members?')) return undefined;
      memberReads.push(path);
      return memberReads.length === 1
        ? new Response(JSON.stringify({ success: false, code: 'IM_CONCURRENT_CHANGE', message: 'IM_CONCURRENT_CHANGE' }), { status: 409 })
        : json([{ ...fixtures.member, conversationId: '21', principalId: '31', displayName: 'Current member' }]);
    };
    await open();
    fireEvent.click(screen.getByRole('button', { name: '会话详情' }));
    expect(await screen.findByText('Current member')).toBeTruthy();
    expect(memberReads).toEqual(['/im/conversations/21/members?after=0&limit=20', '/im/conversations/21/members?after=0&limit=20']);
    expect(screen.queryByText(/IM_CONCURRENT_CHANGE/)).toBeNull();
    expect(sent).toEqual([]);
  });
  it('bounds member conflict retries and lets explicit refresh recover without clearing another read failure', async () => {
    let memberReads = 0; let recover = false;
    extra = path => {
      if (path.includes('/members?')) {
        memberReads++;
        return recover ? json([{ ...fixtures.member, displayName: 'Recovered member' }])
          : new Response(JSON.stringify({ success: false, code: 'IM_CONCURRENT_CHANGE', message: 'IM_CONCURRENT_CHANGE' }), { status: 409 });
      }
      if (recover && path.includes('/dispatches?')) return new Response(JSON.stringify({ success: false, message: '队列暂不可用' }), { status: 503, headers: { 'Content-Type': 'application/json' } });
      return undefined;
    };
    await open();
    await screen.findByText('成员状态刚刚发生变化，请刷新状态重新读取');
    expect(memberReads).toBe(2);
    recover = true;
    fireEvent.click(screen.getByRole('button', { name: '刷新状态' }));
    fireEvent.click(screen.getByRole('button', { name: '会话详情' }));
    expect(await screen.findByText('Recovered member')).toBeTruthy();
    expect(await screen.findByText('队列暂不可用')).toBeTruthy();
    expect(screen.queryByText('成员状态刚刚发生变化，请刷新状态重新读取')).toBeNull();
    expect(memberReads).toBe(3);
  });
  it.each([{ status: 409, code: 'IM_OTHER_CONFLICT' }, { status: 403, code: 'IM_MEMBERSHIP_REQUIRED' }])('does not swallow or retry member failure $code', async ({ status, code }) => {
    let memberReads = 0;
    extra = path => {
      if (!path.includes('/members?')) return undefined;
      memberReads++;
      return new Response(JSON.stringify({ success: false, code, message: '成员读取不可用' }), { status });
    };
    render(<ImWorkbench userId="31" />);
    fireEvent.click(await screen.findByRole('button', { name: /打开会话/ }));
    expect(await screen.findByText(`成员读取不可用 (${code})`)).toBeTruthy();
    expect(memberReads).toBe(1);
  });
  it('does not revive a late member conflict after scope replacement', async () => {
    let memberReads = 0; let finish!: (response: Response) => void;
    extra = path => {
      if (!path.includes('/members?')) return undefined;
      memberReads++;
      return new Promise<Response>(resolve => { finish = resolve; });
    };
    await open();
    await waitFor(() => expect(finish).toBeDefined());
    extra = path => path.startsWith('/im/conversations?') ? json([]) : undefined;
    await act(async () => { replaceAuthSession({ accessToken: 'replacement-scope', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); });
    await screen.findByText('暂无会话');
    await act(async () => { finish(new Response(JSON.stringify({ success: false, code: 'IM_CONCURRENT_CHANGE', message: 'IM_CONCURRENT_CHANGE' }), { status: 409 })); });
    expect(memberReads).toBe(1);
    expect(screen.queryByText(/IM_CONCURRENT_CHANGE/)).toBeNull();
  });
  it('keeps pending approval visible while member details are collapsed and followup composition stays available', async () => {
    await open();
    expect(await screen.findByText('有输入正在等待审批，可继续发送独立消息排队')).toBeTruthy();
    expect(screen.queryByRole('complementary', { name: '会话管理与处理状态' })).toBeNull();
    expect(screen.getByText('有输入正在等待审批，可继续发送独立消息排队')).toBeTruthy();
    expect(screen.getByRole('textbox', { name: '消息' })).toBeTruthy();
  });
  it('shows real unread state and members without administrative selector preflights', async () => {
    await open();
    fireEvent.click(screen.getByRole('button', { name: '会话详情' }));
    expect(await screen.findByText('Alice')).toBeTruthy();
    expect(screen.getAllByText(/未读 7/).length).toBeGreaterThan(0);
    expect(paths.some((path) => /users|member-candidates|channels\/native|routes|history/.test(path))).toBe(false);
  });
  it('allows rapid queued followups during approval, preserves unknown text and replays the exact request', async () => {
    await open(); unknown = true;
    fireEvent.change(screen.getByRole('textbox', { name: '消息' }), { target: { value: 'first private' } });
    fireEvent.click(screen.getByRole('button', { name: '发送' }));
    await screen.findByText('发送结果未知');
    expect(screen.getByText('first private')).toBeTruthy();
    unknown = false;
    fireEvent.change(screen.getByRole('textbox', { name: '消息' }), { target: { value: 'second followup' } });
    fireEvent.click(screen.getByRole('button', { name: '发送' }));
    await waitFor(() => expect(sent).toHaveLength(2));
    fireEvent.click(screen.getByRole('button', { name: '重试原请求' }));
    await waitFor(() => expect(sent).toHaveLength(3));
    expect(sent[2]).toBe(sent[0]);
    expect(JSON.parse(sent[1]).runId).not.toBe(JSON.parse(sent[0]).runId);
    expect(screen.queryByText('发送结果未知')).toBeNull();
  });
  it('waits past terminal and replaces provisional text with a canonical MESSAGE despite delayed initial history', async () => {
    let finish!: (value: unknown[]) => void; history = () => new Promise((resolve) => { finish = resolve; });
    await open(); await waitFor(() => expect(stream).toBeTruthy());
    act(() => event({ cursor: '1', kind: 'STREAM_DELTA', runId: '72', invocationId: '81', attemptNo: 1, text: 'provisional answer', lifecycle: 'ACTIVE' }));
    await screen.findByText('provisional answer');
    act(() => event({ cursor: '2', kind: 'RUN_TERMINAL', runId: '72', invocationId: null, text: null, lifecycle: null, state: 'SUCCEEDED' }));
    expect(await screen.findByText('回复正在同步')).toBeTruthy();
    act(() => event({ cursor: '3', kind: 'MESSAGE', referenceId: '100', runId: '72', invocationId: null, text: null, lifecycle: 'CANONICAL' }));
    await waitFor(() => expect(screen.queryByText('provisional answer')).toBeNull());
    await act(async () => { finish([{ ...row, draft: true }]); });
    expect(screen.getByText(/原文/)).toBeTruthy();
    expect(screen.queryByText('暂存，未发布')).toBeNull();
  });
  it('aborts streaming on close without cancelling a Run', async () => {
    await open(); await waitFor(() => expect(stream).toBeTruthy());
    fireEvent.click(screen.getByRole('button', { name: '返回会话列表' }));
    await waitFor(() => expect(screen.queryByRole('textbox', { name: '消息' })).toBeNull());
    expect(paths.some((path) => path.includes('/cancel'))).toBe(false);
  });
});

it('loads an ordinary read-only conversation in StrictMode without requiring a native-channel preflight', async () => {
  availability.canSend = false;
  render(<StrictMode><ImWorkbench userId="31" /></StrictMode>);
  fireEvent.click(await screen.findByRole('button', { name: /打开会话/ }));
  await screen.findByText(/原文/);
  expect(screen.queryByRole('textbox', { name: '消息' })).toBeNull();
  expect(paths.some((path) => path.includes('channels/native'))).toBe(false);
});
it('clears old content when membership is removed and refuses buffered old results after a session switch', async () => {
  await open(); await screen.findByText(/原文/);
  extra = (path) => path === '/im/conversations/21' ? new Response(JSON.stringify({ success: false, code: 'IM_MEMBERSHIP_REQUIRED', message: 'membership withdrawn' }), { status: 403 }) : undefined;
  act(() => event({ cursor: '10', kind: 'MODE', text: null, lifecycle: null }));
  await screen.findByText(/membership withdrawn/);
  expect(screen.queryByText(/原文/)).toBeNull();
  expect(screen.queryByRole('textbox', { name: '消息' })).toBeNull();
  extra = (path) => path.startsWith('/im/conversations?') ? json([]) : undefined;
  await act(async () => { replaceAuthSession({ accessToken: 'scope-b', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); });
  await screen.findByText('暂无会话');
  expect(screen.queryByText(/membership withdrawn/)).toBeNull();
});
it('reconnects after an accepted stream closes using the last applied heartbeat cursor', async () => {
  const cursors: string[] = [];
  extra = (path, init) => {
    if (!path.endsWith('/stream')) return undefined;
    cursors.push(new Headers(init?.headers).get('Last-Event-ID') ?? '');
    return new Response(new ReadableStream({ start(controller) { stream = controller; } }), { headers: { 'Content-Type': 'text/event-stream' } });
  };
  await open(); await waitFor(() => expect(stream).toBeTruthy());
  act(() => { stream?.enqueue(new TextEncoder().encode(agUiHeartbeat('9007199254740993'))); });
  await screen.findByText('实时连接');
  act(() => stream?.close());
  await waitFor(() => expect(cursors).toHaveLength(2), { timeout: 2500 });
  expect(cursors).toEqual(['0', '9007199254740993']);
  expect(paths.some((path) => path.includes('/cancel'))).toBe(false);
});

it('pages earlier history with exact sequence strings beyond JavaScript safe integers', async () => {
  history = async () => Array.from({ length: 20 }, (_, i) => ({ ...row, id: String(101 + i), sequenceNo: (BigInt('9007199254740993') + BigInt(i)).toString(), runId: null, content: { parts: [{ ...textContent.parts[0], text: `原文-${i}` }] } }));
  extra = (path) => path === '/im/conversations/21/ag-ui/messages?before=9007199254740993&limit=20' ? snapshot([{ ...row, id: '99', sequenceNo: '9007199254740992', content: { parts: [{ ...textContent.parts[0], text: 'next history page' }] } }]) : undefined;
  await open(); await screen.findByText('原文-0');
  fireEvent.click(screen.getByRole('button', { name: '加载更早消息' }));
  await screen.findByText('next history page');
  expect(paths).toContain('/im/conversations/21/ag-ui/messages?before=9007199254740993&limit=20');
  expect(paths).not.toContain('/im/conversations/21/ag-ui/messages?before=101&limit=20');
});

it('loads later native-channel choices by actual channel id and creates from the selected returned record', async () => {
  extra = (path, init) => {
    if (path === '/im/channels/native?after=0&limit=20') return json([{ ...fixtures.nativeChannel, id: '9007199254740993', name: 'First channel' }]);
    if (path === '/im/channels/native?after=9007199254740993&limit=20') return json([{ ...fixtures.nativeChannel, id: '9007199254740994', name: 'Later channel' }]);
    if (path === '/im/conversations' && init?.method === 'POST') { expect(JSON.parse(String(init.body))).toEqual({ channelId: '9007199254740994' }); return json(conversation); }
    return undefined;
  };
  render(<ImWorkbench userId="31" />);
  fireEvent.click(await screen.findByRole('button', { name: '新建会话' }));
  await openSelectOptions('渠道', /First channel/);
  fireEvent.click(screen.getByRole('button', { name: '加载更多渠道' }));
  await openSelectOptions('渠道', /Later channel/);
  await selectOption('渠道', /Later channel/);
  fireEvent.click(screen.getByRole('button', { name: '创建会话' }));
  await screen.findByRole('textbox', { name: '消息' });
  expect(paths).toContain('/im/channels/native?after=9007199254740993&limit=20');
});
it('shows cancellation requested separately from the later confirmed cancellation', async () => {
  let cancelled = false;
  extra = (path) => {
    if (path === '/im/conversations/21/dispatches/65/cancel') return json(null);
    if (path.startsWith('/im/conversations/21/dispatches?')) return json([{ ...fixtures.dispatch, id: '65', requestedBy: '31', state: cancelled ? 'CANCELLED' : 'ACTIVE', agentState: cancelled ? 'CANCELLED' : 'RUNNING' }]);
    return undefined;
  };
  render(<ImWorkbench userId="31" canCancel />);
  fireEvent.click(await screen.findByRole('button', { name: /打开会话/ }));
  fireEvent.click(await screen.findByRole('button', { name: '会话详情' }));
  fireEvent.click(await screen.findByRole('button', { name: '取消此输入' }));
  await screen.findByText('已请求取消，等待确认');
  expect(screen.queryByText(/输入 1 · 已取消/)).toBeNull();
  cancelled = true;
  fireEvent.click(screen.getByRole('button', { name: '刷新状态' }));
  await screen.findByText(/输入 1 · 已取消/);
  expect(screen.queryByText('已请求取消，等待确认')).toBeNull();
});
it('never repaints old private history after changing the auth session while its read is pending', async () => {
  let finish!: (value: unknown[]) => void;
  history = () => new Promise((resolve) => { finish = resolve; });
  await open();
  extra = (path) => path.startsWith('/im/conversations?') ? json([]) : undefined;
  await act(async () => { replaceAuthSession({ accessToken: 'new-scope', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); });
  await screen.findByText('暂无会话');
  await act(async () => { finish([{ ...row, content: { parts: [{ ...textContent.parts[0], text: 'old private delayed body' }] } }]); });
  expect(screen.queryByText('old private delayed body')).toBeNull();
  expect(screen.queryByRole('textbox', { name: '消息' })).toBeNull();
});

it('reauthorizes provisional text on heartbeat without moving the stream cursor or duplicating its text', async () => {
  const cursors: string[] = []; let withdrawn = false;
  history = async () => [];
  extra = (path, init) => {
    if (path.endsWith('/stream')) {
      cursors.push(new Headers(init?.headers).get('Last-Event-ID') ?? '');
      return new Response(new ReadableStream({ start(controller) { stream = controller; } }), { headers: { 'Content-Type': 'text/event-stream' } });
    }
    if (path === '/im/conversations/21/ag-ui/events?after=99&limit=1') return json(agUiReplay([{ ...fixtures.event, cursor: '100', runId: '72', invocationId: '81', attemptNo: 1, kind: 'STREAM_DELTA', lifecycle: withdrawn ? 'SOURCE_UNAVAILABLE' : 'ACTIVE', text: withdrawn ? null : 'cached provisional' }], '100'));
    return undefined;
  };
  await open(); await waitFor(() => expect(stream).toBeTruthy());
  act(() => event({ cursor: '100', kind: 'STREAM_DELTA', runId: '72', invocationId: '81', attemptNo: 1, text: 'cached provisional', lifecycle: 'ACTIVE' }));
  await screen.findByText('cached provisional');
  act(() => stream?.enqueue(new TextEncoder().encode(agUiHeartbeat('101'))));
  await waitFor(() => expect(paths).toContain('/im/conversations/21/ag-ui/events?after=99&limit=1'));
  expect(screen.getAllByText('cached provisional')).toHaveLength(1);
  act(() => stream?.close());
  await waitFor(() => expect(cursors).toHaveLength(2), { timeout: 2500 });
  expect(cursors).toEqual(['0', '101']);
  withdrawn = true;
  act(() => stream?.enqueue(new TextEncoder().encode(agUiHeartbeat('102'))));
  await screen.findByText('内容已撤回');
  expect(screen.queryByText('cached provisional')).toBeNull();
});
it('reads visible conversation history without built-in memory management or requests', async () => {
  await open();
  await screen.findByText(/原文/);
  expect(screen.queryByRole('button', { name: '提出记忆候选' })).not.toBeInTheDocument();
  expect(paths.some(path => path.includes('/knowledge/') || path.includes('/agent-evaluations/'))).toBe(false);
});
it('retries the same displayed read watermark through refresh after a network failure without resending messages', async () => {
  const reads: string[] = []; let confirmed = false; let finish!: (r: Response) => void;
  extra = (path, init) => {
    if (path.endsWith('/read')) { reads.push(String(init?.body)); return reads.length === 1 ? Promise.reject(new TypeError('offline')) : new Promise(resolve => { finish = resolve; }); }
    if (path.endsWith('/read-state')) return json({ conversationId: '21', readSequence: confirmed ? '1' : '0', latestVisibleSequence: '1', unreadCount: confirmed ? '0' : '7' });
    return undefined;
  };
  await open(); await screen.findByText('网络异常');
  fireEvent.click(screen.getByRole('button', { name: '刷新状态' }));
  await waitFor(() => expect(reads).toHaveLength(2));
  fireEvent.click(screen.getByRole('button', { name: '刷新状态' })); expect(reads).toHaveLength(2);
  confirmed = true; await act(async () => finish(json('1')));
  await screen.findByText('未读 0'); expect(screen.queryByText('网络异常')).toBeNull(); expect(reads[0]).toBe(reads[1]); expect(sent).toEqual([]);
});
it('does not clear a newer dispatch error when the read-watermark retry succeeds', async () => {
  let reads = 0; let finish!: (r: Response) => void; let failDispatch = false;
  extra = path => {
    if (path.endsWith('/read')) return ++reads === 1 ? Promise.reject(new TypeError('offline')) : new Promise(resolve => { finish = resolve; });
    if (path.includes('/dispatches?') && failDispatch) return new Response(JSON.stringify({ success: false, message: '队列暂不可用' }), { status: 503, headers: { 'Content-Type': 'application/json' } });
    return undefined;
  };
  await open(); await screen.findByText('网络异常'); failDispatch = true;
  fireEvent.click(screen.getByRole('button', { name: '刷新状态' })); await screen.findByText('队列暂不可用'); await waitFor(() => expect(finish).toBeDefined());
  await act(async () => finish(json('1'))); expect(screen.getByText('队列暂不可用')).toBeTruthy();
});
it('persists an unresolved native create before POST across empty refresh, remount and later denial without replacement', async () => {
  let listMode = 'initial'; let posts = 0; let savedBeforePost = false;
  extra = (path, init) => {
    if (path.startsWith('/im/channels/native?')) return json([fixtures.nativeChannel]);
    if (path === '/im/conversations' && init?.method === 'POST') {
      posts++; savedBeforePost = Array.from({ length: sessionStorage.length }, (_, i) => sessionStorage.getItem(sessionStorage.key(i)!) ?? '').some(value => value.includes('channelId') && value.includes(fixtures.nativeChannel.id));
      return Promise.reject(new TypeError('accepted but response lost'));
    }
    if (path.startsWith('/im/conversations?') && listMode !== 'initial') return listMode === 'denied' ? new Response(JSON.stringify({ success: false, message: '当前列表不可用', code: 'FORBIDDEN' }), { status: 403 }) : json([]);
    return undefined;
  };
  const view = render(<ImWorkbench userId="31" />);
  fireEvent.click(await screen.findByRole('button', { name: '新建会话' })); await openSelectOptions('渠道', 'Assistant · main');
  await selectOption('渠道', 'Assistant · main'); fireEvent.click(screen.getByRole('button', { name: '创建会话' }));
  await screen.findByText('网络异常'); expect(savedBeforePost).toBe(true);
  expect(within(screen.getByRole('dialog')).getByText('网络异常')).toBeVisible();
  expect(within(screen.getByRole('dialog')).getByText('原会话创建结果尚未确认')).toBeVisible();
  expect(screen.getByRole('button', { name: '创建会话' }).hasAttribute('disabled')).toBe(true);
  fireEvent.click(screen.getByRole('button', { name: '关闭新建' }));
  listMode = 'empty'; fireEvent.click(screen.getByRole('button', { name: '刷新会话列表' })); await screen.findByText('暂无会话');
  view.unmount(); render(<ImWorkbench userId="31" />); await screen.findByText(/原会话创建结果尚未确认/); expect(screen.getByRole('button', { name: '新建会话' }).hasAttribute('disabled')).toBe(true);
  listMode = 'denied'; fireEvent.click(screen.getByRole('button', { name: '刷新会话列表' })); await screen.findByText(/当前列表不可用/); expect(screen.getByText(/原会话创建结果尚未确认/)).toBeTruthy(); expect(posts).toBe(1);
  listMode = 'initial'; fireEvent.click(screen.getByRole('button', { name: '刷新会话列表' })); fireEvent.click(await screen.findByRole('button', { name: /打开会话/ })); await screen.findByRole('textbox', { name: '消息' });
  fireEvent.click(screen.getByRole('button', { name: '返回会话列表' })); await screen.findByText(/不代表原创建请求已被接受/); expect(posts).toBe(1);
  act(() => replaceAuthSession({ accessToken: 'replacement-scope', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' })); await waitFor(() => expect(screen.getByRole('button', { name: '新建会话' }).hasAttribute('disabled')).toBe(false)); expect(screen.queryByText(/原会话创建结果尚未确认/)).toBeNull();
});

it('refreshes actual unread counts for stable list IDs after a successful explicit refresh', async () => {
  let count = '7';
  extra = path => path.endsWith('/read-state') ? json({ conversationId: '21', readSequence: '0', latestVisibleSequence: '9', unreadCount: count }) : undefined;
  render(<ImWorkbench userId="31" />); await screen.findByLabelText('未读 7');
  count = '3'; fireEvent.click(screen.getByRole('button', { name: '刷新会话列表' }));
  await screen.findByLabelText('未读 3'); expect(screen.queryByLabelText('未读 7')).toBeNull();
});
it('recovers a list-card read-state failure on successful list refresh and clears its old error', async () => {
  let failed = true;
  extra = path => path.endsWith('/read-state') ? failed ? Promise.reject(new TypeError('offline')) : json({ conversationId: '21', readSequence: '9', latestVisibleSequence: '9', unreadCount: '0' }) : undefined;
  render(<ImWorkbench userId="31" />); await screen.findByText('网络异常');
  failed = false; fireEvent.click(screen.getByRole('button', { name: '刷新会话列表' }));
  await waitFor(() => expect(screen.queryByText('网络异常')).toBeNull());
  expect(screen.queryByLabelText(/未读/)).toBeNull();
});

it('guides a channel manager from empty native choices and refreshes newly configured channels', async () => {
  let configured = false;
  extra = (path) => {
    if (path === '/im/availability') return json({ ...availability, canManageChannels: true });
    if (path.startsWith('/im/channels/native?')) return json(configured ? [{ id: '91', name: 'New support', definitionId: '81', alias: 'main' }] : []);
  };
  render(<ImWorkbench userId="31" />);
  fireEvent.click(await screen.findByRole('button', { name: '新建会话' }));
  expect(await screen.findByRole('link', { name: '配置原生渠道' })).toHaveAttribute('href', '/platform/im/channels');
  configured = true;
  fireEvent.click(screen.getByRole('button', { name: '刷新渠道选项' }));
  expect(await openSelectOptions('渠道', 'New support · main')).toBeTruthy();
  expect(paths.filter(path => path === '/im/channels/native?after=0&limit=20')).toHaveLength(2);
});
it('explains missing channels to ordinary senders without exposing a management shortcut', async () => {
  extra = path => path.startsWith('/im/channels/native?') ? json([]) : undefined;
  render(<ImWorkbench userId="31" />);
  fireEvent.click(await screen.findByRole('button', { name: '新建会话' }));
  expect(await screen.findByText(/请联系管理员配置并启用原生渠道/)).toBeTruthy();
  expect(screen.queryByRole('link', { name: '配置原生渠道' })).toBeNull();
});
it('restarts channel pagination after a failed refresh clears the old choices', async () => {
  let reads = 0;
  extra = path => {
    if (!path.startsWith('/im/channels/native?')) return;
    reads++;
    if (reads === 2) return Promise.reject(new TypeError('network interrupted'));
    return json([{ id: '91', name: 'Support', definitionId: '81', alias: 'main' }]);
  };
  render(<ImWorkbench userId="31" />);
  fireEvent.click(await screen.findByRole('button', { name: '新建会话' }));
  await openSelectOptions('渠道', 'Support · main');
  fireEvent.click(screen.getByRole('button', { name: '刷新渠道选项' }));
  await screen.findByText('网络异常');
  fireEvent.click(screen.getByRole('button', { name: '加载更多渠道' }));
  await openSelectOptions('渠道', 'Support · main');
  expect(paths.filter(path => path.startsWith('/im/channels/native?')).at(-1)).toBe('/im/channels/native?after=0&limit=20');
});

it.each([false, true])('recovers failed history on reconnect while preserving an unrelated failure: %s', async (queueFails) => {
  let recover = false;
  extra = path => {
    if (queueFails && path.includes('/dispatches?')) return new Response(JSON.stringify({ success: false, message: '队列暂不可用' }), { status: 503, headers: { 'Content-Type': 'application/json' } });
    if (path.includes('/messages?') && !recover) return new Response(JSON.stringify({ success: false, message: '历史读取中断' }), { status: 503, headers: { 'Content-Type': 'application/json' } });
    return undefined;
  };
  await open(); await screen.findByText('历史读取中断');
  await waitFor(() => expect(stream).toBeTruthy());
  const firstStream = stream!;
  recover = true;
  act(() => firstStream.close());
  await waitFor(() => expect(stream).not.toBe(firstStream), { timeout: 2500 });
  act(() => { stream?.enqueue(new TextEncoder().encode(agUiHeartbeat('1'))); });
  expect(await screen.findByText(/原文/)).toBeTruthy();
  expect(screen.queryByText('历史读取中断')).toBeNull();
  if (queueFails) expect(await screen.findByText('队列暂不可用')).toBeTruthy();
  expect(sent).toEqual([]);
});

it('retries failed initial history without reconnecting the active stream', async () => {
  let recover = false;
  extra = path => path.includes('/messages?') && !recover
    ? new Response(JSON.stringify({ success: false, message: '历史读取中断' }), { status: 503 })
    : undefined;
  await open();
  await screen.findByText('历史读取中断');
  await waitFor(() => expect(stream).toBeTruthy());
  const originalStream = stream;

  recover = true;
  fireEvent.click(screen.getByRole('button', { name: '刷新状态' }));

  expect(await screen.findByText(/原文/)).toBeTruthy();
  expect(screen.queryByText('历史读取中断')).toBeNull();
  expect(stream).toBe(originalStream);
  expect(paths.filter(path => path.includes('/messages?'))).toEqual([
    '/im/conversations/21/ag-ui/messages?before=0&limit=20',
    '/im/conversations/21/ag-ui/messages?before=0&limit=20'
  ]);
  expect(sent).toEqual([]);
});

it('retries a failed message reference in place without replacing loaded history', async () => {
  let detailReads = 0;
  history = async () => [{ ...row, id: '101', sequenceNo: '2', content: { parts: [{ ...textContent.parts[0], text: 'newer history' }] } }];
  extra = path => {
    if (path === '/im/conversations/21/ag-ui/messages/100') {
      detailReads++;
      return detailReads === 1 ? new Response(JSON.stringify({ success: false, message: '旧消息读取失败' }), { status: 503 }) : snapshot([row]);
    }
    return undefined;
  };
  await open(); await screen.findByText('newer history');
  act(() => event({ cursor: '1', kind: 'MESSAGE', referenceId: '100', text: null }));
  await screen.findByText('旧消息读取失败');

  const originalStream = stream;
  fireEvent.click(screen.getByRole('button', { name: '刷新状态' }));

  expect(await screen.findByText(/原文/)).toBeTruthy();
  expect(screen.getByText('newer history')).toBeInTheDocument();
  expect(screen.queryByText('旧消息读取失败')).toBeNull();
  expect(detailReads).toBe(2);
  expect(stream).toBe(originalStream);
});

it('retries a failed message reference behind the history cursor after reconnect', async () => {
  let detailReads = 0;
  history = async () => [{ ...row, id: '101', sequenceNo: '2', content: { parts: [{ ...textContent.parts[0], text: 'newer history' }] } }];
  extra = path => {
    if (path.includes('/messages?after=2')) return snapshot([]);
    if (path === '/im/conversations/21/ag-ui/messages/100') {
      detailReads++;
      return detailReads === 1 ? new Response(JSON.stringify({ success: false, message: '旧消息读取失败' }), { status: 503, headers: { 'Content-Type': 'application/json' } }) : snapshot([row]);
    }
    return undefined;
  };
  await open(); await screen.findByText('newer history');
  act(() => event({ cursor: '1', kind: 'MESSAGE', referenceId: '100', text: null }));
  await screen.findByText('旧消息读取失败');
  const first = stream!; act(() => first.close());
  await waitFor(() => expect(stream).not.toBe(first), { timeout: 2500 });
  act(() => stream?.enqueue(new TextEncoder().encode(agUiHeartbeat('1'))));
  expect(await screen.findByText(/原文/)).toBeTruthy();
  expect(screen.queryByText('旧消息读取失败')).toBeNull();
  expect(detailReads).toBe(2);
});

it('replaces a stuck history read on reconnect and ignores its late response', async () => {
  let finish!: (response: Response) => void; let reads = 0; let firstSignal: AbortSignal | null | undefined;
  extra = (path, init) => {
    if (!path.includes('/messages?')) return undefined;
    reads++;
    if (reads === 1) { firstSignal = init?.signal; return new Promise(resolve => { finish = resolve; }); }
    return snapshot([row]);
  };
  await open(); await waitFor(() => expect(stream).toBeTruthy());
  const first = stream!; act(() => first.close());
  await waitFor(() => expect(stream).not.toBe(first), { timeout: 2500 });
  act(() => stream?.enqueue(new TextEncoder().encode(agUiHeartbeat('1'))));
  expect(await screen.findByText(/原文/)).toBeTruthy();
  expect(firstSignal?.aborted).toBe(true);
  await act(async () => { finish(snapshot([{ ...row, content: { parts: [{ ...textContent.parts[0], text: 'late obsolete history' }] } }])); });
  expect(screen.queryByText('late obsolete history')).toBeNull();
  expect(reads).toBe(2);
});


it('keeps the conversation list alongside chat and opens management only on demand', async () => {
  await open();
  const list = screen.getByRole('complementary', { name: '会话列表' });
  expect(within(list).getByRole('button', { name: /打开会话/ })).toHaveAttribute('aria-pressed', 'true');
  expect(screen.queryByRole('complementary', { name: '会话管理与处理状态' })).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: '会话详情' }));
  expect(await screen.findByRole('complementary', { name: '会话管理与处理状态' })).toBeTruthy();
});

it('preserves the unsubmitted conversation draft when returning to the list and reopening', async () => {
  await open();
  fireEvent.change(screen.getByRole('textbox', { name: '消息' }), { target: { value: '尚未发送的草稿' } });
  fireEvent.click(screen.getByRole('button', { name: '返回会话列表' }));
  fireEvent.click(await screen.findByRole('button', { name: /打开会话/ }));
  expect(await screen.findByRole('textbox', { name: '消息' })).toHaveValue('尚未发送的草稿');
  expect(sent).toEqual([]);
});

it('clears unsubmitted text drafts when the authenticated session changes', async () => {
  await open();
  fireEvent.change(screen.getByRole('textbox', { name: '消息' }), { target: { value: '原身份的私密草稿' } });
  await act(async () => { replaceAuthSession({ accessToken: 'replacement-scope', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); });
  fireEvent.click(await screen.findByRole('button', { name: /打开会话/ }));
  expect(await screen.findByRole('textbox', { name: '消息' })).toHaveValue('');
  expect(sent).toEqual([]);
});

it('updates the persistent list badge after the chat confirms its read watermark', async () => {
  let confirmed = false;
  extra = (path) => {
    if (path.endsWith('/read')) { confirmed = true; return json('1'); }
    if (path.endsWith('/read-state')) return json({ conversationId: '21', readSequence: confirmed ? '1' : '0', latestVisibleSequence: '1', unreadCount: confirmed ? '0' : '7' });
  };
  render(<ImWorkbench userId="31" />);
  await screen.findByLabelText('未读 7');
  fireEvent.click(screen.getByRole('button', { name: /打开会话/ }));
  await screen.findByText('未读 0');
  expect(within(screen.getByRole('complementary', { name: '会话列表' })).queryByLabelText('未读 7')).toBeNull();
});

it('preserves the latest draft across permission revalidation without reviving sent text', async () => {
  await open();
  const revalidateVisibility = async () => {
    Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'hidden' });
    act(() => { document.dispatchEvent(new Event('visibilitychange')); });
    await waitFor(() => expect(screen.queryByRole('textbox', { name: '消息' })).toBeNull());
    Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'visible' });
    act(() => { document.dispatchEvent(new Event('visibilitychange')); });
    return screen.findByRole('textbox', { name: '消息' });
  };
  try {
    fireEvent.change(screen.getByRole('textbox', { name: '消息' }), { target: { value: '最新未发送文字' } });
    expect(await revalidateVisibility()).toHaveValue('最新未发送文字');
    fireEvent.click(screen.getByRole('button', { name: '返回会话列表' }));
    fireEvent.click(await screen.findByRole('button', { name: /打开会话/ }));
    await screen.findByRole('textbox', { name: '消息' });
    fireEvent.click(screen.getByRole('button', { name: '发送' }));
    await waitFor(() => expect(sent).toHaveLength(1));
    expect(await revalidateVisibility()).toHaveValue('');
    expect(sent).toHaveLength(1);
  } finally {
    delete (document as unknown as { visibilityState?: string }).visibilityState;
  }
});

it('reflects the selected conversation mode and processing state in its list item', async () => {
  extra = path => path === '/im/conversations/21' ? json({ ...conversation, mode: 'HUMAN', handlerId: '31', activeDispatchId: '65' }) : undefined;
  await open();
  const list = within(screen.getByRole('complementary', { name: '会话列表' }));
  expect(await list.findByText('人工接管')).toBeTruthy();
  expect(list.getByText('处理中')).toBeTruthy();
});

it('moves mobile keyboard focus into the selected conversation and back to its list item', async () => {
  const matchMedia = window.matchMedia;
  const media = vi.spyOn(window, 'matchMedia').mockImplementation(query => ({
    ...matchMedia(query), matches: query === '(max-width: 767px)' || query === '(max-width: 1023px)'
  }));
  try {
    render(<ImWorkbench userId="31" />);
    const user = userEvent.setup();
    const choice = await screen.findByRole('button', { name: '打开会话 · 21' });
    choice.focus();
    await user.keyboard('{Enter}');
    const back = await screen.findByRole('button', { name: '返回会话列表' });
    expect(back).toHaveFocus();

    await user.keyboard('{Enter}');
    expect(await screen.findByRole('button', { name: '打开会话 · 21' })).toHaveFocus();
    expect(screen.queryByRole('textbox', { name: '消息' })).not.toBeInTheDocument();
  } finally {
    media.mockRestore();
  }
});

it('navigates the conversation list by keyboard without sending and focuses the composer with Alt M', async () => {
  extra = path => path.startsWith('/im/conversations?') ? json([conversation, { ...conversation, id: '22' }]) : path === '/im/conversations/22' ? json({ ...conversation, id: '22' }) : undefined;
  render(<ImWorkbench userId="31" />);
  const first = await screen.findByRole('button', { name: '打开会话 · 21' });
  const last = await screen.findByRole('button', { name: '打开会话 · 22' });
  first.focus(); fireEvent.keyDown(first, { key: 'ArrowDown' });
  expect(last).toHaveFocus();
  expect(last).toHaveAttribute('aria-pressed', 'true');
  fireEvent.keyDown(last, { key: 'Home' });
  expect(first).toHaveFocus();
  const input = await screen.findByRole('textbox', { name: '消息' });
  fireEvent.keyDown(first, { key: 'µ', code: 'KeyM', altKey: true });
  expect(input).toHaveFocus();
  fireEvent.change(input, { target: { value: '保留正在编辑的文字' } });
  fireEvent.keyDown(input, { key: 'ArrowDown' });
  expect(first).toHaveAttribute('aria-pressed', 'true');
  const back = screen.getByRole('button', { name: '返回会话列表' });
  back.focus();
  await userEvent.setup().keyboard('{Enter}');
  expect(first).toHaveFocus();
  expect(sent).toEqual([]);
});

it('shows keyboard help and closes it with Escape', async () => {
  render(<ImWorkbench userId="31" />);
  const help = await screen.findByRole('button', { name: '快捷键说明' });
  fireEvent.click(help);
  await waitFor(() => expect(screen.getByText('列表首个 / 末个已加载会话')).toBeVisible());
  fireEvent.keyDown(help, { key: 'Escape' });
  await waitFor(() => expect(help).toHaveAttribute('aria-expanded', 'false'));
  expect(sent).toEqual([]);
});

it('streams readable answer text in a chat bubble and replaces it only with the canonical message', async () => {
  history = async () => [];
  await open(); await waitFor(() => expect(stream).toBeTruthy());
  act(() => event({ cursor: '1', kind: 'STREAM_DELTA', runId: '72', invocationId: '81', attemptNo: 1, text: '{"answer":"你好，', lifecycle: 'ACTIVE' }));
  const bubble = await screen.findByRole('article', { name: 'Agent 回复预览' });
  expect(within(bubble).getByText('你好，')).toBeTruthy();
  expect(bubble).not.toHaveTextContent('answer');
  expect(within(bubble).queryByRole('button', { name: '回复此消息' })).toBeNull();
  act(() => event({ cursor: '2', kind: 'STREAM_DELTA', runId: '72', invocationId: '81', attemptNo: 1, text: '**世界**"}', lifecycle: 'ACTIVE' }));
  expect(await within(bubble).findByText('世界')).toHaveProperty('tagName', 'STRONG');
  act(() => event({ cursor: '3', kind: 'MESSAGE', referenceId: '100', runId: '72', invocationId: null, text: null, lifecycle: 'CANONICAL' }));
  await screen.findByText(/原文/);
  expect(screen.queryByRole('article', { name: 'Agent 回复预览' })).toBeNull();
});

it('tracks response progress under its input instead of keeping the acceptance queue banner', async () => {
  let state = 'QUEUED';
  history = async () => [{ ...row, role: 'USER', runId: null, senderId: '31' }];
  extra = path => path.includes('/dispatches?') ? json([{ ...fixtures.dispatch, id: '65', messageId: '100', runId: '72', state, agentState: state === 'ACTIVE' ? 'RUNNING' : state === 'COMPLETE' ? 'SUCCEEDED' : null }]) : undefined;
  await open();
  const inputMessage = await screen.findByRole('article', { name: 'Alice的消息' });
  expect(await within(inputMessage).findByText('排队中')).toBeTruthy();
  state = 'ACTIVE'; fireEvent.click(screen.getByRole('button', { name: '刷新状态' }));
  expect(await within(inputMessage).findByText('Agent 正在回复')).toBeTruthy();
  expect(within(inputMessage).queryByText('排队中')).toBeNull();
  state = 'COMPLETE'; fireEvent.click(screen.getByRole('button', { name: '刷新状态' }));
  await waitFor(() => expect(within(inputMessage).queryByText('Agent 正在回复')).toBeNull());
  fireEvent.change(screen.getByRole('textbox', { name: '消息' }), { target: { value: '下一条' } });
  fireEvent.click(screen.getByRole('button', { name: '发送' }));
  await waitFor(() => expect(sent).toHaveLength(1));
  await waitFor(() => expect(screen.queryByText('正在提交')).toBeNull());
  expect(screen.queryByText('消息已接收：排队中')).toBeNull();
});

it('keeps a newly accepted dispatch beyond the first queue page current across refreshes', async () => {
  const laterId = '9007199254740994'; let state = 'QUEUED'; let agentState: string | null = null;
  const inputRow = { ...row, id: '101', role: 'USER', runId: null, senderId: '31', content: { ...textContent, parts: [{ ...textContent.parts[0], text: '长会话新消息' }] } };
  history = async () => [];
  extra = (path, init) => {
    if (path === '/im/conversations/21/dispatches?after=0&limit=20') return json(Array.from({ length: 20 }, (_, i) => ({ ...fixtures.dispatch, id: String(100 + i), messageId: String(200 + i), state: 'COMPLETE', agentState: 'SUCCEEDED' })));
    if (path === '/im/conversations/21/dispatches?after=9007199254740993&limit=1') return json([{ ...fixtures.dispatch, id: laterId, messageId: '101', runId: '72', state, agentState }]);
    if (path === '/im/conversations/21/ag-ui/runs?follow=false' && init?.method === 'POST') return agUiAccepted(init?.body, { ...fixtures.acceptance, messageId: '101', dispatchId: laterId, state: 'QUEUED' });
    if (path === '/im/conversations/21/ag-ui/messages/101') return snapshot([inputRow]);
    return undefined;
  };
  await open();
  fireEvent.change(screen.getByRole('textbox', { name: '消息' }), { target: { value: '长会话新消息' } });
  fireEvent.click(screen.getByRole('button', { name: '发送' }));
  const input = await screen.findByRole('article', { name: 'Alice的消息' });
  expect(await within(input).findByText('排队中')).toBeTruthy();
  state = 'ACTIVE'; agentState = 'RUNNING';
  fireEvent.click(screen.getByRole('button', { name: '刷新状态' }));
  expect(await within(input).findByText('Agent 正在回复')).toBeTruthy();
  state = 'COMPLETE'; agentState = 'FAILED';
  fireEvent.click(screen.getByRole('button', { name: '刷新状态' }));
  expect(await within(input).findByText('处理失败，请查看会话详情')).toBeTruthy();
  expect(within(input).queryByText('排队中')).toBeNull();
  expect(paths).toContain('/im/conversations/21/dispatches?after=9007199254740993&limit=1');
});

it('rechecks loaded later queue pages and drops targeted progress when its authorized row disappears', async () => {
  let visible = true; let failed = false;
  const later = { ...fixtures.dispatch, id: '120', messageId: '100', runId: '72', requestedBy: '31', state: 'ACTIVE', agentState: 'RUNNING' };
  history = async () => [{ ...row, role: 'USER', runId: null, senderId: '31' }];
  extra = path => {
    if (path === '/im/conversations/21') return json({ ...conversation, activeDispatchId: visible ? '120' : null });
    if (path === '/im/conversations/21/dispatches?after=0&limit=20') return json(Array.from({ length: 20 }, (_, i) => ({ ...fixtures.dispatch, id: String(100 + i), messageId: String(200 + i), state: 'COMPLETE', agentState: 'SUCCEEDED' })));
    if (path === '/im/conversations/21/dispatches?after=119&limit=1' || path === '/im/conversations/21/dispatches?after=119&limit=20') return json(visible ? [{ ...later, state: failed ? 'COMPLETE' : 'ACTIVE', agentState: failed ? 'FAILED' : 'RUNNING' }] : []);
    return undefined;
  };
  await open();
  const input = await screen.findByRole('article', { name: 'Alice的消息' });
  expect(await within(input).findByText('Agent 正在回复')).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: '会话详情' }));
  fireEvent.click(await screen.findByRole('button', { name: '加载更多队列输入' }));
  await waitFor(() => expect(paths).toContain('/im/conversations/21/dispatches?after=119&limit=20'));
  failed = true; fireEvent.click(screen.getByRole('button', { name: '刷新状态' }));
  expect(await within(input).findByText('处理失败，请查看会话详情')).toBeTruthy();
  visible = false; fireEvent.click(screen.getByRole('button', { name: '刷新状态' }));
  await waitFor(() => expect(within(input).queryByText('处理失败，请查看会话详情')).toBeNull());
});

it('shows one stable initial placeholder until sender names are ready, without flashing an empty list', async () => {
  let finishMembers!: (value: Response) => void;
  extra = path => path.includes('/members?') ? new Promise<Response>(resolve => { finishMembers = resolve; }) : undefined;
  history = async () => [{ ...row, role: 'USER', senderId: '31' }];
  await open(); await waitFor(() => expect(finishMembers).toBeDefined());
  const timeline = screen.getByRole('region', { name: '消息记录' });
  expect(within(timeline).queryByText(/原文/)).toBeNull();
  expect(within(timeline).queryByText('暂无可见消息')).toBeNull();
  expect(within(timeline).queryByRole('button', { name: '加载更早消息' })).toBeNull();
  expect(within(timeline).getByRole('status', { name: '加载会话消息' })).toBeTruthy();
  await act(async () => { finishMembers(json([{ ...fixtures.member, principalId: '31', displayName: 'Alice' }])); });
  expect(await within(timeline).findByRole('article', { name: 'Alice的消息' })).toHaveTextContent('原文');
  expect(within(timeline).queryByRole('status', { name: '加载会话消息' })).toBeNull();
});

it('keeps existing messages visible when loading another history page', async () => {
  history = async () => Array.from({ length: 20 }, (_, i) => ({ ...row, id: String(200 + i), sequenceNo: String(21 + i), runId: null, content: { parts: [{ ...textContent.parts[0], text: `history-${i}` }] } }));
  await open(); await screen.findByText('history-0');
  let finish!: (value: unknown[]) => void;
  history = () => new Promise(resolve => { finish = resolve; });
  const timeline = screen.getByRole('region', { name: '消息记录' });
  fireEvent.click(within(timeline).getByRole('button', { name: '加载更早消息' }));
  await waitFor(() => expect(finish).toBeDefined());
  expect(within(timeline).getByText('history-0')).toBeTruthy();
  expect(within(timeline).queryByText('加载消息中')).toBeNull();
  expect(within(timeline).queryByRole('status', { name: '加载会话消息' })).toBeNull();
  await act(async () => { finish([]); });
});

it('does not indefinitely hide authorized messages behind a stalled optional sender-name request', async () => {
  extra = path => path.includes('/members?') ? new Promise<Response>(() => {}) : undefined;
  history = async () => [{ ...row, role: 'USER', senderId: '31' }];
  await open();
  const timeline = screen.getByRole('region', { name: '消息记录' });
  expect(await within(timeline).findByText(/原文/, {}, { timeout: 1500 })).toBeTruthy();
  expect(within(timeline).queryByRole('status', { name: '加载会话消息' })).toBeNull();
});


it('opens the latest window, ignores older replay, and pages backwards without moving the forward cursor', async () => {
  const page = (start: number, count: number) => Array.from({ length: count }, (_, i) => ({ ...row, id: String(1000 + start + i), sequenceNo: String(start + i), runId: null, content: { parts: [{ ...row.content!.parts[0], text: `window-${start + i}` }] } }));
  extra = path => {
    if (path === '/im/conversations/21/ag-ui/messages?before=0&limit=20') return snapshot(page(31, 20));
    if (path === '/im/conversations/21/ag-ui/messages?before=31&limit=20') return snapshot(page(11, 20));
    if (path === '/im/conversations/21/ag-ui/messages?before=11&limit=20') return snapshot(page(1, 10));
    if (path === '/im/conversations/21/ag-ui/messages/1051') return snapshot(page(51, 1));
    return undefined;
  };
  await open();
  expect(await screen.findByText('window-50')).toBeTruthy();
  expect(screen.queryByText('window-1')).toBeNull();
  act(() => event({ cursor: '1', kind: 'MESSAGE', referenceId: '1001', sequence: '1', runId: null, text: null, lifecycle: null }));
  act(() => event({ cursor: '2', kind: 'MESSAGE', referenceId: '1051', sequence: '51', runId: null, text: null, lifecycle: null }));
  expect(await screen.findByText('window-51')).toBeTruthy();
  expect(paths).not.toContain('/im/conversations/21/ag-ui/messages/1001');
  fireEvent.click(screen.getByRole('button', { name: '加载更早消息' }));
  expect(await screen.findByText('window-11')).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: '加载更早消息' }));
  expect(await screen.findByText('window-1')).toBeTruthy();
  expect(screen.queryByRole('button', { name: '加载更早消息' })).toBeNull();
  expect(screen.getAllByRole('article')).toHaveLength(51);
  expect(paths).not.toContain('/im/conversations/21/ag-ui/messages?after=0&limit=20');
});


it('waits for the latest window before applying early replay and does not rehydrate old messages', async () => {
  let finish!: (rows: unknown[]) => void;
  history = () => new Promise(resolve => { finish = resolve; });
  extra = path => path === '/im/conversations/21/ag-ui/messages/101' ? snapshot([{ ...row, id: '101', sequenceNo: '51', runId: null, content: { parts: [{ ...textContent.parts[0], text: 'fresh live' }] } }]) : undefined;
  await open(); await waitFor(() => expect(stream).toBeTruthy());
  act(() => event({ cursor: '1', kind: 'MESSAGE', referenceId: '1000', sequence: '1', runId: null, text: null, lifecycle: null }));
  act(() => event({ cursor: '2', kind: 'MESSAGE', referenceId: '101', sequence: '51', runId: null, text: null, lifecycle: null }));
  await act(async () => finish([{ ...row, sequenceNo: '50' }]));
  expect(await screen.findByText('fresh live')).toBeTruthy();
  expect(paths).not.toContain('/im/conversations/21/ag-ui/messages/1000');
  expect(screen.getAllByRole('article')).toHaveLength(2);
});

it('catches up all forward pages after reconnect without consuming older history', async () => {
  const batch = (start: number, count: number) => Array.from({ length: count }, (_, i) => ({ ...row, id: String(2000 + start + i), sequenceNo: String(start + i), runId: null, content: { parts: [{ ...textContent.parts[0], text: `catchup-${start + i}` }] } }));
  history = async () => batch(31, 20);
  extra = path => {
    if (path === '/im/conversations/21/ag-ui/messages?after=50&limit=20') return snapshot(batch(51, 20));
    if (path === '/im/conversations/21/ag-ui/messages?after=70&limit=20') return snapshot(batch(71, 3));
    if (path === '/im/conversations/21/ag-ui/messages?before=31&limit=20') return snapshot(batch(11, 20));
    return undefined;
  };
  await open(); await screen.findByText('catchup-50');
  const original = stream;
  act(() => stream?.close());
  await waitFor(() => expect(stream).not.toBe(original), { timeout: 2500 });
  act(() => stream?.enqueue(new TextEncoder().encode(agUiHeartbeat('100'))));
  expect(await screen.findByText('catchup-73')).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: '加载更早消息' }));
  expect(await screen.findByText('catchup-11')).toBeTruthy();
  expect(screen.getAllByRole('article')).toHaveLength(63);
});


it('keeps an in-flight older page independent of stream recovery and releases its loading state', async () => {
  const batch = (start: number) => Array.from({ length: 20 }, (_, i) => ({ ...row, id: String(3000 + start + i), sequenceNo: String(start + i), runId: null, content: { parts: [{ ...textContent.parts[0], text: `parallel-${start + i}` }] } }));
  let finish!: (response: Response) => void;
  extra = path => {
    if (path === '/im/conversations/21/ag-ui/messages?before=0&limit=20') return snapshot(batch(31));
    if (path === '/im/conversations/21/ag-ui/messages?before=31&limit=20') return new Promise(resolve => { finish = resolve; });
    if (path === '/im/conversations/21/ag-ui/messages?after=50&limit=20') return snapshot([]);
    if (path === '/im/conversations/21/ag-ui/messages?before=11&limit=20') return snapshot([]);
    return undefined;
  };
  await open(); await screen.findByText('parallel-50');
  fireEvent.click(screen.getByRole('button', { name: '加载更早消息' }));
  await waitFor(() => expect(finish).toBeDefined());
  const original = stream; act(() => stream?.close());
  await waitFor(() => expect(stream).not.toBe(original), { timeout: 2500 });
  act(() => stream?.enqueue(new TextEncoder().encode(agUiHeartbeat('100'))));
  await waitFor(() => expect(paths).toContain('/im/conversations/21/ag-ui/messages?after=50&limit=20'));
  await act(async () => finish(snapshot(batch(11))));
  expect(await screen.findByText('parallel-11')).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: '加载更早消息' }));
  await waitFor(() => expect(paths).toContain('/im/conversations/21/ag-ui/messages?before=11&limit=20'));
  expect(screen.queryByRole('button', { name: '加载更早消息' })).toBeNull();
});

it('clears privileged history on transfer even if the read-state request hangs', async () => {
  let transferred = false;
  history = async () => [{ ...row, draft: true, content: { parts: [{ ...textContent.parts[0], text: 'held private' }] } }];
  extra = path => {
    if (path === '/im/conversations/21') return json({ ...conversation, mode: 'HUMAN', handlerId: transferred ? '99' : '31' });
    if (transferred && path.endsWith('/read-state')) return new Promise<Response>(() => {});
    return undefined;
  };
  await open(); await screen.findByText('held private');
  transferred = true; history = async () => [];
  act(() => event({ cursor: '100', kind: 'MODE', state: 'HUMAN', authority: 'HUMAN:99', text: null, lifecycle: null }));
  await waitFor(() => expect(screen.queryByText('held private')).toBeNull());
});


it('keeps loaded history and its DOM during same-handler HUMAN mode replay', async () => {
  extra = path => path === '/im/conversations/21' ? json({ ...conversation, mode: 'HUMAN', handlerId: '31' }) : undefined;
  await open(); const body = await screen.findByText(/原文/);
  const reads = paths.filter(path => path.includes('/messages?')).length;
  act(() => event({ cursor: '100', kind: 'MODE', state: 'HUMAN', authority: 'HUMAN:31', text: null, lifecycle: null }));
  await waitFor(() => expect(paths.filter(path => path === '/im/conversations/21').length).toBeGreaterThan(1));
  expect(screen.getByText(/原文/)).toBe(body);
  expect(paths.filter(path => path.includes('/messages?'))).toHaveLength(reads);
});

it('revalidates all scanned operations pages in bounded batches and restores refresh when the assignment vanished', async () => {
  const rows = Array.from({ length: 103 }, (_, index) => ({
    ...conversation, id: String(9007199254740993n + BigInt(index)),
    mode: 'HUMAN', handlerId: index === 102 ? '31' : '32'
  }));
  const reads: [string, number][] = [];
  extra = path => {
    if (path === '/im/availability') return json({ ...availability, canReadDiagnostics: true });
    if (!path.startsWith('/im/conversations?')) return;
    const search = new URL(path, 'http://localhost').searchParams;
    const after = search.get('after')!;
    const limit = Number(search.get('limit'));
    reads.push([after, limit]);
    const from = after === '0' ? 0 : rows.findIndex(item => item.id === after) + 1;
    return json(rows.slice(from, from + limit));
  };
  render(<ImWorkbench userId="31" operationsOnly />);
  const list = await screen.findByRole('complementary', { name: '会话列表' });
  const more = await screen.findByRole('button', { name: '加载更多会话' });
  for (let page = 1; page < 6; page++) {
    fireEvent.click(more);
    await waitFor(() => expect(list).toHaveAttribute('aria-busy', 'false'));
  }
  const choice = await screen.findByRole('button', { name: '打开会话 · ' + rows[102].id.slice(-6) });
  fireEvent.click(choice);
  const back = await screen.findByRole('button', { name: '返回运营会话选择' });
  rows[102].handlerId = '32';
  reads.length = 0;
  fireEvent.click(back);
  await waitFor(() => expect(reads).toEqual([['0', 100], [rows[99].id, 3]]));
  await waitFor(() => expect(screen.queryByRole('button', { name: /打开会话 ·/ })).toBeNull());
  expect(screen.getByRole('button', { name: '刷新会话列表' })).toHaveFocus();
});

it('never substitutes a later conversation when the created one is no longer visible on return', async () => {
  const prefix = Array.from({ length: 20 }, (_, index) => ({ ...conversation, id: String(index + 1) }));
  extra = (path, init) => {
    if (path.startsWith('/im/channels/native?')) return json([fixtures.nativeChannel]);
    if (path === '/im/conversations' && init?.method === 'POST') return json(conversation);
    if (path === '/im/conversations?after=20&limit=1') return json([{ ...conversation, id: '22' }]);
    if (path.startsWith('/im/conversations?')) return json(prefix);
  };
  render(<ImWorkbench userId="31" />);
  const list = await screen.findByRole('complementary', { name: '会话列表' });
  await screen.findByRole('button', { name: '打开会话 · 20' });
  fireEvent.click(screen.getByRole('button', { name: '新建会话' }));
  await openSelectOptions('渠道', 'Assistant · main');
  await selectOption('渠道', 'Assistant · main');
  fireEvent.click(screen.getByRole('button', { name: '创建会话' }));
  fireEvent.click(await screen.findByRole('button', { name: '返回会话列表' }));
  await waitFor(() => expect(list).toHaveAttribute('aria-busy', 'false'));
  expect(paths).toContain('/im/conversations?after=20&limit=1');
  expect(within(list).getAllByRole('button', { name: /打开会话 · / })).toHaveLength(20);
  expect(within(list).queryByRole('button', { name: /打开会话 · 2[12]/ })).toBeNull();
  expect(screen.getByRole('button', { name: '刷新会话列表' })).toHaveFocus();
});
