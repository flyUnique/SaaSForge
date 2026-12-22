import { renderWithDesign as render } from '../../../../packages/platform-console/src/test-support/renderWithDesign';
import { cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { ApiError } from '../../shared/api/httpClient';
import { resolvePostLoginPath } from '../../features/auth/tenantSwitchLanding';
import { beginDingtalkLogin } from '../../features/auth/dingtalk/dingtalkLoginAttempt';
import { LoginPage } from './LoginPage';
import { fetchLoginProviders } from '../../shared/api/authApi';
vi.mock('../../features/auth/dingtalk/dingtalkLoginAttempt', () => ({ beginDingtalkLogin: vi.fn() }));
vi.mock('../../shared/api/authApi', () => ({ fetchLoginProviders: vi.fn().mockResolvedValue([]) }));

const authMock = vi.hoisted(() => ({
  login: vi.fn(),
  selectTenant: vi.fn(),
  cancelTenantSelection: vi.fn(),
  tenantSelection: null as null | {
    tenants: Array<{ tenantId: string; tenantName: string; tenantCode: string; tenantType: 'PLATFORM' | 'ORGANIZATION'; tenantVersion?: string }>;
  }
}));

vi.mock('../../features/auth/AuthProvider', () => ({
  useAuth: () => ({
    login: authMock.login,
    selectTenant: authMock.selectTenant,
    cancelTenantSelection: authMock.cancelTenantSelection,
    tenantSelection: authMock.tenantSelection
  })
}));

describe('LoginPage', () => {
  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
    vi.mocked(fetchLoginProviders).mockReset().mockResolvedValue([]);
    vi.mocked(beginDingtalkLogin).mockReset();
    authMock.tenantSelection = null;
  });

  it('recovers login methods without clearing credentials or submitting a login', async () => {
    vi.mocked(fetchLoginProviders).mockRejectedValueOnce(new Error('unavailable'))
      .mockResolvedValueOnce([{ code: 'dingtalk', displayName: '钉钉登录' }]);
    render(<MemoryRouter><LoginPage /></MemoryRouter>);
    fireEvent.change(screen.getByLabelText('账号'), { target: { value: 'demo' } });
    fireEvent.change(screen.getByLabelText('密码'), { target: { value: 'test-input' } });
    const retry = await screen.findByRole('button', { name: '重新加载登录方式' });
    expect(screen.getByText('其他登录方式加载失败')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '钉钉登录' })).toBeNull();
    await userEvent.click(retry);
    expect(await screen.findByRole('button', { name: '钉钉登录' })).toHaveFocus();
    expect(screen.queryByText('其他登录方式加载失败')).toBeNull();
    expect(screen.getByLabelText('账号')).toHaveValue('demo');
    expect(screen.getByLabelText('密码')).toHaveValue('test-input');
    expect(fetchLoginProviders).toHaveBeenCalledTimes(2);
    expect(beginDingtalkLogin).not.toHaveBeenCalled();
    expect(authMock.login).not.toHaveBeenCalled();
  });

  it('keeps password login available during a retry and respects a newer focus target', async () => {
    let complete!: (value: []) => void;
    vi.mocked(fetchLoginProviders).mockRejectedValueOnce(new Error('unavailable'))
      .mockImplementationOnce(() => new Promise<[]>(resolve => { complete = resolve; }));
    render(<MemoryRouter><LoginPage /></MemoryRouter>);
    const retry = await screen.findByRole('button', { name: '重新加载登录方式' });
    fireEvent.click(retry);
    fireEvent.click(retry);
    await waitFor(() => expect(fetchLoginProviders).toHaveBeenCalledTimes(2));
    expect(retry).toHaveAttribute('aria-busy', 'true');
    expect(retry).toHaveAccessibleName('重新加载登录方式');
    expect(screen.getByRole('button', { name: '登录' })).toBeEnabled();
    const password = screen.getByLabelText('密码');
    password.focus();
    complete([]);
    expect(await screen.findByText('当前仅支持账号密码登录')).toBeInTheDocument();
    expect(password).toHaveFocus();
    expect(screen.queryByRole('button', { name: '钉钉登录' })).toBeNull();
    expect(fetchLoginProviders).toHaveBeenCalledTimes(2);
  });

  it('offers a deliberate return to the account field if the provider list recovers empty', async () => {
    vi.mocked(fetchLoginProviders).mockRejectedValueOnce(new Error('offline'));
    render(<MemoryRouter><LoginPage /></MemoryRouter>);
    const retry = await screen.findByRole('button', { name: '重新加载登录方式' });
    expect(retry).toHaveAccessibleDescription('其他登录方式加载失败');
    await userEvent.click(retry);
    const back = await screen.findByRole('button', { name: '返回账号登录' });
    expect(back).toHaveFocus();
    await userEvent.click(back);
    expect(screen.getByLabelText('账号')).toHaveFocus();
    expect(authMock.login).not.toHaveBeenCalled();
  });

  it('marks only the scan button busy and refuses competing credential submissions', async () => {
    let fail!: (e: Error) => void;
    vi.mocked(fetchLoginProviders).mockResolvedValueOnce([{ code: 'dingtalk', displayName: '钉钉登录' }]);
    vi.mocked(beginDingtalkLogin).mockImplementationOnce(() => new Promise<string>((_, reject) => { fail = reject; }));
    render(<MemoryRouter><LoginPage /></MemoryRouter>);
    fireEvent.change(screen.getByLabelText('账号'), { target: { value: 'demo' } });
    fireEvent.change(screen.getByLabelText('密码'), { target: { value: 'test-input' } });
    const scan = await screen.findByRole('button', { name: '钉钉登录' });
    const submit = screen.getByRole('button', { name: '登录' });
    await userEvent.click(scan);
    fireEvent.click(scan);
    fireEvent.submit(screen.getByLabelText('账号').closest('form')!);
    await waitFor(() => expect(beginDingtalkLogin).toHaveBeenCalledTimes(1));
    expect(scan).toHaveAttribute('aria-busy', 'true');
    expect(scan).toHaveAccessibleName('钉钉登录');
    expect(submit).toBeDisabled();
    expect(submit).not.toHaveAttribute('aria-busy', 'true');
    fail(new Error('provider unavailable'));
    expect(await screen.findByText('扫码入口暂不可用，请重新发起登录')).toBeInTheDocument();
    expect(submit).toBeEnabled();
    expect(scan).toBeEnabled();
    expect(scan).toHaveFocus();
    expect(scan).toHaveAccessibleDescription('扫码入口暂不可用，请重新发起登录');
    expect(authMock.login).not.toHaveBeenCalled();
  });

  it('keeps failed credentials and a persistent error while preventing simultaneous submit', async () => {
    document.title = '无权访问';
    let reject!: (error: Error) => void;
    authMock.login.mockImplementation(() => new Promise((_, fail) => { reject = fail; }));
    render(<MemoryRouter><LoginPage /></MemoryRouter>);
    expect(document.title).toContain('登录');
    fireEvent.change(screen.getByLabelText('账号'), { target: { value: 'admin' } });
    fireEvent.change(screen.getByLabelText('密码'), { target: { value: 'wrong-password' } });
    const form = screen.getByLabelText('账号').closest('form')!;
    fireEvent.submit(form);
    fireEvent.submit(form);
    await waitFor(() => expect(authMock.login).toHaveBeenCalledTimes(1));
    reject(new Error('unsafe server detail'));
    expect(await screen.findByRole('alert')).toHaveTextContent('登录失败');
    expect(screen.getByLabelText('账号')).toHaveValue('admin');
    expect(screen.getByLabelText('密码')).toHaveValue('wrong-password');
    expect(screen.queryByText('unsafe server detail')).not.toBeInTheDocument();
  });

  it('explains an unregistered login origin without misreporting a password failure', async () => {
    authMock.login.mockRejectedValue(new ApiError('auth', 'Auth client origin is denied', 401, 'AUTH_CLIENT_ORIGIN_DENIED'));
    render(<MemoryRouter><LoginPage /></MemoryRouter>);
    fireEvent.change(screen.getByLabelText('账号'), { target: { value: 'admin' } });
    fireEvent.change(screen.getByLabelText('密码'), { target: { value: 'fixture-password' } });
    fireEvent.submit(screen.getByLabelText('账号').closest('form')!);
    expect(await screen.findByRole('alert')).toHaveTextContent('当前访问地址未登记为登录来源');
    expect(screen.queryByText('账号或密码不正确')).not.toBeInTheDocument();
    expect(screen.getByLabelText('密码')).toHaveValue('fixture-password');
  });

  it('lets the user cancel tenant selection and return to credentials', async () => {
    authMock.tenantSelection = { tenants: [] };
    render(<MemoryRouter><LoginPage /></MemoryRouter>);
    await userEvent.click(screen.getByRole('button', { name: '返回登录' }));
    expect(authMock.cancelTenantSelection).toHaveBeenCalledOnce();
  });

  it('submits only account and password without asking for tenant input', async () => {
    authMock.login.mockResolvedValue(authenticatedLoginResult(adminAuthMe()));
    const user = userEvent.setup();

    render(
      <MemoryRouter>
        <LoginPage />
      </MemoryRouter>
    );

    expect(screen.queryByLabelText('租户')).not.toBeInTheDocument();

    await user.type(screen.getByLabelText('账号'), 'admin');
    await user.type(screen.getByLabelText('密码'), 'Admin@123456');
    await user.click(screen.getByRole('button', { name: /登\s*录/ }));

    await waitFor(() => {
      expect(authMock.login).toHaveBeenCalledWith({
        account: 'admin',
        password: 'Admin@123456'
      });
    });
  });

  it('sets browser autocomplete hints for credential fields', () => {
    render(<MemoryRouter><LoginPage /></MemoryRouter>);

    expect(screen.getByLabelText('账号')).toHaveAttribute('autocomplete', 'username');
    expect(screen.getByLabelText('密码')).toHaveAttribute('autocomplete', 'current-password');
  });

  it('waits for confirmation and retries the same tenant after a temporary failure', async () => {
    authMock.tenantSelection = {
      tenants: [{ tenantId: '2', tenantCode: 'two', tenantType: 'ORGANIZATION', tenantName: '租户二' }]
    };
    authMock.selectTenant.mockRejectedValueOnce(new ApiError('server', '暂时不可用', 503)).mockResolvedValueOnce(externalAuthMe());
    const user = userEvent.setup();
    render(<MemoryRouter><LoginPage /></MemoryRouter>);
    expect(screen.getByRole('button', { name: /进入租户/ })).toBeDisabled();
    await chooseTenant(user, '租户二');
    expect(await screen.findByRole('alert')).toHaveTextContent('重试');
    const retry = screen.getByRole('button', { name: /重试.*租户二/ });
    fireEvent.click(retry);
    fireEvent.click(retry);
    await waitFor(() => expect(authMock.selectTenant.mock.calls).toEqual([['2'], ['2']]));
  });

  it('guides back to sign-in after an expired tenant selection', async () => {
    authMock.tenantSelection = {
      tenants: [{ tenantId: '2', tenantCode: 'two', tenantType: 'ORGANIZATION', tenantName: '租户二' }]
    };
    authMock.selectTenant.mockRejectedValueOnce(new ApiError('auth', 'expired', 401));
    const user = userEvent.setup();
    render(<MemoryRouter><LoginPage /></MemoryRouter>);
    await chooseTenant(user, '租户二');
    expect(await screen.findByRole('alert')).toHaveTextContent('重新登录');
    expect(screen.getByRole('button', { name: /进入租户/ })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: '返回登录' }));
    expect(authMock.cancelTenantSelection).toHaveBeenCalledOnce();
  });

  it('asks for a tenant only after a multi-tenant login result', async () => {
    authMock.tenantSelection = {
      tenants: [
        { tenantId: '1', tenantCode: 'one', tenantType: 'PLATFORM', tenantName: '租户一', tenantVersion: '0' },
        { tenantId: '2', tenantCode: 'two', tenantType: 'ORGANIZATION', tenantName: '租户二', tenantVersion: '0' }
      ]
    };
    authMock.selectTenant.mockResolvedValue(externalAuthMe());
    const user = userEvent.setup();

    render(<MemoryRouter><LoginPage /></MemoryRouter>);

    expect(screen.getByLabelText('账号')).toBeInTheDocument();
    const dialog = screen.getByRole('dialog', { name: '选择本次登录租户' });
    expect(within(dialog).getByText('仅本次会话生效，不记住默认租户。')).toBeInTheDocument();
    await chooseTenant(user, '租户二');
    await waitFor(() => expect(authMock.selectTenant).toHaveBeenCalledWith('2'));
  });

  it('filters tenant options by name or code in the selection dropdown', async () => {
    authMock.tenantSelection = {
      tenants: [
        { tenantId: '1', tenantCode: 'one', tenantType: 'PLATFORM', tenantName: '租户一', tenantVersion: '0' },
        { tenantId: '2', tenantCode: 'two', tenantType: 'ORGANIZATION', tenantName: '租户二', tenantVersion: '0' }
      ]
    };
    const user = userEvent.setup();

    render(<MemoryRouter><LoginPage /></MemoryRouter>);

    const dialog = screen.getByRole('dialog', { name: '选择本次登录租户' });
    await user.click(within(dialog).getByRole('combobox', { name: '选择租户' }));
    await user.type(within(dialog).getByRole('combobox', { name: '选择租户' }), 'two');

    await waitFor(() => {
      expect(visibleTenantOption('租户二')).toBeTruthy();
      expect(visibleTenantOption('租户一')).toBeUndefined();
    });
  });

  it('restores an authorized detail link after password login', async () => {
    authMock.login.mockResolvedValue(authenticatedLoginResult(externalAuthMe({ permissions: ['workflow:run:runtime-read'] })));
    render(
      <MemoryRouter initialEntries={[{ pathname: '/login', state: { from: '/platform/workflow-runs/72/runtime?view=history#events' } }]}>
        <Routes>
          <Route path="/login" element={<LoginPage />} />
          <Route path="/platform/workflow-runs" element={<LocationProbe />} />
          <Route path="/platform/workflow-runs/:runId/runtime" element={<LocationProbe />} />
        </Routes>
      </MemoryRouter>
    );

    fireEvent.change(screen.getByLabelText('账号'), { target: { value: 'operator' } });
    fireEvent.change(screen.getByLabelText('密码'), { target: { value: 'fixture-password' } });
    fireEvent.submit(screen.getByLabelText('账号').closest('form')!);

    expect(await screen.findByLabelText('当前地址')).toHaveTextContent('/platform/workflow-runs/72/runtime?view=history#events');
  });

  it('uses the selected tenant permissions before restoring the original link', async () => {
    authMock.tenantSelection = {
      tenants: [{ tenantId: '2', tenantCode: 'channel', tenantType: 'ORGANIZATION', tenantName: '组织租户' }]
    };
    authMock.selectTenant.mockResolvedValue(externalAuthMe());
    render(
      <MemoryRouter initialEntries={[{ pathname: '/login', state: { from: '/platform/async-jobs?status=FAILED#jobs' } }]}>
        <Routes>
          <Route path="/login" element={<LoginPage />} />
          <Route path="/platform/async-jobs" element={<LocationProbe />} />
        </Routes>
      </MemoryRouter>
    );

    await chooseTenant(userEvent.setup(), '组织租户');

    expect(await screen.findByLabelText('当前地址')).toHaveTextContent('/platform/async-jobs?status=FAILED#jobs');
  });

  it('redirects an external user to an authorized runtime page', async () => {
    authMock.login.mockResolvedValue(authenticatedLoginResult(externalAuthMe()));
    const user = userEvent.setup();

    render(
      <MemoryRouter initialEntries={['/login']}>
        <Routes>
          <Route path="/login" element={<LoginPage />} />
          <Route path="/dashboard" element={<div>dashboard route</div>} />
          <Route path="/platform/async-jobs" element={<div>runtime route</div>} />
        </Routes>
      </MemoryRouter>
    );

    await user.type(screen.getByLabelText('账号'), 'channel');
    await user.type(screen.getByLabelText('密码'), 'Channel@123456');
    await user.click(screen.getByRole('button', { name: /登\s*录/ }));

    expect(await screen.findByText('runtime route')).toBeInTheDocument();
    expect(screen.queryByText('dashboard route')).not.toBeInTheDocument();
  });

  it('redirects tenant-selected channel users to the channel workbench fallback', async () => {
    authMock.tenantSelection = {
      tenants: [
        { tenantId: '2', tenantCode: 'channel', tenantType: 'ORGANIZATION', tenantName: '组织租户', tenantVersion: '0' }
      ]
    };
    authMock.selectTenant.mockResolvedValue(externalAuthMe());
    const user = userEvent.setup();

    render(
      <MemoryRouter initialEntries={['/login']}>
        <Routes>
          <Route path="/login" element={<LoginPage />} />
          <Route path="/dashboard" element={<div>dashboard route</div>} />
          <Route path="/platform/async-jobs" element={<div>runtime route</div>} />
        </Routes>
      </MemoryRouter>
    );

    await chooseTenant(user, '组织租户');

    expect(await screen.findByText('runtime route')).toBeInTheDocument();
    expect(screen.queryByText('dashboard route')).not.toBeInTheDocument();
  });

  it('redirects an ops-only user to the first allowed platform page after login', async () => {
    authMock.login.mockResolvedValue(authenticatedLoginResult(opsOnlyAuthMe()));
    const user = userEvent.setup();

    render(
      <MemoryRouter initialEntries={['/login']}>
        <Routes>
          <Route path="/login" element={<LoginPage />} />
          <Route path="/forbidden" element={<div>forbidden route</div>} />
          <Route path="/platform/scheduled-tasks" element={<div>scheduled tasks route</div>} />
        </Routes>
      </MemoryRouter>
    );

    await user.type(screen.getByLabelText('账号'), 'ops');
    await user.type(screen.getByLabelText('密码'), 'Ops@123456');
    await user.click(screen.getByRole('button', { name: /登\s*录/ }));

    expect(await screen.findByText('scheduled tasks route')).toBeInTheDocument();
    expect(screen.queryByText('forbidden route')).not.toBeInTheDocument();
  });

  it('resolves post-login path to the first platform page for ops-only users', () => {
    expect(resolvePostLoginPath(authMe({
      tenantType: 'ADMIN',
      roles: [],
      permissions: scheduledTaskReadPermissions()
    }))).toBe('/platform/scheduled-tasks');
  });

  it('resolves external users by authorized menu order', () => {
    expect(resolvePostLoginPath(externalAuthMe({
      permissions: ['async-task:job:read']
    }))).toBe('/platform/async-jobs');
  });

  it.each([
    'https://other.example/platform/async-jobs',
    '//other.example/platform/async-jobs',
    '/\\other.example/platform/async-jobs',
    '/platform/../../login',
    '/login/dingtalk/callback',
    '/platform/unknown',
    '/PLATFORM/REPORTS/sales/viewer/?run=1',
    '/platform/tenants',
    '/dashboard/sales'
  ])('falls back to an authorized page for an unusable return target %s', (from) => {
    expect(resolvePostLoginPath(externalAuthMe(), from)).toBe('/platform/async-jobs');
  });

  it('rejects a report viewer in the wrong tenant type even when the user has its permission', () => {
    expect(resolvePostLoginPath(externalAuthMe({ permissions: ['async-task:job:read', 'report:snapshot:view'] }),
      '/platform/reports/sales/viewer?run=1')).toBe('/platform/async-jobs');
  });

  it('restores Studio only with definition read permission', () => {
    const studio = '/platform/agents/702/studio?tab=preview#latest';
    expect(resolvePostLoginPath(authMe({ tenantType: 'ADMIN', roles: [], permissions: ['agent:run:read'] }), studio))
      .toBe('/platform/agents');
    expect(resolvePostLoginPath(authMe({ tenantType: 'ADMIN', roles: [], permissions: ['agent:definition:read'] }), studio))
      .toBe(studio);
  });

  it('resolves users without readable menus to forbidden', () => {
    expect(resolvePostLoginPath(authMe({
      tenantType: 'PLATFORM',
      roles: [],
      permissions: []
    }))).toBe('/forbidden');
  });
});

function LocationProbe() {
  const { pathname, search, hash } = useLocation();
  return <output aria-label="当前地址">{pathname}{search}{hash}</output>;
}

async function chooseTenant(user: ReturnType<typeof userEvent.setup>, tenantName: string) {
  const dialog = await screen.findByRole('dialog', { name: '选择本次登录租户' });
  await user.click(within(dialog).getByRole('combobox', { name: '选择租户' }));
  const option = await waitFor(() => {
    const found = visibleTenantOption(tenantName);
    expect(found).toBeTruthy();
    return found as HTMLElement;
  });
  await user.click(option);
  expect(authMock.selectTenant).not.toHaveBeenCalled();
  await user.click(within(dialog).getByRole('button', { name: /进入租户/ }));
}

function visibleTenantOption(tenantName: string) {
  return Array.from(document.querySelectorAll<HTMLElement>(
    '.ant-select-dropdown:not(.ant-select-dropdown-hidden) .ant-select-item-option'
  )).find((element) => element.textContent?.includes(tenantName));
}

function authenticatedLoginResult(me = adminAuthMe()) {
  return {
    status: 'AUTHENTICATED' as const,
    session: { accessToken: 'token', accessTokenExpiresAt: '2099-07-09T10:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' },
    me
  };
}

function adminAuthMe() {
  return authMe({
    roles: ['SUPER_ADMIN'],
    permissions: ['*']
  });
}

function externalAuthMe({
  permissions = ['async-task:job:read']
}: {
  permissions?: string[];
} = {}) {
  return authMe({
    tenantType: 'ORGANIZATION',
    roles: [],
    permissions
  });
}

function opsOnlyAuthMe() {
  return authMe({
    tenantType: 'ADMIN',
    roles: [],
    permissions: scheduledTaskReadPermissions()
  });
}

function scheduledTaskReadPermissions() {
  return [
    'scheduled-task:schedule:read',
    'scheduled-task:definition:read',
    'scheduled-task:trigger:read',
  ];
}

function authMe({
  tenantType = 'PLATFORM',
  roles,
  permissions
}: {
  tenantType?: 'PLATFORM' | 'ORGANIZATION' | 'ADMIN';
  roles: string[];
  permissions: string[];
}) {
  return { dataScopes: [], tenant: { tenantId: tenantType === 'ORGANIZATION' ? '2' : '1', tenantCode: tenantType === 'ORGANIZATION' ? 'organization' : 'admin', tenantType, tenantName: tenantType === 'ORGANIZATION' ? '组织租户' : '内置租户', tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1001', displayName: 'Test User', userType: (tenantType === 'ORGANIZATION' ? 'EXTERNAL' : 'INTERNAL') as 'EXTERNAL' | 'INTERNAL' }, roleCodes: roles, permissionCodes: permissions, app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const };
}

it('advertises the registered DingTalk provider while preserving password login', async () => {
  vi.mocked(fetchLoginProviders).mockResolvedValueOnce([{ code: 'dingtalk', displayName: '钉钉登录' }]);
  render(<MemoryRouter><LoginPage /></MemoryRouter>);
  expect(await screen.findByRole('button', { name: '钉钉登录' })).toBeInTheDocument();
  expect(screen.getByLabelText('密码')).toBeInTheDocument();
});
