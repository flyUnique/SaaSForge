import { renderWithDesign as render } from '../../../../packages/platform-console/src/test-support/renderWithDesign';
import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes, useNavigate } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { AdminLayout, buildMenuItems } from './AdminLayout';
import { ApiError } from '../../shared/api/httpClient';
import type { TenantContext } from '../../shared/api/authTypes';

const authMock = vi.hoisted(() => ({
  logout: vi.fn(),
  loadAvailableTenants: vi.fn(),
  switchTenant: vi.fn(),
  state: {
    me: { tenant: { tenantId: '1', tenantCode: 'admin', tenantType: 'ADMIN' as TenantContext['tenantType'], tenantName: 'Admin', tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: '运营同事', userType: 'INTERNAL' }, app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const },
    sessionVersion: 'session-1',
    availableTenants: [] as TenantContext[],
    permissionsSet: new Set<string>(['bi:dashboard:view']),
    rolesSet: new Set<string>(),
    isSwitchingTenant: false
  }
}));

const authApiMock = vi.hoisted(() => ({
  changeOwnPassword: vi.fn()
}));

vi.mock('../../features/auth/AuthProvider', () => ({
  useAuth: () => ({
    me: authMock.state.me,
    sessionVersion: authMock.state.sessionVersion,
    availableTenants: authMock.state.availableTenants,
    permissionsSet: authMock.state.permissionsSet,
    rolesSet: authMock.state.rolesSet,
    logout: authMock.logout,
    isInitializing: false,
    isSwitchingTenant: authMock.state.isSwitchingTenant,
    loadAvailableTenants: authMock.loadAvailableTenants,
    switchTenant: authMock.switchTenant
  })
}));

vi.mock('../../shared/api/authApi', () => authApiMock);

describe('AdminLayout', () => {
  beforeEach(() => {
    authMock.logout.mockReset();
    authMock.loadAvailableTenants.mockReset().mockResolvedValue([]);
    authMock.state.me = { tenant: { tenantId: '1', tenantCode: 'admin', tenantType: 'ADMIN' as TenantContext['tenantType'], tenantName: 'Admin', tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: '运营同事', userType: 'INTERNAL' }, app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const };
    authMock.state.sessionVersion = 'session-1';
    authMock.state.availableTenants = [];
    authMock.state.permissionsSet = new Set<string>(['bi:dashboard:view']);
    authMock.state.rolesSet = new Set<string>();
    authMock.state.isSwitchingTenant = false;
    authMock.switchTenant.mockResolvedValue(undefined);
    authApiMock.changeOwnPassword.mockReset();
    authApiMock.changeOwnPassword.mockResolvedValue(undefined);
  });

  afterEach(() => {
    vi.restoreAllMocks();
    cleanup();
  });

  it('closes mobile navigation when its current entry is selected', async () => {
    const matchMedia = window.matchMedia;
    vi.spyOn(window, 'matchMedia').mockImplementation(query => ({
      ...matchMedia(query), matches: query === '(max-width: 767px)'
    }));
    render(<MemoryRouter initialEntries={['/dashboard']}><Routes>
      <Route element={<AdminLayout />}><Route path="/dashboard" element={<div>当前仪表盘</div>} /></Route>
    </Routes></MemoryRouter>);
    const toggle = screen.getByRole('button', { name: '打开导航' });
    await userEvent.click(toggle);
    const search = screen.getByRole('textbox', { name: '搜索导航' });
    await userEvent.type(search, '员工和角色');
    expect(screen.getByRole('status')).toHaveTextContent('未找到匹配的页面');
    await userEvent.clear(search);
    await userEvent.type(search, '驾驶舱');
    await userEvent.click(screen.getByRole('menuitem', { name: /数据驾驶舱/ }));
    expect(toggle).toHaveAttribute('aria-expanded', 'false');
    expect(screen.getByText('当前仪表盘')).toBeInTheDocument();
    await userEvent.click(toggle);
    expect(screen.getByRole('textbox', { name: '搜索导航' })).toHaveValue('');
  });

  it('retries a failed tenant list once without navigating, switching tenant or losing the current draft', async () => {
    let finish!: (tenants: TenantContext[]) => void;
    const available = [authMock.state.me.tenant,
      { ...authMock.state.me.tenant, tenantId: '2', tenantName: '其他租户', tenantCode: 'other' }];
    authMock.loadAvailableTenants.mockRejectedValueOnce(new Error('network'))
      .mockImplementationOnce(() => new Promise<TenantContext[]>(resolve => { finish = resolve; }));
    authMock.switchTenant.mockClear();
    const layout = () => <MemoryRouter initialEntries={['/dashboard']}><Routes>
      <Route element={<AdminLayout />}><Route path="/dashboard" element={<input aria-label="未提交内容" />} /></Route>
    </Routes></MemoryRouter>;
    const { rerender } = render(layout());
    const draft = screen.getByRole('textbox', { name: '未提交内容' });
    fireEvent.change(draft, { target: { value: '保留这段文字' } });
    const retry = await screen.findByRole('button', { name: '重试加载租户' });
    expect(authMock.loadAvailableTenants).toHaveBeenCalledTimes(1);
    retry.focus();
    await userEvent.keyboard('{Enter}');
    fireEvent.click(retry);
    await waitFor(() => expect(authMock.loadAvailableTenants).toHaveBeenCalledTimes(2));
    expect(retry).toHaveAttribute('aria-busy', 'true');
    authMock.state.availableTenants = available;
    await act(async () => {
      finish(available);
      rerender(layout());
    });
    await waitFor(() => expect(screen.getByRole('combobox', { name: '当前租户' })).toHaveFocus());
    expect(screen.queryByRole('button', { name: '重试加载租户' })).not.toBeInTheDocument();
    expect(draft).toHaveValue('保留这段文字');
    expect(draft).toBeInTheDocument();
    expect(authMock.switchTenant).not.toHaveBeenCalled();
    expect(authMock.loadAvailableTenants).toHaveBeenCalledTimes(2);
  });

  it('does not offer to retry a tenant list which the account cannot read', async () => {
    authMock.loadAvailableTenants.mockRejectedValueOnce(new ApiError('permission', 'do not display server details', 403));
    render(<MemoryRouter initialEntries={['/dashboard']}><Routes>
      <Route element={<AdminLayout />}><Route path="/dashboard" element={<div>业务主页</div>} /></Route>
    </Routes></MemoryRouter>);
    expect(await screen.findByText('当前账号无权查看租户列表')).toBeInTheDocument();
    expect(screen.queryByText(/do not display/)).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '重试加载租户' })).not.toBeInTheDocument();
    expect(authMock.loadAvailableTenants).toHaveBeenCalledTimes(1);
  });

  it('keeps authorized area, security, password and logout actions reachable through the compact menu', async () => {
    const matchMedia = window.matchMedia;
    vi.spyOn(window, 'matchMedia').mockImplementation(query => ({ ...matchMedia(query), matches: query === '(max-width: 767px)' }));
    authMock.state.permissionsSet = new Set(['bi:dashboard:view', 'async-task:job:read']);
    render(<MemoryRouter initialEntries={['/dashboard']}><Routes>
      <Route element={<AdminLayout />}><Route path="/dashboard" element={<div>当前业务首页</div>} /></Route>
      <Route path="/login" element={<div>已退出登录</div>} />
      <Route path="/platform/async-jobs" element={<div>平台任务页</div>} />
    </Routes></MemoryRouter>);
    expect(screen.queryByRole('button', { name: '退出' })).not.toBeInTheDocument();
    const trigger = screen.getByRole('button', { name: /打开用户菜单：运营同事/ });
    await userEvent.click(trigger);
    expect(screen.getByRole('menuitem', { name: '平台配置' })).toBeInTheDocument();
    expect(screen.queryByRole('menuitem', { name: '运行中心' })).not.toBeInTheDocument();
    expect(screen.getByRole('menuitem', { name: '账号安全' })).toBeInTheDocument();
    await userEvent.click(screen.getByRole('menuitem', { name: '修改密码' }));
    await userEvent.click(within(screen.getByRole('dialog', { name: '修改密码' })).getByRole('button', { name: 'Cancel' }));
    await userEvent.click(trigger);
    await userEvent.click(screen.getByRole('menuitem', { name: '退出' }));
    expect(authMock.logout).toHaveBeenCalledOnce();
    expect(screen.getByText('已退出登录')).toBeInTheDocument();
  });

  it('keeps mobile tenant search and synchronous switch locking in the auth-owned handler', async () => {
    const matchMedia = window.matchMedia;
    vi.spyOn(window, 'matchMedia').mockImplementation(query => ({ ...matchMedia(query), matches: query === '(max-width: 767px)' }));
    authMock.state.availableTenants = [authMock.state.me.tenant,
      { tenantId: '9007199254740993123', tenantCode: 'target-org', tenantType: 'ORGANIZATION', tenantName: '组织租户', tenantVersion: '0' }];
    authMock.switchTenant.mockReset();
    authMock.switchTenant.mockImplementation(() => new Promise(() => {}));
    render(<MemoryRouter initialEntries={['/dashboard']}><Routes>
      <Route element={<AdminLayout />}><Route path="/dashboard" element={<div>原页面</div>} /></Route>
    </Routes></MemoryRouter>);
    expect(screen.queryByRole('combobox', { name: '当前租户' })).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: /打开用户菜单/ }));
    await userEvent.click(screen.getByRole('menuitem', { name: '切换租户' }));
    await userEvent.type(screen.getByRole('combobox', { name: '当前租户' }), 'target-org');
    const target = await screen.findByText('组织租户');
    fireEvent.click(target);
    fireEvent.click(target);
    await waitFor(() => expect(authMock.switchTenant).toHaveBeenCalledOnce());
    expect(authMock.switchTenant).toHaveBeenCalledWith('9007199254740993123');
    expect(screen.getByRole('combobox', { name: '当前租户' })).toBeDisabled();
    expect(within(screen.getByRole('dialog', { name: '切换租户' })).getByRole('button', { name: '关闭' })).toBeDisabled();
    expect(screen.getByText('原页面')).toBeInTheDocument();
  });

  it('collapses and expands the light sidebar without losing authorized entries', async () => {
    render(<MemoryRouter><AdminLayout /></MemoryRouter>);
    const toggle = screen.getByRole('button', { name: '收起导航' });
    await userEvent.click(toggle);
    expect(screen.getByRole('button', { name: '展开导航' })).toHaveAttribute('aria-expanded', 'false');
    expect(screen.getByRole('menuitem', { name: /数据驾驶舱/ })).toBeInTheDocument();
    expect(screen.queryByRole('menuitem', { name: /员工和角色/ })).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: '展开导航' }));
    expect(screen.getByRole('button', { name: '收起导航' })).toHaveAttribute('aria-expanded', 'true');
  });

  it('keeps configured shell groups before extension groups', () => {
    const menuItems = buildMenuItems([
      menuItem('extension', '扩展页面', '/extension', '扩展分组'),
      menuItem('rbac', '员工和角色', '/rbac', '系统与权限'),
      menuItem('dashboard', '数据驾驶舱', '/dashboard', '概览')
    ]);
    expect(menuItems.map((item) => menuGroupLabel(item))).toEqual(['概览', '系统与权限', '扩展分组']);
  });

  it('sorts sidebar groups with a custom group order', () => {
    const menuItems = buildMenuItems([
      menuItem('bi-datasets', '数据集', '/platform/bi/datasets', 'BI 管理'),
      menuItem('scheduled-tasks', '定时任务', '/platform/scheduled-tasks', '运行与运维')
    ], ['运行与运维', 'BI 管理']);

    expect(menuItems.map((item) => menuGroupLabel(item))).toEqual([
      '运行与运维',
      'BI 管理'
    ]);
  });

  it('offers a skip link and focuses only after a pathname change', async () => {
    function Content() {
      const navigate = useNavigate();
      return <input aria-label="筛选" onChange={() => navigate('?q=a')} />;
    }
    render(<MemoryRouter initialEntries={['/dashboard']}><Routes><Route element={<AdminLayout />}>
      <Route path="/dashboard" element={<Content />} />
    </Route></Routes></MemoryRouter>);
    await userEvent.click(screen.getByRole('link', { name: '跳到主内容' }));
    expect(screen.getByRole('main')).toHaveFocus();
    const input = screen.getByRole('textbox', { name: '筛选' });
    await userEvent.type(input, 'a');
    expect(input).toHaveFocus();
    expect(document.title).toContain('数据驾驶舱');
  });

  it('opens user actions by keyboard and restores focus on Escape', async () => {
    render(<MemoryRouter><AdminLayout /></MemoryRouter>);
    const trigger = screen.getByRole('button', { name: /运营同事/ });
    trigger.focus();
    await userEvent.keyboard('{ArrowDown}');
    const first = await screen.findByRole('menuitem', { name: /账号安全/ });
    await waitFor(() => expect(first).toHaveFocus());
    await userEvent.keyboard('{Escape}');
    expect(trigger).toHaveFocus();
    expect(screen.queryByRole('menuitem', { name: /账号安全/ })).not.toBeInTheDocument();
  });

  it('locks password submission and closing until the request settles', async () => {
    authApiMock.changeOwnPassword.mockImplementation(() => new Promise(() => {}));
    render(<MemoryRouter><AdminLayout /></MemoryRouter>);
    await userEvent.click(screen.getByRole('button', { name: /运营同事/ }));
    await userEvent.click(screen.getByRole('menuitem', { name: /修改密码/ }));
    const dialog = screen.getByRole('dialog', { name: '修改密码' });
    for (const [label, value] of [['当前密码', 'old'], ['新密码', 'new'], ['确认新密码', 'new']]) {
      fireEvent.change(within(dialog).getByLabelText(label), { target: { value } });
    }
    const save = within(dialog).getByRole('button', { name: 'OK' });
    fireEvent.click(save);
    fireEvent.click(save);
    await waitFor(() => expect(authApiMock.changeOwnPassword).toHaveBeenCalledOnce());
    expect(within(dialog).getByRole('button', { name: 'Cancel' })).toBeDisabled();
    await userEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    expect(screen.getByRole('dialog', { name: '修改密码' })).toBeInTheDocument();
  });

  it('renders the navigation and content area', () => {
    render(
      <MemoryRouter initialEntries={['/dashboard']}>
        <Routes>
          <Route element={<AdminLayout />}>
            <Route path="/dashboard" element={<div>dashboard content</div>} />
          </Route>
        </Routes>
      </MemoryRouter>
    );

    expect(screen.getByText('SaaSForge')).toBeInTheDocument();
    expect(screen.getAllByText('数据驾驶舱').length).toBeGreaterThan(0);
    expect(screen.getByText('运营同事')).toBeInTheDocument();
    expect(screen.getByText('dashboard content')).toBeInTheDocument();
  });

  it('asks auth to switch tenant without leaving the current page itself', async () => {
    const user = userEvent.setup();
    const channelTenant: TenantContext = { tenantId: '2', tenantCode: 'channel', tenantType: 'ORGANIZATION', tenantName: '组织租户', tenantVersion: '0' };
    authMock.state.permissionsSet = new Set<string>(['bi:dataset:read', 'bi:dashboard:view']);
    authMock.state.availableTenants = [
      authMock.state.me.tenant,
      channelTenant
    ];
    authMock.switchTenant.mockResolvedValueOnce(undefined);

    render(
      <MemoryRouter initialEntries={['/bi/datasets']}>
        <Routes>
          <Route element={<AdminLayout />}>
            <Route path="/dashboard" element={<div>dashboard content</div>} />
            <Route path="/bi/datasets" element={<div>bi datasets content</div>} />
          </Route>
        </Routes>
      </MemoryRouter>
    );

    expect(screen.getByText('bi datasets content')).toBeInTheDocument();

    fireEvent.mouseDown(screen.getByRole('combobox', { name: '当前租户' }));
    await user.click(await screen.findByText('组织租户'));

    await waitFor(() => {
      expect(authMock.switchTenant).toHaveBeenCalledWith('2');
    });
    expect(screen.getByText('bi datasets content')).toBeInTheDocument();
  });

  it('opens account security from the current user menu', async () => {
    const user = userEvent.setup();

    render(
      <MemoryRouter initialEntries={['/dashboard']}>
        <Routes>
          <Route element={<AdminLayout />}>
            <Route path="/dashboard" element={<div>dashboard content</div>} />
            <Route path="/account/security" element={<div>account security content</div>} />
          </Route>
        </Routes>
      </MemoryRouter>
    );

    await user.click(screen.getByRole('button', { name: /运营同事/ }));
    await user.click(await screen.findByRole('menuitem', { name: /账号安全/ }));

    expect(screen.getByText('account security content')).toBeInTheDocument();
  });

  it.each([false, true])('hides platform console without platform permission (mobile=%s)', async mobile => {
    const matchMedia = window.matchMedia;
    vi.spyOn(window, 'matchMedia').mockImplementation(query => ({ ...matchMedia(query), matches: mobile && query === '(max-width: 767px)' }));
    const user = userEvent.setup();
    authMock.state.permissionsSet = new Set(['bi:dashboard:view']);

    render(
      <MemoryRouter initialEntries={['/dashboard']}>
        <Routes>
          <Route element={<AdminLayout />}>
            <Route path="/dashboard" element={<div>dashboard content</div>} />
          </Route>
        </Routes>
      </MemoryRouter>
    );

    await user.click(screen.getByRole('button', { name: /运营同事/ }));
    expect(screen.queryByRole('menuitem', { name: /平台配置/ })).not.toBeInTheDocument();
    expect(await screen.findByRole('menuitem', { name: /账号安全/ })).toBeInTheDocument();
  });

  it.each([false, true])('shows only runtime center for authorized non-admin tenants (mobile=%s)', async mobile => {
    const matchMedia = window.matchMedia;
    vi.spyOn(window, 'matchMedia').mockImplementation(query => ({ ...matchMedia(query), matches: mobile && query === '(max-width: 767px)' }));
    const user = userEvent.setup();
    authMock.state.me = { tenant: { tenantId: '2', tenantCode: 'channel', tenantType: 'ORGANIZATION' as const, tenantName: '组织租户', tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: '渠道同事', userType: 'INTERNAL' }, app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const };
    authMock.state.permissionsSet = new Set(['bi:dashboard:view', 'async-task:job:read']);
    authMock.state.rolesSet = new Set();

    render(
      <MemoryRouter initialEntries={['/dashboard']}>
        <Routes>
          <Route element={<AdminLayout />}>
            <Route path="/dashboard" element={<div>dashboard content</div>} />
          </Route>
        </Routes>
      </MemoryRouter>
    );

    await user.click(screen.getByRole('button', { name: /渠道同事/ }));

    expect(screen.queryByRole('menuitem', { name: /平台配置/ })).not.toBeInTheDocument();
    expect(await screen.findByRole('menuitem', { name: /运行中心/ })).toBeInTheDocument();
    expect(await screen.findByRole('menuitem', { name: /账号安全/ })).toBeInTheDocument();
  });

  it('opens external site accounts from runtime center for non-admin tenants', async () => {
    const user = userEvent.setup();
    authMock.state.me = { tenant: { tenantId: '2', tenantCode: 'channel', tenantType: 'ORGANIZATION' as const, tenantName: '组织租户', tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: '渠道同事', userType: 'INTERNAL' }, app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const };
    authMock.state.permissionsSet = new Set([
      'bi:dashboard:view',
      'external-automation:account:read'
    ]);
    authMock.state.rolesSet = new Set();

    render(
      <MemoryRouter initialEntries={['/dashboard']}>
        <Routes>
          <Route element={<AdminLayout />}>
            <Route path="/dashboard" element={<div>dashboard content</div>} />
          </Route>
          <Route path="/platform/credentials" element={<div>external site accounts</div>} />
        </Routes>
      </MemoryRouter>
    );

    await user.click(screen.getByRole('button', { name: /渠道同事/ }));

    expect(screen.queryByRole('menuitem', { name: /平台配置/ })).not.toBeInTheDocument();
    await user.click(await screen.findByRole('menuitem', { name: /运行中心/ }));
    expect(screen.getByText('external site accounts')).toBeInTheDocument();
  });

  it('shows one platform config entry for admin tenants and opens the first visible platform page', async () => {
    const user = userEvent.setup();
    authMock.state.permissionsSet = new Set(['bi:dashboard:view', 'async-task:job:read']);

    render(
      <MemoryRouter initialEntries={['/dashboard']}>
        <Routes>
          <Route element={<AdminLayout />}>
            <Route path="/dashboard" element={<div>dashboard content</div>} />
          </Route>
          <Route path="/platform/async-jobs" element={<div>async jobs</div>} />
        </Routes>
      </MemoryRouter>
    );

    expect(screen.queryByRole('button', { name: /平台配置/ })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /运营同事/ }));
    expect(await screen.findByRole('menuitem', { name: /平台配置/ })).toBeInTheDocument();
    expect(screen.queryByRole('menuitem', { name: /运行中心/ })).not.toBeInTheDocument();
    await user.click(screen.getByRole('menuitem', { name: /平台配置/ }));
    expect(screen.getByText('async jobs')).toBeInTheDocument();
  });

  it('does not expose Agent console through runtime center for non-admin tenants', async () => {
    const user = userEvent.setup();
    authMock.state.me = { tenant: { tenantId: '2', tenantCode: 'channel', tenantType: 'ORGANIZATION' as const, tenantName: '组织租户', tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: '渠道同事', userType: 'INTERNAL' }, app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const };
    authMock.state.permissionsSet = new Set(['bi:dashboard:view', 'agent:run:read']);
    authMock.state.rolesSet = new Set();

    render(
      <MemoryRouter initialEntries={['/dashboard']}>
        <Routes>
          <Route element={<AdminLayout />}>
            <Route path="/dashboard" element={<div>dashboard content</div>} />
          </Route>
          <Route path="/platform/agents" element={<div>agent console</div>} />
        </Routes>
      </MemoryRouter>
    );

    expect(screen.queryByRole('button', { name: /运行中心/ })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /渠道同事/ }));
    expect(screen.queryByRole('menuitem', { name: /运行中心/ })).not.toBeInTheDocument();
    expect(screen.queryByText('agent console')).not.toBeInTheDocument();
  });

  it('opens the first allowed platform config page from the user menu for admin tenants', async () => {
    const user = userEvent.setup();
    authMock.state.permissionsSet = new Set(['bi:dashboard:view', 'iam:permission:*']);

    render(
      <MemoryRouter initialEntries={['/dashboard']}>
        <Routes>
          <Route element={<AdminLayout />}>
            <Route path="/dashboard" element={<div>dashboard content</div>} />
          </Route>
          <Route path="/platform/permissions" element={<div>permissions config</div>} />
        </Routes>
      </MemoryRouter>
    );

    await user.click(screen.getByRole('button', { name: /运营同事/ }));
    await user.click(await screen.findByRole('menuitem', { name: /平台配置/ }));
    expect(screen.getByText('permissions config')).toBeInTheDocument();
  });

  it('changes the current password from the current user menu', async () => {
    const user = userEvent.setup();

    render(
      <MemoryRouter initialEntries={['/dashboard']}>
        <Routes>
          <Route element={<AdminLayout />}>
            <Route path="/dashboard" element={<div>dashboard content</div>} />
          </Route>
        </Routes>
      </MemoryRouter>
    );

    await user.click(screen.getByRole('button', { name: /运营同事/ }));
    expect(await screen.findByRole('menuitem', { name: /账号安全/ })).toBeInTheDocument();
    await user.click(await screen.findByRole('menuitem', { name: /修改密码/ }));
    const dialog = await screen.findByRole('dialog', { name: '修改密码' });
    fireEvent.change(within(dialog).getByLabelText('当前密码'), {
      target: { value: 'OldSecret123!' }
    });
    fireEvent.change(within(dialog).getByLabelText('新密码'), {
      target: { value: 'NewSecret123!' }
    });
    fireEvent.change(within(dialog).getByLabelText('确认新密码'), {
      target: { value: 'NewSecret123!' }
    });
    await user.click(within(dialog).getByRole('button', { name: 'OK' }));

    await waitFor(() => {
      expect(authApiMock.changeOwnPassword).toHaveBeenCalledWith({
        currentPassword: 'OldSecret123!',
        newPassword: 'NewSecret123!'
      });
      expect(screen.queryByRole('dialog', { name: '修改密码' })).not.toBeInTheDocument();
    });
  });

  it('validates password confirmation before submitting from the current user menu', async () => {
    const user = userEvent.setup();

    render(
      <MemoryRouter initialEntries={['/dashboard']}>
        <Routes>
          <Route element={<AdminLayout />}>
            <Route path="/dashboard" element={<div>dashboard content</div>} />
          </Route>
        </Routes>
      </MemoryRouter>
    );

    await user.click(screen.getByRole('button', { name: /运营同事/ }));
    await user.click(await screen.findByRole('menuitem', { name: /修改密码/ }));
    const dialog = await screen.findByRole('dialog', { name: '修改密码' });
    fireEvent.change(within(dialog).getByLabelText('当前密码'), {
      target: { value: 'OldSecret123!' }
    });
    fireEvent.change(within(dialog).getByLabelText('新密码'), {
      target: { value: 'NewSecret123!' }
    });
    fireEvent.change(within(dialog).getByLabelText('确认新密码'), {
      target: { value: 'Different123!' }
    });
    await user.click(within(dialog).getByRole('button', { name: 'OK' }));

    expect(await within(dialog).findByText('两次输入的新密码不一致')).toBeInTheDocument();
    expect(authApiMock.changeOwnPassword).not.toHaveBeenCalled();
  });

  it('keeps the password dialog open when the backend rejects the current password', async () => {
    const user = userEvent.setup();
    authApiMock.changeOwnPassword.mockRejectedValueOnce(
      new ApiError('auth', 'invalid current password', 401, 'IAM_INVALID_CURRENT_PASSWORD')
    );

    render(
      <MemoryRouter initialEntries={['/dashboard']}>
        <Routes>
          <Route element={<AdminLayout />}>
            <Route path="/dashboard" element={<div>dashboard content</div>} />
          </Route>
        </Routes>
      </MemoryRouter>
    );

    await user.click(screen.getByRole('button', { name: /运营同事/ }));
    await user.click(await screen.findByRole('menuitem', { name: /修改密码/ }));
    const dialog = await screen.findByRole('dialog', { name: '修改密码' });
    fireEvent.change(within(dialog).getByLabelText('当前密码'), {
      target: { value: 'WrongSecret123!' }
    });
    fireEvent.change(within(dialog).getByLabelText('新密码'), {
      target: { value: 'NewSecret123!' }
    });
    fireEvent.change(within(dialog).getByLabelText('确认新密码'), {
      target: { value: 'NewSecret123!' }
    });
    await user.click(within(dialog).getByRole('button', { name: 'OK' }));

    expect(await within(dialog).findByText('当前密码不正确')).toBeInTheDocument();
    expect(screen.getByRole('dialog', { name: '修改密码' })).toBeInTheDocument();
  });
});

function menuItem(key: string, label: string, path: string, group: string) {
  return {
    key,
    label,
    path,
    group,
    icon: null,
    description: label
  };
}

function menuGroupLabel(item: unknown) {
  return (item as { label?: unknown }).label;
}
