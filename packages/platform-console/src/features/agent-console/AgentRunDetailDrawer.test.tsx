import { App as AntdApp } from 'antd';
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession, setAuthSession } from '../../shared/api/authSessionStorage';
import { ApiError } from '../../shared/api/httpClient';
import { AgentRunDetailDrawer } from './AgentRunDetailDrawer';

const agentApi = vi.hoisted(() => ({
  getAgentRun: vi.fn(),
  listAgentRunEvents: vi.fn(),
  listAgentRunReplays: vi.fn(),
  getAgentRunReplayReceipt: vi.fn(),
  replayAgentRun: vi.fn(),
  streamAgentRunEvents: vi.fn()
}));
const aiApi = vi.hoisted(() => ({ getAiInvocationDebug: vi.fn(), listAiInvocations: vi.fn() }));
const access = vi.hoisted(() => ({ aiScope: true, runScope: true, aiPermission: true, replay: true }));

vi.mock('../auth/AuthProvider', () => ({
  useAuth: () => ({
    isAuthenticated: true, sessionVersion: 'session-1', rolesSet: new Set(),
    permissionsSet: new Set(['agent:run:read', ...(access.replay ? ['agent:run:replay'] : []),
      ...(access.aiPermission ? ['ai:invocation:read'] : [])]),
    me: {
      app: { appId: '10' }, tenant: { tenantType: 'ADMIN', tenantId: '101' }, authMethod: 'BEARER',
      principal: { principalType: 'SYS_USER', principalId: '7' },
      dataScopes: [
        { resourceCode: 'agent:run', scopeType: access.runScope ? 'ALL' : 'SELF' },
        { resourceCode: 'ai:invocation', scopeType: access.aiScope ? 'ALL' : 'SELF' }
      ]
    }
  })
}));
vi.mock('../../shared/api/agentApi', () => agentApi);
vi.mock('../../shared/api/aiInvocationApi', () => aiApi);

beforeEach(() => {
  Object.assign(access, { aiScope: true, runScope: true, aiPermission: true, replay: true });
  agentApi.listAgentRunReplays.mockResolvedValue([]);
  agentApi.streamAgentRunEvents.mockResolvedValue(undefined);
  aiApi.listAiInvocations.mockResolvedValue(page([]));
});

afterEach(() => {
  cleanup();
  clearAuthSession();
  vi.resetAllMocks();
});

describe('AgentRunDetailDrawer', () => {
  it('allows read-only comparisons without enabling replay or fork actions', async () => {
    access.replay = false;
    comparison();
    renderDrawer(vi.fn());
    const replay = await screen.findByRole('button', { name: '重放此 Run' });
    const fork = screen.getByRole('button', { name: '修改输入后分叉' });
    expect(replay).toBeDisabled();
    expect(fork).toBeDisabled();
    fireEvent.click(replay);
    fireEvent.click(fork);
    expect(screen.queryByLabelText('分叉运行输入')).not.toBeInTheDocument();
    expect(agentApi.replayAgentRun).not.toHaveBeenCalled();
    fireEvent.click(await screen.findByRole('button', { name: '对比' }));
    expect(await screen.findByText(/结果对比/)).toBeVisible();
  });

  it.each(['aiScope', 'aiPermission'] as const)('keeps run comparison independent from missing %s', async missing => {
    access[missing] = false;
    comparison();
    renderDrawer(vi.fn());
    fireEvent.click(await screen.findByRole('button', { name: '对比' }));
    expect(await screen.findByText(/结果对比/)).toBeVisible();
    expect(screen.queryByText(/模型调用 ·|Token/)).not.toBeInTheDocument();
    expect(aiApi.listAiInvocations).not.toHaveBeenCalled();
    expect(aiApi.getAiInvocationDebug).not.toHaveBeenCalled();
  });

  it('removes the previous selection and stops fetching when its data scope changes', async () => {
    comparison();
    aiApi.listAiInvocations.mockResolvedValue(page([invocation()]));
    const view = renderDrawer(vi.fn());
    expect(await screen.findByText(/test-model/)).toBeInTheDocument();
    access.aiScope = false;
    view.rerender(drawer('60'));
    expect(screen.queryByText(/test-model/)).not.toBeInTheDocument();
    expect(await screen.findByRole('button', { name: '对比' })).toBeInTheDocument();
    access.runScope = false;
    view.rerender(drawer('62'));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(agentApi.getAgentRun.mock.calls.some(([id]) => id === '62')).toBe(false);
    expect(aiApi.listAiInvocations).toHaveBeenCalledTimes(1);
  });

  it('loads subsequent model calls on demand and never treats the first page as the total', async () => {
    comparison();
    const first = Array.from({ length: 100 }, (_, index) => ({
      ...invocation(), invocationId: String(500 + index), resultSummaryPayload: '{"promptTokens":3,"completionTokens":4}'
    }));
    aiApi.listAiInvocations.mockImplementation(async ({ bizId, pageNo }) => {
      if (bizId === '61') return page([{ ...invocation(), bizId, resultSummaryPayload:
        '{"streamAccounting":{"usage":{"promptTokens":800,"completionTokens":25}}}' }]);
      return page(pageNo === 1 ? first : [{ ...invocation(), resultSummaryPayload: '{"promptTokens":1,"completionTokens":10}' }], 101, pageNo);
    });
    renderDrawer(vi.fn());
    fireEvent.click(await screen.findByRole('button', { name: '对比' }));
    expect(await screen.findByText('825')).toBeVisible();
    expect(screen.getByText('未加载完整')).toBeVisible();
    expect(screen.queryByText('700')).not.toBeInTheDocument();
    expect(aiApi.listAiInvocations).toHaveBeenCalledTimes(2);
    fireEvent.click(screen.getByRole('button', { name: '加载更多模型调用' }));
    expect(await screen.findByText('711')).toBeVisible();
    expect(screen.getByText('114')).toBeVisible();
    expect(aiApi.listAiInvocations.mock.calls.map(([query]) => [query.bizId, query.pageNo]))
      .toEqual([['60', 1], ['61', 1], ['60', 2]]);
  });

  it('retains comparison on model read errors and retries only the failed side', async () => {
    comparison();
    aiApi.listAiInvocations.mockResolvedValueOnce(page([invocation()]))
      .mockRejectedValueOnce(new Error('用量暂不可用'))
      .mockResolvedValueOnce(page([{ ...invocation(), bizId: '61', resultSummaryPayload: '{"promptTokens":8,"completionTokens":3}' }]));
    renderDrawer(vi.fn());
    fireEvent.click(await screen.findByRole('button', { name: '对比' }));
    expect(await screen.findByText(/用量暂不可用/)).toBeInTheDocument();
    expect(screen.getByText(/结果对比/)).toBeInTheDocument();
    expect(screen.getByText('缺少统计')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '重试重放用量' }));
    expect(await screen.findByText('11')).toBeInTheDocument();
    expect(screen.queryByText('用量暂不可用')).not.toBeInTheDocument();
    expect(aiApi.listAiInvocations.mock.calls.map(([query]) => query.bizId)).toEqual(['60', '61', '61']);
  });

  it('never opens a debug panel or reports usage from a different run', async () => {
    comparison();
    aiApi.listAiInvocations.mockResolvedValue(page([{ ...invocation(), bizId: '62' }]));
    renderDrawer(vi.fn());
    expect(await screen.findByText('模型调用与当前运行不一致，请刷新后重试。')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '调试' })).not.toBeInTheDocument();
    expect(screen.queryByText(/test-model/)).not.toBeInTheDocument();
    expect(aiApi.getAiInvocationDebug).not.toHaveBeenCalled();
  });

  it('starts streaming after the events cursor without waiting for supplementary reads', async () => {
    agentApi.getAgentRun.mockResolvedValue(run('RUNNING'));
    agentApi.listAgentRunEvents.mockResolvedValue({ items: [event('1')] });
    agentApi.listAgentRunReplays.mockReturnValue(new Promise(() => {}));
    aiApi.listAiInvocations.mockReturnValue(new Promise(() => {}));
    agentApi.streamAgentRunEvents.mockImplementation(async (_id, receive) => receive(event('2')));
    renderDrawer(vi.fn());
    expect(await screen.findByText('EVENT_2')).toBeVisible();
  });

  it('loads the original when comparing from the replay and keeps the direction of the difference', async () => {
    comparison();
    aiApi.listAiInvocations.mockImplementation(async ({ bizId }) => page([{
      ...invocation(), bizId, resultSummaryPayload: JSON.stringify({ promptTokens: bizId === '60' ? 70 : 39, completionTokens: 2 })
    }]));
    render(drawer('61'));
    fireEvent.click(await screen.findByRole('button', { name: '对比' }));
    expect(await screen.findByText('结果对比 · 60 → 61')).toBeVisible();
    expect(await screen.findByText('-31')).toBeInTheDocument();
    expect(agentApi.getAgentRun.mock.calls.map(([id]) => id)).toEqual(['61', '60']);
    expect(aiApi.listAiInvocations.mock.calls.map(([query]) => query.bizId)).toEqual(['61', '60']);
  });

  it('checks an uncertain replay after reopening and only posts again after an explicit same-key retry', async () => {
    setAuthSession({ accessToken: 'fixture-access', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-01-02T00:00:00Z', sessionId: '801' });
    comparison();
    agentApi.listAgentRunReplays.mockResolvedValue([]);
    agentApi.replayAgentRun.mockRejectedValueOnce(new Error('连接中断')).mockResolvedValue(replay());
    agentApi.getAgentRunReplayReceipt.mockResolvedValue(null);
    const view = renderDrawer(vi.fn());
    fireEvent.click(await screen.findByRole('button', { name: '重放此 Run' }));
    await screen.findByRole('button', { name: '核对重放结果' });
    const { idempotencyKey } = agentApi.replayAgentRun.mock.calls[0][1];
    view.unmount();
    renderDrawer(vi.fn());
    const review = await screen.findByRole('button', { name: '核对重放结果' });
    fireEvent.click(review);
    fireEvent.click(review);
    const retry = await screen.findByRole('button', { name: '按原请求重试' });
    expect(agentApi.getAgentRunReplayReceipt).toHaveBeenCalledOnce();
    expect(agentApi.getAgentRunReplayReceipt).toHaveBeenCalledWith('60', idempotencyKey, expect.any(AbortSignal));
    expect(agentApi.replayAgentRun).toHaveBeenCalledOnce();
    fireEvent.click(retry);
    fireEvent.click(retry);
    expect(await screen.findByText(/结果对比/)).toBeInTheDocument();
    expect(agentApi.replayAgentRun).toHaveBeenCalledTimes(2);
    expect(agentApi.replayAgentRun).toHaveBeenLastCalledWith('60', { idempotencyKey });
    fireEvent.click(await screen.findByRole('button', { name: '重放此 Run' }));
    await waitFor(() => expect(agentApi.replayAgentRun).toHaveBeenCalledTimes(3));
    expect(agentApi.replayAgentRun.mock.calls[2][1].idempotencyKey).not.toBe(idempotencyKey);
  });

  it('recovers a fork with just a receipt after closing and never stores its input', async () => {
    setAuthSession({ accessToken: 'fixture-access', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-01-02T00:00:00Z', sessionId: '802' });
    comparison();
    agentApi.listAgentRunReplays.mockResolvedValue([]);
    agentApi.replayAgentRun.mockRejectedValueOnce(new Error('超时'));
    agentApi.getAgentRunReplayReceipt.mockResolvedValue({ ...replay(), mode: 'FORK' });
    const view = renderDrawer(vi.fn());
    fireEvent.click(await screen.findByRole('button', { name: '修改输入后分叉' }));
    const dialog = await screen.findByRole('dialog', { name: '修改用户输入后分叉' });
    fireEvent.change(within(dialog).getByRole('textbox'), { target: { value: 'private fork body' } });
    fireEvent.click(within(dialog).getByRole('button', { name: '创建分叉 Run' }));
    await within(dialog).findByRole('button', { name: '核对分叉结果' });
    const { idempotencyKey } = agentApi.replayAgentRun.mock.calls[0][1];
    const key = Array.from({ length: sessionStorage.length }, (_, index) => sessionStorage.key(index))
      .find(value => value?.startsWith('saasforge.agent.pending-replay:'));
    expect(key).toBeTruthy();
    expect(JSON.parse(sessionStorage.getItem(key!)!)).toEqual({ key: idempotencyKey, mode: 'FORK' });
    view.unmount();
    renderDrawer(vi.fn());
    fireEvent.click(await screen.findByRole('button', { name: '核对分叉结果' }));
    expect(await screen.findByText(/结果对比/)).toBeInTheDocument();
    expect(agentApi.replayAgentRun).toHaveBeenCalledOnce();
    expect(sessionStorage.getItem(key!)).toBeNull();
  });

  it('keeps a pending replay on a mismatched receipt and never overwrites it with a different operation', async () => {
    comparison();
    agentApi.replayAgentRun.mockRejectedValueOnce(new Error('timeout'));
    agentApi.getAgentRunReplayReceipt.mockResolvedValue({ ...replay(), mode: 'FORK' });
    renderDrawer(vi.fn());
    fireEvent.click(await screen.findByRole('button', { name: '重放此 Run' }));
    fireEvent.click(await screen.findByRole('button', { name: '核对重放结果' }));
    expect(await screen.findByText(/回执与待核对/)).toBeInTheDocument();
    expect(screen.queryByText(/结果对比/)).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '修改输入后分叉' })).not.toBeInTheDocument();
    expect(agentApi.replayAgentRun).toHaveBeenCalledOnce();
  });

  it('allows a fresh request after a confirmed rejection and clears open controls on permission loss', async () => {
    comparison();
    agentApi.replayAgentRun.mockRejectedValue(new ApiError('permission', '操作被拒绝', 403, 'DENIED'));
    const view = renderDrawer(vi.fn());
    fireEvent.click(await screen.findByRole('button', { name: '重放此 Run' }));
    await screen.findAllByText('操作被拒绝');
    expect(screen.queryByRole('button', { name: '核对重放结果' })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '修改输入后分叉' }));
    const input = await screen.findByLabelText('分叉运行输入');
    expect(within(screen.getByRole('dialog', { name: '修改用户输入后分叉' })).queryByText('操作被拒绝')).not.toBeInTheDocument();
    fireEvent.change(input, { target: { value: 'unsaved' } });
    access.replay = false;
    view.rerender(drawer('60'));
    expect(await screen.findByRole('button', { name: '修改输入后分叉' })).toBeDisabled();
    expect(screen.queryByDisplayValue('unsaved')).not.toBeInTheDocument();
    expect(agentApi.replayAgentRun).toHaveBeenCalledOnce();
  });

  it('dismisses the rejected fork warning while editing and keeps the changed input local', async () => {
    comparison();
    agentApi.replayAgentRun.mockRejectedValueOnce(new ApiError('validation', '请修改分叉输入', 422, 'INVALID_INPUT'));
    renderDrawer(vi.fn());
    fireEvent.click(await screen.findByRole('button', { name: '修改输入后分叉' }));
    const dialog = within(await screen.findByRole('dialog', { name: '修改用户输入后分叉' }));
    const input = dialog.getByRole('textbox', { name: '分叉运行输入' });
    fireEvent.change(input, { target: { value: 'first' } });
    fireEvent.click(dialog.getByRole('button', { name: '创建分叉 Run' }));
    await dialog.findByText('请修改分叉输入');
    fireEvent.change(input, { target: { value: 'correction' } });
    expect(input).toHaveValue('correction');
    expect(dialog.queryByText('请修改分叉输入')).not.toBeInTheDocument();
    expect(agentApi.replayAgentRun).toHaveBeenCalledOnce();
  });

  it('retains conflicting or inexact fork data until the user corrects it before posting', async () => {
    comparison();
    agentApi.replayAgentRun.mockResolvedValueOnce({ ...replay(), mode: 'FORK' });
    renderDrawer(vi.fn());
    fireEvent.click(await screen.findByRole('button', { name: '修改输入后分叉' }));
    const dialog = within(await screen.findByRole('dialog', { name: '修改用户输入后分叉' }));
    const input = dialog.getByRole('textbox', { name: '分叉运行输入' });
    const submit = dialog.getByRole('button', { name: '创建分叉 Run' });
    for (const [value, error] of [
      ['{"records":[{"ref":9007199254740993}]}', /数值精度/],
      ['[1e309]', /数值精度/],
      ['0.1234567890123456789', /数值精度/],
      ['{"records":[{"ref":1,"ref":2}]}', /重复/]
    ] as const) {
      fireEvent.change(input, { target: { value } });
      fireEvent.click(submit);
      expect(dialog.getByText(error)).toBeInTheDocument();
      expect(input).toHaveValue(value);
      expect(agentApi.replayAgentRun).not.toHaveBeenCalled();
    }
    fireEvent.change(input, { target: { value: '{"ref":"9007199254740993","weights":[1.100,2e-2]}' } });
    fireEvent.click(submit);
    await waitFor(() => expect(agentApi.replayAgentRun).toHaveBeenCalledWith('60', {
      content: { ref: '9007199254740993', weights: [1.1, 0.02] }, idempotencyKey: expect.any(String)
    }));
    expect(agentApi.replayAgentRun).toHaveBeenCalledOnce();
  });

  it('keeps fork validation next to the input until it is edited', async () => {
    agentApi.getAgentRun.mockResolvedValue(run('SUCCEEDED'));
    agentApi.listAgentRunEvents.mockResolvedValue({ items: [] });
    renderDrawer(vi.fn());
    fireEvent.click(await screen.findByRole('button', { name: '修改输入后分叉' }));
    const dialog = within(await screen.findByRole('dialog', { name: '修改用户输入后分叉' }));
    const input = dialog.getByRole('textbox', { name: '分叉运行输入' });
    const submit = dialog.getByRole('button', { name: '创建分叉 Run' });
    for (const [value, error] of [['  ', /请输入分叉/], ['null', /不能为 null/], ['{"a":1,"a":2}', /字段名重复/]] as const) {
      fireEvent.change(input, { target: { value } });
      fireEvent.click(submit);
      expect(input).toHaveFocus();
      expect(input).toHaveAccessibleDescription(error);
      expect(input).toBeInvalid();
      fireEvent.change(input, { target: { value: 'new input' } });
      expect(input).toBeValid();
      expect(dialog.queryByText(error)).not.toBeInTheDocument();
    }
    expect(agentApi.replayAgentRun).not.toHaveBeenCalled();
  });

  it('locks fork input and every close path until submission settles', async () => {
    agentApi.getAgentRun.mockResolvedValue(run('SUCCEEDED'));
    agentApi.listAgentRunEvents.mockResolvedValue({ items: [] });
    const pending = deferred();
    agentApi.replayAgentRun.mockReturnValue(pending.promise);
    renderDrawer(vi.fn());
    fireEvent.click(await screen.findByRole('button', { name: '修改输入后分叉' }));
    const dialog = await screen.findByRole('dialog', { name: '修改用户输入后分叉' });
    const input = within(dialog).getByRole('textbox', { name: '分叉运行输入' });
    fireEvent.change(input, { target: { value: 'new input' } });
    const submit = within(dialog).getByRole('button', { name: '创建分叉 Run' });
    fireEvent.click(submit);
    fireEvent.click(submit);
    await waitFor(() => expect(agentApi.replayAgentRun).toHaveBeenCalledOnce());
    expect(input).toBeDisabled();
    expect(within(dialog).getByRole('button', { name: /取.*消/ })).toBeDisabled();
    expect(within(screen.getByRole('dialog', { name: 'Agent Run 详情' })).getByRole('button', { name: /关.*闭/ })).toBeDisabled();
    fireEvent.keyDown(dialog, { key: 'Escape', keyCode: 27 });
    fireEvent.click(dialog.parentElement!);
    expect(screen.getByRole('dialog', { name: '修改用户输入后分叉' })).toBeInTheDocument();
    await act(async () => pending.resolve({ ...replay(), mode: 'FORK' }));
    await waitFor(() => expect(screen.queryByRole('dialog', { name: '修改用户输入后分叉' })).not.toBeInTheDocument());
  });

  it('keeps failed fork input visible and confirms discarding edits', async () => {
    agentApi.getAgentRun.mockResolvedValue(run('SUCCEEDED'));
    agentApi.listAgentRunEvents.mockResolvedValue({ items: [] });
    agentApi.replayAgentRun.mockRejectedValue(new Error('try later'));
    renderDrawer(vi.fn());
    fireEvent.click(await screen.findByRole('button', { name: '修改输入后分叉' }));
    const dialog = await screen.findByRole('dialog', { name: '修改用户输入后分叉' });
    fireEvent.change(within(dialog).getByRole('textbox', { name: '分叉运行输入' }), { target: { value: 'retained input' } });
    fireEvent.click(within(dialog).getByRole('button', { name: '创建分叉 Run' }));
    expect(await within(dialog).findByText('try later')).toBeInTheDocument();
    expect(within(dialog).getByRole('textbox', { name: '分叉运行输入' })).toHaveValue('retained input');
    fireEvent.click(within(dialog).getByRole('button', { name: /取.*消/ }));
    fireEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
    expect(screen.getByRole('dialog', { name: '修改用户输入后分叉' })).toBeInTheDocument();
  });

  it('discards a late replay result after selecting another Run', async () => {
    agentApi.getAgentRun.mockImplementation(async (runId) => run('SUCCEEDED', runId));
    agentApi.listAgentRunEvents.mockResolvedValue({ items: [] });
    const pending = deferred();
    agentApi.replayAgentRun.mockReturnValue(pending.promise);
    const view = renderDrawer(vi.fn());
    fireEvent.click(await screen.findByRole('button', { name: '重放此 Run' }));
    await waitFor(() => expect(agentApi.replayAgentRun).toHaveBeenCalledOnce());
    view.rerender(drawer('62'));
    fireEvent.click(await screen.findByRole('button', { name: '修改输入后分叉' }));
    const dialog = await screen.findByRole('dialog', { name: '修改用户输入后分叉' });
    fireEvent.change(within(dialog).getByRole('textbox', { name: '分叉运行输入' }), { target: { value: 'Run B input' } });
    await act(async () => pending.resolve(replay()));
    expect(screen.getByRole('dialog', { name: '修改用户输入后分叉' })).toBeInTheDocument();
    expect(within(dialog).getByRole('textbox', { name: '分叉运行输入' })).toHaveValue('Run B input');
    expect(screen.queryByText(/结果对比/)).not.toBeInTheDocument();
    expect(screen.queryByText('已创建独立重放 Run')).not.toBeInTheDocument();
  });

  it('rejects a debug response for another invocation even within the same run', async () => {
    comparison();
    aiApi.listAiInvocations.mockResolvedValue(page([invocation()]));
    aiApi.getAiInvocationDebug.mockResolvedValue({
      invocation: { ...invocation(), invocationId: '82' }, contextSnapshotPayload: 'different attempt', attempts: []
    });
    renderDrawer(vi.fn());
    fireEvent.click(await screen.findByRole('button', { name: '调试' }));
    expect(await within(screen.getByRole('dialog', { name: 'Agent Run 详情' }))
      .findByText('调试记录与当前调用不一致')).toBeInTheDocument();
    expect(screen.queryByText('different attempt')).not.toBeInTheDocument();
    expect(screen.queryByRole('dialog', { name: 'AI 调试详情' })).not.toBeInTheDocument();
  });

  it('keeps a debug failure next to its invocation and clears it on a successful retry', async () => {
    comparison();
    aiApi.listAiInvocations.mockResolvedValue(page([invocation()]));
    aiApi.getAiInvocationDebug.mockRejectedValueOnce(new Error('调试内容暂时不可用'))
      .mockResolvedValueOnce({ invocation: invocation(), attempts: [] });
    renderDrawer(vi.fn());
    const button = await screen.findByRole('button', { name: '调试' });
    fireEvent.click(button);
    const alert = await within(screen.getByRole('dialog', { name: 'Agent Run 详情' })).findByText('调试内容暂时不可用');
    expect(alert.closest('[role="alert"]')).toBeTruthy();
    expect(aiApi.getAiInvocationDebug).toHaveBeenCalledTimes(1);
    fireEvent.click(button);
    expect(await screen.findByRole('dialog', { name: 'AI 调试详情' })).toBeVisible();
    expect(screen.queryByText('调试内容暂时不可用')).not.toBeInTheDocument();
    expect(aiApi.getAiInvocationDebug).toHaveBeenCalledTimes(2);
  });

  it('shows debug JSON number literals without rounding or rewriting the snapshot', async () => {
    comparison();
    aiApi.listAiInvocations.mockResolvedValue(page([invocation()]));
    aiApi.getAiInvocationDebug.mockResolvedValue({
      invocation: { ...invocation(), resultSummaryPayload: '{"ref":9007199254740993}' },
      contextSnapshotPayload: '{"n":0.1234567890123456789,"scale":1.2400e+3}', attempts: []
    });
    renderDrawer(vi.fn());
    fireEvent.click(await screen.findByRole('button', { name: '调试' }));
    const panel = await screen.findByRole('dialog', { name: 'AI 调试详情' });
    expect(panel).toHaveTextContent('9007199254740993');
    expect(panel).toHaveTextContent('0.1234567890123456789');
    expect(panel).toHaveTextContent('1.2400e+3');
  });

  it('ignores late AI debug data when the selected Run changes', async () => {
    agentApi.getAgentRun.mockImplementation(async (runId) => run('SUCCEEDED', runId));
    agentApi.listAgentRunEvents.mockResolvedValue({ items: [] });
    aiApi.listAiInvocations.mockResolvedValue(page([invocation()]));
    const pending = deferred();
    aiApi.getAiInvocationDebug.mockReturnValue(pending.promise);
    const view = renderDrawer(vi.fn());
    fireEvent.click(await screen.findByRole('button', { name: '调试' }));
    view.rerender(drawer('62'));
    await screen.findByText('62');
    await act(async () => pending.resolve({ invocation: invocation(), attempts: [] }));
    expect(screen.queryByRole('dialog', { name: 'AI 调试详情' })).not.toBeInTheDocument();
  });

  it('shows the accepted result identity and state revision without checkpoint controls', async () => {
    agentApi.getAgentRun.mockResolvedValue({ ...run('SUCCEEDED'), result: { resultId: '91', runId: '60', finalMessageId: '9007199254740993',
      modelObservationId: '9007199254740994', stateRevision: '9007199254740995', finalDigest: 'a'.repeat(64), acceptedAt: '2026-09-27T00:00:00Z' } });
    agentApi.listAgentRunEvents.mockResolvedValue({ items: [] });
    renderDrawer(vi.fn());
    expect(await screen.findByText('9007199254740993')).toBeInTheDocument();
    expect(screen.getByText('9007199254740995')).toBeInTheDocument();
    expect(screen.queryByText('nextAction')).not.toBeInTheDocument();
  });

  it('loads paged historical events and opens the corresponding conversation', async () => {
    agentApi.getAgentRun.mockResolvedValue(run('SUCCEEDED'));
    agentApi.listAgentRunEvents
      .mockResolvedValueOnce({ items: [event('1')], nextAfterSequence: '1' })
      .mockResolvedValueOnce({ items: [event('2')] });
    const onConversation = vi.fn();

    renderDrawer(onConversation);

    await screen.findByText('EVENT_1');
    fireEvent.click(screen.getByRole('button', { name: '加载更多事件' }));
    await screen.findByText('EVENT_2');
    expect(agentApi.listAgentRunEvents).toHaveBeenLastCalledWith('60', { afterSequence: '1', limit: 50 }, expect.any(AbortSignal));
    fireEvent.click(screen.getByRole('button', { name: '查看会话与最终回答' }));
    expect(onConversation).toHaveBeenCalledWith('30', '60');
  });

  it('streams new run events with the authenticated SSE adapter after the initial cursor', async () => {
    agentApi.getAgentRun.mockResolvedValue(run('RUNNING'));
    agentApi.listAgentRunEvents.mockResolvedValue({ items: [event('1')] });
    agentApi.streamAgentRunEvents.mockImplementation(async (_runId, onEvent) => {
      onEvent(event('2'));
    });

    renderDrawer(vi.fn());

    await screen.findByText('EVENT_2');
    expect(agentApi.streamAgentRunEvents).toHaveBeenCalledWith('60', expect.any(Function), expect.objectContaining({
      lastEventId: '1'
    }));
  });

  it('creates an immutable replay run and opens the result comparison', async () => {
    agentApi.getAgentRun
      .mockResolvedValueOnce(run('SUCCEEDED'))
      .mockResolvedValue(run('SUCCEEDED', '61'));
    agentApi.listAgentRunEvents.mockResolvedValue({ items: [] });
    agentApi.replayAgentRun.mockResolvedValue({
      replayId: '91', sourceRunId: '60', replayRunId: '61', mode: 'REPLAY',
      idempotencyKey: 'debug-replay:60:test', requestedByType: 'SYS_USER', requestedById: '7',
      createdAt: '2026-09-17T00:01:00Z'
    });

    renderDrawer(vi.fn());
    fireEvent.click(await screen.findByRole('button', { name: '重放此 Run' }));

    await waitFor(() => expect(agentApi.replayAgentRun).toHaveBeenCalledWith('60', expect.objectContaining({
      idempotencyKey: expect.stringMatching(/^debug-replay:60:/)
    })));
    expect(await screen.findByText(/结果对比/)).toBeInTheDocument();
  });

  it('orders event sequences without losing bigint precision', async () => {
    agentApi.getAgentRun.mockResolvedValue(run('SUCCEEDED'));
    agentApi.listAgentRunEvents.mockResolvedValue({
      items: [event('9007199254740993'), event('9007199254740992')]
    });

    renderDrawer(vi.fn());

    await screen.findByText('EVENT_9007199254740993');
    const eventNames = screen.getAllByText(/^EVENT_900719925474099[23]$/).map((node) => node.textContent);
    expect(eventNames).toEqual(['EVENT_9007199254740992', 'EVENT_9007199254740993']);
  });
});

function renderDrawer(onConversation: (threadId: string, runId: string) => void) {
  return render(
    <AntdApp>
      <AgentRunDetailDrawer runId="60" onClose={vi.fn()} onConversation={onConversation} />
    </AntdApp>
  );
}

function drawer(runId: string) {
  return <AntdApp><AgentRunDetailDrawer runId={runId} onClose={vi.fn()} onConversation={vi.fn()} /></AntdApp>;
}

function deferred() {
  let resolve!: (value: unknown) => void;
  const promise = new Promise((finish) => { resolve = finish; });
  return { promise, resolve };
}

function replay() {
  return { replayId: '91', sourceRunId: '60', replayRunId: '61', mode: 'REPLAY',
    idempotencyKey: 'debug-replay:60:test', requestedByType: 'SYS_USER', requestedById: '7', createdAt: '2026-09-17T00:01:00Z' };
}

function comparison() {
  agentApi.getAgentRun.mockImplementation(async id => run('SUCCEEDED', id));
  agentApi.listAgentRunEvents.mockResolvedValue({ items: [] });
  agentApi.listAgentRunReplays.mockResolvedValue([replay()]);
}

function page(items: ReturnType<typeof invocation>[], total = items.length, pageNo = 1) {
  return { items, total, pageNo, pageSize: 100, totalPages: Math.ceil(total / 100), hasNext: pageNo * 100 < total };
}

function invocation() {
  return { invocationId: '81', tenantId: '9', invocationType: 'AGENT_MODEL_TURN', useCaseCode: 'agent', bizType: 'AGENT_RUN', bizId: '60',
    traceId: 'trace', status: 'SUCCEEDED', providerCode: 'test', modelName: 'test-model', attemptCount: 1, requestSummaryPayload: '{}',
    resultSummaryPayload: '{}', createdAt: '2026-09-17T00:00:00Z', updatedAt: '2026-09-17T00:00:00Z' };
}

function run(status: string, runId = '60') {
  return {
    run: {
      runId, threadId: '30', agentReleaseId: '40', inputMessageId: '50', asyncJobId: '70', status,
      approvalNeeded: false, lastEventSequence: '2', createdAt: '2026-09-17T00:00:00Z',
      deadlineAt: '2026-09-17T00:15:00Z', startedAt: '2026-09-17T00:00:01Z',
      terminalAt: status === 'RUNNING' ? undefined : '2026-09-17T00:00:10Z', traceId: 'trace-run', versionNo: '1'
    },
    steps: [],
    toolCalls: []
  };
}

function event(sequence: string) {
  return {
    eventId: sequence,
    sequence,
    eventType: `EVENT_${sequence}`,
    safePayload: {},
    createdAt: '2026-09-17T00:00:00Z'
  };
}
