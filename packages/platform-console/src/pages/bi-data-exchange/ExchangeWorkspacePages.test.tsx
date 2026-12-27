import { renderWithDesign as render } from '../../test-support/renderWithDesign';
import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter, MemoryRouter, Route, RouterProvider, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { Credential } from '../../entities/credential/types';
import * as credentialApi from '../../shared/api/credentialApi';
import * as api from '../../shared/api/dataExchangeApi';
import { ApiError } from '../../shared/api/httpClient';
import * as templates from '../../shared/api/exchangeTemplateApi';
import * as installed from '../../shared/api/installedResourceApi';
import { ExchangeDataSourceWorkspacePage, ExchangeQueryWorkspacePage, ExchangeTemplateWorkspacePage } from './ExchangeWorkspacePages';

const access = vi.hoisted(() => ({ write: false, read: true, session: 'session', only: undefined as string[] | undefined }));
vi.mock('../../features/permissions/usePermission', () => {
  const granted = (code: string) => access.only ? access.only.includes(code) : code.endsWith(':read') ? access.read : access.write;
  const usePermission = (permissions: string[] = [], mode = 'any') =>
    !permissions.length || (mode === 'all' ? permissions.every(granted) : permissions.some(granted));
  return {
    usePermission,
    usePermissionRequirement: ({ permissions, mode }: { permissions?: string[]; mode?: string } = {}) =>
      usePermission(permissions, mode)
  };
});
vi.mock('../../features/auth/AuthProvider', () => ({ useAuth: () => ({
  me: { app: { appId: '2' }, tenant: { tenantId: '9', tenantType: 'ADMIN' }, principal: { principalId: '1' },
    dataScopes: ['credential:record', 'credential:app-record'].map(resourceCode => ({ resourceCode, scopeType: 'ALL' })) },
  sessionVersion: access.session, isAuthenticated: true, rolesSet: new Set(), permissionsSet: new Set()
}) }));
const source: api.ExchangeDataSource = { id: '9007199254740993', dataSourceCode: 'REPORTING', metadataScope: 'APP', currentPublishedVersionId: '12', enabled: true };
const sourceVersion: api.ExchangeDataSourceVersionDetail = { resourceType: 'DATA_SOURCE', resourceId: source.id, versionId: '12', versionNo: 1, source: 'ONLINE', status: 'PUBLISHED', contentDigest: 'digest', credentialsConfigured: true, databaseType: 'POSTGRESQL', credentialMode: 'ENCRYPTED_DB', connectionConfig: { host: 'db.internal', port: 5432, database: 'reporting', sslMode: 'VERIFY_FULL' }, resourcePolicy: { tables: ['public.fact'], functions: ['sum'] }, tenantIsolationMode: 'SQL_GUARD' };
const currentConfigRef: api.DataSourceConfigRef = {
  databaseType: 'POSTGRESQL', label: '当前系统数据库', configRef: 'saasforge.data-exchange.sources.current', current: true
};
const currentSourceVersion: api.ExchangeDataSourceVersionDetail = {
  ...sourceVersion, credentialMode: 'CONFIG_REF', configRef: currentConfigRef.configRef, connectionConfig: {}
};
const query: api.ExchangeQuery = { id: '21', queryCode: 'summary', metadataScope: 'TENANT', tenantId: '9', currentPublishedVersionId: '22', enabled: true };
const queryVersion: api.ExchangeQueryVersionDetail = { resourceType: 'QUERY', resourceId: '21', versionId: '22', versionNo: 2, source: 'ONLINE', status: 'PUBLISHED', contentDigest: 'digest', sql: 'select amount from public.fact where tenant_id = :__tenantId', dataScope: 'TENANT', dataSourceId: source.id, dataSourceVersionId: '12', parameterSchema: { type: 'object', properties: { year: { type: 'integer' } } }, outputSchema: [{ name: 'amount', type: 'DECIMAL', sensitive: false }], maxRows: 999, queryTimeoutSeconds: 30, securityScopeContract: null };
const page = <T,>(items: T[], pageNo = 1, pageSize = 100, total = items.length) => ({ items, total, pageNo, pageSize, totalPages: Math.ceil(total / pageSize), hasNext: pageNo < Math.ceil(total / pageSize) });
function tree(url: string) { return <MemoryRouter initialEntries={[url]}><Routes>
  <Route path="/platform/bi/data-exchange/sources/:dataSourceId" element={<ExchangeDataSourceWorkspacePage />} />
  <Route path="/platform/bi/data-exchange/queries/:queryId" element={<ExchangeQueryWorkspacePage />} />
  <Route path="/platform/bi/data-exchange/templates/:templateId" element={<ExchangeTemplateWorkspacePage />} />
  <Route path="/platform/bi/data-exchange" element={<div>原始列表</div>} />
</Routes></MemoryRouter>; }
function view(url: string) { return render(tree(url)); }

describe('Exchange direct resource workspaces', () => {
  beforeEach(() => {
    access.write = false; access.read = true; access.session = 'session'; access.only = undefined;
    vi.spyOn(api, 'getExchangeDataSource').mockResolvedValue(source);
    vi.spyOn(api, 'getExchangeDataSourceVersion').mockResolvedValue(sourceVersion);
    vi.spyOn(api, 'listDataSourceConfigRefs').mockResolvedValue([]);
    vi.spyOn(api, 'listExchangeDataSources').mockResolvedValue(page([source]));
    vi.spyOn(api, 'listExchangeQueries').mockImplementation(async request => page([query], request.pageNo, request.pageSize));
    vi.spyOn(api, 'listExchangeQueriesForManagement').mockImplementation(async request => page([query], request.pageNo, request.pageSize));
    vi.spyOn(api, 'getExchangeQueryVersion').mockResolvedValue(queryVersion);
    vi.spyOn(installed, 'listInstalledResources').mockResolvedValue([]);
    vi.spyOn(credentialApi, 'listCredentials').mockResolvedValue(page([], 1, 20));
  });
  afterEach(() => { cleanup(); vi.restoreAllMocks(); vi.unstubAllGlobals(); });

  it('reads the exact precision-safe source ID without creating a draft and keeps readonly actions separate', async () => {
    const create = vi.spyOn(api, 'createExchangeDataSourceVersion');
    view(`/platform/bi/data-exchange/sources/${source.id}`);
    expect(await screen.findByText(/db\.internal.*5432.*reporting/)).toBeInTheDocument();
    expect(api.getExchangeDataSource).toHaveBeenCalledWith(source.id);
    expect(create).not.toHaveBeenCalled();
    expect(screen.queryByRole('button', { name: '配置新版本' })).not.toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  it.each([['APP', 'app'], ['TENANT', 'tenant']] as const)('opens the old %s connection editor without exposing secrets or selecting a replacement', async (metadataScope, credentialScope) => {
    access.write = true;
    const user = userEvent.setup();
    const credential: Credential = {
      id: '9007199254740997', code: 'replacement_reader', name: 'Replacement reader', kind: 'USERNAME_PASSWORD',
      status: 'ACTIVE', currentVersion: '1', policyGeneration: '1', versionNo: '1',
      createdAt: '2026-11-10T00:00:00Z', updatedAt: '2026-11-10T00:00:00Z'
    };
    if (metadataScope === 'TENANT') {
      vi.mocked(api.getExchangeDataSource).mockResolvedValue({ ...source, metadataScope, tenantId: '9' });
    }
    vi.mocked(credentialApi.listCredentials).mockResolvedValue(page([credential], 1, 20));
    const getCredential = vi.spyOn(credentialApi, 'getCredential').mockResolvedValue(credential);
    const create = vi.spyOn(api, 'createExchangeDataSourceVersion').mockRejectedValue(new Error('Unexpected version creation'));
    view(`/platform/bi/data-exchange/sources/${source.id}`);
    const configure = await screen.findByRole('button', { name: '配置新版本' });
    expect(screen.queryByRole('textbox', { name: 'Host' })).not.toBeInTheDocument();
    expect(credentialApi.listCredentials).not.toHaveBeenCalled();
    await user.click(configure);
    await user.click(await screen.findByRole('menuitem', { name: '连接配置' }));
    const host = await screen.findByRole('textbox', { name: 'Host' });
    expect(host).toHaveValue('db.internal');
    expect(screen.getByRole('textbox', { name: 'Port' })).toHaveValue('5432');
    expect(screen.getByRole('textbox', { name: 'Database' })).toHaveValue('reporting');
    expect(screen.queryByLabelText('Username')).not.toBeInTheDocument();
    expect(screen.queryByLabelText('Password')).not.toBeInTheDocument();
    expect(screen.getByRole('combobox', { name: 'SSL Mode' }).closest('.ant-select')).toHaveTextContent('VERIFY_FULL');
    const credentialSelect = screen.getByRole('combobox', { name: '数据库凭据' });
    expect(credentialSelect.closest('.ant-select')).toHaveTextContent('请选择通用凭据');
    await user.click(credentialSelect);
    expect(await screen.findByRole('option', { name: 'Replacement reader · USERNAME_PASSWORD' })).toHaveAttribute('aria-selected', 'false');
    expect(credentialApi.listCredentials).toHaveBeenCalledWith(expect.objectContaining({
      kind: 'USERNAME_PASSWORD', status: 'ACTIVE'
    }), credentialScope, expect.any(AbortSignal));
    expect(getCredential).not.toHaveBeenCalled();
    await user.click(host);
    await user.click(screen.getByRole('menuitem', { name: '函数权限' }));
    await user.click(screen.getByRole('button', { name: '提交审核数据源' }));
    expect(await screen.findByText('请选择数据库凭据')).toBeVisible();
    await waitFor(() => expect(credentialSelect).toHaveFocus());
    expect(credentialSelect).toHaveAttribute('aria-invalid', 'true');
    expect(create).not.toHaveBeenCalled();
  });

  it.each([true, false])('keeps the exact non-default configuration reference when available=%s', async available => {
    access.write = true;
    const saved: api.DataSourceConfigRef = {
      label: 'Reporting database', configRef: 'saasforge.data-exchange.sources.reporting', current: false, databaseType: 'MYSQL'
    };
    const other = { ...saved, label: 'Another database', configRef: 'saasforge.data-exchange.sources.other' };
    vi.mocked(api.getExchangeDataSourceVersion).mockResolvedValue({
      ...currentSourceVersion, configRef: saved.configRef, databaseType: saved.databaseType
    });
    vi.mocked(api.listDataSourceConfigRefs).mockResolvedValue(available ? [other, saved] : [other]);
    const create = vi.spyOn(api, 'createExchangeDataSourceVersion').mockRejectedValue(new Error('Submission boundary'));
    const user = userEvent.setup();
    view(`/platform/bi/data-exchange/sources/${source.id}`);
    const configure = await screen.findByRole('button', { name: '配置新版本' });
    await waitFor(() => expect(configure).toBeEnabled());
    await user.click(configure);
    const save = await screen.findByRole('button', { name: '提交审核数据源' });
    await waitFor(() => expect(save).toBeEnabled());
    expect(screen.getByRole('radio', { name: '复用服务端配置' })).toBeChecked();
    await user.click(screen.getByRole('menuitem', { name: '连接配置' }));
    expect(screen.getByRole('combobox', { name: '服务端配置引用' }).closest('.ant-select')).toHaveTextContent(saved.configRef);
    await user.click(save);
    if (available) {
      await waitFor(() => expect(create).toHaveBeenCalledWith(source.id, expect.objectContaining({
        databaseType: 'MYSQL', credentialMode: 'CONFIG_REF', configRef: saved.configRef, connectionConfig: {}
      })));
    } else {
      const reference = screen.getByRole('combobox', { name: '服务端配置引用' });
      await waitFor(() => expect(reference).toHaveFocus());
      expect(reference).toHaveAttribute('aria-invalid', 'true');
      expect(reference).toHaveAccessibleDescription(/请选择服务端配置引用/);
      expect(create).not.toHaveBeenCalled();
    }
  });

  it('preserves the published source policy while editing only its visible function authorization', async () => {
    access.write = true;
    const resourcePolicy = {
      schemas: ['public', 'restricted_reporting'], tables: ['public.fact'], views: ['public.summary'], functions: ['count'],
      maxPoolSize: 3, connectionTimeout: 2500, statementTimeout: 7000, lockTimeout: 3000, fetchSize: 64
    };
    vi.mocked(api.getExchangeDataSourceVersion).mockResolvedValue({ ...currentSourceVersion, resourcePolicy });
    vi.mocked(api.listDataSourceConfigRefs).mockResolvedValue([currentConfigRef]);
    const create = vi.spyOn(api, 'createExchangeDataSourceVersion').mockRejectedValue(new Error('Submission boundary'));
    const user = userEvent.setup();
    view(`/platform/bi/data-exchange/sources/${source.id}`);
    const configure = await screen.findByRole('button', { name: '配置新版本' });
    await waitFor(() => expect(configure).toBeEnabled());
    await user.click(configure);
    const save = await screen.findByRole('button', { name: '提交审核数据源' });
    await waitFor(() => expect(save).toBeEnabled());
    // An unchanged save must not recalculate explicit schema authorization or limits.
    await user.click(save);
    await waitFor(() => expect(create).toHaveBeenCalledTimes(1));
    expect(create).toHaveBeenLastCalledWith(source.id, expect.objectContaining({
      credentialMode: 'CONFIG_REF', configRef: currentConfigRef.configRef, resourcePolicy
    }));
    await user.click(screen.getByRole('menuitem', { name: '函数权限' }));
    const functions = screen.getByRole('textbox', { name: '授权函数' });
    await user.clear(functions);
    await user.type(functions, 'count\nsum');
    await user.click(save);
    await waitFor(() => expect(create).toHaveBeenCalledTimes(2));
    expect(create).toHaveBeenLastCalledWith(source.id, expect.objectContaining({
      resourcePolicy: { ...resourcePolicy, functions: ['count', 'sum'] }
    }));
    expect(await screen.findByText('Submission boundary')).toBeInTheDocument();
  });

  it('does not submit replacement defaults when loading the published source configuration fails', async () => {
    access.write = true;
    vi.mocked(api.getExchangeDataSourceVersion).mockResolvedValueOnce(sourceVersion).mockRejectedValueOnce(new Error('Published configuration unavailable'));
    const create = vi.spyOn(api, 'createExchangeDataSourceVersion');
    const user = userEvent.setup();
    view(`/platform/bi/data-exchange/sources/${source.id}`);
    const configure = await screen.findByRole('button', { name: '配置新版本' });
    await waitFor(() => expect(configure).toBeEnabled());
    await user.click(configure);
    expect(await screen.findByText('Published configuration unavailable')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '提交审核数据源' })).toBeDisabled();
    expect(create).not.toHaveBeenCalled();
  });

  it('shows the exact newly submitted pending source version after a root refresh without pending metadata', async () => {
    access.write = true;
    const draft = { ...currentSourceVersion, versionId: '9007199254740994', versionNo: 2, status: 'DRAFT' as const };
    const pending = { ...draft, status: 'PENDING_REVIEW' as const };
    // An immediate refresh can lack the summary while the submitted version is already readable.
    vi.mocked(api.getExchangeDataSource).mockResolvedValue({ ...source, pendingReviewVersionId: null });
    vi.mocked(api.getExchangeDataSourceVersion).mockImplementation(async id => id === pending.versionId ? pending : currentSourceVersion);
    vi.mocked(api.listDataSourceConfigRefs).mockResolvedValue([currentConfigRef]);
    vi.spyOn(api, 'createExchangeDataSourceVersion').mockResolvedValue(draft);
    const submit = vi.spyOn(api, 'submitDataSourceVersion').mockResolvedValue(pending);
    const user = userEvent.setup();
    view(`/platform/bi/data-exchange/sources/${source.id}`);
    const configure = await screen.findByRole('button', { name: '配置新版本' });
    await waitFor(() => expect(configure).toBeEnabled());
    await user.click(configure);
    const save = await screen.findByRole('button', { name: '提交审核数据源' });
    await waitFor(() => expect(save).toBeEnabled());
    await user.click(save);
    await waitFor(() => expect(submit).toHaveBeenCalledWith(draft.versionId));
    const pendingCard = screen.getByText('待审核版本').closest('.ant-card') as HTMLElement;
    expect(await within(pendingCard).findByText(pending.versionId)).toBeInTheDocument();
    expect(within(pendingCard).getByText('待审核')).toBeInTheDocument();
    expect(within(pendingCard).queryByText('暂无版本')).not.toBeInTheDocument();
    expect(api.getExchangeDataSourceVersion).toHaveBeenCalledWith(pending.versionId);
  });

  it('loads the authorized tenant pending version on a fresh workspace visit', async () => {
    const pending = { ...sourceVersion, versionId: '9007199254740994', status: 'PENDING_REVIEW' as const };
    vi.mocked(api.getExchangeDataSource).mockResolvedValue({
      ...source, metadataScope: 'TENANT', tenantId: '9', currentPublishedVersionId: null,
      pendingReviewVersionId: pending.versionId, pendingReviewStatus: 'PENDING_REVIEW'
    });
    vi.mocked(api.getExchangeDataSourceVersion).mockResolvedValue(pending);
    view(`/platform/bi/data-exchange/sources/${source.id}`);
    const pendingCard = (await screen.findByText('待审核版本')).closest('.ant-card') as HTMLElement;
    expect(await within(pendingCard).findByText(pending.versionId)).toBeInTheDocument();
    expect(within(pendingCard).getByText('待审核')).toBeInTheDocument();
    expect(api.getExchangeDataSourceVersion).toHaveBeenCalledWith(pending.versionId);
    expect(screen.queryByRole('button', { name: '审批发布数据源' })).not.toBeInTheDocument();
  });

  it('renders a pinned pending version once and makes the exact version available to an approver', async () => {
    access.only = ['data-exchange:data-source:read', 'data-exchange:data-source:approve'];
    const pending = { ...sourceVersion, versionId: '9007199254740994', status: 'PENDING_REVIEW' as const };
    vi.mocked(api.getExchangeDataSource).mockResolvedValue({
      ...source, pendingReviewVersionId: pending.versionId, pendingReviewStatus: 'PENDING_REVIEW'
    });
    vi.mocked(api.getExchangeDataSourceVersion).mockResolvedValue(pending);
    view(`/platform/bi/data-exchange/sources/${source.id}?version=${pending.versionId}`);
    const pendingCard = (await screen.findByText('待审核版本')).closest('.ant-card') as HTMLElement;
    expect(await within(pendingCard).findByText(pending.versionId)).toBeInTheDocument();
    expect(screen.getAllByText(pending.versionId)).toHaveLength(1);
    expect(api.getExchangeDataSourceVersion).toHaveBeenCalledTimes(1);
    expect(screen.getByRole('button', { name: '审批发布指定版本' })).toBeEnabled();
  });

  it.each(['rejected', 'other source', 'other version'] as const)('never grants access after an unconfirmed approval (%s)', async reason => {
    access.only = ['data-exchange:data-source:read', 'data-exchange:data-source:approve', 'data-exchange:data-source:grant'];
    const pending = { ...sourceVersion, versionId: '13', versionNo: 2, status: 'PENDING_REVIEW' as const };
    const confirmed = { ...source, currentPublishedVersionId: pending.versionId };
    vi.mocked(api.getExchangeDataSource)
      .mockResolvedValueOnce({ ...source, pendingReviewVersionId: pending.versionId, pendingReviewStatus: 'PENDING_REVIEW' })
      .mockResolvedValue(reason === 'other source' ? { ...confirmed, id: '88' } : reason === 'other version' ? source : confirmed);
    vi.mocked(api.getExchangeDataSourceVersion).mockImplementation(async id => id === pending.versionId ? pending : sourceVersion);
    const failure = reason === 'rejected' ? new ApiError('permission', 'Approval denied', 403) : new ApiError('network', 'Approval not confirmed');
    const approve = vi.spyOn(api, 'approveDataSourceVersion').mockRejectedValue(failure);
    const grant = vi.spyOn(api, 'grantDataSourceToCurrentTenant').mockResolvedValue();
    view(`/platform/bi/data-exchange/sources/${source.id}`);
    const button = await screen.findByRole('button', { name: '审批发布数据源' });
    await waitFor(() => expect(button).toBeEnabled());
    await userEvent.click(button);
    expect(await screen.findByText(failure.message)).toBeVisible();
    expect(approve).toHaveBeenCalledTimes(1);
    expect(grant).not.toHaveBeenCalled();
  });

  it('approves the pinned pending source instead of a newer pending version', async () => {
    access.only = ['data-exchange:data-source:read', 'data-exchange:data-source:approve'];
    const pinned = { ...sourceVersion, versionId: '13', versionNo: 2, status: 'PENDING_REVIEW' as const };
    const latest = { ...pinned, versionId: '14', versionNo: 3 };
    vi.mocked(api.getExchangeDataSource).mockResolvedValue({
      ...source, pendingReviewVersionId: latest.versionId, pendingReviewStatus: 'PENDING_REVIEW'
    });
    vi.mocked(api.getExchangeDataSourceVersion).mockImplementation(async id => id === pinned.versionId ? pinned : latest);
    const approve = vi.spyOn(api, 'approveDataSourceVersion').mockRejectedValue(new Error('Approval boundary'));
    view(`/platform/bi/data-exchange/sources/${source.id}?version=${pinned.versionId}`);
    const approval = await screen.findByRole('button', { name: '审批发布指定版本' });
    expect(screen.queryByText('审批后，待审核版本会替换当前发布版本。')).not.toBeInTheDocument();
    await userEvent.click(approval);
    expect(approve.mock.calls).toEqual([[pinned.versionId]]);
  });

  it.each([
    { resourceId: source.id, versionId: '13', status: 'PUBLISHED' as const, feedback: /db\.internal.*5432.*reporting/ },
    { resourceId: source.id, versionId: '14', status: 'PENDING_REVIEW' as const, feedback: /版本标识与请求不一致/ },
    { resourceId: '999', versionId: '13', status: 'PENDING_REVIEW' as const, feedback: /版本归属与当前数据源不一致/ }
  ])('withholds pending details and approval for the exact-version response $resourceId/$versionId/$status', async ({ feedback, ...detail }) => {
    access.only = ['data-exchange:data-source:read', 'data-exchange:data-source:approve'];
    vi.mocked(api.getExchangeDataSource).mockResolvedValue({ ...source, pendingReviewVersionId: '13', pendingReviewStatus: 'PENDING_REVIEW' });
    vi.mocked(api.getExchangeDataSourceVersion).mockImplementation(async id => id === '13' ? { ...sourceVersion, ...detail } : sourceVersion);
    view(`/platform/bi/data-exchange/sources/${source.id}`);
    const pendingCard = (await screen.findByText('待审核版本')).closest('.ant-card') as HTMLElement;
    expect((await screen.findAllByText(feedback)).length).toBeGreaterThan(0);
    expect(within(pendingCard).queryByText(detail.versionId)).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '审批发布数据源' })).not.toBeInTheDocument();
  });

  it('fails closed if the exact source summary or version belongs to another resource', async () => {
    vi.mocked(api.getExchangeDataSourceVersion).mockResolvedValue({ ...sourceVersion, resourceId: '999' });
    view(`/platform/bi/data-exchange/sources/${source.id}`);
    expect(await screen.findByText(/版本归属与当前数据源不一致/)).toBeInTheDocument();
    expect(screen.queryByText(/db\.internal.*5432.*reporting/)).not.toBeInTheDocument();
  });

  it('loads a readonly Query via an authorized paginated lookup, preserving its complete version fields', async () => {
    const create = vi.spyOn(api, 'createExchangeQueryVersion');
    view('/platform/bi/data-exchange/queries/21');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('menuitem', { name: 'SQL 与数据安全' }));
    expect(await screen.findByRole('textbox', { name: 'SQL 编辑器' })).toHaveValue(queryVersion.sql);
    expect(screen.getByRole('textbox', { name: 'SQL 编辑器' })).toBeDisabled();
    await user.click(screen.getByRole('menuitem', { name: '参数与输出 Schema' }));
    expect(screen.getByRole('spinbutton', { name: '最大行数' })).toHaveValue('999');
    expect(screen.getByRole('spinbutton', { name: '查询超时秒数' })).toHaveValue('30');
    expect(api.listExchangeQueries).toHaveBeenCalledWith(expect.objectContaining({ pageNo: 1, pageSize: 100 }));
    expect(create).not.toHaveBeenCalled();
    expect(screen.queryByRole('button', { name: '保存草稿' })).not.toBeInTheDocument();
  });

  it('reports a missing Query only after exhausting all authorized pages without selecting another ID', async () => {
    const unrelated = Array.from({ length: 100 }, (_, index) => ({ ...query, id: String(1000 + index) }));
    vi.mocked(api.listExchangeQueries).mockResolvedValueOnce(page(unrelated, 1, 100, 101))
      .mockResolvedValueOnce(page([{ ...query, id: '9001' }], 2, 100, 101));
    view('/platform/bi/data-exchange/queries/21');
    expect(await screen.findByText(/未在当前授权查询中找到该 Query/)).toBeInTheDocument();
    expect(api.listExchangeQueries).toHaveBeenNthCalledWith(2, { pageNo: 2, pageSize: 100, keyword: undefined });
    expect(api.getExchangeQueryVersion).not.toHaveBeenCalled();
  });

  it.each([
    { hint: '', approve: false, size: 100 },
    { hint: '?code=summary', approve: false, size: 20 },
    { hint: '?code=summary', approve: true, size: 20 }
  ])('opens an exact Query on authorized page2 with hint=$hint and management=$approve', async ({ hint, approve, size }) => {
    if (approve) {
      access.only = ['data-exchange:query:read', 'data-exchange:data-source:read', 'data-exchange:query:approve'];
      vi.spyOn(api, 'getLatestOpenExchangeQueryVersionId').mockResolvedValue(undefined);
    }
    const list = approve ? api.listExchangeQueriesForManagement : api.listExchangeQueries;
    const unrelated = Array.from({ length: size }, (_, index) => ({ ...query, id: String(1000 + index), queryCode: `summary-${index}` }));
    vi.mocked(list).mockResolvedValueOnce(page(unrelated, 1, size, size + 1)).mockResolvedValueOnce(page([query], 2, size, size + 1));
    view(`/platform/bi/data-exchange/queries/21${hint}`);
    expect(await screen.findByText('2 / 22')).toBeInTheDocument();
    expect(list).toHaveBeenNthCalledWith(2, { pageNo: 2, pageSize: size, keyword: hint ? 'summary' : undefined });
    expect(api.getExchangeQueryVersion).toHaveBeenCalledWith('22');
  });

  it('stops an old-owner paginated lookup before following the next page or applying its result', async () => {
    let finish!: (value: Awaited<ReturnType<typeof api.listExchangeQueries>>) => void;
    vi.mocked(api.listExchangeQueries).mockImplementationOnce(() => new Promise<Awaited<ReturnType<typeof api.listExchangeQueries>>>(resolve => { finish = resolve; }))
      .mockResolvedValueOnce(page([query]));
    const url = '/platform/bi/data-exchange/queries/21';
    const rendered = view(url);
    await waitFor(() => expect(api.listExchangeQueries).toHaveBeenCalledTimes(1));
    access.session = 'replacement-owner'; rendered.rerender(tree(url));
    expect(await screen.findByText('2 / 22')).toBeInTheDocument();
    await act(async () => finish(page(Array.from({ length: 100 }, (_, index) => ({ ...query, id: String(1000 + index) })), 1, 100, 101)));
    expect(api.listExchangeQueries).toHaveBeenCalledTimes(2);
    expect(api.getExchangeQueryVersion).toHaveBeenCalledTimes(1);
    expect(screen.queryByText(/未在当前授权查询/)).not.toBeInTheDocument();
  });

  it('rejects a nonadvancing native page instead of treating incomplete lookup as exhaustion', async () => {
    const unrelated = Array.from({ length: 100 }, (_, index) => ({ ...query, id: String(1000 + index) }));
    vi.mocked(api.listExchangeQueries).mockResolvedValue(page(unrelated, 1, 100, 101));
    view('/platform/bi/data-exchange/queries/21');
    expect(await screen.findByText('查询分页响应不完整，请刷新后重试。')).toBeInTheDocument();
    expect(api.listExchangeQueries).toHaveBeenCalledTimes(2);
    expect(api.getExchangeQueryVersion).not.toHaveBeenCalled();
  });

  it('retains the original list tab and page in workspace return navigation', async () => {
    const user = userEvent.setup();
    view(`/platform/bi/data-exchange/sources/${source.id}?returnTo=${encodeURIComponent('/platform/bi/data-exchange?tab=data-sources&sourcePage=4')}`);
    await screen.findByText(/db\.internal.*5432.*reporting/);
    const back = await screen.findByRole('button', { name: '返回数据接入' });
    await waitFor(() => expect(back).toBeEnabled());
    await user.click(back);
    expect(await screen.findByText('原始列表')).toBeInTheDocument();
  });

  it('rejects a different returned source revision even when it has the same resource owner', async () => {
    vi.mocked(api.getExchangeDataSourceVersion).mockResolvedValue({ ...sourceVersion, versionId: '99' });
    view(`/platform/bi/data-exchange/sources/${source.id}?version=12`);
    expect(await screen.findByText(/版本标识与请求不一致/)).toBeInTheDocument();
    expect(screen.queryByText(/db\.internal.*5432.*reporting/)).not.toBeInTheDocument();
  });

  it('rejects a tenant-owned summary returned for another trusted tenant', async () => {
    vi.mocked(api.listExchangeQueries).mockResolvedValue(page([{ ...query, tenantId: '10' }]));
    view('/platform/bi/data-exchange/queries/21');
    expect(await screen.findByText(/资源归属不属于当前租户/)).toBeInTheDocument();
    expect(api.getExchangeQueryVersion).not.toHaveBeenCalled();
  });

  it('denies direct entry before loading a resource when read permission is absent', async () => {
    access.read = false;
    view(`/platform/bi/data-exchange/sources/${source.id}`);
    expect(await screen.findByText('没有读取此资源的权限')).toBeInTheDocument();
    expect(api.getExchangeDataSource).not.toHaveBeenCalled();
  });

  it('discards a late version read after the trusted session owner changes', async () => {
    let resolve!: (value: api.ExchangeDataSourceVersionDetail) => void;
    vi.mocked(api.getExchangeDataSourceVersion).mockImplementationOnce(() => new Promise<Awaited<ReturnType<typeof api.getExchangeDataSourceVersion>>>(done => { resolve = done; })).mockResolvedValue(sourceVersion);
    const url = `/platform/bi/data-exchange/sources/${source.id}`;
    const rendered = view(url);
    await waitFor(() => expect(api.getExchangeDataSourceVersion).toHaveBeenCalledTimes(1));
    access.session = 'new-session';
    rendered.rerender(tree(url));
    await screen.findByText(/db\.internal.*5432.*reporting/);
    await act(async () => resolve({ ...sourceVersion, connectionConfig: { host: 'stale-owner', database: 'other' } }));
    expect(screen.queryByText(/stale-owner/)).not.toBeInTheDocument();
  });

  it('switches from the basic query panel to the first invalid scope and then the exact duplicate output', async () => {
    access.write = true;
    const user = userEvent.setup();
    const create = vi.spyOn(api, 'createExchangeQueryVersion');
    view('/platform/bi/data-exchange/queries/21?version=22');
    await screen.findByText('2 / 22');
    const save = screen.getByRole('button', { name: '保存草稿' });
    await user.click(save);
    const scope = await screen.findByRole('textbox', { name: '作用域资源码' });
    await waitFor(() => expect(scope).toHaveFocus());
    fireEvent.change(scope, { target: { value: 'bi:dataset' } });
    fireEvent.change(screen.getByRole('textbox', { name: '受保护表或视图' }), { target: { value: 'public.fact' } });
    await user.click(screen.getByRole('menuitem', { name: '参数与输出 Schema' }));
    await user.click(screen.getByRole('button', { name: '新增 Schema 字段' }));
    const duplicate = screen.getByRole('textbox', { name: 'Schema 字段名 2' });
    fireEvent.change(duplicate, { target: { value: 'Amount' } });
    await user.click(screen.getByRole('menuitem', { name: '基本配置' }));
    await user.click(save);
    await waitFor(() => expect(duplicate).toHaveFocus());
    expect(duplicate).toHaveAttribute('aria-invalid', 'true');
    expect(screen.getByRole('textbox', { name: 'Schema 字段名 1' })).toHaveValue('amount');
    expect(create).not.toHaveBeenCalled();
  });

  it('keeps a failed explicit query read out of edit mode until its source is available', async () => {
    access.write = true;
    const create = vi.spyOn(api, 'createExchangeQueryVersion');
    const submit = vi.spyOn(api, 'submitExchangeQueryVersion');
    vi.mocked(api.getExchangeDataSource).mockRejectedValueOnce(new Error('关联数据源读取失败'));
    view('/platform/bi/data-exchange/queries/21?version=22');
    await screen.findByText('关联数据源读取失败');
    expect(screen.queryByRole('button', { name: '保存草稿' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '提交审核 Query' })).not.toBeInTheDocument();
    expect(screen.queryByText('2 / 22')).not.toBeInTheDocument();
    await userEvent.setup().click(screen.getByRole('button', { name: '重试' }));
    expect(await screen.findByText('2 / 22')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '保存草稿' })).toBeEnabled();
    expect(screen.queryByText('关联数据源读取失败')).not.toBeInTheDocument();
    expect(vi.mocked(api.getExchangeQueryVersion).mock.calls).toEqual([['22'], ['22']]);
    expect(create).not.toHaveBeenCalled();
    expect(submit).not.toHaveBeenCalled();
  });

  it('can retry the exact data source version without starting a publish or a connection test', async () => {
    vi.mocked(api.getExchangeDataSourceVersion).mockRejectedValueOnce(new Error('版本尚未读取'));
    const create = vi.spyOn(api, 'createExchangeDataSourceVersion');
    view(`/platform/bi/data-exchange/sources/${source.id}?version=12`);
    await screen.findByText('版本尚未读取');
    await userEvent.setup().click(screen.getByRole('button', { name: '重试' }));
    await screen.findByText(/db\.internal.*5432.*reporting/);
    expect(vi.mocked(api.getExchangeDataSourceVersion).mock.calls).toEqual([['12'], ['12']]);
    expect(screen.queryByText('版本尚未读取')).not.toBeInTheDocument();
    expect(create).not.toHaveBeenCalled();
  });

  it('selects an explicit historical Query version without asking for a newer draft', async () => {
    access.write = true;
    const open = vi.spyOn(api, 'getLatestOpenExchangeQueryVersionId');
    vi.mocked(api.getExchangeQueryVersion).mockResolvedValue({ ...queryVersion, versionId: '19', versionNo: 1, status: 'ARCHIVED' });
    view('/platform/bi/data-exchange/queries/21?version=19&scope=TENANT');
    expect(await screen.findByText('1 / 19')).toBeInTheDocument();
    expect(api.getExchangeQueryVersion).toHaveBeenCalledWith('19');
    expect(open).not.toHaveBeenCalled();
  });

  it('shows pending Query review to an approver without create or submit controls', async () => {
    access.only = ['data-exchange:query:read', 'data-exchange:data-source:read', 'data-exchange:query:approve'];
    vi.spyOn(api, 'getLatestOpenExchangeQueryVersionId').mockResolvedValue('23');
    vi.mocked(api.getExchangeQueryVersion).mockResolvedValue({ ...queryVersion, versionId: '23', status: 'PENDING_REVIEW' });
    view('/platform/bi/data-exchange/queries/21?code=summary');
    expect(await screen.findByRole('button', { name: '审批发布 Query' })).toBeEnabled();
    expect(screen.queryByRole('button', { name: '保存草稿' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '提交审核 Query' })).not.toBeInTheDocument();
  });

  it.each(['owner', 'version', 'unavailable', 'rejected'])('only reconciles the exact submitted draft after a failed receipt (%s)', async failure => {
    access.write = true;
    const draft = { ...queryVersion, status: 'DRAFT' as const };
    const pending = { ...draft, status: 'PENDING_REVIEW' as const };
    const read = vi.mocked(api.getExchangeQueryVersion).mockResolvedValueOnce(draft);
    if (failure === 'unavailable') read.mockRejectedValueOnce(new Error('读取失败'));
    else if (failure === 'owner') read.mockResolvedValueOnce({ ...pending, resourceId: '80' });
    else if (failure === 'version') read.mockResolvedValueOnce({ ...pending, versionId: '80' });
    const rejected = failure === 'rejected';
    const submit = vi.spyOn(api, 'submitExchangeQueryVersion').mockRejectedValue(
      rejected ? new ApiError('permission', '无提交权限', 403) : new ApiError('network', '回执中断')
    );
    const create = vi.spyOn(api, 'createExchangeQueryVersion');
    view('/platform/bi/data-exchange/queries/21?version=22');
    await userEvent.click(await screen.findByRole('button', { name: '提交审核 Query' }));
    expect(await screen.findByText(rejected ? '无提交权限' : /查询版本状态未确认/)).toBeInTheDocument();
    expect(read).toHaveBeenCalledTimes(rejected ? 1 : 2);
    expect(screen.queryByRole('button', { name: '审批发布 Query' })).not.toBeInTheDocument();
    if (!rejected) {
      expect(screen.queryByRole('button', { name: '提交审核 Query' })).not.toBeInTheDocument();
      read.mockResolvedValueOnce(pending);
      await userEvent.click(screen.getByRole('button', { name: '重试' }));
      await screen.findByRole('button', { name: '审批发布 Query' });
      expect(read.mock.calls).toEqual([['22'], ['22'], ['22']]);
    }
    expect(submit.mock.calls).toEqual([['22']]);
    expect(create).not.toHaveBeenCalled();
  });

  it('preserves dirty Query input when route departure is cancelled', async () => {
    access.write = true;
    vi.spyOn(api, 'getLatestOpenExchangeQueryVersionId').mockResolvedValue(undefined);
    const user = userEvent.setup();
    const NativeRequest = Request;
    vi.stubGlobal('Request', class extends NativeRequest { constructor(input: RequestInfo | URL, init?: RequestInit) { super(input, { ...init, signal: undefined }); } });
    const router = createMemoryRouter([{ path: '/platform/bi/data-exchange/queries/:queryId', element: <ExchangeQueryWorkspacePage /> }, { path: '/platform/bi/data-exchange', element: <div>原始列表</div> }], { initialEntries: ['/platform/bi/data-exchange/queries/21'] });
    render(<RouterProvider router={router} />);
    await user.click(await screen.findByRole('menuitem', { name: 'SQL 与数据安全' }));
    const sql = await screen.findByRole('textbox', { name: 'SQL 编辑器' });
    await waitFor(() => expect(sql).toBeEnabled());
    await user.type(sql, ' -- changed');
    expect(sql).toHaveValue(`${queryVersion.sql} -- changed`);
    await act(async () => { void router.navigate('/platform/bi/data-exchange'); });
    await user.click(await screen.findByRole('button', { name: '继续编辑' }));
    expect(sql).toHaveValue(`${queryVersion.sql} -- changed`);
    expect(router.state.location.pathname).toBe('/platform/bi/data-exchange/queries/21');
  });

  it('submits an explicitly loaded source draft with submit permission without creating another version', async () => {
    access.only = ['data-exchange:data-source:read', 'data-exchange:data-source:submit'];
    vi.mocked(api.getExchangeDataSourceVersion).mockResolvedValue({ ...sourceVersion, status: 'DRAFT' });
    const create = vi.spyOn(api, 'createExchangeDataSourceVersion');
    const submit = vi.spyOn(api, 'submitDataSourceVersion').mockResolvedValue({ ...sourceVersion, status: 'PENDING_REVIEW' });
    const user = userEvent.setup();
    view(`/platform/bi/data-exchange/sources/${source.id}?version=12`);
    const button = await screen.findByRole('button', { name: '提交当前草稿审核' });
    await waitFor(() => expect(button).toBeEnabled());
    await user.click(button);
    await waitFor(() => expect(submit).toHaveBeenCalledWith('12'));
    expect(create).not.toHaveBeenCalled();
    expect(screen.queryByRole('button', { name: '配置新版本' })).not.toBeInTheDocument();
  });

  it('holds route departure while a source version is being created and submitted', async () => {
    access.write = true;
    vi.mocked(api.getExchangeDataSourceVersion).mockResolvedValue(currentSourceVersion);
    vi.mocked(api.listDataSourceConfigRefs).mockResolvedValue([currentConfigRef]);
    let resolve!: (value: api.ExchangeDataSourceVersion) => void;
    const create = vi.spyOn(api, 'createExchangeDataSourceVersion').mockImplementation(() => new Promise<Awaited<ReturnType<typeof api.createExchangeDataSourceVersion>>>(done => { resolve = done; }));
    const submitted = vi.spyOn(api, 'submitDataSourceVersion').mockResolvedValue({ ...currentSourceVersion, status: 'PENDING_REVIEW' });
    const NativeRequest = Request;
    vi.stubGlobal('Request', class extends NativeRequest { constructor(input: RequestInfo | URL, init?: RequestInit) { super(input, { ...init, signal: undefined }); } });
    const router = createMemoryRouter([{ path: '/platform/bi/data-exchange/sources/:dataSourceId', element: <ExchangeDataSourceWorkspacePage /> }, { path: '/platform/bi/data-exchange', element: <div>原始列表</div> }], { initialEntries: [`/platform/bi/data-exchange/sources/${source.id}`] });
    const user = userEvent.setup();
    render(<RouterProvider router={router} />);
    const configure = await screen.findByRole('button', { name: '配置新版本' });
    await waitFor(() => expect(configure).toBeEnabled());
    await user.click(configure);
    const save = await screen.findByRole('button', { name: '提交审核数据源' });
    await waitFor(() => expect(save).toBeEnabled());
    await user.click(save);
    await waitFor(() => expect(create).toHaveBeenCalledTimes(1));
    await act(async () => { await router.navigate('/platform/bi/data-exchange'); });
    expect(router.state.location.pathname).toBe(`/platform/bi/data-exchange/sources/${source.id}`);
    expect(screen.queryByRole('button', { name: '离开' })).not.toBeInTheDocument();
    await act(async () => resolve({ ...currentSourceVersion, status: 'DRAFT' }));
    await waitFor(() => expect(submitted).toHaveBeenCalledWith('12'));
  });

  it('reuses native template version/file actions in a standalone surface without creating on read', async () => {
    const template: templates.ExchangeTemplate = { id: '31', templateCode: 'EXPORT_ROWS', direction: 'EXPORT', metadataScope: 'APP', enabled: true };
    vi.spyOn(templates, 'getExchangeTemplate').mockResolvedValue(template);
    vi.spyOn(templates, 'listExchangeTemplateVersions').mockResolvedValue(page([]));
    const create = vi.spyOn(templates, 'createExchangeTemplateVersion');
    view('/platform/bi/data-exchange/templates/31');
    expect(await screen.findByRole('heading', { name: /EXPORT_ROWS/ })).toBeInTheDocument();
    expect(await screen.findByRole('region', { name: '数据交换模板版本' })).toBeInTheDocument();
    expect(create).not.toHaveBeenCalled();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });
  it('refreshes the exact approved Query through later authorized management pages', async () => {
    access.only = ['data-exchange:query:read', 'data-exchange:data-source:read', 'data-exchange:query:approve'];
    const pending = { ...queryVersion, versionId: '23', status: 'PENDING_REVIEW' as const };
    const published = { ...pending, status: 'PUBLISHED' as const };
    vi.mocked(api.getExchangeQueryVersion).mockResolvedValueOnce(pending).mockResolvedValue(published);
    const approve = vi.spyOn(api, 'approveExchangeQueryVersion').mockResolvedValue(published);
    vi.mocked(api.listExchangeQueriesForManagement).mockResolvedValueOnce(page([query], 1, 20))
      .mockResolvedValueOnce(page(Array.from({ length: 20 }, (_, index) => ({ ...query, id: String(1000 + index) })), 1, 20, 21))
      .mockResolvedValueOnce(page([{ ...query, currentPublishedVersionId: '23' }], 2, 20, 21));
    view('/platform/bi/data-exchange/queries/21?code=summary&scope=TENANT&version=23');
    await userEvent.click(await screen.findByRole('button', { name: '审批发布 Query' }));
    await waitFor(() => expect(api.getExchangeQueryVersion).toHaveBeenCalledTimes(2));
    expect(approve).toHaveBeenCalledWith('23');
    expect(api.listExchangeQueriesForManagement).toHaveBeenNthCalledWith(3, { pageNo: 2, pageSize: 20, keyword: 'summary' });
    expect(screen.queryByText(/查询发布后归属已变化/)).not.toBeInTheDocument();
    expect(screen.getByText('PUBLISHED')).toBeInTheDocument();
  });

  it('keeps successful inferred schema dirty through canceled Back and submits it as a new native version', async () => {
    access.write = true;
    const version: api.ExchangeQueryVersionDetail = { ...queryVersion, status: 'DRAFT', securityScopeContract: {
      resourceCode: 'bi:dataset', contractVersion: 1, enforcementMode: 'SQL_GUARD' as const,
      supportedDataScopeTypes: ['ALL'], protectedRelationsOrViews: ['public.fact'], requiredSessionKeys: [], guardProfileCode: 'first-phase-v1'
    } };
    vi.mocked(api.getExchangeQueryVersion).mockImplementation(async (id): Promise<api.ExchangeQueryVersionDetail> => id === '23' ? { ...version, versionId: id, versionNo: 3, status: 'PENDING_REVIEW', outputSchema: [{ name: 'total_amount', type: 'number', sensitive: false }] } : version);
    const infer = vi.spyOn(api, 'inferExchangeQueryOutputSchema').mockResolvedValue([{ name: 'total_amount', type: 'DECIMAL', sensitive: false }]);
    const create = vi.spyOn(api, 'createExchangeQueryVersion').mockResolvedValue({ ...version, versionId: '23', versionNo: 3 });
    const submit = vi.spyOn(api, 'submitExchangeQueryVersion').mockResolvedValue({ ...version, versionId: '23', versionNo: 3, status: 'PENDING_REVIEW' });
    const NativeRequest = Request;
    vi.stubGlobal('Request', class extends NativeRequest { constructor(input: RequestInfo | URL, init?: RequestInit) { super(input, { ...init, signal: undefined }); } });
    const router = createMemoryRouter([{ path: '/platform/bi/data-exchange/queries/:queryId', element: <ExchangeQueryWorkspacePage /> }, { path: '/platform/bi/data-exchange', element: <div>原始列表</div> }], { initialEntries: ['/platform/bi/data-exchange/queries/21?version=22'] });
    render(<RouterProvider router={router} />);
    await userEvent.click(await screen.findByRole('menuitem', { name: '参数与输出 Schema' }));
    await userEvent.click(screen.getByRole('button', { name: '解析 SQL 并填充 Schema' }));
    await waitFor(() => expect(screen.getByLabelText('Schema 字段名 1')).toHaveValue('total_amount'));
    expect(infer).toHaveBeenCalledWith({ dataSourceVersionId: '12', dataScope: 'TENANT', sql: queryVersion.sql });
    await act(async () => { await router.navigate('/platform/bi/data-exchange'); });
    await userEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
    expect(screen.getByLabelText('Schema 字段名 1')).toHaveValue('total_amount');
    await userEvent.click(screen.getByRole('button', { name: '提交审核 Query' }));
    await waitFor(() => expect(create).toHaveBeenCalledWith('21', expect.objectContaining({ outputSchema: [{ name: 'total_amount', type: 'number', sensitive: false }] })));
    expect(submit).toHaveBeenCalledWith('23');
    expect(await screen.findByText('3 / 23')).toBeInTheDocument();
  });

  it('pins a saved native Query version in the address and reloads that exact version after refresh', async () => {
    access.write = true;
    const sql = `${queryVersion.sql} -- saved`;
    const contract: api.ExchangeQuerySecurityScopeContract = { resourceCode: 'bi:dataset', contractVersion: 1, enforcementMode: 'SQL_GUARD' as const, supportedDataScopeTypes: ['ALL'], protectedRelationsOrViews: ['public.fact'], requiredSessionKeys: [], guardProfileCode: 'first-phase-v1' };
    vi.mocked(api.getExchangeQueryVersion).mockImplementation(async (versionId): Promise<api.ExchangeQueryVersionDetail> => ({ ...queryVersion, versionId, versionNo: versionId === '23' ? 3 : 2, status: 'DRAFT', sql: versionId === '23' ? sql : queryVersion.sql, securityScopeContract: contract }));
    let finish!: (value: Awaited<ReturnType<typeof api.createExchangeQueryVersion>>) => void;
    const create = vi.spyOn(api, 'createExchangeQueryVersion').mockImplementationOnce(() => new Promise<Awaited<ReturnType<typeof api.createExchangeQueryVersion>>>(resolve => { finish = resolve; }));
    const NativeRequest = Request;
    vi.stubGlobal('Request', class extends NativeRequest { constructor(input: RequestInfo | URL, init?: RequestInit) { super(input, { ...init, signal: undefined }); } });
    const returnTo = '/platform/bi/data-exchange?tab=queries&queryPage=4';
    const initial = `/platform/bi/data-exchange/queries/21?version=22&scope=TENANT&code=summary&returnTo=${encodeURIComponent(returnTo)}`;
    const router = createMemoryRouter([{ path: '/platform/bi/data-exchange/queries/:queryId', element: <ExchangeQueryWorkspacePage /> }], { initialEntries: [initial] });
    const rendered = render(<RouterProvider router={router} />);
    await userEvent.click(await screen.findByRole('menuitem', { name: 'SQL 与数据安全' }));
    const editor = await screen.findByRole('textbox', { name: 'SQL 编辑器' });
    await waitFor(() => expect(editor).toBeEnabled()); fireEvent.change(editor, { target: { value: sql } });
    await userEvent.click(screen.getByRole('button', { name: '保存草稿' }));
    await waitFor(() => expect(create).toHaveBeenCalledWith('21', expect.objectContaining({ sql })));
    expect(new URLSearchParams(router.state.location.search).get('version')).toBe('22');
    await act(async () => finish({ ...queryVersion, versionId: '23', versionNo: 3, status: 'DRAFT' }));
    await waitFor(() => expect(new URLSearchParams(router.state.location.search).get('version')).toBe('23'));
    const params = new URLSearchParams(router.state.location.search);
    expect(params.get('scope')).toBe('TENANT'); expect(params.get('code')).toBe('summary'); expect(params.get('returnTo')).toBe(returnTo);
    expect(await screen.findByText('3 / 23')).toBeInTheDocument();
    const savedUrl = router.state.location.pathname + router.state.location.search;
    rendered.unmount(); router.dispose(); view(savedUrl);
    expect(await screen.findByText('3 / 23')).toBeInTheDocument();
    expect(vi.mocked(api.getExchangeQueryVersion).mock.calls.at(-1)?.[0]).toBe('23');
    expect(create).toHaveBeenCalledTimes(1);
  });

  it('refreshes the native summary when submitting the clean draft already pinned in the URL', async () => {
    access.write = true;
    const submitted = { ...queryVersion, status: 'PENDING_REVIEW' as const, contentDigest: 'submitted-digest' };
    vi.mocked(api.getExchangeQueryVersion).mockResolvedValueOnce({ ...queryVersion, status: 'DRAFT' }).mockResolvedValue(submitted);
    const create = vi.spyOn(api, 'createExchangeQueryVersion');
    const submit = vi.spyOn(api, 'submitExchangeQueryVersion').mockResolvedValue(submitted);
    view('/platform/bi/data-exchange/queries/21?version=22&scope=TENANT');
    expect(await screen.findByText('2 / 22')).toBeInTheDocument();
    const action = screen.getByRole('button', { name: '提交审核 Query' });
    await waitFor(() => expect(action).toBeEnabled()); await userEvent.click(action);
    expect(await screen.findByText('submitted-digest')).toBeInTheDocument();
    expect(screen.getByText('2 / 22')).toBeInTheDocument(); expect(screen.getByText('PENDING_REVIEW')).toBeInTheDocument();
    expect(submit).toHaveBeenCalledWith('22'); expect(create).not.toHaveBeenCalled();
    await userEvent.click(screen.getByRole('menuitem', { name: 'SQL 与数据安全' }));
    expect(screen.getByRole('textbox', { name: 'SQL 编辑器' })).toBeDisabled();
  });

});
