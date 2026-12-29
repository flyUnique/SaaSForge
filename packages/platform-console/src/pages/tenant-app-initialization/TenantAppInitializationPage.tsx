import { CopyableText } from '../../shared/design/CopyableText';
import { focusDialogButton } from '../../shared/utils/overlayFocus';
import { ActionPopconfirm } from '../../shared/design/ActionPopconfirm';
import { publishOrVerifyInitialization } from '../../features/tenant-initialization/initializationPublication';
import { useInitializationConfiguration } from '../../features/tenant-initialization/useInitializationConfiguration';
import {
  countRoleDataScopeGrants,
  countRolePermissionGrants,
  dataScopeKey,
  defaultTemplateCode,
  defaultTemplateDescription,
  defaultTemplateName,
  formatBinding,
  groupDataScopeGrantsByScope,
  groupPermissionGrantsByRole,
  initializationErrorMessage,
  mapRecordValues,
  matchesKeyword,
  optionalTrim,
  pickRecord,
  toDataScopeDefinitions,
  toRoleDataScopeGrantDefinitions,
  toRoleDefinitions,
  toRolePermissionGrantDefinitions,
  uniqueValues,
  trim
} from '../../features/tenant-initialization/initializationModel';
import { ConsoleTabs } from '../../shared/design/ConsoleTabs';
import { formatDateTime } from '../../shared/utils/dateTime';
import { ResponsiveTable } from '../../shared/ui/DataTableShell/ResponsiveTable';
import { DetailDrawer as Drawer } from '../../shared/design/DetailDrawer';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { useDialogTarget } from '../../shared/hooks/useDialogTarget';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { useOverlayFocusRestore } from '../../shared/hooks/useOverlayFocusRestore';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { usePageFeedback } from '../../shared/design/usePageFeedback';

import { IamInitializationVersionsAction } from '../../features/metadata-change/IamInitializationVersionsAction';
import { Alert, Button, Card, Checkbox, Collapse, Descriptions, Form, Input, Modal, Select, Space, Tag, Typography } from 'antd';
import type { InputRef } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import type { Key } from 'react';
import { useEffect, useMemo, useRef, useState } from 'react';

import { useAuth } from '../../features/auth/AuthProvider';
import { PermissionGate } from '../../features/permissions/PermissionGate';
import {
  activateTenantAppInitializationTemplateVersion,
  createTenantAppInitializationTemplate,
  getTenantAppInitializationExecution,
  submitTenantAppInitializationExecution
} from '../../shared/api/iamApi';
import type {
  IamDataScope,
  IamPermission,
  IamRole,
  IamTenantAppInitializationExecution,
  IamTenantAppInitializationTemplate,
  IamTenantAppInitializationTemplateVersion
} from '../../shared/api/iamApi';

type VersionFormValues = {
  description?: string;
};

type PermissionType = IamPermission['permissionType'];

const permissionTypes: PermissionType[] = ['API', 'MENU', 'BUTTON', 'DATA', 'FILE'];

export function TenantAppInitializationPage() {
  const handleCreateDefaultTemplateLock = useSubmissionLock();
  const handlePublishVersionLock = useSubmissionLock();
  const handleActivateVersionLock = useSubmissionLock();
  const handleSubmitExecutionLock = useSubmissionLock();
  const requests = useRequestEpoch();
  const { message, feedbackError } = usePageFeedback();
  const { me } = useAuth();
  const executionForm = useDialogTarget<{ tenantId?: string; appId?: string }>();
  const { open: executionModalOpen, value: executionDraft } = executionForm;
  const [executionDetailOpen, setExecutionDetailOpen] = useState(false);
  const [executionError, setExecutionError] = useState<string>();
  const [executionQueryError, setExecutionQueryError] = useState<string>();
  const [executionLoading, setExecutionLoading] = useState(false);
  const [selectedPermissionType, setSelectedPermissionType] = useState<PermissionType>('API');
  const [roleKeyword, setRoleKeyword] = useState('');
  const roleSearch = useRef<InputRef>(null);
  const [missingRoles, setMissingRoles] = useState(false);
  const [dataScopeKeyword, setDataScopeKeyword] = useState('');
  const [permissionKeyword, setPermissionKeyword] = useState('');
  const [selectedPermissionRoleCode, setSelectedPermissionRoleCode] = useState<string>();
  const [selectedRoleCodes, setSelectedRoleCodes] = useState<string[]>([]);
  const [selectedDataScopeKeys, setSelectedDataScopeKeys] = useState<string[]>([]);
  const [rolePermissionGrantCodes, setRolePermissionGrantCodes] = useState<Record<string, string[]>>({});
  const [dataScopeGrantRoleCodes, setDataScopeGrantRoleCodes] = useState<Record<string, string[]>>({});
  const [publicationSection, setPublicationSection] = useState('summary');
  const [versionDrawerOpen, setVersionDrawerOpen] = useState(false);
  const [publishing, setPublishing] = useState(false);
  const [verifyPublication, setVerifyPublication] = useState(false);
  const [versionActionLoadingKey, setVersionActionLoadingKey] = useState<string>();
  const [submitting, setSubmitting] = useState(false);
  const [execution, setExecution] = useState<IamTenantAppInitializationExecution>();
  const [executionSearchId, setExecutionSearchId] = useState('');
  const [versionForm] = Form.useForm<VersionFormValues>();

  const {
    apps, tenants, selectedAppId, setSelectedAppId, executionAppId: savedAppId, setExecutionAppId,
    selectedTenantId: savedTenantId, setSelectedTenantId, selectedApp, catalogLoading, catalogError, loadCatalogs,
    refreshSelectedApp, selectedTemplate, selectedTemplateId, configurationLoading, configurationError,
    permissions, roles, dataScopes, versions, versionLoading, versionError, loadVersions
  } = useInitializationConfiguration();
  const configurationPending = configurationLoading || handleCreateDefaultTemplateLock.pending;
  const configurationLocked = handleCreateDefaultTemplateLock.pending || publishing || Boolean(versionActionLoadingKey);
  const versionTrigger = useRef<HTMLButtonElement>(null);
  const refreshTrigger = useRef<HTMLButtonElement>(null);
  const executionTrigger = useRef<HTMLButtonElement>(null);
  // Reloading the configuration replaces both the template and its action buttons.
  useOverlayFocusRestore(versionDrawerOpen || configurationLocked, undefined,
    () => versionTrigger.current ?? refreshTrigger.current);
  const selectedTenantId = executionDraft?.tenantId;
  const executionAppId = executionDraft?.appId;
  const executionDirty = executionModalOpen && (selectedTenantId !== savedTenantId || executionAppId !== savedAppId);
  const currentTenantCurrentAppSelected = Boolean(
    selectedTenantId
      && executionAppId
      && selectedTenantId === me?.tenant.tenantId
      && executionAppId === me?.app?.appId
  );
  const activeRoles = useMemo(() => roles.filter((role) => role.status === 'ACTIVE'), [roles]);
  const activeDataScopes = dataScopes;
  const visibleRoles = useMemo(
    () => activeRoles.filter((role) => matchesKeyword(roleKeyword, [
      role.roleCode,
      role.roleName,
      role.userType,
      role.description
    ])),
    [activeRoles, roleKeyword]
  );
  const visibleDataScopes = useMemo(
    () => activeDataScopes.filter((scope) => matchesKeyword(dataScopeKeyword, [
      scope.resourceCode,
      scope.scopeType,
      scope.bindingType,
      scope.bindingId,
      scope.description
    ])),
    [activeDataScopes, dataScopeKeyword]
  );
  const roleByCode = useMemo(
    () => new Map(activeRoles.map((role) => [role.roleCode, role])),
    [activeRoles]
  );
  const dataScopeByKey = useMemo(
    () => new Map(activeDataScopes.map((scope) => [dataScopeKey(scope), scope])),
    [activeDataScopes]
  );
  const selectedRoles = useMemo(
    () => selectedRoleCodes
      .map((roleCode) => roleByCode.get(roleCode))
      .filter((role): role is IamRole => Boolean(role)),
    [roleByCode, selectedRoleCodes]
  );
  const selectedDataScopes = useMemo(
    () => selectedDataScopeKeys
      .map((key) => dataScopeByKey.get(key))
      .filter((scope): scope is IamDataScope => Boolean(scope)),
    [dataScopeByKey, selectedDataScopeKeys]
  );
  const roleCodeOptions = useMemo(
    () => selectedRoles.map((role) => ({
      label: `${role.roleName}（${role.roleCode}）`,
      value: role.roleCode
    })),
    [selectedRoles]
  );
  const permissionByCode = useMemo(() => new Map(permissions.map((permission) => [
    permission.permissionCode,
    permission
  ])), [permissions]);
  const visiblePermissions = useMemo(() => {
    const needle = permissionKeyword.trim().toLowerCase();
    return permissions
      .filter((permission) => permission.status === 'ACTIVE')
      .filter((permission) => permission.permissionType === selectedPermissionType)
      .filter((permission) => {
        if (!needle) {
          return true;
        }
        return permission.permissionCode.toLowerCase().includes(needle)
          || permission.permissionName.toLowerCase().includes(needle)
          || permission.resourceCode.toLowerCase().includes(needle)
          || permission.actionCode.toLowerCase().includes(needle)
          || (permission.description?.toLowerCase().includes(needle) ?? false);
      });
  }, [permissionKeyword, permissions, selectedPermissionType]);
  const selectedPermissionCodes = selectedPermissionRoleCode
    ? rolePermissionGrantCodes[selectedPermissionRoleCode] ?? []
    : [];

  const versionColumns: ColumnsType<IamTenantAppInitializationTemplateVersion> = [
    { title: '版本号', dataIndex: 'versionNo', width: 90 },
    {
      title: '状态',
      dataIndex: 'status',
      width: 110,
      render: (status) => <Tag color={status === 'PUBLISHED' ? 'green' : 'default'}>{status}</Tag>
    },
    { title: '说明', dataIndex: 'description' },
    {
      title: '规模',
      key: 'summary',
      width: 220,
      render: (_, version) => (
        <Space size={4} wrap>
          <Tag>{version.roles.length} 角色</Tag>
          <Tag>{version.dataScopes.length} 数据范围</Tag>
          <Tag>{version.rolePermissionGrants.length} 权限授权</Tag>
          <Tag>{version.roleDataScopeGrants.length} 范围授权</Tag>
        </Space>
      )
    },
    { title: '发布时间', dataIndex: 'publishedAt', width: 190, render: formatDateTime },
    {
      title: '操作',
      key: 'actions',
      width: 210,
      render: (_, version) => {
        const currentVersion = selectedTemplate?.activeVersionId === version.versionId;
        if (currentVersion) {
          return <Tag color="blue">当前版本</Tag>;
        }
        return (
          <PermissionGate permissions={['iam:tenant-initialization:write']}>
            {(allowed) => (
              <Space size={4}>
                <ActionPopconfirm
                  title="确认切换当前版本？"
                  description={`后续初始化将使用版本 ${version.versionNo} 的配置快照。`}
                  okText="确认切换"
                  cancelText="取消"
                  onConfirm={() => handleActivateVersion(version)}
                >
                  <Button
                    type="link"
                    size="small"
                    disabled={!allowed}
                    loading={versionActionLoadingKey === `activate:${version.versionId}`}
                  >
                    设为当前
                  </Button>
                </ActionPopconfirm>
              </Space>
            )}
          </PermissionGate>
        );
      }
    }
  ];

  const permissionColumns: ColumnsType<IamPermission> = [
    { title: '权限编码', dataIndex: 'permissionCode' },
    { title: '名称', dataIndex: 'permissionName', width: 180 },
    { title: '类型', dataIndex: 'permissionType', width: 90 },
    {
      title: '作用域',
      dataIndex: 'metadataScope',
      width: 90,
      render: (scope?: IamPermission['metadataScope']) => <Tag>{scope ?? 'APP'}</Tag>
    },
    { title: '资源', dataIndex: 'resourceCode', width: 180 },
    { title: '动作', dataIndex: 'actionCode', width: 100 }
  ];

  const roleColumns: ColumnsType<IamRole> = [
    { title: '角色编码', dataIndex: 'roleCode', width: 180 },
    { title: '角色名称', dataIndex: 'roleName', width: 180 },
    { title: '用户类型', dataIndex: 'userType', width: 120 },
    {
      title: '状态',
      dataIndex: 'status',
      width: 100,
      render: (status) => <Tag color={status === 'ACTIVE' ? 'green' : 'default'}>{status}</Tag>
    },
    { title: '说明', dataIndex: 'description' }
  ];

  const dataScopeColumns: ColumnsType<IamDataScope> = [
    { title: '资源编码', dataIndex: 'resourceCode', width: 190 },
    { title: '范围类型', dataIndex: 'scopeType', width: 150 },
    {
      title: '绑定',
      key: 'binding',
      width: 210,
      render: (_, scope) => formatBinding(scope.bindingType, scope.bindingId)
    },
    { title: '说明', dataIndex: 'description' }
  ];

  const dataScopeGrantColumns: ColumnsType<IamDataScope> = [
    { title: '资源编码', dataIndex: 'resourceCode', width: 190 },
    { title: '范围类型', dataIndex: 'scopeType', width: 150 },
    {
      title: '绑定',
      key: 'binding',
      width: 210,
      render: (_, scope) => formatBinding(scope.bindingType, scope.bindingId)
    },
    {
      title: '授予角色',
      key: 'roles',
      render: (_, scope) => {
        const key = dataScopeKey(scope);
        return selectedRoleCodes.length === 0 ? (
          <Typography.Text type="secondary">先勾选角色</Typography.Text>
        ) : (
          <Checkbox.Group disabled={modalEditor1.pending || verifyPublication}
            value={dataScopeGrantRoleCodes[key] ?? []}
            options={selectedRoleCodes.map((roleCode) => ({ label: roleCode, value: roleCode }))}
            onChange={(values) => { if (modalEditor1.isLocked() || publishing || verifyPublication) return; modalEditor1.markDirty(); setDataScopeGrantRoleCodes((current) => ({
              ...current,
              [key]: values.map(String)
            })); }}
          />
        );
      }
    }
  ];

  async function handleCreateDefaultTemplate() {
    return handleCreateDefaultTemplateLock.run(async () => {
    if (!selectedApp) {
      message.warning('请先选择应用');
      return;
    }
    if (configurationLoading || configurationError || selectedTemplate) return;
    try {
      await createTenantAppInitializationTemplate({
        appId: selectedApp.appId,
        templateCode: defaultTemplateCode(selectedApp),
        templateName: defaultTemplateName(selectedApp),
        description: defaultTemplateDescription(selectedApp)
      });
      message.success('初始化配置已创建');
      await refreshSelectedApp();
    } catch (error) {
      message.error(initializationErrorMessage(error, '初始化配置创建失败'));
    }
    });
  }

  async function openVersionDrawer(template: IamTenantAppInitializationTemplate) {
    const active = requests.begin('versionEditor');
    setPublicationSection('summary');
    setVerifyPublication(false);
    setMissingRoles(false);
    setRoleKeyword('');
    setDataScopeKeyword('');
    setPermissionKeyword('');
    setSelectedPermissionType('API');
    setVersionDrawerOpen(true);
    const nextVersions = await loadVersions(template);
    if (active() && nextVersions) {
      const current = nextVersions.find(version => version.versionId === template.activeVersionId);
      seedVersionForm(current ?? nextVersions[0]);
    }
  }

  function closeVersionDrawer() {
    requests.invalidate('versionEditor');
    setVersionDrawerOpen(false);
    versionForm.resetFields();
    resetVersionSelections();
  }

  function seedVersionForm(sourceVersion?: IamTenantAppInitializationTemplateVersion) {
    if (!sourceVersion) {
      versionForm.setFieldsValue({
        description: ''
      });
      resetVersionSelections();
      return;
    }
    versionForm.setFieldsValue({
      description: sourceVersion.description
    });
    const nextRoleCodes = uniqueValues(sourceVersion.roles.map((role) => role.roleCode));
    const nextDataScopeKeys = uniqueValues(sourceVersion.dataScopes.map(dataScopeKey));
    setSelectedRoleCodes(nextRoleCodes);
    setSelectedPermissionRoleCode(nextRoleCodes[0]);
    setSelectedDataScopeKeys(nextDataScopeKeys);
    setRolePermissionGrantCodes(groupPermissionGrantsByRole(sourceVersion.rolePermissionGrants));
    setDataScopeGrantRoleCodes(groupDataScopeGrantsByScope(sourceVersion.roleDataScopeGrants));
  }

  function resetVersionSelections() {
    setSelectedPermissionRoleCode(undefined);
    setSelectedRoleCodes([]);
    setSelectedDataScopeKeys([]);
    setRolePermissionGrantCodes({});
    setDataScopeGrantRoleCodes({});
  }

  function handleRoleSelectionChange(keys: Key[]) {
    if (modalEditor1.isLocked() || publishing || verifyPublication) return;
    modalEditor1.markDirty();
    const nextRoleCodes = keys.map(String);
    if (nextRoleCodes.length) setMissingRoles(false);
    const nextRoleCodeSet = new Set(nextRoleCodes);
    setSelectedRoleCodes(nextRoleCodes);
    setSelectedPermissionRoleCode((current) => (
      current && nextRoleCodeSet.has(current) ? current : nextRoleCodes[0]
    ));
    setRolePermissionGrantCodes((current) => pickRecord(current, nextRoleCodeSet));
    setDataScopeGrantRoleCodes((current) => mapRecordValues(current, (values) => (
      values.filter((roleCode) => nextRoleCodeSet.has(roleCode))
    )));
  }

  function handleDataScopeSelectionChange(keys: Key[]) {
    if (modalEditor1.isLocked() || publishing || verifyPublication) return;
    modalEditor1.markDirty();
    const nextDataScopeKeys = keys.map(String);
    const nextDataScopeKeySet = new Set(nextDataScopeKeys);
    setSelectedDataScopeKeys(nextDataScopeKeys);
    setDataScopeGrantRoleCodes((current) => pickRecord(current, nextDataScopeKeySet));
  }

  function handlePermissionSelectionChange(roleCode: string | undefined, keys: Key[]) {
    if (modalEditor1.isLocked() || publishing || verifyPublication) return;
    if (!roleCode) {
      return;
    }
    modalEditor1.markDirty();
    setRolePermissionGrantCodes((current) => ({
      ...current,
      [roleCode]: keys.map(String)
    }));
  }

  async function handlePublishVersion() {
    return handlePublishVersionLock.run(async () => {
      if (versionLoading || versionError || configurationPending || configurationError) return;
      if (!selectedTemplate) {
        modalEditor1.setError('请先创建初始化配置');
        return;
      }
      const values = await versionForm.validateFields();
      const roles = toRoleDefinitions(selectedRoleCodes, roleByCode);
      const roleCodes = new Set(roles.map((role) => role.roleCode));
      if (roles.length === 0) {
        setMissingRoles(true);
        setPublicationSection('roles');
        return;
      }
      const dataScopes = toDataScopeDefinitions(selectedDataScopeKeys, dataScopeByKey);
      const rolePermissionGrants = toRolePermissionGrantDefinitions(
        rolePermissionGrantCodes,
        roleCodes,
        permissionByCode
      );
      const roleDataScopeGrants = toRoleDataScopeGrantDefinitions(
        dataScopeGrantRoleCodes,
        dataScopeByKey,
        roleCodes,
        new Set(selectedDataScopeKeys)
      );
      setPublishing(true);
      try {
        const result = await publishOrVerifyInitialization(selectedTemplate, versions, {
          description: optionalTrim(values.description),
          roles,
          dataScopes,
          rolePermissionGrants,
          roleDataScopeGrants
        }, verifyPublication);
        if ('error' in result) {
          setVerifyPublication(result.verifyOnly);
          modalEditor1.setError(result.error);
          return;
        }
        modalEditor1.markClean();
        message.success(result.message);
        closeVersionDrawer();
        await refreshSelectedApp();
      } catch (error) {
        modalEditor1.setError(initializationErrorMessage(error, '配置版本发布失败'));
      } finally {
        setPublishing(false);
      }
    });
  }

  async function handleActivateVersion(version: IamTenantAppInitializationTemplateVersion) {
    return handleActivateVersionLock.run(async () => {
    const actionKey = `activate:${version.versionId}`;
    setVersionActionLoadingKey(actionKey);
    try {
      await activateTenantAppInitializationTemplateVersion(version.templateId, version.versionId);
      message.success(`已切换为版本 ${version.versionNo}`);
      await refreshSelectedApp();
    } catch (error) {
      message.error(initializationErrorMessage(error, '当前版本切换失败'));
    } finally {
      setVersionActionLoadingKey((current) => (current === actionKey ? undefined : current));
    }

    });
  }

  const executionEditor = useEditorInteraction({
    open: executionModalOpen,
    busy: submitting,
    isDirty: () => executionDirty,
    onClose: executionForm.close
  });
  function openExecutionForm() {
    setExecutionError(undefined);
    executionForm.show({ tenantId: savedTenantId, appId: savedAppId });
  }
  function changeExecutionTarget(change: { tenantId: string } | { appId: string }) {
    setExecutionError(undefined);
    if (executionModalOpen) executionForm.show({ ...executionDraft, ...change });
  }
  async function handleSubmitExecution() {
    return handleSubmitExecutionLock.run(async () => {
      if (!selectedTenantId || !executionAppId) { setExecutionError('请选择租户和应用'); return; }
      if (currentTenantCurrentAppSelected) { setExecutionError('当前租户当前应用不允许初始化'); return; }
      const target = { tenantId: selectedTenantId, appId: executionAppId };
      const current = requests.begin('execution-result'); setSubmitting(true); setExecutionError(undefined); setExecutionLoading(false); setExecutionQueryError(undefined);
      try {
        const next = await submitTenantAppInitializationExecution(target);
        if (!current()) return;
        setExecution(next);
        setExecutionSearchId(next.executionId);
        setSelectedTenantId(next.tenantId);
        setExecutionAppId(next.appId);
        executionForm.handoff();
        setExecutionDetailOpen(true);
        message.success(next.asyncJobId ? `初始化任务已提交：${next.asyncJobId}` : '初始化执行已提交');
      } catch (error) { if (current()) setExecutionError(initializationErrorMessage(error, '初始化提交失败')); }
      finally { if (current()) setSubmitting(false); }
    });
  }
  async function refreshExecution() {
    const executionId = trim(executionSearchId) ?? execution?.executionId;
    if (!executionId) { setExecutionQueryError('请输入执行 ID'); return; }
    const current = requests.begin('execution-result'); setExecutionLoading(true); setExecutionQueryError(undefined); setExecution(undefined);
    try { const next = await getTenantAppInitializationExecution(executionId); if (current()) setExecution(next); }
    catch (error) { if (current()) setExecutionQueryError(initializationErrorMessage(error, '执行记录查询失败')); }
    finally { if (current()) setExecutionLoading(false); }
  }

  const publicationReady = Boolean(selectedTemplate && !versionLoading && !versionError && !configurationPending);
  const modalEditor1 = useEditorInteraction({ open: Boolean(versionDrawerOpen), identity: selectedTemplateId, busy: publishing, onClose: closeVersionDrawer });

  useEffect(() => {
    if (versionDrawerOpen && missingRoles && publicationSection === 'roles' && !modalEditor1.pending) {
      roleSearch.current?.focus();
    }
  }, [versionDrawerOpen, missingRoles, publicationSection, modalEditor1.pending]);

  const executionGuard = useDraftNavigationGuard(executionDirty || submitting || modalEditor1.dirty || publishing, undefined, { pending: submitting || publishing || modalEditor1.pending });

  return <>{feedbackError}{(
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <ConsolePageHeader
        title="租户初始化"
        description="新建租户时提交已绑定 App 的初始化，新增绑定时只初始化新增 App。绑定用户时沿用已初始化的角色、权限和数据范围。"
      />
      {catalogError && (
        <Alert type="error" showIcon message={catalogError}
          action={<Button onClick={() => void loadCatalogs()}>重试</Button>} />
      )}
      <ConsoleTabs tabListLabel="租户应用初始化" items={[
        { key: 'configuration', label: '配置管理', children: <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <Card
        size="small"
        title="初始化配置"
        extra={
          <Space wrap style={{ width: '100%' }} styles={{ item: { minWidth: 0, maxWidth: '100%' } }}>
            <Select aria-label="选择应用"
              loading={catalogLoading}
              disabled={configurationLocked || !apps.length}
              placeholder="选择应用"
              value={selectedAppId}
              onChange={(value) => setSelectedAppId(value)}
              style={{ width: 260, maxWidth: '100%' }}
              options={apps.map((app) => ({
                label: `${app.appName}（${app.appCode}）`,
                value: app.appId,
                disabled: app.status !== 'ACTIVE'
              }))}
            />
            <Button ref={refreshTrigger} onClick={() => void refreshSelectedApp()} disabled={!selectedApp || configurationLocked} loading={configurationPending}>
              刷新
            </Button>
          </Space>
        }
      >
        {configurationError ? (
          <Alert type="error" showIcon message={configurationError}
            action={<Button onClick={() => void refreshSelectedApp()}>重试</Button>} />
        ) : catalogLoading || configurationLoading ? (
          <div role="status">正在读取初始化配置…</div>
        ) : selectedTemplate ? (
          <Space direction="vertical" size={8} style={{ width: '100%' }}>
            <Space size={8} wrap>
              <Typography.Text strong>{selectedTemplate.templateName}</Typography.Text>
              <Tag color={selectedTemplate.status === 'ACTIVE' ? 'green' : 'default'}>{selectedTemplate.status}</Tag>
              {selectedTemplate.activeVersionId ? (
                <Tag color="blue">当前版本 {selectedTemplate.activeVersionId}</Tag>
              ) : (
                <Tag>未发布</Tag>
              )}
            </Space>
            <Typography.Text type="secondary">配置编码：{selectedTemplate.templateCode}</Typography.Text>
            {selectedTemplate.description ? (
              <Typography.Text type="secondary">说明：{selectedTemplate.description}</Typography.Text>
            ) : null}
            <Typography.Text type="secondary">更新时间：{formatDateTime(selectedTemplate.updatedAt)}</Typography.Text>
            <PermissionGate permissions={['iam:tenant-initialization:write']}>
              <Button ref={versionTrigger} disabled={configurationLocked} onClick={() => void openVersionDrawer(selectedTemplate)}>
                配置版本
              </Button>
            </PermissionGate>
          </Space>
        ) : (
          <Space direction="vertical" size={8} style={{ width: '100%' }}>
            <Typography.Text type="secondary">
              {selectedApp ? '当前 App 暂无初始化配置。创建后可从现有角色、数据范围和权限点勾选发布版本。' : '请先选择应用'}
            </Typography.Text>
            <PermissionGate permissions={['iam:tenant-initialization:write']}>
              <Button
                type="primary"
                disabled={!selectedApp}
                loading={handleCreateDefaultTemplateLock.pending}
                onClick={() => void handleCreateDefaultTemplate()}
              >
                创建初始化配置
              </Button>
            </PermissionGate>
          </Space>
        )}
      </Card>
      {!catalogError && !configurationError && !catalogLoading && !configurationLoading && <Card size="small" title={selectedTemplate ? `${selectedTemplate.templateName} · 发布与激活` : '初始化配置版本'}
        extra={!configurationPending && selectedTemplate?.appId === selectedAppId && selectedTemplate ? (
          <IamInitializationVersionsAction
            key={`${selectedAppId}:${selectedTemplate.templateId}`}
            templateId={selectedTemplate.templateId}
            appId={selectedTemplate.appId}
            onPublished={() => void refreshSelectedApp('background')}
          />
        ) : null}>
        {versionError && selectedTemplate ? (
          !versionDrawerOpen && <Alert type="error" showIcon message={versionError}
            action={<Button onClick={() => void loadVersions(selectedTemplate)}>重试</Button>} />
        ) : <ResponsiveTable
          recordLayout={{ title: 'versionNo', showTitleLabel: true, status: 'status', fields: ['description', 'publishedAt'] }}
          rowKey="versionId"
          size="small"
          loading={versionLoading}
          columns={versionColumns}
          dataSource={versions}
          pagination={false}
          locale={{ emptyText: selectedTemplate ? '暂无版本' : '请先创建初始化配置' }}
        />}
      </Card>}
        </Space> },
        { key: 'execution', label: '执行与结果', children: <Space direction="vertical" size={16} style={{ width: '100%' }}>
          <Typography.Paragraph type="secondary">仅展示最近提交或按ID查询的执行，不代表完整历史记录。结果中的目标来自真实执行记录。</Typography.Paragraph>
          <DataTableShell
            recordLayout={{ title: 'executionId', showTitleLabel: true, status: 'status' }}
            title="执行查询结果" ariaLabel="初始化执行查询结果" loading={executionLoading} error={executionQueryError} onRetry={() => void refreshExecution()}
            toolbar={<Space wrap><Input.Search type="search" aria-label="执行 ID" placeholder="输入执行 ID 查询" value={executionSearchId} disabled={submitting} onChange={event => setExecutionSearchId(event.target.value)} onSearch={() => void refreshExecution()} enterButton="查询" style={{ width: 280, maxWidth: '100%' }} />
              <PermissionGate permissions={['iam:tenant-initialization:run']}><Button type="primary" disabled={submitting || catalogLoading || Boolean(catalogError)} onClick={openExecutionForm}>新建初始化</Button></PermissionGate>
            </Space>}
            dataSource={execution ? [{ ...execution, id: execution.executionId }] : []} emptyText="按执行 ID 查询，或新建初始化任务"
            columns={[
              { title: '执行编号', dataIndex: 'executionId', width: 190 }, { title: '目标租户', dataIndex: 'tenantId', width: 180 },
              { title: '目标应用', dataIndex: 'appId', width: 180 }, { title: '状态', dataIndex: 'status', render: (_, row) => <ExecutionStatus status={row.status} /> },
              { title: '创建时间', dataIndex: 'createdAt', width: 180, render: formatDateTime },
              { title: '操作', key: 'actions', width: 100, render: (_, row) => <Button ref={executionTrigger} type="link" aria-label={`查看初始化执行 ${row.executionId}`} onClick={() => setExecutionDetailOpen(true)}>查看</Button> }
            ]} />
        </Space> }
      ].map(item => ({ ...item, disabled: submitting }))} />
      {executionGuard.hasRouter && <DraftRouteGuard blocked={executionDirty || submitting || modalEditor1.dirty || publishing} pending={submitting || publishing || modalEditor1.pending} />}
      <Modal title="新建初始化" open={executionModalOpen} focusTriggerAfterClose={executionForm.focusTriggerAfterClose}
        afterClose={executionForm.afterClose} destroyOnHidden width="min(600px, calc(100vw - 24px))"
        okText="提交初始化" cancelText={<span ref={focusDialogButton}>取消</span>}
        onOk={() => void handleSubmitExecution()} onCancel={() => void executionEditor.close()} closable={!submitting} keyboard={!submitting} maskClosable={false}
        confirmLoading={submitting} okButtonProps={{ disabled: currentTenantCurrentAppSelected || !selectedTenantId || !executionAppId }} cancelButtonProps={{ disabled: submitting, 'aria-label': '取消初始化' }}>
        {executionError && <Alert type="error" showIcon message={executionError} />}
        <Form layout="vertical" component="div">
          <Form.Item label="目标租户"><Select aria-label="执行目标租户" value={selectedTenantId} disabled={submitting} options={tenants.map(tenant => ({ value: tenant.tenantId, label: `${tenant.tenantName}（${tenant.tenantCode}）`, disabled: tenant.status !== 'ACTIVE' }))} onChange={value => changeExecutionTarget({ tenantId: value })} /></Form.Item>
          <Form.Item label="目标应用"><Select aria-label="执行目标应用" value={executionAppId} disabled={submitting} options={apps.map(app => ({ value: app.appId, label: `${app.appName}（${app.appCode}）`, disabled: app.status !== 'ACTIVE' }))} onChange={value => changeExecutionTarget({ appId: value })} /></Form.Item>
        </Form>
        {currentTenantCurrentAppSelected && <Alert type="warning" showIcon message="当前租户当前应用不允许初始化" description="请选择其他目标租户或目标应用。" />}
      </Modal>
      <Drawer returnFocusTo={() => executionTrigger.current}
        title={`初始化执行 ${execution?.executionId ?? ''}`} open={executionDetailOpen && Boolean(execution)} onClose={() => setExecutionDetailOpen(false)} width="min(760px, calc(100vw - 24px))"
        footer={<Button aria-label="关闭执行详情" onClick={() => setExecutionDetailOpen(false)}>关闭</Button>}>
        {execution && <ExecutionSummary execution={execution} />}
      </Drawer>
      <Drawer maskClosable={!modalEditor1.pending} keyboard={!modalEditor1.pending} closable={!modalEditor1.pending}
        title={selectedTemplate ? `${selectedTemplate.templateName} · 发布新版本` : '发布新版本'}
        open={versionDrawerOpen}
        onClose={() => void modalEditor1.close()}
        width={736}
        destroyOnHidden
        footer={<Space wrap><Button aria-label="取消发布" disabled={modalEditor1.pending} onClick={() => void modalEditor1.close()}>取消</Button>
          {publicationReady && <PermissionGate permissions={['iam:tenant-initialization:write']} fallback="disabled">
            <Button type="primary" loading={publishing} onClick={() => void modalEditor1.submit(handlePublishVersion, versionForm)}>
              {verifyPublication ? '核对发布结果' : '发布版本'}
            </Button>
          </PermissionGate>}</Space>
        }
      >
        {modalEditor1.error && <Alert type="error" showIcon message={modalEditor1.error} />}
        {versionError && selectedTemplate ? (
          <Alert type="error" showIcon message={versionError}
            action={<Button onClick={() => void openVersionDrawer(selectedTemplate)}>重试</Button>} />
        ) : !publicationReady ? (
          <div role="status">正在读取配置版本…</div>
        ) : <Space direction="vertical" size={16} style={{ width: '100%' }}>
          <Alert
            type="warning"
            showIcon
            message="发布后会成为该 App 的当前初始化配置版本"
            description="租户开通或绑定应用时，异步任务会读取这里的版本快照执行。角色、数据范围、权限点和授权关系都从当前系统已有数据勾选生成，不再手填结构化编码。"
          />
          <ConsoleTabs tabListLabel="发布版本配置" activeKey={publicationSection} onChange={setPublicationSection} items={[
            { key: 'summary', label: '版本概览', forceRender: true, children: <Space direction="vertical" size={16} style={{ width: '100%' }}>
          <Form disabled={modalEditor1.pending || verifyPublication} scrollToFirstError={{ focus: true }} onValuesChange={modalEditor1.markDirty} form={versionForm} layout="vertical" preserve={false}>
            <Form.Item label="版本说明" name="description">
              <Input.TextArea rows={2} placeholder="说明本次初始化配置变更" />
            </Form.Item>
          </Form>
          <Card size="small" title="当前表单概览">
            <Space size={8} wrap>
              <Tag>{selectedRoleCodes.length} 角色定义</Tag>
              <Tag>{selectedDataScopeKeys.length} 数据范围定义</Tag>
              <Tag>{countRolePermissionGrants(rolePermissionGrantCodes, new Set(selectedRoleCodes))} 权限授权</Tag>
              <Tag>{countRoleDataScopeGrants(dataScopeGrantRoleCodes, new Set(selectedRoleCodes), new Set(selectedDataScopeKeys))} 范围授权</Tag>
            </Space>
          </Card>
            </Space> },
            { key: 'roles', label: '角色定义', forceRender: true, children: <>
          <Card size="small" title="从现有角色勾选">
            <Space direction="vertical" size={12} style={{ width: '100%' }}>
              {missingRoles && <Alert type="error" showIcon message="至少需要配置一个角色" />}
              <Input ref={roleSearch} disabled={modalEditor1.pending} aria-label="查找角色编码 / 名称 / 用户类型 / 说明"
                allowClear
                placeholder="查找角色编码 / 名称 / 用户类型 / 说明"
                value={roleKeyword}
                onChange={(event) => setRoleKeyword(event.target.value)}
                style={{ width: 360, maxWidth: '100%' }}
              />
              <ResponsiveTable
                recordLayout={{ title: 'roleName', status: 'status' }}
                scroll={{ x: 'max-content' }}
                rowKey="roleCode"
                size="small"
                loading={configurationLoading}
                columns={roleColumns}
                dataSource={visibleRoles}
                rowSelection={{
                  preserveSelectedRowKeys: true,
                  getCheckboxProps: role => ({
                    'aria-label': `选择角色 ${role.roleName}（${role.roleCode}）`,
                    disabled: modalEditor1.pending || verifyPublication
                  }),
                  selectedRowKeys: selectedRoleCodes,
                  onChange: handleRoleSelectionChange
                }}
                pagination={{ pageSize: 6, showSizeChanger: false }}
                locale={{ emptyText: '暂无可用角色，请先在 IAM 角色管理中维护角色' }}
              />
            </Space>
          </Card>
            </> },
            { key: 'scopes', label: '数据范围', forceRender: true, children: <>
          <Card size="small" title="从现有数据范围勾选">
            <Space direction="vertical" size={12} style={{ width: '100%' }}>
              <Input disabled={modalEditor1.pending} aria-label="查找数据范围资源 / 类型 / 绑定 / 说明"
                allowClear
                placeholder="查找数据范围资源 / 类型 / 绑定 / 说明"
                value={dataScopeKeyword}
                onChange={(event) => setDataScopeKeyword(event.target.value)}
                style={{ width: 360, maxWidth: '100%' }}
              />
              <ResponsiveTable
                recordLayout={{ title: 'resourceCode', showTitleLabel: true }}
                scroll={{ x: 'max-content' }}
                rowKey={dataScopeKey}
                size="small"
                loading={configurationLoading}
                columns={dataScopeColumns}
                dataSource={visibleDataScopes}
                rowSelection={{
                  preserveSelectedRowKeys: true,
                  getCheckboxProps: scope => ({
                    'aria-label': `选择数据范围 ${scope.resourceCode}（${scope.scopeType}，${formatBinding(scope.bindingType, scope.bindingId)}）`,
                    disabled: modalEditor1.pending || verifyPublication
                  }),
                  selectedRowKeys: selectedDataScopeKeys,
                  onChange: handleDataScopeSelectionChange
                }}
                pagination={{ pageSize: 6, showSizeChanger: false }}
                locale={{ emptyText: '暂无可用数据范围，请先在 IAM 数据范围中维护范围定义' }}
              />
            </Space>
          </Card>
          <Card size="small" title="数据范围授权">
            <ResponsiveTable
              recordLayout={{ title: 'resourceCode', status: 'scopeType' }}
              scroll={{ x: 'max-content' }}
              rowKey={dataScopeKey}
              size="small"
              columns={dataScopeGrantColumns}
              dataSource={selectedDataScopes}
              pagination={false}
              locale={{ emptyText: '先勾选数据范围，再为其勾选授予角色' }}
            />
          </Card>
            </> },
            { key: 'permissions', label: '权限授权', forceRender: true, children: <>
          <Card size="small" title="权限授权">
            <Space direction="vertical" size={12} style={{ width: '100%' }}>
              <Space wrap style={{ width: '100%' }} styles={{ item: { minWidth: 0, maxWidth: '100%' } }}>
                <Select disabled={modalEditor1.pending} aria-label="当前授权角色"
                  placeholder="当前授权角色"
                  value={selectedPermissionRoleCode}
                  onChange={(value) => setSelectedPermissionRoleCode(value)}
                  style={{ width: 220, maxWidth: '100%' }}
                  options={roleCodeOptions}
                />
                <Input disabled={modalEditor1.pending} aria-label="查找权限编码 / 名称 / 资源 / 动作"
                  allowClear
                  placeholder="查找权限编码 / 名称 / 资源 / 动作"
                  value={permissionKeyword}
                  onChange={(event) => setPermissionKeyword(event.target.value)}
                  style={{ width: 280, maxWidth: '100%' }}
                />
                <Typography.Text type="secondary">
                  选择角色后直接勾选该角色拥有的权限点
                </Typography.Text>
              </Space>
              <ConsoleTabs tabListLabel="权限类型" destroyOnHidden
                activeKey={selectedPermissionType}
                onChange={(value) => {
                  setSelectedPermissionType(value as PermissionType);
                }}
                items={permissionTypes.map((permissionType) => ({
                  key: permissionType,
                  label: permissionType,
                  children: (
                    <ResponsiveTable
                      recordLayout={{ title: 'permissionName', status: 'permissionType' }}
                      scroll={{ x: 'max-content' }}
                      rowKey="permissionCode"
                      size="small"
                      loading={configurationLoading}
                      columns={permissionColumns}
                      dataSource={visiblePermissions}
                      rowSelection={{
                        preserveSelectedRowKeys: true,
                        selectedRowKeys: selectedPermissionCodes,
                        onChange: (keys) => handlePermissionSelectionChange(selectedPermissionRoleCode, keys),
                        getCheckboxProps: permission => ({
                          'aria-label': `选择权限 ${permission.permissionName}（${permission.permissionCode}）`,
                          disabled: modalEditor1.pending || verifyPublication || !selectedPermissionRoleCode
                        })
                      }}
                      pagination={{ pageSize: 8, showSizeChanger: false }}
                    />
                  )
                }))}
              />
              <Typography.Text type="secondary">
                已勾选 {countRolePermissionGrants(rolePermissionGrantCodes, new Set(selectedRoleCodes))} 条角色权限授权。GLOBAL API 权限和 App 级元数据权限会由后端按 App 作用域解析。
              </Typography.Text>
            </Space>
          </Card>
            </> }
          ]} />
        </Space>}
      </Drawer>
    </Space>
  )}</>;
}

const executionSummaryLabels: Record<string, string> = {
  roleCount: '角色',
  dataScopeCount: '数据范围',
  rolePermissionGrantCount: '角色权限授权',
  roleDataScopeGrantCount: '角色数据范围授权'
};

function ExecutionSummary({ execution }: { execution: IamTenantAppInitializationExecution }) {
  const counts = Object.entries(executionSummaryLabels).filter(([key]) => typeof execution.summary[key] === 'number');
  return (
    <Space direction="vertical" size={8} style={{ width: '100%' }}>
      <Descriptions size="small" bordered column={{ xs: 1, sm: 2 }}>
        <Descriptions.Item label="状态"><ExecutionStatus status={execution.status} /></Descriptions.Item>
        <Descriptions.Item label="配置版本 ID"><CopyableText label="配置版本 ID" value={execution.templateVersionId} /></Descriptions.Item>
        <Descriptions.Item label="目标租户 ID"><CopyableText label="目标租户 ID" value={execution.tenantId} /></Descriptions.Item>
        <Descriptions.Item label="目标应用 ID"><CopyableText label="目标应用 ID" value={execution.appId} /></Descriptions.Item>
        {execution.asyncJobId ? <Descriptions.Item label="异步任务 ID"><CopyableText label="异步任务 ID" value={execution.asyncJobId} /></Descriptions.Item> : null}
        <Descriptions.Item label="创建时间">{formatDateTime(execution.createdAt)}</Descriptions.Item>
        <Descriptions.Item label="开始时间">{formatDateTime(execution.startedAt)}</Descriptions.Item>
        <Descriptions.Item label="结束时间">{formatDateTime(execution.finishedAt)}</Descriptions.Item>
      </Descriptions>
      {execution.errorSummary ? (
        <Alert type="error" showIcon message="初始化失败" description={execution.errorSummary} />
      ) : null}
      {counts.length > 0 ? (
        <Descriptions size="small" title="初始化结果" bordered column={{ xs: 1, sm: 2 }} items={counts.map(([key, label]) => ({
          key,
          label,
          children: String(execution.summary[key])
        }))} />
      ) : null}
      {Object.keys(execution.summary).length > 0 ? (
        <Collapse size="small" items={[{
          key: 'summary',
          label: '执行摘要原文',
          children: <pre style={{ margin: 0, whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>{JSON.stringify(execution.summary, null, 2)}</pre>
        }]} />
      ) : null}
    </Space>
  );
}

const executionStatusPresentation = {
  PENDING: { color: 'default', label: '待执行' },
  RUNNING: { color: 'processing', label: '执行中' },
  SUCCEEDED: { color: 'success', label: '已完成' },
  FAILED: { color: 'error', label: '执行失败' }
};

function ExecutionStatus({ status }: { status: IamTenantAppInitializationExecution['status'] }) {
  const presentation = executionStatusPresentation[status];
  return <Tag color={presentation?.color}>{presentation?.label ?? status}</Tag>;
}
