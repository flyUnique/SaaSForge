import {
  act,
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
  within
} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App as AntdApp } from 'antd';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { SandboxesPage } from './SandboxesPage';

const sandboxApiMock = vi.hoisted(() => ({
  getSandbox: vi.fn(),
  listSandboxEvents: vi.fn(),
  listSandboxOperations: vi.fn(),
  listSandboxProcesses: vi.fn(),
  listSandboxes: vi.fn(),
  getSandboxOperation: vi.fn(),
  createSandbox: vi.fn(),
  sandboxLifecycleAction: vi.fn(),
  reconcileSandboxOperation: vi.fn(),
  terminateSandbox: vi.fn()
}));

vi.mock('../../shared/api/sandboxApi', () => sandboxApiMock);
const configApiMock = vi.hoisted(() => ({
  listSandboxConfigCatalog: vi.fn(),
  listSandboxProviders: vi.fn()
}));
vi.mock('../../shared/api/sandboxConfigApi', () => configApiMock);
const auth = vi.hoisted(() => ({ permissions: new Set<string>() }));
vi.mock('../../features/auth/AuthProvider', () => ({
  useAuth: () => ({
    isAuthenticated: true,
    permissionsSet: auth.permissions,
    rolesSet: new Set<string>()
  })
}));

describe('SandboxesPage', () => {
  beforeEach(() => {
    auth.permissions = new Set([
      'sandbox:instance:read',
      'sandbox:instance:operate',
      'sandbox:config:read',
      'sandbox:operation:reconcile'
    ]);
    configApiMock.listSandboxConfigCatalog.mockResolvedValue({
      templates: [
        { code: 'python', version: 1, metadataScope: 'GLOBAL', digest: 'template-v1', enabled: true }
      ],
      profiles: [{ code: 'default', version: 1, metadataScope: 'GLOBAL' }],
      providerRoutes: [
        {
          code: 'local',
          version: 1,
          metadataScope: 'GLOBAL',
          templateScope: 'GLOBAL',
          templateCode: 'python',
          templateVersion: 1,
          templateDigest: 'template-v1',
          enabled: true,
          providerCode: 'opensandbox',
          protocolVersion: 'opensandbox-v1'
        }
      ]
    });
    configApiMock.listSandboxProviders.mockResolvedValue([
      {
        providerCode: 'opensandbox',
        protocolVersion: 'opensandbox-v1',
        routeFields: [],
        allowedScopes: ['GLOBAL', 'APP'],
        initialRouteSnapshot: '{}',
        supportedOperations: []
      }
    ]);
    sandboxApiMock.createSandbox.mockResolvedValue(sandbox());
    sandboxApiMock.sandboxLifecycleAction.mockResolvedValue(
      sandbox({ status: 'PAUSING', versionNo: '4' })
    );
    sandboxApiMock.listSandboxes.mockResolvedValue({
      items: [sandbox()],
      nextCursor: null
    });
    sandboxApiMock.getSandbox.mockResolvedValue(sandbox());
    sandboxApiMock.listSandboxProcesses.mockResolvedValue({
      items: [process()],
      nextCursor: null
    });
    sandboxApiMock.listSandboxEvents.mockResolvedValue({
      items: [event()],
      nextCursor: null
    });
    sandboxApiMock.listSandboxOperations.mockResolvedValue({
      items: [operation()],
      nextCursor: null
    });
    sandboxApiMock.terminateSandbox.mockResolvedValue(
      sandbox({ status: 'TERMINATED', versionNo: '4' })
    );
    sandboxApiMock.reconcileSandboxOperation.mockResolvedValue(operation());
  });

  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
    vi.useRealTimers();
  });

  it('loads sandbox list and opens detail drawer with processes and events', async () => {
    const user = userEvent.setup();
    renderPage();

    const header = screen.getByRole('heading', { level: 1, name: '沙箱运行时' }).closest('header')!;
    expect(within(header).getByRole('button', { name: '新建沙箱' })).toBeInTheDocument();
    const list = screen.getByRole('region', { name: '沙箱实例' });
    expect(within(list).queryByText('沙箱实例')).not.toBeInTheDocument();
    const row = await within(list).findByRole('row', { name: /run-1/ });
    expect(within(row).getByText('运行中')).toBeInTheDocument();
    expect(within(row).getByText('cloud-function')).toBeInTheDocument();

    await user.click(within(row).getByRole('button', { name: /查看/ }));

    expect(await screen.findByText('沙箱详情')).toBeInTheDocument();
    expect(screen.getByText('进程')).toBeInTheDocument();
    expect(screen.getByText('事件')).toBeInTheDocument();
    expect(await screen.findByText('任务已取消')).toBeInTheDocument();
    await user.click(screen.getByRole('tab', { name: '进程' }));
    expect(await screen.findByText('8001')).toBeInTheDocument();
    await user.click(screen.getByRole('tab', { name: '事件' }));
    expect(await screen.findByText('PROCESS_START')).toBeInTheDocument();
    expect(screen.getByText(/9007199254740993/)).toHaveTextContent('0.1234567890123456789');
  });

  it('opens a direct instance link even when it is not in the current list page', async () => {
    sandboxApiMock.listSandboxes.mockResolvedValue({
      items: [],
      nextCursor: null
    });
    renderPage('/?sandboxId=7001');
    expect(await screen.findByText('沙箱详情')).toBeInTheDocument();
    expect(await screen.findByText(/agent:run-1/)).toBeInTheDocument();
  });

  it('locates an instance by exact ID and preserves unrelated query parameters', async () => {
    const user = userEvent.setup();
    renderPage('/?source=workflow');
    await user.type(screen.getByLabelText('沙箱 ID'), '7001');
    await user.click(screen.getByRole('button', { name: /查询/ }));
    expect(await screen.findByText('沙箱详情')).toBeInTheDocument();
    expect(screen.getByTestId('location')).toHaveTextContent('source=workflow');
    expect(screen.getByTestId('location')).toHaveTextContent('sandboxId=7001');
  });

  it.each([
    { templateVersion: 2 },
    { templateDigest: 'moved' },
    { templateScope: 'APP', templateAppId: '2' },
    { templateCode: 'node' }
  ])('does not pair a template with a mismatching route binding %j', async mismatch => {
    const catalog = await configApiMock.listSandboxConfigCatalog();
    configApiMock.listSandboxConfigCatalog.mockResolvedValue({
      ...catalog, providerRoutes: [{ ...catalog.providerRoutes[0], ...mismatch }]
    });
    const user = userEvent.setup();
    renderPage();
    await user.click(screen.getByRole('button', { name: '新建沙箱' }));
    expect(await screen.findByText(/所选模板版本没有可用的执行路由/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '确认创建' })).toBeDisabled();
    expect(sandboxApiMock.createSandbox).not.toHaveBeenCalled();
  });

  it('creates a sandbox from published configuration without client actor or owner fields', async () => {
    const user = userEvent.setup();
    renderPage();
    await user.click(screen.getByRole('button', { name: '新建沙箱' }));
    await user.click(await screen.findByRole('button', { name: '确认创建' }));
    await waitFor(() =>
      expect(sandboxApiMock.createSandbox).toHaveBeenCalledWith(
        expect.objectContaining({
          templateCode: 'python',
          templateVersion: 1,
          profileCode: 'default',
          profileVersion: 1,
          providerRouteCode: 'local',
          providerRouteVersion: 1
        })
      )
    );
    expect(sandboxApiMock.createSandbox.mock.calls[0][0]).not.toHaveProperty(
      'actorId'
    );
    expect(sandboxApiMock.createSandbox.mock.calls[0][0]).not.toHaveProperty(
      'ownerRef'
    );
    expect(await screen.findByText('沙箱详情')).toBeInTheDocument();
  });

  it.each([
    { providerCode: 'cloud-function-e2b', protocolVersion: 'opensandbox-v1' },
    { providerCode: 'opensandbox', protocolVersion: 'obsolete-protocol' }
  ])(
    'excludes unavailable route $providerCode/$protocolVersion before selecting a create default',
    async (unavailable) => {
      const catalog = await configApiMock.listSandboxConfigCatalog();
      configApiMock.listSandboxConfigCatalog.mockResolvedValue({
        ...catalog,
        providerRoutes: [
          { ...catalog.providerRoutes[0], code: 'unavailable', ...unavailable },
          catalog.providerRoutes[0]
        ]
      });
      const user = userEvent.setup();
      renderPage();
      await user.click(screen.getByRole('button', { name: '新建沙箱' }));
      const submit = await screen.findByRole('button', { name: '确认创建' });
      await waitFor(() => expect(submit).toBeEnabled());
      await user.click(submit);
      await waitFor(() =>
        expect(sandboxApiMock.createSandbox).toHaveBeenCalledWith(
          expect.objectContaining({ providerRouteCode: 'local' })
        )
      );
    }
  );

  it.each([
    {
      enabled: false,
      providerCode: 'opensandbox',
      protocolVersion: 'opensandbox-v1'
    },
    {
      enabled: true,
      providerCode: 'missing-provider',
      protocolVersion: 'opensandbox-v1'
    },
    {
      enabled: true,
      providerCode: 'opensandbox',
      protocolVersion: 'obsolete-protocol'
    }
  ])(
    'does not fall back to a GLOBAL route shadowed by unusable APP route $providerCode/$protocolVersion/$enabled',
    async (override) => {
      const catalog = await configApiMock.listSandboxConfigCatalog();
      configApiMock.listSandboxConfigCatalog.mockResolvedValue({
        ...catalog,
        providerRoutes: [
          catalog.providerRoutes[0],
          {
            ...catalog.providerRoutes[0],
            metadataScope: 'APP',
            ...override
          }
        ]
      });
      const user = userEvent.setup();
      renderPage();
      await user.click(screen.getByRole('button', { name: '新建沙箱' }));
      expect(await screen.findByText(/没有可用执行路由/)).toBeInTheDocument();
      expect(screen.getByRole('button', { name: '确认创建' })).toBeDisabled();
      expect(sandboxApiMock.createSandbox).not.toHaveBeenCalled();
    }
  );

  it('reports provider catalog errors instead of treating them as an empty provider list', async () => {
    configApiMock.listSandboxProviders.mockRejectedValue(
      new Error('服务目录暂不可用')
    );
    const user = userEvent.setup();
    renderPage();
    await user.click(screen.getByRole('button', { name: '新建沙箱' }));
    expect(
      await screen.findByText(/加载失败.*服务目录暂不可用/)
    ).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '确认创建' })).toBeDisabled();
    expect(screen.queryByText(/没有可用执行路由/)).not.toBeInTheDocument();
  });

  it('requires both operate and configuration read permission to create', async () => {
    auth.permissions = new Set([
      'sandbox:instance:read',
      'sandbox:config:read'
    ]);
    renderPage();
    expect(
      screen.queryByRole('button', { name: '新建沙箱' })
    ).not.toBeInTheDocument();
    expect(
      await screen.findByRole('row', { name: /run-1/ })
    ).toBeInTheDocument();
  });

  it('keeps interaction controls unavailable until the sandbox is running', async () => {
    sandboxApiMock.getSandbox.mockResolvedValue(sandbox({ status: 'PAUSED' }));
    renderPage('/?sandboxId=7001&sandboxTab=interaction');
    expect(
      await screen.findByRole('button', { name: '启动进程' })
    ).toBeDisabled();
    expect(
      screen.getByText(
        '当前沙箱已暂停，请先恢复后再操作；历史操作结果仍可查看。'
      )
    ).toBeInTheDocument();
  });

  it('requests pause with the displayed data version and updates the detail', async () => {
    const user = userEvent.setup();
    renderPage('/?sandboxId=7001');
    await user.click(await screen.findByRole('button', { name: '暂停沙箱' }));
    await waitFor(() =>
      expect(sandboxApiMock.sandboxLifecycleAction).toHaveBeenCalledWith(
        '7001',
        expect.objectContaining({ action: 'PAUSE', expectedVersionNo: '3' })
      )
    );
    expect(await screen.findByText('暂停中')).toBeInTheDocument();
  });

  it('keeps the accepted pause across an older poll and shows the next confirmed version', async () => {
    vi.useFakeTimers();
    renderPage('/?sandboxId=7001');
    await act(async () => {});
    const pause = screen.getByRole('button', { name: '暂停沙箱' });
    await act(async () => { fireEvent.click(pause); });
    expect(screen.getByText('暂停中')).toBeInTheDocument();
    await act(async () => { await vi.advanceTimersByTimeAsync(5000); });
    expect(sandboxApiMock.getSandbox).toHaveBeenCalledTimes(2);
    expect(screen.getByText('暂停中')).toBeInTheDocument();
    expect(pause).toBeDisabled();

    sandboxApiMock.getSandbox.mockResolvedValue(sandbox({ status: 'PAUSED', versionNo: '5' }));
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '刷新详情' })); });
    expect(screen.getByText('已暂停')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '恢复沙箱' })).toBeEnabled();
  });

  it('loads a specifically linked operation outside the first operation page', async () => {
    sandboxApiMock.getSandboxOperation.mockResolvedValue(
      operation({
        operationId: '9999',
        id: '9999',
        safeErrorCode: 'SANDBOX_ACCEPTANCE_UNKNOWN'
      })
    );
    renderPage('/?sandboxId=7001&operationId=9999');
    expect(
      await screen.findByText('SANDBOX_ACCEPTANCE_UNKNOWN')
    ).toBeInTheDocument();
    expect(sandboxApiMock.getSandboxOperation).toHaveBeenCalledWith(
      '7001',
      '9999'
    );
    expect(sandboxApiMock.listSandboxOperations).not.toHaveBeenCalled();
  });

  it('stops polling visited operation tabs after switching to processes', async () => {
    vi.useFakeTimers();
    renderPage('/?sandboxId=7001');
    await act(async () => {});
    expect(screen.getByText('任务已取消')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('tab', { name: '进程' }));
    await act(async () => {});
    expect(screen.getByText('8001')).toBeInTheDocument();
    const operationCalls =
      sandboxApiMock.listSandboxOperations.mock.calls.length;
    const processCalls = sandboxApiMock.listSandboxProcesses.mock.calls.length;
    await act(async () => {
      vi.advanceTimersByTime(10000);
    });
    expect(sandboxApiMock.listSandboxOperations.mock.calls.length).toBe(
      operationCalls
    );
    expect(
      sandboxApiMock.listSandboxProcesses.mock.calls.length
    ).toBeGreaterThan(processCalls);
  });

  it('renders and filters with backend sandbox lifecycle statuses', async () => {
    sandboxApiMock.listSandboxes.mockResolvedValueOnce({
      items: [sandbox({ status: 'PROVISIONING' })],
      nextCursor: null
    });
    const user = userEvent.setup();
    renderPage();

    const row = await screen.findByRole('row', { name: /run-1/ });
    expect(within(row).getByText('供应中')).toBeInTheDocument();

    await user.click(screen.getByLabelText('状态'));
    await user.click(await screen.findByTitle('已终止'));
    await user.click(screen.getByRole('button', { name: /查询/ }));

    await waitFor(() =>
      expect(sandboxApiMock.listSandboxes).toHaveBeenLastCalledWith(
        expect.objectContaining({
          status: 'TERMINATED'
        })
      )
    );
  });

  it('filters by provider and status using selection controls', async () => {
    const user = userEvent.setup();
    renderPage();

    await screen.findByRole('row', { name: /run-1/ });
    await user.click(screen.getByLabelText('执行服务'));
    await user.click(await screen.findByTitle('E2B'));
    await user.click(screen.getByLabelText('状态'));
    await user.click(await screen.findByTitle('失败'));
    await user.click(screen.getByRole('button', { name: /查询/ }));

    await waitFor(() =>
      expect(sandboxApiMock.listSandboxes).toHaveBeenLastCalledWith(
        expect.objectContaining({
          providerCode: 'e2b',
          status: 'FAILED'
        })
      )
    );
  });

  it('offers every implemented sandbox provider in the provider filter', async () => {
    const user = userEvent.setup();
    renderPage();

    await screen.findByRole('row', { name: /run-1/ });
    await user.click(screen.getByLabelText('执行服务'));

    expect(await screen.findByTitle('云函数')).toBeInTheDocument();
    expect(screen.getByTitle('OpenSandbox')).toBeInTheDocument();
    expect(screen.getByTitle('E2B')).toBeInTheDocument();
  });

  it('terminates with expected version and refreshes the selected detail', async () => {
    const user = userEvent.setup();
    renderPage();

    const row = await screen.findByRole('row', { name: /run-1/ });
    await user.click(within(row).getByRole('button', { name: /查看/ }));
    await screen.findByText('沙箱详情');
    await user.click(screen.getByRole('button', { name: /终止沙箱/ }));
    expect(sandboxApiMock.terminateSandbox).not.toHaveBeenCalled();
    await user.type(screen.getByLabelText('终止原因'), '任务已取消');
    sandboxApiMock.getSandbox.mockResolvedValue(sandbox({ versionNo: '8' }));
    await user.click(screen.getByRole('button', { name: '确认终止' }));

    await waitFor(() =>
      expect(sandboxApiMock.terminateSandbox).toHaveBeenCalledWith(
        '7001',
        expect.objectContaining({
          expectedVersionNo: '8',
          reason: '任务已取消'
        })
      )
    );
    await waitFor(() =>
      expect(screen.getAllByText('已终止').length).toBeGreaterThan(0)
    );
  });

  it('reconciles a specific unknown operation using its own version, not the oldest event or instance', async () => {
    const user = userEvent.setup();
    renderPage();
    await user.click(
      within(await screen.findByRole('row', { name: /run-1/ })).getByRole(
        'button',
        { name: /查看/ }
      )
    );
    await user.click(await screen.findByRole('button', { name: '对账' }));
    await waitFor(() =>
      expect(sandboxApiMock.reconcileSandboxOperation).toHaveBeenCalledWith(
        '7001',
        '9002',
        { expectedVersionNo: '17' }
      )
    );
    expect(
      await screen.findByText('已提交对账请求，结果以刷新后的操作状态为准')
    ).toBeInTheDocument();
    expect(screen.queryByText(/对账完成/)).not.toBeInTheDocument();
  });

  it('keeps the selected operation page after refreshing details and supports process and event cursors', async () => {
    sandboxApiMock.listSandboxOperations.mockImplementation((_id, query) =>
      Promise.resolve({
        items: query.cursor
          ? [
              {
                ...operation(),
                id: '8999',
                operationId: '8999',
                status: 'SUCCEEDED'
              }
            ]
          : [operation()],
        nextCursor: query.cursor ? undefined : '9000'
      })
    );
    sandboxApiMock.listSandboxProcesses.mockResolvedValue({
      items: [process()],
      nextCursor: '8000'
    });
    sandboxApiMock.listSandboxEvents.mockResolvedValue({
      items: [event()],
      nextCursor: '12'
    });
    const user = userEvent.setup();
    renderPage();
    await user.click(
      within(await screen.findByRole('row', { name: /run-1/ })).getByRole(
        'button',
        { name: /查看/ }
      )
    );
    await user.click(await screen.findByRole('button', { name: '操作下一页' }));
    expect(
      await screen.findByRole('row', { name: /8999/ })
    ).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '对账' })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: '刷新详情' }));
    await waitFor(() =>
      expect(sandboxApiMock.listSandboxOperations).toHaveBeenLastCalledWith(
        '7001',
        { cursor: '9000', limit: 20 }
      )
    );
    expect(
      await screen.findByRole('row', { name: /8999/ })
    ).toBeInTheDocument();
    await user.click(screen.getByRole('tab', { name: '进程' }));
    await user.click(await screen.findByRole('button', { name: '进程下一页' }));
    await waitFor(() =>
      expect(sandboxApiMock.listSandboxProcesses).toHaveBeenLastCalledWith(
        '7001',
        { cursor: '8000', limit: 20 }
      )
    );
    await user.click(screen.getByRole('tab', { name: '事件' }));
    await user.click(await screen.findByRole('button', { name: '事件下一页' }));
    await waitFor(() =>
      expect(sandboxApiMock.listSandboxEvents).toHaveBeenLastCalledWith(
        '7001',
        { afterSequence: '12', limit: 20 }
      )
    );
  });
});

function LocationProbe() {
  return <output data-testid="location">{useLocation().search}</output>;
}

function renderPage(path = '/') {
  render(
    <AntdApp>
      <MemoryRouter initialEntries={[path]}>
        <SandboxesPage />
        <LocationProbe />
      </MemoryRouter>
    </AntdApp>
  );
}

function sandbox(overrides: Record<string, unknown> = {}) {
  return {
    id: '7001',
    sandboxId: '7001',
    ownerType: 'agent',
    ownerRef: 'run-1',
    templateCode: 'python',
    templateVersion: 1,
    templateDigest: 'sha256:' + 'a'.repeat(64),
    profileCode: 'default',
    profileVersion: 1,
    profileDigest: 'sha256:' + 'b'.repeat(64),
    providerCode: 'cloud-function',
    protocolVersion: 'sandbox-function-v1',
    providerRouteDigest: 'sha256:' + 'c'.repeat(64),
    status: 'RUNNING',
    fencingToken: '7',
    versionNo: '3',
    expiresAt: '2026-09-03T12:00:00Z',
    createdAt: '2026-09-03T10:00:00Z',
    updatedAt: '2026-09-03T10:05:00Z',
    ...overrides
  };
}

function process() {
  return {
    id: '8001',
    processId: '8001',
    sandboxId: '7001',
    operationId: '9001',
    status: 'EXITED',
    exitCode: 0,
    versionNo: '2',
    createdAt: '2026-09-03T10:01:00Z',
    updatedAt: '2026-09-03T10:02:00Z'
  };
}

function event() {
  return {
    id: '9101',
    eventId: '9101',
    sandboxId: '7001',
    operationId: '9001',
    sequence: '12',
    providerEventId: 'event-1',
    operationType: 'PROCESS_START',
    eventDigest: 'sha256:' + 'd'.repeat(64),
    payloadJson: '{"status":"EXITED","ref":9007199254740993,"duration":0.1234567890123456789}',
    createdAt: '2026-09-03T10:02:00Z'
  };
}

function operation(overrides: Record<string, unknown> = {}) {
  return {
    origin: { actorType: 'SYS_USER', actorId: '99', reason: '任务已取消' },
    id: '9002',
    operationId: '9002',
    versionNo: '17',
    sandboxId: '7001',
    operationType: 'SANDBOX_CREATE',
    status: 'UNKNOWN',
    idempotencyKey: 'create-7001',
    requestDigest: 'sha256:' + 'e'.repeat(64),
    safeErrorCode: 'SANDBOX_TIMEOUT',
    createdAt: '2026-09-03T10:00:00Z',
    updatedAt: '2026-09-03T10:00:30Z',
    ...overrides
  };
}
