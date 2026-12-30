import { choiceGroupLabel } from '../../../shared/design/choiceGroupLabel';
import { maxInt32 } from '../../../shared/utils/int32';
import { ResponsiveTable } from '../../../shared/ui/DataTableShell/ResponsiveTable';
import { ConsoleTabs } from '../../../shared/design/ConsoleTabs';
import { findWorkspaceQuery, loadEditorQueryVersion, QueryStatusUnknown, requireQueryVersion, transitionEditorQuery } from './exchangeWorkspaceQueryLookup';
import { versionStatusColor, versionStatusLabel } from './exchangeVersionPresentation';
import { CredentialSelect } from '../../credentials/CredentialSelect';
import {
  configRefDataSourcePayload, DataSourceFieldError, defaultDataSourceResourcePolicy, invalidResourceField,
  managedDataSourcePayload,
  updateDataSourceResourcePolicy, type DataSourceFormValues
} from './dataSourceAuthoring';
import { databaseDefaults, databaseTypeLabel, databaseTypeOptions, departmentPredicate, tlsModes } from './databaseTypes';
import { focusDrawerResult } from '../../../shared/utils/overlayFocus';
import { isMutationRejected } from '../../../shared/api/mutationOutcome';
import {
  defaultParameterSchema, outputSchemaColumnsFromInferred, outputSchemaTypes, QueryFieldError, queryFields,
  querySecurityContract, validateOutputSchema, validateQueryLimits, validateQuerySql, type QueryFields
} from './queryAuthoring';
import { JsonEntryError } from '../../../shared/ui/JsonEditor/jsonObjectEditorModel';
import { useEditorInteraction } from '../../../shared/hooks/useEditorInteraction';
import { useOverlayFocusRestore } from '../../../shared/hooks/useOverlayFocusRestore';
import { useSubmissionLock } from '../../../shared/hooks/useSubmissionLock';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { useFeedback } from '../../../shared/design/useFeedback';
import { MetadataVersionsAction } from '../../metadata-change/MetadataVersionsAction';
import { ExchangeTemplatesPanel } from './ExchangeTemplatesPanel';
import { ExchangeCatalogFailure, useExchangeCatalog, useExchangeListRecovery } from './ExchangeCatalog';
import { ExchangeDataSourcePicker } from './ExchangeDataSourcePicker';
import { ExchangeJobsPanel } from './ExchangeJobsPanel';
import { exchangeMetadataScope } from '../../../shared/api/exchangeTemplateApi';
import { Alert, Button, Card, Checkbox, Radio, Descriptions, Form, Input, Space, Tag, Typography, Select, InputNumber } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { Children, useCallback, useEffect, useId, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import type { DrawerProps } from 'antd';
import { DetailDrawer as Drawer } from '../../../shared/design/DetailDrawer';
import { ManagementWorkspace, WorkspaceSectionMenu } from '../../../shared/design/ManagementWorkspace';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../../shared/hooks/useDraftNavigationGuard';
import type { JsonObjectEditorHandle } from '../../../shared/ui/JsonEditor/JsonObjectEditor';
import { JsonObjectEditor } from '../../../shared/ui/JsonEditor/JsonObjectEditor';
import type { ExchangeWorkspaceOwner } from './ExchangeResourceWorkspace';
import { exchangeListEntry, listPage, useExchangeWorkspaceNavigation } from './ExchangeWorkspaceNavigation';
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
  QueryDataScope
} from '../../../shared/api/dataExchangeApi';
import {
  approveDataSourceVersion,
  captureDataSourceConfigRevision,
  createCurrentAppDataSourceVersion,
  createExchangeDataSource,
  createExchangeDataSourceVersion,
  createExchangeQuery,
  createExchangeQueryVersion,
  getExchangeDataSourceVersion,
  getExchangeDataSource,
  grantDataSourceToCurrentTenant,
  inferExchangeQueryOutputSchema,
  listDataSourceConfigRefs,
  listExchangeDataSources,
  listExchangeQueries,
  listExchangeQueriesForManagement,
  submitDataSourceVersion,
  testDataSourceVersion
} from '../../../shared/api/dataExchangeApi';

const currentDataSourceCode = 'CURRENT_APP_DB';
const currentDataSourceConfigRef = 'saasforge.data-exchange.sources.current';
type DataSourceCreateMode = 'CONNECTION' | 'CONFIG_REF';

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
  const configureVersion = useRef<HTMLButtonElement>(null);
  // The workspace unmounts its action while the inline editor is open.
  useOverlayFocusRestore(workspace?.kind === 'source' && dataSourceEditorOpen, undefined, () => configureVersion.current);
  const [editingDataSource, setEditingDataSource] = useState<ExchangeDataSource>();
  const [editingDataSourceVersion, setEditingDataSourceVersion] = useState<ExchangeDataSourceVersionDetail>();
  const [editedDataSourcePolicyFields, setEditedDataSourcePolicyFields] = useState<Partial<Record<'tables' | 'views' | 'functions', boolean>>>({});
  const [dataSourceCreateMode, setDataSourceCreateMode] = useState<DataSourceCreateMode>('CONNECTION');
  const [customIsolationMode, setCustomIsolationMode] = useState<'SQL_GUARD' | 'DATABASE_POLICY'>('SQL_GUARD');
  const [customDatabaseType, setCustomDatabaseType] = useState<ExchangeDatabaseType>('POSTGRESQL');
  const [sourceReadError, setSourceReadError] = useState<{ message: string; pendingVersionId?: string }>();
  const [queryRead, setQueryRead] = useState<{ error?: string; versionId?: string }>();
  const [sourceForm] = Form.useForm<DataSourceFormValues>();
  const [sourceSection, setSourceSection] = useState('0');
  const [dataSourceDetailOpen, setDataSourceDetailOpen] = useState(false);
  const [dataSourceDetailSource, setDataSourceDetailSource] = useState<ExchangeDataSource>();
  const [dataSourceDetail, setDataSourceDetail] = useState<{
    current?: ExchangeDataSourceVersionDetail;
    pending?: ExchangeDataSourceVersionDetail;
  }>({});
  const [dataSourceNotice, setDataSourceNotice] = useState<{
    type: 'success' | 'error';
    message: string;
    sourceId?: string;
  }>();
  const sourceFeedback = useRef<HTMLDivElement>(null);
  const sourceTrigger = useRef<HTMLElement>();
  useEffect(() => {
    if (dataSourceNotice) focusDrawerResult(sourceFeedback.current, sourceTrigger.current);
  }, [dataSourceNotice]);

  function beginSourceAction() {
    sourceTrigger.current = document.activeElement instanceof HTMLElement ? document.activeElement : undefined;
    setError(undefined);
    setDataSourceNotice(undefined);
    setLoading(true);
  }

  function sourceResult(sourceId?: string) {
    if (!dataSourceNotice || dataSourceNotice.sourceId !== sourceId) return null;
    return <div ref={sourceFeedback} role={dataSourceNotice.type === 'error' ? 'alert' : 'status'} tabIndex={-1}>
      <Typography.Text type={dataSourceNotice.type === 'error' ? 'danger' : 'success'}>{dataSourceNotice.message}</Typography.Text>
    </div>;
  }
  const [queryEditorOpen, setQueryEditorOpen] = useState(false);
  const [editingQuery, setEditingQuery] = useState<ExchangeQuery>();
  const [queryLoadedVersion, setQueryLoadedVersion] = useState<ExchangeQueryVersion>();
  const [queryVersionToPin, setQueryVersionToPin] = useState<string>();
  const [queryForm] = Form.useForm<QueryFields>();
  const invalidQueryField = useRef<QueryFieldError['field']>();
  const [queryInitial, setQueryInitial] = useState(() => queryFields(''));
  const [querySection, setQuerySection] = useState('0');
  const queryDataScope = Form.useWatch('dataScope', queryForm) ?? queryInitial.dataScope;
  const selectedDataSourceId = Form.useWatch('dataSourceId', queryForm);
  const [fixQueryConfiguration, setFixQueryConfiguration] = useState(false);
  const [parameterSchema, setParameterSchema] = useState<Record<string, unknown>>(defaultParameterSchema);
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
  const sourceList = useExchangeListRecovery(sourceCatalog);
  const queryList = useExchangeListRecovery(queryCatalog);
  const changeListPage = useCallback((tab: 'queries' | 'data-sources', page: number) => {
    if (workspaceNavigation) workspaceNavigation.updateList({ tab, [tab === 'queries' ? 'queryPage' : 'sourcePage']: page });
    else if (tab === 'queries') setQueryPageNo(page);
    else setSourcePageNo(page);
  }, [workspaceNavigation]);
  useEffect(() => {
    // The query editor also reads data sources in the background. Only the visible list owns navigation.
    if (workspace || (activeTab !== 'queries' && activeTab !== 'data-sources')) return;
    const page = activeTab === 'queries' ? queryCatalog.data : sourceCatalog.data;
    const requestedPage = activeTab === 'queries' ? queryPageNo : sourcePageNo;
    if (!page || page.pageNo !== requestedPage || page.items.length) return;
    const last = Math.max(1, page.totalPages);
    if (requestedPage > last) changeListPage(activeTab, last);
  }, [activeTab, changeListPage, queryCatalog.data, queryPageNo, sourceCatalog.data, sourcePageNo, workspace]);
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
  const matchingConfigRefs = dataSourceConfigRefs.filter(item => item.databaseType === customDatabaseType);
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
        message.success('当前系统数据源已授权当前租户');
      } else {
        const version = await createCurrentAppDataSourceVersion(source.id);
        if (!isCurrent()) return;
        const submitted = await submitDataSourceVersion(version.versionId);
        if (!isCurrent()) return;
        markDataSourcePendingReview(source.id, submitted);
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

  function openDataSourceEditor(dataSource?: ExchangeDataSource) {
    setError(undefined);
    setEditingDataSource(dataSource);
    setEditingDataSourceVersion(undefined);
    setEditedDataSourcePolicyFields({});
    setDataSourceCreateMode(dataSource?.dataSourceCode === currentDataSourceCode ? 'CONFIG_REF' : 'CONNECTION');
    setCustomDatabaseType('POSTGRESQL');
    setCustomIsolationMode('SQL_GUARD');
    setSourceSection('0');
    sourceForm.setFieldsValue({
      code: dataSource?.dataSourceCode ?? '',
      configRef: dataSourceConfigRefs.find(item => item.current)?.configRef
        ?? dataSourceConfigRefs[0]?.configRef ?? currentDataSourceConfigRef,
      ...databaseDefaults('POSTGRESQL'),
      host: '', database: '', credentialId: undefined,
      tables: '', views: '', functions: ''
    });
    setDataSourceEditorOpen(true);
  }

  async function openDataSourcePublisher(dataSource: ExchangeDataSource) {
    const isCurrent = requests.begin('openDataSourcePublisher');
    openDataSourceEditor(dataSource);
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

  function changeSourceFields(changes: Partial<DataSourceFormValues>) {
    markSourceConfigurationDirty();
    for (const field of Object.keys(changes) as (keyof DataSourceFormValues)[]) {
      if (sourceForm.getFieldError(field).length) sourceForm.setFields([{ name: field, errors: [] }]);
      if (field === 'tables' || field === 'views' || field === 'functions') {
        setEditedDataSourcePolicyFields(current => ({ ...current, [field]: true }));
      }
    }
    if (changes.sslMode && customDatabaseType === 'CLICKHOUSE'
      && ['8123', '8443'].includes(sourceForm.getFieldValue('port'))) {
      sourceForm.setFieldValue('port', changes.sslMode === 'DISABLE' ? '8123' : '8443');
    }
  }

  function reportSourceField(field: keyof DataSourceFormValues, message: string) {
    setSourceSection(field === 'functions' ? '2' : ['code', 'tables', 'views'].includes(field) ? '1' : '3');
    sourceEditor.reportFieldError(sourceForm, field, message);
  }

  function changeDatabaseType(next: ExchangeDatabaseType) {
    markSourceConfigurationDirty();
    const defaults = databaseDefaults(next);
    const previous = databaseDefaults(customDatabaseType);
    setCustomDatabaseType(next);
    if (next !== 'POSTGRESQL') setCustomIsolationMode('SQL_GUARD');
    const port = sourceForm.getFieldValue('port');
    if (port === previous.port || (customDatabaseType === 'CLICKHOUSE' && port === '8123')) {
      sourceForm.setFieldValue('port', defaults.port);
    }
    const reference = dataSourceConfigRefs.find(item => item.databaseType === next);
    if (!reference) setDataSourceCreateMode('CONNECTION');
    sourceForm.setFieldsValue({ sslMode: defaults.sslMode, configRef: reference?.configRef ?? '' });
  }

  function applyDataSourceVersionDetailToEditor(version: ExchangeDataSourceVersionDetail) {
    setEditingDataSourceVersion(version);
    setEditedDataSourcePolicyFields({});
    setCustomDatabaseType(version.databaseType);
    setCustomIsolationMode(version.tenantIsolationMode);
    const policy = version.resourcePolicy;
    const defaults = databaseDefaults(version.databaseType);
    const configured = version.credentialMode === 'CONFIG_REF';
    setDataSourceCreateMode(configured ? 'CONFIG_REF' : 'CONNECTION');
    const connection = configured ? {} : version.connectionConfig;
    sourceForm.setFieldsValue({
      tables: resourcePolicyList(policy.tables).join('\n'),
      views: resourcePolicyList(policy.views).join('\n'),
      functions: resourcePolicyList(policy.functions).join('\n'),
      configRef: configured ? version.configRef ?? ''
        : dataSourceConfigRefs.find(item => item.databaseType === version.databaseType && item.current)?.configRef
          ?? dataSourceConfigRefs.find(item => item.databaseType === version.databaseType)?.configRef
          ?? (version.databaseType === 'POSTGRESQL' ? currentDataSourceConfigRef : ''),
      host: textValue(connection.host),
      port: textValue(connection.port) || defaults.port,
      database: textValue(connection.database),
      sslMode: textValue(connection.sslMode) || defaults.sslMode,
      credentialId: undefined
    });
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
    setDataSourceNotice(undefined);
    setSourceReadError(undefined);
    setDataSourceDetailSource(undefined);
  }

  async function testDataSourceConnection(versionId: string, label: string) {
    const isCurrent = requests.begin('testDataSourceConnection');
    beginSourceAction();
    try {
      const result = await testDataSourceVersion(versionId);
      if (!isCurrent()) return;
      if (result.versionId !== versionId) throw new Error('连接测试版本与请求不一致');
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
    const fields = sourceForm.getFieldsValue();
    const dataSourceCode = fields.code.trim();
    if (!dataSourceCode) {
      reportSourceField('code', '请输入 Data Source 编码');
      return;
    }
    if (configurationBlocked) return;
    if (dataSourceCreateMode === 'CONFIG_REF'
      && !matchingConfigRefs.some(item => item.configRef === fields.configRef)) {
      reportSourceField('configRef', '请选择服务端配置引用');
      return;
    }
    if (!sourcePolicyReady) {
      setError('原数据源版本配置尚未加载，不能提交替换配置，请重新打开编辑器。');
      return;
    }
    setLoading(true);
    setError(undefined);
    try {
      const tables = parseResourceList(fields.tables);
      const views = parseResourceList(fields.views);
      const functions = parseResourceList(fields.functions);
      const resourcePolicy = editingDataSourceVersion
        ? updateDataSourceResourcePolicy(editingDataSourceVersion.resourcePolicy, {
          tables: editedDataSourcePolicyFields.tables ? tables : undefined,
          views: editedDataSourcePolicyFields.views ? views : undefined,
          functions: editedDataSourcePolicyFields.functions ? functions : undefined
        })
        : defaultDataSourceResourcePolicy(tables, views, functions);
      const invalid = invalidResourceField(resourcePolicy, customDatabaseType);
      if (invalid) throw invalid;
      const versionPayload = dataSourceCreateMode === 'CONFIG_REF'
        ? configRefDataSourcePayload(fields.configRef, resourcePolicy, customDatabaseType, customIsolationMode)
        : managedDataSourcePayload(fields.host, fields.port, fields.database, fields.sslMode, fields.credentialId, resourcePolicy, customDatabaseType, customIsolationMode);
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
      sourceEditor.markClean();
      closeDataSourceEditor();
      if (workspace?.kind === 'source') {
        const refreshed = await getExchangeDataSource(source.id);
        if (!isCurrent()) return;
        if (!sameSource(source, refreshed)) throw new Error('数据源归属已变化，请返回列表重新打开');
        setWorkspaceSource(refreshed);
        await openDataSourceDetail(refreshed, submittedPendingVersionId);
      }
      message.success(!editingDataSource && publishedVersionId
        ? '自定义数据源已授权当前租户'
        : '数据源版本已提交审核，请使用其他具备发布权限的账号审批发布');
      await refreshSources();
    } catch (caught) {
      if (!isCurrent()) return;
      if (caught instanceof DataSourceFieldError) reportSourceField(caught.field, caught.message);
      else setError(caught instanceof Error ? caught.message : '自定义数据源创建失败');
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
      const sourceId = dataSource.id;
      beginSourceAction();
      try {
        let refreshed: ExchangeDataSource | undefined;
        try {
          const result = await approveDataSourceVersion(pendingVersionId);
          if (result.resourceId !== sourceId || result.versionId !== pendingVersionId || result.status !== 'PUBLISHED') {
            throw new Error('审批结果与请求的版本不一致');
          }
        } catch (caught) {
          if (!isCurrent() || isMutationRejected(caught)) throw caught;
          // A lost receipt must never replay the approval or authorize a different source.
          refreshed = await getExchangeDataSource(sourceId);
          if (!sameSource(dataSource, refreshed) || refreshed.currentPublishedVersionId !== pendingVersionId) throw caught;
        }
        if (!isCurrent()) return;
        setPendingDataSourceVersionIds(current => {
          const next = { ...current };
          delete next[sourceId];
          return next;
        });
        let grantError: string | undefined;
        const grant = canGrantSources && dataSource.metadataScope === 'APP';
        if (grant) {
          try {
            await grantDataSourceToCurrentTenant(sourceId);
          } catch (caught) {
            grantError = '已审批发布，当前租户授权未确认。请单独重试授权。' + (caught instanceof Error ? caught.message : '');
          }
        }
        if (!isCurrent()) return;
        if (workspace?.kind === 'source') {
          refreshed ??= await getExchangeDataSource(sourceId);
          if (!isCurrent()) return;
          if (!sameSource(dataSource, refreshed)) throw new Error('数据源归属已变化，请返回列表重新打开');
          setWorkspaceSource(refreshed);
          await openDataSourceDetail(refreshed);
        } else {
          await refreshSources();
        }
        if (isCurrent()) setDataSourceNotice({
          sourceId, type: grantError ? 'error' : 'success',
          message: grantError ?? (grant ? '已审批发布，当前租户已获授权' : '已审批发布')
        });
      } catch (caught) {
        if (isCurrent()) setDataSourceNotice({
          sourceId, type: 'error', message: caught instanceof Error ? caught.message : 'Data Source 审批发布失败'
        });
      } finally {
        if (isCurrent()) setLoading(false);
      }
    });
  }

  async function grantPublishedDataSource(dataSource: ExchangeDataSource) {
    return grantPublishedDataSourceLock.run(async () => {
      const isCurrent = requests.begin('grantSource');
      beginSourceAction();
      try {
        await grantDataSourceToCurrentTenant(dataSource.id);
        if (isCurrent()) setDataSourceNotice({
          sourceId: dataSource.id, type: 'success', message: '数据源已授权当前租户，可返回数据集选择已发布 Query'
        });
      } catch (caught) {
        if (isCurrent()) setDataSourceNotice({
          sourceId: dataSource.id, type: 'error', message: caught instanceof Error ? caught.message : '数据源授权失败'
        });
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
    resetQueryFields('', sourceOptions.find(source => source.metadataScope === 'APP' && source.enabled && source.currentPublishedVersionId)?.id);
    setQueryEditorOpen(true);
  }

  async function openEditQueryEditor(query: ExchangeQuery, versionId = workspace?.versionId) {
    const isCurrent = requests.begin('openEditQueryEditor');
    setError(undefined);
    setEditingQuery(query);
    setQueryRead({});
    setQueryLoadedVersion(undefined);
    resetQueryFields(query.queryCode);
    setQueryEditorOpen(true);
    setLoading(true);
    try {
      const version = await loadEditorQueryVersion(query, versionId, canManageQueries, isCurrent);
      if (!isCurrent()) return;
      if (!version) {
        setQueryRead(undefined);
        setError(`Query ${query.queryCode} 尚无可编辑或待审核版本。`);
        return;
      }
      if (canReadSources && !sourceOptions.some(source => source.id === version.dataSourceId)) {
        const source = await getExchangeDataSource(version.dataSourceId);
        if (!isCurrent()) return;
        if (source.id !== version.dataSourceId) throw new Error('查询数据源归属不一致');
        setAdditionalSources(previous => [...previous.filter(item => item.id !== source.id), source]);
      }
      setQueryInitial(queryFields(query.queryCode, undefined, version));
      setParameterSchema(version.parameterSchema);
      if (version.securityScopeContract?.enforcementMode === 'DATABASE_POLICY') {
        setQueryDatabasePolicyContract(version.securityScopeContract);
      }
      setQueryLoadedVersion(version);
      setQueryRead(undefined);
    } catch (caught) {
      if (!isCurrent()) return;
      setQueryRead({ versionId, error: caught instanceof Error && caught.message ? caught.message : '查询版本加载失败' });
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
    setFixQueryConfiguration(false);
  }

  function resetQueryFields(code: string, sourceId?: string) {
    invalidQueryField.current = undefined;
    setQueryInitial(queryFields(code, sourceId));
    setQuerySection('0');
    setFixQueryConfiguration(false);
    setParameterSchema(defaultParameterSchema());
    setQueryDatabasePolicyContract(undefined);
  }

  function clearQueryIssue() {
    const field = invalidQueryField.current;
    if (field) {
      queryForm.setFields([{ name: field, errors: [] }]);
      invalidQueryField.current = undefined;
    }
  }

  function editQueryFields() {
    queryEditor.markDirty();
    setError(undefined);
    clearQueryIssue();
  }

  function reportQueryError(caught: unknown, fallback: string) {
    clearQueryIssue();
    if (caught instanceof QueryStatusUnknown) {
      setQueryRead({ error: caught.message, versionId: caught.versionId });
    } else if (caught instanceof QueryFieldError) {
      invalidQueryField.current = caught.field;
      setQuerySection(caught.section);
      queryEditor.reportFieldError(queryForm, caught.field, caught.message);
    } else if (caught instanceof JsonEntryError) {
      // JsonObjectEditor owns the error and focuses the exact nested entry when enabled.
      setQuerySection('2');
    } else {
      setError(caught instanceof Error ? caught.message : fallback);
    }
  }

  function querySourceVersion(): string {
    const selected = sourceOptions.find(item => item.id === queryForm.getFieldValue('dataSourceId'));
    if (!selected) throw new QueryFieldError('dataSourceId', '请选择 Data Source');
    if (editingQuery?.metadataScope !== 'TENANT' && selected.metadataScope !== 'APP') {
      throw new QueryFieldError('dataSourceId', 'App 共享查询只能使用 App 数据源');
    }
    if (!selected.enabled || !selected.currentPublishedVersionId) {
      throw new QueryFieldError('dataSourceId', '请选择已发布并启用的数据源');
    }
    return selected.currentPublishedVersionId;
  }

  async function saveQueryDraft() {
    return saveQueryDraftLock.run(async () => {
    const isCurrent = requests.begin('saveQuery');
    setLoading(true);
    setError(undefined);
    try {
      const version = await persistQueryDraft(isCurrent);
      if (!isCurrent()) return;
      if (workspace?.kind === 'query') setQueryVersionToPin(version.versionId);
      message.success('Query 草稿已保存');
    } catch (caught) {
      if (!isCurrent()) return;
      reportQueryError(caught, 'Query 草稿保存失败');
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
      const version = queryLoadedVersion?.status === 'DRAFT' && !queryDirty ? queryLoadedVersion : await persistQueryDraft(isCurrent);
      if (!isCurrent()) return;
      const submitted = await transitionEditorQuery(version, 'PENDING_REVIEW', isCurrent);
      if (!isCurrent()) return;
      setQueryLoadedVersion(submitted);
      if (workspace?.kind === 'query') setQueryVersionToPin(submitted.versionId);
      queryEditor.markClean();
      message.success('Query 已提交审核，需由具备发布权限且非创建/编辑/提交人的用户审批发布');
    } catch (caught) {
      if (!isCurrent()) return;
      reportQueryError(caught, 'Query 提交审核失败');
    } finally {
      if (isCurrent()) setLoading(false);
    }

    });
  }

  async function approveSubmittedQuery() {
    return approveSubmittedQueryLock.run(async () => {
    const isCurrent = requests.begin('approveQuery');
    if (!queryLoadedVersion || queryLoadedVersion.status !== 'PENDING_REVIEW') {
      setError('请先提交 Query 审核');
      return;
    }
    setLoading(true);
    setError(undefined);
    try {
      const published = await transitionEditorQuery(queryLoadedVersion, 'PUBLISHED', isCurrent);
      if (!isCurrent()) return;
      setQueryLoadedVersion(published);
      message.success('Query 已发布');
      queryEditor.markClean();
      if (workspace?.kind === 'query') {
        const search = new URLSearchParams({ code: workspace.resource.queryCode, scope: workspace.resource.metadataScope });
        const refreshed = await findWorkspaceQuery(workspace.resource.id, canManageQueries, search.toString(), isCurrent);
        if (!isCurrent()) return;
        if (refreshed.metadataScope !== workspace.resource.metadataScope) throw new Error('查询发布后归属已变化，请返回列表重新打开');
        await openEditQueryEditor(refreshed);
      } else {
        // Keep the row mounted so the drawer can restore focus to its original edit button.
        await queryCatalog.retry(true);
        if (isCurrent()) closeQueryEditor();
      }
    } catch (caught) {
      if (!isCurrent()) return;
      reportQueryError(caught, 'Query 审批发布失败');
    } finally {
      if (isCurrent()) setLoading(false);
    }

    });
  }

  async function inferQueryOutputSchema() {
    const isCurrent = requests.begin('inferQuerySchema');
    setLoading(true);
    setError(undefined);
    try {
      const selectedDataSourceVersionId = querySourceVersion();
      const normalizedSql = validateQuerySql(queryForm.getFieldValue('sql'), queryDataScope);
      const columns = await inferExchangeQueryOutputSchema({
        dataSourceVersionId: selectedDataSourceVersionId,
        dataScope: queryDataScope,
        sql: normalizedSql
      });
      if (!isCurrent()) return;
      if (columns.length === 0) {
        throw new QueryFieldError('sql', 'SQL 未解析出输出字段');
      }
      editQueryFields();
      queryForm.setFieldValue('outputSchema', outputSchemaColumnsFromInferred(columns));
      message.success('已根据 SQL 输出元数据填充 Schema');
    } catch (caught) {
      if (!isCurrent()) return;
      reportQueryError(caught, 'SQL Schema 解析失败');
    } finally {
      if (isCurrent()) setLoading(false);
    }
  }

  async function persistQueryDraft(isCurrent: () => boolean = () => true): Promise<ExchangeQueryVersion> {
    const requireOwner = () => { if (!isCurrent()) throw new Error('编辑上下文已变化'); };
    requireOwner();
    const fields = queryForm.getFieldsValue();
    const normalizedQueryCode = fields.code.trim();
    if (!normalizedQueryCode) throw new QueryFieldError('code', '请输入 Query 编码');
    const selectedDataSourceVersionId = querySourceVersion();
    const normalizedSql = validateQuerySql(fields.sql, fields.dataScope);
    const securityScopeContract = querySecurityContract(fields, queryDatabasePolicyContract);
    validateQueryLimits(fields);
    const parsedOutputSchema = validateOutputSchema(fields.outputSchema);
    const parsedParameterSchema = parameterEditor.current?.validate() ?? parameterSchema;
    const query = editingQuery ?? await createExchangeQuery({
      queryCode: normalizedQueryCode,
      metadataScope: 'APP'
    });
    requireOwner();
    if (!editingQuery) {
      setEditingQuery(query);
      void queryCatalog.retry();
    }
    const configRevisionId = fixQueryConfiguration
      ? (await captureDataSourceConfigRevision(selectedDataSourceVersionId)).revisionId : undefined;
    requireOwner();
    const version = await createExchangeQueryVersion(query.id, {
      configRevisionId,
      sql: normalizedSql,
      dataScope: fields.dataScope,
      dataSourceVersionId: selectedDataSourceVersionId,
      parameterSchema: parsedParameterSchema,
      outputSchema: parsedOutputSchema,
      maxRows: fields.maxRows,
      queryTimeoutSeconds: fields.queryTimeoutSeconds,
      securityScopeContract
    });
    requireOwner();
    requireQueryVersion(version, query.id, undefined, 'DRAFT');
    // Submission is a second operation. Retain the saved version if only that step fails.
    setQueryLoadedVersion(version);
    queryEditor.markClean();
    return version;
  }

  const dataSourceColumns: ColumnsType<ExchangeDataSource> = [
    { title: '工作区', key: 'open', render: (_, item) => workspaceNavigation && <Button {...exchangeListEntry('source', item)} onClick={() => workspaceNavigation.open('source', item)}>打开工作区</Button> },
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
        ? <Tag color="green">{`已发布版本 ID ${item.currentPublishedVersionId}`}</Tag>
        : <Typography.Text type="secondary">未发布</Typography.Text>
    },
    {
      title: '待审核版本',
      key: 'pendingReviewVersionId',
      render: (_, item) => {
        const pendingVersionId = item.pendingReviewVersionId ?? pendingDataSourceVersionIds[item.id];
        return pendingVersionId
          ? <Tag color="gold">{`待审核新版本 ID ${pendingVersionId}`}</Tag>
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
                {...exchangeListEntry('source', item, 'detail')}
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
                  {...exchangeListEntry('source', item, 'edit')}
                  aria-label={`编辑配置 ${item.dataSourceCode}`}
                  disabled={loading || !canCreateSources}
                  onClick={() => void openDataSourcePublisher(item)}
                >
                  编辑配置
                </Button>
              </>
            ) : !pendingVersionId && (
              <Button
                {...exchangeListEntry('source', item, 'edit')}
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
            {sourceResult(item.id)}
          </Space>
        );
      }
    }
  ];

  const queryColumns: ColumnsType<ExchangeQuery> = [
    { title: '工作区', key: 'open', render: (_, item) => workspaceNavigation && <Button {...exchangeListEntry('query', item)} aria-label={`打开查询工作区 ${item.queryCode}`} onClick={() => workspaceNavigation.open('query', item)}>打开查询工作区</Button> },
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
        ? <Tag color="green">{`已发布版本 ID ${item.currentPublishedVersionId}`}</Tag>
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
          {...exchangeListEntry('query', item, 'edit')}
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
  const queryInteraction = useEditorInteraction({ open: queryEditorOpen, identity: editingQuery?.id, busy: loading, isDirty: () => queryDirty, onClose: closeQueryEditor });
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
  const queryReadonly = !canCreateQueries || queryLoadedVersion?.status === 'PENDING_REVIEW';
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
          {workspaceSource && canCreateSources && !dataSourceEditorOpen && <Button ref={configureVersion} disabled={loading} onClick={() => void openDataSourcePublisher(workspaceSource)}>配置新版本</Button>}
          {dataSourceDetail.current?.status === 'DRAFT' && canSubmitSources && <Button disabled={loading || dataSourceEditorOpen} onClick={() => void submitExistingSourceDraft(dataSourceDetail.current!)}>提交当前草稿审核</Button>}
          {workspaceSource?.pendingReviewVersionId && canApproveSources && approvalVersionId && exactVersionPending && (
            <Button disabled={loading || dataSourceEditorOpen} onClick={() => void approvePendingDataSource(workspaceSource, approvalVersionId)}>
              {workspace?.versionId ? '审批发布指定版本' : '审批发布数据源'}
            </Button>
          )}
          {workspaceSource?.currentPublishedVersionId && workspaceSource.metadataScope === 'APP' && canGrantSources && <Button disabled={loading || dataSourceEditorOpen} onClick={() => void grantPublishedDataSource(workspaceSource)}>授权当前租户</Button>}
          {workspaceSource && sourceResult(workspaceSource.id)}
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
            {(allowed) => <Button type="primary" disabled={!allowed || loading} onClick={() => openDataSourceEditor()}>新增数据源</Button>}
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
              <Card {...queryList.region} size="small" role="region" aria-label="Query">
                <ExchangeCatalogFailure label="数据源列表" catalog={sourceCatalog} />
                {queryCatalog.error ? <ExchangeCatalogFailure label="查询列表" catalog={queryList.failure} /> : <ResponsiveTable recordLayout={{ title: 'query', status: 'enabled', actions: ['open', 'history', 'action'] }} size="small"
                  rowKey="id"
                  columns={queryColumns}
                  dataSource={queries}
                  loading={queryCatalog.loading}
                  pagination={{ current: queryPageNo, pageSize: 20, total: queryCatalog.data?.total ?? 0, showSizeChanger: false,
                    showTotal: total => `共 ${total} 条`, onChange: page => changeListPage('queries', page) }}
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
                {...sourceList.region}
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
                <ExchangeCatalogFailure label="默认数据源" catalog={defaultSourceCatalog} />
                <ExchangeCatalogFailure label="配置引用" catalog={configurationCatalog} />
                {sourceCatalog.error ? <ExchangeCatalogFailure label="数据源列表" catalog={sourceList.failure} /> : <ResponsiveTable recordLayout={{ title: 'dataSource', status: 'enabled', actions: ['open', 'history', 'action'] }} size="small"
                  rowKey="id"
                  columns={dataSourceColumns}
                  dataSource={dataSources}
                  loading={sourceCatalog.loading}
                  pagination={{ current: sourcePageNo, pageSize: 20, total: sourceCatalog.data?.total ?? 0, showSizeChanger: false,
                    showTotal: total => `共 ${total} 条`, onChange: page => changeListPage('data-sources', page) }}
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
            {!workspace && editingDataSource && workspaceNavigation && <Button disabled={loading} onClick={() => { const open = () => workspaceNavigation.open('source', editingDataSource, undefined, 'edit'); if (navigation.hasRouter) open(); else void sourceEditor.discard(open); }}>打开完整工作区</Button>}
            <Button type="primary" loading={loading} disabled={loading || configurationBlocked || !sourcePolicyReady || !canSubmitSources || !canCreateSources}
              onClick={() => void createCustomDataSource()}>
              {editingDataSource ? '提交审核数据源' : '创建并提交审核数据源'}
            </Button>
          </>}>
        <Typography.Paragraph type="secondary">
          目标环境的连接配置需在目标服务单独维护
        </Typography.Paragraph>
        <Form form={sourceForm} name="exchange-source" onValuesChange={changeSourceFields}
          scrollToFirstError={{ focus: true }} layout="vertical" disabled={Boolean(workspace) && !canCreateSources}>
          <ExchangeEditorSections inline={Boolean(workspace)} section={sourceSection} onSelect={setSourceSection}
            titles={['数据库与隔离', '资源权限', '函数权限', '连接配置']}>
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
              <Space wrap><Radio value="CONNECTION">输入数据库连接</Radio><Radio value="CONFIG_REF" disabled={!matchingConfigRefs.length}>复用服务端配置</Radio></Space>
            </Radio.Group>
          </Form.Item>
          </div>
          <div>
          <Form.Item name="code" label="Data Source 编码">
            <Input
              aria-label="Data Source 编码"
              disabled={loading || Boolean(editingDataSource)}
              placeholder="REPORTING_DB"
            />
          </Form.Item>
          <div style={{ display: 'flex', flexWrap: 'wrap', gap: 16, width: '100%' }}>
            <Form.Item
              name="tables" label="授权表"
              extra="一行一个或用逗号分隔，PostgreSQL 使用 schema.table；MySQL/ClickHouse 使用 database.table。"
              style={{ flex: '1 1 240px', minWidth: 0 }}
            >
              <Input.TextArea
                aria-label="授权表"
                disabled={loading}
                rows={3}
                placeholder={'public.order_fact\npublic.sys_user'}
              />
            </Form.Item>
            <Form.Item
              name="views" label="授权视图"
              extra="使用 schema.view 或 database.view；为空表示不授权视图。"
              style={{ flex: '1 1 240px', minWidth: 0 }}
            >
              <Input.TextArea
                aria-label="授权视图"
                disabled={loading}
                rows={3}
                placeholder="public.active_customer"
              />
            </Form.Item>
          </div>
          </div>
          <Form.Item name="functions" label="授权函数" extra="每行一个函数名，例如 sum、count；ClickHouse 函数区分大小写，例如 toDate。危险函数仍由服务端拒绝。">
            <Input.TextArea aria-label="授权函数" rows={2} disabled={loading} />
          </Form.Item>
          <div>
          {dataSourceCreateMode === 'CONFIG_REF' ? (
            <Form.Item
              name="configRef" label="服务端配置引用"
              getValueProps={value => ({ value: configurationBlocked ? undefined : value || undefined })}
              extra="仅显示引用名；真实 host、账号和密码保留在服务端配置中。"
            >
              <Select showSearch optionFilterProp="label" style={{ width: 220, maxWidth: '100%' }} placeholder={"请选择服务端配置引用"} notFoundContent="暂无可用选项"
                aria-label="服务端配置引用"
                disabled={loading || configurationBlocked}
              >
                {matchingConfigRefs.map((item) => (
                  <Select.Option label={[item.label, " / ", item.configRef].join('')} key={item.configRef} value={item.configRef}>
                    {item.label} / {item.configRef}
                  </Select.Option>
                ))}
              </Select>
            </Form.Item>
          ) : (
            <Space direction="vertical" size={8} style={{ width: '100%' }}>
              <Space wrap>
                <Form.Item name="host" label="Host">
                  <Input
                    aria-label="Host"
                    disabled={loading}
                    placeholder="db.internal"
                  />
                </Form.Item>
                <Form.Item name="port" label="Port">
                  <Input
                    aria-label="Port"
                    disabled={loading}
                    placeholder="5432"
                  />
                </Form.Item>
                <Form.Item name="database" label="Database">
                  <Input
                    aria-label="Database"
                    disabled={loading}
                    placeholder="reporting"
                  />
                </Form.Item>
                <Form.Item name="sslMode" label="SSL Mode">
                  <Select showSearch optionFilterProp="label" style={{ width: 220, maxWidth: '100%' }} placeholder={"请选择SSL Mode"} notFoundContent="暂无可用选项"
                    aria-label="SSL Mode"
                    disabled={loading}
                  >
                    {tlsModes(customDatabaseType).map((mode) => (
                      <Select.Option label={mode} key={mode} value={mode}>{mode}</Select.Option>
                    ))}
                  </Select>
                </Form.Item>
              </Space>
              <Form.Item name="credentialId" label="数据库凭据">
                <CredentialSelect
                  label="数据库凭据"
                  scope={editingDataSource?.metadataScope === 'TENANT' ? 'tenant' : 'app'}
                  kinds={['USERNAME_PASSWORD']}
                  disabled={loading}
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
          !workspace && dataSourceDetailSource && workspaceNavigation ? <Button key="workspace" disabled={loading} onClick={() => workspaceNavigation.open('source', dataSourceDetailSource, undefined, 'detail')}>打开完整工作区</Button> : null
        ]}
      >
        {sourceReadError && dataSourceDetailSource && (
          <EditorErrorAlert message={sourceReadError.message}
            onRetry={() => void openDataSourceDetail(dataSourceDetailSource, sourceReadError.pendingVersionId)} />
        )}
        <EditorErrorAlert message={error} />
        <Space direction="vertical" size={16} style={{ width: '100%' }}>
          {sourceResult()}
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
          ? <EditorErrorAlert message={queryRead.error} onRetry={() => void openEditQueryEditor(editingQuery, queryRead.versionId)} />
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
          {!workspace && editingQuery && workspaceNavigation && <Button disabled={loading} onClick={() => { const open = () => workspaceNavigation.open('query', editingQuery, queryLoadedVersion?.versionId, 'edit'); if (navigation.hasRouter) open(); else void queryEditor.discard(open); }}>打开完整工作区</Button>}
          {canCreateQueries && <Button loading={loading} disabled={queryLoadedVersion?.status === 'PENDING_REVIEW'} onClick={() => void saveQueryDraft()}>
            保存草稿
          </Button>}
          {canSubmitQueries && (canCreateQueries || queryLoadedVersion?.status === 'DRAFT') && <Button type="primary" loading={loading} disabled={queryLoadedVersion?.status === 'PENDING_REVIEW'}
            onClick={() => void submitQueryForReview()}>
            提交审核 Query
          </Button>}
          {canManageQueries && queryLoadedVersion?.status === 'PENDING_REVIEW' ? (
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
        <Form name="exchange-query" form={queryForm} initialValues={queryInitial} clearOnDestroy
          onValuesChange={editQueryFields} scrollToFirstError={{ focus: true }} layout="vertical" disabled={queryReadonly}>
          <ExchangeEditorSections inline={Boolean(workspace)} section={querySection} onSelect={setQuerySection}
            titles={['基本配置', 'SQL 与数据安全', '参数与输出 Schema']}>
          <div>
          <Form.Item label="Query 编码" name="code">
            <Input aria-label="Query 编码" disabled={loading || queryReadonly || Boolean(editingQuery)} />
          </Form.Item>
          <Form.Item
            {...choiceGroupLabel}
            name="dataScope" label="数据范围"
            extra={queryDataScope === 'TENANT'
              ? '默认租户数据查询：SQL 必须包含 :__tenantId，后端会校验租户隔离。'
              : '平台授权数据查询：需要 data-exchange:query:platform 权限，且 Data Source 必须白名单授权表/视图。'}
          >
            <Radio.Group {...{ role: 'radiogroup' }} name="query-data-metadataScope" aria-label="数据范围" disabled={loading || queryReadonly}>
              <Space wrap><Radio value="TENANT">租户数据</Radio><Radio value="PLATFORM">平台授权数据</Radio></Space>
            </Radio.Group>
          </Form.Item>
          <Form.Item name="dataSourceId" label="Data Source" getValueFromEvent={(source?: ExchangeDataSource) => source?.id}>
            <ExchangeDataSourcePicker disabled={loading || queryReadonly} initialItems={sourceOptions}
              appOnly={editingQuery?.metadataScope !== 'TENANT'}
              onChange={source => { setFixQueryConfiguration(false);
                if (source) setAdditionalSources(previous => [...previous.filter(item => item.id !== source.id), source]); }} />
          </Form.Item>
          {canCaptureConfiguration && editingQuery?.metadataScope !== 'TENANT' && <Form.Item extra="保存草稿时固定所选数据源的当前配置。编辑已有固定配置的 Query 时，未勾选会沿用原配置；更换数据源需重新固定。">
            <Checkbox checked={fixQueryConfiguration} disabled={loading || queryReadonly}
              onChange={(event) => { editQueryFields(); return setFixQueryConfiguration(event.target.checked); }}>固定所选数据源的当前配置</Checkbox>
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
          <SqlEditor dataScope={queryDataScope} disabled={loading || queryReadonly} />
          {queryDataScope === 'TENANT' && <Card size="small" title="数据集访问控制" style={{ marginBottom: 16 }}>
            {queryDatabasePolicyContract ? (
              <Alert type="info" showIcon message="此 Query 使用数据库策略契约；新版本会沿用原契约" />
            ) : <Space direction="vertical" style={{ width: '100%' }}>
                <Alert type="info" showIcon message="SQL 必须显式保护所列每张表"
                  description="例如 f.tenant_id = :__tenantId AND :__allScope = true。受保护表必须实际出现在 SQL 中；发布时服务端会验证隔离条件。" />
                <Form.Item name="resourceCode" label="作用域资源码" extra="用于匹配当前用户的数据范围授权，例如 bi:dataset">
                  <Input aria-label="作用域资源码" disabled={loading || queryReadonly} />
                </Form.Item>
                <Form.Item name="requiredPermission" label="执行权限码" extra="可选；执行 Query 时额外校验此权限">
                  <Input aria-label="执行权限码" disabled={loading || queryReadonly} />
                </Form.Item>
                <Form.Item name="protectedRelations" label="受保护表或视图" extra="每行一个 schema.table 或 schema.view，必须与 SQL 实际引用一致">
                  <Input.TextArea aria-label="受保护表或视图" rows={3} disabled={loading || queryReadonly} />
                </Form.Item>
                <Form.Item {...choiceGroupLabel} name="supportedScopes" label="支持的数据范围">
                  <Checkbox.Group {...{ role: 'group' }} aria-label="支持的数据范围" options={['ALL', 'DEPARTMENT', 'SELF']} disabled={loading || queryReadonly} />
                </Form.Item>
            </Space>}
          </Card>}
          </div>
          <div>
          <Form.Item label="参数 Schema">
            <JsonObjectEditor ref={parameterEditor} value={parameterSchema} disabled={loading || queryReadonly}
              ariaLabelPrefix="参数 Schema" onEdit={editQueryFields} onChange={setParameterSchema} />
          </Form.Item>
          <Form.Item name="maxRows" label="最大行数">
            <InputNumber aria-label="最大行数" inputMode="numeric" aria-valuemin={1} aria-valuemax={maxInt32} disabled={loading || queryReadonly} />
          </Form.Item>
          <Form.Item name="queryTimeoutSeconds" label="查询超时秒数">
            <InputNumber aria-label="查询超时秒数" inputMode="numeric" aria-valuemin={1} aria-valuemax={maxInt32} disabled={loading || queryReadonly} />
          </Form.Item>
          <Form.Item label="输出 Schema">
            <Space direction="vertical" size={8} style={{ width: '100%' }}>
              <Button disabled={loading || queryReadonly} onClick={() => void inferQueryOutputSchema()}>
                解析 SQL 并填充 Schema
              </Button>
              <OutputSchemaEditor disabled={loading || queryReadonly} />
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
  const notice = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (!errorMessage) return;
    notice.current?.focus({ preventScroll: true });
    notice.current?.scrollIntoView?.({ block: 'center' });
  }, [errorMessage]);
  if (!errorMessage) return null;
  return (
    <div tabIndex={-1} ref={notice}>
      <Alert
        type="error"
        showIcon
        message={errorMessage}
        action={onRetry && <Button size="small" onClick={onRetry}>重试</Button>}
        style={{ marginBottom: 16 }}
      />
    </div>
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

function SqlEditor({ dataScope, disabled }: { dataScope: QueryDataScope; disabled: boolean }) {
  const tenantScoped = dataScope === 'TENANT';
  return (
    <Form.Item
      name="sql" label="SQL"
      extra={tenantScoped
        ? '仅支持 SELECT；必须包含 :__tenantId 租户参数，提交前会做基础安全检查。'
        : '仅支持 SELECT；平台授权查询不要求 :__tenantId，但必须命中 Data Source 授权表/视图白名单。'}
    >
      <Input.TextArea
        aria-label="SQL 编辑器"
        disabled={disabled}
        rows={8}
        placeholder={tenantScoped
          ? 'select tenant_id, amount\nfrom public.order_fact\nwhere tenant_id = :__tenantId'
          : 'select user_id, user_name\nfrom public.sys_user'}
        style={{
          fontFamily: 'ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace'
        }}
      />
    </Form.Item>
  );
}

function OutputSchemaEditor({ disabled }: { disabled: boolean }) {
  return (
    <Form.List name="outputSchema">
      {(fields, { add, remove }) => (
        <Space direction="vertical" size={8} style={{ width: '100%' }}>
          {fields.map(({ key, name }) => (
            <Space key={key} align="start" wrap>
              <Form.Item name={[name, 'name']} style={{ marginBottom: 0 }}>
                <Input aria-label={`Schema 字段名 ${name + 1}`} disabled={disabled} placeholder="amount" />
              </Form.Item>
              <Form.Item name={[name, 'type']} style={{ marginBottom: 0 }}>
                <Select aria-label={`Schema 字段类型 ${name + 1}`} disabled={disabled}
                  showSearch optionFilterProp="label" style={{ width: 220, maxWidth: '100%' }}
                  placeholder={`Schema 字段类型 ${name + 1}`} notFoundContent="暂无可用选项"
                  options={outputSchemaTypes.map(type => ({ value: type, label: type }))} />
              </Form.Item>
              <Form.Item name={[name, 'sensitive']} valuePropName="checked" style={{ marginBottom: 0 }}>
                <Checkbox aria-label={`Schema 敏感字段 ${name + 1}`} disabled={disabled}>敏感字段</Checkbox>
              </Form.Item>
              <Button danger disabled={disabled || fields.length <= 1} onClick={() => remove(name)}>删除</Button>
            </Space>
          ))}
          <Button disabled={disabled} onClick={() => add({ name: '', type: 'STRING', sensitive: false })}>
            新增 Schema 字段
          </Button>
        </Space>
      )}
    </Form.List>
  );
}

function parseResourceList(value: string): string[] {
  return [...new Set(value.split(/[\n,]+/).map(item => item.trim()).filter(Boolean))];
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

function sameSource(expected: ExchangeDataSource, actual: ExchangeDataSource) {
  return actual.id === expected.id && actual.metadataScope === expected.metadataScope
    && (expected.metadataScope === 'APP' || actual.tenantId === expected.tenantId);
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
function ExchangeEditorSections({ inline, titles, children, section, onSelect }: {
  inline: boolean; titles: string[]; children: ReactNode;
  section?: string; onSelect?: (key: string) => void;
}) {
  const id = useId();
  const [localSection, setLocalSection] = useState('0');
  const selected = section ?? localSection;
  const setSelected = onSelect ?? setLocalSection;
  if (!inline) return <>{children}</>;
  return <div className="exchange-editor-layout">
    <WorkspaceSectionMenu className="exchange-workspace-section-menu" selectedKeys={[selected]}
      items={titles.map((label, index) => ({ key: String(index), label }))} onClick={({ key }) => setSelected(key)} />
    <div className="exchange-editor-sections">{Children.toArray(children).map((child, index) => <section className="exchange-workspace-section" id={`${id}-${index}`} key={index} hidden={selected !== String(index)} aria-label={titles[index]}>{child}</section>)}</div>
  </div>;
}
