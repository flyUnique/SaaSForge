import { choiceGroupLabel } from '../../shared/design/choiceGroupLabel';
import { CopyableText } from '../../shared/design/CopyableText';
import { ConsoleTabs } from '../../shared/design/ConsoleTabs';
import { CredentialSelect } from '../credentials/CredentialSelect';
import { useConfirmAction, useFeedback } from '../../shared/design/useFeedback';
import { useConsoleTab } from '../../shared/hooks/useConsoleTab';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { DetailDrawer as Drawer } from '../../shared/design/DetailDrawer';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { MetadataVersionsAction } from '../metadata-change/MetadataVersionsAction';
import { EditOutlined, PlusOutlined, ReloadOutlined } from '@ant-design/icons';
import { Alert, Button, Descriptions, Form, Input, InputNumber, Select, Segmented, Space, Switch, Tag, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useCallback, useEffect, useRef, useState } from 'react';

import type {
  PublishSandboxProfileConfigPayload,
  PublishSandboxProviderRouteConfigPayload,
  PublishSandboxTemplateConfigPayload,
  SandboxConfigCatalog,
  SandboxConfigScope,
  SandboxProfileConfig,
  SandboxProviderRouteConfig,
  SandboxTemplateConfig
} from '../../entities/sandbox-config/types';
import type {
  SandboxProviderDescriptor,
  SandboxRouteCheckResult
} from '../../entities/sandbox-config/types';
import { PermissionGate } from '../../features/permissions/PermissionGate';
import { usePermissionRequirement } from '../../features/permissions/usePermission';
import { ApiError } from '../../shared/api/httpClient';
import {
  listSandboxConfigCatalog,
  listSandboxProviders,
  validateSandboxProviderRoute,
  testSandboxProviderConnection,
  publishSandboxProfileConfig,
  publishSandboxProviderRouteConfig,
  publishSandboxTemplateConfig
} from '../../shared/api/sandboxConfigApi';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';
import { formatJsonPreview } from '../../shared/utils/jsonFormatting';
import {
  DraftRouteGuard,
  useDraftNavigationGuard
} from '../../shared/hooks/useDraftNavigationGuard';

type SandboxConfigKind = 'template' | 'profile' | 'providerRoute';

type SandboxConfigRecord =
  | SandboxTemplateConfig
  | SandboxProfileConfig
  | SandboxProviderRouteConfig;

type DrawerState =
  | { open: false }
  | {
      open: true;
      kind: SandboxConfigKind;
      mode: 'create' | 'edit' | 'newVersion';
      record: SandboxConfigRecord | null;
    };

type FormValues = {
  code?: string;
  version?: number;
  metadataScope?: SandboxConfigScope;
  templateSnapshot?: string;
  templateSelection?: string;
  templateScope?: SandboxConfigScope;
  templateCode?: string;
  templateVersion?: number;
  ttlSeconds?: string;
  networkAllowed?: boolean;
  backgroundProcessAllowed?: boolean;
  providerCode?: string;
  protocolVersion?: string;
  routeValues?: Record<string, string>;
  credentialId?: string;
  enabled?: boolean;
  expectedVersionNo?: string;
};

const emptyCatalog: SandboxConfigCatalog = {
  templates: [],
  profiles: [],
  providerRoutes: []
};

const scopeOptions = [
  { label: '全局共享', value: 'GLOBAL' },
  { label: '应用共享', value: 'APP' }
];

const routeFieldPlaceholders = new Map<string, string>([
  ['functionCode', 'sandbox.protocol.dispatch'],
  ['runtimeCredentialReference', '服务端预注册的 Runtime 凭据引用'],
  ['workspaceBinding', '例如 durable-workspace-v1'],
  ['controlBaseUri', 'https://api.e2b.app'],
  ['apiBaseUri', 'https://sandbox.example.com'],
  ['runtimeProfile', '例如 local-docker'],
  ['runtimeImageDigest', 'sha256: 后接 64 位十六进制摘要'],
  ['runtimePort', '1–65535，填写实际 Runtime 监听端口'],
  ['namespace', '例如 sandbox-dev'],
  ['templateId', '已构建的 E2B Template ID']
]);

const operationFailures = {
  validate: '配置校验失败',
  probe: '测试连接失败',
  reload: '重新载入失败，草稿仍保留',
  publish: '沙箱配置发布失败'
};
type SandboxOperation = keyof typeof operationFailures;

export function SandboxConfiguration() {
  const [tab, setTab] = useConsoleTab<string>(['templates', 'profiles', 'providerRoutes'], 'templates');
  const requests = useRequestEpoch();
  const { message } = useFeedback();
  const confirm = useConfirmAction();
  const [form] = Form.useForm<FormValues>();
  const [catalog, setCatalog] = useState<SandboxConfigCatalog>(emptyCatalog);
  const [loading, setLoading] = useState(false);
  const [listError, setListError] = useState<string>();
  const [drawer, setDrawer] = useState<DrawerState>({ open: false });
  const [providers, setProviders] = useState<SandboxProviderDescriptor[]>([]);
  const [conflict, setConflict] = useState(false);
  const [checkResult, setCheckResult] = useState<SandboxRouteCheckResult>();
  const [operation, setOperation] = useState<SandboxOperation>();
  const draftRevision = useRef(0);
  const providerCode = Form.useWatch('providerCode', form);
  const routeScope = Form.useWatch('metadataScope', form);
  const templateScope = Form.useWatch('templateScope', form);
  const templateCode = Form.useWatch('templateCode', form);
  const templateVersion = Form.useWatch('templateVersion', form);
  const routeEnabled = Form.useWatch('enabled', form);
  const routeAuthMode = Form.useWatch(['routeValues', 'authMode'], form);
  const credentialField = sandboxControlCredentialField(providerCode);
  const disablingRoute =
    drawer.open &&
    drawer.kind === 'providerRoute' &&
    drawer.mode === 'edit' &&
    drawer.record !== null &&
    routeEnabled === false;
  const provider = providers.find((item) => item.providerCode === providerCode);
  const editedRoute =
    drawer.open && drawer.mode === 'edit' && drawer.kind === 'providerRoute'
      ? (drawer.record as SandboxProviderRouteConfig)
      : undefined;
  const selectedTemplate = catalog.templates.find(
    (template) =>
      template.metadataScope === templateScope &&
      template.code === templateCode &&
      template.version === templateVersion
  );
  const selectableTemplates = catalog.templates.filter(
    (template) =>
      templateCompatibleWithRoute(template, routeScope) &&
      (template.enabled ||
        (editedRoute !== undefined &&
          template.metadataScope === editedRoute.templateScope &&
          template.code === editedRoute.templateCode &&
          template.version === editedRoute.templateVersion))
  );
  const canManage = usePermissionRequirement({
    permissions: ['sandbox:config:manage']
  });
  const editor = useEditorInteraction({
    open: drawer.open, identity: canManage ? drawer : undefined, onClose: closeDrawer
  });
  const { dirty, pending, close: requestClose } = editor;
  const navigationGuard = useDraftNavigationGuard(dirty || pending, undefined, { pending });

  const load = useCallback(async () => {
    const isCurrent = requests.begin('load');
    setLoading(true);
    setListError(undefined);
    try {
      const [nextCatalog, nextProviders] = await Promise.all([
        listSandboxConfigCatalog(),
        listSandboxProviders()
      ]);
      if (!isCurrent()) return;
      setCatalog(nextCatalog);
      setProviders(nextProviders);
    } catch (error) {
      if (!isCurrent()) return;
      setCatalog(emptyCatalog);
      setListError(resolveErrorMessage(error, '沙箱配置加载失败'));
    } finally {
      if (isCurrent()) setLoading(false);
    }
  }, [requests]);

  useEffect(() => {
    void load();
  }, [load]);

  function openCreate(kind: SandboxConfigKind) {
    const firstProvider = kind === 'providerRoute' ? providers[0] : undefined;
    const metadataScope = firstProvider
      ? preferredRouteScope(firstProvider.allowedScopes)
      : 'APP';
    const template =
      kind === 'providerRoute'
        ? preferredTemplate(catalog.templates, metadataScope)
        : undefined;
    form.resetFields();
    form.setFieldsValue({
      ...defaultFormValues(kind),
      ...(kind === 'providerRoute' && firstProvider
        ? {
            providerCode: firstProvider.providerCode,
            metadataScope,
            ...templateFormValues(template),
            routeValues: routeValues(firstProvider.initialRouteSnapshot)
          }
        : {})
    });
    setConflict(false);
    setCheckResult(undefined);
    setDrawer({ open: true, kind, mode: 'create', record: null });
  }

  function openEdit(kind: SandboxConfigKind, record: SandboxConfigRecord) {
    form.resetFields();
    form.setFieldsValue(recordFormValues(kind, record));
    setConflict(false);
    setCheckResult(undefined);
    setDrawer({ open: true, kind, mode: 'edit', record });
  }

  function openNewVersion(
    kind: SandboxConfigKind,
    record: SandboxConfigRecord
  ) {
    const copiedValues = recordFormValues(kind, record);
    const copiedTemplate =
      kind === 'providerRoute'
        ? catalog.templates.find(
            (template) =>
              template.metadataScope === copiedValues.templateScope &&
              template.code === copiedValues.templateCode &&
              template.version === copiedValues.templateVersion
          )
        : undefined;
    form.resetFields();
    form.setFieldsValue({
      ...copiedValues,
      ...(kind === 'providerRoute' && !copiedTemplate?.enabled
        ? templateFormValues(preferredTemplate(catalog.templates, record.metadataScope))
        : {}),
      version: record.version + 1,
      expectedVersionNo: '0'
    });
    setConflict(false);
    setCheckResult(undefined);
    setDrawer({ open: true, kind, mode: 'newVersion', record });
  }

  function selectTemplate(value?: string) {
    const template = catalog.templates.find(
      (candidate) => templateSelectionKey(candidate) === value
    );
    form.setFieldsValue(templateFormValues(template));
  }

  function ensureTemplateForScope(metadataScope: SandboxConfigScope) {
    const current = catalog.templates.find(
      (template) =>
        template.metadataScope === form.getFieldValue('templateScope') &&
        template.code === form.getFieldValue('templateCode') &&
        template.version === form.getFieldValue('templateVersion')
    );
    if (current?.enabled && templateCompatibleWithRoute(current, metadataScope)) {
      return;
    }
    form.setFieldsValue(
      templateFormValues(preferredTemplate(catalog.templates, metadataScope))
    );
  }

  function closeDrawer() {
    form.resetFields();
    setConflict(false);
    setCheckResult(undefined);
    setDrawer({ open: false });
  }

  function routeRequest(values: FormValues) {
    const descriptor = providers.find(
      (item) => item.providerCode === values.providerCode
    );
    if (!descriptor)
      throw new Error('执行服务未装配，请选择可用服务或联系管理员');
    const materialField = sandboxControlCredentialField(descriptor.providerCode);
    const materialRequired = materialField !== undefined && ((descriptor.providerCode === 'e2b' || descriptor.providerCode === 'cloud-function') || values.routeValues?.authMode === 'API_KEY');
    const fields = Object.fromEntries(
      descriptor.routeFields.flatMap((field) => {
        const value = field.name === materialField
          ? (materialRequired ? (descriptor.providerCode === 'cloud-function' ? 'managed-runtime' : 'managed-control') : undefined)
          : values.routeValues?.[field.name]?.trim();
        return value ? [[field.name, value]] : [];
      })
    );
    const testingNewCloudCredential = descriptor.providerCode === 'cloud-function' && Boolean(values.credentialId);
    return {
      metadataScope: requiredScope(values.metadataScope, '请选择路由作用域'),
      templateScope: requiredScope(values.templateScope, '请选择模板作用域'),
      templateCode: requiredTrim(values.templateCode),
      templateVersion: requiredPositiveInteger(
        values.templateVersion,
        '请填写有效模板版本'
      ),
      providerCode: descriptor.providerCode,
      protocolVersion: descriptor.protocolVersion,
      routeSnapshot: editedRoute?.routeSnapshot ?? JSON.stringify(fields),
      ...(materialRequired && values.credentialId ? { credentialId: values.credentialId } : {}),
      ...(materialField && editedRoute && !testingNewCloudCredential ? { routeId: editedRoute.id } : {})
    };
  }

  // Keep the invoking button focusable while validation runs and a nested confirmation opens.
  // Ant's loading state suppresses clicks, and runOperation also guards the submission lock.
  function operationProps(kind: SandboxOperation, blocked = false) {
    const loading = pending && operation === kind;
    const unavailable = !canManage || blocked;
    return {
      loading,
      'aria-busy': loading,
      'aria-disabled': unavailable || pending,
      disabled: unavailable || (pending && !loading)
    };
  }

  function runOperation(kind: SandboxOperation, perform: (isCurrent: () => boolean) => Promise<void>) {
    if (!drawer.open || !canManage || editor.isLocked()) return;
    setOperation(kind);
    setCheckResult(undefined);
    const revision = draftRevision.current;
    return editor.submit(async ownsDrawer => {
      const isCurrent = () => ownsDrawer() && draftRevision.current === revision;
      if (!isCurrent()) return;
      try {
        await perform(isCurrent);
      } catch (error) {
        if (!isCurrent()) return;
        if (error && typeof error === 'object' && 'errorFields' in error) throw error;
        setCheckResult(undefined);
        editor.setError(resolveErrorMessage(error, operationFailures[kind]));
      }
    }, form);
  }

  function checkRoute(connection: boolean) {
    return runOperation(connection ? 'probe' : 'validate', async isCurrent => {
      const values = await form.validateFields([
        'metadataScope',
        'templateSelection',
        'templateScope',
        'templateCode',
        'templateVersion',
        'providerCode',
        'credentialId',
        ...(provider?.routeFields.filter((field) => field.name !== credentialField).map((field) => ['routeValues', field.name]) ??
          [])
      ]);
      if (!isCurrent()) return;
      const result = await (
        connection
          ? testSandboxProviderConnection
          : validateSandboxProviderRoute
      )(routeRequest(values));
      if (isCurrent()) setCheckResult(result);
    });
  }

  function reloadDraft() {
    if (!drawer.open || drawer.mode !== 'edit' || !drawer.record || !conflict) return;
    const { kind, record } = drawer;
    return runOperation('reload', async isCurrent => {
      const approved = await confirm({
        title: '重新载入最新配置？',
        content: '这将放弃当前草稿。',
        okText: '放弃草稿并载入',
        cancelText: '继续编辑',
        danger: true
      });
      if (!approved || !isCurrent()) return;
      const latest = await listSandboxConfigCatalog();
      if (!isCurrent()) return;
      const records =
        kind === 'template'
          ? latest.templates
          : kind === 'profile'
            ? latest.profiles
            : latest.providerRoutes;
      const next = records.find(
        item => item.id === record.id && item.code === record.code &&
          item.version === record.version && item.metadataScope === record.metadataScope
      );
      if (!next) throw new Error('原配置已不存在，请关闭后重新选择配置');
      setCatalog(latest);
      openEdit(kind, next);
    });
  }

  function confirmAndPublish() {
    if (!drawer.open || conflict) return;
    return runOperation('publish', async isCurrent => {
      const values = await form.validateFields();
      if (!isCurrent()) return;
      const code = values.code?.trim();
      if (!code) {
        editor.setError('请填写配置编码');
        return;
      }
      const version = values.version;
      if (!version || !Number.isInteger(version) || version <= 0) {
        editor.setError('请填写有效配置版本');
        return;
      }
      const storedRoute = disablingRoute
        ? (drawer.record as SandboxProviderRouteConfig)
        : undefined;
      const routeToCheck = drawer.kind === 'providerRoute' && !storedRoute ? routeRequest(values) : undefined;
      const route = storedRoute
        ? {
            providerCode: storedRoute.providerCode,
            protocolVersion: storedRoute.protocolVersion,
            routeSnapshot: storedRoute.routeSnapshot
          }
        : routeToCheck;
      const payload = publishPayload(
        drawer.kind,
        {
          ...values,
          expectedVersionNo:
            drawer.mode === 'edit' ? (drawer.record?.versionNo ?? '0') : '0'
        },
        route
      );
      if (routeToCheck) {
        const result = await validateSandboxProviderRoute(routeToCheck);
        if (!isCurrent()) return;
        if (!result.valid) {
          editor.setError(result.safeMessage || '配置校验失败');
          return;
        }
      }
      const approved = await confirm({
        title: '确认发布沙箱配置？',
        content: '将写入沙箱配置元数据，后续沙箱创建会按启用版本和路由选择使用。已有运行中实例不被回写修改。',
        okText: '确认发布'
      });
      if (!approved || !isCurrent()) return;
      try {
        await publish(drawer.kind, code, version, payload);
      } catch (error) {
        if (!isCurrent()) return;
        if (!(error instanceof ApiError && error.status === 409)) throw error;
        if (drawer.mode === 'edit') setConflict(true);
        else editor.setError('配置发布冲突，草稿已保留。请检查配置编码和版本，修改后再发布。');
        return;
      }
      if (!isCurrent()) return;
      message.success('沙箱配置已发布');
      closeDrawer();
      await load();
    });
  }

  return (
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      {navigationGuard.hasRouter && (
        <DraftRouteGuard blocked={dirty || pending} pending={pending} />
      )}
      <ConsolePageHeader
        title="沙箱配置"
        description="默认应用共享，跨应用复用时可选全局共享。创建实例时按编码和版本优先选用当前应用配置，缺少时使用全局配置。停用应用配置会阻止回退，已有实例继续使用创建时的配置。"
      />

      <ConsoleTabs tabListLabel="沙箱配置" activeKey={tab} onChange={setTab}
        items={[
          {
            key: 'templates',
            label: '模板配置',
            children: (
              <DataTableShell
                recordLayout={{ title: 'code', status: 'enabled', fields: ['version', 'metadataScope'] }}
                ariaLabel="模板配置"
                toolbar={
                  <Space>
                    <Button
                      icon={<ReloadOutlined aria-hidden />}
                      loading={loading}
                      onClick={load}
                    >
                      刷新
                    </Button>
                    {canManage ? (
                      <PermissionGate permissions={['sandbox:config:manage']}>
                        <Button
                          type="primary"
                          icon={<PlusOutlined aria-hidden />}
                          onClick={() => openCreate('template')}
                        >
                          新建模板
                        </Button>
                      </PermissionGate>
                    ) : null}
                  </Space>
                }
                columns={templateColumns(canManage, openEdit, openNewVersion, () => void load())}
                dataSource={catalog.templates}
                loading={loading}
                error={listError}
                onRetry={load}
                scrollX={860}
              />
            )
          },
          {
            key: 'profiles',
            label: '资源配置',
            children: (
              <DataTableShell
                recordLayout={{ title: 'code', status: 'enabled', fields: ['version', 'ttlSeconds'] }}
                ariaLabel="资源配置"
                toolbar={
                  <Space>
                    <Button
                      icon={<ReloadOutlined aria-hidden />}
                      loading={loading}
                      onClick={load}
                    >
                      刷新
                    </Button>
                    {canManage ? (
                      <PermissionGate permissions={['sandbox:config:manage']}>
                        <Button
                          type="primary"
                          icon={<PlusOutlined aria-hidden />}
                          onClick={() => openCreate('profile')}
                        >
                          新建资源配置
                        </Button>
                      </PermissionGate>
                    ) : null}
                  </Space>
                }
                columns={profileColumns(canManage, openEdit, openNewVersion, () => void load())}
                dataSource={catalog.profiles}
                loading={loading}
                error={listError}
                onRetry={load}
                scrollX={1040}
              />
            )
          },
          {
            key: 'providerRoutes',
            label: '执行路由',
            children: (
              <DataTableShell
                recordLayout={{ title: 'code', status: 'enabled', fields: ['providerCode', 'version'] }}
                ariaLabel="执行路由"
                toolbar={
                  <Space>
                    <Button
                      icon={<ReloadOutlined aria-hidden />}
                      loading={loading}
                      onClick={load}
                    >
                      刷新
                    </Button>
                    {canManage ? (
                      <PermissionGate permissions={['sandbox:config:manage']}>
                        <Button
                          type="primary"
                          icon={<PlusOutlined aria-hidden />}
                          onClick={() => openCreate('providerRoute')}
                        >
                          新建执行路由
                        </Button>
                      </PermissionGate>
                    ) : null}
                  </Space>
                }
                columns={providerRouteColumns(
                  canManage,
                  openEdit,
                  openNewVersion,
                  () => void load()
                )}
                dataSource={catalog.providerRoutes}
                loading={loading}
                error={listError}
                onRetry={load}
                scrollX={1120}
              />
            )
          }
        ]}
      />

      <Drawer
        title={
          drawer.open
            ? `${
                drawer.mode === 'create'
                  ? '新建'
                  : drawer.mode === 'newVersion'
                    ? '新建版本：'
                    : canManage
                      ? '编辑'
                      : '查看'
              }${kindLabel(drawer.kind)}`
            : ''
        }
        width={736}
        open={drawer.open}
        onClose={requestClose}
        closable={!pending}
        maskClosable={!pending}
        destroyOnHidden
        footer={drawer.open ? <>
          {editor.error && <Alert type="error" showIcon message={editor.error}
            style={{ marginBottom: 8, overflowWrap: 'anywhere', maxHeight: '25dvh', overflowY: 'auto' }} />}
          {conflict && <Alert type="warning" showIcon
            message="配置已被他人更新，草稿已保留。请重新载入最新配置后再发布。"
            action={<Button aria-label="重新载入最新配置" onClick={reloadDraft} {...operationProps('reload')}>
              重新载入最新配置
            </Button>}
            style={{ marginBottom: 8 }}
          />}
          <Space wrap>
            <Button aria-label={canManage ? '关闭编辑' : '关闭详情'} disabled={pending} onClick={requestClose}>关闭</Button>
            {canManage && <Button type="primary" aria-label="发布"
              {...operationProps('publish', conflict || (drawer.kind === 'providerRoute' && !provider && !disablingRoute))}
              onClick={() => void confirmAndPublish()}>发布</Button>}
          </Space>
        </> : undefined}
      >
        {drawer.open && !canManage ? (
          <Alert
            type="info"
            showIcon
            message="当前账号仅可查看；发布需要 sandbox:config:manage 权限"
            style={{ marginBottom: 16 }}
          />
        ) : null}
        {canManage && drawer.open && drawer.record && drawer.mode === 'edit' ? (
          <Descriptions bordered size="small" column={{ xs: 1, sm: 2 }} style={{ marginBottom: 16 }} styles={{ content: { overflowWrap: 'anywhere' } }}>
            <Descriptions.Item label="更新时间">
              {drawer.record.updatedAt}
            </Descriptions.Item>
            <Descriptions.Item label="更新主体">
              {actorText(drawer.record)}
            </Descriptions.Item>
            <Descriptions.Item label="作用域">
              {scopeTag(drawer.record.metadataScope)}
            </Descriptions.Item>
            <Descriptions.Item label="当前选用规则">
              {effectiveText(
                drawer.record,
                drawer.kind === 'template'
                  ? catalog.templates
                  : drawer.kind === 'profile'
                    ? catalog.profiles
                    : catalog.providerRoutes
              )}
            </Descriptions.Item>
          </Descriptions>
        ) : null}

        {drawer.open && !canManage && drawer.record ? <SandboxReadonlyRecord kind={drawer.kind} record={drawer.record} records={drawer.kind === 'template' ? catalog.templates : drawer.kind === 'profile' ? catalog.profiles : catalog.providerRoutes} /> : canManage ? <Form
          scrollToFirstError={{ focus: true }} form={form}
          layout="vertical"
          disabled={!canManage || pending}
          onValuesChange={() => {
            editor.markDirty();
            editor.setError(undefined);
            setCheckResult(undefined);
            draftRevision.current += 1;
          }}
        >
          <Space wrap style={{ width: '100%' }}>
            <Form.Item
              name="code"
              label="配置编码"
              rules={[
                { required: true, message: '请输入配置编码' },
                {
                  pattern: /^[a-zA-Z][a-zA-Z0-9._-]*$/,
                  message: '需以字母开头，仅含字母、数字、点、下划线或中划线'
                }
              ]}
              style={{ minWidth: 280 }}
            >
              <Input
                placeholder="file-parse-python"
                disabled={pending || (drawer.open && (drawer.mode === 'edit' || drawer.mode === 'newVersion'))}
              />
            </Form.Item>
            <Form.Item
              name="version"
              label="配置版本"
              rules={[
                { required: true, message: '请输入配置版本' },
                {
                  validator: (_, value) => {
                    const minimum =
                      drawer.open && drawer.mode === 'newVersion'
                        ? (drawer.record?.version ?? 0) + 1
                        : 1;
                    return Number.isInteger(value) && value >= minimum
                      ? Promise.resolve()
                      : Promise.reject(
                          new Error(
                            drawer.open && drawer.mode === 'newVersion'
                              ? `新版本必须大于 ${drawer.record?.version ?? 0}`
                              : '配置版本必须为正整数'
                          )
                        );
                  }
                }
              ]}
              style={{ minWidth: 140 }}
            >
              <InputNumber
                min={
                  drawer.open && drawer.mode === 'newVersion'
                    ? (drawer.record?.version ?? 0) + 1
                    : 1
                }
                precision={0}
                style={{ width: '100%' }}
                disabled={pending || (drawer.open && drawer.mode === 'edit')}
              />
            </Form.Item>
            <Form.Item
              {...choiceGroupLabel}
              name="metadataScope"
              label="作用域"
              rules={[{ required: true, message: '请选择作用域' }]}
              style={{ minWidth: 220 }}
            >
              <Segmented aria-label="作用域"
                options={
                  drawer.open && drawer.kind === 'providerRoute' && provider
                    ? scopeOptions.filter((option) =>
                        provider.allowedScopes.includes(
                          option.value as SandboxConfigScope
                        )
                      )
                    : scopeOptions
                }
                disabled={pending || (drawer.open && (drawer.mode === 'edit' || drawer.mode === 'newVersion'))}
                onChange={(value) => {
                  if (drawer.open && drawer.kind === 'providerRoute') {
                    form.setFieldValue('credentialId', undefined);
                    ensureTemplateForScope(value as SandboxConfigScope);
                  }
                }}
              />
            </Form.Item>
          </Space>

          {drawer.open && drawer.kind === 'providerRoute' ? (
            <>
              <Form.Item
                name="templateSelection"
                label="绑定模板版本"
                rules={[{ required: true, message: '请选择已启用模板版本' }]}
              >
                <Select
                  disabled={pending || drawer.mode === 'edit'}
                  placeholder="请选择当前路由可见且已启用的模板版本"
                  options={selectableTemplates.map((template) => ({
                    value: templateSelectionKey(template),
                    label: `${scopeLabel(template.metadataScope)} / ${template.code} / v${template.version}${template.enabled ? '' : '（已禁用，仅可停用路由）'}`
                  }))}
                  onChange={selectTemplate}
                />
              </Form.Item>
              <Form.Item name="templateScope" hidden>
                <Input />
              </Form.Item>
              <Form.Item name="templateCode" hidden>
                <Input />
              </Form.Item>
              <Form.Item name="templateVersion" hidden>
                <InputNumber />
              </Form.Item>
              {selectedTemplate ? (
                <Descriptions
                  size="small"
                  column={1}
                  style={{ marginBottom: 16 }}
                >
                  <Descriptions.Item label="绑定模板摘要">
                    {selectedTemplate.digest
                      ? <CopyableText code label="绑定模板摘要" value={selectedTemplate.digest} />
                      : '—'}
                  </Descriptions.Item>
                </Descriptions>
              ) : (
                <Alert
                  type="warning"
                  showIcon
                  message="当前作用域没有可绑定的已启用模板版本，请先发布模板。"
                  style={{ marginBottom: 16 }}
                />
              )}
              <Form.Item
                name="providerCode"
                label="执行服务"
                rules={[{ required: true, message: '请选择执行服务' }]}
              >
                <Select
                  disabled={pending || drawer.mode === 'edit'}
                  options={providers.map((item) => ({
                    value: item.providerCode,
                    label:
                      item.providerCode === 'cloud-function'
                        ? '云函数'
                        : item.providerCode === 'e2b'
                          ? 'E2B'
                          : item.providerCode
                  }))}
                  onChange={(value: string) => {
                    const selected = providers.find(
                      (item) => item.providerCode === value
                    );
                    form.setFieldValue('credentialId', undefined);
                    form.setFieldValue(
                      'routeValues',
                      selected ? routeValues(selected.initialRouteSnapshot) : {}
                    );
                    if (
                      selected &&
                      !selected.allowedScopes.includes(routeScope ?? 'APP')
                    ) {
                      const metadataScope = preferredRouteScope(selected.allowedScopes);
                      form.setFieldValue('metadataScope', metadataScope);
                      ensureTemplateForScope(metadataScope);
                    }
                  }}
                />
              </Form.Item>
              {provider ? (
                <>
                  <Typography.Paragraph type="secondary">
                    执行协议自动匹配：{provider.protocolVersion}
                  </Typography.Paragraph>
                  <Typography.Paragraph type="secondary">
                    声明支持的操作：
                    {provider.supportedOperations?.join('、') ||
                      '未声明，请确认服务能力'}
                  </Typography.Paragraph>
                  {provider.routeFields.filter((field) => field.name !== credentialField).map((field) => (
                    <Form.Item
                      key={field.name}
                      name={['routeValues', field.name]}
                      label={field.label}
                      rules={[
                        {
                          required:
                            drawer.mode !== 'edit' &&
                            field.required,
                          whitespace: true,
                          message: `请输入${field.label}`
                        }
                      ]}
                    >
                      {(field.options?.length ?? 0) > 0 ? (
                        <Select
                          disabled={pending || drawer.mode === 'edit'}
                          options={field.options.map((option) => ({
                            value: option,
                            label:
                              field.name === 'authMode' && option === 'NONE'
                                ? 'NONE（本地无密钥）'
                                : field.name === 'authMode' &&
                                    option === 'API_KEY'
                                  ? 'API_KEY（托管凭据）'
                                  : option
                          }))}
                          onChange={(value: string) => {
                            if (field.name === 'authMode' && value === 'NONE') {
                              form.setFieldValue('credentialId', undefined);
                            }
                          }}
                        />
                      ) : (
                        <Input
                          disabled={pending || drawer.mode === 'edit'}
                          placeholder={
                            provider.providerCode === 'opensandbox' &&
                            field.name === 'apiBaseUri'
                              ? 'http://127.0.0.1:18088'
                              : routeFieldPlaceholders.get(field.name)
                          }
                        />
                      )}
                    </Form.Item>
                  ))}
                  {credentialField && (provider.providerCode === 'e2b' || provider.providerCode === 'cloud-function' || routeAuthMode === 'API_KEY') && (
                    drawer.mode === 'edit' && provider.providerCode !== 'cloud-function' ? (
                      <Typography.Paragraph type="secondary">
                        控制面凭据随已发布路由版本固定。
                      </Typography.Paragraph>
                    ) : (
                      <Form.Item name="credentialId" label={provider.providerCode === 'cloud-function' ? 'Runtime Bearer' : '控制面 API Key'} preserve={false}
                        extra={drawer.mode === 'edit' ? '底层函数目标修订变化时，显式选择新目标的 Runtime Bearer。' : undefined}
                        rules={[{ required: drawer.mode !== 'edit', message: '请选择路由凭据' }]}>
                        <CredentialSelect disabled={pending} key={`${provider.providerCode}-${routeScope}`} scope={routeScope === 'GLOBAL' ? 'platform' : 'app'}
                          kinds={provider.providerCode === 'cloud-function' ? ['BEARER_TOKEN'] : ['API_KEY']}
                          label={provider.providerCode === 'cloud-function' ? 'Runtime Bearer' : '控制面 API Key'} />
                      </Form.Item>
                    )
                  )}
                  <Typography.Paragraph type="secondary">
                    仅配置已授权的执行目标。连接测试执行只读探测，不创建沙箱；测试成功不代表后续任务一定执行成功。
                  </Typography.Paragraph>
                  <Space style={{ marginBottom: 16 }}>
                    <Button
                      aria-label="校验配置"
                      onClick={() => void checkRoute(false)}
                      {...operationProps('validate')}
                    >
                      校验配置
                    </Button>
                    <Button
                      aria-label="测试连接"
                      onClick={() => void checkRoute(true)}
                      {...operationProps('probe')}
                    >
                      测试连接
                    </Button>
                  </Space>
                </>
              ) : (
                <Alert
                  type="warning"
                  message="当前执行服务未装配，请选择可用服务或联系管理员。"
                />
              )}
              {disablingRoute && (
                <Alert
                  type="info"
                  showIcon
                  message="禁用仅更新启用状态，保留原执行服务、协议和路由配置；其他草稿修改不会发布。"
                  style={{ marginBottom: 16 }}
                />
              )}
              {checkResult && (
                <Alert
                  showIcon
                  type={
                    checkResult.valid && checkResult.healthy !== false
                      ? 'success'
                      : 'error'
                  }
                  message={checkResult.safeMessage}
                  style={{ marginBottom: 16 }}
                />
              )}
            </>
          ) : drawer.open && drawer.kind === 'template' ? (
            <TemplateFields editing={drawer.mode === 'edit'} />
          ) : (
            <ProfileFields
              visible={drawer.open && drawer.kind === 'profile'}
              editing={pending || (drawer.open && drawer.mode === 'edit')}
            />
          )}

          <Space wrap style={{ width: '100%' }}>
            {drawer.open ? (
              <Form.Item
                name="enabled"
                label="启用"
                valuePropName="checked"
                style={{ minWidth: 120 }}
              >
                <Switch />
              </Form.Item>
            ) : null}
          </Space>
        </Form> : null}
        {canManage && drawer.open && drawer.record && (
          <details>
            <summary>只读诊断</summary>
            <Descriptions column={1} size="small">
              <Descriptions.Item label="数据版本">
                {drawer.record.versionNo}
              </Descriptions.Item>
              <Descriptions.Item label="配置 ID">
                {drawer.record.id}
              </Descriptions.Item>
              {drawer.record.digest && (
                <Descriptions.Item label="配置摘要">
                  {drawer.record.digest}
                </Descriptions.Item>
              )}
              {drawer.kind === 'providerRoute' && (
                <>
                  <Descriptions.Item label="执行服务编码">
                    {(drawer.record as SandboxProviderRouteConfig).providerCode}
                  </Descriptions.Item>
                  <Descriptions.Item label="已发布协议">
                    {
                      (drawer.record as SandboxProviderRouteConfig)
                        .protocolVersion
                    }
                  </Descriptions.Item>
                  <Descriptions.Item label="路由摘要">
                    {(drawer.record as SandboxProviderRouteConfig)
                      .routeDigest ?? '-'}
                  </Descriptions.Item>
                  <Descriptions.Item label="已发布路由">
                    {
                      (drawer.record as SandboxProviderRouteConfig)
                        .routeSnapshot
                    }
                  </Descriptions.Item>
                </>
              )}
            </Descriptions>
          </details>
        )}
      </Drawer>
    </Space>
  );
}

function SandboxReadonlyRecord({ kind, record, records }: { kind: SandboxConfigKind; record: SandboxConfigRecord; records: SandboxConfigRecord[] }) {
  return <Space direction="vertical" size={16} style={{ width: '100%' }}>
    <Descriptions bordered column={{ xs: 1, sm: 2 }} size="small" styles={{ content: { overflowWrap: 'anywhere' } }}>
      <Descriptions.Item label="配置编码">{record.code}</Descriptions.Item>
      <Descriptions.Item label="配置版本">{record.version}</Descriptions.Item>
      <Descriptions.Item label="作用域">{scopeTag(record.metadataScope)}</Descriptions.Item>
      <Descriptions.Item label="所属 App ID">{record.appId ?? '—'}</Descriptions.Item>
      <Descriptions.Item label="启用状态">{enabledTag(record.enabled)}</Descriptions.Item>
      <Descriptions.Item label="当前选用规则">{effectiveText(record, records)}</Descriptions.Item>
      <Descriptions.Item label="配置 ID">{record.id}</Descriptions.Item>
      <Descriptions.Item label="数据版本">{record.versionNo}</Descriptions.Item>
      <Descriptions.Item label="配置摘要" span="filled">{record.digest ?? '—'}</Descriptions.Item>
      <Descriptions.Item label="发布时间">{record.publishedAt}</Descriptions.Item>
      <Descriptions.Item label="创建时间">{record.createdAt}</Descriptions.Item>
      <Descriptions.Item label="创建主体">{record.createdById ? `${record.createdByType}:${record.createdById}` : record.createdByType}</Descriptions.Item>
      <Descriptions.Item label="更新时间">{record.updatedAt}</Descriptions.Item>
      <Descriptions.Item label="更新主体">{actorText(record)}</Descriptions.Item>
      {kind === 'profile' && <>
        <Descriptions.Item label="有效期（秒）">{(record as SandboxProfileConfig).ttlSeconds}</Descriptions.Item>
        <Descriptions.Item label="允许访问网络">{booleanText((record as SandboxProfileConfig).networkAllowed)}</Descriptions.Item>
        <Descriptions.Item label="允许后台进程">{booleanText((record as SandboxProfileConfig).backgroundProcessAllowed)}</Descriptions.Item>
      </>}
      {kind === 'providerRoute' && <>
        <Descriptions.Item label="模板作用域">{scopeTag((record as SandboxProviderRouteConfig).templateScope)}</Descriptions.Item>
        <Descriptions.Item label="模板 App ID">{(record as SandboxProviderRouteConfig).templateAppId ?? '—'}</Descriptions.Item>
        <Descriptions.Item label="模板编码">{(record as SandboxProviderRouteConfig).templateCode}</Descriptions.Item>
        <Descriptions.Item label="模板版本">{(record as SandboxProviderRouteConfig).templateVersion}</Descriptions.Item>
        <Descriptions.Item label="模板摘要" span="filled">{(record as SandboxProviderRouteConfig).templateDigest}</Descriptions.Item>
        <Descriptions.Item label="执行服务编码">{(record as SandboxProviderRouteConfig).providerCode}</Descriptions.Item>
        <Descriptions.Item label="已发布协议">{(record as SandboxProviderRouteConfig).protocolVersion}</Descriptions.Item>
        <Descriptions.Item label="路由摘要" span="filled">{(record as SandboxProviderRouteConfig).routeDigest ?? '—'}</Descriptions.Item>
      </>}
    </Descriptions>
    {kind === 'template' && <ReadonlySandboxSnapshot label="模板运行契约 JSON" snapshot={(record as SandboxTemplateConfig).templateSnapshot} />}
    {kind === 'providerRoute' && <ReadonlySandboxSnapshot label="已发布路由 JSON" snapshot={(record as SandboxProviderRouteConfig).routeSnapshot} />}
  </Space>;
}
function ReadonlySandboxSnapshot({ label, snapshot }: { label: string; snapshot: string }) {
  const value = formatJsonPreview(snapshot);
  return <section aria-label={label}><Typography.Text strong>{label}</Typography.Text><pre style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>{value}</pre></section>;
}

function TemplateFields({ editing }: { editing: boolean }) {
  return (
    <Form.Item
      name="templateSnapshot"
      label="模板运行契约（JSON）"
      rules={[{ required: true, message: '请填写模板运行契约' }]}
      extra="已发布版本内容不可修改；runtimeContract 描述协议，runtimeFamily 可选 GENERIC、PYTHON、NODE、BROWSER。"
    >
      <Input.TextArea
        autoSize={{ minRows: 4, maxRows: 10 }}
        disabled={editing}
      />
    </Form.Item>
  );
}

function ProfileFields({
  visible,
  editing
}: {
  visible: boolean;
  editing: boolean;
}) {
  if (!visible) {
    return null;
  }
  return (
    <Space wrap style={{ width: '100%' }}>
      <Form.Item
        name="ttlSeconds"
        label="有效期（秒）"
        rules={[
          { required: true, message: '请输入有效期' },
          { pattern: /^[1-9]\d*$/, message: '有效期必须为正整数秒' }
        ]}
        style={{ minWidth: 180 }}
      >
        <Input placeholder="600" disabled={editing} />
      </Form.Item>
      <Form.Item
        name="networkAllowed"
        label="允许访问网络"
        valuePropName="checked"
        style={{ minWidth: 180 }}
      >
        <Switch disabled={editing} />
      </Form.Item>
      <Form.Item
        name="backgroundProcessAllowed"
        label="允许后台进程"
        valuePropName="checked"
        style={{ minWidth: 240 }}
      >
        <Switch disabled={editing} />
      </Form.Item>
    </Space>
  );
}

function templateColumns(
  canManage: boolean,
  openEdit: (kind: SandboxConfigKind, record: SandboxConfigRecord) => void,
  openNewVersion: (kind: SandboxConfigKind, record: SandboxConfigRecord) => void,
  onPublished: () => void
): ColumnsType<SandboxTemplateConfig> {
  return [
    { title: '配置编码', dataIndex: 'code', width: 220 },
    { title: '配置版本', dataIndex: 'version', width: 100 },
    { title: '作用域', dataIndex: 'metadataScope', width: 120, render: scopeTag },
    { title: '状态', dataIndex: 'enabled', width: 110, render: enabledTag },
    { title: '更新时间', dataIndex: 'updatedAt', width: 180 },
    {
      title: '操作',
      key: 'actions',
      fixed: 'right',
      width: 180,
      render: (_, record) =>
        <Space>{actionButtons(
          canManage,
          () => openEdit('template', record),
          () => openNewVersion('template', record)
        )}<MetadataVersionsAction identity={{ scope: record.metadataScope, resourceType: 'SANDBOX_TEMPLATE', resourceKey: record.code }} onPublished={onPublished} /></Space>
    }
  ];
}

function profileColumns(
  canManage: boolean,
  openEdit: (kind: SandboxConfigKind, record: SandboxConfigRecord) => void,
  openNewVersion: (kind: SandboxConfigKind, record: SandboxConfigRecord) => void,
  onPublished: () => void
): ColumnsType<SandboxProfileConfig> {
  return [
    { title: '配置编码', dataIndex: 'code', width: 220 },
    { title: '配置版本', dataIndex: 'version', width: 100 },
    {
      title: '有效期',
      dataIndex: 'ttlSeconds',
      width: 120,
      render: (value: string) => `${value}s`
    },
    {
      title: '网络',
      dataIndex: 'networkAllowed',
      width: 100,
      render: booleanText
    },
    {
      title: '后台进程',
      dataIndex: 'backgroundProcessAllowed',
      width: 120,
      render: booleanText
    },
    { title: '状态', dataIndex: 'enabled', width: 110, render: enabledTag },
    { title: '作用域', dataIndex: 'metadataScope', width: 120, render: scopeTag },
    { title: '更新时间', dataIndex: 'updatedAt', width: 180 },
    {
      title: '操作',
      key: 'actions',
      fixed: 'right',
      width: 180,
      render: (_, record) =>
        <Space>{actionButtons(
          canManage,
          () => openEdit('profile', record),
          () => openNewVersion('profile', record)
        )}<MetadataVersionsAction identity={{ scope: record.metadataScope, resourceType: 'SANDBOX_PROFILE', resourceKey: record.code }} onPublished={onPublished} /></Space>
    }
  ];
}

function providerRouteColumns(
  canManage: boolean,
  openEdit: (kind: SandboxConfigKind, record: SandboxConfigRecord) => void,
  openNewVersion: (kind: SandboxConfigKind, record: SandboxConfigRecord) => void,
  onPublished: () => void
): ColumnsType<SandboxProviderRouteConfig> {
  return [
    { title: '配置编码', dataIndex: 'code', width: 220 },
    { title: '配置版本', dataIndex: 'version', width: 100 },
    { title: '执行服务', dataIndex: 'providerCode', width: 160 },
    { title: '作用域', dataIndex: 'metadataScope', width: 120, render: scopeTag },
    { title: '状态', dataIndex: 'enabled', width: 110, render: enabledTag },
    { title: '更新时间', dataIndex: 'updatedAt', width: 180 },
    {
      title: '操作',
      key: 'actions',
      fixed: 'right',
      width: 180,
      render: (_, record) =>
        <Space>{actionButtons(
          canManage,
          () => openEdit('providerRoute', record),
          () => openNewVersion('providerRoute', record)
        )}<MetadataVersionsAction identity={{ scope: record.metadataScope, resourceType: 'SANDBOX_PROVIDER_ROUTE', resourceKey: record.code }} onPublished={onPublished} /></Space>
    }
  ];
}

function actionButtons(
  canManage: boolean,
  onEdit: () => void,
  onNewVersion: () => void
) {
  return (
    <Space size={0}>
      <PermissionGate permissions={['sandbox:config:read']}>
        <Button
          type="link"
          size="small"
          icon={<EditOutlined aria-hidden />}
          onClick={onEdit}
        >
          {canManage ? '编辑' : '查看'}
        </Button>
      </PermissionGate>
      {canManage ? (
        <PermissionGate permissions={['sandbox:config:manage']}>
          <Button type="link" size="small" onClick={onNewVersion}>
            新版本
          </Button>
        </PermissionGate>
      ) : null}
    </Space>
  );
}

function defaultFormValues(kind: SandboxConfigKind): FormValues {
  const base: FormValues = {
    code: '',
    version: 1,
    metadataScope: 'APP',
    expectedVersionNo: '0'
  };
  if (kind === 'providerRoute') {
    return {
      ...base,
      providerCode: 'cloud-function',
      templateScope: 'APP',
      templateCode: '',
      templateVersion: 1,
      routeValues: {},
      enabled: true
    };
  }
  if (kind === 'profile') {
    return {
      ...base,
      ttlSeconds: '600',
      networkAllowed: false,
      backgroundProcessAllowed: false,
      enabled: true
    };
  }
  return {
    ...base,
    templateSnapshot:
      '{"runtimeContract":"saasforge-sandbox-runtime-v1","runtimeFamily":"GENERIC"}',
    enabled: true
  };
}

function recordFormValues(
  kind: SandboxConfigKind,
  record: SandboxConfigRecord
): FormValues {
  const base: FormValues = {
    code: record.code,
    version: record.version,
    metadataScope: record.metadataScope,
    expectedVersionNo: record.versionNo
  };
  if (kind === 'providerRoute') {
    const providerRoute = record as SandboxProviderRouteConfig;
    return {
      ...base,
      providerCode: providerRoute.providerCode,
      protocolVersion: providerRoute.protocolVersion,
      templateSelection: templateSelectionKey({
        metadataScope: providerRoute.templateScope,
        code: providerRoute.templateCode,
        version: providerRoute.templateVersion
      }),
      templateScope: providerRoute.templateScope,
      templateCode: providerRoute.templateCode,
      templateVersion: providerRoute.templateVersion,
      routeValues: routeValues(providerRoute.routeSnapshot),
      enabled: providerRoute.enabled
    };
  }
  if (kind === 'profile') {
    const profile = record as SandboxProfileConfig;
    return {
      ...base,
      ttlSeconds: profile.ttlSeconds,
      networkAllowed: profile.networkAllowed,
      backgroundProcessAllowed: profile.backgroundProcessAllowed,
      enabled: profile.enabled
    };
  }
  return {
    ...base,
    templateSnapshot: (record as SandboxTemplateConfig).templateSnapshot,
    enabled: (record as SandboxTemplateConfig).enabled
  };
}

function preferredRouteScope(
  allowedScopes: SandboxConfigScope[]
): SandboxConfigScope {
  return allowedScopes.includes('APP') ? 'APP' : (allowedScopes[0] ?? 'APP');
}

function templateCompatibleWithRoute(
  template: Pick<SandboxTemplateConfig, 'metadataScope'>,
  routeScope?: SandboxConfigScope
) {
  return (routeScope ?? 'APP') === 'APP' || template.metadataScope === 'GLOBAL';
}

function preferredTemplate(
  templates: SandboxTemplateConfig[],
  routeScope: SandboxConfigScope
) {
  const enabled = templates.filter(
    (template) =>
      template.enabled && templateCompatibleWithRoute(template, routeScope)
  );
  if (routeScope === 'APP') {
    return enabled.find((template) => template.metadataScope === 'APP') ?? enabled[0];
  }
  return enabled[0];
}

function templateFormValues(template?: SandboxTemplateConfig) {
  return {
    templateSelection: template ? templateSelectionKey(template) : undefined,
    templateScope: template?.metadataScope,
    templateCode: template?.code,
    templateVersion: template?.version
  } satisfies Pick<
    FormValues,
    'templateSelection' | 'templateScope' | 'templateCode' | 'templateVersion'
  >;
}

function templateSelectionKey(
  template: Pick<SandboxTemplateConfig, 'metadataScope' | 'code' | 'version'>
) {
  return `${template.metadataScope}:${template.code}:${template.version}`;
}

function sandboxControlCredentialField(providerCode?: string) {
  if (providerCode === 'e2b') return 'apiKeyReference';
  if (providerCode === 'opensandbox') return 'credentialRef';
  if (providerCode === 'cloud-function') return 'runtimeCredentialReference';
  return undefined;
}

function scopeLabel(metadataScope: SandboxConfigScope) {
  return metadataScope === 'APP' ? '应用共享' : '全局共享';
}

function publishPayload(
  kind: SandboxConfigKind,
  values: FormValues,
  route?: {
    providerCode: string;
    protocolVersion: string;
    routeSnapshot: string;
    credentialId?: string;
  }
):
  | PublishSandboxTemplateConfigPayload
  | PublishSandboxProfileConfigPayload
  | PublishSandboxProviderRouteConfigPayload {
  const base = {
    metadataScope: requiredScope(values.metadataScope, '请选择作用域'),
    expectedVersionNo: values.expectedVersionNo?.trim() || '0'
  };
  if (kind === 'providerRoute' && route) {
    return {
      ...base,
      templateScope: requiredScope(values.templateScope, '请选择模板作用域'),
      templateCode: requiredTrim(values.templateCode),
      templateVersion: requiredPositiveInteger(
        values.templateVersion,
        '请填写有效模板版本'
      ),
      providerCode: route.providerCode,
      protocolVersion: route.protocolVersion,
      routeSnapshot: route.routeSnapshot,
      ...(route.credentialId ? { credentialId: route.credentialId } : {}),
      enabled: Boolean(values.enabled)
    };
  }
  if (kind === 'profile') {
    return {
      ...base,
      ttlSeconds: requiredTrim(values.ttlSeconds),
      networkAllowed: Boolean(values.networkAllowed),
      backgroundProcessAllowed: Boolean(values.backgroundProcessAllowed),
      enabled: Boolean(values.enabled)
    };
  }
  return {
    ...base,
    templateSnapshot: requiredTrim(values.templateSnapshot),
    enabled: Boolean(values.enabled)
  };
}

function publish(
  kind: SandboxConfigKind,
  code: string,
  version: number,
  payload:
    | PublishSandboxTemplateConfigPayload
    | PublishSandboxProfileConfigPayload
    | PublishSandboxProviderRouteConfigPayload
) {
  if (kind === 'providerRoute') {
    return publishSandboxProviderRouteConfig(
      code,
      version,
      payload as PublishSandboxProviderRouteConfigPayload
    );
  }
  if (kind === 'profile') {
    return publishSandboxProfileConfig(
      code,
      version,
      payload as PublishSandboxProfileConfigPayload
    );
  }
  return publishSandboxTemplateConfig(
    code,
    version,
    payload as PublishSandboxTemplateConfigPayload
  );
}

function routeValues(value: string): Record<string, string> {
  try {
    const parsed: unknown = JSON.parse(value);
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed))
      return {};
    return Object.fromEntries(
      Object.entries(parsed).filter(
        (entry): entry is [string, string] => typeof entry[1] === 'string'
      )
    );
  } catch {
    return {};
  }
}

function requiredTrim(value?: string) {
  const normalized = value?.trim();
  if (!normalized) {
    throw new Error('字段不能为空');
  }
  return normalized;
}

function requiredScope(value: SandboxConfigScope | undefined, message: string) {
  if (value !== 'GLOBAL' && value !== 'APP') {
    throw new Error(message);
  }
  return value;
}

function requiredPositiveInteger(value: number | undefined, message: string) {
  if (!Number.isSafeInteger(value) || (value ?? 0) <= 0) {
    throw new Error(message);
  }
  return value as number;
}

function kindLabel(kind: SandboxConfigKind) {
  if (kind === 'providerRoute') {
    return '执行路由';
  }
  if (kind === 'profile') {
    return '资源配置';
  }
  return '模板配置';
}

function scopeTag(metadataScope: SandboxConfigScope) {
  return (
    <Tag color={metadataScope === 'GLOBAL' ? 'gold' : 'blue'}>
      {metadataScope === 'GLOBAL' ? '全局共享' : '应用共享'}
    </Tag>
  );
}

function effectiveText(
  record: SandboxConfigRecord,
  records: SandboxConfigRecord[]
) {
  if (
    record.metadataScope === 'GLOBAL' &&
    records.some(
      (item) =>
        item.code === record.code &&
        item.version === record.version &&
        item.metadataScope === 'APP'
    )
  )
    return '被当前应用同版本配置覆盖';
  if ('enabled' in record && !record.enabled)
    return record.metadataScope === 'APP'
      ? '应用配置已禁用，不回退全局配置'
      : '全局配置已禁用';
  return record.metadataScope === 'APP'
    ? '指定此编码和版本时优先选用'
    : '当前应用无同版本配置时选用';
}

function enabledTag(enabled: boolean) {
  return (
    <Tag color={enabled ? 'green' : 'default'}>{enabled ? '启用' : '禁用'}</Tag>
  );
}

function booleanText(value: boolean) {
  return value ? '允许' : '禁止';
}

function actorText(record: SandboxConfigRecord) {
  return record.updatedById
    ? `${record.updatedByType}:${record.updatedById}`
    : record.updatedByType;
}

function resolveErrorMessage(error: unknown, fallback: string) {
  if (error instanceof ApiError && error.message) {
    return error.message;
  }
  if (error instanceof Error && error.message) {
    return error.message;
  }
  return fallback;
}
