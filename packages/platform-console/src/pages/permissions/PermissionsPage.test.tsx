import { act, cleanup, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App as AntdApp } from 'antd';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { renderWithDesign } from '../../test-support/renderWithDesign';
import type { IamPermission } from '../../shared/api/iamApi';
import { PermissionsPage } from './PermissionsPage';

const api = vi.hoisted(() => ({
  listPermissions: vi.fn(),
  updatePermission: vi.fn()
}));

vi.mock('../../shared/api/iamApi', () => api);
vi.mock('../../features/permissions/usePermission', () => ({
  usePermissionRequirement: () => true
}));

const apiPermission = permission('API', '1', 'iam:permission:read');
const menuPermission = permission('MENU', '2', 'iam:workspace:open');
const buttonPermission = permission('BUTTON', '3', 'iam:workspace:expand');

describe('PermissionsPage', () => {
  beforeEach(() => {
    api.listPermissions.mockReset().mockResolvedValue([apiPermission]);
  });

  afterEach(() => { cleanup(); vi.restoreAllMocks(); });

  it('narrows the authorized directory without a second fetch, preserving parents and nested actions', async () => {
    vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockImplementation(() => ({ width: 320 } as DOMRect));
    const parent = { ...permission('API', '4', 'iam:permission'), permissionName: '权限配置' };
    const other = { ...permission('API', '5', 'iam:role:assign'), permissionName: '分配角色', resourceCode: 'role' };
    const child = { ...apiPermission, permissionName: '读取权限', apiKeyEnabled: true };
    api.listPermissions.mockResolvedValueOnce([child, other, parent]);
    const user = userEvent.setup();
    renderWithDesign(<PermissionsPage />);
    const search = await screen.findByLabelText('搜索权限点');
    expect(screen.getByRole('button', { name: '编辑 iam:permission' })).toBeVisible();
    const collapse = screen.getByRole('button', { name: '全部收起' });
    await user.click(collapse);
    expect(collapse).toHaveFocus();
    expect(collapse).toHaveAttribute('aria-disabled', 'true');
    await user.keyboard('{Enter}');
    expect(screen.queryByRole('button', { name: '编辑 iam:permission:read' })).toBeNull();
    await user.type(search, 'IAM 读取');
    expect(screen.getByText('匹配 1 / 3 条')).toBeVisible();
    expect(screen.getByRole('button', { name: '收起分组 iam:permission' })).toBeVisible();
    expect(screen.queryByRole('button', { name: '编辑 iam:permission' })).toBeNull();
    expect(screen.getByText('允许')).toBeVisible();
    expect(screen.getByText('读取权限')).toBeVisible();
    expect(screen.queryByText('分配角色')).toBeNull();
    await user.keyboard('{Escape}');
    await user.click(screen.getByRole('button', { name: '收起分组 iam:permission' }));
    expect(screen.getByRole('button', { name: '展开分组 iam:permission' })).toHaveAttribute('aria-expanded', 'false');
    expect(screen.getByRole('button', { name: '编辑 iam:role:assign' })).toBeVisible();
    await user.click(screen.getByRole('button', { name: '全部展开' }));
    expect(screen.getByRole('button', { name: '编辑 iam:permission:read' })).toBeVisible();
    expect(api.listPermissions).toHaveBeenCalledTimes(1);
  });

  it('preserves search and manual group collapse across a failed refresh and retry', async () => {
    api.listPermissions.mockResolvedValueOnce([apiPermission]).mockRejectedValueOnce(new Error('offline'));
    const user = userEvent.setup();
    renderWithDesign(<PermissionsPage />);
    await user.type(await screen.findByLabelText('搜索权限点'), 'permission');
    await user.click(await screen.findByRole('button', { name: '收起分组 iam:permission' }));
    await user.click(screen.getByRole('button', { name: '刷新' }));
    const alert = await screen.findByRole('alert');
    expect(screen.queryByRole('button', { name: '编辑 iam:permission:read' })).not.toBeInTheDocument();
    await user.click(within(alert).getByRole('button', { name: '重试' }));
    expect(await screen.findByLabelText('搜索权限点')).toHaveValue('permission');
    expect(await screen.findByRole('button', { name: '展开分组 iam:permission' })).toHaveAttribute('aria-expanded', 'false');
    expect(api.listPermissions).toHaveBeenCalledTimes(3);
  });

  it('keeps the failed edit in the dialog and updates only the matching permission on successful retry', async () => {
    api.updatePermission.mockRejectedValueOnce(new Error('private')).mockResolvedValueOnce({ ...apiPermission, permissionName: '新名称' });
    const user = userEvent.setup();
    renderWithDesign(<PermissionsPage />);
    const search = await screen.findByLabelText('搜索权限点');
    await user.type(search, 'iam');
    await user.click(screen.getByRole('button', { name: '编辑 iam:permission:read' }));
    const dialog = within(await screen.findByRole('dialog'));
    const field = dialog.getByLabelText('权限名称');
    await user.clear(field);
    await user.type(field, '新名称');
    await user.click(dialog.getByRole('button', { name: '保存' }));
    expect(await dialog.findByRole('alert')).toHaveTextContent('输入已保留');
    expect(field).toHaveValue('新名称');
    await user.click(dialog.getByRole('button', { name: '保存' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    expect(screen.getByText('新名称')).toBeVisible();
    expect(screen.getByRole('button', { name: '编辑 iam:permission:read' })).toHaveFocus();
    expect(search).toHaveValue('iam');
    expect(api.updatePermission).toHaveBeenLastCalledWith('1', { permissionName: '新名称', apiKeyEnabled: false, description: undefined });
    expect(api.listPermissions).toHaveBeenCalledTimes(1);
  });

  it('keeps the filter and returns to search when a rename removes the active row', async () => {
    api.listPermissions.mockResolvedValueOnce([{ ...apiPermission, permissionName: '读取权限' }]);
    api.updatePermission.mockResolvedValueOnce({ ...apiPermission, permissionName: '查看权限' });
    const user = userEvent.setup();
    renderWithDesign(<PermissionsPage />);
    const search = await screen.findByLabelText('搜索权限点');
    await user.type(search, '读取权限');
    await user.click(screen.getByRole('button', { name: '编辑 iam:permission:read' }));
    const dialog = within(await screen.findByRole('dialog'));
    const name = dialog.getByLabelText('权限名称');
    await user.clear(name);
    await user.type(name, '查看权限');
    await user.click(dialog.getByRole('button', { name: '保存' }));
    await waitFor(() => expect(search).toHaveFocus());
    expect(search).toHaveValue('读取权限');
    expect(screen.getByText('没有符合条件的权限点')).toBeVisible();
    await user.keyboard('{Escape}');
    expect(screen.getByText('查看权限')).toBeVisible();
  });

  it('hides the old classification during loading and retries the failed current classification', async () => {
    const failedMenu = deferred<IamPermission[]>();
    const retryMenu = deferred<IamPermission[]>();
    api.listPermissions.mockResolvedValueOnce([apiPermission])
      .mockReturnValueOnce(failedMenu.promise)
      .mockReturnValueOnce(retryMenu.promise);
    const user = userEvent.setup();
    renderWithDesign(<PermissionsPage />);

    await screen.findByRole('button', { name: '编辑 iam:permission:read' });
    await user.click(screen.getByRole('tab', { name: 'MENU' }));

    expect(screen.getByRole('tab', { name: 'MENU' })).toHaveAttribute('aria-selected', 'true');
    expect(within(screen.getByRole('tabpanel')).queryAllByText('iam:permission:read')).toHaveLength(0);
    expect(screen.queryByRole('button', { name: '编辑 iam:permission:read' })).not.toBeInTheDocument();
    const refresh = screen.getByRole('button', { name: '刷新' });
    expect(refresh).toHaveAttribute('aria-busy', 'true');
    expect(refresh).toHaveAttribute('aria-disabled', 'true');
    await user.click(refresh);
    await user.keyboard('{Enter}');
    expect(api.listPermissions).toHaveBeenCalledTimes(2);

    await act(async () => failedMenu.reject(new Error('unavailable')));
    const error = await screen.findByRole('alert');
    expect(error).toHaveTextContent('权限点加载失败');
    expect(within(screen.getByRole('tabpanel')).queryAllByText('iam:permission:read')).toHaveLength(0);

    await user.click(within(error).getByRole('button', { name: /重\s*试/ }));
    expect(api.listPermissions).toHaveBeenLastCalledWith({ permissionType: 'MENU' });
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    await act(async () => retryMenu.resolve([menuPermission]));
    expect(await screen.findByRole('button', { name: '编辑 iam:workspace:open' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '刷新' })).toHaveAttribute('aria-disabled', 'false');
  });

  it('keeps the newest classification loading when an earlier request finishes', async () => {
    const previousMenu = deferred<IamPermission[]>();
    const pendingButton = deferred<IamPermission[]>();
    api.listPermissions.mockResolvedValueOnce([apiPermission])
      .mockReturnValueOnce(previousMenu.promise)
      .mockReturnValueOnce(pendingButton.promise);
    const user = userEvent.setup();
    render(<AntdApp><PermissionsPage /></AntdApp>);

    await screen.findByRole('button', { name: '编辑 iam:permission:read' });
    await user.click(screen.getByRole('tab', { name: 'MENU' }));
    await user.click(screen.getByRole('tab', { name: 'BUTTON' }));
    await act(async () => previousMenu.resolve([menuPermission]));

    expect(within(screen.getByRole('tabpanel')).getByRole('status')).toHaveTextContent('正在加载');
    expect(within(screen.getByRole('tabpanel')).queryAllByText('iam:workspace:open')).toHaveLength(0);
    await act(async () => pendingButton.resolve([buttonPermission]));
    expect(await screen.findByRole('button', { name: '编辑 iam:workspace:expand' })).toBeInTheDocument();
  });
});

function permission(permissionType: IamPermission['permissionType'], permissionId: string, permissionCode: string): IamPermission {
  return {
    permissionId,
    permissionCode,
    permissionName: permissionCode,
    permissionType,
    resourceCode: 'iam:workspace',
    actionCode: 'read',
    status: 'ACTIVE',
    createdAt: '2026-08-26T08:00:00Z',
    updatedAt: '2026-08-26T08:00:00Z'
  };
}

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (error: Error) => void;
  const promise = new Promise<T>((resolvePromise, rejectPromise) => {
    resolve = resolvePromise;
    reject = rejectPromise;
  });
  return { promise, resolve, reject };
}
