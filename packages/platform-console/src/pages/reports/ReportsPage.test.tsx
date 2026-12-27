import { renderWithDesign } from '../../test-support/renderWithDesign';
import { releaseTestUser } from '../../test-support/releaseDataScopes';
import { cleanup, screen, waitFor} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import type { ReactElement, ReactNode } from 'react';
import { MemoryRouter } from 'react-router-dom';
import type { NavigateOptions, To } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { reportingApi } from '../../shared/api/reportingApi';
import * as metadataChangeApi from '../../shared/api/metadataChangeApi';
import { createEmptyReportDefinition } from '../../features/reporting/resource-center/ReportCreateModal';
import { ReportsPage } from './ReportsPage';

const navigateMock = vi.hoisted(() => vi.fn());
const deniedPermissions = vi.hoisted(() => new Set<string>());

vi.mock('../../features/auth/AuthProvider', () => ({
  useAuth: () => ({ me: releaseTestUser(), sessionVersion: 'session', rolesSet: new Set(), isSwitchingTenant: false })
}));

vi.mock('../../shared/api/installedResourceApi', () => ({ listInstalledResources: async () => [] }));

vi.mock('../../shared/api/metadataChangeApi', () => ({ listMetadataVersions: vi.fn(), getMetadataRevision: vi.fn(), compareMetadataVersions: vi.fn() }));

vi.mock('react-router-dom', async () => {
  const router = await vi.importActual<typeof import('react-router-dom')>('react-router-dom');
  return { ...router, useNavigate: () => {
    const navigate = router.useNavigate();
    return (...args: [number] | [To, NavigateOptions?]) => {
      navigateMock(...args);
      if (typeof args[0] === 'number') navigate(args[0]);
      else navigate(args[0], args[1]);
    };
  } };
});

vi.mock('../../features/permissions/usePermission', () => ({
  usePermission: (permissions: string[]) => permissions.every(permission => !deniedPermissions.has(permission))
}));

vi.mock('../../features/permissions/PermissionGate', () => ({
  PermissionGate: ({ children }: { children: ReactNode | ((allowed: boolean) => ReactNode) }) => (
    <>{typeof children === 'function' ? children(true) : children}</>
  )
}));

function render(element: ReactElement) {
  return renderWithDesign(<MemoryRouter initialEntries={['/platform/reports']}>{element}</MemoryRouter>);
}

describe('ReportsPage', () => {
  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
    navigateMock.mockReset();
    deniedPermissions.clear();
  });

  it('does not mount a restricted tab or load its records from a deep link', async () => {
    for (const code of ['execution:read', 'snapshot:view', 'operation:read', 'definition:write', 'definition:publish']) {
      deniedPermissions.add('report:' + code);
    }
    vi.spyOn(reportingApi, 'listReports').mockResolvedValue({
      items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false
    });
    const overview = vi.spyOn(reportingApi, 'getReportOperationsOverview');
    const executions = vi.spyOn(reportingApi, 'listExecutions');
    renderWithDesign(<MemoryRouter initialEntries={['/platform/reports?tab=operations']}><ReportsPage /></MemoryRouter>);
    expect(await screen.findByText('暂无报表定义')).toBeVisible();
    expect(screen.getAllByRole('tab')).toHaveLength(1);
    expect(screen.getByRole('tab', { selected: true })).toHaveAccessibleName('报表资源');
    expect(screen.queryByRole('button', { name: '新建报表' })).not.toBeInTheDocument();
    expect(overview).not.toHaveBeenCalled();
    expect(executions).not.toHaveBeenCalled();
  });

  it('opens the same native report versions in the common history browser without offering generic restore', async () => {
    const user = userEvent.setup();
    vi.spyOn(reportingApi, 'listReports').mockResolvedValue({ items: [{ id: '101', code: 'monthly-sales', name: '月度销售报表', enabled: true,
      currentPublishedVersionId: '201', versionNo: '7', createdAt: '2026-08-23', updatedAt: '2026-08-23' }],
      total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
    vi.mocked(metadataChangeApi.listMetadataVersions).mockResolvedValue({ items: [{ id: '201',
      identity: { scope: 'APP', appId: '1', resourceType: 'REPORT', resourceKey: 'monthly-sales' }, versionNo: '1',
      snapshot: { schemaVersion: 1, canonicalJson: JSON.stringify({ title: '月度销售报表', parameters: [], datasets: [], resultSlots: [], presentation: { viewType: 'WORKBOOK' }, workbook: { sheets: [{ title: '汇总', cells: [{ cellKey: 'revenue' }, { cellKey: 'cost' }], repeatRegions: [] }] } }), digest: 'a'.repeat(64) }, changedAt: '2026-08-23',
      current: true, effective: true, lifecycle: 'PUBLISHED', canRestore: false }],
      total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
    render(<ReportsPage />);
    await user.click(await screen.findByRole('button', { name: '版本历史' }));
    expect(await screen.findByText('报表版本 · monthly-sales')).toBeInTheDocument();
    expect(screen.getAllByText('当前生效').length).toBeGreaterThan(0);
    expect(screen.getByRole('region', { name: '版本内容' })).toHaveTextContent('月度销售报表');
    expect(screen.getByText(/1 张工作表 · 2 个单元格/)).toBeVisible();
    expect(screen.getByText('未绑定数据集')).toBeVisible();
    expect(screen.queryByRole('button', { name: '恢复为新版本' })).not.toBeInTheDocument();
  });

  it('shows one report creation state when the resource list is empty', async () => {
    vi.spyOn(reportingApi, 'listReports').mockResolvedValue({
      items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false
    });

    render(<ReportsPage />);

    expect(await screen.findByText('暂无报表定义')).toBeInTheDocument();
    expect(screen.getAllByText('暂无报表定义')).toHaveLength(1);
  });

  it('switches reports page between resources executions snapshots and schedules', async () => {
    const user = userEvent.setup();
    vi.spyOn(reportingApi, 'listReports').mockResolvedValue({
      items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false
    });
    vi.spyOn(reportingApi, 'listExecutions').mockResolvedValue({
      items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false
    });
    vi.spyOn(reportingApi, 'listExecutionRequesterOptions').mockResolvedValue([]);
    vi.spyOn(reportingApi, 'listSnapshots').mockResolvedValue({
      items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false
    });
    vi.spyOn(reportingApi, 'getReportOperationsOverview').mockResolvedValue({
      activeExecutions: '2',
      activeExports: '1',
      recentFailures: '0',
      cache: { hits: '8', misses: '2', puts: '4', invalidations: '1', degraded: '0', estimatedSize: '10', hitRate: 0.8 },
      storage: [],
      failures: []
    });
    vi.spyOn(reportingApi, 'getReportOperationsQuotas').mockResolvedValue([]);
    vi.spyOn(reportingApi, 'getReportOperationsTrends').mockResolvedValue({ buckets: [] });
    vi.spyOn(reportingApi, 'invalidateReportPlanCache').mockResolvedValue({
      hits: '8', misses: '2', puts: '4', invalidations: '1', degraded: '0', estimatedSize: '10', hitRate: 0.8
    });

    render(<ReportsPage />);
    await user.click(screen.getByRole('tab', { name: '执行记录' }));
    expect((await screen.findAllByText('执行 ID')).length).toBeGreaterThan(0);
    await user.click(screen.getByRole('tab', { name: '快照记录' }));
    expect((await screen.findAllByText('快照 ID')).length).toBeGreaterThan(0);
    await user.click(screen.getByRole('tab', { name: '运行运维' }));
    expect(await screen.findByText('活跃执行')).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: '报表资源' })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: '定时计划' })).toBeInTheDocument();
  });

  it.each([false, true])('opens the designer with example data only when chosen (%s)', async example => {
    const user = userEvent.setup();
    vi.spyOn(reportingApi, 'listReports').mockResolvedValue({
      items: [],
      total: 0,
      pageNo: 1,
      pageSize: 20,
      totalPages: 0,
      hasNext: false
    });
    vi.spyOn(reportingApi, 'createReport').mockResolvedValue({
      id: '101',
      code: 'monthly-sales',
      name: '月度销售报表',
      enabled: true,
      versionNo: '0'
    });

    render(<ReportsPage />);

    await user.click(screen.getByRole('button', { name: '新建报表' }));
    await user.type(screen.getByLabelText('编码'), 'monthly-sales');
    await user.type(screen.getByLabelText('名称'), '月度销售报表');
    if (example) await user.click(screen.getByLabelText('示例工作簿'));
    await user.click(screen.getByRole('button', { name: '创建' }));

    await waitFor(() => {
      expect(reportingApi.createReport).toHaveBeenCalledWith(expect.objectContaining({
        code: 'monthly-sales',
        definition: expect.objectContaining({ schemaVersion: 1 })
      }));
      expect(navigateMock).toHaveBeenCalledWith('/platform/reports/101/designer');
    });
    const definition = vi.mocked(reportingApi.createReport).mock.calls[0][0].definition;
    const sheet = definition.workbook.sheets[0];
    if (!example) {
      expect(sheet?.cells).toEqual([]);
      return;
    }
    expect(sheet?.cells).toHaveLength(3);
    expect(sheet?.cells.map((cell) => cell.position.sheetKey))
      .toEqual(['sheet_1', 'sheet_1', 'sheet_1']);
    expect(sheet?.cells[0]).toMatchObject({
      cellKey: 'profit_rate',
      kind: 'VALUE',
      literal: { type: 'NUMBER', value: 0 }
    });
  });

  it('keeps the published report promotion action while guiding the list', async () => {
    const user = userEvent.setup();
    vi.spyOn(reportingApi, 'listReports').mockResolvedValue({
      items: [{
        id: '101', code: 'monthly-sales', name: '月度销售报表', enabled: true,
        currentPublishedVersionId: '201', versionNo: '7',
        createdAt: '2026-08-23T01:00:00Z', updatedAt: '2026-08-23T01:00:00Z'
      }],
      total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false
    });

    render(<ReportsPage />);

    expect(await screen.findByText('月度销售报表')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: '报表' })).toBeInTheDocument();
    expect(screen.getAllByRole('button', { name: '新建报表' })).toHaveLength(1);
    expect(screen.getByText('版本 ID 201')).toBeInTheDocument();
    expect(screen.queryByText('7')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '更多' }));
    expect(await screen.findByRole('button', { name: '跨环境发布' })).toBeInTheDocument();
  });

  it('opens published design directly when the report has no editable draft', async () => {
    const user = userEvent.setup();
    vi.spyOn(reportingApi, 'listReports').mockResolvedValue({
      items: [{
        id: '101',
        code: 'monthly-sales',
        name: '月度销售报表',
        enabled: true,
        currentDraftVersionId: null,
        currentPublishedVersionId: '201',
        versionNo: '2',
        createdAt: '2026-08-23T01:00:00Z',
        updatedAt: '2026-08-23T01:00:00Z'
      }],
      total: 1,
      pageNo: 1,
      pageSize: 20,
      totalPages: 1,
      hasNext: false
    });

    render(<ReportsPage />);

    await user.click(await screen.findByRole('button', { name: '设计' }));

    expect(navigateMock).toHaveBeenCalledWith('/platform/reports/monthly-sales/published-designer');
  });

  it('opens the current published design from the resource list even when an editable draft exists', async () => {
    const user = userEvent.setup();
    vi.spyOn(reportingApi, 'listReports').mockResolvedValue({
      items: [{
        id: '101',
        code: 'monthly-sales',
        name: '月度销售报表',
        enabled: true,
        currentDraftVersionId: '202',
        currentPublishedVersionId: '201',
        versionNo: '3',
        createdAt: '2026-08-23T01:00:00Z',
        updatedAt: '2026-08-23T01:00:00Z'
      }],
      total: 1,
      pageNo: 1,
      pageSize: 20,
      totalPages: 1,
      hasNext: false
    });

    render(<ReportsPage />);

    await user.click(await screen.findByRole('button', { name: '设计' }));

    expect(navigateMock).toHaveBeenCalledWith('/platform/reports/monthly-sales/published-designer');
  });

  it('opens the current draft for editing from report details', async () => {
    const user = userEvent.setup();
    const report = {
      id: '101',
      code: 'monthly-sales',
      name: '月度销售报表',
      enabled: true,
      currentDraftVersionId: '202',
      currentPublishedVersionId: '201',
      versionNo: '3',
      createdAt: '2026-08-23T01:00:00Z',
      updatedAt: '2026-08-23T01:00:00Z'
    };
    vi.spyOn(reportingApi, 'listReports').mockResolvedValue({
      items: [report],
      total: 1,
      pageNo: 1,
      pageSize: 20,
      totalPages: 1,
      hasNext: false
    });
    vi.spyOn(reportingApi, 'getReport').mockResolvedValue(report);
    vi.spyOn(reportingApi, 'listVersions').mockResolvedValue({
      items: [
        { id: '202', reportDefinitionId: '101', revisionNo: 3, status: 'DRAFT', versionNo: '1' },
        { id: '201', reportDefinitionId: '101', revisionNo: 2, status: 'PUBLISHED', versionNo: '7' }
      ],
      total: 2,
      pageNo: 1,
      pageSize: 20,
      totalPages: 1,
      hasNext: false
    });

    render(<ReportsPage />);

    await user.click(await screen.findByRole('button', { name: '详情' }));
    await user.click(await screen.findByRole('button', { name: '继续编辑' }));

    expect(navigateMock).toHaveBeenCalledWith('/platform/reports/101/designer');
  });

  it('opens schedule management and creates a schedule for the selected report', async () => {
    const user = userEvent.setup();
    deniedPermissions.add('report:execution:run');
    const loadRuntime = vi.spyOn(reportingApi, 'getRuntimeDefinitionByCode');
    vi.spyOn(reportingApi, 'listVersions').mockResolvedValue({
      items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false
    });
    vi.spyOn(reportingApi, 'listReports').mockResolvedValue({
      items: [{
        id: '101',
        code: 'monthly-sales',
        name: '月度销售报表',
        enabled: true,
        versionNo: '0',
        createdAt: '2026-08-23T01:00:00Z',
        updatedAt: '2026-08-23T01:00:00Z'
      }],
      total: 1,
      pageNo: 1,
      pageSize: 20,
      totalPages: 1,
      hasNext: false
    });
    vi.spyOn(reportingApi, 'listReportSchedules').mockResolvedValue({
      items: [],
      total: 0,
      pageNo: 1,
      pageSize: 20,
      totalPages: 0,
      hasNext: false
    });
    vi.spyOn(reportingApi, 'createReportSchedule').mockResolvedValue({
      id: '901',
      scheduledTaskScheduleId: '801',
      reportDefinitionId: '101',
      reportCode: 'monthly-sales',
      reportVersionId: null,
      scheduleName: 'Daily sales',
      cronExpression: '0 0 9 * * *',
      timezone: 'Asia/Shanghai',
      parameters: {},
      notificationPolicy: {},
      sharePolicy: {},
      status: 'ENABLED',
      lastExecutionId: null,
      lastSnapshotId: null,
      lastTriggerAt: null,
      nextTriggerAt: null,
      createdAt: '2026-08-23T01:00:00Z',
      updatedAt: '2026-08-23T01:00:00Z',
      versionNo: '0'
    });

    render(<ReportsPage />);

    expect(await screen.findByText('月度销售报表')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '更多' }));
    await user.click(await screen.findByRole('button', { name: '调度' }));
    await waitFor(() => expect(screen.getByRole('tab', { name: /定时计划/, selected: true })).toHaveFocus());
    await waitFor(() => expect(reportingApi.listReportSchedules).toHaveBeenCalledWith(
      { pageNo: 1, pageSize: 20, reportDefinitionId: '101' }
    ));

    await user.click(screen.getByRole('button', { name: '新建计划' }));
    await user.type(screen.getByLabelText('计划名称'), 'Daily sales');
    await user.click(screen.getByRole('button', { name: /保\s*存/ }));

    await waitFor(() => expect(reportingApi.createReportSchedule).toHaveBeenCalledWith(
      '101',
      expect.objectContaining({
        scheduleName: 'Daily sales',
        cronExpression: '0 0 9 * * *',
        timezone: 'Asia/Shanghai',
        parameters: {},
        notificationPolicy: {},
        sharePolicy: {},
        enabled: true
      })
    ));
    expect(loadRuntime).not.toHaveBeenCalled();
  });

  it('enables an archived report from the resource table', async () => {
    const user = userEvent.setup();
    vi.spyOn(reportingApi, 'listReports').mockResolvedValue({
      items: [{
        id: '101',
        code: 'monthly-sales',
        name: '月度销售报表',
        enabled: false,
        versionNo: '2',
        createdAt: '2026-08-23T01:00:00Z',
        updatedAt: '2026-08-23T02:00:00Z',
        archivedAt: '2026-08-23T02:00:00Z'
      }],
      total: 1,
      pageNo: 1,
      pageSize: 20,
      totalPages: 1,
      hasNext: false
    });
    vi.spyOn(reportingApi, 'enableReport').mockResolvedValue({
      id: '101',
      code: 'monthly-sales',
      name: '月度销售报表',
      enabled: true,
      versionNo: '3',
      createdAt: '2026-08-23T01:00:00Z',
      updatedAt: '2026-08-23T03:00:00Z'
    });

    render(<ReportsPage />);

    expect(await screen.findByText('月度销售报表')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '更多' }));
    await user.click(await screen.findByRole('button', { name: '启用' }));

    await waitFor(() => expect(reportingApi.enableReport).toHaveBeenCalledWith('101', '2'));
    expect(reportingApi.listReports).toHaveBeenCalledTimes(2);
  });

  it('opens schedules as a global list and filters by report from the schedules tab', async () => {
    const user = userEvent.setup();
    vi.spyOn(reportingApi, 'listReports').mockResolvedValue({
      items: [{ id: '101', code: 'monthly-sales', name: '月度销售报表', enabled: true, versionNo: '0', createdAt: '2026-08-23T01:00:00Z', updatedAt: '2026-08-23T01:00:00Z' }],
      total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false
    });
    vi.spyOn(reportingApi, 'listReportSchedules').mockResolvedValue({
      items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false
    });

    render(<ReportsPage />);
    await user.click(screen.getByRole('tab', { name: '定时计划' }));
    await waitFor(() => expect(reportingApi.listReportSchedules).toHaveBeenCalledWith(
      { pageNo: 1, pageSize: 20 }
    ));

    const reportSelector = screen.getByRole('combobox', { name: '报表' });
    expect(reportSelector.closest('.ant-select')).toHaveStyle({ width: '220px', maxWidth: '100%' });
    await user.click(reportSelector);
    await user.click((await screen.findAllByText('月度销售报表')).at(-1)!);
    await user.click(screen.getByRole('button', { name: /筛\s*选/ }));

    await waitFor(() => expect(reportingApi.listReportSchedules).toHaveBeenCalledWith(
      { pageNo: 1, pageSize: 20, reportDefinitionId: '101' }
    ));
  });

  it('creates a schedule from the global schedules tab by selecting a report in the drawer', async () => {
    const user = userEvent.setup();
    vi.spyOn(reportingApi, 'listReports').mockResolvedValue({
      items: [{ id: '101', code: 'monthly-sales', name: '月度销售报表', enabled: true, versionNo: '0', createdAt: '2026-08-23T01:00:00Z', updatedAt: '2026-08-23T01:00:00Z' }],
      total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false
    });
    vi.spyOn(reportingApi, 'listVersions').mockResolvedValue({
      items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false
    });
    vi.spyOn(reportingApi, 'getReport').mockResolvedValue({
      id: '101', code: 'monthly-sales', name: '月度销售报表', enabled: true, versionNo: '0', createdAt: '', updatedAt: ''
    });
    vi.spyOn(reportingApi, 'getRuntimeDefinitionByCode').mockResolvedValue({ managed: false, version: {
      id: '201', reportDefinitionId: '101', status: 'PUBLISHED', revisionNo: 1, versionNo: '0',
      createdAt: '', updatedAt: '', validation: null, definitionContentDigest: 'test',
      definition: { ...createEmptyReportDefinition('月度销售报表'),
        parameters: [{ parameterKey: 'region', valueType: 'TEXT', required: true }] }
    } });
    vi.spyOn(reportingApi, 'listReportSchedules').mockResolvedValue({
      items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false
    });
    vi.spyOn(reportingApi, 'createReportSchedule').mockResolvedValue({
      id: '901',
      scheduledTaskScheduleId: '801',
      reportDefinitionId: '101',
      reportCode: 'monthly-sales',
      reportVersionId: null,
      scheduleName: 'Daily sales',
      cronExpression: '0 0 9 * * *',
      timezone: 'Asia/Shanghai',
      parameters: {},
      notificationPolicy: {},
      sharePolicy: {},
      status: 'ENABLED',
      lastExecutionId: null,
      lastSnapshotId: null,
      lastTriggerAt: null,
      nextTriggerAt: null,
      createdAt: '2026-08-23T01:00:00Z',
      updatedAt: '2026-08-23T01:00:00Z',
      versionNo: '0'
    });

    render(<ReportsPage />);

    await user.click(screen.getByRole('tab', { name: '定时计划' }));
    await user.click(await screen.findByRole('button', { name: '新建计划' }));

    expect(await screen.findByText('新建调度计划')).toBeInTheDocument();
    await user.click(screen.getAllByRole('combobox', { name: '报表' }).at(-1)!);
    await user.click((await screen.findAllByText('月度销售报表')).at(-1)!);
    await user.type(await screen.findByRole('textbox', { name: 'region' }), '华南');
    await user.type(screen.getByLabelText('计划名称'), 'Daily sales');
    await user.click(screen.getByRole('button', { name: /保\s*存/ }));

    await waitFor(() => expect(reportingApi.createReportSchedule).toHaveBeenCalledWith(
      '101',
      expect.objectContaining({
        scheduleName: 'Daily sales',
        parameters: { region: { type: 'TEXT', value: '华南' } },
        cronExpression: '0 0 9 * * *',
        timezone: 'Asia/Shanghai',
        selectionMode: 'FIXED',
        enabled: true
      })
    ));
  });

  it('opens the current published design from report details', async () => {
    const user = userEvent.setup();
    const report = {
      id: '101',
      code: 'monthly-sales',
      name: '月度销售报表',
      enabled: true,
      currentPublishedVersionId: '201',
      versionNo: '2',
      createdAt: '2026-08-23T01:00:00Z',
      updatedAt: '2026-08-23T01:00:00Z'
    };
    vi.spyOn(reportingApi, 'listReports').mockResolvedValue({
      items: [report],
      total: 1,
      pageNo: 1,
      pageSize: 20,
      totalPages: 1,
      hasNext: false
    });
    vi.spyOn(reportingApi, 'getReport').mockResolvedValue(report);
    vi.spyOn(reportingApi, 'listVersions').mockResolvedValue({
      items: [{
        id: '201',
        reportDefinitionId: '101',
        revisionNo: 2,
        status: 'PUBLISHED',
        versionNo: '7'
      }],
      total: 1,
      pageNo: 1,
      pageSize: 20,
      totalPages: 1,
      hasNext: false
    });

    render(<ReportsPage />);

    await user.click(await screen.findByRole('button', { name: '详情' }));
    await user.click(await screen.findByRole('button', { name: '查看设计' }));

    expect(navigateMock).toHaveBeenCalledWith('/platform/reports/monthly-sales/published-designer');
  });

  it('opens a saved snapshot result from the snapshot records tab', async () => {
    const user = userEvent.setup();
    vi.spyOn(reportingApi, 'listReports').mockResolvedValue({
      items: [],
      total: 0,
      pageNo: 1,
      pageSize: 20,
      totalPages: 0,
      hasNext: false
    });
    vi.spyOn(reportingApi, 'listSnapshots').mockResolvedValue({
      items: [{
        id: '401',
        executionId: '301',
        reportDefinitionId: '101',
        reportCode: 'monthly-sales',
        reportName: '月度销售报表',
        reportVersionId: '201',
        reportRevisionNo: 2,
        reportVersionStatus: 'ARCHIVED',
        shared: false,
        createdAt: '2026-08-23T01:00:00Z',
        exports: []
      }],
      total: 1,
      pageNo: 1,
      pageSize: 20,
      totalPages: 1,
      hasNext: false
    });

    render(<ReportsPage />);

    await user.click(screen.getByRole('tab', { name: '快照记录' }));
    await user.click(await screen.findByRole('button', { name: '查看结果' }));

    expect(navigateMock).toHaveBeenCalledWith('/platform/reports/snapshots/401/viewer', {
      state: { listSource: { href: '/platform/reports?tab=snapshots', scrollY: 0 } }
    });
  });
});
