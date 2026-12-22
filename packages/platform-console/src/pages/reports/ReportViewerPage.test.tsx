import { act, cleanup, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { reportingApi } from '../../shared/api/reportingApi';
import { ApiError } from '../../shared/api/httpClient';
import type { ReportSnapshotCommands } from '../../features/reporting/renderer/ReportRendererRegistry';
import { ReportViewerPage } from './ReportViewerPage';

const route = vi.hoisted(() => ({ reportCode: 'monthly-sales' as string | undefined, snapshotId: undefined as string | undefined }));
const navigation = vi.hoisted(() => ({ navigate: vi.fn(), state: undefined as unknown }));
const permissions = vi.hoisted(() => new Set<string>());
const renderedViewer = vi.hoisted(() => ({ commands: undefined as ReportSnapshotCommands | undefined }));

vi.mock('react-router-dom', () => ({ useLocation: () => ({ state: navigation.state }), useNavigate: () => navigation.navigate, useParams: () => route }));
vi.mock('../../features/auth/AuthProvider', () => ({
  useAuth: () => ({ permissionsSet: permissions, rolesSet: new Set<string>(), isAuthenticated: true })
}));
vi.mock('../../features/reporting/viewer/ReportSnapshotViewer', async () => {
  const actual = await vi.importActual<typeof import('../../features/reporting/viewer/ReportSnapshotViewer')>('../../features/reporting/viewer/ReportSnapshotViewer');
  return {
    ...actual,
    ReportSnapshotViewer: (props: Parameters<typeof actual.ReportSnapshotViewer>[0]) => {
      renderedViewer.commands = props.commands;
      return actual.ReportSnapshotViewer(props);
    }
  };
});
vi.mock('../../features/reporting/execution/ReportRunPanel', () => ({
  ReportRunPanel: ({ reportCode, reportVersionId, definition, onSnapshotAvailable }: { reportCode: string; reportVersionId?: string; definition: { parameters: Array<{ parameterKey: string }> }; onSnapshotAvailable: (snapshotId: string) => Promise<void> }) => <div>{`${reportCode}:${reportVersionId ?? ''}:${definition.parameters.map((parameter) => parameter.parameterKey).join(',')}`}<button onClick={() => void onSnapshotAvailable('401')}>open snapshot</button></div>
}));
vi.mock('../../features/reporting/viewer/SpreadsheetViewer', () => ({
  SpreadsheetViewer: () => <div data-testid="spreadsheet-viewer-grid" />
}));
vi.mock('../../features/reporting/sharing/ReportShareDrawer', () => ({
  ReportShareDrawer: ({ snapshotId, viewType, onClose }: { snapshotId: string; viewType?: string; onClose: () => void }) => <div data-testid="share-drawer">{snapshotId}:{viewType ?? 'missing'}<button onClick={onClose}>close share drawer</button></div>
}));

describe('ReportViewerPage', () => {
  beforeEach(() => { permissions.add('report:execution:run'); });
  it('does not offer a new execution to a snapshot-only viewer', async () => {
    permissions.delete('report:execution:run');
    vi.spyOn(reportingApi, 'getRuntimeDefinitionByCode').mockResolvedValue({ version: publishedVersion(), managed: false });
    await act(async () => { render(<ReportViewerPage />); });
    expect(reportingApi.getRuntimeDefinitionByCode).not.toHaveBeenCalled();
    expect(screen.getByRole('heading', { level: 1, name: '报表查看' })).toBeVisible();
    expect(screen.queryByText('monthly-sales:201:cutoff')).not.toBeInTheDocument();
    expect(screen.getByText('当前页面仅支持查看报表结果')).toBeInTheDocument();
  });
  afterEach(() => {
    route.reportCode = 'monthly-sales';
    route.snapshotId = undefined;
    cleanup();
    vi.restoreAllMocks();
    navigation.navigate.mockReset();
    navigation.state = undefined;
    permissions.clear();
    renderedViewer.commands = undefined;
  });

  it('hydrates the run panel from the runtime definition resolved by report code', async () => {
    vi.spyOn(reportingApi, 'getRuntimeDefinitionByCode').mockResolvedValue({ version: publishedVersion(), managed: false });

    render(<ReportViewerPage />);

    await waitFor(() => expect(reportingApi.getRuntimeDefinitionByCode).toHaveBeenCalledWith('monthly-sales'));
    expect(await screen.findByText('monthly-sales:201:cutoff')).toBeInTheDocument();
  });

  it('lets users return to the report resource list from the viewer', async () => {
    const user = userEvent.setup();
    vi.spyOn(reportingApi, 'getRuntimeDefinitionByCode').mockResolvedValue({ version: publishedVersion(), managed: false });

    render(<ReportViewerPage />);
    await screen.findByText('monthly-sales:201:cutoff');

    await user.click(screen.getByRole('button', { name: '返回报表列表' }));

    expect(navigation.navigate).toHaveBeenCalledWith('/platform/reports');
  });

  it('rejects a viewer return address outside the report list', async () => {
    navigation.state = { listSource: { href: '//external.example/platform/reports', scrollY: 500 } };
    vi.spyOn(reportingApi, 'getRuntimeDefinitionByCode').mockResolvedValue({ version: publishedVersion(), managed: false });
    render(<ReportViewerPage />);

    await userEvent.click(screen.getByRole('button', { name: '返回报表列表' }));

    expect(navigation.navigate).toHaveBeenCalledWith('/platform/reports');
  });

  it('does not retain the previous report definition when a new route load fails', async () => {
    const getRuntimeDefinitionByCode = vi.spyOn(reportingApi, 'getRuntimeDefinitionByCode')
      .mockResolvedValueOnce({ version: publishedVersion(), managed: false })
      .mockRejectedValueOnce(new Error('加载失败'));
    const view = render(<ReportViewerPage />);

    expect(await screen.findByText('monthly-sales:201:cutoff')).toBeInTheDocument();

    route.reportCode = 'quarterly-sales';
    view.rerender(<ReportViewerPage />);

    await waitFor(() => expect(getRuntimeDefinitionByCode).toHaveBeenLastCalledWith('quarterly-sales'));
    expect(await screen.findByText('加载失败')).toBeInTheDocument();
    expect(screen.queryByText('quarterly-sales:201:cutoff')).not.toBeInTheDocument();
  });

  it('shows a business message when the report has no published version', async () => {
    vi.spyOn(reportingApi, 'getRuntimeDefinitionByCode')
      .mockRejectedValue(new ApiError('validation', 'REPORT_NOT_FOUND', 404, 'REPORT_NOT_FOUND'));

    render(<ReportViewerPage />);

    expect(await screen.findByText('当前报表没有可查看的发布版本')).toBeInTheDocument();
  });

  it('opens a saved snapshot by snapshot id without submitting a new run', async () => {
    route.reportCode = undefined;
    route.snapshotId = '401';
    vi.spyOn(reportingApi, 'getSnapshotForViewer').mockResolvedValue(workbookSnapshot());
    vi.spyOn(reportingApi, 'getVersion').mockResolvedValue(publishedVersion());

    render(<ReportViewerPage />);

    await waitFor(() => expect(reportingApi.getSnapshotForViewer).toHaveBeenCalledWith('401'));
    await waitFor(() => expect(reportingApi.getVersion).toHaveBeenCalledWith('101', '201'));
    expect(screen.getByTestId('spreadsheet-viewer-grid')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'open snapshot' })).not.toBeInTheDocument();
  });

  it('routes a custom presentation snapshot through the renderer host', async () => {
    const user = userEvent.setup();
    vi.spyOn(reportingApi, 'getRuntimeDefinitionByCode').mockResolvedValue({ version: customPublishedVersion(), managed: false });
    vi.spyOn(reportingApi, 'getSnapshotForViewer').mockResolvedValue(customSnapshot());

    const view = render(<ReportViewerPage />);
    await user.click(await screen.findByRole('button', { name: 'open snapshot' }));

    expect(await screen.findByRole('heading', { name: 'Authenticated summary' })).toBeInTheDocument();
    expect(view.container.querySelector('.operation-summary--compact')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'PDF' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '分享' })).not.toBeInTheDocument();
    expect(Object.keys(renderedViewer.commands ?? {})).toEqual(['print']);
    expect(screen.queryByTestId('spreadsheet-viewer-grid')).not.toBeInTheDocument();
  });

  it('injects only implemented commands authorized for a fully permitted viewer', async () => {
    const user = userEvent.setup();
    permissions.add('report:snapshot:export');
    permissions.add('report:snapshot:share');
    permissions.add('report:execution:run');
    vi.spyOn(reportingApi, 'getRuntimeDefinitionByCode').mockResolvedValue({ version: customPublishedVersion(), managed: false });
    vi.spyOn(reportingApi, 'getSnapshotForViewer').mockResolvedValue(customSnapshot());

    render(<ReportViewerPage />);
    await user.click(await screen.findByRole('button', { name: 'open snapshot' }));
    await screen.findByRole('heading', { name: 'Authenticated summary' });

    expect(Object.keys(renderedViewer.commands ?? {}).sort()).toEqual([
      'exportPdf', 'exportPng', 'exportXlsx', 'print', 'share'
    ]);
    expect(renderedViewer.commands?.rerun).toBeUndefined();
    expect(screen.getByRole('button', { name: '分享' })).toBeInTheDocument();
  });

  it('opens the authenticated share drawer through the injected renderer command', async () => {
    const user = userEvent.setup();
    permissions.add('report:snapshot:share');
    vi.spyOn(reportingApi, 'getRuntimeDefinitionByCode').mockResolvedValue({ version: customPublishedVersion(), managed: false });
    vi.spyOn(reportingApi, 'getSnapshotForViewer').mockResolvedValue(customSnapshot());

    render(<ReportViewerPage />);
    await user.click(await screen.findByRole('button', { name: 'open snapshot' }));
    await user.click(await screen.findByRole('button', { name: '分享' }));

    expect(await screen.findByTestId('share-drawer')).toHaveTextContent('401:CUSTOM');
  });
});

function publishedVersion() {
  return {
    id: '201', reportDefinitionId: '101', revisionNo: 2, status: 'PUBLISHED' as const, definitionContentDigest: 'digest', validation: null,
    versionNo: '7', createdAt: '2026-08-22T00:00:00Z', updatedAt: '2026-08-22T00:00:00Z',
    definition: { schemaVersion: 1, title: '销售报表', parameters: [{ parameterKey: 'cutoff', valueType: 'DATE' as const, required: true }], datasets: [], workbook: { sheets: [] }, resultSlots: [], presentation: { viewType: 'WORKBOOK' as const, rendererKey: null, rendererContractVersion: null, rendererConfig: null }, zoneId: 'Asia/Shanghai', locale: 'zh-CN' }
  };
}

function customPublishedVersion() {
  return {
    ...publishedVersion(),
    definition: {
      ...publishedVersion().definition,
      presentation: { viewType: 'CUSTOM' as const, rendererKey: 'operation_summary', rendererContractVersion: 'v2', rendererConfig: authenticatedV2Config() }
    }
  };
}

function customSnapshot() {
  return {
    id: '401', executionId: '301', reportDefinitionId: '101', reportVersionId: '201', createdAt: '2026-08-23T00:00:00Z',
    presentation: { viewType: 'CUSTOM' as const, rendererKey: 'operation_summary', rendererContractVersion: 'v2', rendererConfig: authenticatedV2Config() },
    manifest: { schemaVersion: 1, executionId: '301', reportDefinitionId: '101', reportVersionId: '201', definitionContentDigest: 'definition', compiledPlanDigest: 'plan', compilerVersion: '1', executedAt: '2026-08-23T00:00:00Z', zoneId: 'Asia/Hong_Kong', locale: 'en', datasetExecutionStamps: {}, slotSchemas: {}, repeatRegionRowCounts: {}, encodedPayloadBytes: '1' },
    cellValues: {}, regionResults: {}, slotResults: {}
  };
}

function authenticatedV2Config() {
  return { density: 'COMPACT', title: 'Authenticated summary', emptyText: 'No sales', showSlotTitles: false, tablePageSize: 1 };
}

function workbookSnapshot() {
  return {
    ...customSnapshot(),
    presentation: { viewType: 'WORKBOOK' as const, rendererKey: null, rendererContractVersion: null, rendererConfig: null }
  };
}
