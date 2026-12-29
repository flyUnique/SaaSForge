import { renderWithDesign as render } from '../../test-support/renderWithDesign';
vi.mock('../../features/auth/AuthProvider', () => ({ useAuth: () => ({
  me: {
    app: { appId: '2' }, tenant: { tenantId: '9', tenantType: 'ADMIN' },
    principal: { principalType: 'SYS_USER', principalId: '1', displayName: 'Fixture', userType: 'INTERNAL' },
    roleCodes: permissions.roles, permissionCodes: permissions.codes,
    dataScopes: permissions.scopes.map(resourceCode => ({ resourceCode, scopeType: 'ALL', bindingId: null })),
    primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER'
  },
  sessionVersion: 'test-session', rolesSet: new Set(permissions.roles),
  permissionsSet: new Set(permissions.codes), isAuthenticated: true
}) }));
import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App as AntdApp } from 'antd';
import { MemoryRouter, Route, Routes, useLocation, useNavigate } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { AgentStudioPage } from './AgentStudioPage';
import type { AgentConversationHead, AgentRunStatus } from '../../entities/agent/types';
import { rememberAgentSend } from '../../features/agent-console/agentSendConfirmation';
import { clearAuthSession, replaceAuthSession } from '../../shared/api/authSessionStorage';
import { ApiError } from '../../shared/api/httpClient';
import { saveSessionRecovery } from '../../shared/api/sessionRecoveryStorage';

const agentApiMock = vi.hoisted(() => ({
  cancelAgentRun: vi.fn(),
  deleteAgentStudioDraft: vi.fn(),
  findAgentDraftDeletion: vi.fn(),
  getAgentStudio: vi.fn(),
  copyAgentDefinition: vi.fn(),
  createAgentStudioSchedule: vi.fn(),
  getAgentConversation: vi.fn(),
  streamAgentConversation: vi.fn(),
  getAgentDefinition: vi.fn().mockResolvedValue({
    definition: { definitionId: '10', code: 'support', name: 'Support Agent' },
    aliases: []
  }),
  listAgentStudioResources: vi.fn().mockResolvedValue({
    models: [], capabilities: [], skills: [], boundSkills: []
  }),
  listAgentStudioSchedules: vi.fn(),
  listAgentStudioVersions: vi.fn(),
  optimizeAgentStudioPrompt: vi.fn(),
  previewAgentStudioDraft: vi.fn(),
  getAgentStudioPreviewReceipt: vi.fn(),
  publishAgentStudioDraft: vi.fn(),
  resetAgentStudioDraft: vi.fn(),
  rollbackAgentStudioAlias: vi.fn(),
  setAgentStudioScheduleEnabled: vi.fn(),
  validateAgentStudioDraftOnServer: vi.fn()
}));
const studioState = vi.hoisted(() => ({
  canPreview: true, previewAvailable: true, saveState: 'saved', loadError: undefined as string | undefined,
  versionNo: '1', saveNow: vi.fn(), updateContent: vi.fn(), instruction: 'Help the user.'
}));
const permissions = vi.hoisted(() => ({
  denied: [] as string[], roles: ['SUPER_ADMIN'], codes: [] as string[], scopes: [] as string[]
}));

vi.mock('../../shared/api/agentApi', async importOriginal => ({
  ...await importOriginal<typeof import('../../shared/api/agentApi')>(), ...agentApiMock
}));
vi.mock('../../features/agent-studio/useAgentDraft', () => ({
  useAgentDraft: () => ({
    content: { ...draftContent(), systemInstruction: studioState.instruction },
    currentVersion: () => studioState.versionNo,
    draft: { definitionId: '10', versionNo: studioState.versionNo },
    loadError: studioState.loadError,
    loading: false,
    replaceDraft: vi.fn(),
    retrySave: vi.fn(),
    saveError: undefined,
    saveNow: studioState.saveNow,
    saveState: studioState.saveState,
    shell: {
      permissions: { canManage: true, canPreview: studioState.canPreview, canPublish: true },
      previewAvailable: studioState.previewAvailable,
      studioAvailable: true
    },
    updateContent: studioState.updateContent
  })
}));
vi.mock('../../features/permissions/usePermission', () => ({
  usePermission: (values: string[]) => !values.some((value) => permissions.denied.includes(value))
}));
vi.mock('../../features/agent-console/AgentRunDetailDrawer', () => ({
  AgentRunDetailDrawer: ({ onConversation }: { onConversation: (threadId: string, runId: string) => void }) => (
    <button type="button" onClick={() => onConversation('20', 'run-30')}>模拟查看会话</button>
  )
}));
vi.mock('../../features/agent-console/AgentConversationDrawer', () => ({
  AgentConversationDrawer: ({ open, threadId, initialRunId, readOnlyReason }: { open: boolean; threadId?: string; initialRunId?: string; readOnlyReason?: string }) =>
    open ? <div>会话 {threadId} / Run {initialRunId}{readOnlyReason ? <p>{readOnlyReason}</p> : null}</div> : null
}));

describe('AgentStudioPage', () => {
  beforeEach(() => {
    agentApiMock.copyAgentDefinition.mockReset();
    agentApiMock.optimizeAgentStudioPrompt.mockReset();
    agentApiMock.getAgentStudioPreviewReceipt.mockReset().mockResolvedValue(null);
    studioState.canPreview = true;
    studioState.previewAvailable = true;
    studioState.saveState = 'saved';
    studioState.loadError = undefined;
    studioState.versionNo = '1';
    studioState.instruction = 'Help the user.';
    permissions.denied = [];
    permissions.roles = ['SUPER_ADMIN'];
    permissions.codes = [];
    permissions.scopes = [];
    studioState.saveNow.mockResolvedValue(undefined);
    agentApiMock.previewAgentStudioDraft.mockReset().mockResolvedValue({
      threadId: '20', inputMessageId: 'message-21', runId: 'run-30', messageSequence: '1',
      status: 'QUEUED', threadCreated: true, idempotentReplay: false
    });
    agentApiMock.validateAgentStudioDraftOnServer.mockResolvedValue({ valid: true, issues: [] });
    agentApiMock.publishAgentStudioDraft.mockResolvedValue({ releaseNo: '1', aliasCode: 'prod' });
    agentApiMock.listAgentStudioVersions.mockResolvedValue({ releases: [], aliases: [] });
    agentApiMock.listAgentStudioSchedules.mockResolvedValue([]);
    agentApiMock.getAgentConversation.mockReset().mockResolvedValue(previewSnapshot());
    agentApiMock.streamAgentConversation.mockReset().mockImplementation((_id, _handler, options) => {
      options.onOpen();
      return new Promise(() => {});
    });
  });
  afterEach(() => {
    cleanup();
    clearAuthSession();
    sessionStorage.clear();
    vi.clearAllMocks();
  });

  it('identifies the studio without requesting a definition outside the current scope', () => {
    permissions.roles = [];
    agentApiMock.getAgentDefinition.mockClear();
    renderStudio();
    expect(screen.getByRole('heading', { level: 1, name: 'Agent Studio' })).toBeVisible();
    expect(screen.getByText('当前身份无法读取 Agent 定义')).toBeVisible();
    expect(agentApiMock.getAgentDefinition).not.toHaveBeenCalled();
  });

  it('allows a read and delete operator to review only the summary and retry exactly the uncertain deletion', async () => {
    permissions.denied = ['agent:definition:manage'];
    const summary = { definition: { definitionId: '10', name: '示例', code: 'demo', metadataScope: 'TENANT', lastReleaseNo: 0 },
      draft: { persisted: true, draftId: '33', versionNo: '4' } };
    agentApiMock.getAgentStudio.mockResolvedValueOnce(summary)
      .mockResolvedValueOnce({ ...summary, draft: { persisted: false, versionNo: '5' } });
    agentApiMock.findAgentDraftDeletion.mockRejectedValueOnce(new ApiError('validation', 'missing', 404, 'AGENT_DRAFT_DELETE_NOT_FOUND'));
    agentApiMock.deleteAgentStudioDraft.mockRejectedValueOnce(new ApiError('network', '无法连接'))
      .mockResolvedValueOnce({ actionId: '36' });
    renderStudio();
    fireEvent.click(await screen.findByRole('button', { name: '删除未提交草稿' }));
    expect(agentApiMock.listAgentStudioResources).not.toHaveBeenCalled();
    expect(screen.getByRole('button', { name: '继续删除' })).toBeDisabled();
    fireEvent.change(screen.getByRole('textbox', { name: '删除原因' }), { target: { value: '撤销测试配置' } });
    fireEvent.click(screen.getByRole('button', { name: '继续删除' }));
    expect(agentApiMock.deleteAgentStudioDraft).not.toHaveBeenCalled();
    fireEvent.click(await screen.findByRole('button', { name: '永久删除' }));
    await waitFor(() => expect(screen.getByText(/删除结果尚未确认/)).toBeVisible());
    expect(agentApiMock.findAgentDraftDeletion).toHaveBeenCalledWith({ definitionId: '10',
      metadataScope: 'TENANT', draftId: '33', expectedVersionNo: '4', idempotencyKey: expect.any(String) });
    expect(screen.getByRole('textbox', { name: '删除原因' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: '按原请求重试' }));
    fireEvent.click(await screen.findByRole('button', { name: '永久删除' }));
    expect(await screen.findByText('暂无已保存的草稿')).toBeVisible();
    const [first, second] = agentApiMock.deleteAgentStudioDraft.mock.calls;
    expect(first).toEqual(['10', { metadataScope: 'TENANT', draftId: '33', expectedVersionNo: '4',
      reason: '撤销测试配置', idempotencyKey: expect.any(String) }]);
    expect(second).toEqual(first);
    expect(agentApiMock.deleteAgentStudioDraft).toHaveBeenCalledTimes(2);
  });

  it('offers normal preview and schedules without built-in knowledge, memory or evaluation management', async () => {
    const user = userEvent.setup();
    renderStudio();
    expect(screen.getByRole('button', { name: '发送消息' })).toBeEnabled();
    expect(screen.queryByRole('tab', { name: '知识与记忆' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /运行计划/ }));
    expect(screen.queryByRole('textbox', { name: '评测数据集版本 ID' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '启动评测' })).not.toBeInTheDocument();
    expect(screen.getByRole('region', { name: 'Agent 运行计划' })).toBeInTheDocument();
    expect(screen.queryByRole('textbox', { name: '计划名称' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '新建运行计划' }));
    expect(screen.getByRole('button', { name: '创建并启用' })).toBeInTheDocument();
  });

  it('keeps schedule values when an alias is unavailable and can save without starting', async () => {
    agentApiMock.createAgentStudioSchedule.mockRejectedValueOnce(
      new ApiError('validation', 'AGENT_SCHEDULE_ALIAS_UNAVAILABLE', 409, 'AGENT_SCHEDULE_ALIAS_UNAVAILABLE'));
    renderStudio();
    fireEvent.click(screen.getByRole('button', { name: /运行计划/ }));
    fireEvent.click(await screen.findByRole('button', { name: '新建运行计划' }));
    const form = within(await screen.findByRole('dialog', { name: '新建运行计划' }));
    const alias = form.getByRole('textbox', { name: '运行别名' });
    expect(alias).toHaveValue('prod');
    fireEvent.change(alias, { target: { value: 'nightly' } });
    const input = form.getByRole('textbox', { name: '定时输入 JSON' });
    fireEvent.change(input, { target: { value: '{' } });
    fireEvent.click(form.getByRole('button', { name: '创建并启用' }));
    expect(await form.findByText(/请检查定时输入的 JSON 格式/)).toBeVisible();
    expect(input).toHaveAccessibleDescription(/请检查定时输入的 JSON 格式/);
    expect(agentApiMock.createAgentStudioSchedule).not.toHaveBeenCalled();
    fireEvent.change(input, { target: { value: '{"text":"hello"}' } });
    fireEvent.click(form.getByRole('button', { name: '创建并启用' }));
    expect(await form.findByText(/别名或依赖不可用/)).toBeVisible();
    expect(alias).toHaveAccessibleDescription(/别名或依赖不可用/);
    expect(input).not.toHaveAttribute('aria-invalid', 'true');
    expect(alias).toHaveValue('nightly');
    expect(input).toHaveValue('{"text":"hello"}');
    fireEvent.click(form.getByRole('checkbox', { name: '创建后立即启用' }));
    agentApiMock.createAgentStudioSchedule.mockResolvedValueOnce({
      bindingId: '20', name: '每日 Agent 运行', aliasName: 'nightly', status: 'DISABLED'
    });
    fireEvent.click(form.getByRole('button', { name: '保存为停用' }));
    await waitFor(() => expect(agentApiMock.createAgentStudioSchedule).toHaveBeenLastCalledWith('10',
      expect.objectContaining({ enabled: false, aliasName: 'nightly', input: { text: 'hello' } })));
    expect(await screen.findByRole('switch', { name: '每日 Agent 运行启停' })).not.toBeChecked();
    expect(screen.getByRole('textbox', { name: '发布别名', hidden: true })).toHaveValue('prod');
  });

  it('preserves schedule input when cancel is refused and a create fails, with exact payload and pending lock', async () => {
    let reject!: (error: Error) => void;
    agentApiMock.createAgentStudioSchedule.mockImplementationOnce(() => new Promise<never>((_resolve, fail) => { reject = fail; }));
    renderStudio(); fireEvent.click(screen.getByRole('button', { name: /运行计划/ }));
    fireEvent.click(await screen.findByRole('button', { name: '新建运行计划' }));
    const dialog = await screen.findByRole('dialog', { name: '新建运行计划' });
    fireEvent.change(within(dialog).getByRole('textbox', { name: '计划名称' }), { target: { value: 'Daily check' } });
    fireEvent.click(within(dialog).getByRole('button', { name: '取消计划编辑' }));
    fireEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
    expect(within(dialog).getByRole('textbox', { name: '计划名称' })).toHaveValue('Daily check');
    const submit = within(dialog).getByRole('button', { name: '创建并启用' }); fireEvent.click(submit); fireEvent.click(submit);
    await waitFor(() => expect(agentApiMock.createAgentStudioSchedule).toHaveBeenCalledTimes(1));
    expect(agentApiMock.createAgentStudioSchedule).toHaveBeenCalledWith('10', { name: 'Daily check', aliasName: 'prod', cronExpression: '0 0 9 * * ?', timezone: 'Asia/Shanghai', input: { text: '请执行例行任务' }, enabled: true });
    expect(within(dialog).getByRole('button', { name: '取消计划编辑' })).toBeDisabled();
    const unload = new Event('beforeunload', { cancelable: true }); window.dispatchEvent(unload); expect(unload.defaultPrevented).toBe(true);
    await act(async () => reject(new Error('schedule rejected')));
    expect(await within(dialog).findByText('schedule rejected')).toBeVisible();
    expect(within(dialog).getByRole('textbox', { name: '计划名称' })).toHaveValue('Daily check');
  });

  it.each(['dirty', 'failed', 'conflict', 'saving', 'invalid'])('protects %s content when leaving Studio', async state => {
    studioState.saveState = state === 'invalid' ? 'saved' : state;
    renderStudio();
    if (state === 'invalid') fireEvent.change(screen.getByLabelText('输出 JSON Schema'), { target: { value: '{' } });
    const unload = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(unload);
    expect(unload.defaultPrevented).toBe(true);
    fireEvent.click(screen.getByRole('button', { name: '返回 Agent 管理' }));
    if (state === 'saving') expect(screen.queryByText('离开当前页面？')).not.toBeInTheDocument();
    else fireEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
    expect(screen.getByText('当前页面 /platform/agents/10/studio')).toBeVisible();
  });

  it.each(['恢复为草稿', '回滚 prod'])('does not write before explicit confirmation of %s', async label => {
    agentApiMock.listAgentStudioVersions.mockResolvedValueOnce({ releases: [
      { releaseId: '700', releaseNo: 7, status: 'ACTIVE', content: {}, capabilityBindings: [], skillBindings: [] }
    ], aliases: [] });
    renderStudio();
    fireEvent.click(screen.getByRole('button', { name: /发布与别名/ }));
    fireEvent.click(await screen.findByRole('button', { name: label }));
    const dialog = await screen.findByRole('dialog', { name: /确认(回滚|恢复)/ });
    expect(dialog).toHaveTextContent(/Support Agent.*版本 7/);
    fireEvent.click(within(dialog).getByRole('button', { name: '取消操作' }));
    expect(agentApiMock.resetAgentStudioDraft).not.toHaveBeenCalled();
    expect(agentApiMock.rollbackAgentStudioAlias).not.toHaveBeenCalled();
  });

  it('lists actual release facts and keeps the original restore and rollback actions', async () => {
    agentApiMock.listAgentStudioVersions.mockResolvedValueOnce({ releases: [{ releaseId: '9007199254740993999', releaseNo: 2, status: 'ACTIVE', createdAt: '2026-11-02', contentHash: 'abcd', content: { modelProfileCode: 'model' }, capabilityBindings: [], skillBindings: [] }], aliases: [] });
    renderStudio(); fireEvent.click(screen.getByRole('button', { name: /发布与别名/ }));
    const table = await screen.findByRole('region', { name: 'Agent 发布版本' });
    expect(await within(table).findByText('9007199254740993999')).toBeVisible();
    expect(within(table).getByRole('button', { name: '恢复为草稿' })).toBeEnabled();
    expect(within(table).getByRole('button', { name: '回滚 prod' })).toBeEnabled();
  });

  it('waits for the current schedule list before allowing a new schedule to be created', async () => {
    const pending = deferred<unknown[]>(); agentApiMock.listAgentStudioSchedules.mockReturnValueOnce(pending.promise);
    renderStudio(); fireEvent.click(screen.getByRole('button', { name: /运行计划/ }));
    const create = await screen.findByRole('button', { name: '新建运行计划' }); expect(create).toBeDisabled(); fireEvent.click(create);
    expect(screen.queryByRole('dialog', { name: '新建运行计划' })).not.toBeInTheDocument();
    await act(async () => pending.resolve([])); await waitFor(() => expect(create).toBeEnabled());
    fireEvent.click(create); await waitFor(() => expect(screen.getByRole('dialog', { name: '新建运行计划' })).toBeVisible());
  });

  it('recovers a preview whose response was lost after refreshing Studio', async () => {
    replaceAuthSession({ accessToken: 'fixture-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    agentApiMock.previewAgentStudioDraft.mockRejectedValueOnce(new Error('预览响应中断'));
    const first = renderStudio();
    fireEvent.click(screen.getByRole('button', { name: '发送消息' }));
    await screen.findByText('预览响应中断');
    const key = agentApiMock.previewAgentStudioDraft.mock.calls[0][1].idempotencyKey;
    first.unmount();
    agentApiMock.getAgentStudioPreviewReceipt.mockResolvedValue({
      threadId: '20', inputMessageId: 'message-21', runId: 'run-30', messageSequence: '1',
      status: 'QUEUED', threadCreated: false, idempotentReplay: true });
    renderStudio();
    await screen.findByText('预览会话 · 草稿 v1');
    expect(agentApiMock.getAgentStudioPreviewReceipt).toHaveBeenCalledWith('10', key, undefined);
    expect(agentApiMock.previewAgentStudioDraft).toHaveBeenCalledTimes(1);
  });

  it('holds a malformed preview for review before saving or posting and leaves other targets untouched', async () => {
    const { version } = replaceAuthSession({ accessToken: 'fixture-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const prefix = `saasforge.agent.pending-send:${version}`;
    sessionStorage.setItem(`${prefix}:preview:10`, JSON.stringify({ key: 'attempt', text: '缺少版本号' }));
    sessionStorage.setItem(`${prefix}:preview:11`, 'another');
    renderStudio();
    const inspect = await screen.findByRole('button', { name: '检查核对记录' });
    const input = screen.getByLabelText('预览消息');
    expect(input).toBeDisabled();
    expect(screen.getByRole('button', { name: '发送消息' })).toBeDisabled();
    fireEvent.keyDown(input, { key: 'Enter', keyCode: 13 });
    fireEvent.click(inspect);
    fireEvent.click(await screen.findByRole('button', { name: '仅清除损坏记录' }));
    await waitFor(() => expect(input).toBeEnabled());
    expect(input).toHaveFocus();
    expect(sessionStorage.getItem(`${prefix}:preview:10`)).toBeNull();
    expect(sessionStorage.getItem(`${prefix}:preview:11`)).toBe('another');
    expect(studioState.saveNow).not.toHaveBeenCalled();
    expect(agentApiMock.getAgentStudioPreviewReceipt).not.toHaveBeenCalled();
    expect(agentApiMock.previewAgentStudioDraft).not.toHaveBeenCalled();
  });

  it('treats IME selection, repeats and Shift+Enter as editing rather than sending a preview', async () => {
    renderStudio();
    const input = await screen.findByLabelText('预览消息');
    await act(async () => {
      for (const key of [{ isComposing: true }, { keyCode: 229 }, { repeat: true }, { shiftKey: true }]) {
        fireEvent.keyDown(input, { key: 'Enter', keyCode: 13, ...key });
      }
    });
    expect(studioState.saveNow).not.toHaveBeenCalled();
    expect(agentApiMock.previewAgentStudioDraft).not.toHaveBeenCalled();
    fireEvent.keyDown(input, { key: 'Enter', keyCode: 13 });
    await waitFor(() => expect(agentApiMock.previewAgentStudioDraft).toHaveBeenCalledOnce());
  });

  it('can retry a persisted preview send that never reached the server when history is unavailable', async () => {
    replaceAuthSession({ accessToken: 'fixture-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    saveSessionRecovery('saasforge.agent.preview-selection', '10', { threadId: '20', draftVersion: '1' });
    const intent = rememberAgentSend('preview:10', { threadId: '20', draftVersion: '1', text: '原预览输入' });
    agentApiMock.getAgentConversation.mockRejectedValue(new ApiError('permission', '历史读取范围已撤销', 403, 'AUTH_FORBIDDEN'));
    renderStudio();
    await screen.findByText('历史读取范围已撤销');
    await waitFor(() => expect(agentApiMock.getAgentStudioPreviewReceipt).toHaveBeenCalledWith('10', intent.key, '20'));
    fireEvent.click(screen.getByRole('button', { name: '核对预览结果' }));
    await waitFor(() => expect(agentApiMock.getAgentStudioPreviewReceipt).toHaveBeenCalledTimes(2));
    expect(await screen.findByText(/暂未查到消息回执/)).toBeVisible();
    expect(studioState.saveNow).not.toHaveBeenCalled();
    expect(agentApiMock.previewAgentStudioDraft).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '重试原消息' }));
    await waitFor(() => expect(agentApiMock.previewAgentStudioDraft).toHaveBeenCalledWith('10', {
      threadId: '20', expectedDraftVersionNo: '1', idempotencyKey: intent.key, content: { text: '原预览输入' }
    }));
  });

  it('recovers the original receipt if it commits between a receipt lookup and a stale retry', async () => {
    const receipt = { threadId: '20', inputMessageId: 'message-21', runId: 'run-30',
      messageSequence: '1', status: 'QUEUED', threadCreated: false, idempotentReplay: true };
    agentApiMock.previewAgentStudioDraft.mockRejectedValueOnce(new Error('预览响应中断'))
      .mockImplementationOnce(async () => {
        agentApiMock.getAgentStudioPreviewReceipt.mockResolvedValue(receipt);
        throw new ApiError('validation', '草稿版本变化', 409, 'AGENT_DRAFT_VERSION_CONFLICT');
      });
    renderStudio();
    fireEvent.click(screen.getByRole('button', { name: '发送消息' }));
    await screen.findByText('预览响应中断');
    expect(screen.queryByRole('button', { name: '发送消息' })).not.toBeInTheDocument();
    fireEvent.keyDown(screen.getByRole('textbox', { name: '预览消息' }), { key: 'Enter', keyCode: 13 });
    fireEvent.click(screen.getByRole('button', { name: '核对预览结果' }));
    await screen.findByText(/暂未查到消息回执/);
    expect(agentApiMock.previewAgentStudioDraft).toHaveBeenCalledOnce();
    expect(studioState.saveNow).toHaveBeenCalledOnce();
    fireEvent.click(screen.getByRole('button', { name: '重试原消息' }));
    await screen.findByText('预览会话 · 草稿 v1');
    expect(agentApiMock.previewAgentStudioDraft.mock.calls[1]).toEqual(agentApiMock.previewAgentStudioDraft.mock.calls[0]);
    expect(screen.queryByText('草稿版本变化')).not.toBeInTheDocument();
  });

  it('lets the user edit and resend a definitively rejected preview', async () => {
    agentApiMock.previewAgentStudioDraft.mockRejectedValueOnce(
      new ApiError('validation', '预览输入校验失败', 400, 'BAD_REQUEST'));
    renderStudio();
    const field = screen.getByRole('textbox', { name: '预览消息' });
    fireEvent.change(field, { target: { value: '原预览输入' } });
    fireEvent.click(screen.getByRole('button', { name: '发送消息' }));
    await screen.findByText('预览输入校验失败');
    const edited = screen.getByRole('textbox', { name: '预览消息' });
    expect(edited).toHaveValue('原预览输入');
    expect(edited).toBeEnabled();
    fireEvent.change(edited, { target: { value: '已修改预览输入' } });
    fireEvent.click(screen.getByRole('button', { name: '发送消息' }));
    await screen.findByText('预览会话 · 草稿 v1');
    expect(agentApiMock.previewAgentStudioDraft.mock.calls[1][1]).toMatchObject({ content: { text: '已修改预览输入' } });
    expect(agentApiMock.previewAgentStudioDraft.mock.calls[1][1].idempotencyKey)
      .not.toBe(agentApiMock.previewAgentStudioDraft.mock.calls[0][1].idempotencyKey);
  });

  it('keeps prior turns on the same draft and uses a fresh thread after the draft version changes', async () => {
    const first = { threadId: '20', inputMessageId: 'message-21', runId: 'run-30', messageSequence: '1',
      status: 'QUEUED', threadCreated: true, idempotentReplay: false };
    agentApiMock.previewAgentStudioDraft
      .mockResolvedValueOnce(first)
      .mockImplementationOnce(async () => {
        const old = previewSnapshot();
        const next = previewSnapshot('SUCCEEDED', '20', 'run-31', 3, '同一会话的第二轮回答');
        agentApiMock.getAgentConversation.mockResolvedValue({ ...next,
          runs: [...old.runs, ...next.runs], messages: [...old.messages, ...next.messages] });
        return { ...first, runId: 'run-31', inputMessageId: 'message-23', messageSequence: '3', threadCreated: false };
      })
      .mockImplementationOnce(async () => {
        agentApiMock.getAgentConversation.mockResolvedValue(previewSnapshot('SUCCEEDED', '40', 'run-50', 1, '新草稿的回答'));
        return { ...first, threadId: '40', runId: 'run-50' };
      });
    const user = userEvent.setup();
    const view = renderStudio();

    await user.click(screen.getByRole('button', { name: '发送消息' }));
    expect(await screen.findByText('已完成的实际回答')).toBeInTheDocument();
    fireEvent.change(screen.getByRole('textbox', { name: '预览消息' }), { target: { value: '第二轮问题' } });
    await user.click(screen.getByRole('button', { name: '发送消息' }));
    expect(await screen.findByText('同一会话的第二轮回答')).toBeInTheDocument();
    expect(screen.getByText('已完成的实际回答')).toBeInTheDocument();
    expect(agentApiMock.previewAgentStudioDraft.mock.calls[1]?.[1]).toMatchObject({ expectedDraftVersionNo: '1', threadId: '20' });

    studioState.versionNo = '2';
    view.rerender(studio());
    expect(screen.getByText('下一次发送将用当前草稿创建新预览会话。')).toBeInTheDocument();
    fireEvent.change(screen.getByRole('textbox', { name: '预览消息' }), { target: { value: '新版本问题' } });
    await user.click(screen.getByRole('button', { name: '发送消息' }));
    expect(await screen.findByText('新草稿的回答')).toBeInTheDocument();
    expect(screen.getByText('预览会话 · 草稿 v2')).toBeInTheDocument();
    expect(screen.queryByText('已完成的实际回答')).not.toBeInTheDocument();
    expect(agentApiMock.previewAgentStudioDraft.mock.calls[2]?.[1]).toMatchObject({ expectedDraftVersionNo: '2', threadId: undefined });
  });

  it('opens the real conversation surface from a run detail', async () => {
    const user = userEvent.setup();
    renderStudio();

    await user.click(screen.getByRole('button', { name: '模拟查看会话' }));

    expect(screen.getByText('会话 20 / Run run-30')).toBeInTheDocument();
    expect(screen.getByText('预览会话仅供查看，请在预览输入框发送新消息。')).toBeInTheDocument();
  });

  it('restores the preview selection after reload and lets the user explicitly start fresh', async () => {
    const { version } = replaceAuthSession({ accessToken: 'fixture-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const user = userEvent.setup();
    const first = renderStudio();
    await user.click(screen.getByRole('button', { name: '发送消息' }));
    await screen.findByText('已完成的实际回答');
    const storageKey = `saasforge.agent.preview-selection:${version}:10`;
    expect(JSON.parse(sessionStorage.getItem(storageKey)!)).toEqual({ threadId: '20', draftVersion: '1' });
    first.unmount();
    renderStudio();
    await screen.findByText('已完成的实际回答');
    expect(agentApiMock.previewAgentStudioDraft).toHaveBeenCalledTimes(1);
    await user.click(screen.getByRole('button', { name: '新建预览会话' }));
    expect(screen.queryByText('已完成的实际回答')).not.toBeInTheDocument();
    expect(sessionStorage.getItem(storageKey)).toBeNull();
    expect(screen.getByRole('textbox', { name: '预览消息' })).toHaveFocus();
    fireEvent.change(screen.getByRole('textbox', { name: '预览消息' }), { target: { value: '新预览' } });
    await user.click(screen.getByRole('button', { name: '发送消息' }));
    await screen.findByText('已完成的实际回答');
    expect(agentApiMock.previewAgentStudioDraft.mock.calls[1]?.[1]).toMatchObject({ expectedDraftVersionNo: '1', threadId: undefined });
  });

  it('updates the current turn on stream events and renders only the accepted final answer', async () => {
    const running = previewSnapshot('RUNNING');
    agentApiMock.getAgentConversation.mockResolvedValue(running);
    const user = userEvent.setup();
    renderStudio();
    await user.click(screen.getByRole('button', { name: '发送消息' }));
    expect(await screen.findByText('执行中')).toBeInTheDocument();
    expect(screen.queryByText('已完成的实际回答')).not.toBeInTheDocument();
    const publish = agentApiMock.streamAgentConversation.mock.calls[0][1];
    const model: AgentConversationHead = { ...running.head, cursor: 'model', latestRun: { ...running.head.latestRun, phase: 'MODEL' } };
    await act(async () => publish({ type: 'conversation', head: model }));
    expect(screen.getByText('模型处理中')).toBeInTheDocument();
    const completed = previewSnapshot();
    agentApiMock.getAgentConversation.mockResolvedValue(completed);
    await act(async () => publish({ type: 'conversation', head: completed.head }));
    expect(await screen.findByText('已完成的实际回答')).toBeInTheDocument();
    expect(screen.queryByText('模型处理中')).not.toBeInTheDocument();
  });

  it.each([false, true])('honors the continuation decision after cancelling in Studio (blocked=%s)', async (blocked) => {
    const running = previewSnapshot('RUNNING');
    agentApiMock.getAgentConversation.mockResolvedValue(running);
    const cancelled = previewSnapshot('CANCELLED');
    const afterCancel = { ...cancelled, head: { ...cancelled.head,
      continuationBlockCode: blocked ? 'AGENT_SESSION_EXECUTION_BLOCKED' : undefined } };
    agentApiMock.cancelAgentRun.mockImplementationOnce(async () => {
      agentApiMock.getAgentConversation.mockResolvedValue(afterCancel);
    });
    const user = userEvent.setup();
    renderStudio();
    await user.click(screen.getByRole('button', { name: '发送消息' }));
    await screen.findByText('执行中');
    await user.click(screen.getByRole('button', { name: '取消运行' }));
    await screen.findByText('已取消');
    expect(agentApiMock.cancelAgentRun).toHaveBeenCalledWith('run-30', expect.any(String));

    fireEvent.change(screen.getByRole('textbox', { name: '预览消息' }), { target: { value: '取消后的问题' } });
    const send = screen.getByRole('button', { name: '发送消息' });
    if (blocked) {
      expect(send).toBeDisabled();
      await user.click(screen.getByRole('button', { name: '新建预览会话' }));
    }
    await user.click(send);
    await waitFor(() => expect(agentApiMock.previewAgentStudioDraft).toHaveBeenCalledTimes(2));
    expect(agentApiMock.previewAgentStudioDraft.mock.calls[1][1]).toMatchObject({
      threadId: blocked ? undefined : '20', content: { text: '取消后的问题' }
    });
  });

  it('makes preview history keyboard focusable and can jump to the latest message inside it', async () => {
    const user = userEvent.setup();
    renderStudio();
    await user.click(screen.getByRole('button', { name: '发送消息' }));
    await screen.findByText('已完成的实际回答');
    const history = screen.getByRole('region', { name: '预览对话记录' });
    const jump = screen.getByRole('button', { name: '跳到最新消息' });
    expect(history).toHaveAttribute('tabindex', '0');
    expect(jump).toHaveAttribute('aria-controls', history.id);
    expect(within(history).getByText('已完成的实际回答')).toBeVisible();
    Object.defineProperty(history, 'scrollHeight', { value: 960 });
    await user.click(jump);
    expect(history).toHaveFocus();
    expect(history.scrollTop).toBe(960);
  });

  it.each([['WAITING_APPROVAL', '等待审批'], ['FAILED', '执行失败'], ['EXPIRED', '已超时'], ['CANCELLED', '已取消']] as const)(
    'shows %s from the snapshot and retains the Trace link without an answer', async (status, label) => {
      agentApiMock.getAgentConversation.mockResolvedValue(previewSnapshot(status));
      const user = userEvent.setup(); renderStudio();
      await user.click(screen.getByRole('button', { name: '发送消息' }));
      expect(await screen.findByText(label)).toBeInTheDocument();
      expect(screen.getByRole('button', { name: '查看运行轨迹 run-30' })).toBeEnabled();
      expect(screen.queryByText('已完成的实际回答')).not.toBeInTheDocument();
    });

  it('stops with an unavailable result instead of waiting forever after success without acceptance', async () => {
    const snapshot = previewSnapshot('RUNNING');
    const latestRun = { ...snapshot.head.latestRun, status: 'SUCCEEDED' };
    agentApiMock.getAgentConversation.mockResolvedValue({ ...snapshot, head: { ...snapshot.head, latestRun }, runs: [latestRun] });
    const user = userEvent.setup(); renderStudio();
    await user.click(screen.getByRole('button', { name: '发送消息' }));
    expect(await screen.findByText('运行已结束，但最终结果当前不可用')).toBeInTheDocument();
    expect(screen.queryByText('已完成的实际回答')).not.toBeInTheDocument();
  });

  it('shows a retryable read failure without inventing an answer', async () => {
    agentApiMock.getAgentConversation.mockRejectedValueOnce(new Error('正文读取失败'));
    const user = userEvent.setup(); renderStudio();
    await user.click(screen.getByRole('button', { name: '发送消息' }));
    expect(await screen.findByText('正文读取失败')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '刷新预览对话' }));
    expect(await screen.findByText('已完成的实际回答')).toBeInTheDocument();
  });

  it.each(['permission', 'scope'])('can submit preview while suppressing history, stream and Trace without run %s', async missing => {
    permissions.roles = [];
    permissions.codes = ['agent:definition:read', 'agent:definition:manage', 'agent:definition:preview'];
    permissions.scopes = ['agent:definition'];
    if (missing === 'scope') permissions.codes.push('agent:run:read');
    else permissions.scopes.push('agent:run');
    const user = userEvent.setup(); renderStudio();
    await user.click(screen.getByRole('button', { name: '发送消息' }));
    expect(await screen.findByText('预览已提交')).toBeInTheDocument();
    expect(screen.getByText('当前账号没有读取预览会话的权限')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '查看运行轨迹 run-30' })).not.toBeInTheDocument();
    expect(agentApiMock.getAgentConversation).not.toHaveBeenCalled();
    expect(agentApiMock.streamAgentConversation).not.toHaveBeenCalled();
  });

  it.each([true, false])('returns focus to the composer or preview after receipt acceptance (available=%s)', async available => {
    studioState.previewAvailable = available;
    replaceAuthSession({ accessToken: 'fixture-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    rememberAgentSend('preview:10', { text: '已提交过的预览', draftVersion: '1' });
    renderStudio();
    await screen.findByText(/暂未查到消息回执/);
    const check = screen.getByRole('button', { name: '核对预览结果' });
    check.focus();
    agentApiMock.getAgentStudioPreviewReceipt.mockResolvedValueOnce({ threadId: '20', inputMessageId: '21', runId: '30',
      messageSequence: '1', status: 'QUEUED', threadCreated: false, idempotentReplay: true });
    fireEvent.click(check);
    await screen.findByText('预览会话 · 草稿 v1');
    const expected = available ? screen.getByRole('textbox', { name: '预览消息' }) : screen.getByRole('region', { name: '预览对话记录' });
    await waitFor(() => expect(expected).toHaveFocus());
    expect(agentApiMock.previewAgentStudioDraft).not.toHaveBeenCalled();
    expect(studioState.saveNow).not.toHaveBeenCalled();
  });

  it('only checks the original receipt when real previews have been turned off', async () => {
    studioState.previewAvailable = false;
    replaceAuthSession({ accessToken: 'fixture-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const request = rememberAgentSend('preview:10', { text: '已提交过的预览', draftVersion: '0' });
    renderStudio();
    await waitFor(() => expect(agentApiMock.getAgentStudioPreviewReceipt).toHaveBeenCalledOnce());
    const button = screen.getByRole('button', { name: '核对预览结果' });
    await waitFor(() => expect(button).toBeEnabled());
    fireEvent.click(button);
    await waitFor(() => expect(agentApiMock.getAgentStudioPreviewReceipt).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(button).toBeEnabled());
    expect(studioState.saveNow).not.toHaveBeenCalled();
    expect(agentApiMock.previewAgentStudioDraft).not.toHaveBeenCalled();
    expect(agentApiMock.getAgentStudioPreviewReceipt).toHaveBeenLastCalledWith('10', request.key, undefined);
    expect(button).toHaveAccessibleName('核对预览结果');
    expect(screen.queryByRole('button', { name: '重试原消息' })).not.toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: '预览消息' })).toBeDisabled();
  });

  it('does not send a preview with Enter when preview permission is absent', async () => {
    studioState.canPreview = false;
    const user = userEvent.setup(); renderStudio();
    expect(screen.getByRole('button', { name: '发送消息' })).toBeDisabled();
    expect(screen.getByRole('textbox', { name: '预览消息' })).toBeDisabled();
    await user.click(screen.getByRole('textbox', { name: '预览消息' }));
    await user.keyboard('{Enter}');
    expect(agentApiMock.previewAgentStudioDraft).not.toHaveBeenCalled();
    expect(screen.queryByText('预览会话 · 草稿 v1')).not.toBeInTheDocument();
  });

  it('clears the previous definition preview and ignores its late response after navigation', async () => {
    const pending = deferred<Awaited<ReturnType<typeof agentApiMock.previewAgentStudioDraft>>>();
    agentApiMock.previewAgentStudioDraft.mockReturnValueOnce(pending.promise);
    const user = userEvent.setup(); renderStudio();
    await user.click(screen.getByRole('button', { name: '发送消息' }));
    await waitFor(() => expect(agentApiMock.previewAgentStudioDraft).toHaveBeenCalled());
    await user.click(screen.getByRole('button', { name: '切换另一个 Agent' }));
    await act(async () => pending.resolve({ threadId: 'old-thread', runId: 'old-run', status: 'QUEUED' }));
    expect(screen.queryByText('Run old-run · Thread old-thread')).not.toBeInTheDocument();
    expect(screen.queryByText('预览会话 · 草稿 v1')).not.toBeInTheDocument();
  });

  it('clears completed previews when changing definitions', async () => {
    const user = userEvent.setup(); renderStudio();
    await user.click(screen.getByRole('button', { name: '发送消息' }));
    expect(await screen.findByText('预览会话 · 草稿 v1')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '切换另一个 Agent' }));
    expect(screen.queryByText('预览会话 · 草稿 v1')).not.toBeInTheDocument();
  });

  it('offers a working retry and a return exit when the draft fails to load', async () => {
    studioState.loadError = '读取草稿失败';
    const user = userEvent.setup(); renderStudio();
    expect(screen.getByText('读取草稿失败')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '返回 Agent 管理' })).toBeInTheDocument();
    studioState.loadError = undefined;
    await user.click(screen.getByRole('button', { name: '重新加载 Agent Studio' }));
    expect(screen.getByRole('textbox', { name: '人设与回复逻辑' })).toBeInTheDocument();
  });

  it('keeps invalid output schema text and prevents publishing the previously valid schema', async () => {
    const user = userEvent.setup(); renderStudio();
    const schema = screen.getByRole('textbox', { name: '输出 JSON Schema' });
    fireEvent.change(schema, { target: { value: '{"type":' } });
    fireEvent.blur(schema);
    await user.click(screen.getByRole('button', { name: /^发\s*布$/ }));
    expect(schema).toHaveValue('{"type":');
    expect(screen.getAllByRole('alert').some(alert => alert.textContent?.includes('JSON'))).toBe(true);
    expect(agentApiMock.publishAgentStudioDraft).not.toHaveBeenCalled();
  });

  it('keeps edited suggestions even when cleared and asks before discarding them', async () => {
    agentApiMock.optimizeAgentStudioPrompt.mockResolvedValue({ optimizedPrompt: '第一版建议', invocationId: '81' });
    const user = userEvent.setup();
    renderStudio();
    await user.click(screen.getByRole('button', { name: /优化指令/ }));
    const drawer = within(await screen.findByRole('dialog', { name: 'AI 指令优化' }));
    await user.click(drawer.getByRole('button', { name: /生成优化建议/ }));
    const field = await drawer.findByRole('textbox', { name: '优化后的指令' });
    fireEvent.change(field, { target: { value: '' } });
    expect(field).toBeInTheDocument();
    expect(drawer.getByRole('button', { name: '应用到草稿' })).toBeDisabled();
    fireEvent.change(field, { target: { value: '改写后的建议' } });
    await user.click(drawer.getByRole('button', { name: '清除建议' }));
    await user.click(await screen.findByRole('button', { name: '继续编辑' }));
    expect(field).toHaveValue('改写后的建议');
    await user.click(drawer.getByRole('button', { name: /生成优化建议/ }));
    await user.click(await screen.findByRole('button', { name: '继续编辑' }));
    expect(agentApiMock.optimizeAgentStudioPrompt).toHaveBeenCalledTimes(1);
    expect(field).toHaveValue('改写后的建议');
    await user.click(drawer.getByRole('button', { name: '应用到草稿' }));
    await waitFor(() => expect(screen.queryByRole('dialog', { name: 'AI 指令优化' })).not.toBeInTheDocument());
    expect(studioState.updateContent).toHaveBeenCalledTimes(1);
    const update = studioState.updateContent.mock.calls[0][0];
    expect(update(draftContent())).toEqual({ ...draftContent(), systemInstruction: '改写后的建议' });
  });

  it('keeps a previous suggestion distinct and retries the same optimization only on explicit action', async () => {
    agentApiMock.optimizeAgentStudioPrompt.mockResolvedValueOnce({ optimizedPrompt: '第一次建议', invocationId: '81' })
      .mockRejectedValueOnce(new Error('网络响应中断'))
      .mockResolvedValueOnce({ optimizedPrompt: '第二次建议', invocationId: '82' });
    const user = userEvent.setup();
    renderStudio();
    await user.click(screen.getByRole('button', { name: /优化指令/ }));
    const drawer = within(await screen.findByRole('dialog', { name: 'AI 指令优化' }));
    const generate = drawer.getByRole('button', { name: /生成优化建议/ });
    await user.click(generate);
    expect(await drawer.findByDisplayValue('第一次建议')).toBeVisible();
    fireEvent.change(drawer.getByRole('textbox', { name: '指令优化目标' }), { target: { value: '保持简洁' } });
    expect(drawer.getByRole('button', { name: '应用到草稿' })).toBeDisabled();
    await user.click(generate);
    expect(await drawer.findByText(/网络响应中断/)).toBeVisible();
    expect(drawer.getByRole('textbox', { name: '优化后的指令' })).toHaveValue('第一次建议');
    expect(drawer.queryByText('优化建议已生成')).not.toBeInTheDocument();
    expect(drawer.getByRole('button', { name: '应用到草稿' })).toBeDisabled();
    expect(agentApiMock.optimizeAgentStudioPrompt).toHaveBeenCalledTimes(2);
    await user.click(generate);
    expect(await drawer.findByDisplayValue('第二次建议')).toBeVisible();
    const calls = agentApiMock.optimizeAgentStudioPrompt.mock.calls;
    expect(calls).toHaveLength(3);
    expect(calls[0][1].idempotencyKey).not.toEqual(calls[1][1].idempotencyKey);
    expect(calls[1]).toEqual(calls[2]);
    expect(drawer.getByRole('button', { name: '应用到草稿' })).toBeEnabled();
    expect(drawer.queryByText(/网络响应中断/)).not.toBeInTheDocument();
  });

  it('shows a rejected schedule change in the open drawer without replacing its status', async () => {
    const schedule = { bindingId: '20', name: '每日 Agent 运行', aliasName: 'nightly', status: 'DISABLED' };
    agentApiMock.listAgentStudioSchedules.mockResolvedValue([schedule]);
    agentApiMock.setAgentStudioScheduleEnabled.mockRejectedValueOnce(new Error('当前别名不可用'))
      .mockResolvedValueOnce({ ...schedule, status: 'ENABLED' });
    const user = userEvent.setup();
    renderStudio();
    await user.click(screen.getByRole('button', { name: /运行计划/ }));
    const drawer = within(await screen.findByRole('dialog', { name: '运行计划' }));
    const toggle = await drawer.findByRole('switch', { name: '每日 Agent 运行启停' });
    await user.click(toggle);
    expect(await drawer.findByText(/当前别名不可用/)).toBeVisible();
    expect(toggle).not.toBeChecked();
    await user.click(toggle);
    await waitFor(() => expect(toggle).toBeChecked());
    expect(drawer.queryByText(/当前别名不可用/)).not.toBeInTheDocument();
  });

  it('explains missing instruction and goal, and only allows applying against the same inputs', async () => {
    agentApiMock.optimizeAgentStudioPrompt.mockResolvedValueOnce({ optimizedPrompt: '第一条建议', invocationId: '82' });
    const user = userEvent.setup();
    studioState.instruction = '   ';
    const view = renderStudio();
    await user.click(screen.getByRole('button', { name: /优化指令/ }));
    const drawer = within(await screen.findByRole('dialog', { name: 'AI 指令优化' }));
    const generate = drawer.getByRole('button', { name: /生成优化建议/ });
    expect(generate).toBeDisabled();
    expect(drawer.getByText(/请先在草稿中填写系统指令/)).toBeVisible();
    studioState.instruction = '改写';
    view.rerender(studio());
    const goal = drawer.getByRole('textbox', { name: '指令优化目标' });
    fireEvent.change(goal, { target: { value: '  ' } });
    expect(goal).toHaveAccessibleDescription(/请填写优化目标/);
    expect(generate).toBeDisabled();
    expect(agentApiMock.optimizeAgentStudioPrompt).not.toHaveBeenCalled();
    fireEvent.change(goal, { target: { value: '更简洁' } });
    await user.click(generate);
    const apply = await drawer.findByRole('button', { name: '应用到草稿' });
    fireEvent.change(goal, { target: { value: '保持语气' } });
    expect(apply).toBeDisabled();
    await user.click(drawer.getByRole('button', { name: '恢复原目标' }));
    expect(goal).toHaveValue('更简洁');
    expect(apply).toBeEnabled();
    studioState.instruction = '已换掉';
    view.rerender(studio());
    expect(apply).toBeDisabled();
    expect(drawer.getByText(/系统指令已变更/)).toBeVisible();
    expect(studioState.updateContent).not.toHaveBeenCalled();
    expect(agentApiMock.optimizeAgentStudioPrompt).toHaveBeenCalledTimes(1);
  });

  it('keeps both manual edits and the failed request visible after a declined close or clear', async () => {
    agentApiMock.optimizeAgentStudioPrompt.mockResolvedValueOnce({ optimizedPrompt: '第一条建议', invocationId: '82' })
      .mockRejectedValueOnce(new Error('生成请求中断'));
    const user = userEvent.setup();
    renderStudio();
    await user.click(screen.getByRole('button', { name: /优化指令/ }));
    const drawer = within(await screen.findByRole('dialog', { name: 'AI 指令优化' }));
    const generate = drawer.getByRole('button', { name: /生成优化建议/ });
    await user.click(generate);
    const field = await drawer.findByRole('textbox', { name: '优化后的指令' });
    fireEvent.change(field, { target: { value: '手动改写' } });
    await user.click(generate);
    await user.click(await screen.findByRole('button', { name: '继续生成' }));
    expect(await drawer.findByText('生成请求中断')).toBeVisible();
    expect(field).toHaveValue('手动改写');
    for (const name of ['关闭', '清除建议']) {
      await user.click(drawer.getAllByRole('button', { name }).at(-1)!);
      await user.click(await screen.findByRole('button', { name: '继续编辑' }));
      expect(field).toHaveValue('手动改写');
      expect(await drawer.findByText('生成请求中断')).toBeVisible();
      expect(drawer.queryByText('优化建议已生成')).not.toBeInTheDocument();
    }
    expect(agentApiMock.optimizeAgentStudioPrompt).toHaveBeenCalledTimes(2);
    expect(studioState.updateContent).not.toHaveBeenCalled();
  });

  it('does not close an optimizing drawer through its mask', async () => {
    const pending = deferred<{ optimizedPrompt: string; invocationId: string }>();
    agentApiMock.optimizeAgentStudioPrompt.mockReturnValueOnce(pending.promise);
    const user = userEvent.setup(); renderStudio();
    await user.click(screen.getByRole('button', { name: /优化指令/ }));
    await user.click(screen.getByRole('button', { name: /生成优化建议/ }));
    await waitFor(() => expect(agentApiMock.optimizeAgentStudioPrompt).toHaveBeenCalled());
    const mask = document.querySelector('.ant-drawer-mask');
    expect(mask).not.toBeNull();
    await user.click(mask!);
    expect(screen.getByRole('dialog', { name: 'AI 指令优化' })).toBeInTheDocument();
    await act(async () => pending.resolve({ optimizedPrompt: '优化建议', invocationId: '9007199254740997' }));
    expect(await screen.findByRole('textbox', { name: '优化后的指令' })).toHaveValue('优化建议');
  });

  it('shows a persistent version read error and retries the same drawer', async () => {
    agentApiMock.listAgentStudioVersions.mockRejectedValueOnce(new Error('读取版本失败'));
    const user = userEvent.setup(); renderStudio();
    await user.click(screen.getByRole('button', { name: /发布与别名/ }));
    expect(await screen.findByText('读取版本失败')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /重\s*试/ }));
    expect(await screen.findByText('尚未生成版本')).toBeInTheDocument();
  });

  it('ignores a closed drawer version request after it has been reopened', async () => {
    const pending = deferred<{ releases: unknown[]; aliases: unknown[] }>();
    agentApiMock.listAgentStudioVersions.mockReturnValueOnce(pending.promise);
    const user = userEvent.setup(); renderStudio();
    await user.click(screen.getByRole('button', { name: /发布与别名/ }));
    await user.click(screen.getAllByRole('button', { name: /^关\s*闭$/ }).at(-1)!);
    await user.click(screen.getByRole('button', { name: /发布与别名/ }));
    expect(await screen.findByText('尚未生成版本')).toBeInTheDocument();
    await act(async () => pending.resolve({ releases: [{ releaseId: 'old-release', releaseNo: '99', status: 'ACTIVE',
      content: draftContent(), capabilityBindings: [], skillBindings: [], createdAt: '2026-10-01T00:00:00Z' }], aliases: [] }));
    expect(screen.queryByText('版本 99')).not.toBeInTheDocument();
    expect(screen.getByText('尚未生成版本')).toBeInTheDocument();
  });

  it('does not navigate to a late copy result after changing definitions', async () => {
    const pending = deferred<{ definitionId: string }>();
    agentApiMock.copyAgentDefinition.mockReturnValueOnce(pending.promise);
    const user = userEvent.setup(); renderStudio();
    await user.click(screen.getByRole('button', { name: /^复\s*制$/ }));
    await user.click(screen.getByRole('button', { name: '创建副本' }));
    await waitFor(() => expect(agentApiMock.copyAgentDefinition).toHaveBeenCalled());
    await user.click(screen.getByRole('button', { name: '切换另一个 Agent' }));
    await act(async () => pending.resolve({ definitionId: '12' }));
    expect(screen.getByText('当前页面 /platform/agents/11/studio')).toBeInTheDocument();
  });

  it('keeps the original copy command and mutation after a lost response, including close and reopen', async () => {
    const lost = deferred<{ definitionId: string; draftId: string; draftVersionNo: string }>();
    agentApiMock.copyAgentDefinition.mockReturnValueOnce(lost.promise)
      .mockResolvedValueOnce({ definitionId: '12', draftId: '13', draftVersionNo: '1' });
    const user = userEvent.setup(); renderStudio();
    await user.click(screen.getByRole('button', { name: /^复\s*制$/ }));
    let dialog = await screen.findByRole('dialog', { name: '复制 Agent' });
    const submit = within(dialog).getByRole('button', { name: '创建副本' });
    fireEvent.click(submit); fireEvent.click(submit);
    await waitFor(() => expect(agentApiMock.copyAgentDefinition).toHaveBeenCalledTimes(1));
    const original = agentApiMock.copyAgentDefinition.mock.calls[0][1];
    await act(async () => lost.reject(new ApiError('network', '响应丢失')));
    await waitFor(() => expect(within(dialog).getByText(/复制结果尚未确认/)).toBeVisible());
    expect(within(dialog).getByRole('textbox', { name: '编码' })).toBeDisabled();
    await user.click(within(dialog).getByRole('button', { name: '关闭' }));
    await user.click(screen.getByRole('button', { name: /^复\s*制$/ }));
    dialog = await screen.findByRole('dialog', { name: '复制 Agent' });
    expect(within(dialog).getByRole('textbox', { name: '编码' })).toHaveValue(original.code);
    await user.click(within(dialog).getByRole('button', { name: '创建副本' }));
    await waitFor(() => expect(agentApiMock.copyAgentDefinition).toHaveBeenCalledTimes(2));
    expect(agentApiMock.copyAgentDefinition.mock.calls[1]).toEqual(agentApiMock.copyAgentDefinition.mock.calls[0]);
    await waitFor(() => expect(screen.getByText('当前页面 /platform/agents/12/studio')).toBeInTheDocument());
  });

  it('uses a new copy key only after a definitive conflict is corrected into a different command', async () => {
    agentApiMock.copyAgentDefinition.mockRejectedValueOnce(new ApiError('validation', '编码已存在', 409, 'AGENT_DEFINITION_CODE_CONFLICT'))
      .mockResolvedValueOnce({ definitionId: '12', draftId: '13', draftVersionNo: '1' });
    const user = userEvent.setup(); renderStudio();
    await user.click(screen.getByRole('button', { name: /^复\s*制$/ }));
    const dialog = await screen.findByRole('dialog', { name: '复制 Agent' });
    await user.click(within(dialog).getByRole('button', { name: '创建副本' }));
    await waitFor(() => expect(within(dialog).getByRole('textbox', { name: '编码' })).toBeEnabled());
    expect(await within(dialog).findByText('编码已存在')).toBeVisible();
    const original = agentApiMock.copyAgentDefinition.mock.calls[0][1];
    fireEvent.change(within(dialog).getByRole('textbox', { name: '编码' }), { target: { value: 'another-copy' } });
    await user.click(within(dialog).getByRole('button', { name: '创建副本' }));
    await waitFor(() => expect(agentApiMock.copyAgentDefinition).toHaveBeenCalledTimes(2));
    expect(agentApiMock.copyAgentDefinition.mock.calls[1][1]).toMatchObject({ code: 'another-copy' });
    expect(agentApiMock.copyAgentDefinition.mock.calls[1][1].mutationId).not.toBe(original.mutationId);
  });

  it('keeps an unresolved original copy frozen when a retry returns a code conflict', async () => {
    agentApiMock.copyAgentDefinition.mockRejectedValueOnce(new ApiError('network', '响应丢失'))
      .mockRejectedValueOnce(new ApiError('validation', '编码已存在', 409, 'AGENT_DEFINITION_CODE_CONFLICT'));
    const user = userEvent.setup(); renderStudio();
    await user.click(screen.getByRole('button', { name: /^复\s*制$/ }));
    const dialog = await screen.findByRole('dialog', { name: '复制 Agent' });
    await user.click(within(dialog).getByRole('button', { name: '创建副本' }));
    expect(await within(dialog).findByText(/复制结果尚未确认/)).toBeVisible();
    await user.click(within(dialog).getByRole('button', { name: '创建副本' }));
    await waitFor(() => expect(agentApiMock.copyAgentDefinition).toHaveBeenCalledTimes(2));
    expect(agentApiMock.copyAgentDefinition.mock.calls[1]).toEqual(agentApiMock.copyAgentDefinition.mock.calls[0]);
    expect(within(dialog).getByRole('textbox', { name: '编码' })).toBeDisabled();
    expect(within(dialog).getByText(/先在 Agent 列表核对原编码/)).toBeVisible();
  });

  it.each(['[]', 'null', '42'])('does not publish the non-object JSON schema %s', async (text) => {
    const user = userEvent.setup(); renderStudio();
    fireEvent.change(screen.getByRole('textbox', { name: '输出 JSON Schema' }), { target: { value: text } });
    await user.click(screen.getByRole('button', { name: /^发\s*布$/ }));
    expect(agentApiMock.publishAgentStudioDraft).not.toHaveBeenCalled();
    expect(screen.getByRole('textbox', { name: '输出 JSON Schema' })).toHaveValue(text);
  });

  it.each(['{"type":', '{"type":"object"}'])('stops publishing when the schema changes to %s during server validation', async (schemaText) => {
    const pending = deferred<{ valid: boolean; issues: unknown[] }>();
    agentApiMock.validateAgentStudioDraftOnServer.mockReturnValueOnce(pending.promise);
    const user = userEvent.setup(); renderStudio();
    await user.click(screen.getByRole('button', { name: /^发\s*布$/ }));
    await waitFor(() => expect(agentApiMock.validateAgentStudioDraftOnServer).toHaveBeenCalledOnce());
    const schema = screen.getByRole('textbox', { name: '输出 JSON Schema' });
    fireEvent.change(schema, { target: { value: schemaText } });
    await act(async () => pending.resolve({ valid: true, issues: [] }));
    expect(schema).toHaveValue(schemaText);
    expect(agentApiMock.publishAgentStudioDraft).not.toHaveBeenCalled();
    expect(studioState.saveNow).not.toHaveBeenCalled();
  });

  it('explains that changing a disabled alias does not enable it', async () => {
    agentApiMock.getAgentDefinition.mockResolvedValueOnce({
      definition: { definitionId: '10', code: 'support', name: 'Support Agent' },
      aliases: [{ aliasCode: 'paused', status: 'DISABLED', releaseId: '11', versionNo: '9' }]
    });
    renderStudio();
    await screen.findByDisplayValue('paused');
    fireEvent.click(screen.getByRole('button', { name: /^发\s*布$/ }));
    expect(await screen.findByText(/改绑后仍保持停用/)).toBeVisible();
    fireEvent.click(screen.getByRole('button', { name: '取消操作' }));
    expect(agentApiMock.publishAgentStudioDraft).not.toHaveBeenCalled();
  });

  it('checks the trimmed alias separately from draft validation before publishing', async () => {
    renderStudio();
    const alias = await screen.findByRole('textbox', { name: '发布别名' });
    const publish = screen.getByRole('button', { name: /^发\s*布$/ });
    fireEvent.change(alias, { target: { value: '   ' } });
    expect(alias).toHaveAccessibleDescription('请输入发布别名');
    expect(publish).toBeDisabled();
    fireEvent.change(alias, { target: { value: 'a'.repeat(81) } });
    expect(alias).toHaveAccessibleDescription('发布别名最多 80 个字符');
    expect(publish).toBeDisabled();
    fireEvent.change(alias, { target: { value: '  ' + '测'.repeat(80) + ' ' } });
    expect(publish).toBeEnabled();
    fireEvent.change(alias, { target: { value: ' review ' } });
    fireEvent.blur(alias);
    expect(alias).toHaveValue('review');
    fireEvent.click(publish);
    fireEvent.click(await screen.findByRole('button', { name: '确认发布' }));
    await waitFor(() => expect(agentApiMock.publishAgentStudioDraft).toHaveBeenCalledWith(
      expect.any(String), expect.objectContaining({ aliasCode: 'review', expectedAliasVersionNo: '0' })
    ));
  });

  it('locks draft and action inputs throughout pending server validation', async () => {
    const pending = deferred<{ valid: boolean; issues: unknown[] }>();
    agentApiMock.validateAgentStudioDraftOnServer.mockReturnValueOnce(pending.promise);
    const user = userEvent.setup(); renderStudio();
    await user.click(screen.getByRole('button', { name: /^发\s*布$/ }));
    await waitFor(() => expect(agentApiMock.validateAgentStudioDraftOnServer).toHaveBeenCalledOnce());
    expect(screen.getByRole('textbox', { name: '人设与回复逻辑' })).toBeDisabled();
    expect(screen.getByRole('textbox', { name: '输出 JSON Schema' })).toBeDisabled();
    expect(screen.getByRole('textbox', { name: '发布别名' })).toBeDisabled();
    expect(screen.getByRole('textbox', { name: '预览消息' })).toBeDisabled();
    expect(screen.getByRole('combobox', { name: '模型' })).toBeDisabled();
    await user.type(screen.getByRole('textbox', { name: '输出 JSON Schema' }), 'invalid');
    expect(screen.getByRole('textbox', { name: '输出 JSON Schema' })).toHaveValue('{}');
    await act(async () => pending.resolve({ valid: true, issues: [] }));
    const publish = await screen.findByRole('button', { name: '确认发布' });
    expect(agentApiMock.publishAgentStudioDraft).not.toHaveBeenCalled();
    fireEvent.click(publish);
    await waitFor(() => expect(agentApiMock.publishAgentStudioDraft).toHaveBeenCalledOnce());
    expect(screen.getByRole('textbox', { name: '人设与回复逻辑' })).not.toBeDisabled();
  });

  it.each(['publish', 'preview', 'copy'] as const)('stops %s when schema becomes invalid while saving', async (action) => {
    const pending = deferred<void>();
    studioState.saveNow.mockReturnValueOnce(pending.promise);
    const user = userEvent.setup(); renderStudio();
    if (action === 'copy') {
      await user.click(screen.getByRole('button', { name: /^复\s*制$/ }));
      await user.click(screen.getByRole('button', { name: '创建副本' }));
    } else {
      await user.click(screen.getByRole('button', { name: action === 'publish' ? /^发\s*布$/ : '发送消息' }));
    }
    await waitFor(() => expect(studioState.saveNow).toHaveBeenCalledOnce());
    fireEvent.change(screen.getByRole('textbox', { name: '输出 JSON Schema' }), { target: { value: '{"type":' } });
    await act(async () => pending.resolve());
    expect(agentApiMock.publishAgentStudioDraft).not.toHaveBeenCalled();
    expect(agentApiMock.previewAgentStudioDraft).not.toHaveBeenCalled();
    expect(agentApiMock.copyAgentDefinition).not.toHaveBeenCalled();
  });
});

function renderStudio() { return render(studio()); }

function studio() {
  return (
    <MemoryRouter initialEntries={['/platform/agents/10/studio']}>
      <AntdApp>
        <SwitchDefinition />
        <Routes>
          <Route path="/platform/agents/:definitionId/studio" element={<AgentStudioPage />} />
        </Routes>
      </AntdApp>
    </MemoryRouter>
  );
}

function SwitchDefinition() {
  const navigate = useNavigate();
  const { pathname } = useLocation();
  return <><button onClick={() => navigate('/platform/agents/11/studio')}>切换另一个 Agent</button>
    <output>当前页面 {pathname}</output></>;
}

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (failure: unknown) => void;
  const promise = new Promise<T>((done, fail) => { resolve = done; reject = fail; });
  return { promise, resolve, reject };
}

function draftContent() {
  return {
    modelProfileCode: 'structured-default',
    modelParameterOverrides: {},
    systemInstruction: 'Help the user.',
    inputMessageClassification: 'INTERNAL',
    outputMessageClassification: 'INTERNAL',
    outputSchema: {},
    retentionPolicy: {
      messageContent: 'P30D', toolArguments: 'P30D', toolResult: 'P30D', approvalFrozenArguments: 'P30D'
    },
    timingPolicy: { approvalTtl: 'PT24H' },
    audiences: ['ADMIN_WEB'],
    allowedPrincipalTypes: ['SYS_USER'],
    allowedAuthenticationMethods: ['SESSION'],
    maxModelTurns: 3,
    maxToolCalls: 3,
    maxWriteActions: 1,
    maxWallClockMillis: '60000',
    maxInputTokens: '16000',
    maxOutputTokens: '2000',
    maxOutputBytes: '65536',
    minimumRiskLevel: 'LOW',
    minimumApprovalMode: 'NONE',
    conversationExperience: { prologue: '', suggestedQuestions: [], suggestReplies: false },
    capabilityBindings: [],
    skillBindings: []
  };
}

function previewSnapshot(status: AgentRunStatus = 'SUCCEEDED', threadId = '20', runId = 'run-30', sequence = 1,
  answer = '已完成的实际回答') {
  const inputMessageId = `message-${20 + sequence}`;
  const finalMessageId = status === 'SUCCEEDED' ? `answer-${sequence + 1}` : undefined;
  const latestRun = { runId, status, inputMessageId, finalMessageId, approvalIds: [] };
  const messages = [{ threadId, messageId: inputMessageId, messageSequence: String(sequence), role: 'USER',
    contentAvailable: true, content: { text: `第 ${sequence} 轮输入` } }];
  if (finalMessageId) messages.push({ threadId, messageId: finalMessageId, messageSequence: String(sequence + 1),
    role: 'ASSISTANT', contentAvailable: true, content: { text: answer } });
  return { head: { threadId, lastMessageSequence: String(finalMessageId ? sequence + 1 : sequence),
    executionPurpose: 'PREVIEW' as const, cursor: `${threadId}:${runId}:${status}`, latestRun, assistantSourceUnavailable: false, approvalReadAllowed: true },
    runs: [latestRun], messages, assistantContentUnavailable: false };
}
