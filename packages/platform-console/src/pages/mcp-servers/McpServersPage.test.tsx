import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { McpServersPage } from './McpServersPage';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { ApiError } from '../../shared/api/httpClient';

const api = vi.hoisted(() => ({ listMcpServers: vi.fn(), listMcpTools: vi.fn(), createMcpServer: vi.fn(), updateMcpServer: vi.fn(), deleteMcpServer: vi.fn() }));
const session = vi.hoisted(() => ({ canManage: true }));
vi.mock('../../shared/api/mcpServerApi', async (importOriginal) => ({ ...(await importOriginal<object>()), ...api }));
vi.mock('../../features/auth/AuthProvider', () => ({ useAuth: () => ({ sessionVersion: 'mcp-test', me: { dataScopes: [{ resourceCode: 'mcp:server', scopeType: 'ALL' }] }, rolesSet: new Set() }) }));
vi.mock('../../features/permissions/usePermission', () => ({ usePermission: () => session.canManage }));

const tool = { name: 'saasforge_add', title: null, description: 'Add two integers', inputSchema: { type: 'object' },
  outputSchema: { type: 'object' }, permissionCode: 'mcp:tool:add', authenticationMethods: ['BEARER', 'API_KEY'] };
const sandbox = { id: '9007199254740993', code: 'sandbox', name: '联调工具', description: '', enabled: false, toolNames: ['saasforge_add'],
  endpointPath: '/api/v1/mcp/sandbox', version: '0', updatedAt: '2026-11-14T02:00:00Z' };
const page = (items: typeof sandbox[]) => ({ items, total: items.length, pageNo: 1, pageSize: 20, totalPages: items.length ? 1 : 0, hasNext: false });

describe('MCP Server workspace', () => {
  beforeEach(() => {
    vi.resetAllMocks();
    session.canManage = true;
    api.listMcpTools.mockResolvedValue([tool]);
    api.listMcpServers.mockResolvedValue(page([]));
  });
  afterEach(cleanup);

  it('creates a named server from the registered tools and shows its connection address', async () => {
    api.createMcpServer.mockImplementation(async () => {
      api.listMcpServers.mockResolvedValue(page([sandbox]));
      return sandbox;
    });
    renderWithDesign(<McpServersPage />);
    const create = await screen.findByRole('button', { name: '新建 Server' });
    await waitFor(() => expect(create).toBeEnabled());
    fireEvent.click(create);
    const editor = within(await screen.findByRole('dialog'));
    expect(editor.queryByRole('checkbox', { name: '启用 Server' })).toBeNull();
    fireEvent.change(editor.getByLabelText('名称'), { target: { value: '联调工具' } });
    fireEvent.change(editor.getByLabelText('标识'), { target: { value: 'sandbox' } });
    fireEvent.click(editor.getByRole('checkbox', { name: /saasforge_add/ }));
    fireEvent.click(editor.getByRole('button', { name: '保存' }));
    await waitFor(() => expect(api.createMcpServer).toHaveBeenCalledWith({ code: 'sandbox', name: '联调工具',
      description: '', enabled: false, toolNames: ['saasforge_add'] }));
    expect(await screen.findByText(`${window.location.origin}/api/v1/mcp/sandbox`)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '启用 Server 联调工具' })).toBeInTheDocument();
  });

  it('preserves the form and focuses the conflicting code once editing is enabled again', async () => {
    api.createMcpServer.mockRejectedValue(new ApiError('validation', 'Duplicate', 409, 'MCP_SERVER_CODE_IN_USE'));
    renderWithDesign(<McpServersPage />);
    const create = await screen.findByRole('button', { name: '新建 Server' });
    await waitFor(() => expect(create).toBeEnabled());
    fireEvent.click(create);
    const editor = within(await screen.findByRole('dialog'));
    fireEvent.change(editor.getByLabelText('名称'), { target: { value: '另一台服务器' } });
    fireEvent.change(editor.getByLabelText('标识'), { target: { value: 'sandbox' } });
    fireEvent.click(editor.getByRole('checkbox', { name: /saasforge_add/ }));
    fireEvent.click(editor.getByRole('button', { name: '保存' }));
    expect(await editor.findByText('此 Server 标识已存在。')).toBeInTheDocument();
    await waitFor(() => expect(editor.getByLabelText('标识')).toHaveFocus());
    expect(editor.getByLabelText('名称')).toHaveValue('另一台服务器');
    expect(editor.getByRole('checkbox', { name: /saasforge_add/ })).toBeChecked();
  });

  it.each([
    { version: '9007199254740993', description: '', matches: true },
    { version: '9007199254740993', description: '并发修改', matches: false },
    { version: '9007199254740994', description: '', matches: false }
  ])('compares the exact next version and settings on a lost update ($version / $description)', async ({ version, description, matches }) => {
    const base = { ...sandbox, version: '9007199254740992' };
    api.listMcpServers.mockResolvedValue(page([base]));
    api.updateMcpServer.mockImplementation(async () => {
      api.listMcpServers.mockResolvedValue(page([{ ...base, name: '核对修改', version, description }]));
      throw new TypeError('Failed to fetch');
    });
    renderWithDesign(<McpServersPage />);
    fireEvent.click(await screen.findByRole('button', { name: '编辑联调工具' }));
    const editor = within(await screen.findByRole('dialog'));
    fireEvent.change(editor.getByLabelText('名称'), { target: { value: '核对修改' } });
    fireEvent.click(editor.getByRole('button', { name: '保存' }));
    if (matches) {
      expect(await screen.findByText(/已找到与输入一致的配置/)).toBeInTheDocument();
      expect(await screen.findByRole('button', { name: '编辑核对修改' })).toBeInTheDocument();
    } else {
      expect(await editor.findByText(/已被其他操作更新/)).toBeInTheDocument();
      expect(editor.getByLabelText('名称')).toHaveValue('核对修改');
      expect(editor.getByRole('button', { name: '保存' })).toBeDisabled();
      fireEvent.click(editor.getByRole('button', { name: '取消' }));
      fireEvent.click(await screen.findByRole('button', { name: '放弃修改' }));
      expect(await screen.findByRole('button', { name: '编辑核对修改' })).toBeInTheDocument();
    }
    expect(api.updateMcpServer).toHaveBeenCalledTimes(1);
  });

  it('keeps input available after a stale edit is rejected', async () => {
    api.listMcpServers.mockResolvedValue(page([sandbox]));
    api.updateMcpServer.mockRejectedValue(new ApiError('validation', 'MCP Server has changed', 409, 'MCP_SERVER_VERSION_CONFLICT'));
    renderWithDesign(<McpServersPage />);
    fireEvent.click(await screen.findByRole('button', { name: '编辑联调工具' }));
    const editor = within(await screen.findByRole('dialog'));
    fireEvent.change(editor.getByLabelText('名称'), { target: { value: '修改后的名称' } });
    fireEvent.click(editor.getByRole('button', { name: '保存' }));
    expect(await editor.findByText(/已被其他操作更新/)).toBeInTheDocument();
    expect(editor.getByLabelText('名称')).toHaveValue('修改后的名称');
    expect(editor.getByRole('button', { name: '保存' })).toBeDisabled();
    expect(api.updateMcpServer).toHaveBeenCalledWith(sandbox.id, { version: '0', name: '修改后的名称',
      description: '', enabled: false, toolNames: ['saasforge_add'] });
  });

  it('shows schema and filters server associations for read-only users', async () => {
    api.listMcpServers.mockResolvedValue(page([sandbox]));
    session.canManage = false;
    renderWithDesign(<McpServersPage />);
    expect(await screen.findByText('联调工具')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '新建 Server' })).toBeNull();
    expect(screen.queryByRole('button', { name: '启用 Server 联调工具' })).toBeNull();
    fireEvent.click(screen.getByRole('tab', { name: '工具目录' }));
    fireEvent.click(await screen.findByRole('button', { name: '查看 saasforge_add 参数结构' }));
    expect(await screen.findByText('输入 JSON Schema')).toBeInTheDocument();
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: '关闭参数结构' }));
    fireEvent.click(screen.getByRole('button', { name: '查看 saasforge_add 使用情况' }));
    await waitFor(() => expect(api.listMcpServers).toHaveBeenLastCalledWith(
      { pageNo: 1, pageSize: 20, toolName: 'saasforge_add' }, expect.any(AbortSignal)));
    expect(await screen.findByText('联调工具')).toBeInTheDocument();
  });

  it('can stop an enabled server while the tool catalog is unavailable', async () => {
    const enabled = { ...sandbox, enabled: true };
    api.listMcpTools.mockRejectedValue(new Error('catalog unavailable'));
    api.listMcpServers.mockResolvedValue(page([enabled]));
    api.updateMcpServer.mockImplementation(async () => {
      api.listMcpServers.mockResolvedValue(page([sandbox]));
      return sandbox;
    });
    renderWithDesign(<McpServersPage />);
    fireEvent.click(await screen.findByRole('button', { name: '停用 Server 联调工具' }));
    const confirmation = within(await screen.findByRole('dialog', { name: '停用 Server「联调工具」？' }));
    expect(api.updateMcpServer).not.toHaveBeenCalled();
    fireEvent.click(confirmation.getByRole('button', { name: '确认停用' }));
    await waitFor(() => expect(api.updateMcpServer).toHaveBeenCalledWith(sandbox.id, {
      version: '0', name: sandbox.name, description: '', enabled: false, toolNames: ['saasforge_add']
    }));
    expect(await screen.findByText('已停用')).toBeInTheDocument();
  });

  it('enables a saved Server from the list and preserves its selected tools', async () => {
    const enabled = { ...sandbox, enabled: true, version: '1' };
    let finishRefresh!: (value: ReturnType<typeof page>) => void;
    const refresh = new Promise<ReturnType<typeof page>>(resolve => { finishRefresh = resolve; });
    api.listMcpServers.mockResolvedValue(page([sandbox]));
    api.updateMcpServer.mockImplementation(async () => {
      api.listMcpServers.mockReturnValue(refresh);
      return enabled;
    });
    const { container } = renderWithDesign(<McpServersPage />);
    fireEvent.click(await screen.findByRole('button', { name: '启用 Server 联调工具' }));
    const confirmation = within(await screen.findByRole('dialog', { name: '启用 Server「联调工具」？' }));
    fireEvent.click(confirmation.getByRole('button', { name: '确认启用' }));
    expect(await screen.findByText('已启用 Server「联调工具」')).toBeInTheDocument();
    expect(within(container).queryByText('已启用 Server「联调工具」')).toBeNull();
    expect(within(screen.getByRole('table')).getByText('联调工具')).toBeInTheDocument();
    await act(async () => finishRefresh(page([enabled])));
    expect(await screen.findByText('已启用')).toBeInTheDocument();
    expect(api.updateMcpServer).toHaveBeenCalledWith(sandbox.id, {
      version: '0', name: sandbox.name, description: '', enabled: true, toolNames: ['saasforge_add']
    });
  });

  it('preserves the enabled state when editing a Server configuration', async () => {
    const enabled = { ...sandbox, enabled: true };
    api.listMcpServers.mockResolvedValue(page([enabled]));
    api.updateMcpServer.mockResolvedValue({ ...enabled, name: '新名称', version: '1' });
    renderWithDesign(<McpServersPage />);
    fireEvent.click(await screen.findByRole('button', { name: '编辑联调工具' }));
    const editor = within(await screen.findByRole('dialog'));
    expect(editor.queryByRole('checkbox', { name: '启用 Server' })).toBeNull();
    fireEvent.change(editor.getByLabelText('名称'), { target: { value: '新名称' } });
    fireEvent.click(editor.getByRole('button', { name: '保存' }));
    await waitFor(() => expect(api.updateMcpServer).toHaveBeenCalledWith(sandbox.id, {
      version: '0', name: '新名称', description: '', enabled: true, toolNames: ['saasforge_add']
    }));
  });

  it('removes a disabled server after confirmation', async () => {
    api.listMcpServers.mockResolvedValue(page([sandbox]));
    api.deleteMcpServer.mockImplementation(async () => { api.listMcpServers.mockResolvedValue(page([])); });
    renderWithDesign(<McpServersPage />);
    const remove = await screen.findByRole('button', { name: '移除联调工具' });
    remove.focus();
    fireEvent.click(remove);
    const dialog = within(await screen.findByRole('dialog'));
    fireEvent.click(dialog.getByRole('button', { name: /^移\s*除$/ }));
    expect(await screen.findByText('已移除 联调工具')).toBeInTheDocument();
    expect(api.deleteMcpServer).toHaveBeenCalledWith(sandbox.id, '0');
    await waitFor(() => expect(screen.getByRole('button', { name: /刷新 Server/ })).toHaveFocus());
  });

  it('closes stale removal confirmation so the refreshed version can be selected', async () => {
    api.listMcpServers.mockResolvedValue(page([sandbox]));
    api.deleteMcpServer.mockImplementation(async () => {
      api.listMcpServers.mockResolvedValue(page([{ ...sandbox, name: '最新名称', version: '1' }]));
      throw new ApiError('validation', 'MCP Server has changed', 409, 'MCP_SERVER_VERSION_CONFLICT');
    });
    renderWithDesign(<McpServersPage />);
    fireEvent.click(await screen.findByRole('button', { name: '移除联调工具' }));
    fireEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: /^移\s*除$/ }));
    expect(await screen.findByText(/请从刷新后的列表重新选择/)).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    expect(await screen.findByRole('button', { name: '移除最新名称' })).toBeInTheDocument();
  });
});
