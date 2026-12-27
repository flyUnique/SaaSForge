import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import type { ReactNode } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { ReportDefinitionSummary } from '../../../entities/reporting/definitionTypes';
import { ReportResourceTable } from './ReportResourceTable';
import { releaseDataScopes } from '../../../test-support/releaseDataScopes';

const installedHttp = vi.hoisted(() => ({ request: vi.fn().mockResolvedValue([]) }));
vi.mock('../../../shared/api/httpClient', () => ({ requestJson: installedHttp.request }));

const permissionState = vi.hoisted(() => ({ allowed: true, requestedPermissions: [] as string[][], targetScope: 'ALL' }));
vi.mock('../../auth/AuthProvider', () => ({
  useAuth: () => ({
    rolesSet: new Set(), isSwitchingTenant: false,
    me: { app: { appCode: 'console' }, dataScopes: releaseDataScopes().map(scope =>
      scope.resourceCode === 'metadata-release:target' ? { ...scope, scopeType: permissionState.targetScope } : scope) }
  })
}));

vi.mock('../../permissions/usePermission', () => ({
  usePermission: (permissions: string[]) => {
    permissionState.requestedPermissions.push(permissions);
    return permissionState.allowed;
  }
}));

vi.mock('../../permissions/PermissionGate', () => ({
  PermissionGate: ({
    children,
    permissions
  }: {
    children: ReactNode;
    permissions?: string[];
  }) => {
    permissionState.requestedPermissions.push(permissions ?? []);
    return permissionState.allowed ? <>{children}</> : null;
  }
}));

describe('ReportResourceTable', () => {
  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
    installedHttp.request.mockReset().mockResolvedValue([]);
    permissionState.allowed = true;
    permissionState.targetScope = 'ALL';
    permissionState.requestedPermissions = [];
  });

  it('provides a named results region without a second visible report title', async () => {
    renderTable();

    const results = screen.getByRole('region', { name: '报表' });
    expect(await within(results).findByText('月度销售报表')).toBeInTheDocument();
    expect(results.querySelector('.data-table-shell__header')).toBeNull();
  });

  it('shows managed sealed reports as runnable without offering local activation', async () => {
    const user = userEvent.setup();
    const onViewer = vi.fn();
    installedHttp.request.mockResolvedValue([{
      resourceId: '101', installationId: '2102946655291572226', installationState: 'READY',
      managed: true, routeStatus: 'ACTIVE'
    }]);
    renderTable({ onViewer, reports: [{
      id: '101', code: 'monthly-sales', name: '月度销售报表', enabled: false, versionNo: '0',
      createdAt: '2026-08-22T00:00:00Z', updatedAt: '2026-08-22T00:00:00Z'
    }] });

    expect(await screen.findByText('路由已启用')).toBeInTheDocument();
    expect(screen.getByText('版本路由管理')).toBeInTheDocument();
    expect(screen.queryByText('未发布')).not.toBeInTheDocument();
    expect(screen.queryByText('已归档', { selector: '.ant-tag' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '运行' }));
    expect(onViewer).toHaveBeenCalledWith(expect.objectContaining({ id: '101' }));
    expect(screen.queryByRole('button', { name: '启用' })).not.toBeInTheDocument();
    expect(installedHttp.request).toHaveBeenCalledTimes(1);
  });

  it.each([
    ['PAUSED', '路由已暂停', true],
    ['ACTIVE', '路由已启用', true],
    [null, '已安装·待启用', false]
  ])('shows route %s independently from the latest installation', async (routeStatus, label, managed) => {
    installedHttp.request.mockResolvedValue([{
      resourceId: '101', installationId: '901', installationState: 'FAILED', managed, routeStatus
    }]);
    renderTable({ reports: [{
      id: '101', code: 'monthly-sales', name: '月度销售报表', enabled: false, versionNo: '0',
      createdAt: '2026-08-22T00:00:00Z', updatedAt: '2026-08-22T00:00:00Z'
    }] });
    expect(await screen.findByText(String(label))).toBeInTheDocument();
    expect(screen.getByText('最近安装：失败')).toBeInTheDocument();
    expect(Boolean(screen.queryByRole('button', { name: '运行' }))).toBe(managed);
  });

  it('keeps local publication facts when an installed version also exists', async () => {
    installedHttp.request.mockResolvedValue([{
      resourceId: '101', installationId: '901', installationState: 'READY', managed: true,
      routeStatus: 'ACTIVE'
    }]);
    renderTable({ reports: [{
      id: '101', code: 'monthly-sales', name: '月度销售报表', enabled: true, versionNo: '1',
      currentPublishedVersionId: '201', createdAt: '2026-08-22T00:00:00Z', updatedAt: '2026-08-22T00:00:00Z'
    }] });
    expect(await screen.findByText('路由已启用')).toBeInTheDocument();
    expect(screen.getByText('本地：已启用')).toBeInTheDocument();
    expect(screen.getByText('版本 ID 201')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '设计本地版本' })).toBeInTheDocument();
  });

  it('shows status to a resource reader while hiding release management links', async () => {
    permissionState.allowed = false;
    installedHttp.request.mockResolvedValue([{
      resourceId: '101', installationId: '901', installationState: 'READY', managed: true,
      routeStatus: 'ACTIVE'
    }]);
    renderTable();
    expect(await screen.findByText('路由已启用')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: '发布中心' })).not.toBeInTheDocument();
  });

  it('loads report resources with keyword, enabled state and server pagination', async () => {
    const user = userEvent.setup();
    const loadReports = vi.fn().mockResolvedValue({
      items: [{
        id: '101',
        code: 'monthly-sales',
        name: '月度销售报表',
        enabled: true,
        versionNo: '0',
        createdAt: '2026-08-22T00:00:00Z',
        updatedAt: '2026-08-22T00:00:00Z'
      }],
      total: 1,
      pageNo: 1,
      pageSize: 20,
      totalPages: 1,
      hasNext: false
    });

    render(
      <ReportResourceTable
        loadReports={loadReports}
        onDetail={vi.fn()}
        onDesign={vi.fn()}
        onViewer={vi.fn()}
        onSchedules={vi.fn()}
        onArchive={vi.fn()}
        onEnable={vi.fn()}
      />
    );

    expect(await screen.findByText('月度销售报表')).toBeInTheDocument();
    await user.type(screen.getByPlaceholderText('编码 / 名称'), 'sales');
    await user.click(screen.getByRole('combobox', { name: '启用状态' }));
    await user.click(await screen.findByText('已启用', { selector: '.ant-select-item-option-content' }));
    await user.click(screen.getByRole('button', { name: /查\s*询/ }));

    await waitFor(() => {
      expect(loadReports).toHaveBeenLastCalledWith({
        pageNo: 1,
        pageSize: 20,
        keyword: 'sales',
        enabled: true
      });
    });
  });

  it('allows a draft-only report to be archived with publish permission', async () => {
    const user = userEvent.setup();
    const onArchive = vi.fn<[ReportDefinitionSummary], Promise<void>>().mockResolvedValue(undefined);

    renderTable({ onArchive });

    expect(screen.queryByRole('button', { name: '查看' })).not.toBeInTheDocument();
    await user.click(await screen.findByRole('button', { name: '更多' }));
    const archiveButton = await screen.findByRole('button', { name: '归档' });
    expect(archiveButton).toBeEnabled();
    expect(permissionState.requestedPermissions).toContainEqual(['report:definition:publish']);
    await user.click(archiveButton);

    expect(onArchive).toHaveBeenCalledWith(expect.objectContaining({ id: '101' }));
    expect(onArchive.mock.calls[0]?.[0]).not.toHaveProperty('currentPublishedVersionId');
  });

  it('opens report execution from the run action only for a report with a published version', async () => {
    const user = userEvent.setup();
    const onViewer = vi.fn();

    renderTable({
      onViewer,
      reports: [{
        id: '101',
        code: 'monthly-sales',
        name: '月度销售报表',
        enabled: true,
        currentPublishedVersionId: '201',
        versionNo: '1',
        createdAt: '2026-08-22T00:00:00Z',
        updatedAt: '2026-08-22T00:00:00Z'
      }]
    });

    expect(screen.queryByRole('button', { name: '查看' })).not.toBeInTheDocument();
    await user.click(await screen.findByRole('button', { name: '运行' }));

    expect(onViewer).toHaveBeenCalledWith(expect.objectContaining({ code: 'monthly-sales' }));
  });

  it('requires bundle read, write, push and target read before offering cross-environment promotion', async () => {
    const user = userEvent.setup();
    const onPromote = vi.fn();

    renderTable({
      onPromote,
      reports: [{
        id: '101', code: 'monthly-sales', name: '月度销售报表', enabled: true,
        currentPublishedVersionId: '201', versionNo: '1',
        createdAt: '2026-08-22T00:00:00Z', updatedAt: '2026-08-22T00:00:00Z'
      }]
    });

    await user.click(await screen.findByRole('button', { name: '更多' }));
    await user.click(await screen.findByRole('button', { name: '跨环境发布' }));

    expect(permissionState.requestedPermissions).toContainEqual([
      'metadata-release:bundle:read',
      'metadata-release:bundle:write',
      'metadata-release:bundle:push',
      'metadata-release:target:read'
    ]);
    expect(onPromote).toHaveBeenCalledWith(expect.objectContaining({ id: '101' }));
  });

  it('does not offer promotion when the target resource is outside ALL scope', async () => {
    permissionState.targetScope = 'SELF';
    renderTable({ onPromote: vi.fn(), reports: [{
      id: '101', code: 'monthly-sales', name: '月度销售报表', enabled: true, currentPublishedVersionId: '201',
      versionNo: '1', createdAt: '2026-08-22T00:00:00Z', updatedAt: '2026-08-22T00:00:00Z'
    }] });
    await userEvent.click(await screen.findByRole('button', { name: '更多' }));
    expect(screen.queryByRole('button', { name: '跨环境发布' })).not.toBeInTheDocument();
  });

  it('opens schedule management with execution read permission', async () => {
    const user = userEvent.setup();
    const onSchedules = vi.fn();

    renderTable({ onSchedules });

    await user.click(await screen.findByRole('button', { name: '更多' }));
    await user.click(await screen.findByRole('button', { name: '调度' }));

    expect(onSchedules).toHaveBeenCalledWith(expect.objectContaining({ id: '101' }));
    expect(permissionState.requestedPermissions).toContainEqual(['report:execution:read']);
  });

  it('hides archive when the user lacks publish permission', async () => {
    permissionState.allowed = false;

    renderTable();

    expect(await screen.findByText('月度销售报表')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '归档' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '更多' })).not.toBeInTheDocument();
  });

  it('keeps the pressed action focused until WebKit dispatches the click', async () => {
    const user = userEvent.setup();
    const onArchive = vi.fn<[ReportDefinitionSummary], Promise<void>>(async () => {
      expect(screen.getByRole('button', { name: '更多' })).toHaveFocus();
    });
    renderTable({ onArchive });
    await user.click(await screen.findByRole('button', { name: '更多' }));
    await waitFor(() => expect(screen.getByRole('button', { name: '调度' })).toHaveFocus());
    const archive = screen.getByRole('button', { name: '归档' });
    const label = within(archive).getByText('归档');
    fireEvent.mouseDown(label, { button: 0 });
    expect(archive).toHaveFocus();
    expect(onArchive).not.toHaveBeenCalled();
    fireEvent.mouseUp(label);
    fireEvent.click(label);
    expect(onArchive).toHaveBeenCalledTimes(1);
    await onArchive.mock.results[0].value;
  });

  it('moves focus between secondary actions and returns to the trigger on Escape', async () => {
    const user = userEvent.setup();
    renderTable();
    const button = await screen.findByRole('button', { name: '更多' });
    await user.click(button);
    await waitFor(() => expect(screen.getByRole('button', { name: '调度' })).toHaveFocus());
    await user.keyboard('{ArrowDown}');
    expect(screen.getByRole('button', { name: '归档' })).toHaveFocus();
    await user.keyboard('{Escape}');
    expect(button).toHaveFocus();
    expect(button).toHaveAttribute('aria-expanded', 'false');
  });

  it('offers enable instead of archive for an already archived report', async () => {
    const user = userEvent.setup();
    const onArchive = vi.fn<[ReportDefinitionSummary], Promise<void>>().mockResolvedValue(undefined);
    const onEnable = vi.fn<[ReportDefinitionSummary], Promise<void>>().mockResolvedValue(undefined);

    renderTable({
      onArchive,
      onEnable,
      reports: [{
        id: '101',
        code: 'monthly-sales',
        name: '月度销售报表',
        enabled: false,
        versionNo: '2',
        createdAt: '2026-08-22T00:00:00Z',
        updatedAt: '2026-08-22T00:00:00Z',
        archivedAt: '2026-08-23T00:00:00Z'
      }]
    });

    expect(await screen.findByText('月度销售报表')).toBeInTheDocument();
    expect(screen.getAllByText('已归档').length).toBeGreaterThan(0);
    expect(screen.queryByRole('button', { name: '设计' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '查看' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '运行' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '更多' }));
    expect(screen.queryByRole('button', { name: '调度' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '归档' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '启用' }));

    expect(onEnable).toHaveBeenCalledWith(expect.objectContaining({ id: '101' }));
    expect(onArchive).not.toHaveBeenCalled();
  });
});

function renderTable({
  onArchive,
  onEnable,
  onViewer,
  onSchedules,
  onPromote,
  reports
}: {
  onArchive?: (report: ReportDefinitionSummary) => Promise<void>;
  onEnable?: (report: ReportDefinitionSummary) => Promise<void>;
  onViewer?: (report: ReportDefinitionSummary) => void;
  onSchedules?: (report: ReportDefinitionSummary) => void;
  onPromote?: (report: ReportDefinitionSummary) => void;
  reports?: ReportDefinitionSummary[];
} = {}) {
  const archive: (report: ReportDefinitionSummary) => Promise<void> = onArchive ?? (async () => undefined);
  const enable: (report: ReportDefinitionSummary) => Promise<void> = onEnable ?? (async () => undefined);
  const loadReports = vi.fn().mockResolvedValue({
    items: reports ?? [{
      id: '101',
      code: 'monthly-sales',
      name: '月度销售报表',
      enabled: true,
      versionNo: '0',
      createdAt: '2026-08-22T00:00:00Z',
      updatedAt: '2026-08-22T00:00:00Z'
    }],
    total: 1,
    pageNo: 1,
    pageSize: 20,
    totalPages: 1,
    hasNext: false
  });

  render(
    <ReportResourceTable
      loadReports={loadReports}
      onDetail={vi.fn()}
      onDesign={vi.fn()}
      onViewer={onViewer ?? vi.fn()}
      onSchedules={onSchedules ?? vi.fn()}
      onPromote={onPromote}
      onArchive={archive}
      onEnable={enable}
    />
  );
}
