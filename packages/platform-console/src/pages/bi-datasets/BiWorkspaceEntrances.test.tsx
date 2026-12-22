import { act, cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter, RouterProvider, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { PlatformConsoleAuthProvider } from '../../features/auth/AuthProvider';
import type { PlatformConsoleAuthState } from '../../types';
import type { BiDatasetSummary, BiDatasetVersion, BiPublishedQuery } from '../../entities/bi/catalogTypes';
import type { BiDimensionVersion, BiMetricVersion, BiChartVersion } from '../../entities/bi/visualizationTypes';
import type { BiDashboardVersion } from '../../entities/bi/dashboardTypes';
import * as api from '../../shared/api/biApi';
import * as installations from '../../shared/api/installedResourceApi';
import { BiDatasetsPage } from './BiDatasetsPage';
import { BiDatasetEditorPage } from './BiDatasetEditorPage';
import { BiSemanticsPage } from '../bi-semantics/BiSemanticsPage';
import { BiDimensionEditorPage } from '../bi-semantics/BiDimensionEditorPage';
import { BiMetricEditorPage } from '../bi-semantics/BiMetricEditorPage';
import { BiChartsPage } from '../bi-charts/BiChartsPage';
import { BiChartEditorPage } from '../bi-charts/BiChartEditorPage';
import { BiDashboardsPage } from '../bi-dashboards/BiDashboardsPage';
import { BiDashboardDesignerPage } from '../bi-dashboard-designer/BiDashboardDesignerPage';

const resourceId = '9007199254740993101', versionId = '9007199254740993201';
const dataset: BiDatasetSummary = { datasetId: resourceId, code: 'sales', name: '销售数据集', enabled: true, currentPublishedVersionId: versionId, versionNo: '9007199254740993007' };
const datasetVersion: BiDatasetVersion = { versionId, datasetId: resourceId, revisionNo: 2, status: 'DRAFT', queryVersionId: '401', parameterSchemaSnapshot: '{"type":"object","properties":{}}', outputSchemaSnapshot: '[{"name":"amount","type":"DECIMAL","sensitive":false}]', bindings: [], maxRows: 500, queryTimeoutSeconds: 15, cacheTtlSeconds: 60, versionNo: '9007199254740993003' };
const query: BiPublishedQuery = { queryId: '301', queryCode: 'sales_query', queryVersionId: '401', queryVersionDigest: 'query-digest', dataSourceId: '501', dataSourceVersionId: '601', dataScopeResourceCode: 'reporting:sales', dataScopeEnforcement: 'SQL_GUARD', parameterSchemaSnapshot: '{"type":"object","properties":{}}', outputSchemaSnapshot: '[]', maxRows: 500, queryTimeoutSeconds: 15 };
const dimension = { dimensionId: resourceId, datasetId: resourceId, code: 'amount', name: '金额维度', enabled: true, currentPublishedVersionId: versionId, versionNo: '7' };
const dimensionVersion: BiDimensionVersion = { versionId, dimensionId: resourceId, datasetId: resourceId, datasetVersionId: '601', revisionNo: 2, status: 'DRAFT', sourceColumn: 'amount', valueType: 'DECIMAL', semanticType: 'CATEGORY', versionNo: '9007199254740993003' };
const metric = { metricId: resourceId, datasetId: resourceId, code: 'amount', name: '金额指标', enabled: true, currentPublishedVersionId: versionId, versionNo: '7' };
const metricVersion: BiMetricVersion = { versionId, metricId: resourceId, datasetId: resourceId, datasetVersionId: '601', revisionNo: 2, status: 'DRAFT', sourceColumn: 'amount', aggregation: 'SUM', resultType: 'DECIMAL', versionNo: '9007199254740993003' };
const chart = { chartId: resourceId, code: 'sales-chart', name: '销售图表', enabled: true, currentPublishedVersionId: versionId, versionNo: '7' };
const chartVersion: BiChartVersion = { versionId, chartId: resourceId, datasetVersionId: '601', revisionNo: 2, status: 'DRAFT', chartType: 'TABLE', dimensions: [], metrics: [], versionNo: '9007199254740993003' };
const dashboard = { dashboardId: resourceId, code: 'sales-dashboard', name: '销售看板', enabled: true, currentPublishedVersionId: versionId, isDefault: false, displayOrder: 0, versionNo: '7' };
const dashboardVersion: BiDashboardVersion = { versionId, dashboardId: resourceId, revisionNo: 2, status: 'DRAFT', title: '销售看板', gridColumns: 12, rowHeight: 32, gridGap: 8, renderer: { rendererType: 'GRID', rendererConfig: {} }, widgets: [], filters: [], filterBindings: [], versionNo: '9007199254740993003' };
const auth: PlatformConsoleAuthState = { me: { app: { appId: '2', appCode: 'platform', appName: '平台', appVersion: '0' }, tenant: { tenantId: '9', tenantCode: 'admin', tenantName: '管理租户', tenantType: 'ADMIN', tenantVersion: '0' }, principal: { principalType: 'SYS_USER', principalId: '1', displayName: '管理员', userType: 'INTERNAL' }, dataScopes: [], roleCodes: [], permissionCodes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' }, sessionVersion: 'a', permissionsSet: new Set(['dataset','semantic','chart','dashboard'].flatMap(resource => ['read','write','publish'].map(action => `bi:${resource}:${action}`))), rolesSet: new Set(), availableTenants: [], isAuthenticated: true, isInitializing: false, isSwitchingTenant: false, logout: vi.fn(), refreshMe: async () => null, loadAvailableTenants: async () => [], switchTenant: async () => undefined };
const page = <T,>(items: T[]) => ({ items, total: items.length, pageNo: 1, pageSize: 20, totalPages: items.length ? 1 : 0, hasNext: false });
const NativeRequest = globalThis.Request;
beforeEach(() => {
 vi.stubGlobal('Request', class extends NativeRequest { constructor(input: RequestInfo | URL, init?: RequestInit) { super(input, { ...init, signal: undefined }); } });
 vi.spyOn(window, 'scrollTo').mockImplementation(() => {});
 vi.spyOn(installations, 'listInstalledResources').mockResolvedValue([]);
 vi.spyOn(api, 'listDatasets').mockResolvedValue(page([dataset])); vi.spyOn(api, 'getDataset').mockResolvedValue(dataset); vi.spyOn(api, 'getDatasetVersion').mockImplementation(async id => id === '601' ? { ...datasetVersion, versionId: '601', status: 'PUBLISHED' } : datasetVersion); vi.spyOn(api, 'createDatasetDraft').mockResolvedValue(datasetVersion); vi.spyOn(api, 'listPublishedQueryCatalog').mockResolvedValue([query]);
 vi.spyOn(api, 'listDimensions').mockResolvedValue(page([dimension])); vi.spyOn(api, 'getDimension').mockResolvedValue(dimension); vi.spyOn(api, 'getDimensionVersion').mockResolvedValue(dimensionVersion); vi.spyOn(api, 'createDimensionDraft').mockResolvedValue(dimensionVersion);
 vi.spyOn(api, 'listMetrics').mockResolvedValue(page([metric])); vi.spyOn(api, 'getMetric').mockResolvedValue(metric); vi.spyOn(api, 'getMetricVersion').mockResolvedValue(metricVersion); vi.spyOn(api, 'createMetricDraft').mockResolvedValue(metricVersion);
 vi.spyOn(api, 'listCharts').mockResolvedValue(page([chart])); vi.spyOn(api, 'getChart').mockResolvedValue(chart); vi.spyOn(api, 'getChartVersion').mockResolvedValue(chartVersion); vi.spyOn(api, 'createChartDraft').mockResolvedValue(chartVersion);
 vi.spyOn(api, 'listDashboards').mockResolvedValue(page([dashboard])); vi.spyOn(api, 'getDashboard').mockResolvedValue(dashboard); vi.spyOn(api, 'getDashboardVersion').mockResolvedValue(dashboardVersion); vi.spyOn(api, 'createDashboardDraft').mockResolvedValue(dashboardVersion);
});
afterEach(() => { cleanup(); vi.restoreAllMocks(); vi.unstubAllGlobals(); });
function Location() { const location = useLocation(); return <output aria-label="当前路由">{location.pathname + location.search}</output>; }
function setup(initial: string, state = auth) {
 const routes = [
  { path: '/platform/bi/datasets', element: <BiDatasetsPage /> }, { path: '/platform/bi/datasets/:datasetId', element: <BiDatasetEditorPage /> },
  { path: '/platform/bi/semantics', element: <BiSemanticsPage /> }, { path: '/platform/bi/semantics/dimensions/:dimensionId', element: <BiDimensionEditorPage /> }, { path: '/platform/bi/semantics/metrics/:metricId', element: <BiMetricEditorPage /> },
  { path: '/platform/bi/charts', element: <BiChartsPage /> }, { path: '/platform/bi/charts/:chartId', element: <BiChartEditorPage /> },
  { path: '/platform/bi/dashboards', element: <BiDashboardsPage /> }, { path: '/platform/bi/dashboards/:dashboardId/designer', element: <BiDashboardDesignerPage /> }
 ].map(route => ({ ...route, element: <>{route.element}<Location /></> }));
 const router = createMemoryRouter(routes, { initialEntries: [initial] });
 const view = renderWithDesign(<PlatformConsoleAuthProvider auth={state}><RouterProvider router={router} /></PlatformConsoleAuthProvider>);
 return { router, view };
}
it.each([
 ['dataset', '/platform/bi/datasets', '销售数据集', '编辑草稿', `/platform/bi/datasets/${versionId}`],
 ['dimension', '/platform/bi/semantics?tab=dimensions', '金额维度', '编辑草稿', `/platform/bi/semantics/dimensions/${versionId}`],
 ['metric', '/platform/bi/semantics?tab=metrics', '金额指标', '编辑草稿', `/platform/bi/semantics/metrics/${versionId}`],
 ['chart', '/platform/bi/charts', '销售图表', '编辑草稿', `/platform/bi/charts/${versionId}`],
 ['dashboard', '/platform/bi/dashboards', '销售看板', '设计草稿', `/platform/bi/dashboards/${versionId}/designer`]
])('opens the explicit %s draft in its native workspace using the returned version ID', async (kind, origin, name, action, target) => {
 setup(origin); await screen.findByText(name);
 expect(api.createDatasetDraft).not.toHaveBeenCalled(); expect(api.createDimensionDraft).not.toHaveBeenCalled(); expect(api.createMetricDraft).not.toHaveBeenCalled(); expect(api.createChartDraft).not.toHaveBeenCalled(); expect(api.createDashboardDraft).not.toHaveBeenCalled();
 await userEvent.click(screen.getByRole('button', { name: action }));
 await waitFor(() => expect(screen.getByLabelText('当前路由')).toHaveTextContent(target)); expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
 const loader = kind === 'dataset' ? api.getDatasetVersion : kind === 'dimension' ? api.getDimensionVersion : kind === 'metric' ? api.getMetricVersion : kind === 'chart' ? api.getChartVersion : api.getDashboardVersion;
 await waitFor(() => expect(loader).toHaveBeenCalledWith(versionId));
});
it('keeps initial creation in a native overlay and opens the full workspace only after a real saved version', async () => {
 const create = vi.spyOn(api, 'createDataset').mockResolvedValue(datasetVersion); setup('/platform/bi/datasets');
 await userEvent.click(await screen.findByRole('button', { name: '新增数据集' })); expect(await screen.findByRole('dialog', { name: '新增数据集' })).toBeInTheDocument(); expect(create).not.toHaveBeenCalled();
 fireEvent.change(await screen.findByLabelText('编码'), { target: { value: 'sales' } }); fireEvent.change(screen.getByLabelText('名称'), { target: { value: '销售数据集' } });
 await userEvent.click(screen.getByRole('button', { name: '保存草稿' }));
 await waitFor(() => expect(screen.getByLabelText('当前路由')).toHaveTextContent(`/platform/bi/datasets/${versionId}`)); expect(screen.queryByRole('dialog')).not.toBeInTheDocument(); expect(create).toHaveBeenCalledOnce();
});
it('returns to the exact filtered source after a canceled dirty Back and confirmed departure', async () => {
 const { router } = setup('/platform/bi/datasets?metadataScope=APP&datasetKeyword=sales&datasetPageNo=2&datasetPageSize=20');
 await screen.findByText('销售数据集'); await userEvent.click(screen.getByRole('button', { name: '编辑草稿' })); await screen.findByDisplayValue('销售数据集');
 fireEvent.change(screen.getByLabelText('名称'), { target: { value: '尚未保存' } }); act(() => { void router.navigate(-1); });
 await userEvent.click(await screen.findByRole('button', { name: '继续编辑' })); expect(screen.getByLabelText('名称')).toHaveValue('尚未保存');
 await userEvent.click(screen.getByRole('button', { name: '返回数据集列表' })); await userEvent.click(await screen.findByRole('button', { name: /离\s*开/ }));
 await screen.findByText('销售数据集'); expect(screen.getByLabelText('当前路由')).toHaveTextContent('metadataScope=APP&datasetKeyword=sales&datasetPageNo=2&datasetPageSize=20'); expect(screen.getByLabelText('编码或名称')).toHaveValue('sales');
 expect(api.listDatasets).toHaveBeenLastCalledWith(expect.objectContaining({ keyword: 'sales', pageNo: 2, pageSize: 20 }));
});
it('keeps a direct read-only version readable without granting native write-only preview or creating another draft', async () => {
 setup(`/platform/bi/datasets/${versionId}`, { ...auth, permissionsSet: new Set(['bi:dataset:read']) }); await screen.findByDisplayValue('销售数据集');
 expect(screen.getByLabelText('名称')).toBeDisabled(); expect(screen.getByRole('button', { name: '保存草稿' })).toBeDisabled(); expect(screen.getByRole('button', { name: '预览' })).toBeDisabled(); expect(api.createDatasetDraft).not.toHaveBeenCalled();
});
it('discards an old-owner draft response instead of navigating the replacement tenant', async () => {
 let finish!: (version: BiDatasetVersion) => void; vi.mocked(api.createDatasetDraft).mockImplementationOnce(() => new Promise<Awaited<ReturnType<typeof api.createDatasetDraft>>>(resolve => { finish = resolve; }));
 const { router, view } = setup('/platform/bi/datasets'); await screen.findByText('销售数据集'); await userEvent.click(screen.getByRole('button', { name: '编辑草稿' }));
 const next = { ...auth, sessionVersion: 'b', me: { ...auth.me!, tenant: { ...auth.me!.tenant, tenantId: '10' } } };
 view.rerender(<PlatformConsoleAuthProvider auth={next}><RouterProvider router={router} /></PlatformConsoleAuthProvider>);
 await screen.findByText('销售数据集'); await act(async () => finish(datasetVersion));
 expect(screen.getByLabelText('当前路由')).toHaveTextContent('/platform/bi/datasets'); expect(screen.getByLabelText('当前路由')).not.toHaveTextContent(versionId); expect(api.getDatasetVersion).not.toHaveBeenCalled();
});
it('waits for an initial direct new route save to settle before replacing it with the real identity', async () => {
 const createdRoot: BiDatasetSummary = { ...dataset, name: '新建销售数据集', currentPublishedVersionId: undefined, enabled: false, versionNo: '0' };
 const createdVersion: BiDatasetVersion = { ...datasetVersion, revisionNo: 1, versionNo: '0' };
 vi.mocked(api.getDatasetVersion).mockResolvedValue(createdVersion);
 let finishRoot!: (value: BiDatasetSummary) => void; const rootRead = vi.mocked(api.getDataset).mockResolvedValue(createdRoot).mockImplementationOnce(() => new Promise<BiDatasetSummary>(resolve => { finishRoot = resolve; }));
 let finish!: (value: BiDatasetVersion) => void; const create = vi.spyOn(api, 'createDataset').mockImplementationOnce(() => new Promise<Awaited<ReturnType<typeof api.createDataset>>>(resolve => { finish = resolve; }));
 setup('/platform/bi/datasets/new'); await screen.findByRole('dialog', { name: '数据集编辑' });
 fireEvent.change(await screen.findByLabelText('编码'), { target: { value: 'sales' } }); fireEvent.change(screen.getByLabelText('名称'), { target: { value: '新建销售数据集' } });
 await userEvent.click(screen.getByRole('button', { name: '保存草稿' })); await waitFor(() => expect(create).toHaveBeenCalledOnce());
 expect(screen.getByLabelText('当前路由')).toHaveTextContent('/new'); expect(screen.getByRole('button', { name: '返回数据集列表' })).toBeDisabled();
 await act(async () => finish(createdVersion));
 await waitFor(() => expect(rootRead).toHaveBeenCalledWith(resourceId));
 expect(screen.getByLabelText('当前路由')).toHaveTextContent('/new'); expect(screen.getByRole('button', { name: '返回数据集列表' })).toBeDisabled();
 await act(async () => finishRoot(createdRoot));
 await waitFor(() => expect(screen.getByLabelText('当前路由')).toHaveTextContent(`/platform/bi/datasets/${versionId}`)); expect(screen.queryByRole('dialog')).not.toBeInTheDocument(); expect(create).toHaveBeenCalledOnce();
 await screen.findByDisplayValue('新建销售数据集');
});
it('preserves list read access without exposing a draft write action', async () => {
 setup('/platform/bi/datasets', { ...auth, permissionsSet: new Set(['bi:dataset:read']) }); await screen.findByText('销售数据集');
 expect(screen.getByRole('button', { name: '编辑草稿' })).toBeDisabled(); expect(screen.getByRole('button', { name: '新增数据集' })).toBeDisabled();
 await userEvent.click(screen.getByRole('button', { name: '详情' })); expect(await screen.findByRole('dialog', { name: '数据集详情' })).toBeInTheDocument(); expect(api.createDatasetDraft).not.toHaveBeenCalled();
});
