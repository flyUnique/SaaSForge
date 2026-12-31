import { IntegerFormItem } from '../../shared/design/IntegerFormItem';
import { executionModeLabels, executionModeOptions } from '../../entities/ai/executionMode';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { DetailDrawer as Drawer } from '../../shared/design/DetailDrawer';
import { useDrawerFocusReturn } from '../../shared/hooks/useDrawerFocusReturn';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { usePageFeedback } from '../../shared/design/usePageFeedback';
import { useConfirmAction } from '../../shared/design/useFeedback';

import { MetadataVersionsAction } from '../../features/metadata-change/MetadataVersionsAction';
import { CheckCircleOutlined, EyeOutlined, PlusOutlined, ReloadOutlined, SaveOutlined, StopOutlined } from '@ant-design/icons';
import { Alert, Button, Card, Col, ConfigProvider, Descriptions, Form, Input, Row, Select, Space, Switch, Typography } from 'antd';
import type { FormInstance } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';

import type {
  AiExecutionMode,
  AiModelProfileSummary,
  AiUseCaseDetail,
  AiUseCaseSummary
} from '../../entities/ai/types';
import { PermissionGate } from '../../features/permissions/PermissionGate';
import { usePermissionRequirement } from '../../features/permissions/usePermission';
import { useAuth } from '../../features/auth/AuthProvider';
import { schemaObjectRule, sensitivePermissionRule, temperatureRule } from '../../features/ai/aiUseCaseRules';
import { AiUseCaseCreationAction } from '../../features/ai/AiUseCaseCreationAction';
import { AiModelProfileSelect, AiUseCaseModelSelector } from '../../features/ai/AiUseCaseModelSelector';
import { ApiError } from '../../shared/api/httpClient';
import {
  activateAiUseCaseTemplate,
  activateAiUseCaseSharedTemplate,
  createAiUseCaseSharedDraft,
  saveAiUseCaseSharedDraft,
  createAiUseCaseDraft,
  createAiUseCaseTenantOverride,
  deleteAiUseCaseTenantOverride,
  disableAiUseCaseOverride,
  enableAiUseCaseOverride,
  getAiUseCase,
  listAiModelProfiles,
  listAiUseCases,
  saveAiUseCaseDraft
} from '../../shared/api/aiUseCaseApi';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';
import { StatusTag } from '../../shared/ui/StatusTag/StatusTag';

type DraftForm = {
  modelProfileCode: string;
  executionMode: AiExecutionMode;
  allowRawInput: boolean;
  requiredSensitivePermission?: string;
  systemPromptTemplate: string;
  userPromptTemplate: string;
  variableSchemaJson: string;
  outputJsonSchema: string;
  temperature: string;
  maxOutputTokens: number;
};

function draftValues(next: AiUseCaseDetail, scope: 'APP' | 'TENANT') {
  const templates = scope === 'APP' ? next.sharedTemplates : next.tenantTemplates;
  const source = templates.find(template => template.status === 'DRAFT') ?? templates[0] ?? next.sharedTemplates[0];
  const useCase = scope === 'APP' ? next.sharedUseCase : next.tenantUseCase ?? next.sharedUseCase;
  return {
    modelProfileCode: useCase?.modelProfileCode,
    executionMode: useCase?.executionMode ?? 'SYNC',
    allowRawInput: useCase?.allowRawInput ?? false,
    requiredSensitivePermission: useCase?.requiredSensitivePermission,
    systemPromptTemplate: source?.systemPromptTemplate ?? '',
    userPromptTemplate: source?.userPromptTemplate ?? '',
    variableSchemaJson: source?.variableSchemaJson ?? '{}',
    outputJsonSchema: source?.outputJsonSchema ?? '{}',
    temperature: source?.temperature ?? '0.1',
    maxOutputTokens: source?.maxOutputTokens ?? 200
  };
}

export function AiUseCasesPage() {
  const auth = useAuth();
  const [editScope, setEditScope] = useState<'APP' | 'TENANT'>('TENANT');
  const isAdmin = auth.me?.tenant?.tenantType === 'ADMIN';
  const handleDeleteOverrideLock = useSubmissionLock();
  const confirmAction = useConfirmAction();
  const requests = useRequestEpoch();
  const { message, feedbackError } = usePageFeedback();
  const draftForm = useRef<FormInstance<DraftForm>>(null);
  const [useCases, setUseCases] = useState<AiUseCaseSummary[]>([]);
  const [profiles, setProfiles] = useState<AiModelProfileSummary[]>([]);
  const [loading, setLoading] = useState(false);
  const [listError, setListError] = useState<string>();
  const [detail, setDetail] = useState<AiUseCaseDetail | null>(null);
  const { captureOpener, returnFocusTo } = useDrawerFocusReturn(Boolean(detail));
  const [actionKey, setActionKey] = useState<string>();
  const [profilesLoading, setProfilesLoading] = useState(false);
  const [profilesError, setProfilesError] = useState<string>();
  const [modelDirty, setModelDirty] = useState(false);
  const [modelSaving, setModelSaving] = useState(false);
  const canWrite = usePermissionRequirement({ permissions: ['ai:use-case:write'] });

  const loadUseCases = useCallback(async () => {
    const isCurrent = requests.begin('load');
    setLoading(true);
    setListError(undefined);
    try {
      const items = await listAiUseCases();
      if (!isCurrent()) return;
      setUseCases(items);
    } catch (error) {
      if (!isCurrent()) return;
      setUseCases([]);
      setListError(resolveError(error, 'AI 用例列表加载失败'));
    } finally {
      if (isCurrent()) {
      setLoading(false);

      }
    }
  }, [requests]);

  const loadProfiles = useCallback(async () => {
    const isCurrent = requests.begin('profiles');
    setProfilesLoading(true);
    setProfilesError(undefined);
    setProfiles([]);
    try {
      const next = await listAiModelProfiles();
      if (isCurrent()) setProfiles(next);
    } catch (error) {
      if (isCurrent()) setProfilesError(resolveError(error, '模型目录加载失败'));
    } finally { if (isCurrent()) setProfilesLoading(false); }
  }, [requests]);

  const load = useCallback(async () => {
    await Promise.all([loadUseCases(), loadProfiles()]);
  }, [loadUseCases, loadProfiles]);

  useEffect(() => {
    void load();
  }, [load]);

  const owner = editScope === 'APP' ? detail?.sharedUseCase : detail?.tenantUseCase;
  const canEdit = canWrite && (editScope === 'TENANT' || isAdmin);
  const ownerDraft = useMemo(
    () => (editScope === 'APP' ? detail?.sharedTemplates : detail?.tenantTemplates)?.find(template => template.status === 'DRAFT'),
    [detail, editScope]
  );

  const columns: ColumnsType<AiUseCaseSummary & { id: string }> = [
    { title: '用例编码', dataIndex: 'useCaseCode', width: 240 },
    {
      title: '作用域',
      dataIndex: 'scope',
      width: 140,
      render: (scope: AiUseCaseSummary['scope']) => (
        <StatusTag tone={scope === 'TENANT_OVERRIDE' ? 'processing' : 'default'}>
          {scope === 'TENANT_OVERRIDE' ? '租户覆盖' : 'App 共享'}
        </StatusTag>
      )
    },
    { title: '执行模式', dataIndex: 'executionMode', width: 110, render: (mode: AiExecutionMode) => executionModeLabels[mode] },
    { title: '模型', dataIndex: 'modelProfileCode', width: 260,
      render: (code: string) => {
        const profile = profiles.find(item => item.code === code);
        return profile ? <Space direction="vertical" size={0}><span>{profile.modelName}</span><Typography.Text type="secondary">{code}</Typography.Text></Space> : code;
      } },
    { title: '激活版本', dataIndex: 'activeTemplateVersion', width: 100 },
    {
      title: '启用',
      dataIndex: 'enabled',
      width: 90,
      render: (enabled: boolean) => (
        <StatusTag tone={enabled ? 'success' : 'error'}>{enabled ? '启用' : '停用'}</StatusTag>
      )
    },
    {
      title: '操作',
      key: 'actions',
      width: 120,
      fixed: 'right',
      render: (_, record) => (
        <Button type="link" size="small" icon={<EyeOutlined aria-hidden />} disabled={Boolean(actionKey) || modelSaving || handleDeleteOverrideLock.pending} onClick={event => {
          captureOpener(event.currentTarget);
          void openDetail(record.useCaseCode);
        }}>
          查看
        </Button>
      )
    }
  ];

  async function openDetail(useCaseCode: string) {
    const isCurrent = requests.begin('openDetail');
    setActionKey(`detail:${useCaseCode}`);
    try {
      const next = await getAiUseCase(useCaseCode);
      if (!isCurrent()) return;
      setDetail(next);
      setEditScope('TENANT');
    } catch (error) {
      if (!isCurrent()) return;
      message.error(resolveError(error, 'AI 用例详情加载失败'));
    } finally {
      if (isCurrent()) setActionKey(undefined);
    }
  }

  async function applyChange(key: string, task: () => Promise<AiUseCaseDetail>, isCurrent: () => boolean) {
    if (!isCurrent()) return;
    setActionKey(key);
    try {
      const next = await task();
      if (!isCurrent()) return;
      setDetail(next);
      draftForm.current?.setFieldsValue(draftValues(next, editScope));
      modalEditor1.markClean();
      void loadUseCases();
      message.success('操作成功');
    } catch (error) {
      if (isCurrent()) modalEditor1.setError(resolveError(error, '操作失败，请重试'));
    } finally {
      if (isCurrent()) setActionKey(undefined);
    }
  }

  function handleCreateOverride() {
    if (!detail) return;
    const { useCaseCode } = detail;
    return modalEditor1.submit(current => applyChange(`override:${useCaseCode}`,
      () => createAiUseCaseTenantOverride(useCaseCode), current));
  }

  function handleCreateDraft() {
    if (!detail) return;
    const create = editScope === 'APP' ? createAiUseCaseSharedDraft : createAiUseCaseDraft;
    return modalEditor1.submit(current => applyChange(`draft:${detail.useCaseCode}`,
      () => create(detail.useCaseCode), current));
  }

  function handleSaveDraft() {
    const form = draftForm.current;
    if (!form || !detail || !owner || !ownerDraft || !canEdit) return;
    return modalEditor1.submit(async isCurrent => {
      const values = await form.validateFields();
      const save = editScope === 'APP' ? saveAiUseCaseSharedDraft : saveAiUseCaseDraft;
      await applyChange(`save:${detail.useCaseCode}`, () => save(detail.useCaseCode, {
        ...values,
        modelProfileCode: editScope === 'APP' ? values.modelProfileCode : owner.modelProfileCode,
        requiredSensitivePermission: values.requiredSensitivePermission?.trim() || undefined,
        temperature: values.temperature.trim(),
        expectedUseCaseVersionNo: owner.versionNo,
        expectedTemplateVersionNo: ownerDraft.versionNo
      }), isCurrent);
    }, form);
  }

  function handleActivate() {
    if (!detail || !owner || !ownerDraft || stateChangeDisabled) return;
    const activate = editScope === 'APP' ? activateAiUseCaseSharedTemplate : activateAiUseCaseTemplate;
    return modalEditor1.submit(current => applyChange(`activate:${detail.useCaseCode}`,
      () => activate(detail.useCaseCode, ownerDraft.templateVersion, owner.versionNo, ownerDraft.versionNo), current));
  }

  function handleToggleEnabled(enabled: boolean) {
    if (!detail?.tenantUseCase || stateChangeDisabled) return;
    const { useCaseCode, tenantUseCase } = detail;
    const action = enabled ? enableAiUseCaseOverride : disableAiUseCaseOverride;
    return modalEditor1.submit(current => applyChange(`enable:${useCaseCode}`,
      () => action(useCaseCode, tenantUseCase.versionNo), current));
  }

  async function handleDeleteOverride() {
    if (!detail?.tenantUseCase || stateChangeDisabled || modalEditor1.isLocked() || handleDeleteOverrideLock.isLocked()) return;
    const { useCaseCode, tenantUseCase } = detail;
    return handleDeleteOverrideLock.run(async () => {
      await confirmAction({
        title: '确认移除租户覆盖？', content: '移除后运行时回退 App 共享配置；租户覆盖配置将被删除。',
        okText: '确认移除', cancelText: '保留覆盖', danger: true,
        onConfirm: async () => {
          const isCurrent = requests.begin('deleteOverride');
          setActionKey(`delete:${useCaseCode}`);
          try {
            await deleteAiUseCaseTenantOverride(useCaseCode, tenantUseCase.versionNo);
            if (!isCurrent()) return;
            requests.invalidate('openDetail'); setDetail(null);
            void loadUseCases();
            message.success('租户覆盖已移除');
          } catch (error) {
            if (isCurrent()) message.error(resolveError(error, '移除覆盖失败'));
            throw error;
          } finally { if (isCurrent()) setActionKey(undefined); }
        }
      });
    });
  }

  const modalEditor1 = useEditorInteraction({
    open: detail !== null,
    identity: detail?.useCaseCode,
    busy: Boolean(actionKey) || modelSaving || handleDeleteOverrideLock.pending,
    isDirty: () => modelDirty,
    onClose: () => { requests.invalidate('openDetail'); setDetail(null); setModelDirty(false); }
  });

  const publicationDisabledReason = modalEditor1.pending ? '用例正在更新，请稍后再操作。'
    : modalEditor1.dirty ? '有未保存的修改。请先保存草稿或模型，再变更用例状态。' : undefined;
  const stateChangeDisabled = Boolean(publicationDisabledReason);

  async function switchEditor(scope: 'APP' | 'TENANT') {
    if (!detail || editScope === scope) return;
    await modalEditor1.discard(() => { setEditScope(scope); setModelDirty(false); modalEditor1.setError(undefined); modalEditor1.markClean(); });
  }

  async function refreshPublished() {
    if (!detail) return;
    const isCurrent = requests.begin('openDetail');
    try {
      const next = await getAiUseCase(detail.useCaseCode);
      if (isCurrent()) setDetail(next);
      await loadUseCases();
    } catch (error) { if (isCurrent()) modalEditor1.setError(resolveError(error, '发布后的详情刷新失败')); }
  }

  return <>{feedbackError}{(
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <ConsolePageHeader
        title="AI 用例与提示词"
        description="租户覆盖与 App 共享分别维护。后台治理账号可编辑共享配置，草稿激活后切换对应运行模板。"
        primaryAction={
          <Space wrap>
            <AiUseCaseCreationAction profiles={profiles} loading={profilesLoading} catalogError={profilesError}
              canWrite={canWrite} canCreateApp={isAdmin} disabled={Boolean(actionKey) || modelSaving}
              onCreated={(next, scope) => {
                setDetail(next); setEditScope(scope); void loadUseCases();
                message.success('用例草稿已创建');
              }} />
            <Button icon={<ReloadOutlined aria-hidden />} onClick={() => void load()}>刷新</Button>
          </Space>
        }
      />
      {profilesError && <Alert type="error" showIcon message={profilesError}
        action={<Button onClick={() => void loadProfiles()}>重试模型目录</Button>} />}

      <DataTableShell
        recordLayout={{ title: 'useCaseCode', status: 'enabled', fields: ['modelProfileCode', 'executionMode'] }}
        ariaLabel="AI 用例"
        error={listError}
        onRetry={() => void load()}
        columns={columns}
        dataSource={useCases.map((item) => ({ ...item, id: item.useCaseCode }))}
        loading={loading}
        emptyText="暂无 AI 用例"
        scrollX={1100}
      />
      <Drawer returnFocusTo={returnFocusTo} maskClosable={!modalEditor1.pending} keyboard={!modalEditor1.pending} closable={!modalEditor1.pending}
        title={detail ? `用例 ${detail.useCaseCode}` : 'AI 用例详情'}
        open={detail !== null}
        width={736}
        onClose={() => void modalEditor1.close()}
        destroyOnHidden
      >
        {detail ? (
          <Space direction="vertical" size={16} style={{ width: '100%' }}>
            <Space wrap>
              {isAdmin && <Button disabled={modalEditor1.pending || editScope === 'APP'} onClick={() => void switchEditor('APP')}>编辑 App 共享</Button>}
              <Button disabled={modalEditor1.pending || editScope === 'TENANT'} onClick={() => void switchEditor('TENANT')}>编辑租户覆盖</Button>
            </Space>
            <Space wrap>
              <PermissionGate permissions={['ai:use-case:write']}>
                {editScope === 'TENANT' && !detail.tenantUseCase && (
                  <Button
                    type="primary"
                    icon={<PlusOutlined aria-hidden />}
                    disabled={modalEditor1.pending}
                    loading={actionKey?.startsWith('override:')}
                    onClick={() => void handleCreateOverride()}
                  >
                    创建租户覆盖
                  </Button>
                )}
              </PermissionGate>
              <PermissionGate permissions={['ai:use-case:write']}>
                {owner && !ownerDraft && canEdit ? (
                  <Button disabled={modalEditor1.pending} loading={actionKey?.startsWith('draft:')} onClick={() => void handleCreateDraft()}>
                    {editScope === 'APP' ? '新建共享草稿' : '新建草稿'}
                  </Button>
                ) : null}
              </PermissionGate>
              <PermissionGate permissions={['ai:use-case:write']}>
                {ownerDraft && canEdit ? (
                  <Button
                    icon={<SaveOutlined aria-hidden />}
                    disabled={modalEditor1.pending}
                    loading={actionKey?.startsWith('save:')}
                    onClick={() => void handleSaveDraft()}
                  >
                    保存草稿
                  </Button>
                ) : null}
              </PermissionGate>
              <PermissionGate permissions={['ai:use-case:publish']}>
                {ownerDraft && (editScope === 'TENANT' || isAdmin) ? (
                  <Button
                    type="primary"
                    icon={<CheckCircleOutlined aria-hidden />}
                    disabled={stateChangeDisabled}
                    loading={actionKey?.startsWith('activate:')}
                    onClick={() => void handleActivate()}
                  >
                    激活草稿
                  </Button>
                ) : null}
              </PermissionGate>
              <PermissionGate permissions={['ai:use-case:disable']}>
                {editScope === 'TENANT' && detail.tenantUseCase ? (
                  <Button
                    icon={<StopOutlined aria-hidden />}
                    disabled={stateChangeDisabled}
                    loading={actionKey?.startsWith('enable:')}
                    onClick={() => void handleToggleEnabled(!detail.tenantUseCase!.enabled)}
                  >
                    {detail.tenantUseCase.enabled ? '停用覆盖' : '启用覆盖'}
                  </Button>
                ) : null}
              </PermissionGate>
              <PermissionGate permissions={['ai:use-case:write']}>
                {editScope === 'TENANT' && detail.tenantUseCase ? (
                    <Button danger disabled={stateChangeDisabled} loading={handleDeleteOverrideLock.pending} onClick={() => { void handleDeleteOverride(); }}>
                      移除覆盖
                    </Button>
                ) : null}
              </PermissionGate>
            </Space>
            {modalEditor1.error && <Alert type="error" showIcon message={modalEditor1.error} />}
            {modalEditor1.dirty && (
              <Alert type="info" showIcon message={publicationDisabledReason} />
            )}
            {detail.sharedUseCase ? (
              <Descriptions title={editScope === 'APP' ? 'App 共享' : 'App 共享（只读）'} bordered size="small" column={{ xs: 1, sm: 2 }} styles={{ content: { overflowWrap: 'anywhere' } }}>
                <Descriptions.Item label="执行模式">{executionModeLabels[detail.sharedUseCase.executionMode]}</Descriptions.Item>
                <Descriptions.Item label="模型档案">{detail.sharedUseCase.modelProfileCode}</Descriptions.Item>
                <Descriptions.Item label="激活版本">{detail.sharedUseCase.activeTemplateVersion}</Descriptions.Item>
                <Descriptions.Item label="启用">{detail.sharedUseCase.enabled ? '是' : '否'}</Descriptions.Item>
              </Descriptions>
            ) : null}
            <Typography.Text type="secondary">请求和响应按保留策略保存，仅向具有敏感信息查看权限的账号开放，到期后清理。</Typography.Text>
            <Typography.Title level={3} className="console-section-heading">{editScope === 'APP' ? 'App 共享草稿' : '租户覆盖'}</Typography.Title>
            {editScope === 'TENANT' && detail.tenantUseCase && <AiUseCaseModelSelector key={detail.useCaseCode}
              useCaseCode={detail.useCaseCode} currentProfileCode={detail.tenantUseCase.modelProfileCode}
              versionNo={detail.tenantUseCase.versionNo} profiles={profiles} loading={profilesLoading}
              catalogError={profilesError} canWrite={canWrite} disabled={modalEditor1.pending}
              onRetryCatalog={() => void loadProfiles()}
              onDirtyChange={setModelDirty} onPendingChange={setModelSaving}
              onSaved={next => { setDetail(next); void loadUseCases(); message.success('模型配置已保存'); }} />}
            {owner ? (
              <ConfigProvider theme={{ components: { Form: { itemMarginBottom: 12 } } }}>
                <Form<DraftForm> key={editScope} ref={draftForm} initialValues={draftValues(detail, editScope)}
                  scrollToFirstError={{ focus: true }} onValuesChange={modalEditor1.markDirty}
                  layout="vertical" disabled={!canEdit || !ownerDraft || modalEditor1.pending}>
                  <Space direction="vertical" size={12} style={{ width: '100%' }}>
                    <Card size="small" title="执行与权限">
                      {editScope === 'APP' && <Form.Item name="modelProfileCode" label="共享模型" validateFirst rules={[{ required: true }, {
                        validator: (_, value) => profiles.some(profile => profile.code === value) ? Promise.resolve() : Promise.reject(new Error('请选择可用的已注册模型'))
                      }]}><AiModelProfileSelect profiles={profiles} loading={profilesLoading} catalogError={profilesError}
                        disabled={!canEdit || !ownerDraft || modalEditor1.pending} /></Form.Item>}
                      <Row gutter={12}>
                        <Col xs={24} sm={12}>
                          <Form.Item label="执行模式" name="executionMode" rules={[{ required: true }]}>
                            <Select options={executionModeOptions} />
                          </Form.Item>
                        </Col>
                        <Col xs={24} sm={12}><Form.Item label="允许原文" name="allowRawInput" valuePropName="checked"><Switch /></Form.Item></Col>
                      </Row>
                      <Form.Item label="敏感权限码" name="requiredSensitivePermission"
                        dependencies={['allowRawInput']} rules={[sensitivePermissionRule]}><Input /></Form.Item>
                      <Row gutter={12}>
                        <Col xs={24} sm={12}>
                          <Form.Item label="temperature" name="temperature" rules={[{ required: true }, temperatureRule]}><Input /></Form.Item>
                        </Col>
                        <Col xs={24} sm={12}>
                          <IntegerFormItem name="maxOutputTokens" label="最大输出 Token" inputProps={{ style: { width: '100%' } }} />
                        </Col>
                      </Row>
                    </Card>
                    <Card size="small" title="提示词">
                      <Form.Item label="系统提示词" name="systemPromptTemplate" rules={[{ required: true, whitespace: true }]}><Input.TextArea rows={6} /></Form.Item>
                      <Form.Item label="用户提示词" name="userPromptTemplate" rules={[{ required: true, whitespace: true }]}><Input.TextArea rows={4} /></Form.Item>
                    </Card>
                    <Card size="small" title="输入与输出结构">
                      <Form.Item label="变量 Schema JSON" name="variableSchemaJson" rules={[{ required: true }, schemaObjectRule]}><Input.TextArea rows={4} /></Form.Item>
                      <Form.Item label="输出 Schema JSON" name="outputJsonSchema" rules={[{ required: true }, schemaObjectRule]}><Input.TextArea rows={4} /></Form.Item>
                    </Card>
                  </Space>
                </Form>
              </ConfigProvider>
            ) : (
              <Alert type="warning" showIcon message="当前租户尚未覆盖该用例。创建覆盖后可编辑租户草稿。后台治理账号也可以切换到 App 共享编辑。" />
            )}
            {detail.sharedUseCase && <MetadataVersionsAction
              identity={{ scope: 'APP', resourceType: 'AI_PROMPT', resourceKey: detail.useCaseCode }}
              label="App共享历史" publicationDisabledReason={publicationDisabledReason} onPublished={() => void refreshPublished()} />}
            {detail.tenantUseCase && <MetadataVersionsAction
              identity={{ scope: 'TENANT', resourceType: 'AI_PROMPT', resourceKey: detail.useCaseCode }}
              label="当前租户历史" publicationDisabledReason={publicationDisabledReason} onPublished={() => void refreshPublished()} />}
          </Space>
        ) : null}
      </Drawer>
    </Space>
  )}</>;
}

function resolveError(error: unknown, fallback: string): string {
  if (error instanceof ApiError && error.message) {
    return error.message;
  }
  if (error instanceof Error && error.message) {
    return error.message;
  }
  return fallback;
}
