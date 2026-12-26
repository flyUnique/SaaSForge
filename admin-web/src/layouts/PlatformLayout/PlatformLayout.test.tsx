import { renderWithDesign as render } from '../../../../packages/platform-console/src/test-support/renderWithDesign';
import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes, useNavigate } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { PlatformLayout } from './PlatformLayout';
import type { TenantContext } from '../../shared/api/authTypes';

const authMock = vi.hoisted(() => ({
  logout: vi.fn(),
  loadAvailableTenants: vi.fn(),
  switchTenant: vi.fn(),
  state: {
    me: { tenant: { tenantId: '1', tenantCode: 'admin', tenantType: 'ADMIN' as TenantContext['tenantType'], tenantName: 'Admin', tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: '运营同事', userType: 'INTERNAL' }, app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const },
    sessionVersion: 'session-1',
    availableTenants: [] as TenantContext[],
    permissionsSet: new Set<string>(['async-task:job:read']),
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

describe('PlatformLayout', () => {
  beforeEach(() => {
    authMock.logout.mockReset();
    authMock.loadAvailableTenants.mockReset().mockResolvedValue([]);
    authMock.state.me = { tenant: { tenantId: '1', tenantCode: 'admin', tenantType: 'ADMIN' as TenantContext['tenantType'], tenantName: 'Admin', tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: '运营同事', userType: 'INTERNAL' }, app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const };
    authMock.state.sessionVersion = 'session-1';
    authMock.state.availableTenants = [];
    authMock.state.permissionsSet = new Set<string>(['async-task:job:read']);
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

  it('keeps tenant retry accessible on narrow screens after a second interruption and returns focus for a single membership', async () => {
    const matchMedia = window.matchMedia;
    vi.spyOn(window, 'matchMedia').mockImplementation(query => ({ ...matchMedia(query), matches: query === '(max-width: 767px)' }));
    const only = [authMock.state.me.tenant];
    authMock.loadAvailableTenants.mockRejectedValueOnce(new Error('temporary'))
      .mockRejectedValueOnce(new Error('retry')).mockResolvedValueOnce(only);
    const layout = () => <MemoryRouter initialEntries={['/platform/async-jobs']}><Routes>
      <Route element={<PlatformLayout />}><Route path="/platform/*" element={<div>任务列表</div>} /></Route>
    </Routes></MemoryRouter>;
    const { rerender } = render(layout());
    const retry = await screen.findByRole('button', { name: '重试加载租户' });
    expect(await screen.findByText('租户列表加载失败')).toBeInTheDocument();
    retry.focus();
    await userEvent.keyboard('{Enter}');
    await waitFor(() => expect(authMock.loadAvailableTenants).toHaveBeenCalledTimes(2));
    expect(retry).toHaveAttribute('aria-busy', 'false');
    expect(retry).toHaveFocus();
    expect(screen.getAllByText('租户列表加载失败')).toHaveLength(1);
    authMock.state.availableTenants = only;
    await userEvent.keyboard('{Enter}');
    rerender(layout());
    await waitFor(() => expect(screen.getByRole('button', { name: /打开用户菜单/ })).toHaveFocus());
    expect(screen.queryByRole('button', { name: '重试加载租户' })).not.toBeInTheDocument();
    expect(screen.queryByRole('combobox', { name: '当前租户' })).not.toBeInTheDocument();
    expect(authMock.loadAvailableTenants).toHaveBeenCalledTimes(3);
    await waitFor(() => expect(screen.queryByText('租户列表加载失败')).not.toBeInTheDocument());
  });

  it('ignores a tenant-list error that arrives after an identity change', async () => {
    let fail!: (error: Error) => void;
    authMock.loadAvailableTenants.mockImplementationOnce(() => new Promise((_, reject) => { fail = reject; }));
    const layout = () => <MemoryRouter initialEntries={['/platform/async-jobs']}><Routes>
      <Route element={<PlatformLayout />}><Route path="/platform/*" element={<div>当前身份</div>} /></Route>
    </Routes></MemoryRouter>;
    const { rerender } = render(layout());
    await waitFor(() => expect(authMock.loadAvailableTenants).toHaveBeenCalledTimes(1));
    authMock.state.sessionVersion = 'new-session';
    authMock.state.availableTenants = [authMock.state.me.tenant];
    rerender(layout());
    await act(async () => { fail(new Error('old session')); });
    expect(screen.queryByText('租户列表加载失败')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '重试加载租户' })).not.toBeInTheDocument();
  });

  it('closes mobile navigation when its current entry is selected', async () => {
    const matchMedia = window.matchMedia;
    vi.spyOn(window, 'matchMedia').mockImplementation(query => ({
      ...matchMedia(query), matches: query === '(max-width: 767px)'
    }));
    authMock.state.permissionsSet = new Set(['im:conversation:read', 'im:channel:manage', 'im:diagnostic:read']);
    render(<MemoryRouter initialEntries={['/platform/im/operations']}><Routes>
      <Route element={<PlatformLayout />}><Route path="/platform/*" element={<div>当前工作区页面</div>} /></Route>
    </Routes></MemoryRouter>);
    expect(screen.getByRole('radio', { name: '会话运营' })).toBeChecked();
    const toggle = screen.getByRole('button', { name: '打开导航' });
    await userEvent.click(toggle);
    await userEvent.click(within(screen.getByRole('menu', { name: '平台导航' })).getByRole('menuitem', { name: /会话$/ }));
    expect(toggle).toHaveAttribute('aria-expanded', 'false');
    expect(screen.getByRole('radio', { name: '会话运营' })).toBeChecked();
    expect(screen.getByText('当前工作区页面')).toBeInTheDocument();
  });

  it('keeps business return and logout in the compact platform user menu', async () => {
    const matchMedia = window.matchMedia;
    vi.spyOn(window, 'matchMedia').mockImplementation(query => ({ ...matchMedia(query), matches: query === '(max-width: 767px)' }));
    authMock.state.permissionsSet = new Set(['async-task:job:read', 'bi:dashboard:view']);
    render(<MemoryRouter initialEntries={['/platform/async-jobs']}><Routes>
      <Route element={<PlatformLayout />}><Route path="/platform/async-jobs" element={<div>平台任务内容</div>} /></Route>
      <Route path="/dashboard" element={<div>业务首页内容</div>} />
      <Route path="/login" element={<div>已退出内容</div>} />
    </Routes></MemoryRouter>);
    expect(screen.queryByRole('button', { name: '返回业务后台' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '退出' })).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: /打开用户菜单：运营同事/ }));
    expect(screen.getByRole('menuitem', { name: '账号安全' })).toBeInTheDocument();
    expect(screen.getByRole('menuitem', { name: '修改密码' })).toBeInTheDocument();
    expect(screen.getByRole('menuitem', { name: '退出' })).toBeInTheDocument();
    await userEvent.click(screen.getByRole('menuitem', { name: '返回业务后台' }));
    expect(screen.getByText('业务首页内容')).toBeInTheDocument();
    expect(authMock.logout).not.toHaveBeenCalled();
  });

  it('finds a single message queue entry in mobile navigation when only one tab is authorized', async () => {
    const matchMedia = window.matchMedia;
    vi.spyOn(window, 'matchMedia').mockImplementation(query => ({
      ...matchMedia(query), matches: ['(max-width: 767px)', '(max-width: 1023px)'].includes(query)
    }));
    authMock.state.permissionsSet = new Set(['async-task:job:read', 'messaging:binding:read']);
    render(<MemoryRouter initialEntries={['/platform/async-jobs']}><Routes>
      <Route element={<PlatformLayout />}>
        <Route path="/platform/async-jobs" element={<div>当前任务页面</div>} />
        <Route path="/platform/messaging" element={<div>消息队列工作区</div>} />
      </Route>
    </Routes></MemoryRouter>);

    const toggle = screen.getByRole('button', { name: '打开导航' });
    await userEvent.click(toggle);
    await userEvent.type(screen.getByRole('textbox', { name: '搜索导航' }), '消息队列');
    const menu = within(screen.getByRole('menu', { name: '平台导航' }));
    expect(menu.queryByRole('menuitem', { name: /消息集群|发送目标|消费订阅/ })).not.toBeInTheDocument();
    await userEvent.click(menu.getByRole('menuitem', { name: /消息队列/ }));
    expect(screen.getByText('消息队列工作区')).toBeVisible();
    expect(toggle).toHaveAttribute('aria-expanded', 'false');
  });

  it('keeps grouped navigation operable when both phone and compact breakpoints match', async () => {
    const matchMedia = window.matchMedia;
    vi.spyOn(window, 'matchMedia').mockImplementation(query => ({
      ...matchMedia(query), matches: ['(max-width: 767px)', '(max-width: 1023px)'].includes(query)
    }));
    render(<MemoryRouter initialEntries={['/platform/async-jobs']}><Routes>
      <Route element={<PlatformLayout />}><Route path="/platform/async-jobs" element={<div>当前任务页面</div>} /></Route>
    </Routes></MemoryRouter>);
    await userEvent.click(screen.getByRole('button', { name: '打开导航' }));
    const menu = screen.getByRole('menu', { name: '平台导航' });
    const group = within(menu).getByRole('menuitem', { name: /流程与任务/ });
    await userEvent.click(group);
    await userEvent.click(group);
    expect(within(menu).getByRole('menuitem', { name: /任务中心/ })).toBeInTheDocument();
    await userEvent.click(within(menu).getByRole('menuitem', { name: /任务中心/ }));
    expect(screen.getByRole('button', { name: '打开导航' })).toHaveAttribute('aria-expanded', 'false');
  });

  it('opens authorized submenu entries from the compact desktop sidebar', async () => {
    const matchMedia = window.matchMedia;
    vi.spyOn(window, 'matchMedia').mockImplementation(query => ({
      ...matchMedia(query), matches: query === '(max-width: 1023px)'
    }));
    render(<MemoryRouter initialEntries={['/platform/async-jobs']}><Routes>
      <Route element={<PlatformLayout />}><Route path="/platform/async-jobs" element={<div>当前任务页面</div>} /></Route>
    </Routes></MemoryRouter>);
    expect(screen.getByRole('button', { name: '展开导航' })).toBeInTheDocument();
    const group = screen.getByRole('menuitem', { name: /流程与任务/ });
    await userEvent.hover(group);
    expect(await screen.findByRole('menuitem', { name: /任务中心/ })).toBeInTheDocument();
  });

  it('searches authorized entries in closed groups and restores the current group on clear', async () => {
    authMock.state.permissionsSet = new Set(['async-task:job:read', 'iam:permission:read']);
    render(<MemoryRouter initialEntries={['/platform/async-jobs']}><Routes>
      <Route element={<PlatformLayout />}><Route path="/platform/*" element={<div>平台页面</div>} /></Route>
    </Routes></MemoryRouter>);
    const search = screen.getByRole('textbox', { name: '搜索导航' });
    const menu = screen.getByRole('menu', { name: '平台导航' });
    await userEvent.type(search, '权限点');
    expect(within(menu).getByRole('menuitem', { name: /权限点/ })).toBeInTheDocument();
    expect(within(menu).queryByRole('menuitem', { name: /任务中心/ })).not.toBeInTheDocument();
    await userEvent.clear(search);
    expect(within(menu).getByRole('menuitem', { name: /任务中心/ })).toBeInTheDocument();
    expect(within(menu).queryByRole('menuitem', { name: /权限点/ })).not.toBeInTheDocument();
    await userEvent.type(search, '定时任务');
    expect(screen.getByRole('status')).toHaveTextContent('未找到匹配的页面');
    expect(within(menu).queryByRole('menuitem', { name: /定时任务/ })).not.toBeInTheDocument();
  });

  it('focuses main content after keyboard selection of the current desktop search result', async () => {
    render(<MemoryRouter initialEntries={['/platform/async-jobs']}><Routes>
      <Route element={<PlatformLayout />}><Route path="/platform/async-jobs" element={<div>当前任务页面</div>} /></Route>
    </Routes></MemoryRouter>);
    const search = screen.getByRole('textbox', { name: '搜索导航' });
    await userEvent.type(search, '任务中心');
    const result = screen.getByRole('menuitem', { name: /任务中心/ });
    result.focus();
    fireEvent.keyDown(result, { key: 'Enter', keyCode: 13 });
    expect(search).toHaveValue('');
    expect(screen.getByRole('main')).toHaveFocus();
  });

  it('renders all visible platform entries for admin tenants', async () => {
    authMock.state.permissionsSet = new Set([
      'scheduled-task:schedule:read',
      'scheduled-task:definition:read',
      'scheduled-task:trigger:read',
      'async-task:job:read',
      'iam:permission:*',
      'sample:object:read'
    ]);
    render(
      <MemoryRouter initialEntries={['/platform/scheduled-tasks']}>
        <Routes>
          <Route element={<PlatformLayout />}>
            <Route path="/platform/scheduled-tasks" element={<div>scheduled content</div>} />
          </Route>
        </Routes>
      </MemoryRouter>
    );
    expect(screen.getByText('控制台')).toBeInTheDocument();
    expect(screen.getByRole('menuitem', { name: /定时任务/ })).toBeInTheDocument();
    expect(screen.getByRole('menuitem', { name: /任务中心/ })).toBeInTheDocument();
    await userEvent.click(screen.getByRole('menuitem', { name: /系统管理/ }));
    expect(screen.getByRole('menuitem', { name: /权限点/ })).toBeInTheDocument();
    expect(screen.queryByRole('menuitem', { name: /客户信息管理/ })).not.toBeInTheDocument();
  });

  it('opens account security without leaving the platform layout', async () => {
    const user = userEvent.setup();
    authMock.state.permissionsSet = new Set(['async-task:job:read']);
    render(
      <MemoryRouter initialEntries={['/platform/async-jobs']}>
        <Routes>
          <Route element={<PlatformLayout />}>
            <Route path="/platform/async-jobs" element={<div>jobs</div>} />
            <Route path="/platform/account/security" element={<div>account security content</div>} />
          </Route>
          <Route path="/account/security" element={<div>business account security</div>} />
          <Route path="/dashboard" element={<div>business dashboard</div>} />
        </Routes>
      </MemoryRouter>
    );

    await user.click(screen.getByRole('button', { name: /运营同事/ }));
    await user.click(await screen.findByRole('menuitem', { name: /账号安全/ }));

    expect(screen.getByText('account security content')).toBeInTheDocument();
    expect(screen.getByText('控制台')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '返回业务后台' })).toBeInTheDocument();
    expect(screen.queryByText('business account security')).not.toBeInTheDocument();
    expect(screen.queryByText('business dashboard')).not.toBeInTheDocument();
  });

  it('opens a direct account-security link without requiring platform menu permissions', () => {
    authMock.state.permissionsSet = new Set();
    render(
      <MemoryRouter initialEntries={['/platform/account/security?tab=sessions#current']}>
        <Routes>
          <Route element={<PlatformLayout />}>
            <Route path="/platform/account/security" element={<h1>账号安全内容</h1>} />
          </Route>
        </Routes>
      </MemoryRouter>
    );
    expect(screen.getByRole('heading', { name: '账号安全内容' })).toBeInTheDocument();
  });

  it('returns to the first business page the current tenant can open', async () => {
    const user = userEvent.setup();
    authMock.state.permissionsSet = new Set([
      'scheduled-task:schedule:read',
      'async-task:job:read',
      'iam:permission:*',
      'bi:dashboard:view'
    ]);
    render(
      <MemoryRouter initialEntries={['/platform/async-jobs']}>
        <Routes>
          <Route element={<PlatformLayout />}>
            <Route path="/platform/async-jobs" element={<div>jobs</div>} />
          </Route>
          <Route path="/dashboard" element={<div>management dashboard</div>} />
        </Routes>
      </MemoryRouter>
    );
    await user.click(screen.getByRole('button', { name: '返回业务后台' }));
    expect(screen.getByText('management dashboard')).toBeInTheDocument();
  });

  it('shows the access explanation when the user opens a restricted page without a visible platform menu', async () => {
    authMock.state.permissionsSet = new Set(['sample:object:read']);
    authMock.state.rolesSet = new Set();
    render(
      <MemoryRouter initialEntries={['/platform/scheduled-tasks']}>
        <Routes>
          <Route element={<PlatformLayout />}>
            <Route path="/platform/scheduled-tasks" element={<div>scheduled content</div>} />
          </Route>
          <Route path="/forbidden" element={<div>无权访问页面</div>} />
        </Routes>
      </MemoryRouter>
    );
    expect(await screen.findByText('无权访问页面')).toBeInTheDocument();
    expect(screen.queryByText('scheduled content')).not.toBeInTheDocument();
  });

  it('renders runtime center pages for non-admin tenants', async () => {
    authMock.state.me = { tenant: { tenantId: '2', tenantCode: 'channel', tenantType: 'ORGANIZATION' as const, tenantName: '组织租户', tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: '渠道同事', userType: 'INTERNAL' }, app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const };
    authMock.state.permissionsSet = new Set([
      'async-task:job:read',
      'contract:instance:read',
      'external-automation:account:read',
      'bi:dashboard:view'
    ]);
    authMock.state.rolesSet = new Set();

    render(
      <MemoryRouter initialEntries={['/platform/async-jobs']}>
        <Routes>
          <Route element={<PlatformLayout />}>
            <Route path="/platform/async-jobs" element={<div>jobs runtime</div>} />
            <Route path="/platform/contracts/instances" element={<div>contract instances</div>} />
            <Route path="/platform/credentials" element={<div>external site accounts</div>} />
          </Route>
          <Route path="/dashboard" element={<div>management dashboard</div>} />
        </Routes>
      </MemoryRouter>
    );

    expect(screen.getByText('jobs runtime')).toBeInTheDocument();
    expect(screen.getByRole('menuitem', { name: /任务中心/ })).toBeInTheDocument();
    await userEvent.click(screen.getByRole('menuitem', { name: /通知与合同/ }));
    expect(screen.getByRole('menuitem', { name: /合同实例/ })).toBeInTheDocument();
    await userEvent.click(screen.getByRole('menuitem', { name: /运行与集成/ }));
    expect(screen.getByRole('menuitem', { name: /凭据与外部账号/ })).toBeInTheDocument();
    expect(screen.queryByRole('menuitem', { name: /通知投递记录/ })).not.toBeInTheDocument();
    expect(screen.queryByRole('menuitem', { name: /定时任务/ })).not.toBeInTheDocument();
    expect(screen.queryByRole('menuitem', { name: /权限点/ })).not.toBeInTheDocument();
    expect(screen.queryByText('平台配置')).not.toBeInTheDocument();
  });

  it('explains a direct platform-config visit from a non-admin tenant', async () => {
    authMock.state.me = { tenant: { tenantId: '2', tenantCode: 'channel', tenantType: 'ORGANIZATION' as const, tenantName: '组织租户', tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: '渠道同事', userType: 'INTERNAL' }, app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const };
    authMock.state.permissionsSet = new Set([
      'iam:permission:*',
      'async-task:job:read',
      'contract:instance:read',
      'bi:dashboard:view'
    ]);
    authMock.state.rolesSet = new Set();

    render(
      <MemoryRouter initialEntries={['/platform/permissions']}>
        <Routes>
          <Route element={<PlatformLayout />}>
            <Route path="/platform/permissions" element={<div>permissions config</div>} />
            <Route path="/platform/async-jobs" element={<div>jobs runtime</div>} />
            <Route path="/platform/contracts/instances" element={<div>contract instances</div>} />
          </Route>
          <Route path="/dashboard" element={<div>management dashboard</div>} />
          <Route path="/forbidden" element={<div>无权访问页面</div>} />
        </Routes>
      </MemoryRouter>
    );

    expect(await screen.findByText('无权访问页面')).toBeInTheDocument();
    expect(screen.queryByText('jobs runtime')).not.toBeInTheDocument();
    expect(screen.queryByText('permissions config')).not.toBeInTheDocument();
    expect(screen.queryByText('平台配置')).not.toBeInTheDocument();
  });

  it('asks auth to switch tenant without navigating away itself', async () => {
    const user = userEvent.setup();
    const channelTenant: TenantContext = { tenantId: '2', tenantCode: 'channel', tenantType: 'ORGANIZATION', tenantName: '组织租户', tenantVersion: '0' };
    authMock.state.permissionsSet = new Set(['bi:dataset:read', 'async-task:job:read']);
    authMock.state.availableTenants = [
      authMock.state.me.tenant,
      channelTenant
    ];
    authMock.switchTenant.mockResolvedValueOnce(undefined);

    render(
      <MemoryRouter initialEntries={['/platform/bi/datasets']}>
        <Routes>
          <Route element={<PlatformLayout />}>
            <Route path="/platform/bi/datasets" element={<div>bi datasets</div>} />
            <Route path="/platform/async-jobs" element={<div>async jobs</div>} />
          </Route>
          <Route path="/dashboard" element={<div>business dashboard</div>} />
        </Routes>
      </MemoryRouter>
    );

    expect(screen.getByText('bi datasets')).toBeInTheDocument();

    fireEvent.mouseDown(screen.getByRole('combobox', { name: '当前租户' }));
    await user.click(await screen.findByText('组织租户'));

    await waitFor(() => {
      expect(authMock.switchTenant).toHaveBeenCalledWith('2');
    });
    expect(screen.getByText('bi datasets')).toBeInTheDocument();
  });

  function MenuNavigationProbe() {
    const navigate = useNavigate();
    return <><button onClick={() => navigate('/platform/im/channels')}>跳至 IM 渠道</button><button onClick={() => navigate(-1)}>返回上一页</button></>;
  }

  it('returns from a nested studio to the Agent list through its only navigation entry', async () => {
    authMock.state.permissionsSet = new Set(['agent:definition:read']);
    render(<MemoryRouter initialEntries={['/platform/agents/1/studio']}>
      <Routes><Route element={<PlatformLayout />}>
        <Route path="/platform/agents/:id/studio" element={<div>正在编排</div>} />
        <Route path="/platform/agents" element={<div>定义与发布</div>} />
      </Route></Routes>
    </MemoryRouter>);
    expect(screen.getByText('正在编排')).toBeVisible();
    await userEvent.click(screen.getByRole('menuitem', { name: /Agent 管理/ }));
    expect(await screen.findByText('定义与发布')).toBeVisible();
  });

  it('uses the Agent directory as primary navigation without rendering duplicate page tabs', async () => {
    const user = userEvent.setup();
    authMock.state.permissionsSet = new Set(['im:conversation:read', 'im:channel:manage', 'im:diagnostic:read']);
    render(<MemoryRouter initialEntries={['/platform/im/operations']}><Routes><Route element={<PlatformLayout />}><Route path="/platform/*" element={<MenuNavigationProbe />} /></Route></Routes></MemoryRouter>);
    const sidebar = within(screen.getByRole('menu', { name: '平台导航' }));
    expect(sidebar.getAllByRole('menuitem')).toHaveLength(3);
    expect(sidebar.getByRole('menuitem', { name: /Agent 工作台/ })).toHaveAttribute('aria-expanded', 'true');
    expect(sidebar.getByRole('menuitem', { name: /会话$/ })).toHaveClass('ant-menu-item-selected');
    expect(sidebar.queryByRole('menuitem', { name: /Agent 管理/ })).not.toBeInTheDocument();
    expect(screen.queryByLabelText('Agent 功能')).not.toBeInTheDocument();
    expect(screen.getByRole('radio', { name: '会话运营' })).toBeChecked();
    await user.click(sidebar.getByRole('menuitem', { name: /会话$/ }));
    expect(screen.getByRole('radio', { name: '会话运营' })).toBeChecked();
    await user.click(sidebar.getByRole('menuitem', { name: /接入配置/ }));
    expect(sidebar.getByRole('menuitem', { name: /接入配置/ })).toHaveClass('ant-menu-item-selected');
    expect(screen.queryByRole('radio', { name: '会话运营' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '返回上一页' }));
    expect(screen.getByRole('radio', { name: '会话运营' })).toBeChecked();
    expect(screen.getAllByRole('button', { name: '返回上一页' })).toHaveLength(1);
    expect(sidebar.getByRole('menuitem', { name: /会话$/ })).toHaveClass('ant-menu-item-selected');
  });

  it('opens the first permitted workspace page without exposing admin tabs to ordinary tenants', async () => {
    authMock.state.me.tenant.tenantType = 'ORGANIZATION';
    authMock.state.permissionsSet = new Set(['async-task:job:read', 'im:channel:manage', 'agent:definition:read']);
    render(<MemoryRouter initialEntries={['/platform/async-jobs']}><Routes><Route element={<PlatformLayout />}><Route path="/platform/async-jobs" element={<div>jobs runtime</div>} /><Route path="/platform/im/channels" element={<div>channel content</div>} /></Route></Routes></MemoryRouter>);
    await userEvent.click(screen.getByRole('menuitem', { name: /Agent 工作台/ }));
    expect(screen.getByText('jobs runtime')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('menuitem', { name: /接入配置/ }));
    expect(screen.getByText('channel content')).toBeInTheDocument();
    expect(screen.queryByText('jobs runtime')).not.toBeInTheDocument();
    expect(screen.queryByLabelText('Agent 功能')).not.toBeInTheDocument();
    expect(screen.queryByRole('menuitem', { name: /Agent 管理/ })).not.toBeInTheDocument();
    expect(screen.queryByRole('menuitem', { name: /会话$/ })).not.toBeInTheDocument();
  });

  it('expands the group for a directly opened detail route and allows collapsing it', async () => {
    const user = userEvent.setup();
    authMock.state.permissionsSet = new Set(['workflow:run:runtime-read']);
    authMock.state.rolesSet = new Set();
    render(<MemoryRouter initialEntries={['/platform/workflow-runs/91/runtime']}><Routes><Route element={<PlatformLayout />}><Route path="/platform/*" element={<div>runtime detail</div>} /></Route></Routes></MemoryRouter>);
    const group = screen.getByRole('menuitem', { name: /流程与任务/ });
    expect(group).toHaveAttribute('aria-expanded', 'true');
    expect(screen.getByRole('menuitem', { name: /工作流运行/ })).toHaveClass('ant-menu-item-selected');
    await user.click(group);
    expect(group).toHaveAttribute('aria-expanded', 'false');
    expect(screen.getByText('runtime detail')).toBeInTheDocument();
    expect(screen.queryByRole('menuitem', { name: /Agent 工作台/ })).not.toBeInTheDocument();
  });

  it('opens and closes Agent directory without navigating or mounting another page', async () => {
    authMock.state.permissionsSet = new Set(['im:conversation:read', 'im:channel:manage', 'async-task:job:read']);
    render(<MemoryRouter initialEntries={['/platform/im']}><Routes><Route element={<PlatformLayout />}><Route path="/platform/*" element={<MenuNavigationProbe />} /></Route></Routes></MemoryRouter>);
    const user = userEvent.setup();
    const directory = screen.getByRole('menuitem', { name: /Agent 工作台/ });
    await user.click(directory);
    expect(directory).toHaveAttribute('aria-expanded', 'false');
    expect(screen.queryByLabelText('Agent 功能')).not.toBeInTheDocument();
    expect(screen.getByRole('region', { name: 'Agent 工作台' })).toBeInTheDocument();
    await user.click(directory);
    expect(directory).toHaveAttribute('aria-expanded', 'true');
    await user.click(screen.getByRole('menuitem', { name: /流程与任务/ }));
    expect(directory).toHaveAttribute('aria-expanded', 'false');
    await user.click(directory);
    expect(screen.getByRole('menuitem', { name: /流程与任务/ })).toHaveAttribute('aria-expanded', 'false');
    expect(screen.getAllByRole('button', { name: '返回上一页' })).toHaveLength(1);
  });

  it('does not retain empty groups or children when the session permissions change', async () => {
    authMock.state.permissionsSet = new Set(['im:conversation:read', 'im:channel:manage']);
    authMock.state.rolesSet = new Set();
    const tree = () => <MemoryRouter initialEntries={['/platform/im/channels']}><Routes><Route element={<PlatformLayout />}><Route path="/platform/*" element={<div>scoped content</div>} /></Route></Routes></MemoryRouter>;
    const view = render(tree());
    expect(screen.getByRole('menuitem', { name: /会话$/ })).toBeInTheDocument();
    authMock.state.sessionVersion = 'session-restricted';
    authMock.state.permissionsSet = new Set(['im:channel:manage']);
    view.rerender(tree());
    await waitFor(() => expect(screen.queryByRole('menuitem', { name: /会话$/ })).not.toBeInTheDocument());
    expect(screen.queryByRole('menuitem', { name: /IM 会话/ })).not.toBeInTheDocument();
    expect(screen.getByRole('menuitem', { name: /接入配置/ })).toBeInTheDocument();
  });
});
