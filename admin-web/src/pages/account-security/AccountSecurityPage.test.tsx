import { renderWithDesign as render } from '../../../../packages/platform-console/src/test-support/renderWithDesign';
import { act, cleanup, fireEvent, screen, waitFor, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { ApiError } from '../../shared/api/httpClient';
import { AccountSecurityPage } from './AccountSecurityPage';

const iamApiMock = vi.hoisted(() => ({
  createApiKey: vi.fn(),
  disableApiKey: vi.fn(),
  enableApiKey: vi.fn(),
  listApiKeys: vi.fn(),
  listPermissions: vi.fn(),
  resetApiKey: vi.fn(),
  revokeApiKey: vi.fn(),
  updateApiKey: vi.fn()
}));

const authMock = vi.hoisted(() => ({
  me: undefined as unknown,
  sessionVersion: 'one',
  refreshMe: vi.fn()
}));

vi.mock('@saasforge/platform-console/api/iamApi', () => iamApiMock);

vi.mock('../../features/auth/AuthProvider', () => ({
  useAuth: () => ({
    me: authMock.me,
    sessionVersion: authMock.sessionVersion,
    refreshMe: authMock.refreshMe
  })
}));

const authMe = { tenant: {
    tenantName: '平台租户'
  }, principal: { principalType: 'SYS_USER' as const, principalId: '1001', displayName: '运营同事', userType: 'INTERNAL' }, permissionCodes: [
    'iam:api-key:self-read',
    'iam:api-key:self-create',
    'iam:api-key:self-update',
    'iam:api-key:self-reset',
    'iam:api-key:self-revoke',
    'records:item:read',
    'records:item:update',
    'workflow:task:read',
    'audit:operation-log:read',
    'governance:approval:*',
    'governance:template:publish',
    'external-automation:account:*'
  ], app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, roleCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const };

const apiKey = {
  tenantId: '1',
  apiKeyId: '9001',
  userId: '1001',
  keyName: 'External sync',
  keyPrefix: 'lex_key_chan',
  keyLast4: 'once',
  keyType: 'NO_EXPIRY' as const,
  scenarioCode: 'EXTERNAL_SYNC',
  noExpiryReason: '长期渠道同步',
  status: 'ACTIVE' as const,
  permissionCodes: ['records:item:read'],
  allowedIpCidrs: ['203.0.113.0/24'],
  lastUsedAt: '2026-07-22T12:00:00Z',
  lastUsedIp: '203.0.113.9',
  failureCount: 0,
  resetCount: 1,
  createdAt: '2026-07-21T00:00:00Z',
  updatedAt: '2026-07-22T12:00:00Z'
};

const permissions = [
  {
    tenantId: '1',
    permissionId: 'permission-order-read',
    permissionCode: 'records:item:read',
    permissionName: '查看记录',
    permissionType: 'API' as const,
    resourceCode: 'records:item',
    actionCode: 'read',
    status: 'ACTIVE' as const,
    apiKeyEnabled: true,
    apiKeyRiskLevel: 'LOW' as const,
    createdAt: '2026-07-20T00:00:00Z',
    updatedAt: '2026-07-20T00:00:00Z'
  },
  {
    tenantId: '1',
    permissionId: 'permission-workflow-task-read',
    permissionCode: 'workflow:task:read',
    permissionName: '查看流程任务',
    permissionType: 'API' as const,
    resourceCode: 'workflow:task',
    actionCode: 'read',
    status: 'ACTIVE' as const,
    apiKeyEnabled: true,
    apiKeyRiskLevel: 'LOW' as const,
    createdAt: '2026-07-20T00:00:00Z',
    updatedAt: '2026-07-20T00:00:00Z'
  },
  {
    tenantId: '1',
    permissionId: 'permission-order-update',
    permissionCode: 'records:item:update',
    permissionName: '编辑记录',
    permissionType: 'API' as const,
    resourceCode: 'records:item',
    actionCode: 'update',
    status: 'ACTIVE' as const,
    apiKeyEnabled: true,
    apiKeyRiskLevel: 'MEDIUM' as const,
    createdAt: '2026-07-20T00:00:00Z',
    updatedAt: '2026-07-20T00:00:00Z'
  },
  {
    tenantId: '1',
    permissionId: 'permission-audit-read',
    permissionCode: 'audit:operation-log:read',
    permissionName: '查看操作日志',
    permissionType: 'API' as const,
    resourceCode: 'audit:operation-log',
    actionCode: 'read',
    status: 'ACTIVE' as const,
    apiKeyEnabled: true,
    apiKeyRiskLevel: 'LOW' as const,
    createdAt: '2026-07-20T00:00:00Z',
    updatedAt: '2026-07-20T00:00:00Z'
  },
  {
    tenantId: '1',
    permissionId: 'permission-billing-payment-confirmation-all',
    permissionCode: 'governance:approval:*',
    permissionName: '账单 / 回单确认全部权限',
    permissionType: 'MENU' as const,
    resourceCode: 'governance:approval',
    actionCode: '*',
    status: 'ACTIVE' as const,
    apiKeyEnabled: true,
    apiKeyRiskLevel: 'MEDIUM' as const,
    createdAt: '2026-07-20T00:00:00Z',
    updatedAt: '2026-07-20T00:00:00Z'
  },
  {
    tenantId: '1',
    permissionId: 'permission-billing-payment-confirmation-confirm',
    permissionCode: 'governance:approval:confirm',
    permissionName: '确认审核',
    permissionType: 'API' as const,
    resourceCode: 'governance:approval',
    actionCode: 'confirm',
    status: 'ACTIVE' as const,
    apiKeyEnabled: true,
    apiKeyRiskLevel: 'MEDIUM' as const,
    createdAt: '2026-07-20T00:00:00Z',
    updatedAt: '2026-07-20T00:00:00Z'
  },
  {
    tenantId: '1',
    permissionId: 'permission-billing-payment-confirmation-read',
    permissionCode: 'governance:approval:read',
    permissionName: '查看审核',
    permissionType: 'API' as const,
    resourceCode: 'governance:approval',
    actionCode: 'read',
    status: 'ACTIVE' as const,
    apiKeyEnabled: true,
    apiKeyRiskLevel: 'LOW' as const,
    createdAt: '2026-07-20T00:00:00Z',
    updatedAt: '2026-07-20T00:00:00Z'
  },
  {
    tenantId: '1',
    permissionId: 'permission-external-automation-account-all',
    permissionCode: 'external-automation:account:*',
    permissionName: '外部站点账号全部权限',
    permissionType: 'MENU' as const,
    resourceCode: 'external-automation:account',
    actionCode: '*',
    status: 'ACTIVE' as const,
    apiKeyEnabled: false,
    apiKeyRiskLevel: 'FORBIDDEN' as const,
    createdAt: '2026-07-20T00:00:00Z',
    updatedAt: '2026-07-20T00:00:00Z'
  },
  {
    tenantId: '1',
    permissionId: 'permission-not-current-user',
    permissionCode: 'directory:subject:read',
    permissionName: '查看外部对象',
    permissionType: 'API' as const,
    resourceCode: 'directory:subject',
    actionCode: 'read',
    status: 'ACTIVE' as const,
    apiKeyEnabled: true,
    apiKeyRiskLevel: 'LOW' as const,
    createdAt: '2026-07-20T00:00:00Z',
    updatedAt: '2026-07-20T00:00:00Z'
  }
];

const configurationPublishPermission = {
  tenantId: '1',
  permissionId: 'permission-billing-coupon-publish',
  permissionCode: 'governance:template:publish',
  permissionName: '发布配置',
  permissionType: 'API' as const,
  resourceCode: 'governance:template',
  actionCode: 'publish',
  status: 'ACTIVE' as const,
  apiKeyEnabled: true,
  apiKeyRiskLevel: 'LOW' as const,
  createdAt: '2026-07-20T00:00:00Z',
  updatedAt: '2026-07-20T00:00:00Z'
};

describe('AccountSecurityPage', () => {
  it('separates failed, empty and successful key reads, including a later refresh failure', async () => {
    iamApiMock.listApiKeys.mockRejectedValueOnce(new Error('offline')).mockResolvedValueOnce([])
      .mockResolvedValueOnce([apiKey]).mockRejectedValueOnce(new ApiError('permission', 'denied', 403));
    render(<AccountSecurityPage />);
    const error = await screen.findByRole('alert');
    expect(error).toHaveTextContent('API Key 加载失败');
    expect(screen.queryByText('当前账号暂无 API Key')).not.toBeInTheDocument();
    await userEvent.click(within(error).getByRole('button', { name: /重\s*试/ }));
    expect(await screen.findByText('当前账号暂无 API Key')).toBeVisible();
    await userEvent.click(screen.getByRole('button', { name: '刷新 API Key' }));
    expect(await screen.findByText('External sync')).toBeVisible();
    await userEvent.click(screen.getByRole('button', { name: '刷新 API Key' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('无权');
    expect(screen.queryByRole('button', { name: '重置 External sync' })).not.toBeInTheDocument();
    expect(screen.queryByText('当前账号暂无 API Key')).not.toBeInTheDocument();
  });

  it.each([320, 390, 768])('keeps key names, masked IDs and keyboard actions together at width %s', async width => {
    const original = window.innerWidth;
    Object.defineProperty(window, 'innerWidth', { value: width, configurable: true });
    try {
      iamApiMock.listApiKeys.mockResolvedValueOnce([apiKey, { ...apiKey, apiKeyId: '9002', keyLast4: 'two2', status: 'DISABLED' }]);
      render(<AccountSecurityPage />);
      const target = await screen.findByRole('button', { name: /更多操作.*External sync.*two2/ });
      expect(await screen.findAllByText('External sync')).toHaveLength(2);
      expect(screen.getByText(/lex_key_chan.*once/)).toBeVisible();
      expect(screen.getByText('已启用')).toBeVisible();
      expect(screen.getByText('已停用')).toBeVisible();
      target.focus();
      await userEvent.keyboard('{Enter}');
      await userEvent.click(await screen.findByRole('menuitem', { name: /重置/ }));
      const dialog = await screen.findByRole('dialog', { name: '重置 API Key“External sync”？' });
      expect(dialog).toHaveTextContent('two2');
      await userEvent.click(within(dialog).getByRole('button', { name: /取\s*消/ }));
      expect(iamApiMock.resetApiKey).not.toHaveBeenCalled();
    } finally {
      Object.defineProperty(window, 'innerWidth', { value: original, configurable: true });
    }
  });

  beforeEach(() => {
    authMock.me = authMe;
    authMock.sessionVersion = 'one';
    authMock.refreshMe.mockResolvedValue(authMe);
    iamApiMock.listApiKeys.mockResolvedValue([apiKey]);
    iamApiMock.listPermissions.mockResolvedValue(permissions);
    iamApiMock.createApiKey.mockResolvedValue({
      rawApiKey: 'lex_key_raw_once',
      apiKey: { ...apiKey, apiKeyId: '9002', keyName: 'Report pull' }
    });
    iamApiMock.resetApiKey.mockResolvedValue({
      rawApiKey: 'lex_key_reset_once',
      apiKey
    });
    iamApiMock.disableApiKey.mockResolvedValue(undefined);
    iamApiMock.enableApiKey.mockResolvedValue(undefined);
    iamApiMock.revokeApiKey.mockResolvedValue(undefined);
    iamApiMock.updateApiKey.mockResolvedValue(apiKey);
  });

  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
    vi.unstubAllGlobals();
  });

  it('does not load or render API keys without self-read permission', async () => {
    authMock.me = {
      ...authMe,
      permissionCodes: []
    };

    render(<AccountSecurityPage />);

    expect(await screen.findByRole('heading', { name: '账号安全' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '新建 API Key' })).not.toBeInTheDocument();
    expect(screen.queryByText('API Key')).not.toBeInTheDocument();
    await waitFor(() => {
      expect(iamApiMock.listApiKeys).not.toHaveBeenCalled();
    });
  });

  it('shows create without loading or rendering API keys when only self-create is granted', async () => {
    authMock.me = {
      ...authMe,
      permissionCodes: ['iam:api-key:self-create']
    };

    render(<AccountSecurityPage />);

    expect(await screen.findByRole('button', { name: '新建 API Key' })).toBeInTheDocument();
    expect(screen.queryByText('API Key')).not.toBeInTheDocument();
    await waitFor(() => {
      expect(iamApiMock.listApiKeys).not.toHaveBeenCalled();
    });
  });

  it('shows only the API key row actions granted to the current user', async () => {
    authMock.me = {
      ...authMe,
      permissionCodes: [
        'iam:api-key:self-read',
        'iam:api-key:self-reset'
      ]
    };

    render(<AccountSecurityPage />);

    expect(await screen.findByText('External sync')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '重置 External sync' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '新建 API Key' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '编辑 External sync' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '配置权限 External sync' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '停用 External sync' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '撤销 External sync' })).not.toBeInTheDocument();
  });

  it('uses self-update for editing, permission configuration, and enable or disable', async () => {
    authMock.me = {
      ...authMe,
      permissionCodes: [
        'iam:api-key:self-read',
        'iam:api-key:self-update'
      ]
    };

    render(<AccountSecurityPage />);

    expect(await screen.findByText('External sync')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '编辑 External sync' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '配置权限 External sync' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '停用 External sync' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '撤销 External sync' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '重置 External sync' })).not.toBeInTheDocument();
  });

  it('uses self-revoke only for revoking an API key', async () => {
    authMock.me = {
      ...authMe,
      permissionCodes: [
        'iam:api-key:self-read',
        'iam:api-key:self-revoke'
      ]
    };

    render(<AccountSecurityPage />);

    expect(await screen.findByText('External sync')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '撤销 External sync' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '编辑 External sync' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '配置权限 External sync' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '停用 External sync' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '重置 External sync' })).not.toBeInTheDocument();
  });

  it('lists current user API keys and creates a new key with one-time secret reveal', async () => {
    const user = userEvent.setup();

    render(<AccountSecurityPage />);

    expect(await screen.findByRole('heading', { name: '账号安全' })).toBeInTheDocument();
    expect(screen.getByText('运营同事')).toBeInTheDocument();
    expect(screen.getByText('External sync')).toBeInTheDocument();
    expect(screen.getByText('lex_key_chan...once')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '修改密码' })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '新建 API Key' }));
    const dialog = await screen.findByRole('dialog', { name: '新建 API Key' });
    fireEvent.change(within(dialog).getByLabelText('Key 名称'), {
      target: { value: 'Report pull' }
    });
    await user.click(within(dialog).getByLabelText('Key 类型'));
    await user.click(await screen.findByTitle('场景 Key'));
    fireEvent.change(within(dialog).getByLabelText('场景编码'), {
      target: { value: 'REPORT_PULL' }
    });
    expect(within(dialog).queryByLabelText('权限')).not.toBeInTheDocument();
    fireEvent.change(within(dialog).getByPlaceholderText('添加 IPv4 或 CIDR'), {
      target: { value: '203.0.113.0/24' }
    });
    await user.click(within(dialog).getByRole('button', { name: '添加 IP 白名单项' }));
    await user.click(within(dialog).getByRole('button', { name: 'OK' }));
    const permissionDialog = await screen.findByRole('dialog', { name: '配置 API Key 权限' });
    expect(await within(permissionDialog).findByText('records:item')).toBeInTheDocument();
    expect(within(permissionDialog).queryByText('查看外部对象')).not.toBeInTheDocument();
    await user.click(within(permissionDialog).getByLabelText('查看记录'));
    await user.click(within(permissionDialog).getByLabelText('查看流程任务'));
    await user.click(within(permissionDialog).getByRole('button', { name: 'OK' }));

    await waitFor(() => {
      expect(iamApiMock.createApiKey).toHaveBeenCalledWith({
        keyName: 'Report pull',
        keyType: 'SCENARIO',
        scenarioCode: 'REPORT_PULL',
        permissionCodes: ['records:item:read', 'workflow:task:read'],
        allowedIpCidrs: ['203.0.113.0/24']
      });
    });
    expect(await screen.findByDisplayValue('lex_key_raw_once')).toBeInTheDocument();
  });

  it('keeps API key permissions out of the list while preserving the permission action', async () => {
    render(<AccountSecurityPage />);

    expect(await screen.findByText('External sync')).toBeInTheDocument();
    expect(screen.queryByRole('columnheader', { name: '权限' })).not.toBeInTheDocument();
    expect(screen.queryByText('records:item:read')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '配置权限 External sync' })).toBeInTheDocument();
  });

  it('creates a short-term key with quick expiry presets instead of typed timestamps', async () => {
    const user = userEvent.setup();

    render(<AccountSecurityPage />);

    await screen.findByText('External sync');
    await user.click(screen.getByRole('button', { name: '新建 API Key' }));
    const dialog = await screen.findByRole('dialog', { name: '新建 API Key' });
    fireEvent.change(within(dialog).getByLabelText('Key 名称'), {
      target: { value: 'Temporary pull' }
    });

    expect(within(dialog).queryByPlaceholderText('2026-08-01T00:00:00Z')).not.toBeInTheDocument();
    await user.click(within(dialog).getByText('7 天'));
    const submittedAt = Date.now();
    await user.click(within(dialog).getByRole('button', { name: 'OK' }));
    const permissionDialog = await screen.findByRole('dialog', { name: '配置 API Key 权限' });
    await user.click(within(permissionDialog).getByLabelText('查看记录'));
    await user.click(within(permissionDialog).getByRole('button', { name: 'OK' }));

    await waitFor(() => {
      expect(iamApiMock.createApiKey).toHaveBeenCalled();
    });
    const payload = iamApiMock.createApiKey.mock.calls.at(-1)?.[0];
    expect(payload).toEqual(expect.objectContaining({
      keyName: 'Temporary pull',
      keyType: 'SHORT_TERM',
      permissionCodes: ['records:item:read'],
      allowedIpCidrs: []
    }));
    const expiresAt = Date.parse(payload.expiresAt);
    expect(expiresAt).toBeGreaterThanOrEqual(submittedAt + 6 * 24 * 60 * 60 * 1000);
    expect(expiresAt).toBeLessThanOrEqual(submittedAt + 8 * 24 * 60 * 60 * 1000);
  });

  it('requires selecting at least one current-user permission in the permission dialog before creating a key', async () => {
    const user = userEvent.setup();

    render(<AccountSecurityPage />);

    await screen.findByText('External sync');
    await user.click(screen.getByRole('button', { name: '新建 API Key' }));
    const dialog = await screen.findByRole('dialog', { name: '新建 API Key' });
    fireEvent.change(within(dialog).getByLabelText('Key 名称'), {
      target: { value: 'Temporary pull' }
    });
    await user.click(within(dialog).getByRole('button', { name: 'OK' }));
    const permissionDialog = await screen.findByRole('dialog', { name: '配置 API Key 权限' });
    await user.click(within(permissionDialog).getByRole('button', { name: 'OK' }));

    expect(await within(permissionDialog).findByText('请选择至少一个权限')).toBeInTheDocument();
    expect(iamApiMock.createApiKey).not.toHaveBeenCalled();
  });

  it('manages multiple IP allowlist entries as removable tags', async () => {
    const user = userEvent.setup();

    render(<AccountSecurityPage />);

    await screen.findByText('External sync');
    await user.click(screen.getByRole('button', { name: '新建 API Key' }));
    const dialog = await screen.findByRole('dialog', { name: '新建 API Key' });
    fireEvent.change(within(dialog).getByLabelText('Key 名称'), {
      target: { value: 'Temporary pull' }
    });

    const ipInput = within(dialog).getByPlaceholderText('添加 IPv4 或 CIDR');
    fireEvent.paste(ipInput, {
      clipboardData: {
        getData: () => '203.0.113.10\n203.0.113.0/24, 198.51.100.8'
      }
    });

    expect(within(dialog).getByText('203.0.113.10')).toBeInTheDocument();
    expect(within(dialog).getByText('203.0.113.0/24')).toBeInTheDocument();
    expect(within(dialog).getByText('198.51.100.8')).toBeInTheDocument();

    await user.click(within(dialog).getByRole('button', { name: '移除 203.0.113.0/24' }));
    await user.click(within(dialog).getByRole('button', { name: 'OK' }));
    const permissionDialog = await screen.findByRole('dialog', { name: '配置 API Key 权限' });
    await user.click(within(permissionDialog).getByLabelText('查看记录'));
    await user.click(within(permissionDialog).getByRole('button', { name: 'OK' }));

    await waitFor(() => {
      expect(iamApiMock.createApiKey).toHaveBeenCalled();
    });
    const payload = iamApiMock.createApiKey.mock.calls.at(-1)?.[0];
    expect(payload.allowedIpCidrs).toEqual(['203.0.113.10', '198.51.100.8']);
  });

  it('configures existing API key permissions from the row action', async () => {
    const user = userEvent.setup();

    render(<AccountSecurityPage />);

    await screen.findByText('External sync');
    await user.click(screen.getByRole('button', { name: '配置权限 External sync' }));
    const permissionDialog = await screen.findByRole('dialog', { name: '配置 API Key 权限' });

    expect(await within(permissionDialog).findByText('records:item')).toBeInTheDocument();
    expect(within(permissionDialog).getByLabelText('查看记录')).toBeChecked();
    await user.click(within(permissionDialog).getByLabelText('查看流程任务'));
    await user.click(within(permissionDialog).getByRole('button', { name: 'OK' }));

    await waitFor(() => {
      expect(iamApiMock.updateApiKey).toHaveBeenCalledWith('9001', {
        permissionCodes: ['records:item:read', 'workflow:task:read']
      });
    });
  });

  it('renders API key permissions as a hierarchical inline tree with parent toggles', async () => {
    const user = userEvent.setup();

    render(<AccountSecurityPage />);

    await screen.findByText('External sync');
    await user.click(screen.getByRole('button', { name: '配置权限 External sync' }));
    const permissionDialog = await screen.findByRole('dialog', { name: '配置 API Key 权限' });

    expect(await within(permissionDialog).findByLabelText('records 模块')).toBeInTheDocument();
    expect(within(permissionDialog).getByLabelText('records:item')).toBeInTheDocument();
    const permissionLabel = within(permissionDialog).getByTestId('api-key-permission-label-records:item:read');
    expect(permissionLabel).toHaveStyle({ whiteSpace: 'nowrap' });
    expect(permissionLabel).toHaveTextContent('查看记录');
    expect(permissionLabel).toHaveTextContent('records:item:read');

    await user.click(within(permissionDialog).getByLabelText('records:item'));
    await user.click(within(permissionDialog).getByRole('button', { name: 'OK' }));

    await waitFor(() => {
      expect(iamApiMock.updateApiKey).toHaveBeenCalledWith('9001', {
        permissionCodes: ['records:item:read', 'records:item:update']
      });
    });
  });

  it('hides current-user permissions that are not enabled for API keys', async () => {
    const user = userEvent.setup();

    render(<AccountSecurityPage />);

    await screen.findByText('External sync');
    await user.click(screen.getByRole('button', { name: '配置权限 External sync' }));
    const permissionDialog = await screen.findByRole('dialog', { name: '配置 API Key 权限' });

    expect(await within(permissionDialog).findByLabelText('records 模块')).toBeInTheDocument();
    expect(within(permissionDialog).queryByLabelText('external-automation 模块')).not.toBeInTheDocument();
    expect(within(permissionDialog).queryByLabelText('外部站点账号全部权限')).not.toBeInTheDocument();
  });

  it('reloads API key permission candidates whenever the permission dialog opens', async () => {
    const user = userEvent.setup();
    iamApiMock.listPermissions
      .mockResolvedValueOnce(permissions)
      .mockResolvedValueOnce([...permissions, configurationPublishPermission]);

    render(<AccountSecurityPage />);

    await screen.findByText('External sync');
    await user.click(screen.getByRole('button', { name: '配置权限 External sync' }));
    const firstDialog = await screen.findByRole('dialog', { name: '配置 API Key 权限' });
    await within(firstDialog).findByLabelText('records 模块');
    expect(within(firstDialog).queryByLabelText('发布配置')).not.toBeInTheDocument();
    await user.click(within(firstDialog).getByRole('button', { name: 'Cancel' }));

    await user.click(screen.getByRole('button', { name: '配置权限 External sync' }));
    const secondDialog = await screen.findByRole('dialog', { name: '配置 API Key 权限' });

    expect(await within(secondDialog).findByLabelText('发布配置')).toBeInTheDocument();
    expect(iamApiMock.listPermissions).toHaveBeenCalledTimes(2);
  });

  it('keeps permission submission disabled after a failed user refresh until the current scope has loaded', async () => {
    const user = userEvent.setup();
    authMock.refreshMe.mockRejectedValueOnce(new Error('offline'));
    render(<AccountSecurityPage />);
    await user.click(await screen.findByRole('button', { name: '配置权限 External sync' }));
    const dialog = within(await screen.findByRole('dialog', { name: '配置 API Key 权限' }));
    const retry = await dialog.findByRole('button', { name: '重新加载权限' });
    expect(dialog.getByRole('button', { name: 'OK' })).toBeDisabled();
    expect(dialog.queryByLabelText('records 模块')).not.toBeInTheDocument();
    expect(iamApiMock.updateApiKey).not.toHaveBeenCalled();
    await user.click(retry);
    expect(await dialog.findByLabelText('records 模块')).toBeInTheDocument();
    expect(dialog.getByRole('button', { name: 'OK' })).toBeEnabled();
    expect(authMock.refreshMe).toHaveBeenCalledTimes(2);
  });

  it('refreshes current user permissions before filtering API key candidates', async () => {
    const user = userEvent.setup();
    authMock.me = {
      ...authMe,
      permissionCodes: authMe.permissionCodes.filter((permissionCode) => permissionCode !== 'governance:template:publish')
    };
    authMock.refreshMe.mockResolvedValue(authMe);
    iamApiMock.listPermissions.mockResolvedValue([...permissions, configurationPublishPermission]);

    render(<AccountSecurityPage />);

    await screen.findByText('External sync');
    await user.click(screen.getByRole('button', { name: '配置权限 External sync' }));
    const permissionDialog = await screen.findByRole('dialog', { name: '配置 API Key 权限' });

    expect(await within(permissionDialog).findByLabelText('发布配置')).toBeInTheDocument();
    expect(authMock.refreshMe).toHaveBeenCalledTimes(1);
  });

  it('treats wildcard current-user permission as full API key candidate access', async () => {
    const user = userEvent.setup();
    const wildcardAuthMe = {
      ...authMe,
      permissionCodes: ['*']
    };
    authMock.me = wildcardAuthMe;
    authMock.refreshMe.mockResolvedValue(wildcardAuthMe);
    iamApiMock.listPermissions.mockResolvedValue([...permissions, configurationPublishPermission]);

    render(<AccountSecurityPage />);

    await screen.findByText('External sync');
    await user.click(screen.getByRole('button', { name: '配置权限 External sync' }));
    const permissionDialog = await screen.findByRole('dialog', { name: '配置 API Key 权限' });

    expect(await within(permissionDialog).findByLabelText('发布配置')).toBeInTheDocument();
    expect(within(permissionDialog).getByLabelText('查看外部对象')).toBeInTheDocument();
    expect(within(permissionDialog).queryByLabelText('外部站点账号全部权限')).not.toBeInTheDocument();
  });

  it('uses current-user resource wildcard to expose API children without saving the MENU wildcard', async () => {
    const user = userEvent.setup();

    render(<AccountSecurityPage />);

    await screen.findByText('External sync');
    await user.click(screen.getByRole('button', { name: '配置权限 External sync' }));
    const permissionDialog = await screen.findByRole('dialog', { name: '配置 API Key 权限' });

    expect(await within(permissionDialog).findByLabelText('governance 模块')).toBeInTheDocument();
    expect(within(permissionDialog).getByLabelText('governance:approval')).toBeInTheDocument();
    expect(within(permissionDialog).queryByTestId(
      'api-key-permission-label-governance:approval:*'
    )).not.toBeInTheDocument();
    expect(within(permissionDialog).getByLabelText('确认审核')).toBeEnabled();
    expect(within(permissionDialog).getByLabelText('查看审核')).toBeEnabled();

    await user.click(within(permissionDialog).getByLabelText('governance:approval'));

    expect(within(permissionDialog).getByLabelText('确认审核')).toBeChecked();
    expect(within(permissionDialog).getByLabelText('查看审核')).toBeChecked();

    await user.click(within(permissionDialog).getByRole('button', { name: 'OK' }));

    await waitFor(() => {
      expect(iamApiMock.updateApiKey).toHaveBeenCalledWith('9001', {
        permissionCodes: [
          'records:item:read',
          'governance:approval:confirm',
          'governance:approval:read'
        ]
      });
    });
  });

  it('disables every IP allowlist draft control while the key is being saved', async () => {
    const user = userEvent.setup();
    iamApiMock.updateApiKey.mockReturnValue(new Promise(() => undefined));
    render(<AccountSecurityPage />);
    await screen.findByText('External sync');
    await user.click(screen.getByRole('button', { name: '编辑 External sync' }));
    const dialog = await screen.findByRole('dialog', { name: '编辑 API Key' });
    fireEvent.change(within(dialog).getByLabelText('Key 名称'), { target: { value: 'Pending key' } });
    await user.click(within(dialog).getByRole('button', { name: 'OK' }));
    await waitFor(() => expect(iamApiMock.updateApiKey).toHaveBeenCalled());
    expect(within(dialog).getByPlaceholderText('添加 IPv4 或 CIDR')).toBeDisabled();
    expect(within(dialog).getByRole('button', { name: '添加 IP 白名单项' })).toBeDisabled();
  });

  it('rejects invalid IP allowlist entries before creating a key', async () => {
    const user = userEvent.setup();

    render(<AccountSecurityPage />);

    await screen.findByText('External sync');
    await user.click(screen.getByRole('button', { name: '新建 API Key' }));
    const dialog = await screen.findByRole('dialog', { name: '新建 API Key' });
    fireEvent.change(within(dialog).getByLabelText('Key 名称'), {
      target: { value: 'Temporary pull' }
    });
    fireEvent.change(within(dialog).getByPlaceholderText('添加 IPv4 或 CIDR'), {
      target: { value: '203.0.113.999/24' }
    });
    await user.click(within(dialog).getByRole('button', { name: '添加 IP 白名单项' }));
    await user.click(within(dialog).getByRole('button', { name: 'OK' }));

    expect(await within(dialog).findByText('IP 或 CIDR 格式不正确：203.0.113.999/24')).toBeInTheDocument();
    expect(iamApiMock.createApiKey).not.toHaveBeenCalled();
  });

  it('does not add invalid IP allowlist entries as tags', async () => {
    const user = userEvent.setup();

    render(<AccountSecurityPage />);

    await screen.findByText('External sync');
    await user.click(screen.getByRole('button', { name: '新建 API Key' }));
    const dialog = await screen.findByRole('dialog', { name: '新建 API Key' });

    fireEvent.change(within(dialog).getByPlaceholderText('添加 IPv4 或 CIDR'), {
      target: { value: '1' }
    });
    await user.click(within(dialog).getByRole('button', { name: '添加 IP 白名单项' }));

    expect(within(dialog).queryByText('1')).not.toBeInTheDocument();
    expect(await within(dialog).findByText('IP 或 CIDR 格式不正确：1')).toBeInTheDocument();
  });

  it('validates lifecycle fields for selected API key type', async () => {
    const user = userEvent.setup();

    render(<AccountSecurityPage />);

    await screen.findByText('External sync');
    await user.click(screen.getByRole('button', { name: '新建 API Key' }));
    const dialog = await screen.findByRole('dialog', { name: '新建 API Key' });
    fireEvent.change(within(dialog).getByLabelText('Key 名称'), {
      target: { value: 'Temporary pull' }
    });
    await user.click(within(dialog).getByText('自定义'));
    await user.click(within(dialog).getByRole('button', { name: 'OK' }));

    expect(await within(dialog).findByText('请选择到期时间')).toBeInTheDocument();
    expect(iamApiMock.createApiKey).not.toHaveBeenCalled();

    await user.click(within(dialog).getByLabelText('Key 类型'));
    await user.click(await screen.findByTitle('不限时 Key'));
    expect(within(dialog).queryByLabelText('到期时间')).not.toBeInTheDocument();
    expect(within(dialog).getByText('不限时 Key 建议配置 IP 白名单')).toBeInTheDocument();

    await user.click(within(dialog).getByRole('button', { name: 'OK' }));
    expect(await within(dialog).findByText('请输入场景编码')).toBeInTheDocument();
    expect(await within(dialog).findByText('请输入不限时原因')).toBeInTheDocument();
    expect(iamApiMock.createApiKey).not.toHaveBeenCalled();
  });

  it('does not open the permission step for whitespace-only required fields', async () => {
    const user = userEvent.setup();
    render(<AccountSecurityPage />);
    await screen.findByText('External sync');
    await user.click(screen.getByRole('button', { name: '新建 API Key' }));
    const form = within(await screen.findByRole('dialog', { name: '新建 API Key' }));
    await user.click(form.getByLabelText('Key 类型'));
    await user.click(await screen.findByTitle('不限时 Key'));
    for (const field of ['Key 名称', '场景编码', '不限时原因']) {
      fireEvent.change(form.getByLabelText(field), { target: { value: '  ' } });
    }
    await user.click(form.getByRole('button', { name: 'OK' }));
    for (const message of ['请输入 Key 名称', '请输入场景编码', '请输入不限时原因']) {
      expect(await form.findByText(message)).toBeInTheDocument();
    }
    expect(screen.queryByRole('dialog', { name: '配置 API Key 权限' })).not.toBeInTheDocument();
    expect(iamApiMock.createApiKey).not.toHaveBeenCalled();
  });

  it('leaves a revoked API key visible without offering mutations', async () => {
    iamApiMock.listApiKeys.mockResolvedValueOnce([{ ...apiKey, status: 'REVOKED' }]);
    render(<AccountSecurityPage />);
    await screen.findByText('已撤销');
    for (const label of ['编辑', '配置权限', '停用', '重置', '撤销']) {
      expect(screen.getByRole('button', { name: label + ' External sync' })).toBeDisabled();
    }
  });

  it('requires a new expiry when a reset would reissue an already expired key', async () => {
    const user = userEvent.setup();
    iamApiMock.listApiKeys.mockResolvedValueOnce([{
      ...apiKey, status: 'EXPIRED', keyType: 'SHORT_TERM', expiresAt: new Date(Date.now() - 60000).toISOString()
    }]);
    render(<AccountSecurityPage />);
    await user.click(await screen.findByRole('button', { name: '重置 External sync' }));
    const dialog = await screen.findByRole('dialog', { name: '重置 API Key“External sync”？' });
    const confirm = within(dialog).getByRole('button', { name: '重置密钥' });
    await user.click(confirm);
    expect(await within(dialog).findByText('请为新密钥选择有效期')).toBeInTheDocument();
    expect(iamApiMock.resetApiKey).not.toHaveBeenCalled();
    await user.click(within(dialog).getByRole('radio', { name: '30 天' }));
    const before = Date.now();
    await user.click(confirm);
    await waitFor(() => expect(iamApiMock.resetApiKey).toHaveBeenCalledTimes(1));
    const [id, body] = iamApiMock.resetApiKey.mock.calls[0];
    expect(id).toBe('9001');
    const expiry = Date.parse(body.expiresAt);
    expect(expiry).toBeGreaterThanOrEqual(before + 30 * 86400000);
    expect(expiry).toBeLessThanOrEqual(Date.now() + 30 * 86400000);
    await user.click(await screen.findByRole('button', { name: '我已保存' }));
  });

  it('resets and disables an active API key from the list', async () => {
    const user = userEvent.setup();

    render(<AccountSecurityPage />);

    await screen.findByText('External sync');
    await user.click(screen.getByRole('button', { name: '重置 External sync' }));
    const reset = await screen.findByRole('dialog', { name: '重置 API Key“External sync”？' });
    expect(within(reset).getByText(/旧密钥将立即失效/)).toBeInTheDocument();
    expect(iamApiMock.resetApiKey).not.toHaveBeenCalled();
    await user.click(within(reset).getByRole('button', { name: '重置密钥' }));

    await waitFor(() => {
      expect(iamApiMock.resetApiKey).toHaveBeenCalledWith('9001');
    });
    const secret = await screen.findByRole('dialog', { name: '保存 API Key' });
    await waitFor(() => expect(within(secret).getByDisplayValue('lex_key_reset_once')).toBeVisible());
    await user.keyboard('{Escape}');
    fireEvent.click(secret.parentElement!);
    expect(within(secret).queryByRole('button', { name: /Close|关闭/ })).not.toBeInTheDocument();
    await waitFor(() => expect(within(secret).getByDisplayValue('lex_key_reset_once')).toBeVisible());
    await user.click(within(secret).getByRole('button', { name: '我已保存' }));
    await waitFor(() => expect(screen.queryByDisplayValue('lex_key_reset_once')).not.toBeInTheDocument());

    await user.click(screen.getByRole('button', { name: '停用 External sync' }));
    const disable = await screen.findByRole('dialog', { name: '停用 API Key“External sync”？' });
    await user.click(within(disable).getByRole('button', { name: '停用密钥' }));

    await waitFor(() => {
      expect(iamApiMock.disableApiKey).toHaveBeenCalledWith('9001');
      expect(iamApiMock.listApiKeys).toHaveBeenCalledTimes(3);
    });
  });

  it('keeps the revoke failure in the confirmation and permits an explicit retry', async () => {
    iamApiMock.revokeApiKey.mockRejectedValueOnce(new ApiError('validation', '密钥正在使用', 409));
    const user = userEvent.setup();
    render(<AccountSecurityPage />);
    await user.click(await screen.findByRole('button', { name: '撤销 External sync' }));
    const dialog = await screen.findByRole('dialog', { name: '撤销 API Key“External sync”？' });
    const submit = within(dialog).getByRole('button', { name: '撤销密钥' });
    await user.click(submit);
    expect(await within(dialog).findByText('密钥正在使用')).toBeVisible();
    expect(iamApiMock.listApiKeys).toHaveBeenCalledOnce();
    expect(screen.getByText('External sync')).toBeInTheDocument();
    await user.click(submit);
    await waitFor(() => expect(iamApiMock.revokeApiKey).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(screen.queryByRole('dialog', { name: '撤销 API Key“External sync”？' })).not.toBeInTheDocument());
  });

  it('discards a pending confirmation and a late reset secret when the session changes', async () => {
    let resolveReset!: (value: { rawApiKey: string; apiKey: typeof apiKey }) => void;
    iamApiMock.resetApiKey.mockReturnValueOnce(new Promise(resolve => { resolveReset = resolve; }));
    const user = userEvent.setup();
    const view = render(<AccountSecurityPage />);
    await user.click(await screen.findByRole('button', { name: '停用 External sync' }));
    await screen.findByRole('dialog', { name: '停用 API Key“External sync”？' });
    authMock.sessionVersion = 'two';
    view.rerender(<AccountSecurityPage />);
    await waitFor(() => expect(screen.queryByRole('dialog', { name: '停用 API Key“External sync”？' })).not.toBeInTheDocument());
    expect(iamApiMock.disableApiKey).not.toHaveBeenCalled();

    await user.click(await screen.findByRole('button', { name: '重置 External sync' }));
    await user.click(await screen.findByRole('button', { name: '重置密钥' }));
    await waitFor(() => expect(iamApiMock.resetApiKey).toHaveBeenCalledOnce());
    authMock.sessionVersion = 'three';
    view.rerender(<AccountSecurityPage />);
    await act(async () => resolveReset({ rawApiKey: 'stale-secret', apiKey }));
    expect(screen.queryByDisplayValue('stale-secret')).not.toBeInTheDocument();
    expect(iamApiMock.listApiKeys).toHaveBeenCalledTimes(3);
  });

  it.each(['create', 'reset'] as const)('blocks leaving while key %s is pending and until the new secret is acknowledged', async action => {
    const NativeRequest = Request;
    vi.stubGlobal('Request', class extends NativeRequest {
      constructor(input: RequestInfo | URL, init?: RequestInit) {
        super(input, { ...init, signal: undefined });
      }
    });
    let complete!: (value: { rawApiKey: string; apiKey: typeof apiKey }) => void;
    const mutation = action === 'create' ? iamApiMock.createApiKey : iamApiMock.resetApiKey;
    mutation.mockReturnValueOnce(new Promise(resolve => { complete = resolve; }));
    const router = createMemoryRouter([
      { path: '/home', element: <p>首页内容</p> },
      { path: '/security', element: <AccountSecurityPage /> }
    ], { initialEntries: ['/home', '/security'] });
    const user = userEvent.setup();
    render(<RouterProvider router={router} />);

    if (action === 'create') {
      await user.click(await screen.findByRole('button', { name: '新建 API Key' }));
      const form = await screen.findByRole('dialog', { name: '新建 API Key' });
      fireEvent.change(within(form).getByLabelText('Key 名称'), { target: { value: 'New key' } });
      await user.click(within(form).getByRole('button', { name: 'OK' }));
      const permissions = await screen.findByRole('dialog', { name: '配置 API Key 权限' });
      await user.click(await within(permissions).findByLabelText('查看记录'));
      await user.click(within(permissions).getByRole('button', { name: 'OK' }));
    } else {
      await user.click(await screen.findByRole('button', { name: '重置 External sync' }));
      await user.click(await screen.findByRole('button', { name: '重置密钥' }));
    }
    await waitFor(() => expect(mutation).toHaveBeenCalledOnce());
    expect(window.dispatchEvent(new Event('beforeunload', { cancelable: true }))).toBe(false);
    await act(async () => { await router.navigate(-1); });
    expect(router.state.location.pathname).toBe('/security');

    await act(async () => complete({ rawApiKey: 'protected-secret', apiKey }));
    const secret = await screen.findByRole('dialog', { name: '保存 API Key' });
    expect(window.dispatchEvent(new Event('beforeunload', { cancelable: true }))).toBe(false);
    await act(async () => { await router.navigate('/home'); });
    expect(router.state.location.pathname).toBe('/security');
    expect(within(secret).getByDisplayValue('protected-secret')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /离\s*开/ })).not.toBeInTheDocument();

    await user.click(within(secret).getByRole('button', { name: '我已保存' }));
    expect(window.dispatchEvent(new Event('beforeunload', { cancelable: true }))).toBe(true);
    await act(async () => { await router.navigate('/home'); });
    expect(await screen.findByText('首页内容')).toBeInTheDocument();
    router.dispose();
  });

  it('does not expose a late reset secret after its permission is revoked and granted again', async () => {
    let complete!: (value: { rawApiKey: string; apiKey: typeof apiKey }) => void;
    iamApiMock.resetApiKey.mockReturnValueOnce(new Promise(resolve => { complete = resolve; }));
    const user = userEvent.setup();
    const view = render(<AccountSecurityPage />);
    await user.click(await screen.findByRole('button', { name: '重置 External sync' }));
    await user.click(await screen.findByRole('button', { name: '重置密钥' }));
    await waitFor(() => expect(iamApiMock.resetApiKey).toHaveBeenCalledOnce());

    authMock.me = { ...authMe, permissionCodes: authMe.permissionCodes.filter(code => code !== 'iam:api-key:self-reset') };
    view.rerender(<AccountSecurityPage />);
    expect(window.dispatchEvent(new Event('beforeunload', { cancelable: true }))).toBe(true);
    authMock.me = authMe;
    view.rerender(<AccountSecurityPage />);
    await act(async () => complete({ rawApiKey: 'stale-permission-secret', apiKey }));
    expect(screen.queryByDisplayValue('stale-permission-secret')).not.toBeInTheDocument();
  });

  it('clears displayed plaintext immediately when the issuing authority is revoked', async () => {
    const user = userEvent.setup();
    const view = render(<AccountSecurityPage />);
    await user.click(await screen.findByRole('button', { name: '重置 External sync' }));
    await user.click(await screen.findByRole('button', { name: '重置密钥' }));
    expect(await screen.findByDisplayValue('lex_key_reset_once')).toBeInTheDocument();

    authMock.me = { ...authMe, permissionCodes: authMe.permissionCodes.filter(code => code !== 'iam:api-key:self-reset') };
    view.rerender(<AccountSecurityPage />);
    expect(screen.queryByDisplayValue('lex_key_reset_once')).not.toBeInTheDocument();
    expect(window.dispatchEvent(new Event('beforeunload', { cancelable: true }))).toBe(true);
    authMock.me = authMe;
    view.rerender(<AccountSecurityPage />);
    expect(screen.queryByDisplayValue('lex_key_reset_once')).not.toBeInTheDocument();
  });
});
