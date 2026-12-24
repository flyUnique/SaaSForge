import { App as AntdApp } from 'antd';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { AgentDefinitionSummary } from '../../entities/agent/types';
import { clearAuthSession, replaceAuthSession } from '../../shared/api/authSessionStorage';
import { ApiError } from '../../shared/api/httpClient';
import { RunCreateDrawer } from './RunCreateDrawer';

const api = vi.hoisted(() => ({
  getAgentDefinition: vi.fn(), createAgentThread: vi.fn(), getAgentThreadCreationReceipt: vi.fn(),
  createAgentThreadRun: vi.fn(), getAgentThreadRunReceipt: vi.fn()
}));
vi.mock('../../shared/api/agentApi', () => api);
const definitions: AgentDefinitionSummary[] = [
  { definitionId: '1001', metadataScope: 'TENANT', code: 'draft-agent', name: 'Draft Agent', status: 'ACTIVE', lastReleaseNo: 0,
    studioAvailable: true, previewAvailable: false,
    versionNo: '1', createdAt: '2026-08-29T08:00:00Z', updatedAt: '2026-08-29T08:00:00Z' },
  { definitionId: '1002', metadataScope: 'TENANT', code: 'released-agent', name: 'Released Agent', status: 'ACTIVE', lastReleaseNo: 1,
    studioAvailable: true, previewAvailable: false,
    versionNo: '1', createdAt: '2026-08-29T08:00:00Z', updatedAt: '2026-08-29T08:00:00Z' }
];
function show(onCreated = vi.fn().mockResolvedValue(undefined), onClose = vi.fn()) {
  return render(<AntdApp><RunCreateDrawer open definitions={definitions} onClose={onClose} onCreated={onCreated} /></AntdApp>);
}
function recoveryKeys() {
  const { version } = replaceAuthSession({ accessToken: 'fixture-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
    refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  return { creation: `saasforge.agent.pending-thread-creation:${version}:console`, send: `saasforge.agent.pending-send:${version}:thread:3001` };
}
async function enterAndSubmit(text = '继续处理') {
  fireEvent.change(screen.getByLabelText('用户消息'), { target: { value: text } });
  await waitFor(() => expect(screen.getByRole('button', { name: '提交运行' })).not.toBeDisabled());
  fireEvent.click(await screen.findByRole('button', { name: '提交运行' }));
}

describe('RunCreateDrawer', () => {
  beforeEach(() => {
    api.getAgentThreadCreationReceipt.mockResolvedValue(null);
    api.getAgentThreadRunReceipt.mockResolvedValue(null);
    api.getAgentDefinition.mockResolvedValue({ definition: definitions[1], releases: [{ releaseId: '2001', status: 'ACTIVE', releaseNo: 1 }],
      aliases: [{ aliasCode: 'prod', status: 'ACTIVE', releaseId: '2001' }] });
    api.createAgentThread.mockResolvedValue({ threadId: '3001' });
    api.createAgentThreadRun.mockResolvedValue({ runId: '6001', threadId: '3001' });
  });
  afterEach(() => { cleanup(); clearAuthSession(); sessionStorage.clear(); vi.resetAllMocks(); });

  it('keeps a damaged creation until explicit review and never creates or sends from the repair action', async () => {
    const { creation } = recoveryKeys();
    sessionStorage.setItem(creation, '{');
    show();
    const inspect = await screen.findByRole('button', { name: '检查核对记录' });
    expect(screen.getByRole('button', { name: '提交运行' })).toBeDisabled();
    expect(screen.getByLabelText('用户消息')).toBeDisabled();
    fireEvent.click(inspect);
    const keep = await screen.findByRole('button', { name: '保留并关闭' });
    await waitFor(() => expect(keep).toHaveFocus());
    fireEvent.click(keep);
    expect(inspect).toHaveFocus();
    expect(sessionStorage.getItem(creation)).toBe('{');
    fireEvent.click(inspect);
    fireEvent.click(await screen.findByRole('button', { name: '仅清除损坏记录' }));
    await waitFor(() => expect(screen.getByRole('button', { name: '提交运行' })).toBeEnabled());
    expect(screen.getByLabelText('用户消息')).toHaveFocus();
    expect(sessionStorage.getItem(creation)).toBeNull();
    expect(api.createAgentThread).not.toHaveBeenCalled();
    expect(api.createAgentThreadRun).not.toHaveBeenCalled();
    await enterAndSubmit();
    await waitFor(() => expect(api.createAgentThreadRun).toHaveBeenCalledOnce());
  });

  it('protects the original message key if the page stopped between saving the message and clearing the creation', async () => {
    const { creation, send } = recoveryKeys();
    sessionStorage.setItem(creation, JSON.stringify({ definitionId: '1002', aliasCode: 'prod', text: '原始请求', threadKey: 'first-thread' }));
    sessionStorage.setItem(send, JSON.stringify({ threadId: '3001', text: '原始请求', key: 'first-message' }));
    api.getAgentThreadCreationReceipt.mockResolvedValue('3001');
    api.getAgentThreadRunReceipt.mockResolvedValue({ threadId: '3001', runId: '6001' });
    const onCreated = vi.fn();
    show(onCreated);
    await screen.findByDisplayValue('原始请求');
    fireEvent.click(screen.getByRole('button', { name: '查询提交结果' }));
    await waitFor(() => expect(onCreated).toHaveBeenCalledOnce());
    expect(api.getAgentThreadCreationReceipt).toHaveBeenCalledWith({ definitionId: '1002', aliasCode: 'prod', idempotencyKey: 'first-thread' });
    expect(api.createAgentThread).not.toHaveBeenCalled();
    expect(api.getAgentThreadRunReceipt).toHaveBeenCalledWith('3001', 'first-message');
    expect(api.createAgentThreadRun).not.toHaveBeenCalled();
    expect(sessionStorage.getItem(creation)).toBeNull();
    expect(sessionStorage.getItem(send)).toBeNull();
  });

  it('checks lost creation responses without writing even on double click, no receipt or denied lookup', async () => {
    const { creation, send } = recoveryKeys();
    let resolve!: (threadId: string | null) => void;
    api.createAgentThread.mockRejectedValueOnce(new Error('创建响应丢失'));
    api.getAgentThreadCreationReceipt.mockReturnValueOnce(new Promise(value => { resolve = value; }))
      .mockRejectedValueOnce(new ApiError('permission', '回执读取受限', 403, 'AUTH_FORBIDDEN'))
      .mockResolvedValueOnce('3001');
    const onCreated = vi.fn();
    show(onCreated);
    await enterAndSubmit('原始请求');
    await screen.findByText('创建响应丢失');
    const saved = sessionStorage.getItem(creation);
    expect(saved).toContain('原始请求');
    const check = screen.getByRole('button', { name: '查询提交结果' });
    fireEvent.click(check);
    fireEvent.click(check);
    expect(api.getAgentThreadCreationReceipt).toHaveBeenCalledOnce();
    expect(check).toHaveAccessibleName('查询提交结果');
    expect(check).toHaveAttribute('aria-busy', 'true');
    expect(api.getAgentThreadCreationReceipt.mock.calls[0]).toEqual(api.createAgentThread.mock.calls[0]);
    resolve(null);
    expect(await screen.findByText(/暂未查到会话回执/)).toBeVisible();
    fireEvent.click(check);
    await screen.findByText('回执读取受限');
    expect(screen.getByLabelText('用户消息')).toBeDisabled();
    expect(sessionStorage.getItem(creation)).toBe(saved);
    fireEvent.click(check);
    expect(await screen.findByText(/会话已创建，尚无消息提交记录/)).toBeVisible();
    expect(sessionStorage.getItem(creation)).toBe(saved);
    expect(sessionStorage.getItem(send)).toBeNull();
    expect(api.getAgentThreadRunReceipt).not.toHaveBeenCalled();
    expect(api.createAgentThread).toHaveBeenCalledOnce();
    expect(api.createAgentThreadRun).not.toHaveBeenCalled();
    expect(onCreated).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '按原请求重试' }));
    await waitFor(() => expect(onCreated).toHaveBeenCalledOnce());
    expect(api.createAgentThread).toHaveBeenCalledOnce();
    expect(api.createAgentThreadRun).toHaveBeenCalledOnce();
    expect(sessionStorage.getItem(creation)).toBeNull();
    expect(sessionStorage.getItem(send)).toBeNull();
  });

  it('rechecks the exact message in a known thread and keeps the pending send until a matching receipt arrives', async () => {
    const { send } = recoveryKeys();
    api.createAgentThreadRun.mockRejectedValueOnce(new Error('提交响应丢失'));
    const onCreated = vi.fn();
    show(onCreated);
    await enterAndSubmit('保留这条消息');
    await screen.findByText('提交响应丢失');
    const saved = sessionStorage.getItem(send);
    expect(saved).toContain('保留这条消息');
    const check = screen.getByRole('button', { name: '查询提交结果' });
    fireEvent.click(check);
    await screen.findByText(/暂未查到消息回执/);
    api.getAgentThreadRunReceipt.mockResolvedValueOnce({ threadId: '3002', runId: '6001' });
    fireEvent.click(check);
    await screen.findByText('受理回执与原会话不匹配');
    expect(sessionStorage.getItem(send)).toBe(saved);
    expect(onCreated).not.toHaveBeenCalled();
    api.getAgentThreadRunReceipt.mockResolvedValueOnce({ threadId: '3001', runId: '6002' });
    fireEvent.click(check);
    await waitFor(() => expect(onCreated).toHaveBeenCalledWith({ threadId: '3001', runId: '6002' }));
    expect(api.createAgentThread).toHaveBeenCalledOnce();
    expect(api.createAgentThreadRun).toHaveBeenCalledOnce();
    expect(api.getAgentThreadCreationReceipt).not.toHaveBeenCalled();
    expect(sessionStorage.getItem(send)).toBeNull();
  });

  it('leaves another pending message untouched when the thread receipt is found', async () => {
    const { creation, send } = recoveryKeys();
    sessionStorage.setItem(creation, JSON.stringify({ definitionId: '1002', aliasCode: 'prod', text: '原始请求', threadKey: 'first-thread' }));
    sessionStorage.setItem(send, JSON.stringify({ threadId: '3001', text: '其他消息', key: 'other-key' }));
    api.getAgentThreadCreationReceipt.mockResolvedValue('3001');
    const onThreadReady = vi.fn();
    render(<AntdApp><RunCreateDrawer open definitions={definitions} onClose={vi.fn()} onCreated={vi.fn()} onThreadReady={onThreadReady} /></AntdApp>);
    fireEvent.click(await screen.findByRole('button', { name: '查询提交结果' }));
    await screen.findByText(/此会话还有其他消息待核对/);
    expect(onThreadReady).not.toHaveBeenCalled();
    expect(api.getAgentThreadRunReceipt).not.toHaveBeenCalled();
    expect(api.createAgentThread).not.toHaveBeenCalled();
    expect(api.createAgentThreadRun).not.toHaveBeenCalled();
    expect(sessionStorage.getItem(creation)).toContain('first-thread');
    expect(sessionStorage.getItem(send)).toContain('other-key');
  });

  it('only fetches current aliases after the pending creation is definitively rejected', async () => {
    const { creation } = recoveryKeys();
    sessionStorage.setItem(creation, JSON.stringify({ definitionId: '1002', aliasCode: 'prod', text: '原始请求', threadKey: 'first-thread' }));
    api.createAgentThread.mockRejectedValueOnce(new ApiError('validation', '入口已停用', 409, 'AGENT_ALIAS_CHANGED'));
    show();
    await screen.findByDisplayValue('原始请求');
    fireEvent.click(screen.getByRole('button', { name: '查询提交结果' }));
    await screen.findByText(/暂未查到会话回执/);
    expect(api.getAgentDefinition).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '按原请求重试' }));
    await screen.findByText('入口已停用');
    await waitFor(() => expect(screen.getByRole('button', { name: '提交运行' })).toBeEnabled());
    expect(api.getAgentDefinition).toHaveBeenCalledOnce();
    expect(api.createAgentThreadRun).not.toHaveBeenCalled();
    expect(sessionStorage.getItem(creation)).toBeNull();
    expect(screen.getByLabelText('用户消息')).toHaveValue('原始请求');
  });

  it('checks before retrying creation, preserving the request on a read error and using the accepted thread', async () => {
    const { creation } = recoveryKeys();
    const request = JSON.stringify({ definitionId: '1002', aliasCode: 'prod', text: '原始请求', threadKey: 'first-thread' });
    sessionStorage.setItem(creation, request);
    api.getAgentThreadCreationReceipt.mockRejectedValueOnce(new ApiError('permission', '无权读取回执', 403, 'AUTH_FORBIDDEN'))
      .mockResolvedValueOnce('3001');
    const onCreated = vi.fn();
    show(onCreated);
    const retry = await screen.findByRole('button', { name: '按原请求重试' });
    fireEvent.click(retry);
    await screen.findByText('无权读取回执');
    expect(sessionStorage.getItem(creation)).toBe(request);
    expect(api.createAgentThreadRun).not.toHaveBeenCalled();
    fireEvent.click(retry);
    await waitFor(() => expect(onCreated).toHaveBeenCalledOnce());
    expect(api.getAgentThreadCreationReceipt).toHaveBeenCalledTimes(2);
    expect(api.createAgentThread).not.toHaveBeenCalled();
    expect(api.createAgentThreadRun).toHaveBeenCalledWith('3001', expect.objectContaining({ content: { text: '原始请求' } }));
    expect(sessionStorage.getItem(creation)).toBeNull();
  });

  it.each([null, '3001'])('does not write when a creation is replaced during the retry lookup (%s)', async result => {
    const { creation, send } = recoveryKeys();
    const original = { definitionId: '1002', aliasCode: 'prod', text: '原始请求', threadKey: 'first-thread' };
    const changed = JSON.stringify({ ...original, text: '另一次提交', threadKey: 'other-thread' });
    sessionStorage.setItem(creation, JSON.stringify(original));
    api.getAgentThreadCreationReceipt.mockImplementationOnce(async () => {
      sessionStorage.setItem(creation, changed);
      return result;
    });
    const onCreated = vi.fn();
    show(onCreated);
    fireEvent.click(await screen.findByRole('button', { name: '按原请求重试' }));
    await screen.findByText(/会话核对记录已变化/);
    expect(onCreated).not.toHaveBeenCalled();
    expect(api.createAgentThread).not.toHaveBeenCalled();
    expect(api.createAgentThreadRun).not.toHaveBeenCalled();
    expect(sessionStorage.getItem(creation)).toBe(changed);
    expect(sessionStorage.getItem(send)).toBeNull();
  });

  it('retries a pending creation with the original key without fetching inaccessible definition details', async () => {
    const { creation } = recoveryKeys();
    sessionStorage.setItem(creation, JSON.stringify({ definitionId: '1002', aliasCode: 'prod', text: '原始请求', threadKey: 'first-thread' }));
    const onCreated = vi.fn();
    render(<AntdApp><RunCreateDrawer open definitions={undefined} onClose={vi.fn()} onCreated={onCreated} /></AntdApp>);
    expect(await screen.findByDisplayValue('原始请求')).toBeDisabled();
    expect(api.createAgentThread).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '按原请求重试' }));
    await waitFor(() => expect(onCreated).toHaveBeenCalledOnce());
    expect(api.getAgentThreadCreationReceipt.mock.calls[0]).toEqual(api.createAgentThread.mock.calls[0]);
    expect(api.createAgentThread).toHaveBeenCalledWith(expect.objectContaining({ idempotencyKey: 'first-thread' }));
    expect(api.getAgentDefinition).not.toHaveBeenCalled();
    expect(sessionStorage.getItem(creation)).toBeNull();
  });

  it('keeps input editable and sends nothing if the creation cannot be saved', async () => {
    recoveryKeys();
    const write = sessionStorage.setItem.bind(sessionStorage);
    const blocked = vi.spyOn(sessionStorage, 'setItem').mockImplementation((key, value) => {
      if (key.startsWith('saasforge.agent.pending-thread-creation:')) throw new DOMException('quota', 'QuotaExceededError');
      write(key, value);
    });
    try {
      show();
      await enterAndSubmit('未提交的输入');
      await screen.findByText(/无法保存核对记录/);
      expect(screen.getByDisplayValue('未提交的输入')).toBeEnabled();
      expect(api.createAgentThread).not.toHaveBeenCalled();
      expect(api.createAgentThreadRun).not.toHaveBeenCalled();
    } finally { blocked.mockRestore(); }
    await enterAndSubmit('修改后发送');
    await waitFor(() => expect(api.createAgentThreadRun).toHaveBeenCalledWith('3001',
      expect.objectContaining({ content: { text: '修改后发送' } })));
  });

  it('cancels the alias lookup when closing the drawer', async () => {
    api.getAgentDefinition.mockReturnValue(new Promise(() => {}));
    const view = show();
    await waitFor(() => expect(api.getAgentDefinition).toHaveBeenCalledOnce());
    const signal = api.getAgentDefinition.mock.calls[0][1] as AbortSignal;
    expect(signal?.aborted).toBe(false);
    view.rerender(<AntdApp><RunCreateDrawer open={false} definitions={definitions} onClose={vi.fn()} onCreated={vi.fn()} /></AntdApp>);
    expect(signal.aborted).toBe(true);
  });

  it('protects an unfinished JSON row without changing its submission projection', async () => {
    const onClose = vi.fn();
    render(<AntdApp><RunCreateDrawer open definitions={definitions} onClose={onClose} onCreated={vi.fn()} /></AntdApp>);
    fireEvent.click(screen.getByText('高级：完整 JSON 消息'));
    fireEvent.click(await screen.findByRole('button', { name: /新增字段/ }));
    fireEvent.click(screen.getByRole('button', { name: '取消' }));
    expect(onClose).not.toHaveBeenCalled();
    fireEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
    expect(screen.getByLabelText('用户消息 JSON键 2')).toHaveValue('');
    expect(api.createAgentThread).not.toHaveBeenCalled();
  });
  it('uses the first active alias when the definition has no prod alias', async () => {
    api.getAgentDefinition.mockResolvedValueOnce({ definition: definitions[1], releases: [{ releaseId: '2001', status: 'ACTIVE', releaseNo: 1 }],
      aliases: [{ aliasCode: 'main', status: 'ACTIVE', releaseId: '2001' }] });
    show();
    await enterAndSubmit();
    await waitFor(() => expect(api.createAgentThread).toHaveBeenCalledWith(expect.objectContaining({ definitionId: '1002', aliasCode: 'main' })));
  });

  it('submits a text message for an actually published alias of the preferred definition', async () => {
    const onCreated = vi.fn().mockResolvedValue(undefined);
    show(onCreated);
    expect(screen.queryByLabelText('Agent Definition ID')).not.toBeInTheDocument();
    expect(screen.queryByLabelText('用户消息 JSON')).not.toBeInTheDocument();
    await enterAndSubmit();
    await waitFor(() => expect(api.createAgentThread).toHaveBeenCalledWith(expect.objectContaining({ definitionId: '1002', aliasCode: 'prod' })));
    expect(api.createAgentThreadRun).toHaveBeenCalledWith('3001', expect.objectContaining({ content: { text: '继续处理' } }));
    await waitFor(() => expect(onCreated).toHaveBeenCalledWith(expect.objectContaining({ runId: '6001', threadId: '3001' })));
  });

  it('retries a failed run in the same created thread and never resubmits after a refresh failure', async () => {
    api.createAgentThreadRun.mockRejectedValueOnce(new Error('网络异常')).mockResolvedValue({ runId: '6001', threadId: '3001' });
    let rejectRefresh!: (error: Error) => void;
    const refresh = new Promise<void>((_, reject) => { rejectRefresh = reject; });
    const onCreated = vi.fn().mockReturnValueOnce(refresh).mockResolvedValue(undefined);
    const onClose = vi.fn();
    show(onCreated, onClose);
    await enterAndSubmit('原消息');
    await screen.findByText('网络异常');
    fireEvent.click(await screen.findByRole('button', { name: '按原请求重试' }));
    const refreshing = await screen.findByRole('button', { name: '打开已提交运行' });
    expect(refreshing).toHaveAttribute('aria-busy', 'true');
    fireEvent.click(refreshing);
    expect(onCreated).toHaveBeenCalledTimes(1);
    expect(api.createAgentThreadRun).toHaveBeenCalledTimes(2);
    expect(onClose).not.toHaveBeenCalled();
    rejectRefresh(new Error('刷新失败'));
    await screen.findByText(/运行已提交，但刷新失败/);
    expect(api.createAgentThread).toHaveBeenCalledTimes(1);
    expect(api.createAgentThreadRun.mock.calls[1]).toEqual(api.createAgentThreadRun.mock.calls[0]);
    const reopen = await screen.findByRole('button', { name: '打开已提交运行' });
    expect(reopen).toBeEnabled();
    fireEvent.click(reopen);
    await waitFor(() => expect(onCreated).toHaveBeenCalledTimes(2));
    expect(api.createAgentThreadRun).toHaveBeenCalledTimes(2);
    await waitFor(() => expect(onClose).toHaveBeenCalledTimes(1));
  });

  it('uses the same thread creation key when the creation response is lost', async () => {
    api.createAgentThread.mockRejectedValueOnce(new Error('创建响应丢失')).mockResolvedValue({ threadId: '3001' });
    show();
    await enterAndSubmit();
    await screen.findByText('创建响应丢失');
    fireEvent.click(await screen.findByRole('button', { name: '按原请求重试' }));
    await waitFor(() => expect(api.createAgentThreadRun).toHaveBeenCalledTimes(1));
    expect(api.createAgentThread.mock.calls[1]).toEqual(api.createAgentThread.mock.calls[0]);
  });

  it('lets users edit after thread creation is definitively rejected', async () => {
    api.createAgentThread.mockRejectedValueOnce(new ApiError('validation', '运行入口已变更', 409, 'AGENT_ALIAS_CHANGED'));
    show();
    await enterAndSubmit('原消息');
    await screen.findByText('运行入口已变更');
    expect(screen.getByLabelText('用户消息')).toBeEnabled();
    expect(api.createAgentThreadRun).not.toHaveBeenCalled();

    await enterAndSubmit('修改后的消息');
    await waitFor(() => expect(api.createAgentThreadRun).toHaveBeenCalledWith('3001',
      expect.objectContaining({ content: { text: '修改后的消息' } })));
    expect(api.createAgentThread.mock.calls[1][0].idempotencyKey).not.toBe(api.createAgentThread.mock.calls[0][0].idempotencyKey);
  });

  it('mirrors the typed message until an explicit JSON edit and submits exactly what is shown', async () => {
    show();
    const plain = screen.getByLabelText('用户消息');
    fireEvent.change(plain, { target: { value: '打开前已编辑' } });
    fireEvent.click(screen.getByText('高级：完整 JSON 消息'));
    const field = await screen.findByLabelText('用户消息 JSON值 1');
    expect(field).toHaveValue('打开前已编辑');
    fireEvent.change(plain, { target: { value: '打开后继续编辑' } });
    expect(field).toHaveValue('打开后继续编辑');
    fireEvent.change(field, { target: { value: '改用完整 JSON' } });
    expect(plain).toBeDisabled();
    fireEvent.click(screen.getByText('高级：完整 JSON 消息'));
    expect(plain).toBeEnabled();
    fireEvent.change(plain, { target: { value: '独立文本草稿' } });
    fireEvent.click(screen.getByText('高级：完整 JSON 消息'));
    expect(await screen.findByLabelText('用户消息 JSON值 1')).toHaveValue('改用完整 JSON');
    fireEvent.click(screen.getByRole('button', { name: '提交运行' }));
    await waitFor(() => expect(api.createAgentThreadRun).toHaveBeenCalledWith('3001',
      expect.objectContaining({ content: { text: '改用完整 JSON' } })));
  });

  it('uses the visible text if the JSON editor is empty, with no silent fallback to the example', async () => {
    show();
    const plain = screen.getByLabelText('用户消息');
    await waitFor(() => expect(screen.getByRole('button', { name: '提交运行' })).toBeEnabled());
    fireEvent.change(plain, { target: { value: '   ' } });
    expect(screen.getByRole('button', { name: '提交运行' })).toBeDisabled();
    fireEvent.click(screen.getByText('高级：完整 JSON 消息'));
    fireEvent.click(await screen.findByRole('button', { name: '删除用户消息 JSON 1' }));
    expect(screen.getByRole('button', { name: '提交运行' })).toBeDisabled();
    expect(api.createAgentThread).not.toHaveBeenCalled();
    await enterAndSubmit('  明确提交的文本  ');
    await waitFor(() => expect(api.createAgentThreadRun).toHaveBeenCalledWith('3001',
      expect.objectContaining({ content: { text: '明确提交的文本' } })));
  });

  it('restores custom JSON independently when the original text was empty', async () => {
    const { creation } = recoveryKeys();
    api.createAgentThread.mockRejectedValueOnce(new Error('创建请求中断')).mockResolvedValue({ threadId: '3001' });
    const first = show();
    fireEvent.change(screen.getByLabelText('用户消息'), { target: { value: '' } });
    fireEvent.click(screen.getByText('高级：完整 JSON 消息'));
    fireEvent.change(await screen.findByLabelText('用户消息 JSON键 1'), { target: { value: 'question' } });
    fireEvent.change(screen.getByLabelText('用户消息 JSON值 1'), { target: { value: '独立 JSON 消息' } });
    fireEvent.click(screen.getByRole('button', { name: '提交运行' }));
    await screen.findByText('创建请求中断');
    expect(JSON.parse(sessionStorage.getItem(creation)!)).toMatchObject({ text: '', content: { question: '独立 JSON 消息' } });
    first.unmount();
    show();
    expect(await screen.findByLabelText('用户消息 JSON值 1')).toHaveValue('独立 JSON 消息');
    fireEvent.click(screen.getByRole('button', { name: '按原请求重试' }));
    await waitFor(() => expect(api.createAgentThreadRun).toHaveBeenCalledWith('3001',
      expect.objectContaining({ content: { question: '独立 JSON 消息' } })));
    expect(api.createAgentThread.mock.calls[1]).toEqual(api.createAgentThread.mock.calls[0]);
  });

  it('freezes advanced JSON controls while retrying an unknown submission', async () => {
    api.createAgentThreadRun.mockRejectedValueOnce(new Error('JSON响应丢失')).mockResolvedValue({ runId: '6001', threadId: '3001' });
    show();
    fireEvent.click(screen.getByText('高级：完整 JSON 消息'));
    const keyInput = await screen.findByLabelText('用户消息 JSON键 1');
    expect(keyInput).not.toBeDisabled();
    await enterAndSubmit();
    await screen.findByText('JSON响应丢失');
    expect(keyInput).toBeDisabled();
    expect(screen.getByRole('button', { name: /新增字段/ })).toBeDisabled();
    fireEvent.click(await screen.findByRole('button', { name: '按原请求重试' }));
    await waitFor(() => expect(api.createAgentThreadRun).toHaveBeenCalledTimes(2));
    expect(api.createAgentThreadRun.mock.calls[1]).toEqual(api.createAgentThreadRun.mock.calls[0]);
  });

  it('keeps edits when definition objects refresh', async () => {
    const view = show();
    fireEvent.change(screen.getByLabelText('用户消息'), { target: { value: '不要重置草稿' } });
    view.rerender(<AntdApp><RunCreateDrawer open definitions={definitions.map((item) => ({ ...item }))} onClose={vi.fn()} onCreated={vi.fn()} /></AntdApp>);
    expect(screen.getByLabelText('用户消息')).toHaveValue('不要重置草稿');
  });

  it('does not mistake a staged latest release for a runnable alias', async () => {
    api.getAgentDefinition.mockResolvedValue({ definition: definitions[1], releases: [{ releaseId: '2001', status: 'STAGED' }],
      aliases: [{ aliasCode: 'prod', status: 'ACTIVE', releaseId: '2001' }] });
    show();
    expect(await screen.findByText(/没有可运行的已发布入口/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '提交运行' })).toBeDisabled();
    expect(api.createAgentThread).not.toHaveBeenCalled();
  });
});
