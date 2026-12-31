import { App as AntdApp } from 'antd';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type { AgentSkillSummary } from '../../entities/agent/types';
import { ApiError } from '../../shared/api/httpClient';
import { SkillCreateDrawer } from './SkillCreateDrawer';

const agentApiMock = vi.hoisted(() => ({
  createAgentSkillDefinition: vi.fn(),
  createAgentSkillRelease: vi.fn()
}));

vi.mock('../../shared/api/agentApi', () => agentApiMock);

const skill: AgentSkillSummary = {
  definitionId: '1101',
  metadataScope: 'TENANT',
  skillCode: 'workflow-basics',
  skillName: 'Workflow Basics',
  status: 'ACTIVE',
  lastReleaseNo: 1,
  versionNo: '1',
  createdAt: '2026-08-29T08:00:00Z',
  updatedAt: '2026-08-29T08:00:00Z'
};

function renderDrawer(props: Partial<Parameters<typeof SkillCreateDrawer>[0]> = {}) {
  const onCreated = vi.fn().mockResolvedValue(undefined);
  const drawer = (open: boolean) => (
    <AntdApp>
      <SkillCreateDrawer
        mode="create"
        capabilities={[]}
        skills={[skill]}
        onClose={vi.fn()}
        onCreated={onCreated}
        {...props}
        open={open}
      />
    </AntdApp>
  );
  const view = render(drawer(props.open ?? true));
  return { onCreated, setOpen: (open: boolean) => view.rerender(drawer(open)) };
}

describe('SkillCreateDrawer', () => {
  beforeEach(() => {
    vi.resetAllMocks();
    agentApiMock.createAgentSkillDefinition.mockResolvedValue({
      definition: skill,
      releases: []
    });
    agentApiMock.createAgentSkillRelease.mockResolvedValue({
      releaseId: '2101',
      definitionId: '1101',
      metadataScope: 'TENANT',
      releaseNo: 1,
      status: 'STAGED',
      bodyAvailable: true,
      bodyBytes: 12,
      skillDependencies: [],
      capabilityDependencies: [],
      createdAt: '2026-08-29T08:00:00Z',
      versionNo: '1'
    });
  });

  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
  });

  it.each([false, true])('offers APP ownership only to authorized administrators (allowed=%s)', async allowApp => {
    renderDrawer({ allowApp });
    fireEvent.mouseDown(await screen.findByRole('combobox', { name: '范围' }));
    expect(await screen.findAllByText('租户')).not.toHaveLength(0);
    expect(Boolean(screen.queryByText('应用'))).toBe(allowApp);
  });

  it('protects a Skill draft before saving and does not reload a list that has not changed', async () => {
    const onClose = vi.fn();
    renderDrawer({ onClose });
    fireEvent.change(screen.getByLabelText('编码'), { target: { value: 'pending-skill' } });
    fireEvent.click(screen.getByRole('button', { name: '取消' }));
    fireEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
    await waitFor(() => expect(screen.queryByRole('button', { name: '继续编辑' })).not.toBeInTheDocument());
    expect(onClose).not.toHaveBeenCalled();
    expect(screen.getByLabelText('编码')).toHaveValue('pending-skill');
    fireEvent.click(screen.getByRole('button', { name: '取消' }));
    fireEvent.click(await screen.findByRole('button', { name: '放弃修改' }));
    await waitFor(() => expect(onClose).toHaveBeenCalledWith({ refresh: false }));
    expect(agentApiMock.createAgentSkillDefinition).not.toHaveBeenCalled();
  });

  it('submits the definition once, explains the saved state and focuses a blank body', async () => {
    const onClose = vi.fn();
    renderDrawer({ onClose });
    fireEvent.change(screen.getByLabelText('编码'), { target: { value: 'workflow-basics' } });
    fireEvent.change(screen.getByLabelText('名称'), { target: { value: 'Workflow Basics' } });
    const next = screen.getByRole('button', { name: '下一步' });
    fireEvent.click(next);
    fireEvent.click(next);
    const finish = await screen.findByRole('button', { name: '完成' });
    expect(agentApiMock.createAgentSkillDefinition).toHaveBeenCalledOnce();
    expect(screen.getByText(/基本信息已保存/)).toBeVisible();
    const body = screen.getByLabelText('Skill Body');
    fireEvent.change(body, { target: { value: '   ' } });
    fireEvent.click(finish);
    await waitFor(() => expect(body).toHaveFocus());
    expect(await screen.findByText('请填写 Skill Body')).toBeVisible();
    expect(agentApiMock.createAgentSkillRelease).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '取消' }));
    fireEvent.click(await screen.findByRole('button', { name: '放弃修改' }));
    await waitFor(() => expect(onClose).toHaveBeenCalledWith({ refresh: true }));
  });

  it('creates a skill definition then a release with empty resource refs', async () => {
    const { onCreated } = renderDrawer();
    fireEvent.change(screen.getByLabelText('编码'), { target: { value: 'workflow-basics' } });
    fireEvent.change(screen.getByLabelText('名称'), { target: { value: 'Workflow Basics' } });
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    expect(await screen.findByRole('button', { name: '上一步' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await waitFor(() => expect(agentApiMock.createAgentSkillRelease).toHaveBeenCalledWith('1101', expect.objectContaining({
      resourceRefs: [],
      applicability: {},
      skillRefs: [],
      capabilityRefs: [],
      idempotencyKey: expect.stringMatching(/^agent-skill-release-/)
    })));
    expect(screen.queryByLabelText('Resource Refs JSON')).not.toBeInTheDocument();
    expect(screen.queryByText('幂等键')).not.toBeInTheDocument();
    await waitFor(() => expect(onCreated).toHaveBeenCalledTimes(1));
  });

  it('starts from the body step for an existing skill', () => {
    renderDrawer({ mode: 'release', skill });
    expect(screen.queryByLabelText('编码')).not.toBeInTheDocument();
    expect(agentApiMock.createAgentSkillDefinition).not.toHaveBeenCalled();
    expect(screen.getByLabelText('Skill Body')).toBeInTheDocument();
  });
  it('submits MCP resources and retains the same body and key on unknown retries', async () => {
    agentApiMock.createAgentSkillRelease.mockRejectedValueOnce(new Error('response lost'));
    renderDrawer({ mode: 'release', skill });
    fireEvent.click(screen.getByRole('button', { name: '添加 MCP 资源' }));
    fireEvent.change(screen.getByLabelText('资源连接 1'), { target: { value: 'registry' } });
    fireEvent.change(screen.getByLabelText('资源 URI 1'), { target: { value: 'mcp://registry/rules' } });
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await screen.findByText('response lost');
    expect(screen.getByLabelText('Skill Body')).toBeDisabled();
    expect(screen.getByLabelText('资源 URI 1')).toBeDisabled();
    const first = agentApiMock.createAgentSkillRelease.mock.calls[0][1];
    expect(first.resourceRefs).toEqual([{ type: 'MCP_RESOURCE', connectionCode: 'registry', uri: 'mcp://registry/rules', required: true }]);
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await waitFor(() => expect(agentApiMock.createAgentSkillRelease).toHaveBeenCalledTimes(2));
    expect(agentApiMock.createAgentSkillRelease.mock.calls[1][1]).toEqual(first);
  });

  it('keeps edits available after the server definitively rejects a release', async () => {
    agentApiMock.createAgentSkillRelease.mockRejectedValueOnce(new ApiError('validation', 'resource is unavailable', 400));
    renderDrawer({ mode: 'release', skill });
    fireEvent.change(screen.getByLabelText('Skill Body'), { target: { value: 'My drafted instructions' } });
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await screen.findByText('resource is unavailable');
    expect(screen.getByLabelText('Skill Body')).toBeEnabled();
    expect(screen.getByLabelText('Skill Body')).toHaveValue('My drafted instructions');
  });

  it('submits optional MCP prompts with edited string arguments alongside resources', async () => {
    renderDrawer({ mode: 'release', skill });
    fireEvent.click(screen.getByRole('button', { name: '添加 MCP 资源' }));
    fireEvent.change(screen.getByLabelText('资源连接 1'), { target: { value: 'registry' } });
    fireEvent.change(screen.getByLabelText('资源 URI 1'), { target: { value: 'resource://rules' } });
    fireEvent.click(screen.getByRole('button', { name: '添加 MCP Prompt' }));
    const prompt = screen.getByRole('group', { name: 'MCP Prompt 2' });
    fireEvent.change(within(prompt).getByLabelText('Prompt 连接 2'), { target: { value: 'registry' } });
    fireEvent.change(within(prompt).getByLabelText('Prompt 名称 2'), { target: { value: 'review-guide' } });
    fireEvent.click(within(prompt).getByLabelText('必需'));
    fireEvent.click(within(prompt).getByRole('button', { name: '添加字符串参数' }));
    fireEvent.change(within(prompt).getByLabelText('参数名 1'), { target: { value: 'language' } });
    fireEvent.change(within(prompt).getByLabelText('参数值 1'), { target: { value: 'zh-HK' } });
    fireEvent.click(within(prompt).getByRole('button', { name: '添加字符串参数' }));
    fireEvent.change(within(prompt).getByLabelText('参数名 2'), { target: { value: 'limit' } });
    fireEvent.change(within(prompt).getByLabelText('参数值 2'), { target: { value: '0010' } });
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await waitFor(() => expect(agentApiMock.createAgentSkillRelease).toHaveBeenCalledWith('1101', expect.objectContaining({
      resourceRefs: [
        { type: 'MCP_RESOURCE', connectionCode: 'registry', uri: 'resource://rules', required: true },
        { type: 'MCP_PROMPT', connectionCode: 'registry', name: 'review-guide', arguments: { language: 'zh-HK', limit: '0010' }, required: false }
      ]
    })));
  });

  it('submits only supported applicability keys with string arrays', async () => {
    renderDrawer({ mode: 'release', skill });
    for (const [label, option] of [['主体类型', 'SYS_USER'], ['认证方式', 'BEARER'], ['租户类型', 'PLATFORM']]) {
      fireEvent.mouseDown(screen.getByRole('combobox', { name: label }));
      fireEvent.click(await screen.findByText(option, { selector: '.ant-select-item-option-content' }));
      fireEvent.keyDown(screen.getByRole('combobox', { name: label }), { key: 'Escape', keyCode: 27 });
    }
    const permissions = screen.getByRole('combobox', { name: '必需权限' });
    for (const value of ['document:read', 'agent:skill:use']) {
      fireEvent.change(permissions, { target: { value } });
      fireEvent.keyDown(permissions, { key: 'Enter', keyCode: 13 });
      fireEvent.keyUp(permissions, { key: 'Enter', keyCode: 13 });
    }
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await waitFor(() => expect(agentApiMock.createAgentSkillRelease).toHaveBeenCalledWith('1101', expect.objectContaining({
      applicability: { principalTypes: ['SYS_USER'], authenticationMethods: ['BEARER'], tenantTypes: ['PLATFORM'], requiredPermissions: ['document:read', 'agent:skill:use'] }
    })));
  });

  it('submits resource templates with exact string parameters and keeps unknown retries frozen', async () => {
    agentApiMock.createAgentSkillRelease.mockRejectedValueOnce(new Error('response lost'));
    const { setOpen } = renderDrawer({ mode: 'release', skill });
    fireEvent.click(screen.getByRole('button', { name: '添加 MCP 资源模板' }));
    fireEvent.change(screen.getByLabelText('模板连接 1'), { target: { value: 'registry' } });
    fireEvent.change(screen.getByLabelText('资源 URI 模板 1'), { target: { value: 'context://guide/{topic}{?limit}' } });
    for (const [index, name, value] of [[1, 'topic', '  中文 / guide  '], [2, 'limit', '0010']]) {
      fireEvent.click(screen.getByRole('button', { name: '添加字符串参数' }));
      fireEvent.change(screen.getByLabelText(`参数名 ${index}`), { target: { value: name } });
      fireEvent.change(screen.getByLabelText(`参数值 ${index}`), { target: { value } });
    }
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await screen.findByText('response lost');
    const first = agentApiMock.createAgentSkillRelease.mock.calls[0][1];
    expect(first.resourceRefs).toEqual([{ type: 'MCP_RESOURCE_TEMPLATE', connectionCode: 'registry',
      uriTemplate: 'context://guide/{topic}{?limit}', arguments: { topic: '  中文 / guide  ', limit: '0010' }, required: true }]);
    expect(screen.getByLabelText('资源 URI 模板 1')).toBeDisabled();
    expect(screen.getByLabelText('参数值 1')).toBeDisabled();
    expect(screen.getByRole('button', { name: '添加 MCP 资源模板' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await waitFor(() => expect(agentApiMock.createAgentSkillRelease).toHaveBeenCalledTimes(2));
    expect(agentApiMock.createAgentSkillRelease.mock.calls[1][1]).toEqual(first);
    setOpen(false); setOpen(true);
    expect(screen.queryByLabelText('资源 URI 模板 1')).not.toBeInTheDocument();
  });

  it('rejects empty templates and duplicate template parameter names before submission', async () => {
    renderDrawer({ mode: 'release', skill });
    fireEvent.click(screen.getByRole('button', { name: '添加 MCP 资源模板' }));
    fireEvent.change(screen.getByLabelText('模板连接 1'), { target: { value: 'registry' } });
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    expect(await screen.findByText('请填写资源 URI 模板')).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText('资源 URI 模板 1'), { target: { value: 'context://guide/{topic}' } });
    for (const index of [1, 2]) {
      fireEvent.click(screen.getByRole('button', { name: '添加字符串参数' }));
      fireEvent.change(screen.getByLabelText(`参数名 ${index}`), { target: { value: 'topic' } });
    }
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    expect(await screen.findByText('模板参数名不能重复')).toBeInTheDocument();
    expect(agentApiMock.createAgentSkillRelease).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '移除资源模板' }));
    expect(screen.queryByLabelText('资源 URI 模板 1')).not.toBeInTheDocument();
  });

  it('rejects missing prompt names and duplicate argument names without freezing edits', async () => {
    renderDrawer({ mode: 'release', skill });
    fireEvent.click(screen.getByRole('button', { name: '添加 MCP Prompt' }));
    fireEvent.change(screen.getByLabelText('Prompt 连接 1'), { target: { value: 'registry' } });
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    expect(await screen.findByText('请填写 Prompt 名称')).toBeInTheDocument();
    expect(agentApiMock.createAgentSkillRelease).not.toHaveBeenCalled();
    fireEvent.change(screen.getByLabelText('Prompt 名称 1'), { target: { value: 'guide' } });
    for (const index of [1, 2]) {
      fireEvent.click(screen.getByRole('button', { name: '添加字符串参数' }));
      fireEvent.change(screen.getByLabelText(`参数名 ${index}`), { target: { value: 'language' } });
    }
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    expect(await screen.findByText('Prompt 参数名不能重复')).toBeInTheDocument();
    expect(agentApiMock.createAgentSkillRelease).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '移除参数 2' }));
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await waitFor(() => expect(agentApiMock.createAgentSkillRelease).toHaveBeenCalledWith('1101', expect.objectContaining({
      resourceRefs: [{ type: 'MCP_PROMPT', connectionCode: 'registry', name: 'guide', arguments: { language: '' }, required: true }]
    })));
  });

  it('keeps prompt arguments and applicability locked during an unknown retry', async () => {
    agentApiMock.createAgentSkillRelease.mockRejectedValueOnce(new Error('response lost'));
    renderDrawer({ mode: 'release', skill });
    fireEvent.click(screen.getByRole('button', { name: '添加 MCP Prompt' }));
    fireEvent.change(screen.getByLabelText('Prompt 连接 1'), { target: { value: 'registry' } });
    fireEvent.change(screen.getByLabelText('Prompt 名称 1'), { target: { value: 'guide' } });
    fireEvent.click(screen.getByRole('button', { name: '添加字符串参数' }));
    fireEvent.change(screen.getByLabelText('参数名 1'), { target: { value: 'context' } });
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await screen.findByText('response lost');
    expect(screen.getByLabelText('参数值 1')).toBeDisabled();
    expect(screen.getByRole('combobox', { name: '主体类型' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '添加 MCP Prompt' })).toBeDisabled();
    const first = agentApiMock.createAgentSkillRelease.mock.calls[0][1];
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await waitFor(() => expect(agentApiMock.createAgentSkillRelease).toHaveBeenCalledTimes(2));
    expect(agentApiMock.createAgentSkillRelease.mock.calls[1][1]).toEqual(first);
  });

  it('omits a cleared applicability condition instead of submitting an empty array', async () => {
    renderDrawer({ mode: 'release', skill });
    const principals = screen.getByRole('combobox', { name: '主体类型' });
    fireEvent.mouseDown(principals);
    fireEvent.click(await screen.findByText('GRANT', { selector: '.ant-select-item-option-content' }));
    const selected = principals.closest('.ant-select');
    expect(selected).not.toBeNull();
    fireEvent.click(within(selected as HTMLElement).getByLabelText('close'));
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await waitFor(() => expect(agentApiMock.createAgentSkillRelease).toHaveBeenCalledWith('1101', expect.objectContaining({ applicability: {} })));
  });

  it('resets external references, conditions and pending request when reopening', async () => {
    agentApiMock.createAgentSkillRelease.mockRejectedValueOnce(new Error('response lost'));
    const { setOpen } = renderDrawer({ mode: 'release', skill });
    fireEvent.click(screen.getByRole('button', { name: '添加 MCP Prompt' }));
    fireEvent.change(screen.getByLabelText('Prompt 连接 1'), { target: { value: 'registry' } });
    fireEvent.change(screen.getByLabelText('Prompt 名称 1'), { target: { value: 'guide' } });
    fireEvent.mouseDown(screen.getByRole('combobox', { name: '认证方式' }));
    fireEvent.click(await screen.findByText('API_KEY', { selector: '.ant-select-item-option-content' }));
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await screen.findByText('response lost');
    const first = agentApiMock.createAgentSkillRelease.mock.calls[0][1];
    setOpen(false);
    setOpen(true);
    expect(screen.queryByLabelText('Prompt 名称 1')).not.toBeInTheDocument();
    expect(screen.getByRole('combobox', { name: '认证方式' })).toBeEnabled();
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await waitFor(() => expect(agentApiMock.createAgentSkillRelease).toHaveBeenCalledTimes(2));
    expect(agentApiMock.createAgentSkillRelease.mock.calls[1][1]).toEqual(expect.objectContaining({ resourceRefs: [], applicability: {} }));
    expect(agentApiMock.createAgentSkillRelease.mock.calls[1][1].idempotencyKey).not.toBe(first.idempotencyKey);
  });

  it('limits combined resources and prompts to sixteen references and allows removing them', () => {
    renderDrawer({ mode: 'release', skill });
    for (let index = 0; index < 16; index += 1) {
      fireEvent.click(screen.getByRole('button', { name: index === 0 ? '添加 MCP 资源模板' : index % 2 ? '添加 MCP Prompt' : '添加 MCP 资源' }));
    }
    expect(screen.getByRole('button', { name: '添加 MCP 资源' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '添加 MCP Prompt' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '添加 MCP 资源模板' })).toBeDisabled();
    const prompt = screen.getByRole('group', { name: 'MCP Prompt 16' });
    fireEvent.click(within(prompt).getByRole('button', { name: '移除 Prompt' }));
    expect(screen.queryByRole('group', { name: 'MCP Prompt 16' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '添加 MCP 资源' })).toBeEnabled();
    expect(screen.getByRole('button', { name: '添加 MCP Prompt' })).toBeEnabled();
  });

});
