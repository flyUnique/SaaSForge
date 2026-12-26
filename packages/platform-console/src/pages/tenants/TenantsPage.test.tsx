import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';

import { renderWithDesign } from '../../test-support/renderWithDesign';
import { TenantsPage } from './TenantsPage';

const api = vi.hoisted(() => ({
  listManagedTenants: vi.fn(), listIamApps: vi.fn(), deleteManagedTenant: vi.fn(),
  createManagedTenant: vi.fn(), updateManagedTenant: vi.fn(), searchManagedTenantUserCandidates: vi.fn(),
  bindManagedTenantUsers: vi.fn(), unbindManagedTenantUser: vi.fn()
}));
const auth = vi.hoisted(() => ({
  loadAvailableTenants: vi.fn(), isAuthenticated: true, permissionsSet: new Set<string>(), rolesSet: new Set<string>(),
  me: { tenant: { tenantId: '1' }, principal: { principalId: '9007199254740999' }, app: { appId: '11' } }
}));
vi.mock('../../features/auth/AuthProvider', () => ({ useAuth: () => auth }));
vi.mock('../../shared/api/iamApi', () => api);

const app = { appId: '11', appCode: 'console', appName: '平台控制台', status: 'ACTIVE' };
const second = { ...app, appId: '12', appCode: 'other', appName: '应用乙' };
const tenant = { tenantId: '1', tenantCode: 'admin', tenantName: '管理中心', tenantType: 'ADMIN',
  status: 'ACTIVE', apps: [app], builtin: true };
const branch = { ...tenant, tenantId: '2', tenantCode: 'branch', tenantName: '分公司',
  tenantType: 'ORGANIZATION', apps: [second], builtin: false };
const me = { userId: auth.me.principal.principalId, displayName: '当前管理员', username: 'staff', userType: 'INTERNAL', bound: true };
const candidate = { ...me, userId: '9007199254740998', displayName: '新同事', username: 'new', bound: false };
const page = { items: [me, candidate], pageNo: 1, pageSize: 20, total: 2 };
function pending<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>(done => { resolve = done; });
  return { resolve, promise };
}
beforeEach(() => {
  vi.resetAllMocks();
  auth.loadAvailableTenants.mockResolvedValue([]);
  auth.permissionsSet = new Set(['iam:tenant:*']);
  api.listManagedTenants.mockResolvedValue([tenant, branch]);
  api.listIamApps.mockResolvedValue([app, second]);
  api.searchManagedTenantUserCandidates.mockResolvedValue(page);
});
afterEach(() => { vi.restoreAllMocks(); });

async function start(name: string) {
  const user = userEvent.setup();
  renderWithDesign(<TenantsPage />);
  await user.click((await screen.findAllByRole('button', { name }))[0]);
  return user;
}

it('refreshes the switcher only after a binding change that affects the signed-in user', async () => {
  const user = userEvent.setup();
  renderWithDesign(<TenantsPage />);
  const row = (await screen.findByText('分公司')).closest('tr')!;
  await user.click(within(row).getByRole('button', { name: '成员' }));
  const drawer = within(await screen.findByRole('dialog'));
  await user.click(await drawer.findByRole('button', { name: '解绑' }));
  await user.click(await screen.findByRole('button', { name: '取消' }));
  expect(auth.loadAvailableTenants).not.toHaveBeenCalled();
  await user.click(drawer.getByRole('button', { name: '解绑' }));
  await user.click(await screen.findByRole('button', { name: '确认解绑' }));
  await waitFor(() => expect(auth.loadAvailableTenants).toHaveBeenCalledTimes(1));
  expect(api.unbindManagedTenantUser).toHaveBeenCalledWith('2', me.userId);
});

it('retries the failed list and filters only loaded tenant fields, including the app name', async () => {
  api.listManagedTenants.mockRejectedValueOnce(new Error('private'));
  const user = userEvent.setup();
  renderWithDesign(<TenantsPage />);
  await user.click(await screen.findByRole('button', { name: '重试' }));
  expect(await screen.findByText('分公司')).toBeVisible();
  expect(api.listIamApps).not.toHaveBeenCalled();
  const field = screen.getByLabelText('搜索租户');
  await user.type(field, '平台控制台 ADMIN');
  expect(screen.queryByText('分公司')).toBeNull();
  expect(screen.getByText('匹配 1 / 2 条')).toBeVisible();
  expect(screen.queryByRole('button', { name: '删除' })).toBeNull();
  await user.keyboard('{Escape}');
  expect(screen.getByRole('button', { name: '删除' })).toBeVisible();
  expect(field).toHaveFocus();
  expect(api.listManagedTenants).toHaveBeenCalledTimes(2);
});

it('discards an earlier member page and clears all selection when another query fails or retries', async () => {
  const old = pending<typeof page>();
  api.searchManagedTenantUserCandidates.mockResolvedValueOnce(page).mockReturnValueOnce(old.promise)
    .mockRejectedValueOnce(new Error('private failure')).mockResolvedValueOnce({ ...page, items: [me] });
  const user = await start('成员');
  expect(await screen.findByLabelText(/选择 当前管理员/)).toBeDisabled();
  await user.click(screen.getByLabelText(/选择 新同事/));
  expect(screen.getByRole('button', { name: /批量绑定/ })).toBeEnabled();
  const field = screen.getByLabelText('账号或姓名');
  await user.type(field, 'one{Enter}');
  expect(screen.queryByText('新同事')).toBeNull();
  await user.clear(field);
  await user.type(field, 'two{Enter}');
  expect(await screen.findByRole('alert')).toHaveTextContent('成员加载失败');
  expect(screen.queryByText('private failure')).toBeNull();
  await act(async () => old.resolve(page));
  expect(screen.queryByText('新同事')).toBeNull();
  expect(field).toHaveValue('two');
  await user.click(screen.getByRole('button', { name: '重试' }));
  expect(await screen.findByText('当前管理员')).toBeVisible();
  expect(screen.getByRole('button', { name: /批量绑定/ })).toBeDisabled();
  expect(api.searchManagedTenantUserCandidates).toHaveBeenLastCalledWith('1', { pageNo: 1, pageSize: 20, keyword: 'two' });
});

it('resets a cancelled grant, locks the write and preserves the full user ID', async () => {
  const write = pending<void>();
  api.bindManagedTenantUsers.mockReturnValueOnce(write.promise);
  const user = await start('成员');
  const button = await screen.findByRole('button', { name: '绑定' });
  await user.click(button);
  const confirmation = within(await screen.findByRole('dialog', { name: /绑定 新同事/ }));
  await waitFor(() => expect(confirmation.getByText(/目标租户为“管理中心”/)).toBeVisible());
  await user.click(confirmation.getByRole('checkbox', { name: '同时授予超级管理员' }));
  expect(confirmation.getByRole('alert')).toHaveTextContent('新同事 将获得该租户的超级管理员权限');
  expect(confirmation.getByRole('button', { name: '绑定并授权' })).toBeEnabled();
  await user.click(confirmation.getByRole('button', { name: '取消' }));
  expect(button).toHaveFocus();
  expect(api.bindManagedTenantUsers).not.toHaveBeenCalled();
  await user.click(button);
  expect(await screen.findByRole('checkbox', { name: '同时授予超级管理员' })).not.toBeChecked();
  await user.click(screen.getByRole('button', { name: '确认绑定' }));
  await waitFor(() => expect(api.bindManagedTenantUsers).toHaveBeenCalledWith('1', [candidate.userId], { grantSuperAdmin: false }));
  expect(screen.getByLabelText('账号或姓名')).toBeDisabled();
  await user.keyboard('{Escape}');
  expect(screen.getByRole('dialog', { name: '管理中心 · 成员' })).toBeVisible();
  await act(async () => write.resolve());
  expect(api.bindManagedTenantUsers).toHaveBeenCalledTimes(1);
});

it('keeps selection, current app protection and batch results across narrow layouts', async () => {
  vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockImplementation(() => ({ width: 340 } as DOMRect));
  api.listIamApps.mockRejectedValueOnce(new Error('offline'));
  api.updateManagedTenant.mockResolvedValue({ ...tenant, apps: [app, second] });
  const user = await start('应用');
  const dialog = within(await screen.findByRole('dialog'));
  await user.click(await dialog.findByRole('button', { name: '重试' }));
  expect(await dialog.findByLabelText(/选择 平台控制台/)).toBeDisabled();
  await user.click(dialog.getAllByRole('checkbox')[0]);
  await user.click(dialog.getByRole('button', { name: '切换为表格视图' }));
  expect(dialog.getByLabelText(/选择 应用乙/)).toBeChecked();
  await user.type(dialog.getByLabelText('编码或名称'), 'other');
  expect(dialog.getByLabelText(/选择 应用乙/)).not.toBeChecked();
  await user.click(dialog.getByLabelText(/选择 应用乙/));
  await user.click(dialog.getByRole('button', { name: /批量绑定/ }));
  await waitFor(() => expect(api.updateManagedTenant).toHaveBeenCalledWith('1', {
    tenantName: '管理中心', tenantType: 'ADMIN', status: 'ACTIVE', appIds: ['11', '12']
  }));
  expect(await dialog.findByText('已绑定')).toBeVisible();
  await user.click(dialog.getAllByRole('button', { name: '关闭' })[0]);
  expect(await screen.findByText(/平台控制台.*应用乙/)).toBeVisible();
});

it('keeps edits on save failure, protects the current tenant and prevents duplicate writes', async () => {
  const wait = pending<typeof tenant>();
  api.updateManagedTenant.mockRejectedValueOnce(new Error('offline')).mockReturnValueOnce(wait.promise);
  const user = await start('编辑');
  const dialog = within(screen.getByRole('dialog'));
  expect(dialog.getByLabelText('租户编码')).toBeDisabled();
  expect(dialog.getAllByRole('combobox').every(field => field.hasAttribute('disabled'))).toBe(true);
  const field = dialog.getByLabelText('租户名称');
  await user.type(field, '乙');
  const save = dialog.getByRole('button', { name: '保存' });
  await user.click(save);
  expect(await dialog.findByRole('alert')).toHaveTextContent('已保留输入');
  expect(field).toHaveValue('管理中心乙');
  fireEvent.click(save);
  fireEvent.click(save);
  await waitFor(() => expect(api.updateManagedTenant).toHaveBeenCalledTimes(2));
  expect(api.updateManagedTenant).toHaveBeenLastCalledWith('1', {
    tenantType: 'ADMIN', tenantName: '管理中心乙', status: 'ACTIVE', appIds: ['11']
  });
  await act(async () => wait.resolve({ ...tenant, tenantName: '管理中心乙' }));
  expect(await screen.findByText('管理中心乙')).toBeVisible();
  expect(screen.queryByRole('dialog')).toBeNull();
});

it('leaves a read-only catalog free of selection and mutation controls', async () => {
  auth.permissionsSet.clear();
  await start('成员');
  expect(await screen.findByText('当前管理员')).toBeVisible();
  expect(screen.queryByRole('checkbox')).toBeNull();
  expect(screen.queryByRole('button', { name: /绑定|解绑|新建租户|编辑|删除/ })).toBeNull();
});

it('reports partial unbinding, reloads the member list and never replays a completed change', async () => {
  const peers = ['甲', '乙', '丙'].map((displayName, i) => ({
    ...candidate, displayName, username: `peer-${i}`, userId: String(41 + i), bound: true
  }));
  api.searchManagedTenantUserCandidates.mockResolvedValueOnce({ ...page, items: peers, total: 3 });
  api.unbindManagedTenantUser.mockResolvedValueOnce(undefined).mockRejectedValueOnce(new Error('private'));
  const user = await start('成员');
  await user.click(await screen.findByRole('checkbox', { name: '全选本页记录' }));
  await user.click(screen.getByRole('button', { name: /批量解绑/ }));
  const modal = within(await screen.findByRole('dialog', { name: /确认解绑这 3 名用户/ }));
  await user.click(modal.getByRole('button', { name: '确认解绑' }));
  expect(await modal.findByRole('alert')).toHaveTextContent(/已确认解绑 1 人.*乙.*另有 1 人尚未执行/);
  expect(modal.getByRole('button', { name: '确认解绑' })).toBeDisabled();
  await user.click(modal.getByRole('button', { name: '取消' }));
  expect(await screen.findByText(/已确认解绑 1 人/)).toBeVisible();
  expect(screen.queryByText(/private/)).toBeNull();
  expect(api.unbindManagedTenantUser.mock.calls).toEqual([['1', '41'], ['1', '42']]);
  expect(api.searchManagedTenantUserCandidates).toHaveBeenCalledTimes(2);
});

it('keeps an uncertain grant visible for review without sending the same authorization again', async () => {
  api.bindManagedTenantUsers.mockRejectedValueOnce(new Error('private'));
  const user = await start('成员');
  await user.click(await screen.findByRole('button', { name: '绑定' }));
  const modal = within(await screen.findByRole('dialog', { name: /绑定 新同事/ }));
  await user.click(modal.getByRole('checkbox', { name: '同时授予超级管理员' }));
  await user.click(modal.getByRole('button', { name: '绑定并授权' }));
  expect(await modal.findByText(/未能确认绑定结果/)).toBeVisible();
  expect(modal.getByRole('button', { name: '绑定并授权' })).toBeDisabled();
  await user.click(modal.getByRole('button', { name: '返回成员列表' }));
  expect(api.bindManagedTenantUsers).toHaveBeenCalledTimes(1);
  expect(api.searchManagedTenantUserCandidates).toHaveBeenCalledTimes(2);
  expect(screen.queryByText(/private/)).toBeNull();
});

for (const slow of [false, true]) {
  it(`returns to the verified member instead of the opposite action after a ${slow ? 'delayed' : 'fast'} grant refresh`, async () => {
    const refreshed = { ...page, items: [me, { ...candidate, bound: true }] };
    const reload = pending<typeof refreshed>();
    api.searchManagedTenantUserCandidates.mockResolvedValueOnce(page)
      .mockReturnValueOnce(slow ? reload.promise : Promise.resolve(refreshed));
    api.bindManagedTenantUsers.mockRejectedValueOnce(new Error('private'));
    const user = await start('成员');
    const trigger = await screen.findByRole('button', { name: '绑定' });
    trigger.focus();
    await user.keyboard('{Enter}');
    const modal = within(await screen.findByRole('dialog', { name: /绑定 新同事/ }));
    await user.click(modal.getByRole('checkbox', { name: '同时授予超级管理员' }));
    await user.click(modal.getByRole('button', { name: '绑定并授权' }));
    if (slow) {
      expect(await modal.findByRole('status')).toHaveTextContent('正在刷新成员列表');
      expect(modal.getByRole('button', { name: '返回成员列表' })).toBeDisabled();
      await act(async () => reload.resolve(refreshed));
    }
    const failure = await modal.findByText(/未能确认绑定结果/);
    expect(failure.closest('[role="alert"]')).toHaveFocus();
    expect(trigger).not.toBeInTheDocument();
    await user.tab();
    expect(modal.getByRole('button', { name: '返回成员列表' })).toHaveFocus();
    await user.keyboard('{Enter}');
    await waitFor(() => expect(screen.getByRole('checkbox', { name: /选择 新同事/ })).toHaveFocus());
    expect(api.bindManagedTenantUsers).toHaveBeenCalledTimes(1);
    expect(api.unbindManagedTenantUser).not.toHaveBeenCalled();
  });
}

it('returns keyboard focus to the bound app after an immediate grant', async () => {
  api.updateManagedTenant.mockResolvedValueOnce({ ...tenant, apps: [app, second] });
  const user = await start('应用');
  const checkbox = await screen.findByRole('checkbox', { name: /选择 应用乙/ });
  const bind = screen.getByRole('button', { name: '绑定' });
  bind.focus();
  await user.keyboard('{Enter}');
  await waitFor(() => expect(bind).not.toBeInTheDocument());
  await waitFor(() => expect(checkbox).toHaveFocus());
  await user.keyboard('{Enter}');
  expect(api.updateManagedTenant).toHaveBeenCalledTimes(1);
});

it('returns to the tenant filter after renaming the only matching result or clearing the query', async () => {
  api.updateManagedTenant.mockResolvedValueOnce({ ...branch, tenantName: '新名称' });
  const user = userEvent.setup();
  renderWithDesign(<TenantsPage />);
  await screen.findByText('分公司');
  const field = screen.getByLabelText('搜索租户');
  await user.type(field, '分公司');
  await user.click(screen.getByRole('button', { name: '编辑' }));
  const editor = within(await screen.findByRole('dialog'));
  await user.clear(editor.getByLabelText('租户名称'));
  await user.type(editor.getByLabelText('租户名称'), '新名称');
  await user.click(editor.getByRole('button', { name: '保存' }));
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  await waitFor(() => expect(field).toHaveFocus());
  await user.click(screen.getByRole('button', { name: '清除搜索' }));
  expect(screen.getByText('新名称')).toBeVisible();
  expect(field).toHaveFocus();
});

it('returns to the app checkbox after unbinding, never to the replacement bind button', async () => {
  api.listManagedTenants.mockResolvedValueOnce([{ ...tenant, apps: [app, second] }, branch]);
  api.updateManagedTenant.mockResolvedValueOnce(tenant);
  const user = await start('应用');
  const checkbox = () => screen.getByRole('checkbox', { name: /选择 应用乙/ });
  await screen.findByRole('checkbox', { name: /选择 应用乙/ });
  const trigger = screen.getAllByRole('button', { name: '解绑' }).find(button => !button.matches(':disabled'))!;
  trigger.focus();
  await user.keyboard('{Enter}');
  const confirm = await screen.findByRole('button', { name: '确认解绑' });
  confirm.focus();
  await user.keyboard('{Enter}');
  await screen.findByRole('button', { name: '绑定' });
  expect(trigger).not.toBeInTheDocument();
  await waitFor(() => expect(checkbox()).toHaveFocus());
  await user.keyboard('{Enter}');
  expect(api.updateManagedTenant).toHaveBeenCalledTimes(1);
  expect(api.updateManagedTenant).toHaveBeenCalledWith('1', expect.objectContaining({ appIds: ['11'] }));
});

it('blocks stale app changes until the authoritative tenant can be reloaded without another write', async () => {
  api.listManagedTenants.mockResolvedValueOnce([tenant, branch])
    .mockRejectedValueOnce(new Error('offline'))
    .mockResolvedValueOnce([branch, { ...tenant, apps: [app, second] }]);
  api.updateManagedTenant.mockRejectedValueOnce(new Error('private'));
  const user = await start('应用');
  const dialog = within(await screen.findByRole('dialog'));
  await user.click(await dialog.findByRole('button', { name: '绑定' }));
  const retry = await dialog.findByRole('button', { name: '重新读取绑定' });
  expect(dialog.queryByRole('button', { name: '绑定' })).not.toBeInTheDocument();
  await user.click(retry);
  await waitFor(() => expect(dialog.getAllByText('已绑定')).toHaveLength(2));
  expect(api.updateManagedTenant).toHaveBeenCalledTimes(1);
  expect(api.listManagedTenants).toHaveBeenCalledTimes(3);
  expect(screen.queryByText(/private/)).toBeNull();
});
