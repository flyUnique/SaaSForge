import { ResponsiveTable } from '../../../shared/ui/DataTableShell/ResponsiveTable';
import { ConsoleTabs } from '../../../shared/design/ConsoleTabs';
import { findWorkspaceQuery } from './exchangeWorkspaceQueryLookup';
import { versionStatusColor, versionStatusLabel } from './exchangeVersionPresentation';
import { CredentialSelect } from '../../credentials/CredentialSelect';
import { configRefDataSourcePayload, defaultDataSourceResourcePolicy, managedDataSourcePayload, updateDataSourceResourcePolicy } from './dataSourceAuthoring';
import { databaseDefaults, databaseTypeLabel, databaseTypeOptions, departmentPredicate, tlsModes } from './databaseTypes';
import { useEditorInteraction } from '../../../shared/hooks/useEditorInteraction';
import { useSubmissionLock } from '../../../shared/hooks/useSubmissionLock';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { useFeedback } from '../../../shared/design/useFeedback';
import { MetadataVersionsAction } from '../../metadata-change/MetadataVersionsAction';
import { ExchangeTemplatesPanel } from './ExchangeTemplatesPanel';
import { ExchangeCatalogFailure, useExchangeCatalog } from './ExchangeCatalog';
import { ExchangeDataSourcePicker } from './ExchangeDataSourcePicker';
import { ExchangeJobsPanel } from './ExchangeJobsPanel';
import { exchangeMetadataScope } from '../../../shared/api/exchangeTemplateApi';
import { Alert, Button, Card, Checkbox, Radio, Descriptions, Form, Input, Space, Tag, Typography, Select, InputNumber, Menu, Grid } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { Children, useCallback, useEffect, useId, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import type { DrawerProps } from 'antd';
import { DetailDrawer as Drawer } from '../../../shared/design/DetailDrawer';
import { ManagementWorkspace } from '../../../shared/design/ManagementWorkspace';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../../shared/hooks/useDraftNavigationGuard';
import type { JsonObjectEditorHandle } from '../../../shared/ui/JsonEditor/JsonObjectEditor';
import { JsonObjectEditor } from '../../../shared/ui/JsonEditor/JsonObjectEditor';
import type { ExchangeWorkspaceOwner } from './ExchangeResourceWorkspace';
import { useExchangeWorkspaceNavigation } from './ExchangeWorkspaceNavigation';
import './exchangeWorkspace.css';

import { AnalyticsPageHeader } from '../../bi/workspace/AnalyticsPageHeader';
import { AnalyticsEditorShell } from '../../bi/workspace/AnalyticsEditorShell';
import { PermissionGate } from '../../permissions/PermissionGate';
import { InstalledResourceState } from '../../installed-resources/InstalledResourceState';
import { useInstalledResources } from '../../installed-resources/useInstalledResources';
import { usePermission } from '../../permissions/usePermission';

import type {
  ExchangeDatabaseType,
  ExchangeDataSource,
  ExchangeDataSourceVersion,
  ExchangeDataSourceVersionDetail,
  ExchangeQuery,
  ExchangeQuerySecurityScopeContract,
  ExchangeQueryVersion,
  ExchangeQueryVersionDetail,
  QueryDataScope,
  QueryOutputSchemaColumn
} from '../../../shared/api/dataExchangeApi';
import {
  approveDataSourceVersion,
  approveExchangeQueryVersion,
  captureDataSourceConfigRevision,
  createCurrentAppDataSourceVersion,
  createExchangeDataSource,
  createExchangeDataSourceVersion,
  createExchangeQuery,
  createExchangeQueryVersion,
  getExchangeDataSourceVersion,
  getExchangeDataSource,
  getExchangeQueryVersion,
  getLatestOpenExchangeQueryVersionId,
  grantDataSourceToCurrentTenant,
  inferExchangeQueryOutputSchema,
  listDataSourceConfigRefs,
  listExchangeDataSources,
  listExchangeQueries,
  listExchangeQueriesForManagement,
  submitDataSourceVersion,
  testDataSourceVersion,
  submitExchangeQueryVersion
} from '../../../shared/api/dataExchangeApi';

const currentDataSourceCode = 'CURRENT_APP_DB';
const currentDataSourceConfigRef = 'saasforge.data-exchange.sources.current';
const outputSchemaTypes = ['STRING', 'INTEGER', 'LONG', 'DECIMAL', 'BOOLEAN', 'DATE', 'DATETIME'] as const;
const schemaFieldNamePattern = /^[A-Za-z_][A-Za-z0-9_]*$/;
const forbiddenSqlPattern = /\b(insert|update|delete|drop|truncate|alter|create|merge|grant|revoke)\b/i;

type OutputSchemaType = typeof outputSchemaTypes[number];
type DataSourceCreateMode = 'CONNECTION' | 'CONFIG_REF';

type OutputSchemaColumn = {
  name: string;
  type: OutputSchemaType;
  sensitive: boolean;
};

function defaultOutputSchemaColumns(): OutputSchemaColumn[] {
  return [{ name: 'amount', type: 'DECIMAL', sensitive: false }];
}

function defaultParameterSchema(): Record<string, unknown> {
  return { type: 'object', properties: {}, required: [] };
}


function listPage(value: string | null) {
  const page = Number(value);
  return Number.isSafeInteger(page) && page > 0 ? page : 1;
}

export function ExchangeWorkbench({ workspace, onBack, onQueryVersionSaved }: { workspace?: ExchangeWorkspaceOwner; onBack?: () => void; onQueryVersionSaved?: (versionId: string) => void }) {
  const workspaceNavigation = useExchangeWorkspaceNavigation();
  const parameterEditor = useRef<JsonObjectEditorHandle>(null);
  const [sourceDirty, setSourceDirty] = useState(false);
  const [queryDirty, setQueryDirty] = useState(false);
  const [workspaceSource, setWorkspaceSource] = useState(workspace?.kind === 'source' ? workspace.resource : undefined);
  const createCurrentDataSourceLock = useSubmissionLock();
  const submitExistingSourceLock = useSubmissionLock();
  const createCustomDataSourceLock = useSubmissionLock();
  const approvePendingDataSourceLock = useSubmissionLock();
  const grantPublishedDataSourceLock = useSubmissionLock();
  const approveSubmittedQueryLock = useSubmissionLock();
  const saveQueryDraftLock = useSubmissionLock();
  const submitQueryForReviewLock = useSubmissionLock();
  const requests = useRequestEpoch();
  const { message } = useFeedback();
  const [localTab, setLocalTab] = useState('queries');
  const requestedTab = workspaceNavigation ? workspaceNavigation.params.get('tab') : localTab;
  const [additionalSources, setAdditionalSources] = useState<ExchangeDataSource[]>([]);
  const [localSourcePage, setSourcePageNo] = useState(1);
  const sourcePageNo = workspaceNavigation ? listPage(workspaceNavigation.params.get('sourcePage')) : localSourcePage;
  const [localQueryPage, setQueryPageNo] = useState(1);
  const queryPageNo = workspaceNavigation ? listPage(workspaceNavigation.params.get('queryPage')) : localQueryPage;
  const [pendingDataSourceVersionIds, setPendingDataSourceVersionIds] = useState<Record<string, string>>({});
  const { statuses: installedQueries, error: installationError, load: loadInstalledQueries } = useInstalledResources('EXCHANGE_QUERY_VERSION');
  const [dataSourceEditorOpen, setDataSourceEditorOpen] = useState(false);
  const [editingDataSource, setEditingDataSource] = useState<ExchangeDataSource>();
  const [editingDataSourceVersion, setEditingDataSourceVersion] = useState<ExchangeDataSourceVersionDetail>();
  const [editedDataSourcePolicyFields, setEditedDataSourcePolicyFields] = useState<Partial<Record<'tables' | 'views' | 'functions', boolean>>>({});
  const [dataSourceCreateMode, setDataSourceCreateMode] = useState<DataSourceCreateMode>('CONNECTION');
  const [customIsolationMode, setCustomIsolationMode] = useState<'SQL_GUARD' | 'DATABASE_POLICY'>('SQL_GUARD');
  const [customDatabaseType, setCustomDatabaseType] = useState<ExchangeDatabaseType>('POSTGRESQL');
  const [sourceReadError, setSourceReadError] = useState<{ message: string; pendingVersionId?: string }>();
  const [queryRead, setQueryRead] = useState<{ error?: string }>();
  const [customDataSourceCode, setCustomDataSourceCode] = useState('');
  const [customDataSourceConfigRef, setCustomDataSourceConfigRef] = useState(currentDataSourceConfigRef);
  const [customDataSourceHost, setCustomDataSourceHost] = useState('');
  const [customDataSourcePort, setCustomDataSourcePort] = useState('5432');
  const [customDataSourceDatabase, setCustomDataSourceDatabase] = useState('');
  const [customDataSourceSslMode, setCustomDataSourceSslMode] = useState('DISABLE');
  const [customDataSourceCredentialId, setCustomDataSourceCredentialId] = useState<string>();
  const [customDataSourceTables, setCustomDataSourceTables] = useState('');
  const [customDataSourceFunctions, setCustomDataSourceFunctions] = useState('');
  const [customDataSourceViews, setCustomDataSourceViews] = useState('');
  const [dataSourceDetailOpen, setDataSourceDetailOpen] = useState(false);
  const [dataSourceDetailSource, setDataSourceDetailSource] = useState<ExchangeDataSource>();
  const [dataSourceDetail, setDataSourceDetail] = useState<{
    current?: ExchangeDataSourceVersionDetail;
    pending?: ExchangeDataSourceVersionDetail;
  }>({});
  const [dataSourceNotice, setDataSourceNotice] = useState<{
    type: 'success' | 'error';
    message: string;
  }>();
  const [queryEditorOpen, setQueryEditorOpen] = useState(false);
  const [editingQuery, setEditingQuery] = useState<ExchangeQuery>();
  const [queryLoadedVersion, setQueryLoadedVersion] = useState<ExchangeQueryVersionDetail>();
  const [queryDraftVersion, setQueryDraftVersion] = useState<ExchangeQueryVersion>();
  const [queryVersionToPin, setQueryVersionToPin] = useState<string>();
  const [queryCode, setQueryCode] = useState('');
  const [queryDataScope, setQueryDataScope] = useState<QueryDataScope>('TENANT');
  const [fixQueryConfiguration, setFixQueryConfiguration] = useState(false);
  const [selectedDataSourceId, setSelectedDataSourceId] = useState('');
  const [sql, setSql] = useState('');
  const [outputSchemaColumns, setOutputSchemaColumns] = useState<OutputSchemaColumn[]>(defaultOutputSchemaColumns);
  const [parameterSchema, setParameterSchema] = useState<Record<string, unknown>>(defaultParameterSchema);
  const [maxRows, setMaxRows] = useState(1000);
  const [queryTimeoutSeconds, setQueryTimeoutSeconds] = useState(15);
  const [querySecurityResourceCode, setQuerySecurityResourceCode] = useState('');
  const [queryRequiredPermission, setQueryRequiredPermission] = useState('');
  const [queryProtectedRelations, setQueryProtectedRelations] = useState('');
  const [querySupportedScopes, setQuerySupportedScopes] = useState<string[]>(['ALL']);
  const [queryDatabasePolicyContract, setQueryDatabasePolicyContract] = useState<ExchangeQuerySecurityScopeContract>();
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string>();
  const canCreateQueries = usePermission(['data-exchange:query:create']);
  const canSubmitQueries = usePermission(['data-exchange:query:submit']);
  const canCreateSources = usePermission(['data-exchange:data-source:create']);
  const canSubmitSources = usePermission(['data-exchange:data-source:submit']);
  const canApproveSources = usePermission(['data-exchange:data-source:approve']);
  const canGrantSources = usePermission(['data-exchange:data-source:grant']);
  const canTestSources = usePermission(['data-exchange:data-source:test']);
  const canCaptureConfiguration = usePermission(['data-exchange:data-source:update']);
  const canManageQueries = usePermission(['data-exchange:query:approve']);
  const canReadSources = usePermission(['data-exchange:data-source:read']);
  const canReadQueries = usePermission(['data-exchange:query:read']);
  const canReadTemplates = usePermission(['data-exchange:template:read']);
  const canReadJobs = usePermission(['data-exchange:job:read']);
  const allowed = { queries: canReadQueries, 'data-sources': canReadSources, templates: canReadTemplates, jobs: canReadJobs };
  const visibleTabs = Object.entries(allowed).filter(([, visible]) => visible).map(([key]) => key);
  const activeTab = requestedTab && visibleTabs.includes(requestedTab) ? requestedTab : visibleTabs[0];
  const showSources = activeTab === 'data-sources' || dataSourceEditorOpen;
  const showQueries = activeTab === 'queries' || queryEditorOpen;
  const needsSources = !workspace && canReadSources && (showSources || showQueries);
  const sourceCatalog = useExchangeCatalog(needsSources, useCallback(
    () => listExchangeDataSources({ pageNo: sourcePageNo, pageSize: 20 }), [sourcePageNo]));
  const queryCatalog = useExchangeCatalog(!workspace && canReadQueries && showQueries, useCallback(
    () => (canManageQueries ? listExchangeQueriesForManagement : listExchangeQueries)({ pageNo: queryPageNo, pageSize: 20 }),
    [canManageQueries, queryPageNo]));
  const defaultSourceCatalog = useExchangeCatalog(needsSources, useCallback(
    () => listExchangeDataSources({ pageNo: 1, pageSize: 20, keyword: currentDataSourceCode }), []));
  const configurationCatalog = useExchangeCatalog(
    canReadSources && canCreateSources && (workspace ? workspace.kind === 'source' : showSources),
    listDataSourceConfigRefs
  );
  const dataSourceConfigRefs = configurationCatalog.data ?? [];
  const dataSources = sourceCatalog.data?.items ?? [];
  const queries = queryCatalog.data?.items ?? [];
  const currentDataSource = defaultSourceCatalog.data?.items.find(item => item.dataSourceCode === currentDataSourceCode && item.metadataScope === 'APP');
  const sourceOptions = [...new Map([...additionalSources, ...dataSources, ...(currentDataSource ? [currentDataSource] : [])]
    .map(item => [item.id, item])).values()];
  const currentDataSourceMissing = defaultSourceCatalog.data && !sourceOptions.some(item => item.dataSourceCode === currentDataSourceCode && item.metadataScope === 'APP');
  const configurationBlocked = dataSourceCreateMode === 'CONFIG_REF' && !configurationCatalog.data;
  useEffect(() => {
    if (queryCatalog.data) void loadInstalledQueries(queryCatalog.data.items.map(item => item.id));
  }, [loadInstalledQueries, queryCatalog.data]);
  const sourcePolicyReady = !editingDataSource?.currentPublishedVersionId
    || (editingDataSourceVersion?.versionId === editingDataSource.currentPublishedVersionId
      && editingDataSourceVersion.resourceId === editingDataSource.id);
  const pageError = dataSourceEditorOpen || queryEditorOpen ? undefined : error;

  // Every catalog owns its pending, failure and retry state. Mutations refresh the affected lists.
  async function refreshSources() {
    if (!workspace) await Promise.all([sourceCatalog.retry(), defaultSourceCatalog.retry()]);
  }

  useEffect(() => {
    if (!workspace) return;
    if (workspace.kind === 'source') {
      setWorkspaceSource(workspace.resource);
      void openDataSourceDetail(workspace.resource);
    } else void openEditQueryEditor(workspace.resource);
    return () => { requests.invalidate('openDataSourceDetail'); requests.invalidate('openDataSourcePublisher'); requests.invalidate('openEditQueryEditor'); };
    // The route owner remounts this feature for every trusted session/resource change.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [workspace]);

  const selectedSourceVersionId = sourceOptions.find(item => item.id === selectedDataSourceId)?.currentPublishedVersionId;
  const querySource = useExchangeCatalog(
    queryEditorOpen && !queryRead && Boolean(selectedSourceVersionId),
    useCallback(() => getExchangeDataSourceVersion(selectedSourceVersionId!), [selectedSourceVersionId])
  );
  const querySourceDetail = querySource.data;

  async function createCurrentDataSource() {
    return createCurrentDataSourceLock.run(async () => {
    const isCurrent = requests.begin('createCurrentSource');
    setLoading(true);
    setError(undefined);
    try {
      const source = sourceOptions.find((item) => item.dataSourceCode === currentDataSourceCode && item.metadataScope === 'APP')
        ?? await createExchangeDataSource({
          dataSourceCode: currentDataSourceCode,
          metadataScope: 'APP'
        });
      if (!isCurrent()) return;
      if (source.metadataScope !== 'APP') throw new Error('当前系统数据源归属不一致');
      if (source.currentPublishedVersionId) {
        await grantDataSourceToCurrentTenant(source.id);
        if (!isCurrent()) return;
        setSelectedDataSourceId(source.id);
        message.success('当前系统数据源已授权当前租户');
      } else {
        const version = await createCurrentAppDataSourceVersion(source.id);
        if (!isCurrent()) return;
        const submitted = await submitDataSourceVersion(version.versionId);
        if (!isCurrent()) return;
        markDataSourcePendingReview(source.id, submitted);
        setSelectedDataSourceId(source.id);
        message.success('当前系统数据源已提交审核，请使用其他具备发布权限的账号审批发布');
      }
      await refreshSources();
    } catch (caught) {
      if (!isCurrent()) return;
      setError(caught instanceof Error ? caught.message : '当前系统数据源创建失败');
    } finally {
      if (isCurrent()) setLoading(false);
    }

    });
  }

  function openDataSourceEditor() {
    setError(undefined);
    setEditingDataSource(undefined);
    setEditingDataSourceVersion(undefined);
    setEditedDataSourcePolicyFields({});
    setDataSourceCreateMode('CONNECTION');
    setCustomDataSourceCode('');
    setCustomDatabaseType('POSTGRESQL');
    setCustomIsolationMode('SQL_GUARD');
    setCustomDataSourceHost('');
    setCustomDataSourcePort('5432');
    setCustomDataSourceDatabase('');
    setCustomDataSourceSslMode('DISABLE');
    setCustomDataSourceCredentialId(undefined);
    setCustomDataSourceTables('');
    setCustomDataSourceViews('');
    setCustomDataSourceFunctions('');
    setCustomDataSourceConfigRef(
      dataSourceConfigRefs.find((item) => item.current)?.configRef
        ?? dataSourceConfigRefs[0]?.configRef
        ?? currentDataSourceConfigRef
    );
    setDataSourceEditorOpen(true);
  }

  async function openDataSourcePublisher(dataSource: ExchangeDataSource) {
    const isCurrent = requests.begin('openDataSourcePublisher');
    setError(undefined);
    setEditingDataSource(dataSource);
    setEditingDataSourceVersion(undefined);
    setEditedDataSourcePolicyFields({});
    setDataSourceCreateMode(dataSource.dataSourceCode === currentDataSourceCode ? 'CONFIG_REF' : 'CONNECTION');
    setCustomDataSourceCode(dataSource.dataSourceCode);
    setCustomDatabaseType('POSTGRESQL');
    setCustomIsolationMode('SQL_GUARD');
    setCustomDataSourceHost('');
    setCustomDataSourcePort('5432');
    setCustomDataSourceDatabase('');
    setCustomDataSourceSslMode('DISABLE');
    setCustomDataSourceCredentialId(undefined);
    setCustomDataSourceTables('');
    setCustomDataSourceViews('');
    setCustomDataSourceFunctions('');
    setCustomDataSourceConfigRef(
      dataSourceConfigRefs.find((item) => item.current)?.configRef
        ?? dataSourceConfigRefs[0]?.configRef
        ?? currentDataSourceConfigRef
    );
    setDataSourceEditorOpen(true);
    if (!dataSource.currentPublishedVersionId) {
      return;
    }
    setLoading(true);
    try {
      const version = await getExchangeDataSourceVersion(dataSource.currentPublishedVersionId);
      if (!isCurrent()) return;
      if (version.versionId !== dataSource.currentPublishedVersionId) throw new Error('版本标识与请求不一致');
      if (version.resourceId !== dataSource.id) throw new Error('版本归属与当前数据源不一致');
      applyDataSourceVersionDetailToEditor(version);
    } catch (caught) {
      if (!isCurrent()) return;
      setError(caught instanceof Error ? caught.message : 'Data Source 版本详情加载失败');
    } finally {
      if (isCurrent()) {
      setLoading(false);

      }
    }
  }

  function closeDataSourceEditor() {
    setSourceDirty(false);
    requests.invalidate('testDataSourceConnection');
    requests.invalidate('openDataSourcePublisher');
    setDataSourceEditorOpen(false);
    setEditingDataSource(undefined);
    setEditingDataSourceVersion(undefined);
    setEditedDataSourcePolicyFields({});
  }

  function markSourceConfigurationDirty() {
    sourceEditor.markDirty();
    requests.invalidate('testDataSourceConnection');
    setDataSourceNotice(undefined);
  }

  function markSourceResourcePolicyDirty(field: 'tables' | 'views' | 'functions') {
    markSourceConfigurationDirty();
    setEditedDataSourcePolicyFields(current => ({ ...current, [field]: true }));
  }

  function changeDatabaseType(next: ExchangeDatabaseType) {
    markSourceConfigurationDirty();
    const defaults = databaseDefaults(next);
    const previous = databaseDefaults(customDatabaseType);
    setCustomDatabaseType(next);
    if (next !== 'POSTGRESQL') setCustomIsolationMode('SQL_GUARD');
    if ([previous.port, '8123', '8443'].includes(customDataSourcePort)) setCustomDataSourcePort(defaults.port);
    setCustomDataSourceSslMode(defaults.sslMode);
    setCustomDataSourceConfigRef(dataSourceConfigRefs.find(item => item.databaseType === next)?.configRef ?? '');
  }

  function applyDataSourceVersionDetailToEditor(version: ExchangeDataSourceVersionDetail) {
    setEditingDataSourceVersion(version);
    setEditedDataSourcePolicyFields({});
    setCustomDatabaseType(version.databaseType);
    setCustomIsolationMode(version.tenantIsolationMode);
    const policy = version.resourcePolicy;
    setCustomDataSourceTables(resourcePolicyList(policy.tables).join('\n'));
    setCustomDataSourceViews(resourcePolicyList(policy.views).join('\n'));
    setCustomDataSourceFunctions(resourcePolicyList(policy.functions).join('\n'));
    const defaults = databaseDefaults(version.databaseType);
    if (version.credentialMode === 'CONFIG_REF') {
      setDataSourceCreateMode('CONFIG_REF');
      setCustomDataSourceConfigRef(version.configRef ?? '');
      setCustomDataSourcePort(defaults.port);
      setCustomDataSourceSslMode(defaults.sslMode);
      return;
    }
    setDataSourceCreateMode('CONNECTION');
    setCustomDataSourceConfigRef(
      dataSourceConfigRefs.find((item) => item.databaseType === version.databaseType && item.current)?.configRef
        ?? dataSourceConfigRefs.find((item) => item.databaseType === version.databaseType)?.configRef
        ?? (version.databaseType === 'POSTGRESQL' ? currentDataSourceConfigRef : '')
    );
    setCustomDataSourceHost(textValue(version.connectionConfig.host));
    setCustomDataSourcePort(textValue(version.connectionConfig.port) || defaults.port);
    setCustomDataSourceDatabase(textValue(version.connectionConfig.database));
    setCustomDataSourceSslMode(textValue(version.connectionConfig.sslMode) || defaults.sslMode);
    setCustomDataSourceCredentialId(undefined);
  }

  async function openDataSourceDetail(dataSource: ExchangeDataSource, submittedPendingVersionId?: string) {
    const isCurrent = requests.begin('openDataSourceDetail');
    const currentVersionId = workspace?.versionId ?? dataSource.currentPublishedVersionId ?? undefined;
    const pendingVersionId = submittedPendingVersionId ?? dataSource.pendingReviewVersionId ?? pendingDataSourceVersionIds[dataSource.id];
    if (!currentVersionId && !pendingVersionId && !workspace) {
      setError(`Data Source ${dataSource.dataSourceCode} 暂无可查看版本`);
      return;
    }
    setError(undefined);
    setDataSourceNotice(undefined);
    setSourceReadError(undefined);
    setDataSourceDetailSource(dataSource);
    setDataSourceDetail({});
    setDataSourceDetailOpen(true);
    setLoading(true);
    try {
      const [current, candidate] = await Promise.all([
        currentVersionId ? getExchangeDataSourceVersion(currentVersionId) : Promise.resolve(undefined),
        pendingVersionId && pendingVersionId !== currentVersionId ? getExchangeDataSourceVersion(pendingVersionId) : Promise.resolve(undefined)
      ]);
      if (!isCurrent()) return;
      if ((current && current.versionId !== currentVersionId) || (candidate && candidate.versionId !== pendingVersionId)) throw new Error('版本标识与请求不一致');
      if ([current, candidate].some(version => version && version.resourceId !== dataSource.id)) throw new Error('版本归属与当前数据源不一致');
      const pending = pendingVersionId === currentVersionId ? current : candidate;
      const pendingDetail = pending?.status === 'PENDING_REVIEW' ? pending : undefined;
      setDataSourceDetail({ current: current === pendingDetail ? undefined : current, pending: pendingDetail });
    } catch (caught) {
      if (!isCurrent()) return;
      setSourceReadError({
        message: caught instanceof Error && caught.message ? caught.message : '数据源详情加载失败',
        pendingVersionId
      });
    } finally {
      if (isCurrent()) {
      setLoading(false);

      }
    }
  }

  function closeDataSourceDetail() {
    requests.invalidate('testDataSourceConnection');
    setLoading(false);
    requests.invalidate('openDataSourceDetail');
    setDataSourceDetailOpen(false);
    setSourceReadError(undefined);
    setDataSourceDetailSource(undefined);
  }

  async function testDataSourceConnection(versionId: string, label: string) {
    const isCurrent = requests.begin('testDataSourceConnection');
    setError(undefined);
    setDataSourceNotice(undefined);
    setLoading(true);
    try {
      const result = await testDataSourceVersion(versionId);
      if (!isCurrent()) return;
      setDataSourceNotice({
        type: result.status === 'SUCCEEDED' ? 'success' : 'error',
        message: result.message || `${label}连接测试完成`
      });
    } catch (caught) {
      if (!isCurrent()) return;
      setDataSourceNotice({
        type: 'error',
        message: caught instanceof Error ? caught.message : 'Data Source 连接测试失败'
      });
    } finally {
      if (isCurrent()) setLoading(false);
    }
  }

  async function createCustomDataSource() {
    return createCustomDataSourceLock.run(async () => {
    const isCurrent = requests.begin('saveSource');
    const dataSourceCode = customDataSourceCode.trim();
    if (!dataSourceCode) {
      setError('请输入 Data Source 编码');
      return;
    }
    if (configurationBlocked) return;
    if (dataSourceCreateMode === 'CONFIG_REF'
      && !dataSourceConfigRefs.some(item => item.configRef === customDataSourceConfigRef && item.databaseType === customDatabaseType)) {
      setError('请选择服务端配置引用');
      return;
    }
    if (!sourcePolicyReady) {
      setError('原数据源版本配置尚未加载，不能提交替换配置，请重新打开编辑器。');
      return;
    }
    setLoading(true);
    setError(undefined);
    try {
      const tables = parseResourceList(customDataSourceTables);
      const views = parseResourceList(customDataSourceViews);
      const functions = [...new Set(customDataSourceFunctions.split(/[\n,]+/).map(item => item.trim()).filter(Boolean))];
      const resourcePolicy = editingDataSourceVersion
        ? updateDataSourceResourcePolicy(editingDataSourceVersion.resourcePolicy, {
          tables: editedDataSourcePolicyFields.tables ? tables : undefined,
          views: editedDataSourcePolicyFields.views ? views : undefined,
          functions: editedDataSourcePolicyFields.functions ? functions : undefined
        })
        : defaultDataSourceResourcePolicy(tables, views, functions);
      const versionPayload = dataSourceCreateMode === 'CONFIG_REF'
        ? configRefDataSourcePayload(customDataSourceConfigRef, resourcePolicy, customDatabaseType, customIsolationMode)
        : managedDataSourcePayload(customDataSourceHost, customDataSourcePort, customDataSourceDatabase, customDataSourceSslMode, customDataSourceCredentialId, resourcePolicy, customDatabaseType, customIsolationMode);
      const source = editingDataSource ?? await createExchangeDataSource({
          dataSourceCode,
          metadataScope: 'APP'
      });
      if (!isCurrent()) return;
      setEditingDataSource(source);
      const publishedVersionId = source.currentPublishedVersionId ?? '';
      let submittedPendingVersionId: string | undefined;
      if (editingDataSource || !publishedVersionId) {
        const version = await createExchangeDataSourceVersion(source.id, versionPayload);
        if (!isCurrent()) return;
        const submitted = await submitDataSourceVersion(version.versionId);
        if (!isCurrent()) return;
        markDataSourcePendingReview(source.id, submitted);
        submittedPendingVersionId = submitted.versionId;
      }
      if (!editingDataSource && publishedVersionId) {
        await grantDataSourceToCurrentTenant(source.id);
      }
      setSelectedDataSourceId(source.id);
      sourceEditor.markClean();
      closeDataSourceEditor();
      if (workspace?.kind === 'source') {
        const refreshed = await getExchangeDataSource(source.id);
        if (!isCurrent()) return;
        if (refreshed.id !== source.id || refreshed.metadataScope !== source.metadataScope) throw new Error('数据源归属已变化，请返回列表重新打开');
        setWorkspaceSource(refreshed);
        await openDataSourceDetail(refreshed, submittedPendingVersionId);
      }
      message.success(!editingDataSource && publishedVersionId
        ? '自定义数据源已授权当前租户'
        : '数据源版本已提交审核，请使用其他具备发布权限的账号审批发布');
      await refreshSources();
    } catch (caught) {
      if (!isCurrent()) return;
      setError(caught instanceof Error ? caught.message : '自定义数据源创建失败');
    } finally {
      if (isCurrent()) setLoading(false);
    }

    });
  }

  function markDataSourcePendingReview(dataSourceId: string, version: ExchangeDataSourceVersion) {
    setPendingDataSourceVersionIds((current) => ({
      ...current,
      [dataSourceId]: version.versionId
    }));
  }

  async function submitExistingSourceDraft(version: ExchangeDataSourceVersionDetail) {
    if (version.status !== 'DRAFT' || !canSubmitSources) return;
    await submitExistingSourceLock.run(async () => {
      const isCurrent = requests.begin('submitExistingSource');
      setLoading(true); setError(undefined);
      try {
        const submitted = await submitDataSourceVersion(version.versionId);
        if (!isCurrent()) return;
        if (submitted.resourceId !== version.resourceId || submitted.versionId !== version.versionId) throw new Error('数据源版本归属或标识不一致');
        if (submitted.status !== 'PENDING_REVIEW') throw new Error('数据源版本尚未进入待审核状态');
        setDataSourceDetail(previous => ({
          current: previous.current?.versionId === version.versionId ? undefined : previous.current,
          pending: { ...version, ...submitted }
        }));
        setWorkspaceSource(previous => previous ? { ...previous, pendingReviewVersionId: submitted.versionId, pendingReviewStatus: submitted.status } : previous);
        markDataSourcePendingReview(version.resourceId, submitted);
        message.success('数据源草稿已提交审核');
      } catch (caught) { if (isCurrent()) setError(caught instanceof Error ? caught.message : '数据源提交审核失败'); }
      finally { if (isCurrent()) setLoading(false); }
    });
  }

  async function approvePendingDataSource(dataSource: ExchangeDataSource, pendingVersionId = dataSource.pendingReviewVersionId) {
    return approvePendingDataSourceLock.run(async () => {
    const isCurrent = requests.begin('approveSource');
    if (!pendingVersionId) {
      setError(`Data Source ${dataSource.dataSourceCode} 没有待审核版本`);
      return;
    }
    setLoading(true);
    setError(undefined);
    try {
      await approveDataSourceVersion(pendingVersionId);
      if (!isCurrent()) return;
      if (canGrantSources && dataSource.metadataScope === 'APP') await grantDataSourceToCurrentTenant(dataSource.id);
      if (!isCurrent()) return;
      setPendingDataSourceVersionIds((current) => {
        const next = { ...current };
        delete next[dataSource.id];
        return next;
      });
      setSelectedDataSourceId(dataSource.id);
      message.success(canGrantSources && dataSource.metadataScope === 'APP' ? 'Data Source 已审批发布并授权当前租户' : 'Data Source 已审批发布');
      if (workspace?.kind === 'source') {
        const refreshed = await getExchangeDataSource(dataSource.id);
        if (!isCurrent()) return;
        if (refreshed.id !== dataSource.id || refreshed.metadataScope !== dataSource.metadataScope) throw new Error('数据源归属已变化，请返回列表重新打开');
        setWorkspaceSource(refreshed); await openDataSourceDetail(refreshed);
      }
      await refreshSources();
    } catch (caught) {
      if (!isCurrent()) return;
      setError(caught instanceof Error ? caught.message : 'Data Source 审批发布失败');
    } finally {
      if (isCurrent()) setLoading(false);
    }

    });
  }

  async function grantPublishedDataSource(dataSource: ExchangeDataSource) {
    return grantPublishedDataSourceLock.run(async () => {
    const isCurrent = requests.begin('grantSource');
    setLoading(true);
    setError(undefined);
    try {
      await grantDataSourceToCurrentTenant(dataSource.id);
      if (!isCurrent()) return;
      message.success('数据源已授权当前租户，可返回数据集选择已发布 Query');
    } catch (caught) {
      if (!isCurrent()) return;
      setError(caught instanceof Error ? caught.message : '数据源授权失败');
    } finally {
      if (isCurrent()) setLoading(false);
    }

    });
  }

  function openCreateQueryEditor() {
    setError(undefined);
    setEditingQuery(undefined);
    setQueryRead(undefined);
    setQueryLoadedVersion(undefined);
    setQueryDraftVersion(undefined);
    setFixQueryConfiguration(false);
    setQueryCode('');
    setQueryDataScope('TENANT');
    setSelectedDataSourceId(sourceOptions.find((source) => source.enabled && source.currentPublishedVersionId)?.id ?? '');
    setSql('');
    setOutputSchemaColumns(defaultOutputSchemaColumns());
    setParameterSchema(defaultParameterSchema());
    setMaxRows(1000);
    setQueryTimeoutSeconds(15);
    resetQuerySecurityContract();
    setQueryEditorOpen(true);
  }

  async function openEditQueryEditor(query: ExchangeQuery) {
    const isCurrent = requests.begin('openEditQueryEditor');
    setError(undefined);
    setEditingQuery(query);
    setQueryRead({});
    setSelectedDataSourceId('');
    setQueryDraftVersion(undefined);
    setQueryLoadedVersion(undefined);
    setFixQueryConfiguration(false);
    setQueryCode(query.queryCode);
    setQueryDataScope('TENANT');
    setSql('');
    setOutputSchemaColumns(defaultOutputSchemaColumns());
    setParameterSchema(defaultParameterSchema());
    setMaxRows(1000);
    setQueryTimeoutSeconds(15);
    resetQuerySecurityContract();
    setQueryEditorOpen(true);
    setLoading(true);
    try {
      const openVersionId = !workspace?.versionId && canManageQueries
        ? await getLatestOpenExchangeQueryVersionId(query.id)
        : undefined;
      if (!isCurrent()) return;
      const versionId = workspace?.versionId ?? openVersionId ?? query.currentPublishedVersionId;
      if (!versionId) {
        setQueryRead(undefined);
        setError(`Query ${query.queryCode} 尚无可编辑或待审核版本。`);
        return;
      }
      const version = await getExchangeQueryVersion(versionId);
      if (!isCurrent()) return;
      if (version.versionId !== versionId) throw new Error('版本标识与请求不一致');
      if (version.resourceId !== query.id) throw new Error('版本归属与当前 Query 不一致');
      if (canReadSources && !sourceOptions.some(source => source.id === version.dataSourceId)) {
        const source = await getExchangeDataSource(version.dataSourceId);
        if (!isCurrent()) return;
        if (source.id !== version.dataSourceId) throw new Error('查询数据源归属不一致');
        setAdditionalSources(previous => [...previous.filter(item => item.id !== source.id), source]);
      }
      applyQueryVersionDetailState(
        version,
        setSelectedDataSourceId,
        setSql,
        setQueryDataScope,
        setOutputSchemaColumns,
        setParameterSchema,
        setMaxRows,
        setQueryTimeoutSeconds
      );
      const contract = version.securityScopeContract;
      if (contract?.enforcementMode === 'SQL_GUARD') {
        setQuerySecurityResourceCode(contract.resourceCode);
        setQueryRequiredPermission(contract.requiredPermissionCode ?? '');
        setQueryProtectedRelations(contract.protectedRelationsOrViews.join('\n'));
        setQuerySupportedScopes(contract.supportedDataScopeTypes);
      } else if (contract?.enforcementMode === 'DATABASE_POLICY') {
        setQueryDatabasePolicyContract(contract);
      }
      if (version.status === 'DRAFT' || version.status === 'PENDING_REVIEW') {
        setQueryDraftVersion(version);
      }
      setQueryLoadedVersion(version);
      setQueryRead(undefined);
    } catch (caught) {
      if (!isCurrent()) return;
      setQueryRead({ error: caught instanceof Error && caught.message ? caught.message : '查询版本加载失败' });
    } finally {
      if (isCurrent()) {
      setLoading(false);

      }
    }
  }

  function closeQueryEditor() {
    setQueryDirty(false);
    requests.invalidate('openEditQueryEditor');
    setQueryEditorOpen(false);
    setEditingQuery(undefined);
    setQueryRead(undefined);
    setQueryLoadedVersion(undefined);
    setQueryDraftVersion(undefined);
    setFixQueryConfiguration(false);
  }

  function resetQuerySecurityContract() {
    setQuerySecurityResourceCode('');
    setQueryRequiredPermission('');
    setQueryProtectedRelations('');
    setQuerySupportedScopes(['ALL']);
    setQueryDatabasePolicyContract(undefined);
  }

  function querySecurityContract(): ExchangeQuerySecurityScopeContract | undefined {
    if (queryDataScope === 'PLATFORM') return undefined;
    if (queryDatabasePolicyContract) return queryDatabasePolicyContract;
    const resourceCode = querySecurityResourceCode.trim();
    const protectedRelationsOrViews = queryProtectedRelations.split(/[\s,]+/).map((item) => item.trim()).filter(Boolean);
    if (!/^[a-z][a-z0-9-]*:[a-z][a-z0-9-]*$/.test(resourceCode)) {
      throw new Error('作用域资源码格式应为 resource:action');
    }
    if (protectedRelationsOrViews.length === 0 || protectedRelationsOrViews.some((item) =>
      !/^[a-z][a-z0-9_]*\.[a-z][a-z0-9_]*$/.test(item))) {
      throw new Error('请填写 SQL 中受保护的 schema.table 或 schema.view');
    }
    if (querySupportedScopes.length === 0) throw new Error('请至少选择一种数据范围');
    return {
      resourceCode, contractVersion: 1, enforcementMode: 'SQL_GUARD',
      supportedDataScopeTypes: querySupportedScopes,
      protectedRelationsOrViews: [...new Set(protectedRelationsOrViews)],
      requiredSessionKeys: [], guardProfileCode: 'first-phase-v1',
      requiredPermissionCode: queryRequiredPermission.trim() || undefined
    };
  }

  async function saveQueryDraft() {
    return saveQueryDraftLock.run(async () => {
    const isCurrent = requests.begin('saveQuery');
    setLoading(true);
    setError(undefined);
    try {
      const version = await persistQueryDraft(isCurrent);
      if (!isCurrent()) return;
      setQueryDraftVersion(version);
      if (workspace?.kind === 'query') { setQueryLoadedVersion(undefined); setQueryVersionToPin(version.versionId); }
      queryEditor.markClean();
      message.success('Query 草稿已保存');
    } catch (caught) {
      if (!isCurrent()) return;
      setError(caught instanceof Error ? caught.message : 'Query 草稿保存失败');
    } finally {
      if (isCurrent()) setLoading(false);
    }

    });
  }

  async function submitQueryForReview() {
    return submitQueryForReviewLock.run(async () => {
    const isCurrent = requests.begin('submitQuery');
    setLoading(true);
    setError(undefined);
    try {
      const version = queryDraftVersion?.status === 'DRAFT' && !queryDirty ? queryDraftVersion : await persistQueryDraft(isCurrent);
      if (!isCurrent()) return;
      const submitted = await submitExchangeQueryVersion(version.versionId);
      if (!isCurrent()) return;
      setQueryDraftVersion(submitted);
      if (workspace?.kind === 'query') { setQueryLoadedVersion(undefined); setQueryVersionToPin(submitted.versionId); }
      queryEditor.markClean();
      message.success('Query 已提交审核，需由具备发布权限且非创建/编辑/提交人的用户审批发布');
    } catch (caught) {
      if (!isCurrent()) return;
      setError(caught instanceof Error ? caught.message : 'Query 提交审核失败');
    } finally {
      if (isCurrent()) setLoading(false);
    }

    });
  }

  async function approveSubmittedQuery() {
    return approveSubmittedQueryLock.run(async () => {
    const isCurrent = requests.begin('approveQuery');
    if (!queryDraftVersion || queryDraftVersion.status !== 'PENDING_REVIEW') {
      setError('请先提交 Query 审核');
      return;
    }
    setLoading(true);
    setError(undefined);
    try {
      await approveExchangeQueryVersion(queryDraftVersion.versionId);
      if (!isCurrent()) return;
      message.success('Query 已发布，可在 Dataset 中选择');
      setQueryCode('');
      setQueryDataScope('TENANT');
      setSql('');
      setOutputSchemaColumns(defaultOutputSchemaColumns());
      setParameterSchema(defaultParameterSchema());
      setMaxRows(1000);
      setQueryTimeoutSeconds(15);
      resetQuerySecurityContract();
      queryEditor.markClean();
      if (workspace?.kind === 'query') {
        const search = new URLSearchParams({ code: workspace.resource.queryCode, scope: workspace.resource.metadataScope });
        const refreshed = await findWorkspaceQuery(workspace.resource.id, canManageQueries, search.toString(), isCurrent);
        if (!isCurrent()) return;
        if (refreshed.metadataScope !== workspace.resource.metadataScope) throw new Error('查询发布后归属已变化，请返回列表重新打开');
        await openEditQueryEditor(refreshed);
      } else { closeQueryEditor(); await queryCatalog.retry(); }
    } catch (caught) {
      if (!isCurrent()) return;
      setError(caught instanceof Error ? caught.message : 'Query 审批发布失败');
    } finally {
      if (isCurrent()) setLoading(false);
    }

    });
  }

  async function inferQueryOutputSchema() {
    const isCurrent = requests.begin('inferQuerySchema');
    const selectedDataSource = sourceOptions.find((item) => item.id === selectedDataSourceId);
    if (!selectedDataSource) {
      setError('请选择 Data Source');
      return;
    }
    const selectedDataSourceVersionId = selectedDataSource.currentPublishedVersionId;
    if (!selectedDataSourceVersionId) {
      setError(`Data Source ${selectedDataSource.dataSourceCode} 尚未发布，请由具备发布权限的用户完成版本发布和授权。`);
      return;
    }
    setLoading(true);
    setError(undefined);
    try {
      const normalizedSql = validateQuerySql(sql, queryDataScope);
      const columns = await inferExchangeQueryOutputSchema({
        dataSourceVersionId: selectedDataSourceVersionId,
        dataScope: queryDataScope,
        sql: normalizedSql
      });
      if (!isCurrent()) return;
      if (columns.length === 0) {
        throw new Error('SQL 未解析出输出字段');
      }
      queryEditor.markDirty();
      setOutputSchemaColumns(outputSchemaColumnsFromInferred(columns));
      message.success('已根据 SQL 输出元数据填充 Schema');
    } catch (caught) {
      if (!isCurrent()) return;
      setError(caught instanceof Error ? caught.message : 'SQL Schema 解析失败');
    } finally {
      if (isCurrent()) setLoading(false);
    }
  }

  async function persistQueryDraft(isCurrent: () => boolean = () => true): Promise<ExchangeQueryVersion> {
    const requireOwner = () => { if (!isCurrent()) throw new Error('编辑上下文已变化'); };
    requireOwner();
    const normalizedQueryCode = queryCode.trim();
    if (!normalizedQueryCode) {
      throw new Error('请输入 Query 编码');
    }
    const selectedDataSource = sourceOptions.find((item) => item.id === selectedDataSourceId);
    if (!selectedDataSource) {
      throw new Error('请选择 Data Source');
    }
    const selectedDataSourceVersionId = selectedDataSource.currentPublishedVersionId;
    if (!selectedDataSourceVersionId) {
      throw new Error(`Data Source ${selectedDataSource.dataSourceCode} 尚未发布，请由具备发布权限的用户完成版本发布和授权。`);
    }
    const normalizedSql = validateQuerySql(sql, queryDataScope);
    const parsedOutputSchema = validateOutputSchema(outputSchemaColumns);
    const securityScopeContract = querySecurityContract();
    const parsedParameterSchema = parameterEditor.current?.validate() ?? parameterSchema;
    const query = editingQuery ?? await createExchangeQuery({
      queryCode: normalizedQueryCode,
      metadataScope: 'APP'
    });
    requireOwner();
    setEditingQuery(query);
    const configRevisionId = fixQueryConfiguration
      ? (await captureDataSourceConfigRevision(selectedDataSourceVersionId)).revisionId : undefined;
    requireOwner();
    return createExchangeQueryVersion(query.id, {
      configRevisionId,
      sql: normalizedSql,
      dataScope: queryDataScope,
      dataSourceVersionId: selectedDataSourceVersionId,
      parameterSchema: parsedParameterSchema,
      outputSchema: parsedOutputSchema,
      maxRows,
      queryTimeoutSeconds,
      securityScopeContract
    });
  }

  const dataSourceColumns: ColumnsType<ExchangeDataSource> = [
    { title: '工作区', key: 'open', render: (_, item) => workspaceNavigation && <Button onClick={() => workspaceNavigation.open('source', item)}>打开工作区</Button> },
    { title: '历史', key: 'history', render: (_, item) => <MetadataVersionsAction identity={{ scope: exchangeMetadataScope(item.metadataScope), resourceType: 'EXCHANGE_DATA_SOURCE', resourceKey: item.id }} onPublished={() => void refreshSources()} /> },
    {
      title: 'Data Source',
      key: 'dataSource',
      render: (_, item) => (
        <Space direction="vertical" size={2}>
          <Typography.Text strong>{item.dataSourceCode}</Typography.Text>
          <Tag color="blue">{dataSourceScopeLabel(item.metadataScope)}</Tag>
        </Space>
      )
    },
    {
      title: '当前发布版本',
      key: 'currentPublishedVersionId',
      render: (_, item) => item.currentPublishedVersionId
        ? <Tag color="green">{`已发布版本 ${item.currentPublishedVersionId}`}</Tag>
        : <Typography.Text type="secondary">未发布</Typography.Text>
    },
    {
      title: '待审核版本',
      key: 'pendingReviewVersionId',
      render: (_, item) => {
        const pendingVersionId = item.pendingReviewVersionId ?? pendingDataSourceVersionIds[item.id];
        return pendingVersionId
          ? <Tag color="gold">{`待审核新版本 ${pendingVersionId}`}</Tag>
          : <Typography.Text type="secondary">无</Typography.Text>;
      }
    },
    {
      title: '启用',
      dataIndex: 'enabled',
      render: (enabled: boolean) => (
        <Tag color={enabled ? 'green' : 'default'}>
          {enabled ? '已启用' : '已停用'}
        </Tag>
      )
    },
    {
      title: '操作',
      key: 'action',
      render: (_, item) => {
        const serverPendingVersionId = item.pendingReviewVersionId;
        const localPendingVersionId = pendingDataSourceVersionIds[item.id];
        const pendingVersionId = serverPendingVersionId ?? localPendingVersionId;
        if (item.dataSourceCode === currentDataSourceCode && item.metadataScope === 'APP') {
          if (!item.currentPublishedVersionId && !pendingVersionId) {
            return (
              <Button
                aria-label={`提交审核 ${item.dataSourceCode}`}
                disabled={loading}
                onClick={() => void createCurrentDataSource()}
              >
                提交审核
              </Button>
            );
          }
        }
        return (
          <Space wrap>
            {(item.currentPublishedVersionId || pendingVersionId) && (
              <Button
                aria-label={`查看详情 ${item.dataSourceCode}`}
                disabled={loading}
                onClick={() => void openDataSourceDetail(item)}
              >
                详情
              </Button>
            )}
            {item.currentPublishedVersionId ? (
              <>
                <PermissionGate permissions={['data-exchange:data-source:grant']} fallback="disabled">
                  {(allowed) => <Button aria-label={`授权当前租户 ${item.dataSourceCode}`}
                    disabled={!allowed || loading || item.metadataScope !== 'APP'}
                    onClick={() => void grantPublishedDataSource(item)}>
                    授权当前租户
                  </Button>}
                </PermissionGate>
                <Button
                  aria-label={`编辑配置 ${item.dataSourceCode}`}
                  disabled={loading || !canCreateSources}
                  onClick={() => void openDataSourcePublisher(item)}
                >
                  编辑配置
                </Button>
              </>
            ) : !pendingVersionId && (
              <Button
                aria-label={`配置并提交审核 ${item.dataSourceCode}`}
                disabled={loading || !canCreateSources}
                onClick={() => void openDataSourcePublisher(item)}
              >
                配置并提交审核
              </Button>
            )}
            {serverPendingVersionId && (
              <Button
                aria-label={`${dataSourceApproveActionLabel(item)} ${item.dataSourceCode}`}
                disabled={loading || !canApproveSources}
                onClick={() => void approvePendingDataSource(item)}
              >
                {dataSourceApproveActionLabel(item)}
              </Button>
            )}
          </Space>
        );
      }
    }
  ];

  const queryColumns: ColumnsType<ExchangeQuery> = [
    { title: '工作区', key: 'open', render: (_, item) => workspaceNavigation && <Button aria-label={`打开查询工作区 ${item.queryCode}`} onClick={() => workspaceNavigation.open('query', item)}>打开查询工作区</Button> },
    { title: '历史', key: 'history', render: (_, item) => <MetadataVersionsAction identity={{ scope: exchangeMetadataScope(item.metadataScope), resourceType: 'EXCHANGE_QUERY', resourceKey: item.id }} onPublished={() => void queryCatalog.retry()} /> },
    {
      title: 'Query 指标',
      key: 'query',
      render: (_, item) => (
        <Space direction="vertical" size={2}>
          <Typography.Text strong>{item.queryCode}</Typography.Text>
          <Tag color="blue">{dataSourceScopeLabel(item.metadataScope)}</Tag>
        </Space>
      )
    },
    {
      title: '当前发布版本',
      key: 'currentPublishedVersionId',
      render: (_, item) => item.currentPublishedVersionId
        ? <Tag color="green">{`已发布版本 ${item.currentPublishedVersionId}`}</Tag>
        : <Typography.Text type="secondary">{installedQueries[item.id] ? '无本地发布版本' : '未发布'}</Typography.Text>
    },
    {
      title: '启用',
      dataIndex: 'enabled',
      render: (enabled: boolean, item) => (
        <Space direction="vertical" size={2}>
          {installedQueries[item.id] && <InstalledResourceState status={installedQueries[item.id]} />}
          {(!installedQueries[item.id] || enabled || item.currentPublishedVersionId) && (
            <Tag color={enabled ? 'green' : 'default'}>{installedQueries[item.id] ? '本地：' : ''}{enabled ? '已启用' : '已停用'}</Tag>
          )}
        </Space>
      )
    },
    {
      title: '操作',
      key: 'action',
      render: (_, item) => (
        <Button
          aria-label={`${installedQueries[item.id] ? '编辑本地草稿' : '编辑'} ${item.queryCode}`}
          disabled={loading}
          onClick={() => void openEditQueryEditor(item)}
        >
          {installedQueries[item.id] ? '编辑本地草稿' : '编辑'}
        </Button>
      )
    }
  ];

  const sourceInteraction = useEditorInteraction({ open: dataSourceEditorOpen, identity: editingDataSource?.id, busy: loading, onClose: closeDataSourceEditor });
  const queryInteraction = useEditorInteraction({ open: queryEditorOpen, identity: editingQuery?.id, busy: loading, onClose: closeQueryEditor });
  const sourceEditor = { ...sourceInteraction, markDirty: () => { sourceInteraction.markDirty(); setSourceDirty(true); }, markClean: () => { sourceInteraction.markClean(); setSourceDirty(false); } };
  const queryEditor = { ...queryInteraction, markDirty: () => { queryInteraction.markDirty(); setQueryDirty(true); }, markClean: () => { queryInteraction.markClean(); setQueryDirty(false); } };
  const mutationPending = createCurrentDataSourceLock.pending || createCustomDataSourceLock.pending || submitExistingSourceLock.pending || approvePendingDataSourceLock.pending || grantPublishedDataSourceLock.pending || approveSubmittedQueryLock.pending || saveQueryDraftLock.pending || submitQueryForReviewLock.pending;
  useEffect(() => {
    if (!queryVersionToPin || !onQueryVersionSaved || loading || mutationPending || queryDirty || sourceDirty) return;
    onQueryVersionSaved(queryVersionToPin);
    setQueryVersionToPin(undefined);
  }, [loading, mutationPending, onQueryVersionSaved, queryDirty, queryVersionToPin, sourceDirty]);
  const interactionActive = Boolean(workspace) || dataSourceEditorOpen || queryEditorOpen || mutationPending;
  const blocked = sourceDirty || queryDirty || loading || mutationPending;
  const navigation = useDraftNavigationGuard(interactionActive && blocked, onBack, { pending: interactionActive && (loading || mutationPending) });
  const queryReadonly = !canCreateQueries || queryDraftVersion?.status === 'PENDING_REVIEW';
  const workspaceTitle = workspace?.kind === 'source' ? workspaceSource?.dataSourceCode : editingQuery?.queryCode ?? (workspace?.kind === 'query' ? workspace.resource.queryCode : '');
  const approvalVersionId = workspace?.versionId ?? workspaceSource?.pendingReviewVersionId;
  const exactVersionPending = [dataSourceDetail.current, dataSourceDetail.pending]
    .some(version => version?.status === 'PENDING_REVIEW' && version.versionId === approvalVersionId);
  const sourceVersionLabel = workspace?.versionId ? '指定版本' : '当前发布版本';
  return (
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      {navigation.hasRouter && interactionActive && <DraftRouteGuard blocked={blocked} pending={loading || mutationPending} />}
      {workspace && <ManagementWorkspace title={workspaceTitle ?? '数据交换工作区'} backLabel="返回数据接入" backDisabled={loading} onBack={() => void navigation.onBack()}>
        <Descriptions size="small" items={[{ key: 'id', label: '资源 ID', children: workspace.resource.id }, { key: 'scope', label: '归属', children: workspace.resource.metadataScope === 'APP' ? 'App 共享' : `当前租户 ${workspace.resource.tenantId ?? ''}` }]} />
        <Space wrap style={{ marginTop: 16 }}>
          <MetadataVersionsAction identity={{ resourceType: workspace.kind === 'source' ? 'EXCHANGE_DATA_SOURCE' : 'EXCHANGE_QUERY', resourceKey: workspace.resource.id, scope: exchangeMetadataScope(workspace.resource.metadataScope) }} />
          {workspaceSource && canCreateSources && !dataSourceEditorOpen && <Button disabled={loading} onClick={() => void openDataSourcePublisher(workspaceSource)}>配置新版本</Button>}
          {dataSourceDetail.current?.status === 'DRAFT' && canSubmitSources && <Button disabled={loading || dataSourceEditorOpen} onClick={() => void submitExistingSourceDraft(dataSourceDetail.current!)}>提交当前草稿审核</Button>}
          {workspaceSource?.pendingReviewVersionId && canApproveSources && approvalVersionId && exactVersionPending && (
            <Button disabled={loading || dataSourceEditorOpen} onClick={() => void approvePendingDataSource(workspaceSource, approvalVersionId)}>
              {workspace?.versionId ? '审批发布指定版本' : '审批发布数据源'}
            </Button>
          )}
          {workspaceSource?.currentPublishedVersionId && workspaceSource.metadataScope === 'APP' && canGrantSources && <Button disabled={loading || dataSourceEditorOpen} onClick={() => void grantPublishedDataSource(workspaceSource)}>授权当前租户</Button>}
        </Space>
      </ManagementWorkspace>}
      {!workspace && <>
      {installationError && <Alert type="warning" showIcon message="Query 安装状态加载失败，当前仅显示本地状态" />}
      <AnalyticsPageHeader
        title="数据接入"
        description="配置目标环境的数据源，编写查询并完成审核发布，供数据集选用。"
        primaryAction={activeTab === 'templates' || activeTab === 'jobs' ? null : activeTab === 'queries' ? (
          <PermissionGate permissions={['data-exchange:query:create']} fallback="disabled">
            {(allowed) => <Button type="primary" disabled={!allowed || loading || !sourceCatalog.data} onClick={openCreateQueryEditor}>新增 Query</Button>}
          </PermissionGate>
        ) : (
          <PermissionGate permissions={['data-exchange:data-source:create']} fallback="disabled">
            {(allowed) => <Button type="primary" disabled={!allowed || loading} onClick={openDataSourceEditor}>新增数据源</Button>}
          </PermissionGate>
        )}
      />
      {pageError && <Alert type="error" showIcon message={pageError} />}
      <ConsoleTabs tabListLabel="数据接入"
        activeKey={activeTab}
        onChange={key => { if (workspaceNavigation) workspaceNavigation.updateList({ tab: key }); else setLocalTab(key); }}
        destroyOnHidden
        items={[
          {
            key: 'queries',
            label: '查询指标管理',
            children: (
              <Card size="small" role="region" aria-label="Query">
                <ExchangeCatalogFailure label="数据源列表" catalog={sourceCatalog} />
                {queryCatalog.error ? <ExchangeCatalogFailure label="查询列表" catalog={queryCatalog} /> : <ResponsiveTable recordLayout={{ title: 'query', status: 'enabled', actions: ['open', 'history', 'action'] }} size="small"
                  rowKey="id"
                  columns={queryColumns}
                  dataSource={queries}
                  loading={queryCatalog.loading}
                  pagination={{ current: queryPageNo, pageSize: 20, total: queryCatalog.data?.total ?? 0, showSizeChanger: false,
                    showTotal: total => `共 ${total} 条`, onChange: page => { if (workspaceNavigation) workspaceNavigation.updateList({ queryPage: page, tab: 'queries' }); else setQueryPageNo(page); } }}
                />}
              </Card>
            )
          },
          {
            key: 'data-sources',
            label: '数据源管理',
            children: (
              <Card
                size="small"
                role="region"
                aria-label="Data Source"
                extra={currentDataSourceMissing && canCreateSources && canSubmitSources && (
                  <Button loading={loading} onClick={() => void createCurrentDataSource()}>
                    创建默认数据源并提交审核
                  </Button>
                )}
              >
                <Typography.Paragraph type="secondary">
                  默认复用服务当前 PostgreSQL 数据源，不需要额外配置或在浏览器中填写数据库密码。
                </Typography.Paragraph>
                {dataSourceNotice && !dataSourceDetailOpen && (
                  <Alert
                    type={dataSourceNotice.type}
                    showIcon
                    closable
                    message={dataSourceNotice.message}
                    style={{ marginBottom: 16 }}
                    onClose={() => setDataSourceNotice(undefined)}
                  />
                )}
                <ExchangeCatalogFailure label="默认数据源" catalog={defaultSourceCatalog} />
                <ExchangeCatalogFailure label="配置引用" catalog={configurationCatalog} />
                {sourceCatalog.error ? <ExchangeCatalogFailure label="数据源列表" catalog={sourceCatalog} /> : <ResponsiveTable recordLayout={{ title: 'dataSource', status: 'enabled', actions: ['open', 'history', 'action'] }} size="small"
                  rowKey="id"
                  columns={dataSourceColumns}
                  dataSource={dataSources}
                  loading={sourceCatalog.loading}
                  pagination={{ current: sourcePageNo, pageSize: 20, total: sourceCatalog.data?.total ?? 0, showSizeChanger: false,
                    showTotal: total => `共 ${total} 条`, onChange: page => { if (workspaceNavigation) workspaceNavigation.updateList({ sourcePage: page, tab: 'data-sources' }); else setSourcePageNo(page); } }}
                />}
              </Card>
            )
          },
          { key: 'templates', label: '导入导出模板', children: <ExchangeTemplatesPanel /> },
          { key: 'jobs', label: '导入导出任务', children: <ExchangeJobsPanel /> }
        ].filter(item => visibleTabs.includes(item.key))}
      />
      </>}
      <ExchangeEditorSurface inline={workspace?.kind === 'source'}
         maskClosable={!sourceEditor.pending} keyboard={!sourceEditor.pending} closable={!sourceEditor.pending} title={editingDataSource ? '编辑数据源配置' : '新增数据源'}
        open={dataSourceEditorOpen}
        onClose={() => void sourceEditor.close()}
        destroyOnHidden
        width={736}
        footer={null}
      >
        <EditorErrorAlert message={error} />
        <AnalyticsEditorShell manageNavigation={false} title="数据源配置" actions={<>
            <Button disabled={loading} onClick={() => void sourceEditor.close()}>取消</Button>
            {!workspace && editingDataSource && workspaceNavigation && <Button disabled={loading} onClick={() => { const open = () => workspaceNavigation.open('source', editingDataSource); if (navigation.hasRouter) open(); else void sourceEditor.discard(open); }}>打开完整工作区</Button>}
            <Button type="primary" loading={loading} disabled={loading || configurationBlocked || !sourcePolicyReady || !canSubmitSources || !canCreateSources}
              onClick={() => void createCustomDataSource()}>
              {editingDataSource ? '提交审核数据源' : '创建并提交审核数据源'}
            </Button>
          </>}>
        <Typography.Paragraph type="secondary">
          目标环境的连接配置需在目标服务单独维护
        </Typography.Paragraph>
        <Form scrollToFirstError={{ focus: true }} layout="vertical" disabled={Boolean(workspace) && !canCreateSources}>
          <ExchangeEditorSections inline={Boolean(workspace)} titles={['数据库与隔离', '资源权限', '函数权限', '连接配置']}>
          <div>
          <Typography.Paragraph type="secondary">
            外部数据库连接使用同一归属下的用户名密码凭据。当前系统数据库可直接选择服务端配置。
          </Typography.Paragraph>
          <Form.Item label="数据库类型" extra="MySQL 和 ClickHouse 使用 SQL_GUARD 隔离；ClickHouse 通过 HTTP(S) 连接。">
            <Select aria-label="数据库类型" value={customDatabaseType} options={[...databaseTypeOptions]}
              disabled={loading || editingDataSource?.dataSourceCode === currentDataSourceCode}
              style={{ width: 220, maxWidth: '100%' }} onChange={changeDatabaseType} />
          </Form.Item>
          <Form.Item label="租户隔离">
            <Select aria-label="租户隔离" value={customIsolationMode} style={{ width: 220, maxWidth: '100%' }}
              disabled={loading || customDatabaseType !== 'POSTGRESQL'}
              options={[{ value: 'SQL_GUARD', label: 'SQL_GUARD · SQL 守卫' },
                ...(customDatabaseType === 'POSTGRESQL' ? [{ value: 'DATABASE_POLICY', label: 'DATABASE_POLICY · 数据库策略' }] : [])]}
              onChange={value => { markSourceConfigurationDirty(); setCustomIsolationMode(value); }} />
          </Form.Item>
          <Form.Item label="创建方式">
            <ExchangeCatalogFailure label="配置引用" catalog={configurationCatalog} />
            <Radio.Group name="data-source-create-mode" aria-label="创建方式" value={dataSourceCreateMode} disabled={loading}
              onChange={(event) => { markSourceConfigurationDirty(); setDataSourceCreateMode(event.target.value); }}>
              <Space wrap><Radio value="CONNECTION">输入数据库连接</Radio><Radio value="CONFIG_REF" disabled={!configurationCatalog.data}>复用服务端配置</Radio></Space>
            </Radio.Group>
          </Form.Item>
          </div>
          <div>
          <Form.Item label="Data Source 编码">
            <Input
              aria-label="Data Source 编码"
              value={customDataSourceCode}
              disabled={loading || Boolean(editingDataSource)}
              placeholder="REPORTING_DB"
              onChange={(event) => { markSourceConfigurationDirty(); return setCustomDataSourceCode(event.target.value); }}
            />
          </Form.Item>
          <div style={{ display: 'flex', flexWrap: 'wrap', gap: 16, width: '100%' }}>
            <Form.Item
              label="授权表"
              extra="一行一个或用逗号分隔，PostgreSQL 使用 schema.table；MySQL/ClickHouse 使用 database.table。"
              style={{ flex: '1 1 240px', minWidth: 0 }}
            >
              <Input.TextArea
                aria-label="授权表"
                value={customDataSourceTables}
                disabled={loading}
                rows={3}
                placeholder={'public.order_fact\npublic.sys_user'}
                onChange={(event) => { markSourceResourcePolicyDirty('tables'); return setCustomDataSourceTables(event.target.value); }}
              />
            </Form.Item>
            <Form.Item
              label="授权视图"
              extra="使用 schema.view 或 database.view；为空表示不授权视图。"
              style={{ flex: '1 1 240px', minWidth: 0 }}
            >
              <Input.TextArea
                aria-label="授权视图"
                value={customDataSourceViews}
                disabled={loading}
                rows={3}
                placeholder="public.active_customer"
                onChange={(event) => { markSourceResourcePolicyDirty('views'); return setCustomDataSourceViews(event.target.value); }}
              />
            </Form.Item>
          </div>
          </div>
          <Form.Item label="授权函数" extra="每行一个函数名，例如 sum、count；ClickHouse 函数区分大小写，例如 toDate。危险函数仍由服务端拒绝。">
            <Input.TextArea aria-label="授权函数" rows={2} value={customDataSourceFunctions} disabled={loading}
              onChange={event => { markSourceResourcePolicyDirty('functions'); setCustomDataSourceFunctions(event.target.value); }} />
          </Form.Item>
          <div>
          {dataSourceCreateMode === 'CONFIG_REF' ? (
            <Form.Item
              label="服务端配置引用"
              extra="仅显示引用名；真实 host、账号和密码保留在服务端配置中。"
            >
              <Select showSearch optionFilterProp="label" style={{ width: 220, maxWidth: '100%' }} placeholder={"请选择服务端配置引用"} notFoundContent="暂无可用选项"
                aria-label="服务端配置引用"
                value={configurationBlocked ? undefined : customDataSourceConfigRef || undefined}
                disabled={loading || configurationBlocked}
                onChange={(value: string) => { markSourceConfigurationDirty(); return setCustomDataSourceConfigRef(value); }}
              >
                {dataSourceConfigRefs.filter(item => item.databaseType === customDatabaseType).map((item) => (
                  <Select.Option label={[item.label, " / ", item.configRef].join('')} key={item.configRef} value={item.configRef}>
                    {item.label} / {item.configRef}
                  </Select.Option>
                ))}
              </Select>
            </Form.Item>
          ) : (
            <Space direction="vertical" size={8} style={{ width: '100%' }}>
              <Space wrap>
                <Form.Item label="Host">
                  <Input
                    aria-label="Host"
                    value={customDataSourceHost}
                    disabled={loading}
                    placeholder="db.internal"
                    onChange={(event) => { markSourceConfigurationDirty(); return setCustomDataSourceHost(event.target.value); }}
                  />
                </Form.Item>
                <Form.Item label="Port">
                  <Input
                    aria-label="Port"
                    value={customDataSourcePort}
                    disabled={loading}
                    placeholder="5432"
                    onChange={(event) => { markSourceConfigurationDirty(); return setCustomDataSourcePort(event.target.value); }}
                  />
                </Form.Item>
                <Form.Item label="Database">
                  <Input
                    aria-label="Database"
                    value={customDataSourceDatabase}
                    disabled={loading}
                    placeholder="reporting"
                    onChange={(event) => { markSourceConfigurationDirty(); return setCustomDataSourceDatabase(event.target.value); }}
                  />
                </Form.Item>
                <Form.Item label="SSL Mode">
                  <Select showSearch optionFilterProp="label" style={{ width: 220, maxWidth: '100%' }} placeholder={"请选择SSL Mode"} notFoundContent="暂无可用选项"
                    aria-label="SSL Mode"
                    value={customDataSourceSslMode}
                    disabled={loading}
                    onChange={(value: string) => { markSourceConfigurationDirty(); setCustomDataSourceSslMode(value);
                      if (customDatabaseType === 'CLICKHOUSE' && ['8123', '8443'].includes(customDataSourcePort)) {
                        setCustomDataSourcePort(value === 'DISABLE' ? '8123' : '8443');
                      } }}
                  >
                    {tlsModes(customDatabaseType).map((mode) => (
                      <Select.Option label={mode} key={mode} value={mode}>{mode}</Select.Option>
                    ))}
                  </Select>
                </Form.Item>
              </Space>
              <Form.Item label="数据库凭据">
                <CredentialSelect
                  label="数据库凭据"
                  scope={editingDataSource?.metadataScope === 'TENANT' ? 'tenant' : 'app'}
                  kinds={['USERNAME_PASSWORD']}
                  {...(customDataSourceCredentialId === undefined ? {} : { value: customDataSourceCredentialId })}
                  disabled={loading}
                  onChange={value => { markSourceConfigurationDirty(); setCustomDataSourceCredentialId(value); }}
                />
              </Form.Item>
            </Space>
          )}
          </div>
        </ExchangeEditorSections>
        </Form>
        </AnalyticsEditorShell>
      </ExchangeEditorSurface>
      <ExchangeEditorSurface inline={workspace?.kind === 'source'}
        title="Data Source 详情" maskClosable={!loading} keyboard={!loading} closable={!loading}
        open={dataSourceDetailOpen && (!workspace || !dataSourceEditorOpen)}
        onClose={closeDataSourceDetail}
        destroyOnHidden
        width={736}
        footer={[
          <Button key="close" aria-label="关闭" disabled={loading} onClick={closeDataSourceDetail}>关闭</Button>,
          !workspace && dataSourceDetailSource && workspaceNavigation ? <Button key="workspace" disabled={loading} onClick={() => workspaceNavigation.open('source', dataSourceDetailSource)}>打开完整工作区</Button> : null
        ]}
      >
        {sourceReadError && dataSourceDetailSource && (
          <EditorErrorAlert message={sourceReadError.message}
            onRetry={() => void openDataSourceDetail(dataSourceDetailSource, sourceReadError.pendingVersionId)} />
        )}
        <EditorErrorAlert message={error} />
        <Space direction="vertical" size={16} style={{ width: '100%' }}>
          {dataSourceNotice && (
            <Alert
              type={dataSourceNotice.type}
              showIcon
              message={dataSourceNotice.message}
            />
          )}
          {dataSourceDetailSource && (
            <Card size="small" style={{ background: '#fafafa' }}>
              <Space direction="vertical" size={8}>
                <Space wrap align="center">
                  <Typography.Text strong style={{ fontSize: 16 }}>
                    {dataSourceDetailSource.dataSourceCode}
                  </Typography.Text>
                  <Tag color="blue">{dataSourceScopeLabel(dataSourceDetailSource.metadataScope)}</Tag>
                  <Tag color={dataSourceDetailSource.enabled ? 'green' : 'default'}>
                    {dataSourceDetailSource.enabled ? '已启用' : '已停用'}
                  </Tag>
                </Space>
                <Typography.Text type="secondary">
                  Data Source ID {dataSourceDetailSource.id}
                </Typography.Text>
              </Space>
            </Card>
          )}
          {!workspace?.versionId && dataSourceDetail.current?.status === 'PUBLISHED' && dataSourceDetail.pending && (
            <Card size="small" style={{ background: '#f6ffed', borderColor: '#b7eb8f' }}>
              <Typography.Text type="secondary">
                审批后，待审核版本会替换当前发布版本。
              </Typography.Text>
            </Card>
          )}
          {(!workspace?.versionId || dataSourceDetail.pending?.versionId !== workspace.versionId) && <DataSourceVersionDetailSection
            title={sourceVersionLabel}
            failed={Boolean(sourceReadError)}
            detail={dataSourceDetail.current}
            testButtonLabel={`测试${sourceVersionLabel}连接`}
            loading={loading}
            onTest={canTestSources ? (versionId) => void testDataSourceConnection(versionId, sourceVersionLabel) : undefined}
          />}
          <DataSourceVersionDetailSection
            title="待审核版本"
            failed={Boolean(sourceReadError)}
            detail={dataSourceDetail.pending}
            testButtonLabel="测试待审核版本连接"
            loading={loading}
            onTest={canTestSources ? (versionId) => void testDataSourceConnection(versionId, '待审核版本') : undefined}
          />
        </Space>
      </ExchangeEditorSurface>
      <ExchangeEditorSurface inline={workspace?.kind === 'query'}
         maskClosable={!queryEditor.pending} keyboard={!queryEditor.pending} closable={!queryEditor.pending} title={editingQuery ? '编辑 Query' : '新增 Query'}
        open={queryEditorOpen}
        readStatus={queryRead && editingQuery && (queryRead.error
          ? <EditorErrorAlert message={queryRead.error} onRetry={() => void openEditQueryEditor(editingQuery)} />
          : <Alert type="info" showIcon message="正在读取查询版本…" />
        )}
        onClose={() => void queryEditor.close()}
        destroyOnHidden
        width={736}
        footer={null}
      >
        <EditorErrorAlert message={error} />
        <AnalyticsEditorShell manageNavigation={false} title="Query 编辑" actions={<>
          <Button disabled={loading} onClick={() => { if (workspace) void navigation.onBack(); else void queryEditor.close(); }}>取消</Button>
          {!workspace && editingQuery && workspaceNavigation && <Button disabled={loading} onClick={() => { const open = () => workspaceNavigation.open('query', editingQuery, queryDraftVersion?.versionId ?? queryLoadedVersion?.versionId); if (navigation.hasRouter) open(); else void queryEditor.discard(open); }}>打开完整工作区</Button>}
          {canCreateQueries && <Button loading={loading} disabled={queryDraftVersion?.status === 'PENDING_REVIEW'} onClick={() => void saveQueryDraft()}>
            保存草稿
          </Button>}
          {canSubmitQueries && (canCreateQueries || queryDraftVersion?.status === 'DRAFT') && <Button type="primary" loading={loading} disabled={queryDraftVersion?.status === 'PENDING_REVIEW'}
            onClick={() => void submitQueryForReview()}>
            提交审核 Query
          </Button>}
          {canManageQueries && queryDraftVersion?.status === 'PENDING_REVIEW' ? (
            <Button type="primary" loading={loading} onClick={() => void approveSubmittedQuery()}>
              审批发布 Query
            </Button>
          ) : null}
        </>}>
        {queryLoadedVersion && <Descriptions size="small" items={[{ key: 'version', label: '已加载版本', children: `${queryLoadedVersion.versionNo} / ${queryLoadedVersion.versionId}` }, { key: 'status', label: '版本状态', children: (
          <Space wrap>
            <Tag color={versionStatusColor(queryLoadedVersion.status)}>{versionStatusLabel(queryLoadedVersion.status)}</Tag>
            <Typography.Text code>{queryLoadedVersion.status}</Typography.Text>
          </Space>
        ) }, { key: 'digest', label: '内容摘要', children: queryLoadedVersion.contentDigest }]} />}
        <Form scrollToFirstError={{ focus: true }} layout="vertical" disabled={queryReadonly}>
          <ExchangeEditorSections inline={Boolean(workspace)} titles={['基本配置', 'SQL 与数据安全', '参数与输出 Schema']}>
          <div>
          <Form.Item label="Query 编码">
            <Input
              aria-label="Query 编码"
              value={queryCode}
              disabled={loading || queryReadonly || Boolean(editingQuery)}
              onChange={(event) => { queryEditor.markDirty(); return setQueryCode(event.target.value); }}
            />
          </Form.Item>
          <Form.Item
            label="数据范围"
            extra={queryDataScope === 'TENANT'
              ? '默认租户数据查询：SQL 必须包含 :__tenantId，后端会校验租户隔离。'
              : '平台授权数据查询：需要 data-exchange:query:platform 权限，且 Data Source 必须白名单授权表/视图。'}
          >
            <Radio.Group name="query-data-metadataScope" aria-label="数据范围" value={queryDataScope} disabled={loading || queryReadonly}
              onChange={(event) => { queryEditor.markDirty(); setQueryDataScope(event.target.value); }}>
              <Space wrap><Radio value="TENANT">租户数据</Radio><Radio value="PLATFORM">平台授权数据</Radio></Space>
            </Radio.Group>
          </Form.Item>
          <Form.Item label="Data Source">
            <ExchangeDataSourcePicker value={selectedDataSourceId || undefined} disabled={loading || queryReadonly} initialItems={sourceOptions}
              onChange={source => { queryEditor.markDirty(); setSelectedDataSourceId(source?.id ?? ''); setFixQueryConfiguration(false);
                if (source) setAdditionalSources(previous => [...previous.filter(item => item.id !== source.id), source]); }} />
          </Form.Item>
          {canCaptureConfiguration && <Form.Item extra="保存草稿时固定所选数据源的当前配置。编辑已有固定配置的 Query 时，未勾选会沿用原配置；更换数据源需重新固定。">
            <Checkbox checked={fixQueryConfiguration} disabled={loading || queryReadonly}
              onChange={(event) => { queryEditor.markDirty(); return setFixQueryConfiguration(event.target.checked); }}>固定所选数据源的当前配置</Checkbox>
          </Form.Item>}
          <Typography.Paragraph type="secondary">
            {queryDataScope === 'TENANT'
              ? '租户数据 Query 配置数据集访问控制并审核发布后，可随数据集作为跨环境依赖。'
              : '平台级 Query 经审核发布后可作为跨环境元数据依赖。'}
          </Typography.Paragraph>
          </div>
          <div>
          <ExchangeCatalogFailure label="数据库类型" catalog={querySource} />
          {querySourceDetail && <Typography.Paragraph type="secondary">
            数据库：{databaseTypeLabel(querySourceDetail.databaseType)}；部门范围谓词：{departmentPredicate(querySourceDetail.databaseType)}
          </Typography.Paragraph>}
          <SqlEditor value={sql} dataScope={queryDataScope} disabled={loading || queryReadonly} onChange={value => { queryEditor.markDirty(); setSql(value); }} />
          {queryDataScope === 'TENANT' && <Card size="small" title="数据集访问控制" style={{ marginBottom: 16 }}>
            {queryDatabasePolicyContract ? (
              <Alert type="info" showIcon message="此 Query 使用数据库策略契约；新版本会沿用原契约" />
            ) : <Space direction="vertical" style={{ width: '100%' }}>
                <Alert type="info" showIcon message="SQL 必须显式保护所列每张表"
                  description="例如 f.tenant_id = :__tenantId AND :__allScope = true。受保护表必须实际出现在 SQL 中；发布时服务端会验证隔离条件。" />
                <Form.Item label="作用域资源码" extra="用于匹配当前用户的数据范围授权，例如 bi:dataset">
                  <Input aria-label="作用域资源码" value={querySecurityResourceCode} disabled={loading || queryReadonly}
                    onChange={(event) => { queryEditor.markDirty(); return setQuerySecurityResourceCode(event.target.value); }} />
                </Form.Item>
                <Form.Item label="执行权限码" extra="可选；执行 Query 时额外校验此权限">
                  <Input aria-label="执行权限码" value={queryRequiredPermission} disabled={loading || queryReadonly}
                    onChange={(event) => { queryEditor.markDirty(); return setQueryRequiredPermission(event.target.value); }} />
                </Form.Item>
                <Form.Item label="受保护表或视图" extra="每行一个 schema.table 或 schema.view，必须与 SQL 实际引用一致">
                  <Input.TextArea aria-label="受保护表或视图" rows={3} value={queryProtectedRelations} disabled={loading || queryReadonly}
                    onChange={(event) => { queryEditor.markDirty(); return setQueryProtectedRelations(event.target.value); }} />
                </Form.Item>
                <Form.Item label="支持的数据范围">
                  <Checkbox.Group options={['ALL', 'DEPARTMENT', 'SELF']}
                    value={querySupportedScopes} disabled={loading || queryReadonly}
                    onChange={(values) => { queryEditor.markDirty(); return setQuerySupportedScopes(values.map(String)); }} />
                </Form.Item>
            </Space>}
          </Card>}
          </div>
          <div>
          <Form.Item label="参数 Schema"><JsonObjectEditor ref={parameterEditor} value={parameterSchema} disabled={loading || queryReadonly} ariaLabelPrefix="参数 Schema" onEdit={() => queryEditor.markDirty()} onChange={value => { queryEditor.markDirty(); setParameterSchema(value); }} /></Form.Item>
          <Form.Item label="最大行数"><InputNumber aria-label="最大行数" min={1} precision={0} value={maxRows} disabled={loading || queryReadonly} onChange={value => { queryEditor.markDirty(); setMaxRows(value ?? 1); }} /></Form.Item>
          <Form.Item label="查询超时秒数"><InputNumber aria-label="查询超时秒数" min={1} precision={0} value={queryTimeoutSeconds} disabled={loading || queryReadonly} onChange={value => { queryEditor.markDirty(); setQueryTimeoutSeconds(value ?? 1); }} /></Form.Item>
          <Form.Item label="输出 Schema">
            <Space direction="vertical" size={8} style={{ width: '100%' }}>
              <Button disabled={loading || queryReadonly} onClick={() => void inferQueryOutputSchema()}>
                解析 SQL 并填充 Schema
              </Button>
              <OutputSchemaEditor
                columns={outputSchemaColumns}
                disabled={loading || queryReadonly}
                onChange={value => { queryEditor.markDirty(); setOutputSchemaColumns(value); }}
              />
            </Space>
          </Form.Item>
          </div>
        </ExchangeEditorSections>
        </Form>
        </AnalyticsEditorShell>
      </ExchangeEditorSurface>
    </Space>
  );
}

function EditorErrorAlert({ message: errorMessage, onRetry }: { message?: string; onRetry?: () => void }) {
  if (!errorMessage) {
    return null;
  }
  return (
    <Alert
      type="error"
      showIcon
      message={errorMessage}
      action={onRetry && <Button size="small" onClick={onRetry}>重试</Button>}
      style={{ marginBottom: 16 }}
    />
  );
}

function DataSourceVersionDetailSection({ title, detail, failed, testButtonLabel, loading, onTest }: {
  failed: boolean;
  title: string;
  detail?: ExchangeDataSourceVersionDetail;
  testButtonLabel: string;
  loading: boolean;
  onTest?: (versionId: string) => void;
}) {
  if (!detail) {
    return (
      <Card size="small" title={title}>
        <Typography.Text type="secondary">{failed ? '版本未能加载' : loading ? '正在读取版本…' : '暂无版本'}</Typography.Text>
      </Card>
    );
  }
  const tables = resourcePolicyList(detail.resourcePolicy.tables);
  const views = resourcePolicyList(detail.resourcePolicy.views);
  return (
    <Card
      size="small"
      title={(
        <Space wrap>
          <Typography.Text strong>{title}</Typography.Text>
          <Tag color={versionStatusColor(detail.status)}>{versionStatusLabel(detail.status)}</Tag>
        </Space>
      )}
      extra={(
        onTest && <Button size="small" disabled={loading} onClick={() => onTest(detail.versionId)}>
          {testButtonLabel}
        </Button>
      )}
    >
      <Space direction="vertical" size={12} style={{ width: '100%' }}>
        <Descriptions size="small" column={{ xs: 1, sm: 2 }}>
          <Descriptions.Item label="版本 ID">{detail.versionId}</Descriptions.Item>
          <Descriptions.Item label="版本号">{detail.versionNo}</Descriptions.Item>
          <Descriptions.Item label="数据库">{databaseTypeLabel(detail.databaseType)}</Descriptions.Item>
          <Descriptions.Item label="凭据来源">{credentialModeLabel(detail.credentialMode)}</Descriptions.Item>
          <Descriptions.Item label="租户隔离">{tenantIsolationModeLabel(detail.tenantIsolationMode)}</Descriptions.Item>
          <Descriptions.Item label="凭据状态">
            {detail.credentialsConfigured ? '已配置' : '未配置'}
          </Descriptions.Item>
          <Descriptions.Item label={detail.configRef ? '配置引用' : '连接信息'} span="filled">
            {detail.configRef ?? connectionSummary(detail.connectionConfig)}
          </Descriptions.Item>
        </Descriptions>
        <ResourcePolicyTags title="授权表" items={tables} />
        <ResourcePolicyTags title="授权视图" items={views} />
        {tables.length === 0 && views.length === 0 && (
          <Typography.Text type="secondary">未配置授权范围</Typography.Text>
        )}
      </Space>
    </Card>
  );
}

function ResourcePolicyTags({ title, items }: { title: string; items: string[] }) {
  if (items.length === 0) {
    return null;
  }
  return (
    <Space direction="vertical" size={4}>
      <Typography.Text type="secondary">{title}</Typography.Text>
      <Space wrap>
        {items.map((item) => <Tag key={item}>{item}</Tag>)}
      </Space>
    </Space>
  );
}

function outputSchemaColumnsFrom(version: ExchangeQueryVersionDetail): OutputSchemaColumn[] {
  if (version.outputSchema.length === 0) {
    return defaultOutputSchemaColumns();
  }
  return version.outputSchema.map((column) => {
    return {
      name: typeof column.name === 'string' ? column.name : '',
      type: outputSchemaTypeFrom(column.type),
      sensitive: column.sensitive === true
    };
  });
}

function outputSchemaColumnsFromInferred(columns: QueryOutputSchemaColumn[]): OutputSchemaColumn[] {
  return columns.map((column) => ({
    name: column.name,
    type: outputSchemaTypeFrom(column.type),
    sensitive: column.sensitive
  }));
}

function applyQueryVersionDetailState(
  version: ExchangeQueryVersionDetail,
  setSelectedDataSourceId: (value: string) => void,
  setSql: (value: string) => void,
  setQueryDataScope: (value: QueryDataScope) => void,
  setOutputSchemaColumns: (value: OutputSchemaColumn[]) => void,
  setParameterSchema: (value: Record<string, unknown>) => void,
  setMaxRows: (value: number) => void,
  setQueryTimeoutSeconds: (value: number) => void
) {
  setSelectedDataSourceId(version.dataSourceId);
  setSql(version.sql);
  setQueryDataScope(version.dataScope);
  setOutputSchemaColumns(outputSchemaColumnsFrom(version));
  setParameterSchema(version.parameterSchema);
  setMaxRows(version.maxRows);
  setQueryTimeoutSeconds(version.queryTimeoutSeconds);
}

function SqlEditor({ value, dataScope, disabled, onChange }: {
  value: string;
  dataScope: QueryDataScope;
  disabled: boolean;
  onChange: (value: string) => void;
}) {
  const tenantScoped = dataScope === 'TENANT';
  return (
    <Form.Item
      label="SQL"
      extra={tenantScoped
        ? '仅支持 SELECT；必须包含 :__tenantId 租户参数，提交前会做基础安全检查。'
        : '仅支持 SELECT；平台授权查询不要求 :__tenantId，但必须命中 Data Source 授权表/视图白名单。'}
    >
      <Input.TextArea
        aria-label="SQL 编辑器"
        value={value}
        disabled={disabled}
        rows={8}
        placeholder={tenantScoped
          ? 'select tenant_id, amount\nfrom public.order_fact\nwhere tenant_id = :__tenantId'
          : 'select user_id, user_name\nfrom public.sys_user'}
        style={{
          fontFamily: 'ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace'
        }}
        onChange={(event) => onChange(event.target.value)}
      />
    </Form.Item>
  );
}

function OutputSchemaEditor({ columns, disabled, onChange }: {
  columns: OutputSchemaColumn[];
  disabled: boolean;
  onChange: (columns: OutputSchemaColumn[]) => void;
}) {
  function updateColumn(index: number, patch: Partial<OutputSchemaColumn>) {
    onChange(columns.map((column, currentIndex) => currentIndex === index ? { ...column, ...patch } : column));
  }

  function removeColumn(index: number) {
    onChange(columns.filter((_, currentIndex) => currentIndex !== index));
  }

  return (
    <Space direction="vertical" size={8} style={{ width: '100%' }}>
      {columns.map((column, index) => (
        <Space key={index} align="start" wrap>
          <Input
            aria-label={`Schema 字段名 ${index + 1}`}
            value={column.name}
            disabled={disabled}
            placeholder="amount"
            onChange={(event) => updateColumn(index, { name: event.target.value })}
          />
          <Select showSearch optionFilterProp="label" style={{ width: 220, maxWidth: '100%' }} placeholder={`Schema 字段类型 ${index + 1}`} notFoundContent="暂无可用选项"
            aria-label={`Schema 字段类型 ${index + 1}`}
            value={column.type}
            disabled={disabled}
            onChange={(value: string) => updateColumn(index, { type: value as OutputSchemaType })}
          >
            {outputSchemaTypes.map((type) => (
              <Select.Option label={type} key={type} value={type}>{type}</Select.Option>
            ))}
          </Select>
          <Checkbox
            aria-label={`Schema 敏感字段 ${index + 1}`}
            checked={column.sensitive}
            disabled={disabled}
            onChange={(event) => updateColumn(index, { sensitive: event.target.checked })}
          >
            敏感字段
          </Checkbox>
          <Button
            danger
            disabled={disabled || columns.length <= 1}
            onClick={() => removeColumn(index)}
          >
            删除
          </Button>
        </Space>
      ))}
      <Button
        disabled={disabled}
        onClick={() => onChange([...columns, { name: '', type: 'STRING', sensitive: false }])}
      >
        新增 Schema 字段
      </Button>
    </Space>
  );
}

function validateQuerySql(value: string, dataScope: QueryDataScope): string {
  const normalized = value.trim();
  if (!normalized) {
    throw new Error('请输入 SQL');
  }
  if (!/^select\b/i.test(normalized)) {
    throw new Error('SQL 仅支持 SELECT 查询');
  }
  if (forbiddenSqlPattern.test(normalized)) {
    throw new Error('SQL 仅支持 SELECT 查询');
  }
  if (dataScope === 'TENANT' && !normalized.includes(':__tenantId')) {
    throw new Error('SQL 必须包含 :__tenantId 租户参数');
  }
  return normalized;
}

function validateOutputSchema(columns: OutputSchemaColumn[]): Array<Record<string, unknown>> {
  if (columns.length === 0) {
    throw new Error('输出 Schema 至少需要 1 个字段');
  }
  const names = new Set<string>();
  return columns.map((column) => {
    const name = column.name.trim();
    if (!name) {
      throw new Error('输出 Schema 字段名不能为空');
    }
    if (!schemaFieldNamePattern.test(name)) {
      throw new Error('输出 Schema 字段名只能包含字母、数字、下划线，且必须以字母或下划线开头');
    }
    const normalizedName = name.toLowerCase();
    if (names.has(normalizedName)) {
      throw new Error('输出 Schema 字段名不能重复');
    }
    names.add(normalizedName);
    if (!outputSchemaTypes.includes(column.type)) {
      throw new Error('输出 Schema 字段类型不支持');
    }
    return {
      name,
      type: schemaPayloadType(column.type),
      sensitive: column.sensitive
    };
  });
}

function outputSchemaTypeFrom(value: unknown): OutputSchemaType {
  if (typeof value !== 'string') {
    return 'STRING';
  }
  const normalized = value.toLowerCase();
  switch (normalized) {
    case 'string':
      return 'STRING';
    case 'integer':
      return 'INTEGER';
    case 'long':
      return 'LONG';
    case 'number':
    case 'decimal':
      return 'DECIMAL';
    case 'boolean':
      return 'BOOLEAN';
    case 'date':
      return 'DATE';
    case 'datetime':
      return 'DATETIME';
    default:
      return 'STRING';
  }
}

function schemaPayloadType(type: OutputSchemaType): string {
  switch (type) {
    case 'INTEGER':
    case 'LONG':
      return 'integer';
    case 'DECIMAL':
      return 'number';
    case 'STRING':
      return 'string';
    case 'BOOLEAN':
      return 'boolean';
    case 'DATE':
      return 'date';
    case 'DATETIME':
      return 'datetime';
    default:
      return 'string';
  }
}

function parseResourceList(value: string): string[] {
  const seen = new Set<string>();
  return value
    .split(/[\n,]+/)
    .map((item) => item.trim())
    .filter(Boolean)
    .filter((item) => {
      const key = item.toLowerCase();
      if (seen.has(key)) {
        return false;
      }
      seen.add(key);
      return true;
    });
}

function resourcePolicyList(value: unknown): string[] {
  if (!Array.isArray(value)) {
    return [];
  }
  const seen = new Set<string>();
  return value
    .map((item) => typeof item === 'string' ? item.trim() : '')
    .filter(Boolean)
    .filter((item) => {
      const key = item.toLowerCase();
      if (seen.has(key)) {
        return false;
      }
      seen.add(key);
      return true;
    });
}

function dataSourceScopeLabel(metadataScope: ExchangeDataSource['metadataScope']): string {
  if (metadataScope === 'APP') {
    return 'App 共享';
  }
  if (metadataScope === 'TENANT') {
    return '租户私有';
  }
  return metadataScope;
}

function dataSourceApproveActionLabel(dataSource: ExchangeDataSource): string {
  return dataSource.currentPublishedVersionId ? '审批待审核版本' : '审批发布首版';
}

function credentialModeLabel(mode: ExchangeDataSourceVersionDetail['credentialMode']): string {
  if (mode === 'CONFIG_REF') {
    return '服务端配置引用';
  }
  if (mode === 'ENCRYPTED_DB') {
    return '自定义连接';
  }
  return '通用凭据';
}

function tenantIsolationModeLabel(mode: ExchangeDataSourceVersionDetail['tenantIsolationMode']): string {
  if (mode === 'SQL_GUARD') {
    return 'SQL 安全校验';
  }
  if (mode === 'DATABASE_POLICY') {
    return '数据库策略';
  }
  return mode;
}

function textValue(value: unknown): string {
  if (typeof value === 'string') {
    return value;
  }
  if (typeof value === 'number' && Number.isFinite(value)) {
    return String(value);
  }
  return '';
}

function connectionSummary(connectionConfig: Record<string, unknown>): string {
  const host = textValue(connectionConfig.host);
  const port = textValue(connectionConfig.port);
  const database = textValue(connectionConfig.database);
  if (!host && !database) {
    return '连接参数已脱敏';
  }
  return [host, port, database].filter(Boolean).join(' / ');
}

function ExchangeEditorSurface({ inline, children, readStatus, ...props }: DrawerProps & {
  inline?: boolean;
  children: ReactNode;
  readStatus?: ReactNode;
}) {
  const content = readStatus ?? children;
  if (inline) return props.open ? <section className="exchange-workspace-surface" aria-label={typeof props.title === 'string' ? props.title : '数据交换配置'}>{content}</section> : null;
  return <Drawer {...props}>{content}</Drawer>;
}
function ExchangeEditorSections({ inline, titles, children }: { inline: boolean; titles: string[]; children: ReactNode }) {
  const id = useId();
  const [selected, setSelected] = useState('0');
  const screens = Grid.useBreakpoint();
  if (!inline) return <>{children}</>;
  return <div className="exchange-editor-layout">
    <Menu className="exchange-workspace-section-menu" aria-label="配置分区" mode={screens.md ? 'inline' : 'horizontal'} selectedKeys={[selected]} items={titles.map((label, index) => ({ key: String(index), label }))} onClick={({ key }) => setSelected(key)} />
    <div className="exchange-editor-sections">{Children.toArray(children).map((child, index) => <section className="exchange-workspace-section" id={`${id}-${index}`} key={index} hidden={selected !== String(index)} aria-label={titles[index]}>{child}</section>)}</div>
  </div>;
}
