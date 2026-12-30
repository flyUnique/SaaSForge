import { MemoryRouter, useLocation } from 'react-router-dom';
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App as AntdApp } from 'antd';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession, replaceAuthSession } from '../../shared/api/authSessionStorage';
import { formatDateTime } from '../../shared/utils/dateTime';
import { AgentConsolePage } from './AgentConsolePage';

const agentApiMock = vi.hoisted(() => ({
  listAgentThreads: vi.fn(),
  getAgentConversation: vi.fn(),
  streamAgentConversation: vi.fn(),
  getAgentApprovalPreview: vi.fn(),
  getAgentMcpConnection: vi.fn(),
  discoverAgentMcpConnection: vi.fn(),
  stageAgentMcpTool: vi.fn(),
  getAgentSkillContent: vi.fn(),
  approveAgentApproval: vi.fn(),
  cancelAgentRun: vi.fn(),
  createAgentDefinition: vi.fn(),
  createAgentDefinitionRelease: vi.fn(),
  createAgentMcpConnection: vi.fn(),
  createAgentSkillDefinition: vi.fn(),
  createAgentSkillRelease: vi.fn(),
  createAgentThread: vi.fn(),
  getAgentThreadCreationReceipt: vi.fn(),
  createAgentThreadRun: vi.fn(),
  getAgentThreadRunReceipt: vi.fn(),
  getAgentDefinition: vi.fn(),
  getAgentPlatformPolicy: vi.fn(),
  getAgentRun: vi.fn(),
  getAgentSkill: vi.fn(),
  listAgentApprovals: vi.fn(),
  listAgentCapabilities: vi.fn(),
  listAgentDefinitions: vi.fn(),
  listAgentMcpConnections: vi.fn(),
  listAgentModelProfiles: vi.fn(),
  listAgentPolicies: vi.fn(),
  listAgentRunEvents: vi.fn(),
  listAgentRuns: vi.fn(),
  listAgentSkills: vi.fn(),
  listAgentUsage: vi.fn(),
  publishAgentDefinitionRelease: vi.fn(),
  publishAgentSkillRelease: vi.fn(),
  putAgentPolicy: vi.fn(),
  putAgentReleaseAlias: vi.fn(),
  retireAgentSkillRelease: vi.fn(),
  updateAgentMcpConnection: vi.fn(),
  rejectAgentApproval: vi.fn()
}));

const grants = vi.hoisted(() => ({
  permissions: undefined as string[] | undefined,
  scopes: [] as string[],
  self: [] as string[],
  tenant: '9',
  app: '2',
  switching: false
}));
vi.mock('../../features/auth/AuthProvider', () => ({
  useAuth: () => {
    const roleCodes = grants.permissions ? [] : ['SUPER_ADMIN'];
    const permissionCodes = grants.permissions ?? [];
    return {
      me: {
        app: { appId: grants.app }, tenant: { tenantId: grants.tenant, tenantType: 'ADMIN' },
        principal: { principalType: 'SYS_USER', principalId: '1', displayName: 'Fixture', userType: 'INTERNAL' },
        roleCodes, permissionCodes, dataScopes: [
          ...grants.scopes.map(resourceCode => ({ resourceCode, scopeType: 'ALL', bindingId: null })),
          ...grants.self.map(resourceCode => ({ resourceCode, scopeType: 'SELF', bindingId: null }))
        ],
        primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER'
      },
      sessionVersion: 'test-session', rolesSet: new Set(roleCodes), permissionsSet: new Set(permissionCodes),
      isAuthenticated: true, isSwitchingTenant: grants.switching
    };
  }
}));
vi.mock('../../shared/api/agentApi', () => agentApiMock);

describe('AgentConsolePage', () => {
  beforeEach(() => {
    Object.assign(grants, { permissions: undefined, scopes: [], self: [], tenant: '9', app: '2', switching: false });
    agentApiMock.listAgentThreads.mockResolvedValue({ items: [thread()] });
    agentApiMock.getAgentConversation.mockResolvedValue({
      head: { threadId: '3001', executionPurpose: 'PRODUCTION', lastMessageSequence: '1', cursor: 'current', assistantSourceUnavailable: false, approvalReadAllowed: true },
      runs: [], messages: []
    });
    agentApiMock.streamAgentConversation.mockImplementation(() => new Promise(() => {}));
    agentApiMock.getAgentApprovalPreview.mockResolvedValue({ detail: { approval: approval({ expiresAt: '2099-01-01T00:00:00Z' }), decisions: [] }, capabilityCode: 'order.update', capabilityVersion: '1', requesterType: 'SYS_USER', requesterId: '99', arguments: { title: '需确认修改' }, argumentsAvailable: true, previewTruncated: false, canDecide: true });
    agentApiMock.getAgentMcpConnection.mockResolvedValue(mcpConnection());
    agentApiMock.discoverAgentMcpConnection.mockResolvedValue(mcpDiscoverySnapshot());
    agentApiMock.getAgentSkill.mockResolvedValue({ definition: skill(), releases: [skillRelease()] });
    agentApiMock.getAgentSkillContent.mockResolvedValue({ definitionId: '1101', releaseId: '2101', body: 'Skill 内容', resourceRefs: [], applicability: {} });
    agentApiMock.listAgentDefinitions.mockResolvedValue({ items: [definition()], nextDefinitionId: null });
    agentApiMock.listAgentRuns.mockResolvedValue({ items: [run()], nextRunId: null });
    agentApiMock.listAgentApprovals.mockResolvedValue({ items: [approval()], nextApprovalId: null });
    agentApiMock.listAgentCapabilities.mockResolvedValue({ items: [capability()], nextCapabilityVersionId: null });
    agentApiMock.listAgentModelProfiles.mockResolvedValue([modelProfile()]);
    agentApiMock.listAgentSkills.mockResolvedValue({ items: [skill()], nextDefinitionId: null });
    agentApiMock.listAgentMcpConnections.mockResolvedValue({ items: [mcpConnection()], nextConnectionId: null });
    agentApiMock.listAgentPolicies.mockResolvedValue({ items: [policy()], nextPolicyId: null });
    agentApiMock.getAgentPlatformPolicy.mockResolvedValue(platformPolicy());
    agentApiMock.listAgentRunEvents.mockResolvedValue({ items: runDetail().events, nextAfterSequence: null });
    agentApiMock.listAgentUsage.mockResolvedValue({ rows: [usageRow()] });
    agentApiMock.getAgentRun.mockResolvedValue(runDetail());
    agentApiMock.getAgentDefinition.mockImplementation(async (definitionId: string) => ({
      definition: definition({ definitionId }),
      releases: [{ releaseId: '2001', definitionId, status: 'ACTIVE', releaseNo: 1 }],
      aliases: [{ aliasCode: 'prod', releaseId: '2001', status: 'ACTIVE' }]
    }));
    agentApiMock.createAgentThread.mockResolvedValue(thread());
    agentApiMock.getAgentThreadCreationReceipt.mockResolvedValue(null);
    agentApiMock.createAgentThreadRun.mockResolvedValue({
      threadId: '3001',
      inputMessageId: '4001',
      runId: '6001',
      asyncJobId: '7001',
      messageSequence: '1',
      status: 'QUEUED',
      threadCreated: false,
      idempotentReplay: false
    });
    agentApiMock.cancelAgentRun.mockResolvedValue({ run: run({ status: 'CANCEL_REQUESTED' }), checkpoint: null, changed: true });
    agentApiMock.approveAgentApproval.mockResolvedValue({ detail: { approval: approval({ status: 'APPROVED' }), decisions: [] }, changed: true, idempotentReplay: false });
    agentApiMock.rejectAgentApproval.mockResolvedValue({ detail: { approval: approval({ status: 'REJECTED' }), decisions: [] }, changed: true, idempotentReplay: false });
    agentApiMock.putAgentPolicy.mockResolvedValue(policy());
    agentApiMock.createAgentSkillRelease.mockResolvedValue(skillRelease());
    agentApiMock.createAgentSkillDefinition.mockResolvedValue(skill());
    agentApiMock.createAgentDefinition.mockResolvedValue(definition());
    agentApiMock.createAgentDefinitionRelease.mockResolvedValue({
      releaseId: '2001',
      definitionId: '1001',
      releaseNo: 1,
      status: 'STAGED'
    });
    agentApiMock.createAgentMcpConnection.mockResolvedValue(mcpConnection());
  });

  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
  });

  it('opens the selected Studio through the current router', async () => {
    agentApiMock.listAgentDefinitions.mockResolvedValueOnce({ items: [definition({ studioAvailable: true })] });
    renderPage();
    await userEvent.click(await screen.findByRole('button', { name: '打开工作室' }));
    expect(screen.getByTestId('agent-console-address')).toHaveTextContent('/platform/agents/1001/studio');
  });

  it('loads only the visible tab and follows definition cursors on demand', async () => {
    agentApiMock.listAgentDefinitions.mockResolvedValueOnce({ items: [definition()], nextDefinitionId: '1001' })
      .mockResolvedValueOnce({ items: [definition({ definitionId: '1002', name: 'Next Agent' })] });
    renderPage();
    await screen.findByText('Support Agent');
    expect(agentApiMock.listAgentRuns).not.toHaveBeenCalled();
    expect(agentApiMock.listAgentCapabilities).not.toHaveBeenCalled();
    expect(agentApiMock.listAgentSkills).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '加载更多定义' }));
    await screen.findByText('Next Agent');
    expect(agentApiMock.listAgentDefinitions).toHaveBeenLastCalledWith({ pageSize: 50, afterDefinitionId: '1001' });
    expect(screen.getByText('Support Agent')).toBeInTheDocument();
  });

  it('does not reopen a definition when its response arrives after a tab change', async () => {
    let resolve!: (value: unknown) => void;
    agentApiMock.getAgentDefinition.mockReturnValueOnce(new Promise((complete) => { resolve = complete; }));
    renderPage(); await screen.findByText('Support Agent');
    fireEvent.click(screen.getByRole('button', { name: '查看' }));
    fireEvent.click(screen.getByRole('tab', { name: '运行调试' }));
    await act(async () => resolve({ definition: definition(), releases: [], aliases: [] }));
    expect(screen.queryByText('Agent Definition 详情')).not.toBeInTheDocument();
  });

  it('loads the APP Skill catalog for an APP Agent release editor', async () => {
    agentApiMock.listAgentDefinitions.mockResolvedValue({ items: [definition({ metadataScope: 'APP' })] });
    agentApiMock.listAgentSkills.mockImplementation(async (query: { metadataScope?: string }) => ({ items: [{ ...skill(), metadataScope: query.metadataScope === 'APP' ? 'APP' : 'TENANT', definitionId: query.metadataScope === 'APP' ? '1102' : '1101' }] }));
    renderPage(); await screen.findByText('Support Agent');
    fireEvent.click(screen.getByRole('button', { name: '新建 Release' }));
    await waitFor(() => expect(agentApiMock.listAgentSkills).toHaveBeenCalledWith({ metadataScope: 'APP', pageSize: 50, afterDefinitionId: undefined }));
    expect(agentApiMock.listAgentCapabilities).toHaveBeenCalledWith({ metadataScope: 'APP', pageSize: 50, afterCapabilityVersionId: undefined });
  });

  it('loads the operational dashboard and shows all agent domains', async () => {
    renderPage();

    expect(await screen.findByText('Agent 控制台')).toBeInTheDocument();
    expect(await screen.findByText('Support Agent')).toBeInTheDocument();
    expect(screen.getByText(/列表显示已加载记录/)).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: /定义与发布/ })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: /运行调试/ })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: /审批/ })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: /能力与模型/ })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: /Skill 与 MCP/ })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: /策略与用量/ })).toBeInTheDocument();
    const refreshButton = screen.getByRole('button', { name: '刷新 Agent 控制台' });
    expect(refreshButton).toHaveClass('ant-btn-text', 'ant-btn-sm');
    expect(screen.queryByRole('button', { name: '刷新当前页' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: /创建 Agent/ })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /新建 Definition/ })).not.toBeInTheDocument();
  });

  it('opens the agent create wizard drawer from the definitions tab', async () => {
    const user = userEvent.setup();
    renderPage();

    await screen.findByText('Support Agent');
    await user.click(screen.getByRole('button', { name: /创建 Agent/ }));

    expect(await screen.findByText('基本信息')).toBeInTheDocument();
    expect(screen.getAllByText('创建 Agent').length).toBeGreaterThanOrEqual(2);
    expect(screen.queryByText('新建 Agent Definition')).not.toBeInTheDocument();
  });

  it('deduplicates identical console load errors', async () => {
    const shared = new Error('agent management feature is not configured');
    agentApiMock.listAgentDefinitions.mockRejectedValue(shared);
    agentApiMock.listAgentCapabilities.mockRejectedValue(shared);
    agentApiMock.listAgentModelProfiles.mockRejectedValue(shared);
    agentApiMock.listAgentRuns.mockRejectedValue(new Error('agent runtime query feature is not configured'));
    renderPage();

    expect(await screen.findByText('部分 Agent 数据加载失败')).toBeInTheDocument();
    expect(screen.getAllByText('agent management feature is not configured')).toHaveLength(1);
    fireEvent.click(screen.getByRole('tab', { name: '运行调试' }));
    expect(await screen.findByText('agent runtime query feature is not configured')).toBeInTheDocument();
  });

  it('submits a real thread run from the runtime tab', async () => {
    const user = userEvent.setup();
    renderPage();

    await screen.findByText('Support Agent');
    await user.click(screen.getByRole('tab', { name: /运行调试/ }));
    await user.click(screen.getByRole('button', { name: /发起 Agent Run/ }));
    expect(await screen.findByRole('combobox', { name: 'Agent Definition' })).toBeInTheDocument();
    expect(screen.queryByLabelText('Agent Definition ID')).not.toBeInTheDocument();
    expect(screen.queryByLabelText('用户消息 JSON')).not.toBeInTheDocument();
    const messageInput = screen.getByLabelText('用户消息');
    await user.clear(messageInput);
    await user.type(messageInput, '继续处理');
    await user.click(screen.getByRole('button', { name: /^提交运行$/ }));

    await waitFor(() => expect(agentApiMock.createAgentThread).toHaveBeenCalledWith(expect.objectContaining({
      definitionId: '1001',
      aliasCode: 'prod',
      idempotencyKey: expect.stringMatching(/^agent-thread-/)
    })));
    expect(agentApiMock.createAgentThreadRun).toHaveBeenCalledWith('3001', {
      content: { text: '继续处理' },
      idempotencyKey: expect.stringMatching(/^agent-run-/)
    });
  });

  it('recovers a first message receipt after refreshing the new conversation', async () => {
    replaceAuthSession({ accessToken: 'fixture-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    try {
      agentApiMock.getAgentThreadRunReceipt.mockResolvedValue(null);
      agentApiMock.createAgentThreadRun.mockRejectedValueOnce(new Error('首轮响应丢失'));
      const first = renderPage();
      await screen.findByText('Support Agent');
      fireEvent.click(screen.getByRole('tab', { name: /运行调试/ }));
      fireEvent.click(await screen.findByRole('button', { name: /发起 Agent Run/ }));
      await waitFor(() => expect(screen.getByRole('button', { name: '提交运行' })).toBeEnabled());
      fireEvent.click(screen.getByRole('button', { name: '提交运行' }));
      await screen.findByText('首轮响应丢失');
      const key = agentApiMock.createAgentThreadRun.mock.calls[0][1].idempotencyKey;
      const address = screen.getByTestId('agent-console-address').textContent!;
      expect(address).toContain('thread=3001');
      first.unmount();
      agentApiMock.getAgentThreadRunReceipt.mockResolvedValue({ threadId: '3001', runId: '6001', status: 'QUEUED' });
      renderPage(address);
      await waitFor(() => expect(agentApiMock.getAgentThreadRunReceipt).toHaveBeenCalledWith('3001', key));
      await waitFor(() => expect(screen.getByLabelText('继续输入')).toHaveValue(''));
      expect(agentApiMock.createAgentThreadRun).toHaveBeenCalledTimes(1);
    } finally {
      clearAuthSession();
      sessionStorage.clear();
    }
  });

  it('restores the formal first-send wizard when the thread creation response was lost before refresh', async () => {
    replaceAuthSession({ accessToken: 'fixture-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    try {
      agentApiMock.createAgentThread.mockRejectedValueOnce(new Error('创建会话响应丢失'));
      const first = renderPage();
      await screen.findByText('Support Agent');
      fireEvent.click(screen.getByRole('tab', { name: /运行调试/ }));
      fireEvent.click(await screen.findByRole('button', { name: /发起 Agent Run/ }));
      fireEvent.change(screen.getByLabelText('用户消息'), { target: { value: '刷新前的原问题' } });
      await waitFor(() => expect(screen.getByRole('button', { name: '提交运行' })).toBeEnabled());
      fireEvent.click(screen.getByRole('button', { name: '提交运行' }));
      await screen.findByText('创建会话响应丢失');
      const request = agentApiMock.createAgentThread.mock.calls[0];
      expect(agentApiMock.createAgentThreadRun).not.toHaveBeenCalled();
      first.unmount();

      const second = renderPage();
      expect(await screen.findByLabelText('用户消息')).toHaveValue('刷新前的原问题');
      expect(agentApiMock.createAgentThread).toHaveBeenCalledTimes(1);
      fireEvent.click(screen.getByRole('button', { name: '按原请求重试' }));
      await waitFor(() => expect(agentApiMock.createAgentThreadRun).toHaveBeenCalledWith('3001',
        expect.objectContaining({ content: { text: '刷新前的原问题' } })));
      expect(agentApiMock.getAgentThreadCreationReceipt.mock.calls[0]).toEqual(request);
      expect(agentApiMock.createAgentThread.mock.calls[1]).toEqual(request);
      await waitFor(() => expect(screen.queryByRole('button', { name: '打开已提交运行' })).not.toBeInTheDocument());
      second.unmount();
      renderPage();
      expect(screen.queryByLabelText('用户消息')).not.toBeInTheDocument();
    } finally {
      clearAuthSession();
      sessionStorage.clear();
    }
  });

  it('loads another definition page inside the Run editor without losing the message draft', async () => {
    agentApiMock.listAgentDefinitions.mockResolvedValueOnce({ items: [definition()], nextDefinitionId: '1001' })
      .mockResolvedValue({ items: [definition({ definitionId: '1002', code: 'next-agent', name: 'Next Agent' })] });
    renderPage(); await screen.findByText('Support Agent');
    fireEvent.click(screen.getByRole('tab', { name: '运行调试' }));
    fireEvent.click(screen.getByRole('button', { name: '发起 Agent Run' }));
    fireEvent.change(await screen.findByLabelText('用户消息'), { target: { value: '保留消息草稿' } });
    const drawer = screen.getByRole('dialog');
    fireEvent.click(within(drawer).getByRole('button', { name: '加载更多可运行 Agent' }));
    await waitFor(() => expect(agentApiMock.listAgentDefinitions).toHaveBeenLastCalledWith({ pageSize: 50, afterDefinitionId: '1001' }));
    await selectOption('Agent Definition', 'Next Agent (next-agent)');
    expect(screen.getByLabelText('用户消息')).toHaveValue('保留消息草稿');
    await waitFor(() => expect(screen.getByRole('button', { name: '提交运行' })).toBeEnabled());
    fireEvent.click(screen.getByRole('button', { name: '提交运行' }));
    await waitFor(() => expect(agentApiMock.createAgentThread).toHaveBeenCalledWith(expect.objectContaining({ definitionId: '1002' })));
    expect(agentApiMock.createAgentThreadRun).toHaveBeenCalledWith('3001', expect.objectContaining({ content: { text: '保留消息草稿' } }));
  });

  it.each(['AGENT_RELEASE', 'CAPABILITY'] as const)('loads the next %s policy target page inside the editor without losing limits', async (scope) => {
    agentApiMock.listAgentDefinitions.mockResolvedValueOnce({ items: [definition()], nextDefinitionId: '1001' })
      .mockResolvedValue({ items: [definition({ definitionId: '1002', code: 'next-agent', name: 'Next Agent' })] });
    agentApiMock.listAgentCapabilities.mockResolvedValueOnce({ items: [capability()], nextCapabilityVersionId: '5001' })
      .mockResolvedValue({ items: [{ ...capability(), capabilityVersionId: '5002', capabilityCode: 'next.capability' }] });
    renderPage(); await screen.findByText('Support Agent');
    fireEvent.click(screen.getByRole('tab', { name: '策略与用量' }));
    await screen.findByText('平台硬策略');
    fireEvent.click(screen.getByRole('button', { name: '新建策略' }));
    fireEvent.click(await screen.findByRole('button', { name: '下一步' }));
    fireEvent.change(screen.getByLabelText('最大工具调用数'), { target: { value: '9' } });
    fireEvent.blur(screen.getByLabelText('最大工具调用数'));
    fireEvent.click(screen.getByRole('button', { name: '上一步' }));
    await selectOption('策略范围', scope === 'AGENT_RELEASE' ? 'Agent Release' : '能力版本');
    const drawer = screen.getByRole('dialog');
    if (scope === 'AGENT_RELEASE') {
      fireEvent.click(within(drawer).getByRole('button', { name: '加载更多策略 Agent' }));
      await waitFor(() => expect(agentApiMock.listAgentDefinitions).toHaveBeenLastCalledWith({ pageSize: 50, afterDefinitionId: '1001' }));
      await selectOption('Agent Definition', 'Next Agent (next-agent)');
      await waitFor(() => expect(screen.getByRole('combobox', { name: 'Release' })).toBeEnabled());
      await selectOption('Release', '2001 / #1');
    } else {
      fireEvent.click(within(drawer).getByRole('button', { name: '加载更多策略能力' }));
      await waitFor(() => expect(agentApiMock.listAgentCapabilities).toHaveBeenLastCalledWith({ metadataScope: 'TENANT', pageSize: 50, afterCapabilityVersionId: '5001' }));
      await selectOption('能力版本', 'next.capability / v1');
    }
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    expect(screen.getByLabelText('最大工具调用数')).toHaveValue('9');
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await waitFor(() => expect(agentApiMock.putAgentPolicy).toHaveBeenCalledWith(scope, scope === 'AGENT_RELEASE' ? '2001' : '5002', expect.objectContaining({ maxToolCalls: 9 })));
  });

  it('prefers a released active definition when opening the run dialog', async () => {
    const user = userEvent.setup();
    agentApiMock.listAgentDefinitions.mockResolvedValueOnce({
      items: [
        definition({ definitionId: '1001', code: 'draft-agent', name: 'Draft Agent', lastReleaseNo: 0 }),
        definition({ definitionId: '1002', code: 'released-agent', name: 'Released Agent', lastReleaseNo: 1 })
      ],
      nextDefinitionId: null
    });
    renderPage();

    await screen.findByText('Released Agent');
    await user.click(screen.getByRole('tab', { name: /运行调试/ }));
    await user.click(screen.getByRole('button', { name: /发起 Agent Run/ }));

    expect(await screen.findByRole('combobox', { name: 'Agent Definition' })).toBeInTheDocument();
    expect(screen.getByText('Released Agent (released-agent)')).toBeInTheDocument();
  });

  it('opens run detail, renders events and requests cancellation', async () => {
    const user = userEvent.setup();
    renderPage();

    await screen.findByText('Support Agent');
    await user.click(screen.getByRole('tab', { name: /运行调试/ }));
    const row = await screen.findByRole('row', { name: /trace-agent/ });
    await user.click(within(row).getByRole('button', { name: /详情/ }));

    expect(await screen.findByText('RUN_CREATED')).toBeInTheDocument();
    await user.click(within(row).getByRole('button', { name: /取消/ }));
    await waitFor(() => expect(agentApiMock.cancelAgentRun).toHaveBeenCalledWith(
      '6001',
      expect.stringMatching(/^agent-cancel-/)
    ));
  });

  it('keeps run detail usable when event loading is denied', async () => {
    const user = userEvent.setup();
    agentApiMock.listAgentRunEvents.mockRejectedValueOnce(new Error('agent runtime policy denies event visibility'));
    renderPage();

    await screen.findByText('Support Agent');
    await user.click(screen.getByRole('tab', { name: /运行调试/ }));
    const row = await screen.findByRole('row', { name: /trace-agent/ });
    await user.click(within(row).getByRole('button', { name: /详情/ }));

    expect(await screen.findByText('Agent Run 详情')).toBeInTheDocument();
    expect(screen.getByText('事件列表暂不可见')).toBeInTheDocument();
    expect(screen.getByText('agent runtime policy denies event visibility')).toBeInTheDocument();
  });

  it('handles approval decisions and policy edits from governance tabs', async () => {
    const user = userEvent.setup();
    renderPage();

    await screen.findByText('Support Agent');
    await user.click(screen.getByRole('tab', { name: /审批/ }));
    const approvalRow = await screen.findByRole('row', { name: /REVERSIBLE_WRITE/ });
    await user.click(within(approvalRow).getByRole('button', { name: '查看并审批' }));
    await screen.findByText('order.update · v1');
    expect(agentApiMock.approveAgentApproval).not.toHaveBeenCalled();
    await user.type(screen.getByLabelText('审批原因'), '已核对冻结参数');
    await user.click(screen.getByRole('button', { name: '批准执行' }));
    await waitFor(() => expect(agentApiMock.approveAgentApproval).toHaveBeenCalledWith('8001', expect.objectContaining({
      decisionEventId: expect.stringMatching(/^agent-decision-/),
      safeReason: '已核对冻结参数'
    })));

    await user.click(screen.getByRole('tab', { name: /策略与用量/ }));
    const policyRow = await screen.findByRole('row', { name: /TENANT/ });
    await user.click(within(policyRow).getByRole('button', { name: /编辑/ }));
    await screen.findByText(/保存时校验当前版本并立即发布新策略、退役旧版/);
    await user.click(screen.getByRole('button', { name: /^下一步$/ }));
    const maxToolCallsInput = screen.getByDisplayValue('8');
    await user.clear(maxToolCallsInput);
    fireEvent.change(maxToolCallsInput, { target: { value: '9' } });
    fireEvent.blur(maxToolCallsInput);
    await user.click(screen.getByRole('button', { name: /^完成$/ }));

    await waitFor(() => expect(agentApiMock.putAgentPolicy).toHaveBeenCalledWith('TENANT', undefined, expect.objectContaining({
      maxToolCalls: 9,
      expectedVersion: '1'
    })));
  });

  it('shows platform hard policy and creates tenant policy from the policy tab', async () => {
    const user = userEvent.setup();
    renderPage();

    await screen.findByText('Support Agent');
    await user.click(screen.getByRole('tab', { name: /策略与用量/ }));
    expect(await screen.findByText('平台硬策略')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /新建策略/ }));
    expect(await screen.findByText('新建 Agent 策略')).toBeInTheDocument();
    expect(screen.getByTitle('租户')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /^下一步$/ }));
    await user.click(screen.getByRole('button', { name: /^完成$/ }));

    await waitFor(() => expect(agentApiMock.putAgentPolicy).toHaveBeenCalledWith('TENANT', undefined, expect.objectContaining({
      executionEnabled: false,
      expectedVersion: '0'
    })));
  });

  it('creates a skill release with array defaults required by the backend contract', async () => {
    const user = userEvent.setup();
    renderPage();

    await screen.findByText('Support Agent');
    await user.click(screen.getByRole('tab', { name: /Skill 与 MCP/ }));
    const skillRow = await screen.findByRole('row', { name: /workflow-basics/ });
    await user.click(within(skillRow).getByRole('button', { name: /新建 Release/ }));
    expect(await screen.findByText('新建 Skill Release')).toBeInTheDocument();
    expect(screen.queryByLabelText('Resource Refs JSON')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /^完成$/ }));

    await waitFor(() => expect(agentApiMock.createAgentSkillRelease).toHaveBeenCalledWith('1101', expect.objectContaining({
      resourceRefs: [],
      applicability: {},
      skillRefs: [],
      capabilityRefs: []
    })));
  });

  it('opens actual MCP discovery and displays health without manual success actions', async () => {
    const user = userEvent.setup();
    agentApiMock.getAgentMcpConnection.mockResolvedValueOnce(mcpConnection()).mockResolvedValue({ ...mcpConnection(), discoveryCurrent: true, recentDiscovery: { ...mcpDiscoverySnapshot(), toolsPayload: [{ name: 'registry.search' }], resourcesPayload: [], promptsPayload: [] } });
    renderPage();
    await screen.findByText('Support Agent');
    await user.click(screen.getByRole('tab', { name: 'Skill 与 MCP' }));
    const row = await screen.findByRole('row', { name: /hk-registry/ });
    await user.click(within(row).getByRole('button', { name: '发现与暂存' }));
    await user.click(await screen.findByRole('button', { name: '执行发现' }));
    await waitFor(() => expect(agentApiMock.discoverAgentMcpConnection).toHaveBeenCalledWith('1201'));
    expect(await screen.findByText(/registry.search/)).toBeInTheDocument();
  });

  it('disables real discovery for disabled connections while retaining health access', async () => {
    agentApiMock.getAgentMcpConnection.mockResolvedValue(mcpConnection({ status: 'DISABLED' }));
    renderPage(); await screen.findByText('Support Agent');
    fireEvent.click(screen.getByRole('tab', { name: 'Skill 与 MCP' }));
    fireEvent.click(await screen.findByRole('button', { name: '发现与暂存' }));
    expect(await screen.findByRole('button', { name: '执行发现' })).toBeDisabled();
  });

  it('preserves existing MCP configuration when editing only display fields', async () => {
    const user = userEvent.setup(); agentApiMock.updateAgentMcpConnection.mockResolvedValue(mcpConnection());
    renderPage(); await screen.findByText('Support Agent');
    await user.click(screen.getByRole('tab', { name: 'Skill 与 MCP' }));
    const row = await screen.findByRole('row', { name: /hk-registry/ });
    await user.click(within(row).getByRole('button', { name: '编辑' }));
    expect(await screen.findByText(/当前认证：api-token · API_KEY/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '下一步' }));
    await user.click(screen.getByRole('button', { name: '完成' }));
    await waitFor(() => expect(agentApiMock.updateAgentMcpConnection).toHaveBeenCalled());
    expect(agentApiMock.updateAgentMcpConnection.mock.calls[0][1]).not.toHaveProperty('credentialBindings');
    expect(agentApiMock.updateAgentMcpConnection.mock.calls[0][1]).not.toHaveProperty('egressPolicy');
  });

  it('restores the conversation selected in the URL after a page reload', async () => {
    renderPage('/platform/agents?thread=3001');
    await waitFor(() => expect(agentApiMock.getAgentConversation).toHaveBeenCalledWith('3001', { limit: 20 }, expect.any(AbortSignal)));
    expect(await screen.findByRole('button', { name: '继续对话' })).toBeVisible();
  });

  it('opens an owned existing conversation and renders its final model reply', async () => {
    const latestRun = { runId: '6001', status: 'SUCCEEDED', inputMessageId: '4001', finalMessageId: '4002', approvalIds: [] };
    agentApiMock.getAgentConversation.mockResolvedValue({
      head: { threadId: '3001', executionPurpose: 'PRODUCTION', lastMessageSequence: '2', cursor: 'completed', latestRun, assistantSourceUnavailable: false, approvalReadAllowed: true },
      runs: [latestRun], messages: [{ messageId: '4002', threadId: '3001', messageSequence: '2',
        role: 'ASSISTANT', runId: '6001', contentAvailable: true, content: { text: '模型最终回答' } }]
    });
    renderPage(); await screen.findByText('Support Agent');
    fireEvent.click(screen.getByRole('tab', { name: '运行调试' }));
    const continueButton = await screen.findByRole('button', { name: '继续对话' });
    expect(continueButton.closest('tr')).toHaveTextContent('Support Agent');
    expect(continueButton.closest('tr')).toHaveTextContent(formatDateTime(thread().createdAt));
    expect(continueButton.closest('tr')).not.toHaveTextContent(thread().createdAt);
    fireEvent.click(continueButton);
    expect(await screen.findByText('模型最终回答')).toBeInTheDocument();
    expect(agentApiMock.createAgentThread).not.toHaveBeenCalled();
  });

  it('requires both the resource permission and ALL scope for each list and its actions', async () => {
    grants.permissions = ['agent:definition:read', 'agent:skill:read', 'agent:thread:run', 'agent:mcp:manage'];
    grants.scopes = ['agent:definition', 'agent:mcp'];
    grants.self = ['agent:skill', 'agent:thread'];
    renderPage();
    await screen.findByText('Support Agent');
    expect(screen.queryByRole('tab', { name: /Skill|MCP|运行调试/ })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /新建 Release|绑定 Alias|创建 Agent/ })).not.toBeInTheDocument();
    const user = userEvent.setup();
    const list = screen.getByRole('region', { name: 'Agent Definition' });
    const refresh = screen.getByRole('button', { name: '刷新 Agent 控制台' });
    await waitFor(() => expect(list).toHaveAttribute('aria-busy', 'false'));
    let finish!: (page: unknown) => void;
    agentApiMock.listAgentDefinitions.mockReturnValueOnce(new Promise(resolve => { finish = resolve; }));
    await user.click(refresh);
    await waitFor(() => expect(list).toHaveAttribute('aria-busy', 'true'));
    await user.keyboard('{Enter}');
    expect(agentApiMock.listAgentDefinitions).toHaveBeenCalledTimes(2);
    await act(async () => finish({ items: [definition({ name: '更新后的 Agent' })] }));
    expect(await within(list).findByText('更新后的 Agent')).toBeVisible();
    expect(within(list).queryByText('Support Agent')).not.toBeInTheDocument();
    expect(list).toHaveAttribute('aria-busy', 'false');
    expect(agentApiMock.listAgentMcpConnections).not.toHaveBeenCalled();
    expect(agentApiMock.listAgentSkills).not.toHaveBeenCalled();
    expect(agentApiMock.listAgentRuns).not.toHaveBeenCalled();
  });

  it('shows MCP by itself without fetching Skill data or rendering a Skill editor', async () => {
    grants.permissions = ['agent:mcp:read', 'agent:skill:read', 'agent:skill:manage'];
    grants.scopes = ['agent:mcp'];
    renderPage();
    expect(await screen.findByText('hk-registry')).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: 'MCP' })).toHaveAttribute('aria-selected', 'true');
    expect(screen.queryByText('Agent Skill')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /创建 Skill|新建 MCP/ })).not.toBeInTheDocument();
    expect(agentApiMock.listAgentSkills).not.toHaveBeenCalled();
    expect(agentApiMock.listAgentDefinitions).not.toHaveBeenCalled();
  });

  it('keeps the thread permission independent from run history and approvals', async () => {
    grants.permissions = ['agent:definition:read', 'agent:thread:run', 'agent:run:read', 'agent:approval:read'];
    grants.scopes = ['agent:definition', 'agent:thread'];
    renderPage();
    await screen.findByText('Support Agent');
    fireEvent.click(screen.getByRole('tab', { name: '运行调试' }));
    expect(await screen.findByText('当前账号无法查看会话和运行记录')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '发起 Agent Run' })).toBeEnabled();
    expect(screen.queryByRole('combobox', { name: '运行状态' })).not.toBeInTheDocument();
    expect(screen.queryByRole('tab', { name: '审批' })).not.toBeInTheDocument();
    expect(agentApiMock.listAgentRuns).not.toHaveBeenCalled();
    expect(agentApiMock.listAgentThreads).not.toHaveBeenCalled();
    expect(agentApiMock.listAgentApprovals).not.toHaveBeenCalled();
  });

  it('drops cached lists and open forms when grants change within the same session', async () => {
    grants.permissions = ['agent:definition:read', 'agent:definition:manage', 'agent:usage:read'];
    grants.scopes = ['agent:definition', 'agent:usage'];
    const view = renderPage();
    await screen.findByText('Support Agent');
    fireEvent.click(screen.getByRole('button', { name: /创建 Agent/ }));
    expect(await screen.findByRole('dialog')).toBeInTheDocument();
    expect(agentApiMock.listAgentCapabilities).not.toHaveBeenCalled();
    expect(agentApiMock.listAgentModelProfiles).not.toHaveBeenCalled();
    expect(agentApiMock.listAgentSkills).not.toHaveBeenCalled();
    grants.scopes = ['agent:usage'];
    view.rerender(wrapper());
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.queryByText('Support Agent')).not.toBeInTheDocument();
    expect(await screen.findByText('tool.calls')).toBeInTheDocument();
    expect(agentApiMock.listAgentPolicies).not.toHaveBeenCalled();
    expect(agentApiMock.getAgentPlatformPolicy).not.toHaveBeenCalled();
    grants.switching = true;
    view.rerender(wrapper());
    expect(screen.getByText('当前账号没有可用的 Agent 数据范围')).toBeVisible();
    expect(screen.queryByText('tool.calls')).not.toBeInTheDocument();
  });

  it('ignores a late response across applications and reloads rows across tenants', async () => {
    let finish!: (page: unknown) => void;
    agentApiMock.listAgentDefinitions
      .mockReturnValueOnce(new Promise(resolve => { finish = resolve; }))
      .mockResolvedValueOnce({ items: [definition({ name: '另一个应用' })] })
      .mockResolvedValueOnce({ items: [definition({ name: '另一个租户' })] });
    const view = renderPage();
    grants.app = '3';
    view.rerender(wrapper());
    expect(await screen.findByText('另一个应用')).toBeInTheDocument();
    await act(async () => finish({ items: [definition({ name: '旧应用' })] }));
    expect(screen.queryByText('旧应用')).not.toBeInTheDocument();
    grants.tenant = '12';
    view.rerender(wrapper());
    expect(screen.queryByText('另一个应用')).not.toBeInTheDocument();
    expect(await screen.findByText('另一个租户')).toBeInTheDocument();
    expect(agentApiMock.listAgentDefinitions).toHaveBeenCalledTimes(3);
  });

  it('updates an MCP connection without sending immutable connection code', async () => {
    const user = userEvent.setup();
    agentApiMock.updateAgentMcpConnection.mockResolvedValue(mcpConnection({ connectionName: 'HK Registry Updated' }));
    renderPage();

    await screen.findByText('Support Agent');
    await user.click(screen.getByRole('tab', { name: /Skill 与 MCP/ }));
    const connectionRow = await screen.findByRole('row', { name: /hk-registry/ });
    await user.click(within(connectionRow).getByRole('button', { name: /编辑/ }));

    const nameInput = await screen.findByLabelText('名称');
    await user.clear(nameInput);
    await user.type(nameInput, 'HK Registry Updated');
    await user.click(screen.getByRole('button', { name: /^下一步$/ }));
    await user.click(screen.getByLabelText('替换出站规则'));
    await user.click(screen.getByRole('button', { name: '新增出站规则' }));
    await user.type(screen.getByLabelText('Egress Policy键 1'), 'allowedHosts');
    await user.type(screen.getByLabelText('Egress Policy值 1'), 'mcp.example.com');
    await user.click(screen.getByRole('button', { name: /^完成$/ }));

    await waitFor(() => expect(agentApiMock.updateAgentMcpConnection).toHaveBeenCalled());
    const updatePayload = agentApiMock.updateAgentMcpConnection.mock.calls[0][1];
    expect(updatePayload).toEqual({
      name: 'HK Registry Updated',
      description: 'Registry MCP',
      transport: 'STREAMABLE_HTTP',
      endpointUri: 'https://mcp.example.com/mcp',
      egressPolicy: { allowedHosts: 'mcp.example.com' },
      expectedVersionNo: '1'
    });
    expect(updatePayload).not.toHaveProperty('code');
  });
});

async function selectOption(name: string, label: string) {
  fireEvent.mouseDown(screen.getByRole('combobox', { name }));
  fireEvent.click(await screen.findByText(label, { selector: '.ant-select-item-option-content' }));
}

function renderPage(entry = '/platform/agents') {
  return render(wrapper(entry));
}

function wrapper(entry = '/platform/agents') {
  return (
    <MemoryRouter initialEntries={[entry]}>
      <AntdApp>
        <AgentConsolePage />
        <ConsoleAddress />
      </AntdApp>
    </MemoryRouter>
  );
}

function ConsoleAddress() {
  const location = useLocation();
  return <span hidden data-testid="agent-console-address">{location.pathname + location.search}</span>;
}

function definition(overrides: Record<string, unknown> = {}) {
  return {
    definitionId: '1001',
    metadataScope: 'TENANT',
    code: 'support-agent',
    name: 'Support Agent',
    description: 'Support assistant',
    status: 'ACTIVE',
    lastReleaseNo: 1,
    versionNo: '3',
    createdAt: '2026-08-29T08:00:00Z',
    updatedAt: '2026-08-29T08:00:00Z',
    ...overrides
  };
}

function run(overrides: Record<string, unknown> = {}) {
  return {
    runId: '6001',
    threadId: '3001',
    agentReleaseId: '2001',
    inputMessageId: '4001',
    asyncJobId: '7001',
    status: 'RUNNING',
    currentStepId: '8001',
    approvalNeeded: false,
    lastEventSequence: '2',
    finalMessageId: null,
    safeErrorCode: null,
    createdAt: '2026-08-29T08:00:00Z',
    deadlineAt: '2026-08-29T08:05:00Z',
    startedAt: '2026-08-29T08:00:01Z',
    terminalAt: null,
    traceId: 'trace-agent',
    versionNo: '1',
    ...overrides
  };
}

function approval(overrides: Record<string, unknown> = {}) {
  return {
    approvalId: '8001',
    runId: '6001',
    stepId: '8002',
    toolCallId: '8003',
    asyncJobId: '7001',
    mode: 'SINGLE',
    riskLevel: 'REVERSIBLE_WRITE',
    frozenArgumentDigest: 'digest',
    status: 'PENDING',
    requiredDecisionCount: 1,
    acceptedDecisionCount: 0,
    expiresAt: '2026-08-29T08:05:00Z',
    createdAt: '2026-08-29T08:00:00Z',
    versionNo: '1',
    ...overrides
  };
}

function capability() {
  return {
    capabilityVersionId: '5001',
    metadataScope: 'TENANT',
    capabilityCode: 'saasforge.sandbox.run-code',
    capabilityVersion: 1,
    executionTarget: 'SANDBOX',
    status: 'ACTIVE',
    dataClassification: 'INTERNAL',
    requiredPermissions: ['sandbox:execution:run'],
    allowedPrincipalTypes: ['SYS_USER'],
    allowedAuthenticationMethods: ['BEARER'],
    audiences: ['agent-runtime'],
    riskLevel: 'REVERSIBLE_WRITE',
    minimumApprovalMode: 'SINGLE',
    idempotencyMode: 'IDEMPOTENCY_KEY_REQUIRED',
    timeoutMillis: '30000',
    maxInputBytes: '4096',
    maxOutputBytes: '65536',
    contentHash: 'a'.repeat(64),
    publishedAt: '2026-08-29T08:00:00Z'
  };
}

function modelProfile() {
  return {
    code: 'planner-safe',
    maxInputTokens: 128000,
    maxOutputTokens: 16000
  };
}

function skill() {
  return {
    definitionId: '1101',
    metadataScope: 'TENANT',
    skillCode: 'workflow-basics',
    skillName: 'Workflow Basics',
    description: 'Workflow guide',
    status: 'ACTIVE',
    lastReleaseNo: 1,
    versionNo: '1',
    createdAt: '2026-08-29T08:00:00Z',
    updatedAt: '2026-08-29T08:00:00Z'
  };
}

function skillRelease() {
  return {
    releaseId: '1102',
    definitionId: '1101',
    metadataScope: 'TENANT',
    releaseNo: 1,
    status: 'STAGED',
    bodyAvailable: true,
    bodyBytes: 56,
    bodyDigest: 'digest',
    resourcesDigest: 'resources-digest',
    applicabilityDigest: 'applicability-digest',
    skillDependencies: [],
    capabilityDependencies: [],
    idempotencyKey: 'agent-skill-release-test',
    requestHash: 'request-hash',
    contentHash: 'content-hash',
    createdByType: 'SYS_USER',
    createdById: '501',
    createdAt: '2026-08-29T08:00:00Z',
    versionNo: '1'
  };
}

function mcpConnection(overrides: Record<string, unknown> = {}) {
  return {
    connectionId: '1201',
    appId: '22',
    tenantId: '11',
    connectionCode: 'hk-registry',
    connectionName: 'HK Registry',
    description: 'Registry MCP',
    transport: 'STREAMABLE_HTTP',
    endpointUri: 'https://mcp.example.com/mcp',
    credentialBindings: [{ header: 'api-token', scheme: 'API_KEY' }],
    status: 'ACTIVE',
    createdByType: 'SYS_USER',
    createdById: '501',
    createdAt: '2026-08-29T08:00:00Z',
    updatedByType: 'SYS_USER',
    updatedById: '501',
    updatedAt: '2026-08-29T08:00:00Z',
    versionNo: '1',
    ...overrides
  };
}

function mcpDiscoverySnapshot(overrides: Record<string, unknown> = {}) {
  return {
    snapshotId: '1202',
    appId: '22',
    tenantId: '11',
    connectionId: '1201',
    snapshotNo: 1,
    discoveryStatus: 'SUCCEEDED',
    schemaDigest: '162c986ee56ee6521762214515839ab729014eeb1da9c7812c82277f1cc05916',
    discoveredByType: 'SYS_USER',
    discoveredById: '501',
    discoveredAt: '2026-08-29T08:00:00Z',
    ...overrides
  };
}

function policy(overrides: Record<string, unknown> = {}) {
  return {
    policyId: '9001',
    platform: false,
    targetScope: 'TENANT',
    scopeRefId: null,
    policyCode: 'AGENT_RUNTIME',
    policyVersion: 1,
    status: 'ACTIVE',
    content: {
      executionEnabled: true,
      maxModelTurns: '6',
      maxToolCalls: '8',
      maxWriteActions: '1',
      maxWallClockMillis: '300000',
      maxInputTokens: '64000',
      maxOutputTokens: '8000',
      maxOutputBytes: '524288',
      minimumRiskLevel: 'BUSINESS_MUTATION',
      minimumApprovalMode: 'DUAL'
    },
    createdAt: '2026-08-29T08:00:00Z',
    versionNo: '1',
    ...overrides
  };
}

function platformPolicy(overrides: Record<string, unknown> = {}) {
  return policy({
    policyId: undefined,
    platform: true,
    targetScope: undefined,
    scopeRefId: undefined,
    policyCode: 'runtime',
    policyVersion: 1,
    content: {
      executionEnabled: false,
      maxModelTurns: '4',
      maxToolCalls: '8',
      maxWriteActions: '1',
      maxWallClockMillis: '300000',
      maxInputTokens: '16000',
      maxOutputTokens: '2000',
      maxOutputBytes: '65536',
      minimumRiskLevel: 'READ_ONLY',
      minimumApprovalMode: 'NONE'
    },
    versionNo: '0',
    ...overrides
  });
}

function usageRow() {
  return {
    definitionId: '1001',
    capability: { code: 'platform.todo.list-own-open', version: 1 },
    usageCode: 'tool.calls',
    budgetUnit: 'TOOL_CALL',
    totalAmount: 2,
    entryCount: '2'
  };
}

function thread() {
  return {
    threadId: '3001',
    agentDefinitionId: '1001',
    agentReleaseId: '2001',
    creatorPrincipalType: 'SYS_USER',
    creatorPrincipalId: '501',
    authenticationMethod: 'BEARER',
    lastMessageSequence: '0',
    createdAt: '2026-08-29T08:00:00Z',
    versionNo: '1',
    idempotentReplay: false
  };
}

function runDetail() {
  return {
    run: run(),
    steps: [
      {
        stepId: '8101',
        runId: '6001',
        stepNo: '1',
        type: 'MODEL',
        status: 'RUNNING',
        safeErrorCode: null,
        createdAt: '2026-08-29T08:00:00Z',
        startedAt: '2026-08-29T08:00:01Z',
        terminalAt: null,
        versionNo: '1'
      }
    ],
    toolCalls: [],
    checkpoint: {
      checkpointId: '9101',
      runId: '6001',
      releaseId: '2001',
      runVersionNo: '1',
      eventSequence: '2',
      nextAction: 'MODEL_TURN',
      safeState: { phase: 'RUNNING' },
      createdAt: '2026-08-29T08:00:02Z'
    },
    events: [
      {
        eventId: '9901',
        runId: '6001',
        sequence: '1',
        eventType: 'RUN_CREATED',
        safePayload: { source: 'test' },
        createdAt: '2026-08-29T08:00:00Z'
      }
    ]
  };
}
