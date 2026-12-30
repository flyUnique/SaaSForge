import { choiceGroupLabel } from '../../shared/design/choiceGroupLabel';
import { IntegerFormItem } from '../../shared/design/IntegerFormItem';
import { isPositiveInt32 } from '../../shared/utils/int32';
import { formatDateTime } from '../../shared/utils/dateTime';
import { HistoryOutlined, PlusOutlined, ReloadOutlined, SyncOutlined } from '@ant-design/icons';
import { Alert, Button, Card, Checkbox, Col, ConfigProvider, Descriptions, Form, Input, Row, Space, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useCallback, useEffect, useState } from 'react';
import type { AiDeploymentModel, AiManagedModel, AiModelConfig, AiModelRevision } from '../../entities/ai/modelTypes';
import { createAiModel, listAiDeploymentDefaults, listAiGatewayModels, listAiModelRevisions, listAiModels,
  setAiModelEnabled, syncAiGatewayModels, updateAiModel } from '../../shared/api/aiModelApi';
import { ApiError } from '../../shared/api/httpClient';
import type { PageResult } from '../../shared/api/pageTypes';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { DetailDrawer, type DrawerFocusReturnTarget } from '../../shared/design/DetailDrawer';
import { FilterPanel } from '../../shared/design/FilterPanel';
import { useConfirmAction, useFeedback } from '../../shared/design/useFeedback';
import { useDrawerFocusReturn } from '../../shared/hooks/useDrawerFocusReturn';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';
import { StatusTag } from '../../shared/ui/StatusTag/StatusTag';

const modalities = { TEXT: '文本', IMAGE: '图片', AUDIO: '音频' };
const actions = { CREATE: '创建', UPDATE: '修改', ENABLE: '启用', DISABLE: '停用' };
function modelColumns<T extends AiDeploymentModel>(): ColumnsType<T & { id: string }> { return [
  { title: '模型编码', dataIndex: 'code', width: 200 },
  { title: '网关模型名称', dataIndex: 'modelName', width: 240 },
  { title: '输入能力', key: 'modalities', width: 140, render: (_, row) => row.inputModalities.map(value => modalities[value]).join('、') },
  { title: '最大输入 Token', dataIndex: 'maxInputTokens', width: 150, render: (value: number) => value.toLocaleString() },
  { title: '最大输出 Token', dataIndex: 'maxOutputTokens', width: 150, render: (value: number) => value.toLocaleString() },
  { title: '图片 / 音频预留', key: 'reserves', width: 180, render: (_, row) => `${row.imageInputTokenReserve.toLocaleString()} / ${row.audioInputTokenReserve.toLocaleString()}` }
]; }

export function AiModelCatalog({ canWrite, canDisable, canSync, isAdmin }: {
  canWrite: boolean; canDisable: boolean; canSync: boolean; isAdmin: boolean;
}) {
  const [query, setQuery] = useState({ pageNo: 1, pageSize: 20, search: '' });
  const [search, setSearch] = useState('');
  const [page, setPage] = useState<PageResult<AiManagedModel>>();
  const [defaults, setDefaults] = useState<AiDeploymentModel[]>([]);
  const [gatewayQuery, setGatewayQuery] = useState({ pageNo: 1, pageSize: 20 });
  const [gateway, setGateway] = useState<PageResult<AiDeploymentModel>>();
  const [gatewayLoading, setGatewayLoading] = useState(false);
  const [gatewayError, setGatewayError] = useState<string>();
  const [loading, setLoading] = useState(false);
  const [defaultsLoading, setDefaultsLoading] = useState(false);
  const [error, setError] = useState<string>();
  const [defaultsError, setDefaultsError] = useState<string>();
  const [actionError, setActionError] = useState<string>();
  const [editing, setEditing] = useState<AiManagedModel | 'new'>();
  const [history, setHistory] = useState<string>();
  const { message } = useFeedback();
  const editorFocus = useDrawerFocusReturn(Boolean(editing));
  const historyFocus = useDrawerFocusReturn(Boolean(history));
  const requests = useRequestEpoch();
  const lock = useSubmissionLock();
  const syncLock = useSubmissionLock();
  const confirm = useConfirmAction();
  const load = useCallback(async () => {
    const isCurrent = requests.begin('models');
    setLoading(true); setError(undefined);
    try { const next = await listAiModels(query); if (isCurrent()) setPage(next); }
    catch (failure) { if (isCurrent()) { setPage(undefined); setError(errorText(failure, '模型目录加载失败')); } }
    finally { if (isCurrent()) setLoading(false); }
  }, [query, requests]);
  const loadDefaults = useCallback(async () => {
    const isCurrent = requests.begin('defaults');
    setDefaultsLoading(true); setDefaultsError(undefined);
    try { const next = await listAiDeploymentDefaults(); if (isCurrent()) setDefaults(next); }
    catch (failure) { if (isCurrent()) { setDefaults([]); setDefaultsError(errorText(failure, '部署预置加载失败')); } }
    finally { if (isCurrent()) setDefaultsLoading(false); }
  }, [requests]);
  const loadGateway = useCallback(async (query: { pageNo: number; pageSize: number }) => {
    const isCurrent = requests.begin('gateway-models');
    setGatewayLoading(true);
    setGatewayError(undefined);
    try {
      const next = await listAiGatewayModels(query);
      if (isCurrent()) setGateway(next);
    } catch (failure) {
      if (isCurrent()) {
        setGateway(undefined);
        setGatewayError(errorText(failure, '全局模型加载失败'));
      }
    } finally {
      if (isCurrent()) setGatewayLoading(false);
    }
  }, [requests]);
  useEffect(() => { void load(); }, [load]);
  useEffect(() => { void loadDefaults(); }, [loadDefaults]);
  useEffect(() => { void loadGateway(gatewayQuery); }, [gatewayQuery, loadGateway]);
  useEffect(() => { if (!canWrite) setEditing(undefined); }, [canWrite]);

  async function syncGateway() {
    if (!canSync) return;
    await syncLock.run(async () => {
      const isCurrent = requests.begin('gateway-sync');
      setActionError(undefined);
      try {
        const result = await syncAiGatewayModels();
        if (!isCurrent()) return;
        message.success(`已同步 ${result.imported} 个全局模型，跳过 ${result.skipped} 个。`);
        setGatewayQuery(current => ({ ...current, pageNo: 1 }));
      } catch (failure) {
        if (!isCurrent()) return;
        setActionError(failure instanceof ApiError && failure.code === 'AI_MODEL_GATEWAY_UNAVAILABLE'
          ? '模型网关目录不可用。请检查网关模型列表地址及绑定的凭据。'
          : errorText(failure, '模型同步失败'));
      }
    });
  }

  async function toggle(model: AiManagedModel) {
    if (!isAdmin || editing || lock.isLocked() || (model.enabled ? !canDisable : !canWrite)) return;
    async function apply() {
      await lock.run(async () => {
        const isCurrent = requests.begin('status');
        setActionError(undefined);
        try {
          await setAiModelEnabled(model.code, !model.enabled, model.versionNo);
          if (!isCurrent()) return;
          message.success(`模型 ${model.code} 已${model.enabled ? '停用' : '启用'}。`); await load();
        } catch (failure) {
          if (isCurrent()) setActionError(errorText(failure, '模型状态修改失败'));
          throw failure;
        }
      });
    }
    if (model.enabled) await confirm({ title: `停用模型 ${model.code}？`,
      content: '停用后，引用此模型的新调用和待执行任务将明确拒绝，不会自动切换其他模型。', okText: '确认停用', danger: true, onConfirm: apply });
    else { try { await apply(); } catch { /* Persistent error is shown above the table. */ } }
  }
  const columns: ColumnsType<AiManagedModel & { id: string }> = [
    ...modelColumns<AiManagedModel>(),
    { title: '状态', key: 'enabled', width: 100, render: (_, row) => <StatusTag tone={row.enabled ? 'success' : 'default'}>{row.enabled ? '启用' : '停用'}</StatusTag> },
    { title: '修订号', dataIndex: 'versionNo', width: 180 },
    { title: '最后修改', dataIndex: 'updatedAt', width: 200, render: formatDateTime },
    { title: '操作', key: 'actions', width: 260, fixed: 'right', render: (_, row) => <Space wrap>
      {canWrite && <Button disabled={lock.pending || Boolean(editing)} aria-label={`编辑 ${row.code}`} onClick={event => { editorFocus.captureOpener(event.currentTarget); setEditing(row); }}>编辑</Button>}
      <Button icon={<HistoryOutlined aria-hidden />} aria-label={`修订历史 ${row.code}`} onClick={event => { historyFocus.captureOpener(event.currentTarget); setHistory(row.code); }}>历史</Button>
      {(row.enabled ? canDisable : canWrite) && <Button danger={row.enabled} loading={lock.pending} disabled={Boolean(editing)}
        aria-label={`${row.enabled ? '停用' : '启用'} ${row.code}`} onClick={() => void toggle(row)}>{row.enabled ? '停用' : '启用'}</Button>}
    </Space> }
  ];
  function resetFilters() {
    setSearch('');
    setQuery(current => ({ ...current, pageNo: 1, search: '' }));
  }

  return <Space direction="vertical" size={16} style={{ width: '100%', minWidth: 0 }}>
    <ConsolePageHeader title="AI 模型管理" description={<>
      当前 App 的模型供 AI 用例、Agent 和文件解析使用。模型名称发送给统一网关，地址、协议与凭据由服务端管理。同编码 App 配置优先于部署预置，停用后不会回退。
      {!canWrite && !canDisable && <><br />当前为只读视图，模型维护需要管理租户及对应权限。</>}
    </>} primaryAction={<Space wrap>
      <Button icon={<ReloadOutlined aria-hidden />} onClick={() => { void load(); void loadGateway(gatewayQuery); }}
        loading={loading || gatewayLoading}>刷新</Button>
      {canSync && <Button icon={<SyncOutlined aria-hidden />} onClick={() => void syncGateway()}
        loading={syncLock.pending} disabled={Boolean(editing)}>从模型网关同步</Button>}
      {canWrite && <Button type="primary" icon={<PlusOutlined aria-hidden />} disabled={lock.pending || Boolean(editing)} onClick={event => { editorFocus.captureOpener(event.currentTarget); setEditing('new'); }}>新增模型</Button>}
    </Space>} />
    {actionError && <Alert type="error" showIcon message={actionError} />}
    <FilterPanel applied={{ 模型: query.search }} onClear={resetFilters}><Form layout="inline" onFinish={() => setQuery(current => ({ ...current, pageNo: 1, search: search.trim() }))}>
      <Form.Item label="搜索模型"><Input aria-label="搜索模型" value={search} onChange={event => setSearch(event.target.value)} placeholder="模型名称或编码" allowClear /></Form.Item>
      <Form.Item><Space><Button htmlType="submit">查询</Button><Button onClick={resetFilters}>重置</Button></Space></Form.Item>
    </Form></FilterPanel>
    <DataTableShell
      recordLayout={{
        title: 'modelName', status: 'enabled', fields: ['code', 'modalities'],
        groups: [
          ['modelName', 'code'],
          ['modalities', 'reserves'],
          ['maxInputTokens', 'maxOutputTokens'],
          ['enabled', 'versionNo']
        ]
      }}
      ariaLabel="App 管理模型" columns={columns} dataSource={(page?.items ?? []).map(row => ({ ...row, id: row.code }))}
      loading={loading} error={error} onRetry={() => void load()} emptyText="当前 App 尚未创建模型，可新增模型供业务场景选择。"
      pagination={{ pageNo: query.pageNo, pageSize: query.pageSize, total: page?.total ?? 0,
        onChange: (pageNo, pageSize) => setQuery(current => ({ ...current, pageNo, pageSize })) }} />
    <Typography.Title level={2} className="console-section-heading" style={{ margin: 0 }}>全局网关模型</Typography.Title>
    <DataTableShell
      recordLayout={{ title: 'modelName', fields: ['code', 'modalities'] }}
      ariaLabel="全局网关模型" columns={modelColumns<AiDeploymentModel>()}
      dataSource={(gateway?.items ?? []).map(row => ({ ...row, id: row.code }))} loading={gatewayLoading} error={gatewayError}
      onRetry={() => void loadGateway(gatewayQuery)} emptyText="暂无已同步的网关模型。"
      pagination={{ ...gatewayQuery, total: gateway?.total ?? 0, onChange: (pageNo, pageSize) => setGatewayQuery({ pageNo, pageSize }) }} />
    <Space direction="vertical" size={4}>
      <Typography.Title level={2} className="console-section-heading" style={{ margin: 0 }}>部署预置（只读）</Typography.Title>
      <Typography.Text type="secondary">由服务端部署提供。可创建同编码的 App 配置覆盖预置，业务场景选择目录以当前 App 的有效配置为准。</Typography.Text>
    </Space>
    <DataTableShell
      recordLayout={{ title: 'modelName', fields: ['code', 'modalities'] }}
      ariaLabel="部署预置模型" columns={modelColumns<AiDeploymentModel>()} dataSource={defaults.map(row => ({ ...row, id: row.code }))}
      loading={defaultsLoading} error={defaultsError} onRetry={() => void loadDefaults()} emptyText="当前部署没有预置模型，请在上方新增 App 模型。" />
    {editing && canWrite && <AiModelEditor model={editing === 'new' ? undefined : editing} returnFocusTo={editorFocus.returnFocusTo} onClose={() => setEditing(undefined)}
      onSaved={model => { setEditing(undefined); message.success(`模型 ${model.code} 已保存，可在业务场景中选择。`); void load(); }} />}
    {history && <AiModelHistory key={history} code={history} returnFocusTo={historyFocus.returnFocusTo} onClose={() => setHistory(undefined)} />}
  </Space>;
}

function AiModelEditor({ model, onClose, onSaved, returnFocusTo }: { model?: AiManagedModel; onClose: () => void; onSaved: (model: AiManagedModel) => void; returnFocusTo: DrawerFocusReturnTarget }) {
  const [form] = Form.useForm<AiModelConfig>();
  const [dirty, setDirty] = useState(false);
  const editor = useEditorInteraction({ open: true, identity: model?.code, onClose });
  const guard = useDraftNavigationGuard(dirty || editor.pending, undefined, { pending: editor.pending });
  const selectedModalities = Form.useWatch('inputModalities', form) ?? ['TEXT'];
  const initialValues: AiModelConfig = model ?? { code: '', modelName: '', maxInputTokens: 16000, maxOutputTokens: 2000,
    inputModalities: ['TEXT'], imageInputTokenReserve: 4096, audioInputTokenReserve: 8192, enabled: true };
  async function save() {
    await editor.submit(async isCurrent => {
      const values = await form.validateFields();
      const payload: AiModelConfig = { ...values, code: values.code.trim(), modelName: values.modelName.trim(), enabled: model?.enabled ?? true,
        imageInputTokenReserve: values.imageInputTokenReserve, audioInputTokenReserve: values.audioInputTokenReserve };
      try {
        const next = model ? await updateAiModel(model.code, { modelName: payload.modelName, maxInputTokens: payload.maxInputTokens,
          maxOutputTokens: payload.maxOutputTokens, inputModalities: payload.inputModalities,
          imageInputTokenReserve: payload.imageInputTokenReserve, audioInputTokenReserve: payload.audioInputTokenReserve,
          enabled: payload.enabled, expectedVersionNo: model.versionNo }) : await createAiModel(payload);
        if (!isCurrent()) return;
        editor.markClean(); setDirty(false); onSaved(next);
      } catch (failure) { if (isCurrent()) editor.setError(errorText(failure, '模型保存失败')); }
    }, form);
  }
  return <>
    {guard.hasRouter && <DraftRouteGuard blocked={dirty || editor.pending} pending={editor.pending} />}
    <DetailDrawer returnFocusTo={returnFocusTo} title={model ? `编辑模型 · ${model.code}` : '新增模型'} open width={736} destroyOnHidden
      closable={!editor.pending} keyboard={!editor.pending} maskClosable={!editor.pending} onClose={() => void editor.close()}
      footer={<Space><Button disabled={editor.pending} onClick={() => void editor.close()}>取消</Button>
        <Button type="primary" loading={editor.pending} onClick={() => void save()}>保存模型</Button></Space>}>
      <Space direction="vertical" size={16} style={{ width: '100%' }}>
        <Typography.Text type="secondary">模型编码创建后不可修改。模型名称须与统一网关接受的名称一致。</Typography.Text>
        {editor.error && <Alert type="error" showIcon message={editor.error} description="输入已保留。若发生版本冲突，请关闭并重新打开编辑器，取得最新修订后重试。" />}
        <ConfigProvider theme={{ components: { Form: { itemMarginBottom: 12 } } }}>
          <Form form={form} layout="vertical" initialValues={initialValues} disabled={editor.pending} scrollToFirstError={{ focus: true }}
            onValuesChange={({ inputModalities }: Partial<AiModelConfig>, values: AiModelConfig) => {
              editor.markDirty();
              setDirty(true);
              if (!inputModalities) return;
              for (const [type, name] of [['IMAGE', 'imageInputTokenReserve'], ['AUDIO', 'audioInputTokenReserve']] as const) {
                if (!inputModalities.includes(type) && !isPositiveInt32(values[name])) {
                  form.setFieldValue(name, initialValues[name]);
                }
              }
            }}>
            <Space direction="vertical" size={12} style={{ width: '100%' }}>
              <Card size="small" title="模型标识">
                <Row gutter={12}>
                  <Col xs={24} sm={12}>
                    <Form.Item name="code" label="模型编码" rules={[{ required: true, whitespace: true, message: '请输入模型编码' },
                      { max: 100, message: '模型编码最多100个字符' },
                      { pattern: /^[a-zA-Z0-9][a-zA-Z0-9._-]*$/, message: '编码仅允许字母、数字、点、下划线和连字符' }]}>
                      <Input disabled={Boolean(model) || editor.pending} maxLength={100} />
                    </Form.Item>
                  </Col>
                  <Col xs={24} sm={12}>
                    <Form.Item name="modelName" label="网关模型名称" rules={[{ required: true, whitespace: true, message: '请输入网关模型名称' }]}>
                      <Input maxLength={255} />
                    </Form.Item>
                  </Col>
                </Row>
              </Card>
              <Card size="small" title="输入能力与 Token 限制">
                <Form.Item {...choiceGroupLabel} name="inputModalities" label="输入能力" extra="关闭图片或音频输入时，无效的预留值会恢复为原值。"
                  rules={[{ validator: (_, value: string[]) => value?.includes('TEXT') ? Promise.resolve() : Promise.reject(new Error('文本输入能力为必选')) }]}>
                  <Checkbox.Group {...{ role: 'group' }} aria-label="输入能力" options={[{ label: '文本（必选）', value: 'TEXT', disabled: true }, { label: '图片', value: 'IMAGE' }, { label: '音频', value: 'AUDIO' }]} />
                </Form.Item>
                <Row gutter={12}>
                  <Col xs={24} sm={12}>
                    <IntegerFormItem name="maxInputTokens" label="最大输入 Token"
                      inputProps={{ style: { width: '100%' } }} />
                  </Col>
                  <Col xs={24} sm={12}>
                    <IntegerFormItem name="maxOutputTokens" label="最大输出 Token"
                      inputProps={{ style: { width: '100%' } }} />
                  </Col>
                  <Col xs={24} sm={12}>
                    <IntegerFormItem name="imageInputTokenReserve" label="图片输入预留 Token"
                      inputProps={{ disabled: !selectedModalities.includes('IMAGE') || editor.pending, style: { width: '100%' } }} />
                  </Col>
                  <Col xs={24} sm={12}>
                    <IntegerFormItem name="audioInputTokenReserve" label="音频输入预留 Token"
                      inputProps={{ disabled: !selectedModalities.includes('AUDIO') || editor.pending, style: { width: '100%' } }} />
                  </Col>
                </Row>
              </Card>
            </Space>
          </Form>
        </ConfigProvider>
      </Space>
    </DetailDrawer>
  </>;
}
function AiModelHistory({ code, onClose, returnFocusTo }: { code: string; onClose: () => void; returnFocusTo: DrawerFocusReturnTarget }) {
  const [query, setQuery] = useState({ pageNo: 1, pageSize: 20 });
  const [page, setPage] = useState<PageResult<AiModelRevision>>();
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string>();
  const [selected, setSelected] = useState<AiModelRevision>();
  const requests = useRequestEpoch();
  const load = useCallback(async () => {
    const isCurrent = requests.begin('history'); setLoading(true); setError(undefined); setSelected(undefined);
    try { const next = await listAiModelRevisions(code, query); if (isCurrent()) setPage(next); }
    catch (failure) { if (isCurrent()) { setPage(undefined); setError(errorText(failure, '模型修订加载失败')); } }
    finally { if (isCurrent()) setLoading(false); }
  }, [code, query, requests]);
  useEffect(() => { void load(); }, [load]);
  const columns: ColumnsType<AiModelRevision & { id: string }> = [
    { title: '修订号', dataIndex: 'versionNo', width: 180 },
    { title: '动作', dataIndex: 'action', width: 90, render: (action: AiModelRevision['action']) => actions[action] },
    { title: '操作用户 ID', dataIndex: 'actorId', width: 180 },
    { title: '发生时间', dataIndex: 'occurredAt', width: 200, render: formatDateTime },
    { title: '网关模型', dataIndex: 'modelName', width: 180 },
    { title: '操作', key: 'actions', render: (_, row) => <Button onClick={() => setSelected(row)}>查看配置</Button> }
  ];
  return <DetailDrawer returnFocusTo={returnFocusTo} title={`模型修订 · ${code}`} open onClose={onClose} width={736} destroyOnHidden>
    <Space direction="vertical" style={{ width: '100%' }}>
      <Typography.Paragraph type="secondary">每次实际维护保留当时完整模型配置和真实操作用户。修订只读，不会改写已有调用证据。</Typography.Paragraph>
      <DataTableShell
        recordLayout={{ title: 'versionNo', showTitleLabel: true, status: 'action', fields: ['modelName', 'actorId', 'occurredAt'] }}
        title="修订记录" columns={columns} dataSource={(page?.items ?? []).map(row => ({ ...row, id: row.versionNo }))}
        loading={loading} error={error} onRetry={() => void load()} emptyText="暂无修订记录"
        pagination={{ ...query, total: page?.total ?? 0, onChange: (pageNo, pageSize) => setQuery({ pageNo, pageSize }) }} />
      {selected && <Descriptions title={`修订 ${selected.versionNo} 完整配置`} bordered size="small" column={{ xs: 1, sm: 2 }} styles={{ content: { overflowWrap: 'anywhere' } }}>
        <Descriptions.Item label="模型编码">{selected.code}</Descriptions.Item><Descriptions.Item label="网关模型名称">{selected.modelName}</Descriptions.Item>
        <Descriptions.Item label="状态">{selected.enabled ? '启用' : '停用'}</Descriptions.Item>
        <Descriptions.Item label="输入能力">{selected.inputModalities.map(value => modalities[value]).join('、')}</Descriptions.Item>
        <Descriptions.Item label="最大输入 / 输出 Token">{selected.maxInputTokens} / {selected.maxOutputTokens}</Descriptions.Item>
        <Descriptions.Item label="图片 / 音频输入预留 Token">{selected.imageInputTokenReserve} / {selected.audioInputTokenReserve}</Descriptions.Item>
        <Descriptions.Item label="创建时间">{selected.createdAt}</Descriptions.Item><Descriptions.Item label="最后修改时间">{selected.updatedAt}</Descriptions.Item>
      </Descriptions>}
    </Space>
  </DetailDrawer>;
}
function errorText(failure: unknown, fallback: string) {
  if (failure instanceof ApiError && (failure.status === 409 || failure.code?.includes('VERSION_CONFLICT'))) return `${failure.message}。请关闭并重新打开编辑器取得最新修订。`;
  return failure instanceof Error ? failure.message : fallback;
}
