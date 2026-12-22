import { App as AntdApp } from 'antd';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { McpConnectionDrawer } from './McpConnectionDrawer';

const agentApiMock = vi.hoisted(() => ({
  createAgentMcpConnection: vi.fn(),
  updateAgentMcpConnection: vi.fn()
}));

vi.mock('../../shared/api/agentApi', () => agentApiMock);
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => ({ sessionVersion: 1 }) }));
const access = vi.hoisted(() => ({ canBind: true }));
vi.mock('../permissions/usePermission', () => ({ usePermission: () => access.canBind }));
vi.mock('../credentials/CredentialSelect', () => ({
  CredentialSelect: ({ label, onChange }: { label: string; onChange: (value: string) => void }) =>
    <button type="button" aria-label={label} onClick={() => onChange('8701')}>选择测试凭据</button>
}));

describe('McpConnectionDrawer', () => {
  beforeEach(() => {
    access.canBind = true;
    agentApiMock.createAgentMcpConnection.mockResolvedValue({
      connectionId: '1201',
      connectionCode: 'hk-registry',
      connectionName: 'HK Registry',
      transport: 'STREAMABLE_HTTP',
      endpointUri: 'https://mcp.example.com/mcp',
      credentialBindings: [],
      status: 'ACTIVE',
      createdAt: '2026-08-29T08:00:00Z',
      versionNo: '1'
    });
  });

  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
  });

  it('protects an unfinished credential selection when closing the connection wizard', async () => {
    const onClose = vi.fn();
    render(<AntdApp><McpConnectionDrawer open onClose={onClose} onSaved={vi.fn()} /></AntdApp>);
    fireEvent.change(screen.getByLabelText('编码'), { target: { value: 'registry' } });
    fireEvent.change(screen.getByLabelText('名称'), { target: { value: 'Registry' } });
    fireEvent.change(screen.getByLabelText('Endpoint URI'), { target: { value: 'https://mcp.example.com/mcp' } });
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    fireEvent.click(await screen.findByRole('button', { name: /新增认证 Header/ }));
    fireEvent.click(screen.getByRole('button', { name: '取消' }));
    expect(onClose).not.toHaveBeenCalled();
    fireEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
    expect(screen.getByLabelText('认证 Header 1')).toHaveValue('');
    expect(agentApiMock.createAgentMcpConnection).not.toHaveBeenCalled();
  });
  it('creates an MCP connection with a selected tenant credential', async () => {
    render(<AntdApp><McpConnectionDrawer open onClose={vi.fn()} onSaved={vi.fn().mockResolvedValue(undefined)} /></AntdApp>);
    fireEvent.change(screen.getByLabelText('编码'), { target: { value: 'hk-registry' } });
    fireEvent.change(screen.getByLabelText('名称'), { target: { value: 'HK Registry' } });
    fireEvent.change(screen.getByLabelText('Endpoint URI'), { target: { value: 'https://mcp.example.com/mcp' } });
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    fireEvent.click(await screen.findByRole('button', { name: '新增认证 Header' }));
    fireEvent.change(screen.getByLabelText('认证 Header 1'), { target: { value: 'X-Registry-Key' } });
    fireEvent.click(screen.getByLabelText('通用凭据 1'));
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await waitFor(() => expect(agentApiMock.createAgentMcpConnection).toHaveBeenCalledWith(expect.objectContaining({
      code: 'hk-registry',
      credentialBindings: [{ header: 'x-registry-key', scheme: 'API_KEY', credentialId: '8701' }],
      egressPolicy: {}
    })));
    expect(agentApiMock.createAgentMcpConnection.mock.calls[0][0]).not.toHaveProperty('secretRefs');
  });

  it('preserves omitted current configuration when editing a disabled connection', async () => {
    agentApiMock.updateAgentMcpConnection.mockResolvedValue({});
    render(<AntdApp><McpConnectionDrawer open connection={{
      discoveryCurrent: false,
      connectionId: '1201', connectionCode: 'registry', connectionName: 'Registry', transport: 'STREAMABLE_HTTP',
      endpointUri: 'https://mcp.example.com/mcp', credentialBindings: [{ header: 'authorization', scheme: 'BEARER' }], egressPolicy: { allowedHosts: ['mcp.example.com'] },
      status: 'DISABLED', createdAt: '2026-08-29T08:00:00Z', versionNo: '8'
    }} onClose={vi.fn()} onSaved={vi.fn().mockResolvedValue(undefined)} /></AntdApp>);
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    await screen.findByRole('button', { name: '完成' });
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await waitFor(() => expect(agentApiMock.updateAgentMcpConnection).toHaveBeenCalledWith('1201', expect.objectContaining({ transport: 'STREAMABLE_HTTP', expectedVersionNo: '8' })));
    expect(agentApiMock.updateAgentMcpConnection.mock.calls[0][1]).not.toHaveProperty('secretRefs');
    expect(screen.queryByRole('combobox', { name: '状态' })).not.toBeInTheDocument();
    expect(agentApiMock.updateAgentMcpConnection.mock.calls[0][1]).not.toHaveProperty('status');
    expect(agentApiMock.updateAgentMcpConnection.mock.calls[0][1]).not.toHaveProperty('egressPolicy');
  });

  it('keeps connection editing available when credential controls are unauthorized', async () => {
    access.canBind = false;
    agentApiMock.updateAgentMcpConnection.mockResolvedValue({});
    render(<AntdApp><McpConnectionDrawer open connection={{
      discoveryCurrent: false, connectionId: '1201', connectionCode: 'registry', connectionName: 'Registry',
      transport: 'STREAMABLE_HTTP', endpointUri: 'https://mcp.example.com/mcp',
      credentialBindings: [{ header: 'authorization', scheme: 'BEARER' }],
      status: 'ACTIVE', createdAt: '2026-09-08T00:00:00Z', versionNo: '8'
    }} onClose={vi.fn()} onSaved={vi.fn().mockResolvedValue(undefined)} /></AntdApp>);
    expect(screen.getByText('当前认证：authorization · BEARER')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    await screen.findByText('选择认证凭据需要凭据读取、绑定和使用权限。');
    expect(screen.queryByRole('button', { name: '新增认证 Header' })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await waitFor(() => expect(agentApiMock.updateAgentMcpConnection).toHaveBeenCalled());
    expect(agentApiMock.updateAgentMcpConnection.mock.calls[0][1]).not.toHaveProperty('credentialBindings');
  });

  it('freezes an unknown update and retries exactly the submitted configuration', async () => {
    agentApiMock.updateAgentMcpConnection.mockRejectedValueOnce(new Error('response lost')).mockResolvedValue({});
    render(<AntdApp><McpConnectionDrawer open connection={{ discoveryCurrent: false, connectionId: '1201', connectionCode: 'registry', connectionName: 'Registry', transport: 'STREAMABLE_HTTP', endpointUri: 'https://mcp.example.com/mcp', credentialBindings: [], status: 'ACTIVE', createdAt: '2026-09-08T00:00:00Z', versionNo: '8' }} onClose={vi.fn()} onSaved={vi.fn().mockResolvedValue(undefined)} /></AntdApp>);
    fireEvent.click(screen.getByRole('button', { name: '下一步' }));
    await screen.findByRole('button', { name: '完成' });
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await screen.findByText('response lost');
    expect(screen.getByLabelText('替换认证凭据（留空表示无认证）')).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: '完成' }));
    await waitFor(() => expect(agentApiMock.updateAgentMcpConnection).toHaveBeenCalledTimes(2));
    expect(agentApiMock.updateAgentMcpConnection.mock.calls[1]).toEqual(agentApiMock.updateAgentMcpConnection.mock.calls[0]);
  });

});
