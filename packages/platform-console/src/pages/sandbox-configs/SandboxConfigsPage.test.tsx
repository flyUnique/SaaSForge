import { renderWithDesign as render } from '../../test-support/renderWithDesign';
vi.mock('../../features/auth/AuthProvider', () => ({ useAuth: () => ({ me: { app: { appId: '2' }, tenant: { tenantId: '9', tenantType: 'ADMIN' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: 'Fixture', userType: 'INTERNAL' as const }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const }, sessionVersion: 'test-session', rolesSet: new Set(['SUPER_ADMIN']), permissionsSet: new Set<string>(), isAuthenticated: true }) }));
import {
  act,
  cleanup,
  fireEvent,
  screen,
  waitFor,
  within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App as AntdApp } from 'antd';
import type { ReactNode } from 'react';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { SandboxConfigsPage } from './SandboxConfigsPage';
import { ApiError } from '../../shared/api/httpClient';

const access = vi.hoisted(() => ({ manage: true }));
const sandboxConfigApiMock = vi.hoisted(() => ({
  listSandboxConfigCatalog: vi.fn(),
  listSandboxProviders: vi.fn(),
  validateSandboxProviderRoute: vi.fn(),
  testSandboxProviderConnection: vi.fn(),
  publishSandboxProfileConfig: vi.fn(),
  publishSandboxProviderRouteConfig: vi.fn(),
  publishSandboxTemplateConfig: vi.fn()
}));

vi.mock('../../shared/api/sandboxConfigApi', () => sandboxConfigApiMock);
vi.mock('../../features/credentials/CredentialSelect', () => ({
  CredentialSelect: ({ scope, value, onChange, label }: {
    scope: string; label: string; value?: string; onChange: (value?: string) => void;
  }) => (
    <select aria-label={label} data-scope={scope} value={value ?? ''}
      onChange={(event) => onChange(event.target.value || undefined)}>
      <option value="">请选择</option>
      <option value={scope === 'platform' ? '7102' : '7101'}>测试凭据</option>
    </select>
  )
}));
vi.mock('../../features/permissions/PermissionGate', () => ({
  PermissionGate: ({ children }: { children: ReactNode }) => <>{children}</>
}));
vi.mock('../../features/permissions/usePermission', () => ({
  usePermission: () => true,
  usePermissionRequirement: () => access.manage
}));

describe('SandboxConfigsPage', () => {
  beforeEach(() => {
    access.manage = true;
    sandboxConfigApiMock.listSandboxConfigCatalog.mockResolvedValue(catalog());
    sandboxConfigApiMock.listSandboxProviders.mockResolvedValue([
      {
        providerCode: 'cloud-function',
        protocolVersion: 'sandbox-function-v1',
        routeFields: [
          { name: 'functionCode', label: '函数编码', required: true }
        ],
        allowedScopes: ['GLOBAL', 'APP'],
        initialRouteSnapshot: '{"functionCode":"sandbox.protocol.dispatch"}',
        supportedOperations: []
      }
    ]);
    sandboxConfigApiMock.validateSandboxProviderRoute.mockResolvedValue({
      valid: true,
      healthy: null,
      safeMessage: '配置校验通过'
    });
    sandboxConfigApiMock.testSandboxProviderConnection.mockResolvedValue({
      valid: true,
      healthy: true,
      safeMessage: '连接正常'
    });
    sandboxConfigApiMock.publishSandboxTemplateConfig.mockResolvedValue(
      template({ code: 'python-worker', version: 2 })
    );
    sandboxConfigApiMock.publishSandboxProfileConfig.mockResolvedValue(
      profile({ ttlSeconds: '900', versionNo: '8' })
    );
    sandboxConfigApiMock.publishSandboxProviderRouteConfig.mockResolvedValue(
      providerRoute({ version: 2, versionNo: '4' })
    );
  });

  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  it.each(['template', 'profile', 'providerRoute'] as const)('presents the complete actual %s record as readonly values without a disabled authoring form', async kind => {
    access.manage = false;
    sandboxConfigApiMock.listSandboxConfigCatalog.mockResolvedValue({
      ...catalog(),
      templates: [template({ templateSnapshot: '{"runtimeContract":"saasforge-sandbox-runtime-v1","ref":9007199254740993}' })]
    });
    const user = userEvent.setup();
    renderPage();
    if (kind !== 'template') await user.click(screen.getByRole('tab', { name: kind === 'profile' ? '资源配置' : '执行路由' }));
    const code = kind === 'template' ? 'file-parse-python' : kind === 'profile' ? 'file-parse-small' : 'file-parse-default';
    const row = await screen.findByRole('row', { name: new RegExp(code) });
    await user.click(within(row).getByRole('button', { name: /查看/ }));
    const drawer = screen.getByRole('dialog');
    expect(within(drawer).queryByRole('textbox')).not.toBeInTheDocument();
    expect(within(drawer).queryByRole('switch')).not.toBeInTheDocument();
    expect(within(drawer).getByText(code)).toBeInTheDocument();
    expect(within(drawer).getByText('SYS_USER:1001')).toBeInTheDocument();
    expect(within(drawer).getByText('SYSTEM')).toBeInTheDocument();
    expect(within(drawer).getByText('当前应用无同版本配置时选用')).toBeInTheDocument();
    expect(within(drawer).getAllByText('2026-09-04T03:00:00Z').length).toBe(3);
    if (kind === 'template') {
      const snapshot = within(drawer).getByLabelText('模板运行契约 JSON');
      expect(snapshot).toHaveTextContent('saasforge-sandbox-runtime-v1');
      expect(snapshot).toHaveTextContent('9007199254740993');
    }
    if (kind === 'profile') { expect(within(drawer).getByText('600')).toBeInTheDocument(); expect(within(drawer).getAllByText('禁止')).toHaveLength(2); }
    if (kind === 'providerRoute') { expect(within(drawer).getByLabelText('已发布路由 JSON')).toHaveTextContent('sandbox.protocol.dispatch'); expect(within(drawer).getByText('sandbox-function-v1')).toBeInTheDocument(); expect(within(drawer).getByText('sha256:' + 'b'.repeat(64))).toBeInTheDocument(); }
    expect(within(drawer).queryByRole('button', { name: '发布' })).not.toBeInTheDocument();
    expect(sandboxConfigApiMock.publishSandboxTemplateConfig).not.toHaveBeenCalled();
    expect(sandboxConfigApiMock.publishSandboxProfileConfig).not.toHaveBeenCalled();
    expect(sandboxConfigApiMock.publishSandboxProviderRouteConfig).not.toHaveBeenCalled();
  });

  it.each([
    {
      providerCode: 'cloud-function',
      fields: [['functionCode', '函数编码', 'sandbox.protocol.dispatch']]
    },
    {
      providerCode: 'opensandbox',
      fields: [
        ['apiBaseUri', 'Server URL', 'http://127.0.0.1:18088'],
        ['runtimeProfile', 'Runtime Profile', '例如 local-docker'],
        ['runtimeImageDigest', '镜像摘要', 'sha256: 后接 64 位十六进制摘要'],
        ['runtimePort', 'Runtime 端口', '1–65535，填写实际 Runtime 监听端口'],
        ['namespace', 'Namespace', '例如 sandbox-dev']
      ]
    },
    {
      providerCode: 'e2b',
      fields: [
        ['controlBaseUri', 'Control API', 'https://api.e2b.app'],
        ['templateId', 'Template ID', '已构建的 E2B Template ID']
      ]
    },
    {
      providerCode: 'custom-provider',
      fields: [['customField', '自定义字段', undefined]]
    }
  ])(
    'shows field-specific hints without inventing values for $providerCode',
    async ({ providerCode, fields }) => {
      sandboxConfigApiMock.listSandboxProviders.mockResolvedValue([
        {
          providerCode,
          protocolVersion: 'sandbox-function-v1',
          supportedOperations: [],
          routeFields: fields.map(([name, label]) => ({
            name,
            label,
            required: true
          })),
          allowedScopes: ['GLOBAL', 'APP'],
          initialRouteSnapshot: '{}'
        }
      ]);
      const user = userEvent.setup();
      renderPage();
      await user.click(screen.getByRole('tab', { name: '执行路由' }));
      await user.click(
        await screen.findByRole('button', { name: /新建执行路由/ })
      );
      for (const [, label, placeholder] of fields) {
        const input = await screen.findByLabelText(label as string);
        if (placeholder === undefined) {
          expect(input).not.toHaveAttribute('placeholder');
        } else {
          expect(input).toHaveAttribute('placeholder', placeholder);
        }
        expect(input).toHaveValue('');
      }
    }
  );

  it('renders provider-declared auth modes as a select with the local no-auth default', async () => {
    sandboxConfigApiMock.listSandboxProviders.mockResolvedValue([
      {
        providerCode: 'opensandbox',
        protocolVersion: 'opensandbox-runtime-v2',
        routeFields: [
          {
            name: 'authMode',
            label: '控制面鉴权方式',
            required: true,
            options: ['NONE', 'API_KEY']
          },
          {
            name: 'credentialRef',
            label: 'API Key 凭据引用（API_KEY 时必填）',
            required: false,
            options: []
          }
        ],
        allowedScopes: ['GLOBAL', 'APP'],
        initialRouteSnapshot: '{"authMode":"NONE"}',
        supportedOperations: []
      }
    ]);
    const user = userEvent.setup();

    renderPage();
    await user.click(screen.getByRole('tab', { name: '执行路由' }));
    await user.click(
      await screen.findByRole('button', { name: /新建执行路由/ })
    );

    const authMode = await screen.findByRole('combobox', {
      name: '控制面鉴权方式'
    });
    expect(authMode).toBeInTheDocument();
    expect(screen.getByText('NONE（本地无密钥）')).toBeInTheDocument();
    expect(screen.queryByLabelText('控制面 API Key')).not.toBeInTheDocument();

    fireEvent.mouseDown(authMode);
    fireEvent.click(
      await screen.findByText('API_KEY（托管凭据）', {
        selector: '.ant-select-item-option-content'
      })
    );
    const credential = await screen.findByLabelText('控制面 API Key');
    expect(credential).toHaveAttribute('data-scope', 'app');
    await user.selectOptions(credential, '7101');
    await user.click(screen.getByRole('button', { name: '测试连接' }));
    await waitFor(() => expect(sandboxConfigApiMock.testSandboxProviderConnection).toHaveBeenCalledWith(
      expect.objectContaining({ credentialId: '7101', routeSnapshot: '{"authMode":"API_KEY","credentialRef":"managed-control"}' })
    ));
    await user.click(screen.getByText('全局共享', { selector: '.ant-segmented-item-label' }));
    const platform = await screen.findByLabelText('控制面 API Key');
    expect(platform).toHaveAttribute('data-scope', 'platform');
    expect(platform).toHaveValue('');

    fireEvent.mouseDown(authMode);
    fireEvent.click(
      await screen.findByText('NONE（本地无密钥）', {
        selector: '.ant-select-item-option-content'
      })
    );
    await waitFor(() => {
      expect(screen.queryByLabelText('控制面 API Key')).not.toBeInTheDocument();
    });
  });

  it('lets an App maintainer explicitly choose a Runtime Bearer while republishing an existing cloud route', async () => {
    sandboxConfigApiMock.listSandboxConfigCatalog.mockResolvedValue({
      ...catalog(), providerRoutes: [providerRoute({ metadataScope: 'APP', appId: '2' })]
    });
    const user = userEvent.setup();
    renderPage();
    await user.click(screen.getByRole('tab', { name: '执行路由' }));
    await user.click(within(await screen.findByRole('row', { name: /file-parse-default/ }))
      .getByRole('button', { name: /编辑/ }));
    await user.selectOptions(await screen.findByLabelText('Runtime Bearer'), '7101');
    await user.click(screen.getByRole('button', { name: '测试连接' }));
    await waitFor(() => expect(sandboxConfigApiMock.testSandboxProviderConnection).toHaveBeenCalledWith(
      expect.objectContaining({ credentialId: '7101', metadataScope: 'APP' })
    ));
    expect(sandboxConfigApiMock.testSandboxProviderConnection.mock.calls[0]?.[0]).not.toHaveProperty('routeId');
    await user.click(screen.getByRole('button', { name: '发布' }));
    await user.click(await screen.findByRole('button', { name: '确认发布' }));
    await waitFor(() => expect(sandboxConfigApiMock.publishSandboxProviderRouteConfig).toHaveBeenCalledWith(
      'file-parse-default', 1, expect.objectContaining({ credentialId: '7101', expectedVersionNo: '3' })
    ));
  });

  it('disables an existing unavailable route using its immutable stored configuration', async () => {
    sandboxConfigApiMock.listSandboxProviders.mockResolvedValue([]);
    const user = userEvent.setup();
    renderPage();
    await user.click(screen.getByRole('tab', { name: '执行路由' }));
    await user.click(
      within(
        await screen.findByRole('row', { name: /file-parse-default/ })
      ).getByRole('button', { name: /编辑/ })
    );
    await user.click(screen.getByRole('switch', { name: '启用' }));
    await user.click(screen.getByRole('button', { name: '发布' }));
    await user.click(await screen.findByRole('button', { name: '确认发布' }));
    await waitFor(() =>
      expect(
        sandboxConfigApiMock.publishSandboxProviderRouteConfig
      ).toHaveBeenCalledWith('file-parse-default', 1, {
        metadataScope: 'GLOBAL',
        expectedVersionNo: '3',
        enabled: false,
        templateScope: 'GLOBAL',
        templateCode: 'file-parse-python',
        templateVersion: 1,
        providerCode: 'cloud-function',
        protocolVersion: 'sandbox-function-v1',
        routeSnapshot: '{"functionCode":"sandbox.protocol.dispatch"}'
      })
    );
    expect(
      sandboxConfigApiMock.validateSandboxProviderRoute
    ).not.toHaveBeenCalled();
  });

  it('keeps dirty configuration when browser back is declined', async () => {
    const NativeRequest = globalThis.Request;
    vi.stubGlobal(
      'Request',
      class extends NativeRequest {
        constructor(input: RequestInfo | URL, init?: RequestInit) {
          super(input, { ...init, signal: undefined });
        }
      }
    );
    const router = createMemoryRouter(
      [
        { path: '/', element: <div>Previous page</div> },
        { path: '/config', element: <SandboxConfigsPage /> }
      ],
      { initialEntries: ['/', '/config'], initialIndex: 1 }
    );
    render(
      <AntdApp>
        <RouterProvider router={router} />
      </AntdApp>
    );
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: /新建模板/ }));
    await user.type(screen.getByLabelText('配置编码'), 'unsaved-template');
    act(() => { void router.navigate(-1); });
    const firstConfirmation = await screen.findByRole('dialog', { name: '离开当前页面？' });
    const keep = within(firstConfirmation).getByRole('button', { name: '继续编辑' });
    await waitFor(() => expect(keep).toHaveFocus());
    await user.click(keep);
    expect(screen.getByLabelText('配置编码')).toHaveValue('unsaved-template');
    expect(router.state.location.pathname).toBe('/config');
    await waitFor(() => {
      expect(firstConfirmation).not.toBeInTheDocument();
      expect([...router.state.blockers.values()].map(blocker => blocker.state)).toEqual(['unblocked']);
    });
    act(() => { void router.navigate(-1); });
    const secondConfirmation = await screen.findByRole('dialog', { name: '离开当前页面？' });
    await user.click(within(secondConfirmation).getByRole('button', { name: /^离\s*开$/ }));
    expect(await screen.findByText('Previous page')).toBeInTheDocument();
    router.dispose();
  });

  it('loads templates, profiles and provider routes as separate configuration tabs', async () => {
    renderPage();

    expect(
      await screen.findByRole('heading', { level: 1, name: '沙箱配置' })
    ).toBeInTheDocument();
    const templateList = screen.getByRole('region', { name: '模板配置' });
    expect(within(templateList).queryByText('模板配置')).not.toBeInTheDocument();
    expect(await within(templateList).findByText('file-parse-python')).toBeInTheDocument();

    await userEvent.click(screen.getByRole('tab', { name: '资源配置' }));
    expect(await screen.findByText('file-parse-small')).toBeInTheDocument();
    expect(screen.getByText('600s')).toBeInTheDocument();

    await userEvent.click(screen.getByRole('tab', { name: '执行路由' }));
    expect(await screen.findByText('file-parse-default')).toBeInTheDocument();
    expect(screen.getByText('cloud-function')).toBeInTheDocument();
  });

  it('defaults new metadata to APP metadataScope and shows profile enabled state', async () => {
    const user = userEvent.setup();
    renderPage();

    await user.click(screen.getByRole('tab', { name: '资源配置' }));
    const profileRow = await screen.findByRole('row', {
      name: /file-parse-small/
    });
    expect(within(profileRow).getByText('启用')).toBeInTheDocument();

    await user.click(screen.getByRole('tab', { name: '模板配置' }));
    await user.click(screen.getByRole('button', { name: /新建模板/ }));
    await user.type(screen.getByLabelText('配置编码'), 'app-python');
    await user.click(screen.getByRole('button', { name: '发布' }));
    await user.click(await screen.findByRole('button', { name: '确认发布' }));

    await waitFor(() =>
      expect(
        sandboxConfigApiMock.publishSandboxTemplateConfig
      ).toHaveBeenCalledWith(
        'app-python',
        1,
        expect.objectContaining({ metadataScope: 'APP', expectedVersionNo: '0' })
      )
    );
  });

  it('binds a route by selecting an enabled visible template and exposes its exact digest', async () => {
    sandboxConfigApiMock.listSandboxConfigCatalog.mockResolvedValue({
      ...catalog(),
      templates: [
        template({
          id: '7102',
          metadataScope: 'APP',
          appId: '2',
          code: 'app-python',
          version: 2,
          digest: 'sha256:' + 'c'.repeat(64)
        }),
        template({ id: '7103', code: 'disabled-python', enabled: false })
      ]
    });
    const user = userEvent.setup();
    renderPage();

    await user.click(screen.getByRole('tab', { name: '执行路由' }));
    await user.click(
      await screen.findByRole('button', { name: /新建执行路由/ })
    );

    expect(screen.getByText('应用共享 / app-python / v2')).toBeInTheDocument();
    expect(screen.getByText('sha256:' + 'c'.repeat(64))).toBeInTheDocument();
    fireEvent.mouseDown(screen.getByRole('combobox', { name: '绑定模板版本' }));
    expect(
      screen.queryByText(/disabled-python/, {
        selector: '.ant-select-item-option-content'
      })
    ).not.toBeInTheDocument();
  });

  it('does not expose generated metadata in template list or edit drawer', async () => {
    const user = userEvent.setup();
    renderPage();

    expect(await screen.findByText('file-parse-python')).toBeInTheDocument();
    expect(
      screen.queryByRole('columnheader', { name: 'digest' })
    ).not.toBeInTheDocument();
    expect(
      screen.queryByRole('columnheader', { name: 'versionNo' })
    ).not.toBeInTheDocument();
    expect(
      screen.queryByText('sha256:' + 'a'.repeat(64))
    ).not.toBeInTheDocument();

    const row = await screen.findByRole('row', { name: /file-parse-python/ });
    await user.click(within(row).getByRole('button', { name: /编辑/ }));

    expect(screen.queryByText('当前 versionNo')).not.toBeInTheDocument();
    expect(
      screen.queryByLabelText('expectedVersionNo')
    ).not.toBeInTheDocument();
    expect(screen.queryByLabelText('digest')).not.toBeInTheDocument();
  });

  it('does not expose generated metadata in profile or provider route editors', async () => {
    const user = userEvent.setup();
    renderPage();

    await user.click(screen.getByRole('tab', { name: '资源配置' }));
    expect(await screen.findByText('file-parse-small')).toBeInTheDocument();
    expect(
      screen.queryByRole('columnheader', { name: 'versionNo' })
    ).not.toBeInTheDocument();
    expect(
      screen.queryByText('sha256:' + 'a'.repeat(64))
    ).not.toBeInTheDocument();

    const profileRow = await screen.findByRole('row', {
      name: /file-parse-small/
    });
    await user.click(within(profileRow).getByRole('button', { name: /编辑/ }));
    expect(screen.queryByText('当前 versionNo')).not.toBeInTheDocument();
    expect(
      screen.queryByLabelText('expectedVersionNo')
    ).not.toBeInTheDocument();
    expect(screen.queryByLabelText('digest')).not.toBeInTheDocument();

    await user.click(screen.getByLabelText('关闭'));
    await user.click(screen.getByRole('tab', { name: '执行路由' }));
    expect(await screen.findByText('file-parse-default')).toBeInTheDocument();
    expect(
      screen.queryByRole('columnheader', { name: 'routeDigest' })
    ).not.toBeInTheDocument();
    expect(
      screen.queryByRole('columnheader', { name: 'versionNo' })
    ).not.toBeInTheDocument();
    expect(
      screen.queryByText('sha256:' + 'b'.repeat(64))
    ).not.toBeInTheDocument();

    const routeRow = await screen.findByRole('row', {
      name: /file-parse-default/
    });
    await user.click(within(routeRow).getByRole('button', { name: /编辑/ }));
    expect(screen.queryByText('当前 versionNo')).not.toBeInTheDocument();
    expect(
      screen.queryByLabelText('expectedVersionNo')
    ).not.toBeInTheDocument();
    expect(screen.queryByLabelText('routeDigest')).not.toBeInTheDocument();
  });

  it('only allows changing the enabled state of a published profile version', async () => {
    const user = userEvent.setup();
    renderPage();

    await user.click(screen.getByRole('tab', { name: '资源配置' }));
    const row = await screen.findByRole('row', { name: /file-parse-small/ });
    await user.click(within(row).getByRole('button', { name: /编辑/ }));

    expect(await screen.findByLabelText('有效期（秒）')).toBeDisabled();
    await user.click(screen.getByRole('switch', { name: '启用' }));
    await user.click(screen.getByRole('button', { name: '发布' }));
    await user.click(await screen.findByRole('button', { name: '确认发布' }));

    await waitFor(() =>
      expect(
        sandboxConfigApiMock.publishSandboxProfileConfig
      ).toHaveBeenCalled()
    );
    expect(
      sandboxConfigApiMock.publishSandboxProfileConfig
    ).toHaveBeenCalledWith(
      'file-parse-small',
      1,
      expect.objectContaining({
        metadataScope: 'GLOBAL',
        ttlSeconds: '600',
        enabled: false,
        expectedVersionNo: '7'
      })
    );
    expect(
      sandboxConfigApiMock.publishSandboxProfileConfig.mock.calls[0]?.[2]
    ).not.toHaveProperty('digest');
  });

  it('prefills a new immutable template version without reusing optimistic-lock state', async () => {
    const user = userEvent.setup();
    renderPage();

    const row = await screen.findByRole('row', { name: /file-parse-python/ });
    await user.click(within(row).getByRole('button', { name: '新版本' }));

    expect(screen.getByLabelText('配置编码')).toBeDisabled();
    expect(screen.getByLabelText('配置编码')).toHaveValue('file-parse-python');
    const version = screen.getByLabelText('配置版本');
    expect(version).toHaveValue('2');
    const snapshot = screen.getByLabelText('模板运行契约（JSON）');
    expect(snapshot).toHaveValue(
      '{"runtimeContract":"saasforge-sandbox-runtime-v1","runtimeFamily":"PYTHON"}'
    );
    fireEvent.change(snapshot, {
      target: {
        value:
          '{"runtimeContract":"saasforge-sandbox-runtime-v1","runtimeFamily":"NODE"}'
      }
    });

    await user.click(screen.getByRole('button', { name: '发布' }));
    await user.click(await screen.findByRole('button', { name: '确认发布' }));

    await waitFor(() =>
      expect(
        sandboxConfigApiMock.publishSandboxTemplateConfig
      ).toHaveBeenCalledWith('file-parse-python', 2, {
        metadataScope: 'GLOBAL',
        templateSnapshot:
          '{"runtimeContract":"saasforge-sandbox-runtime-v1","runtimeFamily":"NODE"}',
        enabled: true,
        expectedVersionNo: '0'
      })
    );
  });

  it('publishes provider route snapshot without managed-function target fields', async () => {
    const user = userEvent.setup();
    renderPage();

    await user.click(screen.getByRole('tab', { name: '执行路由' }));
    const row = await screen.findByRole('row', { name: /file-parse-default/ });
    await user.click(within(row).getByRole('button', { name: /编辑/ }));

    expect(await screen.findByLabelText('函数编码')).toBeDisabled();
    expect(screen.getByText('全局共享 / file-parse-python / v1')).toBeVisible();
    await user.click(screen.getByRole('button', { name: '发布' }));
    await user.click(await screen.findByRole('button', { name: '确认发布' }));

    await waitFor(() =>
      expect(
        sandboxConfigApiMock.publishSandboxProviderRouteConfig
      ).toHaveBeenCalled()
    );
    expect(
      sandboxConfigApiMock.publishSandboxProviderRouteConfig
    ).toHaveBeenCalledWith(
      'file-parse-default',
      1,
      expect.objectContaining({
        providerCode: 'cloud-function',
        protocolVersion: 'sandbox-function-v1',
        routeSnapshot: '{"functionCode":"sandbox.protocol.dispatch"}',
        templateScope: 'GLOBAL',
        templateCode: 'file-parse-python',
        templateVersion: 1,
        expectedVersionNo: '3'
      })
    );
    expect(
      sandboxConfigApiMock.publishSandboxProviderRouteConfig.mock.calls[0]?.[2]
    ).not.toHaveProperty('routeDigest');
  });

  it('replaces a successful probe with a failure in the same drawer and can retry', async () => {
    const user = userEvent.setup();
    renderPage();
    await user.click(screen.getByRole('tab', { name: '执行路由' }));
    const row = await screen.findByRole('row', { name: /file-parse-default/ });
    await user.click(within(row).getByRole('button', { name: /编辑/ }));
    const drawer = within(screen.getByRole('dialog'));
    await user.click(drawer.getByRole('button', { name: '校验配置' }));
    expect(await drawer.findByText('配置校验通过')).toBeVisible();
    sandboxConfigApiMock.testSandboxProviderConnection.mockRejectedValueOnce(new Error('探测请求中断'));
    const test = drawer.getByRole('button', { name: '测试连接' });
    await user.click(test);
    expect(await drawer.findByText('探测请求中断')).toBeVisible();
    expect(drawer.queryByText('配置校验通过')).not.toBeInTheDocument();
    expect(test).toBeEnabled();
    await user.click(test);
    expect(await drawer.findByText('连接正常')).toBeVisible();
    expect(drawer.queryByText('探测请求中断')).not.toBeInTheDocument();
    expect(sandboxConfigApiMock.testSandboxProviderConnection).toHaveBeenCalledTimes(2);
    expect(sandboxConfigApiMock.publishSandboxProviderRouteConfig).not.toHaveBeenCalled();
  });

  it('locks the exact route during publish validation and unlocks after validation or write failure', async () => {
    const user = userEvent.setup();
    renderPage();
    await user.click(screen.getByRole('tab', { name: '执行路由' }));
    const row = await screen.findByRole('row', { name: /file-parse-default/ });
    await user.click(within(row).getByRole('button', { name: /编辑/ }));
    const drawer = within(screen.getByRole('dialog'));
    const enabled = drawer.getByRole('switch', { name: '启用' });
    const publish = drawer.getByRole('button', { name: '发布' });
    let reject!: (reason: Error) => void;
    sandboxConfigApiMock.validateSandboxProviderRoute.mockImplementationOnce(
      () => new Promise((_, fail) => { reject = fail; })
    );
    await user.click(publish);
    await waitFor(() => expect(sandboxConfigApiMock.validateSandboxProviderRoute).toHaveBeenCalledTimes(1));
    expect(enabled).toBeDisabled();
    expect(drawer.getByRole('button', { name: '关闭编辑' })).toBeDisabled();
    expect(drawer.getByRole('button', { name: '测试连接' })).toBeDisabled();
    await user.click(publish);
    expect(sandboxConfigApiMock.validateSandboxProviderRoute).toHaveBeenCalledTimes(1);
    await act(async () => reject(new Error('发布前校验中断')));
    expect(await drawer.findByText('发布前校验中断')).toBeVisible();
    expect(enabled).toBeEnabled();
    expect(screen.queryByText('确认发布沙箱配置？')).not.toBeInTheDocument();
    sandboxConfigApiMock.publishSandboxProviderRouteConfig.mockRejectedValueOnce(new Error('发布请求中断'));
    await user.click(publish);
    await user.click(await screen.findByRole('button', { name: '确认发布' }));
    expect(await drawer.findByText('发布请求中断')).toBeVisible();
    expect(drawer.queryByText('发布前校验中断')).not.toBeInTheDocument();
    expect(enabled).toBeEnabled();
    expect(enabled).toBeChecked();
    expect(sandboxConfigApiMock.publishSandboxProviderRouteConfig).toHaveBeenCalledTimes(1);
  });

  it('keeps a new version editable after a conflict without reloading the source version', async () => {
    sandboxConfigApiMock.publishSandboxTemplateConfig.mockRejectedValueOnce(new ApiError('validation', '版本冲突', 409));
    const user = userEvent.setup();
    renderPage();
    const row = await screen.findByRole('row', { name: /file-parse-python/ });
    await user.click(within(row).getByRole('button', { name: '新版本' }));
    const drawer = within(screen.getByRole('dialog'));
    const field = drawer.getByLabelText('模板运行契约（JSON）');
    fireEvent.change(field, { target: { value: '{"runtimeFamily":"PYTHON"}' } });
    const publish = drawer.getByRole('button', { name: '发布' });
    await user.click(publish);
    await user.click(await screen.findByRole('button', { name: '确认发布' }));
    expect(await drawer.findByText(/请检查配置编码和版本/)).toBeVisible();
    expect(drawer.queryByRole('button', { name: '重新载入最新配置' })).not.toBeInTheDocument();
    expect(field).toHaveValue('{"runtimeFamily":"PYTHON"}');
    const version = drawer.getByLabelText('配置版本');
    expect(version).toBeEnabled();
    fireEvent.change(version, { target: { value: '3' } });
    await user.click(publish);
    await user.click(await screen.findByRole('button', { name: '确认发布' }));
    await waitFor(() => expect(sandboxConfigApiMock.publishSandboxTemplateConfig).toHaveBeenLastCalledWith(
      'file-parse-python', 3, expect.objectContaining({ expectedVersionNo: '0', templateSnapshot: '{"runtimeFamily":"PYTHON"}' })
    ));
    expect(sandboxConfigApiMock.publishSandboxTemplateConfig).toHaveBeenCalledTimes(2);
  });

  it('locks edit identity and preserves a conflicted draft until explicit reload', async () => {
    sandboxConfigApiMock.publishSandboxProfileConfig.mockRejectedValueOnce(
      new ApiError('validation', 'conflict', 409)
    );
    const user = userEvent.setup();
    renderPage();
    await user.click(screen.getByRole('tab', { name: '资源配置' }));
    await user.click(
      within(
        await screen.findByRole('row', { name: /file-parse-small/ })
      ).getByRole('button', { name: /编辑/ })
    );
    expect(screen.getByLabelText('配置编码')).toBeDisabled();
    expect(screen.getByLabelText('配置版本')).toBeDisabled();
    await user.click(screen.getByRole('switch', { name: '启用' }));
    await user.click(screen.getByRole('button', { name: '发布' }));
    await user.click(await screen.findByRole('button', { name: '确认发布' }));
    expect(await screen.findByText(/草稿已保留/)).toBeInTheDocument();
    expect(screen.getByRole('switch', { name: '启用' })).not.toBeChecked();
    const drawer = within(screen.getByLabelText('配置编码').closest('[role="dialog"]')! as HTMLElement);
    sandboxConfigApiMock.listSandboxConfigCatalog.mockRejectedValueOnce(new Error('重新载入请求中断'));
    await user.click(drawer.getByRole('button', { name: '重新载入最新配置' }));
    await user.click(await screen.findByRole('button', { name: '放弃草稿并载入' }));
    expect(await drawer.findByText('重新载入请求中断')).toBeVisible();
    expect(drawer.getByRole('switch', { name: '启用' })).not.toBeChecked();
    expect(drawer.getByRole('button', { name: '发布' })).toBeDisabled();
    sandboxConfigApiMock.listSandboxConfigCatalog.mockResolvedValue({
      ...catalog(),
      profiles: [profile({ enabled: false, versionNo: '9' })]
    });
    await user.click(screen.getByRole('button', { name: '重新载入最新配置' }));
    await user.click(
      await screen.findByRole('button', { name: '放弃草稿并载入' })
    );
    await waitFor(() => expect(drawer.getByRole('button', { name: '发布' })).toBeEnabled());
    expect(drawer.getByRole('switch', { name: '启用' })).not.toBeChecked();
    expect(drawer.queryByText('重新载入请求中断')).not.toBeInTheDocument();
  });

  it('validates and probes a structured route and confirms abandoning unsaved edits', async () => {
    const user = userEvent.setup();
    renderPage();
    await user.click(screen.getByRole('tab', { name: '执行路由' }));
    await user.click(
      within(
        await screen.findByRole('row', { name: /file-parse-default/ })
      ).getByRole('button', { name: /编辑/ })
    );
    expect(screen.queryByLabelText('routeSnapshot')).not.toBeInTheDocument();
    expect(screen.getByLabelText('函数编码')).toBeDisabled();
    await user.click(screen.getByRole('button', { name: '校验配置' }));
    expect(await screen.findByText('配置校验通过')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '测试连接' }));
    expect(await screen.findByText('连接正常')).toBeInTheDocument();
    expect(
      sandboxConfigApiMock.testSandboxProviderConnection
    ).toHaveBeenCalledWith({
      metadataScope: 'GLOBAL',
      templateScope: 'GLOBAL',
      templateCode: 'file-parse-python',
      templateVersion: 1,
      providerCode: 'cloud-function',
      protocolVersion: 'sandbox-function-v1',
      routeId: '7301',
      routeSnapshot: '{"functionCode":"sandbox.protocol.dispatch"}'
    });
    await user.click(screen.getByRole('switch', { name: '启用' }));
    await user.click(screen.getByRole('button', { name: '关闭编辑' }));
    const abandon = await screen.findByRole('dialog', { name: '放弃未保存的修改？' });
    await waitFor(() => expect(within(abandon).getByRole('button', { name: '继续编辑' })).toHaveFocus());
    await user.keyboard('{Enter}');
    await waitFor(() => expect(abandon).not.toBeInTheDocument());
    await user.click(screen.getByRole('button', { name: '关闭编辑' }));
    const discard = await screen.findByRole('button', { name: '放弃修改' });
    await waitFor(() => expect(discard).toBeVisible());
    await user.click(discard);
    await waitFor(() => expect(screen.queryByRole('button', { name: '关闭编辑' })).not.toBeInTheDocument());
  });
});

function renderPage() {
  render(
    <AntdApp>
      <SandboxConfigsPage />
    </AntdApp>
  );
}

function catalog() {
  return {
    templates: [template()],
    profiles: [profile()],
    providerRoutes: [providerRoute()]
  };
}

function template(overrides: Record<string, unknown> = {}) {
  return {
    id: '7101',
    metadataScope: 'GLOBAL',
    appId: undefined,
    code: 'file-parse-python',
    version: 1,
    digest: 'sha256:' + 'a'.repeat(64),
    templateSnapshot:
      '{"runtimeContract":"saasforge-sandbox-runtime-v1","runtimeFamily":"PYTHON"}',
    enabled: true,
    publishedAt: '2026-09-04T03:00:00Z',
    createdAt: '2026-09-04T03:00:00Z',
    updatedAt: '2026-09-04T03:00:00Z',
    versionNo: '0',
    createdByType: 'SYSTEM',
    createdById: undefined,
    updatedByType: 'SYS_USER',
    updatedById: '1001',
    ...overrides
  };
}

function profile(overrides: Record<string, unknown> = {}) {
  return {
    ...template({ id: '7201', code: 'file-parse-small', versionNo: '7' }),
    ttlSeconds: '600',
    networkAllowed: false,
    backgroundProcessAllowed: false,
    enabled: true,
    ...overrides
  };
}

function providerRoute(overrides: Record<string, unknown> = {}) {
  return {
    ...template({ id: '7301', code: 'file-parse-default', versionNo: '3' }),
    templateScope: 'GLOBAL',
    templateAppId: undefined,
    templateCode: 'file-parse-python',
    templateVersion: 1,
    templateDigest: 'sha256:' + 'a'.repeat(64),
    providerCode: 'cloud-function',
    protocolVersion: 'sandbox-function-v1',
    routeDigest: 'sha256:' + 'b'.repeat(64),
    routeSnapshot: '{"functionCode":"sandbox.protocol.dispatch"}',
    ...overrides
  };
}
