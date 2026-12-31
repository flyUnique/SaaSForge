import { App as AntdApp } from 'antd';
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type { AgentCapability, AgentDefinitionDetail, AgentDefinitionSummary, AgentModelProfile, AgentSkillSummary } from '../../entities/agent/types';
import { ApiError } from '../../shared/api/httpClient';
import { AgentCreateDrawer } from './AgentCreateDrawer';

const agentApiMock = vi.hoisted(() => ({
  createAgentDefinition: vi.fn(),
  createAgentDefinitionRelease: vi.fn(),
  getAgentDefinition: vi.fn(),
  putAgentReleaseAlias: vi.fn(),
  publishAgentDefinitionRelease: vi.fn()
}));

vi.mock('../../shared/api/agentApi', () => agentApiMock);

const definition: AgentDefinitionSummary = {
  definitionId: '1001',
  metadataScope: 'TENANT',
  code: 'new-agent',
  name: 'New Agent',
  status: 'ACTIVE',
  lastReleaseNo: 0,
  studioAvailable: true,
  previewAvailable: false,
  versionNo: '1',
  createdAt: '2026-08-29T08:00:00Z',
  updatedAt: '2026-08-29T08:00:00Z'
};

const definitionDetail: AgentDefinitionDetail = {
  definition,
  releases: [{
    releaseId: '2001',
    definitionId: '1001',
    metadataScope: 'TENANT',
    releaseNo: 1,
    status: 'STAGED',
    content: {
      modelProfileCode: 'planner-safe',
      requiredProviderCapabilities: [],
      inputMessageClassification: 'CONFIDENTIAL',
      outputMessageClassification: 'INTERNAL',
      retentionPolicy: {
        messageContent: 'P7D',
        toolArguments: 'P7D',
        toolResult: 'P7D',
        approvalFrozenArguments: 'P7D'
      },
      timingPolicy: { approvalTtl: 'PT5M' },
      audiences: ['agent-runtime'],
      allowedPrincipalTypes: ['SYS_USER'],
      allowedAuthenticationMethods: ['BEARER'],
      maxModelTurns: 4,
      maxToolCalls: 8,
      maxWriteActions: 1,
      maxWallClockMillis: '300000',
      maxInputTokens: '16000',
      maxOutputTokens: '2000',
      maxOutputBytes: '65536',
      minimumRiskLevel: 'READ_ONLY',
      minimumApprovalMode: 'NONE',
      systemInstructionPresent: true,
      systemInstructionBytes: 12
    },
    capabilityBindings: [],
    skillBindings: [],
    versionNo: '1',
    createdAt: '2026-08-29T08:00:00Z'
  }],
  aliases: []
};

const modelProfiles: AgentModelProfile[] = [{ code: 'planner-safe', maxInputTokens: 128000, maxOutputTokens: 16000 }];
const capabilities: AgentCapability[] = [];
const skills: AgentSkillSummary[] = [];

function renderDrawer(props: Partial<Parameters<typeof AgentCreateDrawer>[0]> = {}) {
  const onClose = vi.fn();
  const onCreated = vi.fn().mockResolvedValue(undefined);
  render(
    <AntdApp>
      <AgentCreateDrawer
        open
        canPublish
        mode="create"
        modelProfiles={modelProfiles}
        capabilities={capabilities}
        skills={skills}
        onClose={onClose}
        onCreated={onCreated}
        {...props}
      />
    </AntdApp>
  );
  return { onClose, onCreated };
}

async function advanceFromDefinitionToAlias() {
  fireEvent.change(screen.getByLabelText('编码'), { target: { value: 'new-agent' } });
  fireEvent.change(screen.getByLabelText('名称'), { target: { value: 'New Agent' } });
  fireEvent.click(screen.getByRole('button', { name: '下一步' }));
  expect(await screen.findByRole('button', { name: '上一步' })).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '下一步' }));
  fireEvent.click(screen.getByRole('button', { name: '下一步' }));
  fireEvent.click(screen.getByRole('button', { name: '下一步' }));
  await waitFor(() => expect(agentApiMock.createAgentDefinitionRelease).toHaveBeenCalled());
  expect(await screen.findByRole('button', { name: '跳过' })).toBeInTheDocument();
}

describe('AgentCreateDrawer', () => {
  beforeEach(() => {
    agentApiMock.publishAgentDefinitionRelease.mockResolvedValue({ ...definitionDetail.releases[0], status: 'ACTIVE', versionNo: '2' });
    agentApiMock.createAgentDefinition.mockResolvedValue(definitionDetail);
    agentApiMock.createAgentDefinitionRelease.mockResolvedValue(definitionDetail.releases[0]);
    agentApiMock.getAgentDefinition.mockResolvedValue(definitionDetail);
    agentApiMock.putAgentReleaseAlias.mockResolvedValue({
      aliasId: '3001',
      definitionId: '1001',
      aliasCode: 'prod',
      releaseId: '2001',
      status: 'ACTIVE',
      createdAt: '2026-08-29T08:00:00Z',
      versionNo: '1'
    });
  });

  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
  });

  it('protects unfinished output JSON when closing a release wizard', async () => {
    const { onClose } = renderDrawer({ mode: 'release', definition });
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    fireEvent.click(await screen.findByText('高级'));
    fireEvent.click(await screen.findByRole('button', { name: /新增字段/ }));
    fireEvent.click(screen.getByRole('button', { name: '取消' }));
    expect(onClose).not.toHaveBeenCalled();
    fireEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
    expect(agentApiMock.createAgentDefinitionRelease).not.toHaveBeenCalled();
  });
  it('closes a saved definition without a draft prompt and asks the list to reconcile once', async () => {
    const { onClose, onCreated } = renderDrawer();
    expect(screen.getByText(/下一步将保存基本信息/)).toBeVisible();
    fireEvent.change(screen.getByLabelText('编码'), { target: { value: 'new-agent' } });
    fireEvent.change(screen.getByLabelText('名称'), { target: { value: 'New Agent' } });
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    await screen.findByRole('button', { name: '上一步' });
    expect(screen.getByText(/基本信息已保存/)).toBeVisible();
    fireEvent.click(screen.getByRole('button', { name: '上一步' }));
    expect(screen.getByLabelText('编码')).toBeDisabled();
    expect(screen.getByText(/基本信息已保存/)).toBeVisible();
    fireEvent.click(screen.getByRole('button', { name: '取消' }));
    await waitFor(() => expect(onClose).toHaveBeenCalledWith({ refresh: true }));
    expect(onClose).toHaveBeenCalledOnce();
    expect(onCreated).not.toHaveBeenCalled();
    expect(agentApiMock.createAgentDefinitionRelease).not.toHaveBeenCalled();
  });

  it('creates definition and release then skips alias', async () => {
    const { onCreated } = renderDrawer();
    await advanceFromDefinitionToAlias();

    expect(agentApiMock.createAgentDefinition).toHaveBeenCalledWith(expect.objectContaining({
      code: 'new-agent',
      name: 'New Agent',
      metadataScope: 'TENANT'
    }));
    expect(agentApiMock.createAgentDefinitionRelease).toHaveBeenCalledWith('1001', expect.objectContaining({
      capabilityRefs: [],
      skillRefs: [],
      audiences: ['agent-runtime'],
      outputSchema: { type: 'object' },
      idempotencyKey: expect.stringMatching(/^agent-release-/)
    }));
    expect(agentApiMock.createAgentDefinitionRelease.mock.calls[0][1]).not.toHaveProperty('capabilityRefsJson');
    expect(screen.queryByText('幂等键')).not.toBeInTheDocument();
    expect(screen.queryByLabelText('Definition ID')).not.toBeInTheDocument();
    expect(screen.queryByLabelText('Capability Refs JSON')).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: '跳过' }));
    await waitFor(() => expect(onCreated).toHaveBeenCalledTimes(1));
    expect(agentApiMock.putAgentReleaseAlias).not.toHaveBeenCalled();
  });

  it('publishes STAGED release before binding prod alias on finish', async () => {
    agentApiMock.getAgentDefinition.mockResolvedValueOnce({
      ...definitionDetail,
      releases: [
        { ...definitionDetail.releases[0], releaseId: '1999', status: 'ACTIVE' },
        { ...definitionDetail.releases[0], status: 'ACTIVE', versionNo: '2' }
      ]
    });
    renderDrawer();
    await advanceFromDefinitionToAlias();
    expect(agentApiMock.publishAgentDefinitionRelease).toHaveBeenCalledWith('1001', '2001', { metadataScope: 'TENANT', expectedVersionNo: '1' });
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await waitFor(() => expect(agentApiMock.putAgentReleaseAlias).toHaveBeenCalledWith('1001', 'prod', {
      metadataScope: 'TENANT',
      releaseId: '2001',
      expectedVersionNo: '0'
    }));
  });

  it('starts from model step when adding a release to an existing definition', async () => {
    renderDrawer({ mode: 'release', definition });
    expect(screen.queryByLabelText('编码')).not.toBeInTheDocument();
    expect(screen.getByLabelText('系统指令')).toBeInTheDocument();
    expect(agentApiMock.createAgentDefinition).not.toHaveBeenCalled();
  });

  it.each([
    ['最大模型轮次', 'maxModelTurns'],
    ['最大工具调用数', 'maxToolCalls'],
    ['最大写操作', 'maxWriteActions']
  ])('requires a positive integer for %s before creating a release', async (label, field) => {
    const user = userEvent.setup();
    renderDrawer({ mode: 'release', definition });
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    const input = screen.getByLabelText(label);

    for (const value of ['0', '1.5', '']) {
      await user.clear(input);
      if (value) await user.type(input, value);
      await user.click(screen.getByRole('button', { name: '下一步' }));
      expect(await screen.findByText('请输入正整数')).toBeVisible();
      expect(input).toBeEnabled();
      expect(agentApiMock.createAgentDefinitionRelease).not.toHaveBeenCalled();
    }

    await user.type(input, '1');
    const stepper = within(input.closest('.ant-input-number') as HTMLElement);
    await user.click(stepper.getByRole('button', { name: 'Increase Value' }));
    expect(input).toHaveValue('2');
    await user.click(stepper.getByRole('button', { name: 'Decrease Value' }));
    expect(input).toHaveValue('1');
    fireEvent.keyDown(input, { key: 'ArrowUp', keyCode: 38 });
    expect(input).toHaveValue('2');
    fireEvent.keyDown(input, { key: 'ArrowDown', keyCode: 40 });
    expect(input).toHaveValue('1');
    await user.click(screen.getByRole('button', { name: '下一步' }));
    expect(await screen.findByRole('button', { name: '跳过' })).toBeInTheDocument();
    expect(agentApiMock.createAgentDefinitionRelease).toHaveBeenCalledWith('1001', expect.objectContaining({ [field]: 1 }));
  });

  it('reopens advanced settings at the first invalid limit and keeps decimal strings exact', async () => {
    const user = userEvent.setup();
    renderDrawer({ mode: 'release', definition });
    const next = () => user.click(screen.getByRole('button', { name: '下一步' }));
    await next();
    await next();
    const advanced = screen.getByText('高级');
    await user.click(advanced);
    const fields = [
    ['最大耗时 ms', 'maxWallClockMillis'],
    ['最大输入 Token', 'maxInputTokens'],
    ['最大输出 Token', 'maxOutputTokens'],
    ['最大输出字节', 'maxOutputBytes']
  ];
    const invalid = ['', '0', '2.5', '9223372036854775808'];
    fields.forEach(([label], index) => fireEvent.change(screen.getByLabelText(label), { target: { value: invalid[index] } }));
    await user.click(advanced);
    for (const [label] of fields) {
      await next();
      const input = screen.getByLabelText(label);
      await waitFor(() => expect(input).toHaveFocus());
      expect(input).toBeVisible();
      expect(agentApiMock.createAgentDefinitionRelease).not.toHaveBeenCalled();
      fireEvent.change(input, { target: { value: '9007199254740993' } });
    }
    await next();
    const limits = Object.fromEntries(fields.map(([, field]) => [field, '9007199254740993']));
    await waitFor(() => expect(agentApiMock.createAgentDefinitionRelease).toHaveBeenCalledWith('1001', expect.objectContaining(limits)));
  });

  it('loads releases into a select for alias-only mode', async () => {
    renderDrawer({ mode: 'alias', definition: { ...definition, lastReleaseNo: 1 } });
    expect(await screen.findByRole('combobox', { name: 'Release' })).toBeInTheDocument();
    expect(screen.queryByLabelText('Release ID')).not.toBeInTheDocument();
    await waitFor(() => expect(agentApiMock.getAgentDefinition).toHaveBeenCalledWith('1001'));
  });
  it('explains that rebinding a disabled alias keeps it disabled and uses the exact revision', async () => {
    agentApiMock.getAgentDefinition.mockResolvedValue({ ...definitionDetail,
      releases: [{ ...definitionDetail.releases[0], status: 'ACTIVE' }],
      aliases: [{ aliasCode: 'prod', releaseId: '1999', status: 'DISABLED', versionNo: '9007199254740994' }]
    });
    renderDrawer({ mode: 'alias', definition });
    await screen.findByText(/改绑后仍会保持停用/);
    fireEvent.change(screen.getByLabelText('Alias Code'), { target: { value: ' prod ' } });
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await waitFor(() => expect(agentApiMock.putAgentReleaseAlias).toHaveBeenCalledWith('1001', 'prod', {
      metadataScope: 'TENANT', releaseId: '2001', expectedVersionNo: '9007199254740994'
    }));
  });

  it('uses the current alias version and excludes staged releases', async () => {
    agentApiMock.getAgentDefinition.mockResolvedValue({ ...definitionDetail,
      releases: [{ ...definitionDetail.releases[0], status: 'ACTIVE' }, { ...definitionDetail.releases[0], releaseId: '2002', releaseNo: 2 }],
      aliases: [{ aliasCode: 'prod', releaseId: '2001', status: 'ACTIVE', versionNo: '7' }]
    });
    renderDrawer({ mode: 'alias', definition });
    await waitFor(() => expect(screen.getByTitle('2001 / #1')).toBeInTheDocument());
    fireEvent.mouseDown(screen.getByRole('combobox', { name: 'Release' }));
    expect(screen.queryByText('2002 / #2')).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await waitFor(() => expect(agentApiMock.putAgentReleaseAlias).toHaveBeenCalledWith('1001', 'prod', expect.objectContaining({ expectedVersionNo: '7' })));
  });

  it('saves staged release without publish permission and never binds it', async () => {
    renderDrawer({ canPublish: false });
    await advanceFromDefinitionToAlias();
    expect(screen.getByText(/已保存待发布版本/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await waitFor(() => expect(agentApiMock.createAgentDefinitionRelease).toHaveBeenCalledTimes(1));
    expect(agentApiMock.publishAgentDefinitionRelease).not.toHaveBeenCalled();
    expect(agentApiMock.putAgentReleaseAlias).not.toHaveBeenCalled();
  });

  it('retains the release request and key after an unknown result', async () => {
    agentApiMock.createAgentDefinitionRelease.mockRejectedValueOnce(new Error('network response lost'));
    renderDrawer();
    fireEvent.change(screen.getByLabelText('编码'), { target: { value: 'new-agent' } });
    fireEvent.change(screen.getByLabelText('名称'), { target: { value: 'New Agent' } });
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    await screen.findByRole('button', { name: '上一步' });
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    await screen.findByText('network response lost');
    expect(screen.getByLabelText('最大写操作')).toBeDisabled();
    const first = agentApiMock.createAgentDefinitionRelease.mock.calls[0][1];
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    await screen.findByRole('button', { name: '完成' });
    expect(agentApiMock.createAgentDefinitionRelease.mock.calls[1][1]).toEqual(first);
  });

  it('blocks another definition creation while its first outcome is unknown', async () => {
    agentApiMock.createAgentDefinition.mockRejectedValueOnce(new Error('definition response lost'));
    renderDrawer();
    fireEvent.change(screen.getByLabelText('编码'), { target: { value: 'unknown-agent' } });
    fireEvent.change(screen.getByLabelText('名称'), { target: { value: 'Unknown' } });
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    await screen.findByText(/请在定义列表核对/);
    expect(screen.getByRole('button', { name: '下一步' })).toBeDisabled();
    expect(screen.getByLabelText('编码')).toBeDisabled();
    expect(agentApiMock.createAgentDefinition).toHaveBeenCalledTimes(1);
  });

  it('refreshes conflicting alias context and requires a new explicit confirmation', async () => {
    const active = { ...definitionDetail.releases[0], status: 'ACTIVE' };
    agentApiMock.getAgentDefinition.mockResolvedValueOnce({ ...definitionDetail, releases: [active], aliases: [{ aliasCode: 'prod', versionNo: '7' }] })
      .mockResolvedValue({ ...definitionDetail, releases: [active], aliases: [{ aliasCode: 'prod', versionNo: '8' }] });
    agentApiMock.putAgentReleaseAlias.mockRejectedValueOnce(new ApiError('validation', 'conflict', 409));
    renderDrawer({ mode: 'alias', definition });
    await screen.findByTitle('2001 / #1');
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await screen.findByText(/Alias 已被修改/);
    expect(agentApiMock.putAgentReleaseAlias).toHaveBeenCalledTimes(1);
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await waitFor(() => expect(agentApiMock.putAgentReleaseAlias).toHaveBeenCalledTimes(2));
    expect(agentApiMock.putAgentReleaseAlias.mock.calls[1][2].expectedVersionNo).toBe('8');
  });

  it('does not silently bind an older release when the version just published is no longer active', async () => {
    agentApiMock.getAgentDefinition.mockResolvedValueOnce({
      ...definitionDetail,
      releases: [
        { ...definitionDetail.releases[0], status: 'ACTIVE', releaseId: '1999' },
        { ...definitionDetail.releases[0], status: 'RETIRED', versionNo: '3' }
      ]
    });
    renderDrawer();
    await advanceFromDefinitionToAlias();
    const release = screen.getByRole('combobox', { name: 'Release' });
    expect(screen.queryByTitle('1999 / #1')).not.toBeInTheDocument();
    expect(screen.queryByTitle('2001 / #1')).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await waitFor(() => expect(release).toHaveFocus());
    expect(agentApiMock.putAgentReleaseAlias).not.toHaveBeenCalled();
  });

  it('can skip a failed alias lookup after publishing without a second publish or bind', async () => {
    agentApiMock.getAgentDefinition.mockRejectedValueOnce(new Error('release list unavailable'));
    const { onCreated } = renderDrawer();
    await advanceFromDefinitionToAlias();
    await screen.findByText('release list unavailable');
    expect(screen.getByRole('button', { name: '完成' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: '跳过' }));
    await waitFor(() => expect(onCreated).toHaveBeenCalledTimes(1));
    expect(agentApiMock.publishAgentDefinitionRelease).toHaveBeenCalledTimes(1);
    expect(agentApiMock.putAgentReleaseAlias).not.toHaveBeenCalled();
  });

  it('does not repeat a saved alias when refreshing the list fails', async () => {
    agentApiMock.getAgentDefinition.mockResolvedValueOnce({
      ...definitionDetail, releases: [{ ...definitionDetail.releases[0], status: 'ACTIVE', versionNo: '2' }]
    });
    const onCreated = vi.fn().mockRejectedValueOnce(new Error('list unavailable')).mockResolvedValue(undefined);
    renderDrawer({ onCreated });
    await advanceFromDefinitionToAlias();
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await screen.findByText('list unavailable');
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await waitFor(() => expect(onCreated).toHaveBeenCalledTimes(2));
    expect(agentApiMock.putAgentReleaseAlias).toHaveBeenCalledTimes(1);
  });

  it('keeps release limits editable after a definitive create rejection', async () => {
    agentApiMock.createAgentDefinitionRelease.mockRejectedValueOnce(new ApiError('validation', 'limit rejected', 400));
    renderDrawer({ mode: 'release', definition });
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    await screen.findByText('limit rejected');
    expect(screen.getByLabelText('最大写操作')).toBeEnabled();
  });

  it('recovers a committed publish response without creating or publishing another release', async () => {
    agentApiMock.publishAgentDefinitionRelease.mockRejectedValueOnce(new Error('publish response lost'));
    agentApiMock.getAgentDefinition.mockResolvedValue({ ...definitionDetail, releases: [{ ...definitionDetail.releases[0], status: 'ACTIVE', versionNo: '2' }] });
    renderDrawer({ mode: 'release', definition });
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    await screen.findByText('publish response lost');
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    await screen.findByRole('button', { name: '完成' });
    expect(agentApiMock.createAgentDefinitionRelease).toHaveBeenCalledTimes(1);
    expect(agentApiMock.publishAgentDefinitionRelease).toHaveBeenCalledTimes(1);
    expect(screen.getByTitle('2001 / #1')).toBeInTheDocument();
  });

  it('keeps the draft intact when dependency arrays reload', async () => {
    const props = { open: true, mode: 'release' as const, definition, modelProfiles, capabilities, skills, onClose: vi.fn(), onCreated: vi.fn() };
    const view = render(<AntdApp><AgentCreateDrawer {...props} /></AntdApp>);
    fireEvent.change(screen.getByLabelText('系统指令'), { target: { value: 'Keep my draft' } });
    view.rerender(<AntdApp><AgentCreateDrawer {...props} definition={{ ...definition }} modelProfiles={[...modelProfiles]} skills={[...skills]} /></AntdApp>);
    expect(screen.getByLabelText('系统指令')).toHaveValue('Keep my draft');
  });

  it('ignores an old alias context after the selected definition changes', async () => {
    let complete!: (value: unknown) => void;
    agentApiMock.getAgentDefinition.mockReturnValueOnce(new Promise((resolve) => { complete = resolve; })).mockResolvedValue({
      definition: { ...definition, definitionId: '1002' },
      releases: [{ ...definitionDetail.releases[0], definitionId: '1002', releaseId: '2002', status: 'ACTIVE' }], aliases: []
    });
    const props = { open: true, mode: 'alias' as const, definition, modelProfiles, capabilities, skills, onClose: vi.fn(), onCreated: vi.fn() };
    const view = render(<AntdApp><AgentCreateDrawer {...props} /></AntdApp>);
    await waitFor(() => expect(agentApiMock.getAgentDefinition).toHaveBeenCalledWith('1001'));
    view.rerender(<AntdApp><AgentCreateDrawer {...props} definition={{ ...definition, definitionId: '1002' }} /></AntdApp>);
    await screen.findByTitle('2002 / #1');
    await act(async () => complete({ ...definitionDetail, releases: [{ ...definitionDetail.releases[0], status: 'ACTIVE' }] }));
    expect(screen.getByTitle('2002 / #1')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await waitFor(() => expect(agentApiMock.putAgentReleaseAlias).toHaveBeenCalledWith('1002', 'prod', expect.objectContaining({ releaseId: '2002' })));
  });

});
