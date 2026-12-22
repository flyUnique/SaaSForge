import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type { IamTenantCandidate } from '../../shared/api/iamApi';
import type { PageResult } from '../../shared/api/pageTypes';
import type { PlatformConsoleAuthState } from '../../types';
import { PlatformConsoleAuthProvider } from '../auth/AuthProvider';
import { RouteTenantSelect } from './RouteTenantSelect';

const api = vi.hoisted(() => ({ searchManagedTenantCandidates: vi.fn() }));
vi.mock('../../shared/api/iamApi', () => api);
const LONG_ID = '2098227000000000002';
const tenant = (tenantId: string, tenantName: string, available = true): IamTenantCandidate => ({ tenantId, tenantName, tenantCode: `code-${tenantId}`, available });
const page = (items: IamTenantCandidate[], hasNext = false): PageResult<IamTenantCandidate> => ({
  items, hasNext, total: hasNext ? 21 : items.length, pageNo: 1, pageSize: 20, totalPages: hasNext ? 2 : 1
});
const auth = (allowed = true, sessionVersion = 'session'): PlatformConsoleAuthState => ({
  me: null, sessionVersion, availableTenants: [], permissionsSet: new Set(allowed ? ['iam:tenant:read'] : []), rolesSet: new Set(),
  logout: vi.fn(), isInitializing: false, isSwitchingTenant: false, isAuthenticated: true,
  loadAvailableTenants: async () => [], switchTenant: async () => undefined, refreshMe: async () => null
});
function renderPicker(node: React.ReactNode, state = auth()) {
  return render(<PlatformConsoleAuthProvider auth={state}>{node}</PlatformConsoleAuthProvider>);
}
beforeEach(() => { api.searchManagedTenantCandidates.mockResolvedValue(page([])); });
afterEach(() => { cleanup(); vi.resetAllMocks(); });

describe('route tenant selection', () => {
  it('does not invalidate an owned page when duplicate load-more is rejected', async () => {
    let finish!: (value: PageResult<IamTenantCandidate>) => void;
    api.searchManagedTenantCandidates.mockResolvedValueOnce(page([tenant('1', '首页')], true))
      .mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
    renderPicker(<RouteTenantSelect aria-label="租户" />);
    await userEvent.click(screen.getByRole('combobox'));
    const more = await screen.findByRole('button', { name: '加载更多租户' });
    act(() => { fireEvent.click(more); fireEvent.click(more); });
    expect(api.searchManagedTenantCandidates).toHaveBeenCalledTimes(2);
    await act(async () => finish(page([tenant('2', '下一页')])));
    expect(await screen.findByText('下一页 · code-2')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /加载更多租户/ })).not.toBeInTheDocument();
  });

  it('selects a later page and preserves the exact long ID and label through a server search', async () => {
    api.searchManagedTenantCandidates.mockImplementation(async (query) => query.ids ? page([tenant(LONG_ID, '目标公司')])
      : query.keyword ? page([tenant('5', '搜索公司')])
        : query.pageNo === 1 ? page([tenant('4', '首页公司')], true) : page([tenant(LONG_ID, '目标公司')]));
    const changed = vi.fn();
    function Harness() {
      const [value, setValue] = useState<string[]>([]);
      return <RouteTenantSelect aria-label="目标租户" value={value} onChange={(ids) => { setValue(ids); changed(ids); }} />;
    }
    renderPicker(<Harness />);
    await userEvent.click(screen.getByRole('combobox', { name: '目标租户' }));
    await userEvent.click(await screen.findByRole('button', { name: '加载更多租户' }));
    await userEvent.click(await screen.findByText('目标公司 · code-2098227000000000002'));
    expect(changed).toHaveBeenLastCalledWith([LONG_ID]);
    await userEvent.type(screen.getByRole('combobox', { name: '目标租户' }), '搜索');
    expect(await screen.findByText('搜索公司 · code-5')).toBeInTheDocument();
    expect(screen.getAllByText('目标公司 · code-2098227000000000002').length).toBeGreaterThan(0);
    expect(api.searchManagedTenantCandidates).toHaveBeenCalledWith({ keyword: '搜索', pageNo: 1, pageSize: 20 });
  });

  it('hydrates saved labels and marks unavailable or missing tenants without allowing typed IDs', async () => {
    api.searchManagedTenantCandidates.mockImplementation(async (query) => query.ids ? page([tenant(LONG_ID, '已停用公司', false)]) : page([]));
    const changed = vi.fn();
    renderPicker(<RouteTenantSelect value={[LONG_ID, '99']} onChange={changed} />);
    expect(await screen.findByText('已停用公司 · code-2098227000000000002（不可用）')).toBeInTheDocument();
    expect(await screen.findByText('租户 99（不可用或无权查看）')).toBeInTheDocument();
    await userEvent.type(screen.getByRole('combobox'), '123456789{enter}');
    expect(changed).not.toHaveBeenCalled();
  });

  it('discards a late search and all prior-session responses', async () => {
    let resolveOld!: (value: PageResult<IamTenantCandidate>) => void;
    let resolveSearch!: (value: PageResult<IamTenantCandidate>) => void;
    const old = new Promise<PageResult<IamTenantCandidate>>((resolve) => { resolveOld = resolve; });
    const search = new Promise<PageResult<IamTenantCandidate>>((resolve) => { resolveSearch = resolve; });
    api.searchManagedTenantCandidates.mockImplementation((query) => query.keyword ? search : old);
    const view = renderPicker(<RouteTenantSelect aria-label="租户" />);
    await userEvent.type(screen.getByRole('combobox'), '新');
    await waitFor(() => expect(api.searchManagedTenantCandidates).toHaveBeenCalledWith({ keyword: '新', pageNo: 1, pageSize: 20 }));
    await act(async () => resolveOld(page([tenant('1', '过期首页')])));
    expect(screen.queryByText(/过期首页/)).not.toBeInTheDocument();
    api.searchManagedTenantCandidates.mockResolvedValue(page([tenant('2', '新会话公司')]));
    view.rerender(<PlatformConsoleAuthProvider auth={auth(true, 'next')}><RouteTenantSelect aria-label="租户" /></PlatformConsoleAuthProvider>);
    await userEvent.click(screen.getByRole('combobox'));
    expect(await screen.findByText('新会话公司 · code-2')).toBeInTheDocument();
    await act(async () => resolveSearch(page([tenant('3', '过期搜索')])));
    expect(screen.queryByText(/过期搜索/)).not.toBeInTheDocument();
  });

  it('disables the control with an explicit notice without tenant read permission', () => {
    renderPicker(<RouteTenantSelect />, auth(false));
    expect(screen.getByRole('combobox')).toBeDisabled();
    expect(screen.getByText(/没有租户查看权限/)).toBeInTheDocument();
    expect(api.searchManagedTenantCandidates).not.toHaveBeenCalled();
  });

  it('preserves the Form field id and array contract in single-select mode', async () => {
    api.searchManagedTenantCandidates.mockResolvedValue(page([tenant(LONG_ID, '预览公司')]));
    const changed = vi.fn();
    renderPicker(<RouteTenantSelect id="preview-tenant" aria-label="预览租户" multiple={false} onChange={changed} />);
    const input = screen.getByRole('combobox', { name: '预览租户' });
    expect(input).toHaveAttribute('id', 'preview-tenant');
    await userEvent.click(input);
    await userEvent.click(await screen.findByText('预览公司 · code-2098227000000000002'));
    expect(changed).toHaveBeenLastCalledWith([LONG_ID]);
  });

  it('retries a failed request and shows the empty state', async () => {
    api.searchManagedTenantCandidates.mockRejectedValueOnce(new Error('连接失败')).mockResolvedValue(page([]));
    renderPicker(<RouteTenantSelect />);
    expect(await screen.findByText('连接失败')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: '重试加载租户' }));
    await userEvent.click(screen.getByRole('combobox'));
    expect(await screen.findByText('没有匹配的租户')).toBeInTheDocument();
  });
});
