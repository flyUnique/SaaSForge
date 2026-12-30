import { renderWithDesign as render } from '../../test-support/renderWithDesign';
vi.mock('../../features/auth/AuthProvider', () => ({ useAuth: () => ({ me: { app: { appId: '2' }, tenant: { tenantId: '9', tenantType: 'ADMIN' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: 'Fixture', userType: 'INTERNAL' as const }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const }, sessionVersion: 'test-session', rolesSet: new Set(['SUPER_ADMIN']), permissionsSet: new Set<string>(), isAuthenticated: true }) }));
import * as installedApi from '../../shared/api/installedResourceApi';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import * as jobs from '../../shared/api/dataExchangeJobApi';
import * as templates from '../../shared/api/exchangeTemplateApi';
import { act, cleanup, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import type { ReactNode } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type { Credential } from '../../entities/credential/types';
import * as credentialApi from '../../shared/api/credentialApi';
import * as api from '../../shared/api/dataExchangeApi';
import { BiDataExchangePage } from './BiDataExchangePage';

vi.mock('../../features/permissions/PermissionGate', () => ({
  PermissionGate: ({ children }: { children: ReactNode | ((allowed: boolean) => ReactNode) }) => (
    <>{typeof children === 'function' ? children(true) : children}</>
  )
}));
vi.mock('../../features/permissions/usePermission', () => ({ usePermission: () => true }));

const emptyPage = { items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false };

function loadEmptyCatalog() {
  vi.spyOn(api, 'listExchangeDataSources').mockResolvedValue(emptyPage);
  vi.spyOn(api, 'listExchangeQueriesForManagement').mockResolvedValue(emptyPage);
  vi.spyOn(api, 'listDataSourceConfigRefs').mockResolvedValue([]);
}

describe('BiDataExchangePage workspaces', () => {
  beforeEach(() => {
    vi.spyOn(installedApi, 'listInstalledResources').mockResolvedValue([]);
    vi.spyOn(credentialApi, 'listCredentials').mockResolvedValue(emptyPage);
  });

  afterEach(() => { cleanup(); vi.restoreAllMocks(); });

  it('keeps authorized queries visible and retries only the failed source list', async () => {
    const user = userEvent.setup();
    loadEmptyCatalog();
    vi.mocked(api.listExchangeQueriesForManagement).mockResolvedValue({ ...emptyPage,
      items: [{ id: '1', queryCode: 'visible_query', metadataScope: 'APP', enabled: true }], total: 1, totalPages: 1 });
    vi.mocked(api.listExchangeDataSources).mockRejectedValueOnce(new Error('没有数据源读取权限'));
    render(<BiDataExchangePage />);
    expect(await screen.findByText('visible_query')).toBeVisible();
    expect(screen.getByRole('button', { name: '新增 Query' })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: '重试加载数据源列表' }));
    await waitFor(() => expect(screen.getByRole('button', { name: '新增 Query' })).toBeEnabled());
    expect(api.listExchangeQueriesForManagement).toHaveBeenCalledOnce();
    expect(api.listDataSourceConfigRefs).not.toHaveBeenCalled();
    expect(api.listExchangeDataSources).toHaveBeenCalledTimes(3);
    await user.click(screen.getByRole('tab', { name: '数据源管理' }));
    await waitFor(() => expect(api.listDataSourceConfigRefs).toHaveBeenCalledOnce());
    expect(api.listExchangeQueriesForManagement).toHaveBeenCalledOnce();
  });

  it('does not show a failed list as empty, then renders a genuine empty result on retry', async () => {
    const user = userEvent.setup();
    loadEmptyCatalog();
    vi.mocked(api.listExchangeQueriesForManagement).mockRejectedValueOnce(new Error('查询列表不可用'));
    vi.mocked(api.listExchangeDataSources).mockRejectedValue(new Error('数据源不可用'));
    vi.mocked(api.listDataSourceConfigRefs).mockRejectedValue(new Error('配置不可用'));
    render(<BiDataExchangePage />);
    await screen.findByRole('button', { name: '重试加载查询列表' });
    expect(screen.queryByRole('table')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '重试加载查询列表' }));
    expect(await screen.findByRole('table')).toBeInTheDocument();
    await user.click(screen.getByRole('tab', { name: '数据源管理' }));
    await screen.findByRole('button', { name: '重试加载默认数据源' });
    expect(screen.getByRole('button', { name: '重试加载配置引用' })).toBeEnabled();
    expect(screen.queryByRole('button', { name: '创建默认数据源并提交审核' })).not.toBeInTheDocument();
  });

  it('renders authorized sources when queries and configuration fail independently', async () => {
    const user = userEvent.setup();
    loadEmptyCatalog();
    vi.mocked(api.listExchangeQueriesForManagement).mockRejectedValue(new Error('查询不可用'));
    vi.mocked(api.listDataSourceConfigRefs).mockRejectedValue(new Error('配置不可用'));
    vi.mocked(api.listExchangeDataSources).mockResolvedValue({ ...emptyPage,
      items: [{ id: '1', dataSourceCode: 'visible_source', metadataScope: 'APP', enabled: true }], total: 1, totalPages: 1 });
    render(<BiDataExchangePage />);
    await user.click(await screen.findByRole('tab', { name: '数据源管理' }));
    expect(await screen.findByText('visible_source')).toBeVisible();
    expect(screen.getByRole('button', { name: '新增数据源' })).toBeEnabled();
    expect(screen.getByRole('button', { name: '重试加载配置引用' })).toBeEnabled();
  });

  it('opens jobs directly without reading source configuration or query metadata', async () => {
    loadEmptyCatalog();
    vi.spyOn(jobs, 'listExchangeJobs').mockResolvedValue(emptyPage);
    const path = '/platform/bi/data-exchange';
    const router = createMemoryRouter([{ path, element: <BiDataExchangePage /> }], { initialEntries: [path + '?tab=jobs'] });
    render(<RouterProvider router={router} />);
    await screen.findByRole('tab', { name: '导入导出任务', selected: true });
    await waitFor(() => expect(jobs.listExchangeJobs).toHaveBeenCalled());
    expect(api.listExchangeDataSources).not.toHaveBeenCalled();
    expect(api.listExchangeQueriesForManagement).not.toHaveBeenCalled();
    expect(api.listDataSourceConfigRefs).not.toHaveBeenCalled();

    await act(async () => { await router.navigate(path + '?tab=data-sources'); });
    await waitFor(() => expect(api.listDataSourceConfigRefs).toHaveBeenCalledOnce());
    expect(api.listExchangeDataSources).toHaveBeenCalledTimes(2);
    expect(api.listExchangeQueriesForManagement).not.toHaveBeenCalled();
  });

  it('follows navigation search and browser history when only the exchange tab changes', async () => {
    loadEmptyCatalog();
    vi.spyOn(jobs, 'listExchangeJobs').mockResolvedValue(emptyPage);
    vi.spyOn(templates, 'listExchangeTemplates').mockResolvedValue(emptyPage);
    const path = '/platform/bi/data-exchange';
    const router = createMemoryRouter([{ path, element: <BiDataExchangePage /> }], { initialEntries: [path + '?tab=queries'] });
    render(<RouterProvider router={router} />);
    await screen.findByRole('button', { name: '新增 Query' });
    await act(async () => { await router.navigate(path + '?tab=jobs'); });
    expect(await screen.findByRole('tab', { name: '导入导出任务', selected: true })).toBeInTheDocument();
    await act(async () => { await router.navigate(path + '?tab=templates'); });
    expect(await screen.findByRole('tab', { name: '导入导出模板', selected: true })).toBeInTheDocument();
    await act(async () => { await router.navigate(-1); });
    expect(await screen.findByRole('tab', { name: '导入导出任务', selected: true })).toBeInTheDocument();
    await act(async () => { await router.navigate(path + '?tab=data-sources&sourcePage=3'); });
    expect(await screen.findByRole('tab', { name: '数据源管理', selected: true })).toBeInTheDocument();
    await waitFor(() => expect(api.listExchangeDataSources).toHaveBeenCalledWith({ pageNo: 3, pageSize: 20 }));
  });

  it('recovers an empty last page only when its catalog is visible', async () => {
    const user = userEvent.setup();
    loadEmptyCatalog();
    vi.mocked(api.listExchangeDataSources).mockImplementation(async ({ pageNo }) => ({ ...emptyPage, pageNo }));
    const path = '/platform/bi/data-exchange';
    const router = createMemoryRouter([{ path, element: <BiDataExchangePage /> }], {
      initialEntries: [path + '?tab=queries&sourcePage=3&templateKeyword=orders']
    });
    render(<RouterProvider router={router} />);
    await waitFor(() => expect(screen.getByRole('button', { name: '新增 Query' })).toBeEnabled());
    expect(router.state.location.search).toBe('?tab=queries&sourcePage=3&templateKeyword=orders');
    await user.click(screen.getByRole('tab', { name: '数据源管理' }));
    await waitFor(() => expect(router.state.location.search).toBe('?tab=data-sources&sourcePage=1&templateKeyword=orders'));
    expect(api.listExchangeDataSources).toHaveBeenCalledWith({ pageNo: 1, pageSize: 20 });
    expect(api.listExchangeQueriesForManagement).toHaveBeenCalledOnce();
  });

  it('exposes the import and export task history from data access', async () => {
    loadEmptyCatalog();
    render(<BiDataExchangePage />);
    expect(await screen.findByRole('tab', { name: '导入导出任务' })).toBeInTheDocument();
  });

  it('shows App shared and tenant private ownership without changing the query data-range controls', async () => {
    const user = userEvent.setup();
    loadEmptyCatalog();
    vi.mocked(api.listExchangeQueriesForManagement).mockResolvedValue({ items: [
      { id: '1', queryCode: 'shared-query', metadataScope: 'APP', enabled: true },
      { id: '2', queryCode: 'private-query', metadataScope: 'TENANT', tenantId: '9', enabled: true }
    ], total: 2, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
    render(<BiDataExchangePage />);
    expect(await screen.findByText('App 共享')).toBeInTheDocument();
    expect(screen.getByText('租户私有')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '新增 Query' }));
    expect(screen.getByRole('radio', { name: '租户数据' })).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: '平台授权数据' })).toBeInTheDocument();
  });

  it.each(['queries', 'sources'] as const)('loads later server pages of %s instead of hiding resources after the first twenty', async (kind) => {
    const user = userEvent.setup();
    loadEmptyCatalog();
    if (kind === 'queries') vi.mocked(api.listExchangeQueriesForManagement).mockImplementation(async query => ({
      items: [{ id: String(query.pageNo), queryCode: `query_page_${query.pageNo}`, metadataScope: 'APP', enabled: true }],
      total: 21, pageNo: query.pageNo, pageSize: query.pageSize, totalPages: 2, hasNext: query.pageNo === 1
    }));
    else vi.mocked(api.listExchangeDataSources).mockImplementation(async query => ({
      items: [{ id: String(query.pageNo), dataSourceCode: `source_page_${query.pageNo}`, metadataScope: 'APP', enabled: true }],
      total: 21, pageNo: query.pageNo, pageSize: query.pageSize, totalPages: 2, hasNext: query.pageNo === 1
    }));
    render(<BiDataExchangePage />);
    if (kind === 'sources') await user.click(await screen.findByRole('tab', { name: '数据源管理' }));
    await screen.findByText(kind === 'queries' ? 'query_page_1' : 'source_page_1');
    await user.click(screen.getByTitle('2'));
    expect(await screen.findByText(kind === 'queries' ? 'query_page_2' : 'source_page_2')).toBeInTheDocument();
    expect(kind === 'queries' ? api.listExchangeQueriesForManagement : api.listExchangeDataSources)
      .toHaveBeenCalledWith(expect.objectContaining({ pageNo: 2, pageSize: 20 }));
    screen.getByTitle('1').focus();
    await user.keyboard('{Enter}');
    await screen.findByText(kind === 'queries' ? 'query_page_1' : 'source_page_1');
    expect(screen.getByTitle('1')).toHaveFocus();
  });

  it('includes the schemas of authorized tables and views in the source policy', async () => {
    const user = userEvent.setup();
    loadEmptyCatalog();
    vi.mocked(api.listDataSourceConfigRefs).mockResolvedValue([
      { label: 'Current DB', configRef: 'current', databaseType: 'POSTGRESQL', current: true }
    ]);
    vi.spyOn(api, 'createExchangeDataSource').mockResolvedValue({
      id: '11', dataSourceCode: 'synthetic_source', metadataScope: 'APP', enabled: true
    });
    const createVersion = vi.spyOn(api, 'createExchangeDataSourceVersion').mockRejectedValue(new Error('Test boundary'));
    render(<BiDataExchangePage />);
    await user.click(await screen.findByRole('tab', { name: '数据源管理' }));
    await user.click(screen.getByRole('button', { name: '新增数据源' }));
    await user.type(screen.getByRole('textbox', { name: 'Data Source 编码' }), 'synthetic_source');
    await user.type(screen.getByRole('textbox', { name: '授权表' }), 'reporting.sales\nreporting.costs');
    await user.type(screen.getByRole('textbox', { name: '授权视图' }), 'analytics.summary');
    await user.click(screen.getByRole('radio', { name: '复用服务端配置' }));
    await user.click(screen.getByRole('button', { name: '创建并提交审核数据源' }));
    expect(createVersion).toHaveBeenCalledWith('11', expect.objectContaining({
      resourcePolicy: expect.objectContaining({ schemas: ['reporting', 'analytics'] })
    }));
  });

  it.each([undefined, 'APPLIED', 'REVERTED', 'LOCAL_CHANGED'] as const)('shows installed Query application state %s alongside local status', async (applicationStatus) => {
    loadEmptyCatalog();
    vi.mocked(api.listExchangeQueriesForManagement).mockResolvedValue({
      items: [{ id: '101', queryCode: 'installed_query', metadataScope: 'APP', enabled: false }],
      total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false
    });
    vi.mocked(installedApi.listInstalledResources).mockResolvedValue([{
      resourceId: '101', installationId: '901', installationState: 'READY', managed: false, applicationStatus
    }]);
    render(<BiDataExchangePage />);
    expect(await screen.findByText(applicationStatus === 'APPLIED' ? '已正式应用' : applicationStatus === 'REVERTED'
      ? '已撤回正式应用' : applicationStatus === 'LOCAL_CHANGED' ? '本地版本已更新' : '已安装·随报表使用')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '编辑本地草稿 installed_query' })).toBeInTheDocument();
    expect(installedApi.listInstalledResources).toHaveBeenCalledWith('EXCHANGE_QUERY_VERSION', ['101']);
  });

  it('lets an operator grant an already published data source to the current tenant', async () => {
    const user = userEvent.setup();
    const source = {
      id: '9007199254740993', dataSourceCode: 'sample-readonly',
      metadataScope: 'APP' as const, currentPublishedVersionId: '9007199254740994', enabled: true
    };
    vi.spyOn(api, 'listExchangeDataSources').mockResolvedValue({
      items: [source], total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false
    });
    vi.spyOn(api, 'listExchangeQueriesForManagement').mockResolvedValue({
      items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false
    });
    vi.spyOn(api, 'listDataSourceConfigRefs').mockResolvedValue([]);
    const grant = vi.spyOn(api, 'grantDataSourceToCurrentTenant').mockResolvedValue();
    render(<BiDataExchangePage />);

    await user.click(await screen.findByRole('tab', { name: '数据源管理' }));
    await user.click(await screen.findByRole('button', { name: '授权当前租户 sample-readonly' }));

    expect(grant).toHaveBeenCalledWith('9007199254740993');
  });

  it.each([false, true])('saves a tenant Query with its contract and explicit fixed configuration %s', async (fixed) => {
    const user = userEvent.setup();
    vi.spyOn(api, 'listExchangeDataSources').mockResolvedValue({
      items: [{ id: '11', dataSourceCode: 'financial-readonly', metadataScope: 'APP',
        currentPublishedVersionId: '12', enabled: true }],
      total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false
    });
    vi.spyOn(api, 'listExchangeQueriesForManagement').mockResolvedValue({
      items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false
    });
    vi.spyOn(api, 'listDataSourceConfigRefs').mockResolvedValue([]);
    vi.spyOn(api, 'createExchangeQuery').mockResolvedValue({
      id: '21', queryCode: 'financial_summary', metadataScope: 'APP', enabled: true
    });
    const capture = vi.spyOn(api, 'captureDataSourceConfigRevision').mockResolvedValue({ revisionId: '9007199254740994' });
    const createVersion = vi.spyOn(api, 'createExchangeQueryVersion').mockResolvedValue({
      resourceType: 'QUERY', resourceId: '21', versionId: '22', versionNo: 1,
      source: 'ONLINE', status: 'DRAFT', contentDigest: 'a'.repeat(64)
    });
    const submitVersion = vi.spyOn(api, 'submitExchangeQueryVersion').mockResolvedValue({
      resourceType: 'QUERY', resourceId: '21', versionId: '22', versionNo: 1,
      source: 'ONLINE', status: 'PENDING_REVIEW', contentDigest: 'a'.repeat(64)
    });
    render(<BiDataExchangePage />);

    await user.click(await screen.findByRole('button', { name: '新增 Query' }));
    await user.type(screen.getByRole('textbox', { name: 'Query 编码' }), 'financial_summary');
    if (fixed) await user.click(screen.getByRole('checkbox', { name: '固定所选数据源的当前配置' }));
    await user.click(screen.getByRole('textbox', { name: 'SQL 编辑器' }));
    await user.paste(
      'SELECT f.period_debit AS amount FROM sample_reporting.record_facts f WHERE f.tenant_id = :__tenantId AND :__allScope = true');
    await user.type(screen.getByRole('textbox', { name: '作用域资源码' }), 'bi:dataset');
    await user.type(screen.getByRole('textbox', { name: '受保护表或视图' }), 'sample_reporting.record_facts');
    await user.click(screen.getByRole('button', { name: '保存草稿' }));

    if (fixed) expect(capture).toHaveBeenCalledWith('12');
    else expect(capture).not.toHaveBeenCalled();
    expect(createVersion).toHaveBeenCalledWith('21', expect.objectContaining({
      configRevisionId: fixed ? '9007199254740994' : undefined,
      securityScopeContract: {
        resourceCode: 'bi:dataset', contractVersion: 1, enforcementMode: 'SQL_GUARD',
        supportedDataScopeTypes: ['ALL'],
        protectedRelationsOrViews: ['sample_reporting.record_facts'],
        requiredSessionKeys: [], guardProfileCode: 'first-phase-v1'
      }
    }));
    await user.click(screen.getByRole('button', { name: '提交审核 Query' }));
    expect(submitVersion).toHaveBeenCalledWith('22');
    expect(api.createExchangeQuery).toHaveBeenCalledTimes(1);
  });

  it('defaults a new Query to a published Data Source', async () => {
    const user = userEvent.setup();
    vi.spyOn(api, 'listExchangeDataSources').mockResolvedValue({
      items: [
        { id: '11', dataSourceCode: 'CURRENT_APP_DB', metadataScope: 'APP', enabled: true },
        { id: '12', dataSourceCode: 'financial-readonly', metadataScope: 'APP', currentPublishedVersionId: '13', enabled: true }
      ], total: 2, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false
    });
    vi.spyOn(api, 'listExchangeQueriesForManagement').mockResolvedValue({
      items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false
    });
    vi.spyOn(api, 'listDataSourceConfigRefs').mockResolvedValue([]);
    render(<BiDataExchangePage />);

    await user.click(await screen.findByRole('button', { name: '新增 Query' }));
    expect(screen.getByRole('combobox', { name: 'Data Source' }).closest('.ant-select')).toHaveTextContent('financial-readonly / Published 13');
    expect(screen.queryByRole('option', { name: 'CURRENT_APP_DB / 未发布' })).not.toBeInTheDocument();
  });

  it('opens a pending Query version for a separate reviewer', async () => {
    const user = userEvent.setup();
    vi.spyOn(api, 'listExchangeDataSources').mockResolvedValue({
      items: [{ id: '11', dataSourceCode: 'financial-readonly', metadataScope: 'APP',
        currentPublishedVersionId: '12', enabled: true }],
      total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false
    });
    vi.spyOn(api, 'listExchangeQueriesForManagement').mockResolvedValue({
      items: [{ id: '21', queryCode: 'financial_detail', metadataScope: 'APP', enabled: true }],
      total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false
    });
    vi.spyOn(api, 'listDataSourceConfigRefs').mockResolvedValue([]);
    vi.spyOn(api, 'getLatestOpenExchangeQueryVersionId').mockResolvedValue('22');
    vi.spyOn(api, 'getExchangeQueryVersion').mockResolvedValue({
      resourceType: 'QUERY', resourceId: '21', versionId: '22', versionNo: 1,
      source: 'ONLINE', status: 'PENDING_REVIEW', contentDigest: 'a'.repeat(64),
      sql: 'SELECT f.account_code FROM sample_reporting.record_facts f WHERE f.tenant_id = :__tenantId AND :__allScope = true',
      dataScope: 'TENANT', dataSourceId: '11', dataSourceVersionId: '12',
      parameterSchema: { type: 'object', properties: {} },
      outputSchema: [{ name: 'account_code', type: 'STRING' }],
      maxRows: 1000, queryTimeoutSeconds: 15,
      securityScopeContract: {
        resourceCode: 'bi:dataset', contractVersion: 1, enforcementMode: 'SQL_GUARD',
        supportedDataScopeTypes: ['ALL'], protectedRelationsOrViews: ['sample_reporting.record_facts'],
        requiredSessionKeys: [], guardProfileCode: 'first-phase-v1'
      }
    });
    render(<BiDataExchangePage />);

    await user.click(await screen.findByRole('button', { name: '编辑 financial_detail' }));
    expect(await screen.findByRole('button', { name: '审批发布 Query' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '保存草稿' })).toBeDisabled();
  });

  it('shows all Query fields directly without saving and keeps tenant metadataScope local', async () => {
    const user = userEvent.setup();
    loadEmptyCatalog();
    const createVersion = vi.spyOn(api, 'createExchangeQueryVersion');
    render(<BiDataExchangePage />);

    await user.click(await screen.findByRole('button', { name: '新增 Query' }));
    expect(screen.queryByRole('navigation', { name: /步骤/ })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: '打开发布中心' })).not.toBeInTheDocument();
    await waitFor(() => expect(screen.getByLabelText('Query 编码')).toBeVisible());
    expect(screen.getByText('租户数据 Query 配置数据集访问控制并审核发布后，可随数据集作为跨环境依赖。')).toBeInTheDocument();
    expect(screen.getByLabelText('SQL 编辑器')).toBeVisible();
    expect(screen.getByText('输出 Schema')).toBeVisible();
    expect(createVersion).not.toHaveBeenCalled();
  });

  it('retains the exact selected App credential when switching JDBC port defaults', async () => {
    const user = userEvent.setup();
    loadEmptyCatalog();
    const credential: Credential = {
      id: '9007199254740993', code: 'reporting_reader', name: 'Reporting reader', kind: 'USERNAME_PASSWORD',
      status: 'ACTIVE', currentVersion: '1', policyGeneration: '1', versionNo: '1',
      createdAt: '2026-11-10T00:00:00Z', updatedAt: '2026-11-10T00:00:00Z'
    };
    vi.mocked(credentialApi.listCredentials).mockResolvedValue({
      ...emptyPage, total: 2, totalPages: 1,
      items: [{ ...credential, id: '9007199254740992', code: 'other_reader', name: 'Other reader' }, credential]
    });
    const getCredential = vi.spyOn(credentialApi, 'getCredential').mockResolvedValue(credential);
    const create = vi.spyOn(api, 'createExchangeDataSource').mockResolvedValue({
      id: '11', dataSourceCode: 'reporting_reader', metadataScope: 'APP', enabled: true
    });
    const createVersion = vi.spyOn(api, 'createExchangeDataSourceVersion').mockRejectedValue(new Error('Submission boundary'));
    render(<BiDataExchangePage />);
    await user.click(await screen.findByRole('tab', { name: '数据源管理' }));
    await user.click(screen.getByRole('button', { name: '新增数据源' }));
    await user.type(screen.getByRole('textbox', { name: 'Data Source 编码' }), 'reporting_reader');
    await user.type(screen.getByLabelText('Host'), 'db.internal');
    await user.type(screen.getByLabelText('Database'), 'reporting');
    const credentialSelect = screen.getByRole('combobox', { name: '数据库凭据' });
    const databaseType = screen.getByRole('combobox', { name: '数据库类型' });
    expect(databaseType.closest('.ant-select')).toHaveTextContent('PostgreSQL');
    expect(screen.getByLabelText('Port')).toHaveValue('5432');
    expect(credentialApi.listCredentials).toHaveBeenCalledWith(expect.objectContaining({
      kind: 'USERNAME_PASSWORD', status: 'ACTIVE'
    }), 'app', expect.any(AbortSignal));
    await user.click(credentialSelect);
    await user.click(await screen.findByText('Reporting reader · USERNAME_PASSWORD', { selector: '.ant-select-item-option-content' }));
    await waitFor(() => expect(getCredential).toHaveBeenCalledWith('9007199254740993', 'app', expect.any(AbortSignal)));
    await user.click(databaseType);
    await user.click(await screen.findByText('MySQL', { selector: '.ant-select-item-option-content' }));
    expect(screen.getByLabelText('Port')).toHaveValue('3306');
    expect(credentialSelect.closest('.ant-select')).toHaveTextContent('Reporting reader · USERNAME_PASSWORD');
    await user.click(databaseType);
    await user.click(await screen.findByText('ClickHouse', { selector: '.ant-select-item-option-content' }));
    expect(screen.getByLabelText('Port')).toHaveValue('8443');
    expect(credentialSelect.closest('.ant-select')).toHaveTextContent('Reporting reader · USERNAME_PASSWORD');
    await user.click(screen.getByRole('button', { name: '创建并提交审核数据源' }));
    await waitFor(() => expect(createVersion).toHaveBeenCalledWith('11', expect.objectContaining({
      databaseType: 'CLICKHOUSE',
      credentialMode: 'MANAGED',
      credentialId: '9007199254740993',
      connectionConfig: { host: 'db.internal', port: 8443, database: 'reporting', sslMode: 'VERIFY_FULL' }
    })));
    expect(create).toHaveBeenCalledWith({ dataSourceCode: 'reporting_reader', metadataScope: 'APP' });
  });

  it.each([['MYSQL', true], ['CLICKHOUSE', true], ['MYSQL', false], ['CLICKHOUSE', false]] as const)('uses only matching references when encrypted %s changes credential mode (reference available: %s)', async (databaseType, hasReference) => {
    const user = userEvent.setup();
    loadEmptyCatalog();
    vi.mocked(api.listExchangeDataSources).mockResolvedValue({
      items: [{ id: '11', dataSourceCode: 'external_reader', metadataScope: 'APP',
        currentPublishedVersionId: '12', enabled: true }],
      total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false
    });
    vi.mocked(api.listDataSourceConfigRefs).mockResolvedValue([
      { label: 'Current DB', configRef: 'saasforge.data-exchange.sources.current', databaseType: 'POSTGRESQL', current: true },
      ...(hasReference ? [{ label: 'External reader', configRef: 'saasforge.data-exchange.sources.reader', databaseType, current: false }] : [])
    ]);
    vi.spyOn(api, 'getExchangeDataSourceVersion').mockResolvedValue({
      resourceType: 'DATA_SOURCE', resourceId: '11', versionId: '12', versionNo: 1,
      source: 'ONLINE', status: 'PUBLISHED', contentDigest: 'a'.repeat(64), databaseType,
      credentialMode: 'ENCRYPTED_DB', configRef: null, credentialsConfigured: true,
      connectionConfig: { host: 'db.internal', port: 8443, database: 'reporting', sslMode: 'VERIFY_FULL' },
      resourcePolicy: { schemas: ['reporting'], tables: ['reporting.record'] }, tenantIsolationMode: 'SQL_GUARD'
    });
    const createVersion = vi.spyOn(api, 'createExchangeDataSourceVersion').mockRejectedValue(new Error('Test boundary'));
    render(<BiDataExchangePage />);
    await user.click(await screen.findByRole('tab', { name: '数据源管理' }));
    await user.click(await screen.findByRole('button', { name: '编辑配置 external_reader' }));
    await waitFor(() => expect(screen.getByLabelText('Host')).toHaveValue('db.internal'));
    const reuse = screen.getByRole('radio', { name: '复用服务端配置' });
    await user.click(reuse);
    if (hasReference) await user.click(screen.getByRole('button', { name: '提交审核数据源' }));
    if (hasReference) {
      expect(createVersion).toHaveBeenCalledWith('11', expect.objectContaining({
        databaseType, credentialMode: 'CONFIG_REF', configRef: 'saasforge.data-exchange.sources.reader'
      }));
    } else {
      expect(createVersion).not.toHaveBeenCalled();
      expect(reuse).toBeDisabled();
      expect(screen.getByRole('radio', { name: '输入数据库连接' })).toBeChecked();
      expect(screen.queryByRole('combobox', { name: '服务端配置引用' })).not.toBeInTheDocument();
    }
  });

  it('explains target-only configuration before a data source is submitted', async () => {
    const user = userEvent.setup();
    loadEmptyCatalog();
    const createVersion = vi.spyOn(api, 'createExchangeDataSourceVersion');
    render(<BiDataExchangePage />);

    await user.click(await screen.findByRole('tab', { name: '数据源管理' }));
    await user.click(screen.getByRole('button', { name: '新增数据源' }));
    expect(screen.getByText('目标环境的连接配置需在目标服务单独维护')).toBeInTheDocument();
    await waitFor(() => expect(screen.getByLabelText('Host')).toBeVisible());
    expect(screen.getByLabelText('Data Source 编码')).toBeVisible();
    expect(screen.queryByRole('navigation', { name: /步骤/ })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '创建并提交审核数据源' })).toBeEnabled();
    expect(createVersion).not.toHaveBeenCalled();
  });
});
