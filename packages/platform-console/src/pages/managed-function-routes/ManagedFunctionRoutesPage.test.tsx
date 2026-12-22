import { act, cleanup, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App } from 'antd';
import type { ReactNode } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '../../shared/api/httpClient';
import { ManagedFunctionRoutesPage } from './ManagedFunctionRoutesPage';

const api = vi.hoisted(() => ({ listManagedFunctionRoutes: vi.fn(), deleteManagedFunctionRoute: vi.fn(), publishManagedFunctionRoute: vi.fn() }));
vi.mock('../../shared/api/managedFunctionApi', () => api);
vi.mock('../../features/permissions/PermissionGate', () => ({ PermissionGate: ({ children }: { children: ReactNode }) => children }));
vi.mock('../../features/permissions/usePermission', () => ({ usePermissionRequirement: () => true }));
vi.mock('../../features/managed-function/route/ManagedFunctionRoutePublishDrawer', () => ({ ManagedFunctionRoutePublishDrawer: () => null }));
const route = { functionCode: 'generic-function', metadataScope: 'APP', routeConfigVersion: 'v1', versionNo: '1', updatedAt: '2026-10-02T08:00:00Z' };
beforeEach(() => { api.listManagedFunctionRoutes.mockResolvedValue([route]); });
afterEach(() => { cleanup(); vi.resetAllMocks(); });

describe('ManagedFunctionRoutesPage', () => {
  it('does not report refresh success when list loading fails', async () => {
    const user = userEvent.setup(); render(<App><ManagedFunctionRoutesPage /></App>);
    await screen.findByRole('row', { name: /generic-function/ });
    api.listManagedFunctionRoutes.mockRejectedValueOnce(new Error('路由查询失败'));
    await user.click(screen.getByRole('button', { name: '刷新路由列表' }));
    expect(await screen.findByText('路由查询失败')).toBeInTheDocument();
    expect(screen.queryByText('已刷新')).not.toBeInTheDocument();
  });

  it('keeps delete confirmation pending until the server responds', async () => {
    let resolve!: () => void;
    api.deleteManagedFunctionRoute.mockReturnValue(new Promise<void>(r => { resolve = r; }));
    const user = userEvent.setup(); render(<App><ManagedFunctionRoutesPage /></App>);
    const row = await screen.findByRole('row', { name: /generic-function/ });
    await user.click(within(row).getByRole('button', { name: '删除 generic-function' }));
    const confirm = await screen.findByRole('dialog', { name: '删除路由“generic-function”？' });
    await user.click(within(confirm).getByRole('button', { name: '删除路由' }));
    await waitFor(() => expect(api.deleteManagedFunctionRoute).toHaveBeenCalledWith('generic-function', '1'));
    expect(confirm).toBeVisible();
    expect(within(confirm).getByRole('button', { name: /取\s*消|Cancel/ })).toBeDisabled();
    await act(async () => resolve());
    await waitFor(() => expect(api.listManagedFunctionRoutes).toHaveBeenCalledTimes(2));
  });

  it('keeps the captured version and row after a conflict', async () => {
    api.deleteManagedFunctionRoute.mockRejectedValueOnce(new ApiError('validation', 'conflict', 409));
    const user = userEvent.setup();
    render(<App><ManagedFunctionRoutesPage /></App>);
    await user.click(await screen.findByRole('button', { name: '删除 generic-function' }));
    const confirm = await screen.findByRole('dialog', { name: '删除路由“generic-function”？' });
    expect(api.deleteManagedFunctionRoute).not.toHaveBeenCalled();
    await user.click(within(confirm).getByRole('button', { name: '删除路由' }));
    expect(await within(confirm).findByText('路由已被他人更新，请取消后刷新列表。')).toBeVisible();
    expect(api.deleteManagedFunctionRoute).toHaveBeenCalledWith('generic-function', '1');
    expect(api.listManagedFunctionRoutes).toHaveBeenCalledOnce();
    expect(screen.getByRole('row', { name: /generic-function/ })).toBeInTheDocument();
  });
});
