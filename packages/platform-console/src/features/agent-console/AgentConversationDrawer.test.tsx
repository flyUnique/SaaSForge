import { App as AntdApp } from 'antd';
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '../../shared/api/httpClient';
import { clearAuthSession, replaceAuthSession } from '../../shared/api/authSessionStorage';
import { AgentConversationDrawer } from './AgentConversationDrawer';
import { rememberAgentSend } from './agentSendConfirmation';

const api = vi.hoisted(() => ({ createAgentThreadRun: vi.fn(), getAgentThreadRunReceipt: vi.fn(), cancelAgentRun: vi.fn(),
  getAgentConversation: vi.fn(), streamAgentConversation: vi.fn(), getAgentApprovalPreview: vi.fn(), approveAgentApproval: vi.fn() }));
vi.mock('../../shared/api/agentApi', () => api);
const conversationAccess = { executionPurpose: 'PRODUCTION' as const, assistantSourceUnavailable: false, approvalReadAllowed: true };
const approvalPreview = {
  detail: { approval: { status: 'PENDING', expiresAt: '2099-01-01T00:00:00Z' }, decisions: [] },
  capabilityCode: 'support.example', capabilityVersion: '1', arguments: { name: '待审参数' },
  argumentsAvailable: true, canDecide: true
};
function message(id: string, sequence: string, role = 'ASSISTANT') {
  return { messageId: id, threadId: '30', runId: role === 'USER' ? undefined : '60', messageSequence: sequence, role, safeSummary: '摘要', contentAvailable: true };
}
function setup() {
  api.getAgentThreadRunReceipt.mockResolvedValue(null);
  api.getAgentConversation.mockResolvedValue(snapshot());
  api.streamAgentConversation.mockImplementation((_id, _event, options) => {
    options.onOpen();
    return new Promise(() => {});
  });
}
function snapshot(status = 'SUCCEEDED', changes = {}) {
  const run = { runId: '60', inputMessageId: '41', status, finalMessageId: status === 'SUCCEEDED' ? '42' : undefined,
    safeErrorCode: status === 'SUCCEEDED' ? 'AGENT_RUN_SUCCEEDED' : undefined, approvalIds: [] };
  return { head: { threadId: '30', lastMessageSequence: '2', cursor: status, latestRun: run, ...conversationAccess }, runs: [run],
    messages: [
      { ...message('42', '2'), content: { desc: '模型最终回答' } },
      { ...message('41', '1', 'USER'), content: { text: '先前问题' } }
    ], assistantContentUnavailable: false, ...changes };
}
function show(onUpdated = vi.fn()) {
  return render(<AntdApp><AgentConversationDrawer open threadId="30" canRun canCancel onClose={vi.fn()} onUpdated={onUpdated} /></AntdApp>);
}
describe('AgentConversationDrawer', () => {
  afterEach(() => { cleanup(); clearAuthSession(); sessionStorage.clear(); vi.resetAllMocks(); });

  it('lets the keyboard skip past existing run links to continue writing without navigating', async () => {
    setup();
    show();
    await screen.findByText('先前问题');
    const location = window.location.href;
    const skip = screen.getByRole('link', { name: '跳到输入框' });
    const input = screen.getByLabelText('继续输入');
    expect(skip).toHaveAttribute('href', '#' + input.id);
    skip.focus();
    fireEvent.click(skip);
    expect(input).toHaveFocus();
    expect(window.location.href).toBe(location);
    expect(api.createAgentThreadRun).not.toHaveBeenCalled();
  });

  it('does not offer a keyboard shortcut to a read-only conversation', async () => {
    setup();
    render(<AntdApp><AgentConversationDrawer open threadId="30" canRun={false} canCancel={false} onClose={vi.fn()} /></AntdApp>);
    await screen.findByText('先前问题');
    expect(screen.getByLabelText('继续输入')).toBeDisabled();
    expect(screen.queryByRole('link', { name: '跳到输入框' })).not.toBeInTheDocument();
  });

  it('opens a keyboard-accessible history area and jumps back to the latest turn without losing the draft', async () => {
    setup();
    show();
    await screen.findByText('先前问题');
    const region = screen.getByRole('region', { name: '对话记录' });
    const input = screen.getByLabelText('继续输入');
    fireEvent.change(input, { target: { value: '保留此处的输入' } });
    Object.defineProperties(region, { scrollHeight: { value: 1200 }, clientHeight: { value: 350 } });
    fireEvent.scroll(region, { target: { scrollTop: 50 } });

    const latest = screen.getByRole('button', { name: '跳到最新消息' });
    expect(latest).toHaveAttribute('aria-controls', region.id);
    latest.focus();
    fireEvent.click(latest);
    expect(region).toHaveFocus();
    expect(region.scrollTop).toBeGreaterThanOrEqual(850);
    expect(screen.queryByRole('button', { name: '跳到最新消息' })).not.toBeInTheDocument();
    expect(input).toHaveValue('保留此处的输入');
    expect(api.createAgentThreadRun).not.toHaveBeenCalled();
  });

  it('keeps focus in history when its last page replaces the older messages button', async () => {
    setup();
    api.getAgentConversation.mockResolvedValueOnce(snapshot('SUCCEEDED', {
      messages: [message('42', '2')], nextBeforeSequenceExclusive: '2'
    }));
    show();
    const older = await screen.findByRole('button', { name: '加载更早消息' });
    older.focus();
    fireEvent.click(older);
    await screen.findByText('先前问题');
    expect(screen.queryByRole('button', { name: '加载更早消息' })).not.toBeInTheDocument();
    expect(screen.getByRole('region', { name: '对话记录' })).toHaveFocus();
  });

  it('keeps the older-page error through a current refresh and retries only the failed cursor', async () => {
    setup();
    const latest = (text: string) => snapshot('SUCCEEDED', {
      messages: [{ ...message('42', '2'), content: { text } }], nextBeforeSequenceExclusive: '2'
    });
    api.getAgentConversation.mockResolvedValueOnce(latest('当前回答'))
      .mockRejectedValueOnce(new Error('旧消息暂时无法读取'))
      .mockResolvedValueOnce(latest('回答已刷新'));
    show();
    const input = screen.getByLabelText('继续输入');
    fireEvent.change(input, { target: { value: '还有一个问题' } });
    fireEvent.click(await screen.findByRole('button', { name: '加载更早消息' }));
    await screen.findByText('旧消息暂时无法读取');
    fireEvent.click(screen.getByRole('button', { name: '刷新对话' }));
    await screen.findByText('回答已刷新');
    expect(screen.getByText('旧消息暂时无法读取')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '重新加载更早消息' }));
    await screen.findByText('先前问题');
    expect(screen.queryByText('旧消息暂时无法读取')).not.toBeInTheDocument();
    expect(input).toHaveValue('还有一个问题');
    expect(api.getAgentConversation.mock.calls.map(([, query]) => query.beforeSequence))
      .toEqual([undefined, '2', undefined, '2']);
    expect(api.createAgentThreadRun).not.toHaveBeenCalled();
  });

  it('clears older-page errors and cached replies if read access is revoked on retry', async () => {
    setup();
    api.getAgentConversation.mockResolvedValueOnce(snapshot('SUCCEEDED', {
      messages: [{ ...message('42', '2'), content: { text: '仅授权可见' } }], nextBeforeSequenceExclusive: '2'
    })).mockRejectedValueOnce(new Error('旧消息暂时无法读取'))
      .mockRejectedValueOnce(new ApiError('permission', '历史读取范围已撤销', 403, 'AUTH_FORBIDDEN'));
    show();
    await screen.findByText('仅授权可见');
    fireEvent.click(screen.getByRole('button', { name: '加载更早消息' }));
    await screen.findByText('旧消息暂时无法读取');
    fireEvent.click(screen.getByRole('button', { name: /加载更早消息/ }));
    await screen.findByText('历史读取范围已撤销');
    expect(screen.queryByText('仅授权可见')).not.toBeInTheDocument();
    expect(screen.queryByText('旧消息暂时无法读取')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /加载更早消息/ })).not.toBeInTheDocument();
  });

  it('blocks a different thread’s pending input, then rechecks the replacement without posting', async () => {
    setup();
    const { version } = replaceAuthSession({ accessToken: 'fixture-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const storage = `saasforge.agent.pending-send:${version}:thread:30`;
    sessionStorage.setItem(storage, JSON.stringify({ key: 'other', text: '不得在这个会话展示', threadId: '31' }));
    render(<AntdApp><AgentConversationDrawer open threadId="30" canRun canCancel={false} onClose={vi.fn()} /></AntdApp>);
    fireEvent.click(await screen.findByRole('button', { name: '检查核对记录' }));
    expect(screen.queryByDisplayValue('不得在这个会话展示')).toBeNull();
    expect(screen.getByLabelText('继续输入')).toBeDisabled();
    expect(api.getAgentThreadRunReceipt).not.toHaveBeenCalled();
    const original = JSON.stringify({ key: 'original', threadId: '30', text: '保留的第一条消息' });
    sessionStorage.setItem(storage, original);
    fireEvent.click(await screen.findByRole('button', { name: '仅清除损坏记录' }));
    await screen.findByDisplayValue('保留的第一条消息');
    await waitFor(() => expect(api.getAgentThreadRunReceipt).toHaveBeenCalledWith('30', 'original'));
    expect(sessionStorage.getItem(storage)).toBe(original);
    expect(api.createAgentThreadRun).not.toHaveBeenCalled();
  });
  it('returns focus to the message when the damaged send has been cleared', async () => {
    setup();
    const { version } = replaceAuthSession({ accessToken: 'fixture-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    sessionStorage.setItem(`saasforge.agent.pending-send:${version}:thread:30`, '{');
    show();
    fireEvent.click(await screen.findByRole('button', { name: '检查核对记录' }));
    fireEvent.click(await screen.findByRole('button', { name: '仅清除损坏记录' }));
    await waitFor(() => expect(screen.getByLabelText('继续输入')).toHaveFocus());
    expect(api.createAgentThreadRun).not.toHaveBeenCalled();
  });

  it('drops unsent input when the authenticated session changes on the same thread', async () => {
    setup();
    const session = { accessToken: 'fixture-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' };
    replaceAuthSession(session);
    show();
    await screen.findByText('模型最终回答');
    fireEvent.change(screen.getByLabelText('继续输入'), { target: { value: '上一位用户的未发内容' } });
    act(() => { replaceAuthSession({ ...session, sessionId: '9002' }); });
    await waitFor(() => expect(api.getAgentConversation).toHaveBeenCalledTimes(2));
    expect(screen.getByLabelText('继续输入')).toHaveValue('');
    expect(screen.getByRole('button', { name: '继续对话' })).toBeDisabled();
    expect(api.createAgentThreadRun).not.toHaveBeenCalled();
  });

  it('keeps a later operation when a previous receipt returns after the record has changed', async () => {
    setup();
    const { version } = replaceAuthSession({ accessToken: 'fixture-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const storage = `saasforge.agent.pending-send:${version}:thread:30`;
    const intent = rememberAgentSend('thread:30', { text: '旧请求', threadId: '30' });
    let accept!: (value: unknown) => void;
    api.getAgentThreadRunReceipt.mockReturnValueOnce(new Promise(resolve => { accept = resolve; }));
    const onUpdated = vi.fn();
    show(onUpdated);
    await waitFor(() => expect(api.getAgentThreadRunReceipt).toHaveBeenCalledWith('30', intent.key));
    const changed = JSON.stringify({ threadId: '30', key: 'new-key', text: '其他待核对消息' });
    sessionStorage.setItem(storage, changed);
    await act(async () => { accept({ threadId: '30', runId: '61', status: 'QUEUED' }); });
    expect(onUpdated).toHaveBeenCalledOnce();
    expect(sessionStorage.getItem(storage)).toBe(changed);
    await screen.findByDisplayValue('其他待核对消息');
    expect(api.createAgentThreadRun).not.toHaveBeenCalled();
  });

  it('allows rereading unavailable session storage without discarding a pending request or posting', async () => {
    setup();
    replaceAuthSession({ accessToken: 'fixture-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const intent = rememberAgentSend('thread:30', { text: '存储恢复后的消息', threadId: '30' });
    const read = sessionStorage.getItem.bind(sessionStorage);
    const denied = vi.spyOn(sessionStorage, 'getItem').mockImplementation(key => {
      if (key.startsWith('saasforge.agent.pending-send:')) throw new DOMException('denied', 'SecurityError');
      return read(key);
    });
    try {
      show();
      fireEvent.click(await screen.findByRole('button', { name: '检查核对记录' }));
      expect(screen.queryByRole('button', { name: '仅清除损坏记录' })).toBeNull();
      expect(api.getAgentThreadRunReceipt).not.toHaveBeenCalled();
    } finally { denied.mockRestore(); }
    fireEvent.click(await screen.findByRole('button', { name: '重新读取' }));
    await screen.findByDisplayValue('存储恢复后的消息');
    expect(api.getAgentThreadRunReceipt).toHaveBeenCalledWith('30', intent.key);
    expect(api.createAgentThreadRun).not.toHaveBeenCalled();
  });

  it('associates failed and active runs with their inputs and gates the approval and Trace actions', async () => {
    setup();
    const previous = { runId: '60', inputMessageId: '41', status: 'FAILED', safeErrorCode: 'MODEL_FAILED', approvalIds: [] };
    const latest = { runId: '61', inputMessageId: '43', status: 'WAITING_APPROVAL', approvalIds: ['71'] };
    const head = { threadId: '30', lastMessageSequence: '2', cursor: 'latest', latestRun: latest, ...conversationAccess };
    api.getAgentConversation.mockResolvedValue({
      head,
      runs: [latest, previous],
      messages: [
        { ...message('43', '2', 'USER'), content: { text: '最新问题' } },
        { ...message('41', '1', 'USER'), content: { text: '旧轮问题' } }
      ]
    });
    const trace = vi.fn();
    const props = { open: true, threadId: '30', canRun: true, canCancel: true, onClose: vi.fn(), onTrace: trace };
    const view = render(<AntdApp><AgentConversationDrawer {...props} /></AntdApp>);
    const oldTurn = within(await screen.findByRole('region', { name: '运行 60' }));
    expect(oldTurn.getByText('旧轮问题')).toBeInTheDocument();
    expect(oldTurn.getByText('运行未能完成：MODEL_FAILED')).toBeInTheDocument();
    const opener = oldTurn.getByRole('button', { name: '查看运行轨迹 60' });
    fireEvent.click(opener);
    expect(trace).toHaveBeenCalledWith('60', opener);
    const newTurn = within(screen.getByRole('region', { name: '运行 61' }));
    expect(newTurn.getByText('最新问题')).toBeInTheDocument();
    expect(newTurn.getByText('等待审批')).toBeInTheDocument();
    expect(newTurn.queryByRole('button', { name: '查看待审批 71' })).not.toBeInTheDocument();
    api.getAgentApprovalPreview.mockResolvedValue(approvalPreview);
    view.rerender(<AntdApp><AgentConversationDrawer {...props} canReadApproval canDecide={false} /></AntdApp>);
    fireEvent.click(newTurn.getByRole('button', { name: '查看待审批 71' }));
    await waitFor(() => expect(api.getAgentApprovalPreview).toHaveBeenCalledWith('71'));
    expect(await screen.findByText('当前账号没有审批权限。')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '批准执行' })).toBeDisabled();
    api.getAgentConversation.mockImplementation(() => new Promise(() => {}));
    const publish = api.streamAgentConversation.mock.calls[0][1];
    await act(async () => publish({
      type: 'conversation', head: { ...head, lastMessageSequence: '3', cursor: 'revoked', approvalReadAllowed: false }
    }));
    expect(screen.queryByText('support.example · v1')).not.toBeInTheDocument();
    expect(newTurn.queryByRole('button', { name: '查看待审批 71' })).not.toBeInTheDocument();
  });
  it('keeps the exact approval decision attempt when the turn stops waiting before the response arrives', async () => {
    setup();
    const waiting = snapshot('WAITING_APPROVAL');
    const latestRun = { ...waiting.head.latestRun, approvalIds: ['71'] };
    const head = { ...waiting.head, latestRun, assistantSourceUnavailable: true };
    api.getAgentConversation.mockResolvedValue({ ...waiting, head, runs: [latestRun] });
    api.getAgentApprovalPreview.mockResolvedValue(approvalPreview);
    let rejectResponse!: (cause: Error) => void;
    api.approveAgentApproval.mockImplementationOnce(() => new Promise((_resolve, reject) => { rejectResponse = reject; }))
      .mockResolvedValue({ detail: { ...approvalPreview.detail, approval: { status: 'APPROVED' } } });
    render(<AntdApp><AgentConversationDrawer open threadId="30" canRun canCancel canReadApproval canDecide onClose={vi.fn()} /></AntdApp>);
    fireEvent.click(await screen.findByRole('button', { name: '查看待审批 71' }));
    await screen.findByText('待审参数', { exact: false });
    fireEvent.change(screen.getByLabelText('审批原因'), { target: { value: '已核对范围' } });
    fireEvent.click(screen.getByRole('button', { name: '批准执行' }));
    const resumed = { ...latestRun, status: 'RUNNING', approvalIds: [] };
    const resumedHead = { ...head, latestRun: resumed, cursor: 'resumed' };
    api.getAgentConversation.mockResolvedValue({ ...waiting, head: resumedHead, runs: [resumed] });
    const publish = api.streamAgentConversation.mock.calls[0][1];
    await act(async () => publish({ type: 'conversation', head: resumedHead }));
    expect(screen.queryByRole('button', { name: '查看待审批 71' })).not.toBeInTheDocument();
    expect(screen.getByRole('dialog', { name: '审批操作' })).toBeVisible();
    await act(async () => rejectResponse(new Error('审批响应中断')));
    expect(await screen.findByText('审批响应中断')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '拒绝执行' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: '批准执行' }));
    await screen.findByText('审批决定已提交');
    expect(api.approveAgentApproval.mock.calls).toHaveLength(2);
    expect(api.approveAgentApproval.mock.calls[1]).toEqual(api.approveAgentApproval.mock.calls[0]);
  });
  it('shows preview history without offering a production continuation', async () => {
    setup();
    const preview = snapshot();
    api.getAgentConversation.mockResolvedValue({ ...preview, head: { ...preview.head, executionPurpose: 'PREVIEW' } });
    show();
    expect(await screen.findByText('模型最终回答')).toBeInTheDocument();
    expect(screen.getByText('请在 Studio 预览中继续此会话。')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '继续对话' })).not.toBeInTheDocument();
    expect(api.createAgentThreadRun).not.toHaveBeenCalled();
  });

  it('confirms a persisted send receipt with run permission even when history is unreadable', async () => {
    setup();
    replaceAuthSession({ accessToken: 'fixture-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const intent = rememberAgentSend('thread:30', { text: '待确认输入', threadId: '30' });
    api.getAgentThreadRunReceipt.mockResolvedValue({ threadId: '30', runId: '61', messageSequence: '3', status: 'QUEUED' });
    render(<AntdApp><AgentConversationDrawer open threadId="30" canRun canRead={false} canCancel={false} onClose={() => {}} /></AntdApp>);

    expect(await screen.findByText('消息已提交')).toBeVisible();
    expect(screen.getByText('当前账号没有读取会话的权限')).toBeVisible();
    expect(api.getAgentThreadRunReceipt).toHaveBeenCalledWith('30', intent.key);
    expect(api.getAgentConversation).not.toHaveBeenCalled();
    expect(api.createAgentThreadRun).not.toHaveBeenCalled();
    expect(screen.queryByText('待确认输入')).not.toBeInTheDocument();
  });

  it.each([false, true])('can retry a persisted send that never reached the server with unavailable history (canRead=%s)', async (canRead) => {
    setup();
    replaceAuthSession({ accessToken: 'fixture-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const intent = rememberAgentSend('thread:30', { text: '按原键重试的输入', threadId: '30' });
    if (canRead) api.getAgentConversation.mockRejectedValue(new ApiError('permission', '历史读取范围已撤销', 403, 'AUTH_FORBIDDEN'));
    api.createAgentThreadRun.mockResolvedValue({ threadId: '30', runId: '61', messageSequence: '3', status: 'QUEUED' });
    render(<AntdApp><AgentConversationDrawer open threadId="30" canRun canRead={canRead} canCancel={false} onClose={() => {}} /></AntdApp>);
    if (canRead) await screen.findByText('历史读取范围已撤销');
    else expect(screen.queryByText('按原键重试的输入')).not.toBeInTheDocument();
    await waitFor(() => expect(api.getAgentThreadRunReceipt).toHaveBeenCalledWith('30', intent.key));
    const check = await screen.findByRole('button', { name: '核对消息结果' });
    await waitFor(() => expect(check).toBeEnabled());
    fireEvent.click(check);
    await waitFor(() => expect(api.getAgentThreadRunReceipt).toHaveBeenCalledTimes(2));
    expect(await screen.findByText(/暂未查到消息回执/)).toBeVisible();
    expect(api.createAgentThreadRun).not.toHaveBeenCalled();
    if (!canRead) expect(screen.queryByDisplayValue('按原键重试的输入')).not.toBeInTheDocument();
    fireEvent.click(await screen.findByRole('button', { name: '重试原消息' }));
    await waitFor(() => expect(api.createAgentThreadRun).toHaveBeenCalledWith('30', {
      idempotencyKey: intent.key, content: { text: '按原键重试的输入' }
    }));
    expect(api.getAgentThreadRunReceipt).toHaveBeenCalledTimes(3);
  });
  it.each(['same', 'new', 'removed'])('does not retry a replaced request after an empty lookup (%s key)', async key => {
    setup();
    const { version } = replaceAuthSession({ accessToken: 'fixture-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const storage = `saasforge.agent.pending-send:${version}:thread:30`;
    const original = rememberAgentSend('thread:30', { text: '旧请求', threadId: '30' });
    const changed = JSON.stringify({ ...original, text: '另一次提交', key: key === 'same' ? original.key : 'other-key' });
    show();
    await screen.findByText(/暂未查到消息回执/);
    api.getAgentThreadRunReceipt.mockImplementationOnce(async () => {
      if (key === 'removed') sessionStorage.removeItem(storage);
      else sessionStorage.setItem(storage, changed);
      return null;
    });
    fireEvent.click(await screen.findByRole('button', { name: '重试原消息' }));
    await screen.findByText(/消息核对记录已变化/);
    expect(sessionStorage.getItem(storage)).toBe(key === 'removed' ? null : changed);
    expect(api.createAgentThreadRun).not.toHaveBeenCalled();
  });

  it('checks again before posting if history becomes active during a retry', async () => {
    setup();
    replaceAuthSession({ accessToken: 'fixture-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    rememberAgentSend('thread:30', { text: '原消息', threadId: '30' });
    show();
    await screen.findByText(/暂未查到消息回执/);
    let resolve!: (value: null) => void;
    api.getAgentThreadRunReceipt.mockReturnValueOnce(new Promise(done => { resolve = done; }));
    const retry = await screen.findByRole('button', { name: '重试原消息' });
    fireEvent.click(retry);
    expect(retry).toHaveAttribute('aria-busy', 'true');
    expect(retry).toHaveAccessibleName('重试原消息');
    expect(screen.getByRole('button', { name: '核对消息结果' })).toHaveAttribute('aria-disabled', 'true');
    api.getAgentConversation.mockResolvedValue(snapshot('RUNNING'));
    fireEvent.click(screen.getByRole('button', { name: '刷新对话' }));
    await screen.findByRole('button', { name: '取消运行' });
    await act(async () => { resolve(null); });
    await screen.findByText(/当前只能查询消息回执/);
    expect(screen.queryByRole('button', { name: '重试原消息' })).not.toBeInTheDocument();
    expect(api.createAgentThreadRun).not.toHaveBeenCalled();
    expect(screen.getByLabelText('继续输入')).toHaveValue('原消息');
  });

  it.each([true, false])('keeps keyboard focus through receipt errors, then follows the user on acceptance (stay=%s)', async stay => {
    setup();
    const user = userEvent.setup();
    replaceAuthSession({ accessToken: 'fixture-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    rememberAgentSend('thread:30', { text: '原消息', threadId: '30' });
    let finishInitialCheck!: (receipt: null) => void;
    api.getAgentThreadRunReceipt.mockReturnValueOnce(new Promise(resolve => { finishInitialCheck = resolve; }));
    show();
    const check = await screen.findByRole('button', { name: '核对消息结果', busy: true });
    await act(async () => { finishInitialCheck(null); });
    expect(screen.getByText(/暂未查到消息回执/)).toBeInTheDocument();
    expect(check).toHaveAttribute('aria-disabled', 'false');
    api.getAgentThreadRunReceipt.mockRejectedValueOnce(new Error('回执请求超时'));
    check.focus();
    await user.keyboard('{Enter}');
    await screen.findByText('回执请求超时');
    expect(check).toHaveFocus();
    let accept!: (receipt: unknown) => void;
    api.getAgentThreadRunReceipt.mockReturnValueOnce(new Promise(resolve => { accept = resolve; }));
    const refresh = screen.getByRole('button', { name: '刷新对话' });
    await user.keyboard('{Enter}');
    expect(check).toHaveAttribute('aria-busy', 'true');
    if (!stay) refresh.focus();
    await act(async () => { accept({ threadId: '30', runId: '61', status: 'QUEUED' }); });
    await waitFor(() => expect(check).not.toBeInTheDocument());
    expect(stay ? screen.getByLabelText('继续输入') : refresh).toHaveFocus();
    expect(api.getAgentThreadRunReceipt).toHaveBeenCalledTimes(3);
    expect(api.createAgentThreadRun).not.toHaveBeenCalled();
  });

  it('lets an active conversation check a pending result but never offers a retry', async () => {
    setup();
    replaceAuthSession({ accessToken: 'fixture-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const intent = rememberAgentSend('thread:30', { text: '原消息', threadId: '30' });
    api.getAgentConversation.mockResolvedValue(snapshot('RUNNING'));
    const onUpdated = vi.fn();
    show(onUpdated);
    await screen.findByRole('button', { name: '取消运行' });
    await screen.findByText(/暂未查到消息回执/);
    expect(screen.queryByRole('button', { name: '重试原消息' })).not.toBeInTheDocument();
    api.getAgentThreadRunReceipt.mockResolvedValue({ threadId: '30', runId: '61', status: 'QUEUED' });
    fireEvent.click(screen.getByRole('button', { name: '核对消息结果' }));
    await waitFor(() => expect(onUpdated).toHaveBeenCalledOnce());
    expect(api.getAgentThreadRunReceipt).toHaveBeenLastCalledWith('30', intent.key);
    expect(api.createAgentThreadRun).not.toHaveBeenCalled();
  });
  it('renders final output, loads earlier messages by cursor, and continues the existing thread', async () => {
    setup();
    api.getAgentConversation.mockResolvedValueOnce(snapshot('SUCCEEDED', { nextBeforeSequenceExclusive: '1' }))
      .mockResolvedValueOnce(snapshot('SUCCEEDED', { messages: [], runs: [] }));
    api.createAgentThreadRun.mockResolvedValue({ threadId: '30', runId: '61', status: 'QUEUED' });
    show();
    expect(await screen.findByText('模型最终回答')).toBeInTheDocument();
    expect(screen.getByText('已完成')).toBeInTheDocument();
    expect(screen.queryByText('运行未能完成：AGENT_RUN_SUCCEEDED')).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '加载更早消息' }));
    await waitFor(() => expect(api.getAgentConversation).toHaveBeenCalledWith('30', { beforeSequence: '1', limit: 20 }, expect.any(AbortSignal)));
    fireEvent.change(screen.getByLabelText('继续输入'), { target: { value: '补充要求' } });
    await waitFor(() => expect(screen.getByRole('button', { name: '继续对话' })).not.toBeDisabled());
    fireEvent.click(screen.getByRole('button', { name: '继续对话' }));
    await waitFor(() => expect(api.createAgentThreadRun).toHaveBeenCalledWith('30', expect.objectContaining({ content: { text: '补充要求' } })));
  });
  it('uses the authoritative latest run when user messages lack run IDs and an old run hint is supplied', async () => {
    setup();
    const latestRun = { runId: '61', inputMessageId: '43', status: 'RUNNING', phase: 'TOOL', approvalIds: [] };
    api.getAgentConversation.mockResolvedValue(snapshot('RUNNING', {
      head: { threadId: '30', lastMessageSequence: '3', cursor: 'tool', latestRun, ...conversationAccess },
      messages: [{ ...message('43', '3', 'USER'), content: { text: '当前轮输入' } }], runs: [latestRun]
    }));
    api.cancelAgentRun.mockResolvedValue(undefined);
    render(<AntdApp><AgentConversationDrawer open threadId="30" initialRunId="60" canRun canCancel onClose={vi.fn()} /></AntdApp>);
    expect(await screen.findByText('执行中')).toBeInTheDocument();
    expect(within(screen.getByRole('region', { name: '运行 61' })).getByText('执行工具')).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText('继续输入'), { target: { value: '下一轮' } });
    expect(screen.getByRole('button', { name: '继续对话' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: '取消运行' }));
    await waitFor(() => expect(api.cancelAgentRun).toHaveBeenCalledWith('61', expect.any(String)));
  });

  it('retains the same message idempotency key through network failure and does not resubmit when refresh fails', async () => {
    setup();
    api.createAgentThreadRun.mockRejectedValueOnce(new Error('网络异常')).mockResolvedValue({ threadId: '30', runId: '61', status: 'QUEUED' });
    const onUpdated = vi.fn().mockRejectedValue(new Error('刷新失败'));
    show(onUpdated);
    await screen.findByText('模型最终回答');
    fireEvent.change(screen.getByLabelText('继续输入'), { target: { value: '同一轮消息' } });
    await waitFor(() => expect(screen.getByRole('button', { name: '继续对话' })).not.toBeDisabled());
    fireEvent.click(screen.getByRole('button', { name: '继续对话' }));
    await screen.findByText('网络异常');
    fireEvent.click(screen.getByRole('button', { name: '核对消息结果' }));
    await screen.findByText(/暂未查到消息回执/);
    expect(api.createAgentThreadRun).toHaveBeenCalledOnce();
    fireEvent.click(screen.getByRole('button', { name: '重试原消息' }));
    await screen.findByText(/消息已提交，但列表刷新失败/);
    expect(api.createAgentThreadRun.mock.calls[1]).toEqual(api.createAgentThreadRun.mock.calls[0]);
    expect(api.createAgentThreadRun).toHaveBeenCalledTimes(2);
    expect(screen.getByLabelText('继续输入')).toHaveValue('');
  });
  it('recovers an accepted message by its original key after reloading without posting again', async () => {
    replaceAuthSession({ accessToken: 'fixture-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    setup();
    api.createAgentThreadRun.mockRejectedValueOnce(new Error('响应中断'));
    const first = show();
    await waitFor(() => expect(screen.getByLabelText('继续输入')).toBeEnabled());
    fireEvent.change(screen.getByLabelText('继续输入'), { target: { value: '核对这条消息' } });
    await waitFor(() => expect(screen.getByRole('button', { name: '继续对话' })).toBeEnabled());
    fireEvent.click(screen.getByRole('button', { name: '继续对话' }));
    await screen.findByText('响应中断');
    const key = api.createAgentThreadRun.mock.calls[0][1].idempotencyKey;
    first.unmount();
    api.getAgentThreadRunReceipt.mockResolvedValue({ threadId: '30', runId: '61', status: 'QUEUED' });
    const updated = vi.fn();
    show(updated);
    await waitFor(() => expect(api.getAgentThreadRunReceipt).toHaveBeenCalledWith('30', key));
    await waitFor(() => expect(updated).toHaveBeenCalledTimes(1));
    expect(api.createAgentThreadRun).toHaveBeenCalledTimes(1);
    expect(screen.getByLabelText('继续输入')).toHaveValue('');
  });

  it('allows editing and uses a new key after the server explicitly rejects the submission', async () => {
    setup();
    api.createAgentThreadRun
      .mockRejectedValueOnce(new ApiError('validation', '请输入有效内容', 400, 'BAD_REQUEST'))
      .mockResolvedValue({ threadId: '30', runId: '61', status: 'QUEUED' });
    show();
    await screen.findByText('模型最终回答');
    const field = screen.getByLabelText('继续输入');
    fireEvent.change(field, { target: { value: '原输入' } });
    const submit = screen.getByRole('button', { name: '继续对话' });
    await waitFor(() => expect(submit).toBeEnabled());
    fireEvent.click(submit);
    await screen.findByText('请输入有效内容');
    await waitFor(() => expect(screen.getByLabelText('继续输入')).toBeEnabled());
    expect(screen.getByLabelText('继续输入')).toHaveValue('原输入');
    fireEvent.change(screen.getByLabelText('继续输入'), { target: { value: '修改后的输入' } });
    fireEvent.click(screen.getByRole('button', { name: '继续对话' }));
    await waitFor(() => expect(api.createAgentThreadRun).toHaveBeenCalledTimes(2));
    expect(api.createAgentThreadRun.mock.calls[1][1]).toMatchObject({ content: { text: '修改后的输入' } });
    expect(api.createAgentThreadRun.mock.calls[1][1].idempotencyKey).not.toBe(api.createAgentThreadRun.mock.calls[0][1].idempotencyKey);
  });

  it('offers a fresh thread when the server blocks continuation after cancelling an executing run', async () => {
    setup();
    api.getAgentConversation.mockResolvedValue(snapshot('RUNNING'));
    api.cancelAgentRun.mockImplementation(async () => {
      const cancelled = snapshot('CANCELLED');
      api.getAgentConversation.mockResolvedValue({ ...cancelled,
        head: { ...cancelled.head, continuationBlockCode: 'AGENT_SESSION_EXECUTION_BLOCKED' } });
    });
    const startNew = vi.fn();
    render(<AntdApp><AgentConversationDrawer open threadId="30" canRun canCancel onClose={vi.fn()} onStartNew={startNew} /></AntdApp>);
    fireEvent.click(await screen.findByRole('button', { name: '取消运行' }));
    const fresh = await screen.findByRole('button', { name: '新建会话' });
    expect(screen.getByRole('button', { name: '继续对话' })).toBeDisabled();
    fireEvent.click(fresh);
    expect(startNew).toHaveBeenCalledTimes(1);
    expect(api.createAgentThreadRun).not.toHaveBeenCalled();
  });

  it('keeps earlier messages while refreshing the current conversation', async () => {
    setup();
    api.getAgentConversation.mockImplementation((_id: string, query: { beforeSequence?: string }) => {
      if (query.beforeSequence) return Promise.resolve(snapshot('SUCCEEDED', {
        messages: [{ ...message('40', '1', 'USER'), content: { text: '更早的问题' } }]
      }));
      return Promise.resolve(snapshot('SUCCEEDED', {
        messages: [{ ...message('42', '2'), content: { text: '模型最终回答' } }], nextBeforeSequenceExclusive: '2'
      }));
    });
    show();
    await screen.findByText('模型最终回答');
    await waitFor(() => expect(screen.getByRole('button', { name: '刷新对话' })).not.toBeDisabled());
    fireEvent.click(screen.getByRole('button', { name: '加载更早消息' }));
    await screen.findByText('更早的问题');
    fireEvent.click(screen.getByRole('button', { name: '刷新对话' }));
    await waitFor(() => expect(api.getAgentConversation).toHaveBeenCalledTimes(4));
    expect(screen.getByText('更早的问题')).toBeInTheDocument();
    expect(screen.getByText('模型最终回答')).toBeInTheDocument();
  });

  it('ignores old message content after switching threads', async () => {
    setup();
    let resolveOld!: (value: unknown) => void;
    api.getAgentConversation.mockImplementation((id: string) => id === '30'
      ? new Promise((resolve) => { resolveOld = resolve; }) : Promise.resolve({
        head: { threadId: '31', lastMessageSequence: '0', cursor: 'empty', ...conversationAccess }, messages: [], runs: []
      }));
    const view = show();
    await waitFor(() => expect(api.getAgentConversation).toHaveBeenCalled());
    view.rerender(<AntdApp><AgentConversationDrawer open threadId="31" canRun canCancel onClose={vi.fn()} /></AntdApp>);
    resolveOld(snapshot());
    await screen.findByText('暂无消息');
    expect(screen.queryByText('模型最终回答')).not.toBeInTheDocument();
  });
});
