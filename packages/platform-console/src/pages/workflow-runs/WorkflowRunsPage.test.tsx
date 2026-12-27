vi.mock('../../features/auth/AuthProvider', () => ({ useAuth: () => ({ me: { app: { appId: '2' }, tenant: { tenantId: '9', tenantType: 'ADMIN' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: 'Fixture', userType: 'INTERNAL' as const }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const }, sessionVersion: 'test-session', rolesSet: new Set(['SUPER_ADMIN']), permissionsSet: new Set<string>(), isAuthenticated: true }) }));
import { act, cleanup, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App as AntdApp } from 'antd';
import type { ReactNode } from 'react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { ApiError } from '../../shared/api/httpClient';
import { WorkflowRunsPage } from './WorkflowRunsPage';

const workflowRunApiMock = vi.hoisted(() => ({
  dispatchWorkflowRun: vi.fn(),
  getWorkflowRun: vi.fn(),
  getWorkflowRunRuntime: vi.fn(),
  listWorkflowRuns: vi.fn()
}));

const workflowTemplateApiMock = vi.hoisted(() => ({
  listWorkflowTemplates: vi.fn()
}));

const deniedPermissions = vi.hoisted(() => new Set<string>());

vi.mock('../../shared/api/workflowRunApi', () => workflowRunApiMock);
vi.mock('../../features/permissions/usePermission', () => ({
  usePermission: (permissions: string[]) => permissions.some((permission) => !deniedPermissions.has(permission))
}));
vi.mock('../../shared/api/workflowTemplateApi', () => workflowTemplateApiMock);
vi.mock('../../features/permissions/PermissionGate', () => ({
  PermissionGate: ({ children, permissions }: { children: ReactNode; permissions: string[] }) => permissions.some((permission) => !deniedPermissions.has(permission)) ? <>{children}</> : null
}));

describe('WorkflowRunsPage', () => {
  beforeEach(() => {
    deniedPermissions.clear();
    workflowRunApiMock.listWorkflowRuns.mockResolvedValue(runPage());
    workflowRunApiMock.getWorkflowRun.mockResolvedValue(runtimeResponse().run);
    workflowRunApiMock.getWorkflowRunRuntime.mockReset().mockResolvedValue(runtimeResponse());
    workflowRunApiMock.dispatchWorkflowRun.mockResolvedValue(runtimeResponse().run);
    workflowTemplateApiMock.listWorkflowTemplates.mockResolvedValue(templatePage());
  });

  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
  });

  it('loads runs from the current scope and opens runtime facts from a row action', async () => {
    const user = userEvent.setup();
    renderPage();

    const row = await screen.findByRole('row', { name: /agent-onboarding/ });
    expect(within(row).getByText('agent-onboarding · v2')).toBeInTheDocument();
    expect(screen.getByPlaceholderText('输入工作流运行 ID')).toBeInTheDocument();
    expect(screen.getByLabelText('工作流模板')).toBeInTheDocument();

    await user.click(within(row).getByRole('button', { name: /更多操作/ }));
    await user.click(await screen.findByRole('menuitem', { name: /查看运行事实/ }));

    expect(await screen.findByText('等待处理 1')).toBeInTheDocument();
    expect(screen.getByText('collect')).toBeInTheDocument();
    expect(within(row).getByRole('link', { name: '查看 / 办理' })).toHaveAttribute(
      'href',
      '/platform/workflow-runs/9201/runtime'
    );
    await waitFor(() => expect(workflowRunApiMock.listWorkflowRuns).toHaveBeenCalledWith({
      pageNo: 1,
      pageSize: 20
    }));
    expect(workflowTemplateApiMock.listWorkflowTemplates).toHaveBeenCalledWith({ metadataScope: 'APP', pageNo: 1, pageSize: 100 }, expect.any(AbortSignal));
    expect(workflowTemplateApiMock.listWorkflowTemplates).toHaveBeenCalledWith({ metadataScope: 'TENANT', pageNo: 1, pageSize: 100 }, expect.any(AbortSignal));
  });

  it('keeps the successful scope and retries only unavailable workflow templates', async () => {
    const user = userEvent.setup();
    workflowTemplateApiMock.listWorkflowTemplates.mockRejectedValueOnce(new Error('read failed'));
    renderPage();
    const retry = await screen.findByRole('button', { name: '重试加载工作流模板' });
    expect(await screen.findByRole('row', { name: /代理入驻/ })).toBeInTheDocument();
    const id = screen.getByLabelText('运行 ID');
    await user.type(id, '772');
    await user.click(retry);
    await waitFor(() => expect(screen.queryByText('工作流模板选项加载失败')).not.toBeInTheDocument());
    expect(workflowTemplateApiMock.listWorkflowTemplates.mock.calls.map(([params]) => params.metadataScope))
      .toEqual(['APP', 'TENANT', 'APP']);
    expect(id).toHaveValue('772');
    expect(workflowRunApiMock.listWorkflowRuns).toHaveBeenCalledTimes(1);
  });

  it('pages only the unfinished scope and keeps the published tenant template on duplicate codes', async () => {
    const user = userEvent.setup();
    const base = templatePage();
    const template = base.items[0];
    workflowTemplateApiMock.listWorkflowTemplates.mockImplementation(async ({ metadataScope, pageNo }) => {
      if (metadataScope === 'TENANT') return { ...base, items: [{ ...template, flowName: '租户已发布' }] };
      if (pageNo === 1) return { ...base, hasNext: true, items: [{ ...template, flowCode: 'first-page' }] };
      return { ...base, pageNo, items: [template, { ...template, flowCode: 'second-page', flowName: '后续模板' }] };
    });
    renderPage();
    expect(await screen.findByRole('row', { name: /租户已发布/ })).toBeVisible();
    const picker = screen.getByLabelText('工作流模板');
    await user.click(picker);
    const more = await screen.findByRole('button', { name: '加载更多工作流模板' });
    expect(more).toHaveAttribute('aria-keyshortcuts', 'PageDown');
    await user.keyboard('{PageDown}');
    expect(await screen.findByText('后续模板 · second-page')).toBeVisible();
    expect(screen.queryByText('代理入驻 · agent-onboarding')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '加载更多工作流模板' })).not.toBeInTheDocument();
    expect(workflowTemplateApiMock.listWorkflowTemplates.mock.calls.map(([params]) => [params.metadataScope, params.pageNo]))
      .toEqual([['APP', 1], ['TENANT', 1], ['APP', 2]]);
    expect(picker).toHaveFocus();
    await user.click(screen.getByText('后续模板 · second-page'));
    await user.click(screen.getByRole('button', { name: /查\s*询/ }));
    await waitFor(() => expect(workflowRunApiMock.listWorkflowRuns).toHaveBeenLastCalledWith(
      expect.objectContaining({ flowCode: 'second-page' })
    ));
  });

  it('cancels pending template reads when the directory is closed', async () => {
    workflowTemplateApiMock.listWorkflowTemplates.mockImplementation(() => new Promise(() => {}));
    renderPage();
    await waitFor(() => expect(workflowTemplateApiMock.listWorkflowTemplates).toHaveBeenCalledTimes(2));
    const signals = workflowTemplateApiMock.listWorkflowTemplates.mock.calls.map(([, signal]) => signal);
    expect(signals.every(signal => signal && !signal.aborted)).toBe(true);
    cleanup();
    expect(signals.every(signal => signal.aborted)).toBe(true);
  });

  it('uses a friendly template name and one primary runtime entry without fetching individual run details', async () => {
    renderPage();
    const row = await screen.findByRole('row', { name: /代理入驻/ });
    expect(within(row).getByText('代理入驻').closest('strong')).not.toBeNull();
    expect(within(row).getByText('运行中')).toBeInTheDocument();
    expect(within(row).getAllByRole('link')).toHaveLength(1);
    expect(within(row).getByRole('link', { name: '查看 / 办理' })).toHaveAttribute('href', '/platform/workflow-runs/9201/runtime');
    expect(within(row).queryByRole('button', { name: /查看运行事实|重新调度/ })).not.toBeInTheDocument();
    expect(workflowRunApiMock.getWorkflowRunRuntime).not.toHaveBeenCalled();
    expect(workflowRunApiMock.getWorkflowRun).not.toHaveBeenCalled();
  });

  it.each(['COMPLETED', 'CANCELLED'])('does not offer rescheduling for a %s run', async (status) => {
    workflowRunApiMock.listWorkflowRuns.mockResolvedValue({ ...runPage(), items: [{ ...runtimeResponse().run, status }] });
    const user = userEvent.setup();
    renderPage();
    const row = await screen.findByRole('row', { name: /agent-onboarding/ });
    expect(within(row).getByRole('link', { name: '查看' })).toHaveAttribute('href', '/platform/workflow-runs/9201/runtime');
    await user.click(within(row).getByRole('button', { name: /更多操作/ }));
    expect(await screen.findByRole('menuitem', { name: /查看运行事实/ })).toBeInTheDocument();
    expect(screen.queryByRole('menuitem', { name: /重新调度/ })).not.toBeInTheDocument();
  });

  it('keeps rescheduling hidden without permission', async () => {
    deniedPermissions.add('workflow:run:dispatch');
    const user = userEvent.setup();
    renderPage();
    const row = await screen.findByRole('row', { name: /agent-onboarding/ });
    await user.click(within(row).getByRole('button', { name: /更多操作/ }));
    expect(await screen.findByRole('menuitem', { name: /查看运行事实/ })).toBeInTheDocument();
    expect(screen.queryByRole('menuitem', { name: /重新调度/ })).not.toBeInTheDocument();
    expect(workflowRunApiMock.dispatchWorkflowRun).not.toHaveBeenCalled();
  });

  it('restores run filters and pagination and passes the return URL to the runtime page', async () => {
    const user = userEvent.setup();
    renderPage('/platform/workflow-runs?flowCode=agent-onboarding&status=ACTIVE&pageNo=2&pageSize=50');
    const row = await screen.findByRole('row', { name: /agent-onboarding/ });
    expect(workflowRunApiMock.listWorkflowRuns).toHaveBeenCalledWith({
      flowCode: 'agent-onboarding', status: 'ACTIVE', pageNo: 2, pageSize: 50,
      createdFrom: undefined, createdTo: undefined
    });
    await user.click(within(row).getByRole('link', { name: '查看 / 办理' }));
    expect(await screen.findByTestId('return-to')).toHaveTextContent('/platform/workflow-runs?');
    expect(screen.getByTestId('return-to')).toHaveTextContent('pageNo=2');
    expect(screen.getByTestId('return-to')).toHaveTextContent('pageSize=50');
  });

  it('leaves the run unchanged when rescheduling confirmation is cancelled', async () => {
    const user = userEvent.setup();
    renderPage();
    const row = await screen.findByRole('row', { name: /agent-onboarding/ });
    await user.click(within(row).getByRole('button', { name: /更多操作/ }));
    await user.click(await screen.findByRole('menuitem', { name: /重新调度/ }));
    await user.click(await screen.findByRole('button', { name: /取\s*消/ }));
    expect(workflowRunApiMock.dispatchWorkflowRun).not.toHaveBeenCalled();
  });

  it('keeps a failed rescheduling confirmation available for retry', async () => {
    const user = userEvent.setup();
    workflowRunApiMock.dispatchWorkflowRun.mockRejectedValueOnce(new Error('dispatch failed'));
    renderPage();
    await user.click(await screen.findByRole('button', { name: /更多操作/ }));
    await user.click(await screen.findByRole('menuitem', { name: /重新调度/ }));
    const dialog = await screen.findByRole('dialog');
    await user.click(within(dialog).getByRole('button', { name: '确定调度' }));
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('工作流重新调度失败');
    await user.click(within(dialog).getByRole('button', { name: '确定调度' }));
    await waitFor(() => expect(workflowRunApiMock.dispatchWorkflowRun).toHaveBeenCalledTimes(2));
    expect(workflowRunApiMock.dispatchWorkflowRun.mock.calls[0]).toEqual(workflowRunApiMock.dispatchWorkflowRun.mock.calls[1]);
    await waitFor(() => expect(dialog).not.toBeInTheDocument());
  });

  it('clears restored run filters instead of restoring the initial query on reset', async () => {
    const user = userEvent.setup();
    renderPage('/platform/workflow-runs?runId=9201&flowCode=agent-onboarding&status=ACTIVE&pageNo=2&pageSize=50');
    await screen.findByRole('row', { name: /agent-onboarding/ });
    await user.click(screen.getByRole('button', { name: /重\s*置/ }));
    expect(screen.getByPlaceholderText('输入工作流运行 ID')).toHaveValue('');
    expect(screen.queryByText('代理入驻 · agent-onboarding')).not.toBeInTheDocument();
    await waitFor(() => expect(workflowRunApiMock.listWorkflowRuns).toHaveBeenLastCalledWith({
      pageNo: 1, pageSize: 50, flowCode: undefined, status: undefined, createdFrom: undefined, createdTo: undefined
    }));
  });

  it('uses safe query defaults when a saved URL contains invalid filters or page numbers', async () => {
    renderPage('/platform/workflow-runs?status=UNKNOWN&pageNo=-2&pageSize=200&createdFrom=invalid');
    await screen.findByRole('row', { name: /agent-onboarding/ });
    expect(workflowRunApiMock.listWorkflowRuns).toHaveBeenCalledWith({
      pageNo: 1, pageSize: 20, flowCode: undefined, status: undefined, createdFrom: undefined, createdTo: undefined
    });
  });

  it('allows start-only operators without requesting runs or templates even on a saved URL', () => {
    deniedPermissions.add('workflow:run:runtime-read');
    deniedPermissions.add('workflow:run:read');
    deniedPermissions.add('workflow:template:edit');
    renderPage('/platform/workflow-runs?runId=9201');
    expect(screen.getByRole('heading', { level: 1, name: '运行记录' })).toBeVisible();
    expect(screen.getByRole('button', { name: '启动工作流' })).toBeVisible();
    expect(screen.queryByRole('table')).not.toBeInTheDocument();
    expect(workflowRunApiMock.listWorkflowRuns).not.toHaveBeenCalled();
    expect(workflowRunApiMock.getWorkflowRun).not.toHaveBeenCalled();
    expect(workflowTemplateApiMock.listWorkflowTemplates).not.toHaveBeenCalled();
  });

  it('allows runtime-only search by code without requesting unavailable resources', async () => {
    deniedPermissions.add('workflow:run:start');
    deniedPermissions.add('workflow:run:read');
    deniedPermissions.add('workflow:template:edit');
    renderPage('/platform/workflow-runs?runId=9201');
    expect(await screen.findByRole('row', { name: /agent-onboarding/ })).toBeInTheDocument();
    expect(screen.getByPlaceholderText('输入流程编码')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '启动工作流' })).not.toBeInTheDocument();
    expect(workflowRunApiMock.getWorkflowRun).not.toHaveBeenCalled();
    expect(workflowTemplateApiMock.listWorkflowTemplates).not.toHaveBeenCalled();
  });

  it('does not render a duplicate inner title above the run table filters', async () => {
    renderPage();

    await screen.findByRole('row', { name: /agent-onboarding/ });

    expect(screen.queryByText('工作流运行')).not.toBeInTheDocument();
    expect(screen.getByPlaceholderText('输入工作流运行 ID')).toBeInTheDocument();
  });

  it('loads a single run when run id is provided', async () => {
    const user = userEvent.setup();
    renderPage();

    await screen.findByRole('row', { name: /agent-onboarding/ });
    await user.type(screen.getByPlaceholderText('输入工作流运行 ID'), '9201');
    await user.click(screen.getByRole('button', { name: /查询/ }));

    await waitFor(() => expect(workflowRunApiMock.getWorkflowRun).toHaveBeenCalledWith('9201'));
    expect(workflowRunApiMock.listWorkflowRuns).toHaveBeenCalledTimes(1);
  });

  it('keeps the original run selected on mismatched results and distinguishes permission errors on retry', async () => {
    workflowRunApiMock.getWorkflowRunRuntime
      .mockResolvedValueOnce(runtimeResponse('9202'))
      .mockRejectedValueOnce(new ApiError('permission', 'Denied', 403))
      .mockResolvedValueOnce(runtimeResponse('9201'));
    const user = userEvent.setup();
    renderPage();
    await openRuntimeFacts(user, '9201');
    const panel = within(await screen.findByRole('region', { name: '运行事实 · 9201' }));
    expect(await panel.findByRole('alert')).toHaveTextContent('返回的运行编号与所选记录不一致');
    expect(screen.queryByText('verify')).toBeNull();
    await user.click(panel.getByRole('button', { name: /重\s*试/ }));
    expect(await panel.findByRole('alert')).toHaveTextContent('运行态查看权限');
    await user.click(panel.getByRole('button', { name: /重\s*试/ }));
    expect(await panel.findByText('等待处理 1')).toBeInTheDocument();
    expect(screen.getByText('collect')).toBeInTheDocument();
    expect(workflowRunApiMock.getWorkflowRunRuntime.mock.calls).toEqual([['9201'], ['9201'], ['9201']]);
    const close = panel.getByRole('button', { name: '收起' });
    expect(close).toHaveFocus();
    await user.click(close);
    expect(screen.getByRole('button', { name: '更多操作：运行 9201' })).toHaveFocus();
  });

  it('keeps the facts for the latest selected run when an earlier read resolves last', async () => {
    const earlier = deferred<ReturnType<typeof runtimeResponse>>();
    const latest = deferred<ReturnType<typeof runtimeResponse>>();
    workflowRunApiMock.listWorkflowRuns.mockResolvedValue(runPage('9201', '9202'));
    workflowRunApiMock.getWorkflowRunRuntime.mockReturnValueOnce(earlier.promise).mockReturnValueOnce(latest.promise);
    const user = userEvent.setup();
    renderPage();

    await openRuntimeFacts(user, '9201');
    await openRuntimeFacts(user, '9202');
    await act(async () => latest.resolve(runtimeResponse('9202')));
    expect(await screen.findByText('verify')).toBeInTheDocument();

    await act(async () => earlier.resolve(runtimeResponse('9201')));
    expect(screen.getByText('verify')).toBeInTheDocument();
    expect(screen.queryByText('运行事实 · 9201')).not.toBeInTheDocument();
  });

  it('keeps the current read busy when an earlier read fails and shows the current error when it fails', async () => {
    const earlier = deferred<ReturnType<typeof runtimeResponse>>();
    const latest = deferred<ReturnType<typeof runtimeResponse>>();
    workflowRunApiMock.listWorkflowRuns.mockResolvedValue(runPage('9201', '9202'));
    workflowRunApiMock.getWorkflowRunRuntime.mockReturnValueOnce(earlier.promise).mockReturnValueOnce(latest.promise);
    const user = userEvent.setup();
    renderPage();

    await openRuntimeFacts(user, '9201');
    await openRuntimeFacts(user, '9202');
    await act(async () => earlier.reject(new Error('earlier read failed')));
    expect(screen.queryAllByText('工作流运行态加载失败')).toHaveLength(0);
    expect(screen.getByRole('button', { name: '更多操作：运行 9202' })).toHaveClass('ant-btn-loading');

    await act(async () => latest.reject(new Error('current read failed')));
    expect(await screen.findByRole('alert')).toHaveTextContent('工作流运行态加载失败');
    expect(screen.getByRole('button', { name: '更多操作：运行 9202' })).not.toHaveClass('ant-btn-loading');
  });

  it('keeps the facts closed when a pending read completes after the panel is collapsed', async () => {
    const pending = deferred<ReturnType<typeof runtimeResponse>>();
    workflowRunApiMock.listWorkflowRuns.mockResolvedValue(runPage('9201', '9202'));
    workflowRunApiMock.getWorkflowRunRuntime.mockResolvedValueOnce(runtimeResponse('9201')).mockReturnValueOnce(pending.promise);
    const user = userEvent.setup();
    renderPage();

    await openRuntimeFacts(user, '9201');
    await screen.findByText('运行事实 · 9201');
    await openRuntimeFacts(user, '9202');
    await user.click(screen.getByRole('button', { name: /收\s*起/ }));

    await act(async () => pending.resolve(runtimeResponse('9202')));
    expect(screen.queryByText(/运行事实 ·/)).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '更多操作：运行 9202' })).not.toHaveClass('ant-btn-loading');
  });

  it('keeps the selected run when another run finishes rescheduling', async () => {
    const dispatch = deferred<ReturnType<typeof runtimeResponse>['run']>();
    workflowRunApiMock.listWorkflowRuns.mockResolvedValue(runPage('9201', '9202'));
    workflowRunApiMock.getWorkflowRunRuntime.mockImplementation(async (runId: string) => runtimeResponse(runId));
    workflowRunApiMock.dispatchWorkflowRun.mockReturnValueOnce(dispatch.promise);
    const user = userEvent.setup();
    renderPage();

    await openRuntimeFacts(user, '9201');
    await screen.findByText('运行事实 · 9201');
    await user.click(screen.getByRole('button', { name: '更多操作：运行 9201' }));
    await user.click(await screen.findByRole('menuitem', { name: /重新调度/ }));
    await user.click(screen.getByRole('button', { name: '确定调度' }));

    await openRuntimeFacts(user, '9202');
    await screen.findByText('运行事实 · 9202');
    expect(screen.getByRole('button', { name: '更多操作：运行 9201' })).toHaveClass('ant-btn-loading');
    await act(async () => dispatch.resolve(runtimeResponse('9201').run));

    expect(screen.getByText('运行事实 · 9202')).toBeInTheDocument();
    expect(screen.queryByText('运行事实 · 9201')).not.toBeInTheDocument();
  });

  it('refreshes the current search after dispatch finishes with a different filter and page', async () => {
    const dispatch = deferred<ReturnType<typeof runtimeResponse>['run']>();
    workflowRunApiMock.listWorkflowRuns.mockResolvedValue(runPage('9201'));
    workflowRunApiMock.getWorkflowRun.mockResolvedValue(runtimeResponse('9202').run);
    workflowRunApiMock.dispatchWorkflowRun.mockReturnValueOnce(dispatch.promise);
    const user = userEvent.setup();
    renderPage('/platform/workflow-runs?status=ACTIVE&pageNo=2&pageSize=50');

    await user.click(await screen.findByRole('button', { name: '更多操作：运行 9201' }));
    await user.click(await screen.findByRole('menuitem', { name: /重新调度/ }));
    await user.click(screen.getByRole('button', { name: '确定调度' }));
    await user.type(screen.getByPlaceholderText('输入工作流运行 ID'), '9202');
    await user.click(screen.getByRole('button', { name: /查询/ }));
    await screen.findByRole('button', { name: '更多操作：运行 9202' });

    await act(async () => dispatch.resolve(runtimeResponse('9201').run));

    expect(workflowRunApiMock.getWorkflowRun.mock.calls).toEqual([['9202'], ['9202']]);
    expect(workflowRunApiMock.listWorkflowRuns).toHaveBeenCalledTimes(1);
    expect(screen.getByRole('button', { name: '更多操作：运行 9202' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '更多操作：运行 9201' })).not.toBeInTheDocument();
  });

  it('dispatches a listed run and reloads the selected runtime facts', async () => {
    const user = userEvent.setup();
    renderPage();

    const row = await screen.findByRole('row', { name: /agent-onboarding/ });
    await user.click(within(row).getByRole('button', { name: /更多操作/ }));
    await user.click(await screen.findByRole('menuitem', { name: /查看运行事实/ }));
    await screen.findByText('等待处理 1');
    await user.click(within(row).getByRole('button', { name: /更多操作/ }));
    await user.click(await screen.findByRole('menuitem', { name: /重新调度/ }));
    expect(workflowRunApiMock.dispatchWorkflowRun).not.toHaveBeenCalled();
    expect(await screen.findByText(/重新检查可执行节点/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '确定调度' }));

    await waitFor(() => expect(workflowRunApiMock.dispatchWorkflowRun).toHaveBeenCalledWith(
      '9201',
      expect.stringMatching(/^manual-dispatch-/)
    ));
    expect(workflowRunApiMock.getWorkflowRunRuntime).toHaveBeenCalledTimes(2);
    expect(workflowRunApiMock.listWorkflowRuns).toHaveBeenCalledTimes(2);
  });
});

function renderPage(initialEntry = '/platform/workflow-runs') {
  render(
    <AntdApp>
      <MemoryRouter initialEntries={[initialEntry]}>
        <Routes>
          <Route path="/platform/workflow-runs" element={<WorkflowRunsPage />} />
          <Route path="*" element={<RuntimeRoute />} />
        </Routes>
      </MemoryRouter>
    </AntdApp>
  );
}

function RuntimeRoute() {
  const location = useLocation();
  return <div data-testid="return-to">{location.state?.returnTo}</div>;
}

async function openRuntimeFacts(user: ReturnType<typeof userEvent.setup>, runId: string) {
  await user.click(await screen.findByRole('button', { name: `更多操作：运行 ${runId}` }));
  await user.click(await screen.findByRole('menuitem', { name: /查看运行事实/ }));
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

function runPage(...runIds: string[]) {
  const items = runIds.length ? runIds.map((runId) => runtimeResponse(runId).run) : [runtimeResponse().run];
  return {
    items,
    total: items.length,
    pageNo: 1,
    pageSize: 20,
    totalPages: 1,
    hasNext: false
  };
}

function templatePage() {
  return {
    items: [
      {
        flowCode: 'agent-onboarding',
        flowName: '代理入驻',
        flowMode: 'GRAPH',
        latestVersion: 2,
        latestStatus: 'PUBLISHED',
        publishedVersion: 2,
        publishedAt: '2026-08-26T08:00:00Z',
        updatedAt: '2026-08-26T08:00:00Z'
      }
    ],
    total: 1,
    pageNo: 1,
    pageSize: 100,
    totalPages: 1,
    hasNext: false
  };
}

function runtimeResponse(runId = '9201') {
  return {
    run: {
      runId,
      tenantId: '1001',
      sourceAppId: '1',
      flowCode: 'agent-onboarding',
      flowMode: 'GRAPH',
      flowVersion: 2,
      status: 'ACTIVE',
      startedAt: '2026-08-26T08:00:00Z',
      createdAt: '2026-08-26T08:00:00Z',
      updatedAt: '2026-08-26T08:05:00Z',
      versionNo: 3
    },
    summary: {
      nodeRunStatusCounts: { READY: 1 },
      attemptStatusCounts: { RUNNING: 1 },
      tokenStatusCounts: { ACTIVE: 1 },
      signalSubscriptionStatusCounts: {},
      hasReadyNode: true,
      hasRunningNode: false,
      hasWaitingNode: false,
      hasRetryScheduledNode: false
    },
    nodeRuns: [
      {
        nodeRunId: '9301',
        runId,
        nodeKey: runId === '9201' ? 'collect' : 'verify',
        nodeType: 'FORM',
        status: 'READY',
        iterationNo: 0,
        iterationPath: 'root',
        inputRefs: {},
        outputRefs: {},
        selectedPorts: [],
        error: {},
        readyAt: '2026-08-26T08:01:00Z',
        createdAt: '2026-08-26T08:00:00Z',
        updatedAt: '2026-08-26T08:01:00Z',
        versionNo: 1
      }
    ],
    attempts: [],
    tokens: [],
    signalSubscriptions: [],
    approvalTasks: [],
    approvalDecisions: [],
    joinSnapshots: [],
    branchSnapshots: [],
    events: [
      {
        sequence: 1,
        eventType: 'NODE_READY',
        payload: {},
        occurredAt: '2026-08-26T08:01:00Z'
      }
    ]
  };
}
