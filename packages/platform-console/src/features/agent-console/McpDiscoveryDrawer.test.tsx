import { App as AntdApp } from 'antd';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { McpDiscoveryDrawer } from './McpDiscoveryDrawer';
const api = vi.hoisted(() => ({
  getAgentMcpConnection: vi.fn(),
  discoverAgentMcpConnection: vi.fn(),
  stageAgentMcpTool: vi.fn()
}));
vi.mock('../../shared/api/agentApi', () => api);
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => ({
  isAuthenticated: true, rolesSet: new Set(), permissionsSet: new Set(['agent:capability:read', 'agent:capability:publish']),
  me: { app: { appId: '1' }, tenant: { tenantId: '2' } }
}) }));
afterEach(() => {
  cleanup();
  vi.resetAllMocks();
});
function setup() {
  api.getAgentMcpConnection.mockResolvedValue({
    connectionId: '10',
    connectionName: 'Registry',
    status: 'ACTIVE',
    transport: 'STREAMABLE_HTTP',
    discoveryCurrent: true,
    recentDiscovery: {
      snapshotId: '9007199254740993',
      connectionVersionNo: '7',
      discoveryStatus: 'SUCCEEDED',
      discoveredAt: '2026-09-08T00:00:00Z',
      toolsPayload: [{ name: 'search', inputSchema: { type: 'object' } }],
      resourcesPayload: [],
      promptsPayload: []
    }
  });
}
async function choose(label: string, text: string) {
  fireEvent.mouseDown(screen.getByLabelText(label));
  fireEvent.click(await screen.findByText(text, { selector: '.ant-select-item-option-content' }));
}
async function fill() {
  await screen.findByText('Registry');
  await choose('发现工具', 'search');
  fireEvent.change(screen.getByLabelText('能力编码'), { target: { value: 'registry.search' } });
  fireEvent.change(screen.getByLabelText('能力名称'), { target: { value: 'Registry Search' } });
  fireEvent.change(screen.getByLabelText('能力版本'), { target: { value: '3' } });
  fireEvent.mouseDown(screen.getByLabelText('所需权限'));
  fireEvent.change(screen.getByLabelText('所需权限'), { target: { value: 'registry:read' } });
  fireEvent.keyDown(screen.getByLabelText('所需权限'), { key: 'Enter', keyCode: 13, which: 13 });
  await waitFor(() =>
    expect(screen.getByLabelText('所需权限').closest('.ant-select')).toHaveTextContent('registry:read')
  );
  await choose('工具风险', '只读');
  await choose('工具审批下限', '无需审批');
  await choose('幂等模式', 'IDEMPOTENCY_KEY_REQUIRED');
  await choose('数据分级', '内部');
  fireEvent.change(screen.getByLabelText('超时毫秒'), { target: { value: '1000' } });
  fireEvent.change(screen.getByLabelText('输入字节上限'), { target: { value: '4096' } });
  fireEvent.change(screen.getByLabelText('输出字节上限'), { target: { value: '8192' } });
}
describe('McpDiscoveryDrawer', () => {
  it('requires explicit governance and retains the exact stage request after an unknown response', async () => {
    setup();
    api.stageAgentMcpTool
      .mockRejectedValueOnce(new Error('response lost'))
      .mockResolvedValue({ capabilityCode: 'registry.search', capabilityVersion: 3, status: 'STAGED', capabilityVersionId: '9007199254740999' });
    render(
      <AntdApp>
        <McpDiscoveryDrawer
          open
          connectionId="10"
          canDiscover={false}
          canStage
          onClose={vi.fn()}
          onUpdated={vi.fn()}
        />
      </AntdApp>
    );
    await screen.findByText('Registry');
    expect(screen.getByRole('button', { name: '执行发现' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: '暂存所选工具' }));
    await waitFor(() => expect(screen.getByLabelText('发现工具')).toHaveAttribute('aria-invalid', 'true'));
    expect(api.stageAgentMcpTool).not.toHaveBeenCalled();
    await fill();
    const output = screen.getByLabelText('输出字节上限');
    fireEvent.change(output, { target: { value: '524289' } });
    fireEvent.click(screen.getByRole('button', { name: '暂存所选工具' }));
    await waitFor(() => expect(output).toHaveFocus());
    expect(output).toHaveValue('524289');
    expect(api.stageAgentMcpTool).not.toHaveBeenCalled();
    fireEvent.change(output, { target: { value: '0008192' } });
    fireEvent.click(screen.getByRole('button', { name: '暂存所选工具' }));
    await screen.findByText('response lost');
    expect(screen.getByLabelText('能力编码')).toBeDisabled();
    const request = api.stageAgentMcpTool.mock.calls[0][1];
    expect(request).toEqual({
      snapshotId: '9007199254740993',
      toolName: 'search',
      capabilityCode: 'registry.search',
      capabilityName: 'Registry Search',
      capabilityVersion: 3,
      requiredPermissions: ['registry:read'],
      riskLevel: 'READ_ONLY',
      minimumApprovalMode: 'NONE',
      idempotencyMode: 'IDEMPOTENCY_KEY_REQUIRED',
      dataClassification: 'INTERNAL',
      timeoutMillis: '1000',
      maxInputBytes: '4096',
      maxOutputBytes: '8192'
    });
    fireEvent.click(screen.getByRole('button', { name: '核对暂存结果' }));
    expect(await screen.findByText('已暂存 registry.search v3，尚未发布')).toBeVisible();
    expect(within(screen.getByRole('dialog')).queryByText('已发布 registry.search v3')).not.toBeInTheDocument();
    expect(api.stageAgentMcpTool.mock.calls[1]).toEqual(api.stageAgentMcpTool.mock.calls[0]);
    expect(screen.getByRole('button', { name: '查看并发布暂存版本' })).toBeVisible();
    await waitFor(() => expect(api.stageAgentMcpTool).toHaveBeenCalledTimes(2));
  });
  it('shows discovered content but withholds staging when discovery is stale', async () => {
    setup();
    const connection = await api.getAgentMcpConnection();
    api.getAgentMcpConnection.mockResolvedValue({
      ...connection,
      discoveryCurrent: false,
      unavailableReason: 'MCP_DISCOVERY_STALE'
    });
    render(
      <AntdApp>
        <McpDiscoveryDrawer
          open
          connectionId="10"
          canDiscover
          canStage
          onClose={vi.fn()}
          onUpdated={vi.fn()}
        />
      </AntdApp>
    );
    expect(await screen.findByText(/发现结果已过期/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '暂存所选工具' })).not.toBeInTheDocument();
    expect(screen.getByText(/inputSchema/)).toBeInTheDocument();
  });
});
