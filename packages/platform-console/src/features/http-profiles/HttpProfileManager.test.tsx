import { App } from 'antd';
import { act, cleanup, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import userEvent from '@testing-library/user-event';
import { HttpProfileManager } from './HttpProfileManager';
const state = vi.hoisted(() => ({ read: true, write: true, all: true, list: vi.fn(), session: 'a', update: vi.fn() }));
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => ({
  sessionVersion: state.session, rolesSet: new Set(),
  me: { app: { appId: '1' }, tenant: { tenantId: '2' }, principal: { principalId: '3' },
    dataScopes: [{ resourceCode: 'http-client:profile', scopeType: state.all ? 'ALL' : 'SELF' }] }
}) }));
vi.mock('../permissions/usePermission', () => ({
  usePermission: (codes: string[]) => state.read && (state.write || !codes.includes('http-client:profile:write')),
  usePermissionRequirement: () => state.read
}));
vi.mock('../../shared/api/httpProfileApi', () => ({ listHttpEndpointProfiles: state.list, getHttpEndpointProfile: vi.fn(), createHttpEndpointProfile: vi.fn(), updateHttpEndpointProfile: state.update, enableHttpEndpointProfile: vi.fn(), disableHttpEndpointProfile: vi.fn() }));
afterEach(() => { cleanup(); vi.resetAllMocks(); Object.assign(state, { read: true, write: true, all: true, session: 'a' }); });
it('shows a persistent list error with retry', async () => {
  state.list.mockRejectedValue(new Error('failed'));
  render(<App><HttpProfileManager /></App>);
  expect(await screen.findByText('HTTP 端点加载失败，请重试。')).toBeInTheDocument();
});
it('does not read profiles without permission', async () => {
  state.read = false;
  render(<App><HttpProfileManager /></App>);
  expect(screen.getByText('无权限查看 HTTP 端点')).toBeInTheDocument();
  expect(screen.getByRole('heading', { level: 1, name: 'HTTP 端点' })).toBeVisible();
  expect(screen.queryByRole('button', { name: '新增端点' })).not.toBeInTheDocument();
  expect(state.list).not.toHaveBeenCalled();
});

const item = (name: string) => ({ id: '301', profileCode: 'test', profileName: name, baseUrl: 'https://example.com', allowedMethods: ['POST'], allowedPathPatterns: ['/*'], allowedHeaderNames: [], allowPrivateNetwork: false, authType: 'NONE', enabled: true, timeoutSeconds: 20, versionNo: '3' });
const page = (name: string) => ({ items: [item(name)], total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
it('drops an open editor after write revocation and makes no reads without the required data scope', async () => {
  const user = userEvent.setup();
  state.all = false;
  state.list.mockResolvedValue(page('Endpoint A'));
  const view = render(<App><HttpProfileManager /></App>);
  expect(state.list).not.toHaveBeenCalled();
  state.all = true;
  view.rerender(<App><HttpProfileManager /></App>);
  await user.click(await screen.findByRole('button', { name: /编.*辑/ }));
  await waitFor(() => expect(screen.getByRole('dialog', { name: '编辑 HTTP 端点' })).toBeVisible());
  state.write = false;
  view.rerender(<App><HttpProfileManager /></App>);
  expect(screen.queryByRole('dialog', { name: '编辑 HTTP 端点' })).not.toBeInTheDocument();
  expect(await screen.findByText('Endpoint A')).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: /编.*辑/ })).not.toBeInTheDocument();
  state.all = false;
  view.rerender(<App><HttpProfileManager /></App>);
  expect(screen.queryByText('Endpoint A')).not.toBeInTheDocument();
  expect(state.update).not.toHaveBeenCalled();
});
it('preserves failed edits and submits the actual CAS version', async () => {
  const user = userEvent.setup(); state.list.mockResolvedValue(page('Endpoint A')); state.update.mockRejectedValue(new Error('failed'));
  render(<App><HttpProfileManager /></App>);
  await user.click(await screen.findByRole('button', { name: /编.*辑/ }));
  const dialog = await screen.findByRole('dialog', { name: '编辑 HTTP 端点' });
  expect(within(within(dialog).getByRole('group', { name: '请求约束' })).getByRole('textbox', { name: '允许路径' })).toHaveValue('/*');
  expect(within(within(dialog).getByRole('group', { name: '认证与传输' })).getByRole('combobox', { name: '认证方式' })).toBeInTheDocument();
  const input = within(dialog).getByRole('textbox', { name: 'Profile 名称' });
  await user.clear(input); await user.type(input, 'Changed');
  await user.click(within(dialog).getByRole('button', { name: /保.*存/ }));
  await waitFor(() => expect(state.update).toHaveBeenCalledWith('301', expect.objectContaining({ versionNo: '3', profileName: 'Changed' })));
  expect(await screen.findByText('保存失败，输入已保留，请检查后重试。')).toBeInTheDocument();
  expect(input).toHaveValue('Changed');
});
it('drops late results from the previous session', async () => {
  let finish!: (value: ReturnType<typeof page>) => void;
  state.list.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
  const view = render(<App><HttpProfileManager /></App>);
  await waitFor(() => expect(state.list).toHaveBeenCalledOnce());
  state.session = 'b'; state.list.mockResolvedValue(page('Endpoint B'));
  view.rerender(<App><HttpProfileManager /></App>);
  expect(await screen.findByText('Endpoint B')).toBeInTheDocument();
  await act(async () => finish(page('Endpoint A')));
  expect(screen.queryByText('Endpoint A')).not.toBeInTheDocument();
});
