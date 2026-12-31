import { CopyableText } from '../../../shared/design/CopyableText';
import { ConsoleTabs } from '../../../shared/design/ConsoleTabs';
import { editorErrorScroll } from '../../../shared/utils/formValidation';
import { focusDialogButton, focusDrawerResult, restoreOverlayFocus } from '../../../shared/utils/overlayFocus';
import { ManagementWorkspace } from '../../../shared/design/ManagementWorkspace';
import { DataTableShell } from '../../../shared/ui/DataTableShell/DataTableShell';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../../shared/hooks/useDraftNavigationGuard';
import { DetailDrawer, type DrawerFocusReturnTarget } from '../../../shared/design/DetailDrawer';
import { Alert, Button, Descriptions, Form, Input, InputNumber, Select, Space, Tag, Typography, Upload } from 'antd';
import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import * as api from '../../../shared/api/exchangeTemplateApi';
import { ApiError } from '../../../shared/api/httpClient';
import { useEditorInteraction } from '../../../shared/hooks/useEditorInteraction';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../../shared/hooks/useSubmissionLock';
import { useConfirmAction, useFeedback } from '../../../shared/design/useFeedback';
import { JsonObjectEditor } from '../../../shared/ui/JsonEditor/JsonObjectEditor';
import type { ReactNode } from 'react';
import type { DrawerProps } from 'antd';
import './exchangeWorkspace.css';
import type { JsonObjectEditorHandle } from '../../../shared/ui/JsonEditor/JsonObjectEditor';
import { usePermission } from '../../permissions/usePermission';
import { useExchangeCatalog } from './ExchangeCatalog';
import { ExchangePublishedQueryPicker } from './ExchangePublishedQueryPicker';
import { downloadExchangeFile, uploadExchangeWorkbook } from './exchangeFiles';
import { versionStatusColor, versionStatusLabel } from './exchangeVersionPresentation';

type TemplateFields = Omit<api.CreateExchangeTemplateVersion, 'definition'>;

const processingOptions: { direction: api.ExchangeTemplate['direction']; value: api.ExchangeTemplateVersion['processingMode']; label: string }[] = [
  { direction: 'IMPORT', value: 'STRICT_TEMPLATE', label: '严格模板导入' },
  { direction: 'EXPORT', value: 'DIRECT_WRITE', label: '直接输出' },
  { direction: 'EXPORT', value: 'TEMPLATE_FILL', label: '填充工作簿模板' }
];
const executionOptions: { value: NonNullable<api.ExchangeTemplateVersion['importExecutionMode']>; label: string }[] = [
  { value: 'REQUIRE_CONFIRMATION', label: '校验后人工确认' },
  { value: 'AUTO_EXECUTE', label: '校验通过自动执行' }
];
const commitModeLabels = { ATOMIC: '全部成功后提交', PARTIAL: '允许部分提交' };
const sourceLabels = { ONLINE: '在线配置', CODE: '代码登记' };

export function ExchangeTemplateDrawer({ template, onClose, onChanged, presentation = 'drawer', onOpenWorkspace, initialVersionId, onVersionChange, returnFocusTo }: {
  template: api.ExchangeTemplate;
  onClose: () => void;
  onChanged: () => void;
  presentation?: 'drawer' | 'workspace';
  onOpenWorkspace?: (versionId?: string) => void;
  initialVersionId?: string;
  onVersionChange?: (versionId?: string) => void;
  returnFocusTo?: DrawerFocusReturnTarget;
}) {
  const [versions, setVersions] = useState<api.ExchangeTemplateVersion[]>([]);
  const [version, setVersion] = useState<api.ExchangeTemplateVersion>();
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState(10);
  const versionEntries = useRef<Record<string, HTMLElement | null>>({});
  const selectedVersionId = useRef<string>();
  const surface = useRef<HTMLDivElement>(null);
  const returnEntry = useRef<string>();
  const [routeTarget, setRouteTarget] = useState<string | null>();
  const [activeSection, setActiveSection] = useState('configuration');
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(false);
  const [initialVersionLoading, setInitialVersionLoading] = useState(Boolean(initialVersionId));
  const [listError, setListError] = useState<string>();
  const [versionError, setVersionError] = useState<{ id: string; message: string }>();
  const [feedback, setFeedback] = useState<'saved' | 'validated' | 'sealed' | 'transition' | { error: string }>();
  const resultNotice = useRef<HTMLSpanElement>(null);
  const actionTrigger = useRef<HTMLElement>();
  const { message } = useFeedback();
  const [creating, setCreating] = useState(false);
  const [settings] = Form.useForm<TemplateFields>();
  const initialSettings: TemplateFields = {
    processingMode: template.direction === 'IMPORT' ? 'STRICT_TEMPLATE' : 'DIRECT_WRITE',
    importExecutionMode: 'REQUIRE_CONFIRMATION', maxRows: 1000, timeoutSeconds: 60
  };
  const importCatalog = useExchangeCatalog(creating && template.direction === 'IMPORT', api.listExchangeImportHandlers);
  const handlerCode = Form.useWatch('importHandlerCode', settings);
  const handler = importCatalog.data?.find(item => item.handlerCode === handlerCode);
  const ready = template.direction !== 'IMPORT' || Boolean(handler?.supportedCommitModes.length);
  const [definition, setDefinition] = useState<Record<string, unknown>>({});
  const workbookButton = useRef<HTMLButtonElement>(null);
  const [file, setFile] = useState<File>();
  const [reason, setReason] = useState('');
  const [configDirty, setConfigDirty] = useState(false);
  const jsonEditor = useRef<JsonObjectEditorHandle>(null);
  const uploadController = useRef<AbortController>();
  const requests = useRequestEpoch();
  const lock = useSubmissionLock();
  const confirm = useConfirmAction();
  const canCreate = usePermission(['data-exchange:template:create']);
  const canUpdate = usePermission(['data-exchange:template:update']);
  const canSubmit = usePermission(['data-exchange:template:submit']);
  const canApprove = usePermission(['data-exchange:template:approve']);
  const canArchive = usePermission(['data-exchange:template:archive']);
  const canDownload = usePermission(['data-exchange:template:download']);
  const editor = useEditorInteraction({ open: true, identity: template.id, busy: lock.pending, onClose });
  const { dirty: draftDirty, markDirty, markClean } = editor;
  const navigation = useDraftNavigationGuard(draftDirty || lock.pending, onClose, { pending: lock.pending });
  const versionWorkspace = creating || Boolean(version);
  const resetEditor = useCallback((next?: api.ExchangeTemplateVersion, create = false) => {
    selectedVersionId.current = next?.versionId;
    markClean();
    setVersion(next);
    setCreating(create);
    setDefinition(next?.definition ?? {});
    setActiveSection('configuration');
    setConfigDirty(false);
    setFile(undefined);
    setReason('');
    setFeedback(undefined);
    setVersionError(undefined);
  }, [markClean]);
  function markEdited() {
    setFeedback(undefined);
    markDirty();
  }
  const editable = creating || version?.status === 'DRAFT';
  const load = useCallback(async () => {
    const current = requests.begin('versions');
    setLoading(true);
    setListError(undefined);
    try {
      const result = await api.listExchangeTemplateVersions(template.id, { pageNo: page, pageSize });
      if (!current()) return;
      if (result.items.some(item => item.resourceId !== template.id)) throw new Error('版本归属与当前模板不一致');
      setVersions(result.items); setTotal(result.total);
    } catch (caught) { if (current()) setListError(errorText(caught)); }
    finally { if (current()) setLoading(false); }
  }, [requests, template.id, page, pageSize]);
  const loadVersion = useCallback(async (id: string) => {
    const current = requests.begin('initialVersion');
    setInitialVersionLoading(true);
    setVersionError(undefined);
    try {
      const result = await api.getExchangeTemplateVersion(id);
      if (!current()) return;
      if (result.versionId !== id) throw new Error('版本标识与请求不一致');
      if (result.resourceId !== template.id) throw new Error('版本归属与当前模板不一致');
      resetEditor(result);
    } catch (caught) {
      if (current()) setVersionError({ id, message: errorText(caught) });
    } finally {
      if (current()) setInitialVersionLoading(false);
    }
  }, [requests, template.id, resetEditor]);

  useLayoutEffect(() => {
    if (initialVersionId && initialVersionId === selectedVersionId.current) return;
    resetEditor();
    setInitialVersionLoading(false);
    if (initialVersionId) void loadVersion(initialVersionId);
    return () => requests.invalidate('initialVersion');
  }, [initialVersionId, loadVersion, requests, resetEditor]);

  // Wait for the router to acknowledge the selection before restoring a clickable list entry.
  const routing = !!onVersionChange && routeTarget !== undefined && routeTarget !== (initialVersionId ?? null);
  useEffect(() => {
    if (routeTarget === undefined || lock.pending || draftDirty) return;
    if (routing) onVersionChange(routeTarget ?? undefined);
    else setRouteTarget(undefined);
  }, [routeTarget, routing, lock.pending, draftDirty, onVersionChange]);

  useEffect(() => { void load(); return () => requests.invalidate('versions'); }, [load, requests]);
  useEffect(() => {
    const first = importCatalog.data?.[0];
    if (creating && first) settings.setFieldsValue({
      importHandlerCode: first.handlerCode, importCommitMode: first.supportedCommitModes[0]
    });
  }, [creating, importCatalog.data, settings]);
  useEffect(() => () => { uploadController.current?.abort(); }, []);

  async function run(action: (isCurrent: () => boolean) => Promise<void>, reportInConfirmation = false) {
    const trigger = surface.current?.ownerDocument.activeElement;
    await lock.run(async () => {
      actionTrigger.current = trigger instanceof HTMLElement ? trigger : undefined;
      const current = requests.begin('action');
      if (!current()) return;
      setFeedback(undefined);
      try { await action(current); if (!current()) return; onChanged(); await load(); }
      catch (caught) {
        if (!current()) return;
        if (reportInConfirmation) throw caught;
        setFeedback({ error: errorText(caught) });
      }
    });
  }
  function selectVersion(next: api.ExchangeTemplateVersion) {
    resetEditor(next);
    setRouteTarget(next.versionId);
  }
  async function createDraft(values: TemplateFields) {
    if (!creating || !canCreate || !ready) return;
    await run(async current => {
      const input = jsonEditor.current?.validate() ?? definition;
      const next = await api.createExchangeTemplateVersion(template.id, { ...values, definition: input });
      if (!current()) return;
      if (next.resourceId !== template.id) throw new Error('版本归属与当前模板不一致');
      selectVersion(next);
      message.success('版本草稿已创建');
    });
  }
  function updateVersion(
    target: api.ExchangeTemplateVersion,
    action: (id: string) => Promise<api.TemplateVersionReceipt & { definition?: api.ExchangeTemplateVersion['definition'] }>,
    reportInConfirmation = false
  ) {
    return run(async current => {
      const receipt = await action(target.versionId);
      if (!current()) return;
      if (receipt.resourceId !== template.id || receipt.versionId !== target.versionId ||
          receipt.source !== target.source || receipt.versionNo !== target.versionNo) {
        throw new Error('模板版本归属或标识不一致');
      }
      // A decision may have used a concurrent edit. Never pair that digest with our older definition.
      if (receipt.status !== 'DRAFT' && receipt.contentDigest !== target.contentDigest) {
        resetEditor();
        await loadVersion(target.versionId);
        return;
      }
      const next = { ...target, ...receipt };
      setVersion(next);
      setDefinition(next.definition);
      setConfigDirty(false);
      markClean();
      if (file) markDirty();
      setFeedback(receipt.status === 'DRAFT' ? 'saved' : 'transition');
    }, reportInConfirmation);
  }

  function confirmArchiveVersion(target: api.ExchangeTemplateVersion) {
    if (lock.isLocked()) return;
    void confirm({
      title: `归档模板“${template.templateCode}”的版本 ${target.versionNo}？`,
      content: '该版本将停止用于新任务。',
      okText: '归档版本',
      danger: true,
      getErrorMessage: errorText,
      onConfirm: async () => { await updateVersion(target, api.archiveExchangeTemplateVersion, true); }
    });
  }
  function applyValidation(target: api.ExchangeTemplateVersion, result: api.TemplateValidation) {
    if (result.versionId !== target.versionId || (result.valid && target.processingMode !== 'DIRECT_WRITE' && !result.templateFileCode)) {
      throw new Error('模板工作簿与当前版本不匹配，请重新打开版本核对');
    }
    setVersion({ ...target, templateFileCode: result.templateFileCode, contentDigest: result.contentDigest });
  }

  async function uploadWorkbook() {
    if (!version || !file || configDirty) return;
    const selectedVersion = version;
    await run(async current => {
      const controller = new AbortController(); uploadController.current = controller;
      const uploaded = await uploadExchangeWorkbook(file, 'exchange_template_version', selectedVersion.versionId, 'EXCHANGE_TEMPLATE_SOURCE', controller.signal);
      if (!current()) return;
      const result = await api.uploadExchangeTemplateWorkbook(selectedVersion.versionId, selectedVersion.contentDigest, uploaded.fileCode);
      if (!current()) return;
      applyValidation(selectedVersion, result);
      if (result.valid) {
        setFile(undefined);
        markClean();
        setFeedback('sealed');
        message.success('工作簿已校验并封存');
      } else setFeedback({ error: `工作簿校验未通过：${result.validationStatus}` });
    });
  }
  async function validateVersion() {
    if (!version) return;
    await run(async current => {
      const result = await api.validateExchangeTemplateVersion(version.versionId);
      if (!current()) return;
      applyValidation(version, result);
      setFeedback(result.valid ? 'validated' : { error: `模板校验未通过：${result.validationStatus}` });
    });
  }
  const busy = lock.pending || routing || initialVersionLoading || (!versionWorkspace && loading);
  const listLocked = busy || Boolean(versionError || listError);
  useLayoutEffect(() => {
    if (versionWorkspace) {
      const tab = surface.current?.querySelector<HTMLElement>('[role="tab"][aria-selected="true"]') ?? null;
      // A removed retry button can temporarily leave focus on the page's recovery target.
      focusDrawerResult(tab, tab?.closest('main') ?? undefined);
    }
  }, [versionWorkspace, version?.versionId]);
  useLayoutEffect(() => {
    if (!busy && feedback) focusDrawerResult(resultNotice.current, actionTrigger.current);
  }, [busy, feedback]);
  useLayoutEffect(() => {
    const entry = returnEntry.current;
    if (versionWorkspace || !entry || busy) return;
    returnEntry.current = undefined;
    // Measuring the drawer can replace table buttons with record cards in a second layout pass.
    queueMicrotask(() => {
      const table = surface.current?.querySelector<HTMLElement>('.data-table-shell[role="region"]');
      if (!table) return;
      const button = versionEntries.current[entry];
      const target = button && !button.matches(':disabled') ? button : table;
      restoreOverlayFocus(() => target);
      if (target === target.ownerDocument.activeElement) target.scrollIntoView?.({ block: 'nearest', inline: 'nearest' });
    });
  }, [versionWorkspace, busy, versionError]);

  function returnToList() {
    void editor.discard(() => {
      returnEntry.current = version?.versionId ?? versionError?.id ?? initialVersionId ?? 'new';
      resetEditor();
      setRouteTarget(null);
    });
  }

  const mode = Form.useWatch('processingMode', settings);
  const effectiveMode = version?.processingMode ?? mode;
  return <>
    {navigation.hasRouter && <DraftRouteGuard blocked={draftDirty || lock.pending} pending={lock.pending} />}
    <ExchangeTemplateSurface returnFocusTo={returnFocusTo} inline={presentation === 'workspace'} onBack={() => void navigation.onBack()} aria-label={`模板管理 ${template.templateCode}`} title={`模板管理 · ${template.templateCode}`} open width={736}
    maskClosable={!lock.pending} keyboard={!lock.pending} closable={!lock.pending} onClose={() => void editor.close()}
    extra={<Space>{onOpenWorkspace && <Button disabled={busy} onClick={() => { const open = () => onOpenWorkspace(versionWorkspace && !creating ? version?.versionId : undefined); if (navigation.hasRouter) open(); else void editor.discard(open); }}>打开完整工作区</Button>}<Button disabled={lock.pending} onClick={() => void editor.close()}>关闭模板管理</Button></Space>}>
    <Space ref={surface} className={presentation === 'workspace' ? 'exchange-template-workspace' : undefined} direction="vertical" size={16} style={{ width: '100%' }}>
      {initialVersionLoading && <span role="status">正在读取指定模板版本…</span>}
      {versionError && <Alert type="error" showIcon
        message={`无法加载模板版本 ID ${versionError.id}`} description={versionError.message}
        action={<Space wrap>
          <Button onClick={() => void loadVersion(versionError.id)}>重试加载指定版本</Button>
          <Button onClick={returnToList}>返回版本列表</Button>
        </Space>} />}
      {typeof feedback === 'object' && <Alert type="error" showIcon message={<span ref={resultNotice} tabIndex={-1}>{feedback.error}</span>} />}
      <Descriptions size="small" items={[{ key: 'direction', label: '用途', children: template.direction === 'IMPORT' ? '导入' : '导出' },
        { key: 'metadataScope', label: '范围', children: template.metadataScope === 'APP' ? 'App共享' : '当前租户' }]} />
      {!versionWorkspace && <DataTableShell recordLayout={{ title: 'versionNo', showTitleLabel: true, status: 'status' }} title="模板版本" ariaLabel="数据交换模板版本" dataSource={versions.map(row => ({ ...row, id: row.versionId }))} loading={loading} error={listError} onRetry={() => void load()}
        pagination={{ pageNo: page, pageSize, total, onChange: (next, size) => { setPage(next); setPageSize(size); } }}
        toolbar={canCreate && <Button ref={element => { versionEntries.current.new = element; }} disabled={listLocked} onClick={() => resetEditor(undefined, true)}>新建版本</Button>}
        columns={[
          { title: '版本', dataIndex: 'versionNo' },
          { title: '状态', dataIndex: 'status', render: (_, row) => <Tag color={versionStatusColor(row.status)}>{versionStatusLabel(row.status)}</Tag> },
          { title: '来源', dataIndex: 'source', render: (_, row) => sourceLabels[row.source] },
          { title: '操作', key: 'actions', render: (_, row) => <Button ref={element => { versionEntries.current[row.versionId] = element; }} disabled={listLocked} onClick={() => selectVersion(row)}>查看版本 {row.versionNo}</Button> }
        ]} />}
      {versionWorkspace && (creating || version) && <ManagementWorkspace title={creating ? '新版本配置' : `版本 ${version?.versionNo}`} backLabel="返回版本列表" backDisabled={busy} onBack={returnToList}>
        <ConsoleTabs tabListLabel="交换模板设置" activeKey={activeSection} onChange={setActiveSection} items={[
          { key: 'configuration', label: '配置定义', forceRender: true, children: <>
        <Form<TemplateFields> form={settings} name="exchange-template" initialValues={initialSettings} clearOnDestroy
          onValuesChange={markEdited} onFinish={values => void createDraft(values)}
          layout="vertical" scrollToFirstError={editorErrorScroll}>
          {creating ? <>
            <Form.Item label="处理方式" name="processingMode">
              <Select aria-label="处理方式" disabled={busy} options={processingOptions.filter(option => option.direction === template.direction)} />
            </Form.Item>
            {template.direction === 'EXPORT' ? (
              <Form.Item label="已发布查询" name="queryVersionId" rules={[{ required: true, message: '请选择已发布查询' }]}>
                <ExchangePublishedQueryPicker metadataScope={template.metadataScope} disabled={busy} />
              </Form.Item>
            ) : <>
              {importCatalog.error ? <Alert type="error" showIcon message="导入处理器加载失败" description={importCatalog.error}
                action={<Button disabled={busy} onClick={() => void importCatalog.retry()}>重试加载导入处理器</Button>} />
                : !importCatalog.data ? <Alert type="info" message="正在加载导入处理器…" />
                : !importCatalog.data.length && <Alert type="warning" message="当前服务未注册导入处理器，请由接入模块提供后再创建导入版本。" />}
              <Form.Item label="导入处理器" name="importHandlerCode" rules={[{ required: true, message: '请选择已注册导入处理器' }]}>
                <Select aria-label="导入处理器" disabled={busy || !importCatalog.data?.length} loading={importCatalog.loading}
                  showSearch optionFilterProp="label" placeholder="请选择导入处理器" notFoundContent="暂无可用选项"
                  options={importCatalog.data?.map(item => ({ value: item.handlerCode, label: item.handlerCode }))}
                  onChange={code => settings.setFieldValue('importCommitMode',
                    importCatalog.data?.find(item => item.handlerCode === code)?.supportedCommitModes[0])} />
              </Form.Item>
              <Form.Item label="提交模式" name="importCommitMode" rules={[{ required: true, message: '请选择提交模式' }]}>
                <Select aria-label="提交模式" disabled={busy || !ready}
                  options={handler?.supportedCommitModes.map(value => ({ value, label: commitModeLabels[value] }))} />
              </Form.Item>
              <Form.Item label="执行模式" name="importExecutionMode">
                <Select aria-label="执行模式" disabled={busy} options={executionOptions} />
              </Form.Item>
            </>}
            {([['maxRows', '最大行数'], ['timeoutSeconds', '超时秒数']] as const).map(([name, label]) =>
              <Form.Item key={name} name={name} label={label} rules={[{ required: true, type: 'integer', min: 1, max: 2147483647,
                message: label + '应为 1 至 2147483647 的整数' }]}>
                <InputNumber aria-label={label} disabled={busy} />
              </Form.Item>
            )}
          </> : version && <Descriptions size="small" items={[
            { key: 'mode', label: '处理方式', children: processingOptions.find(option => option.value === version.processingMode)?.label ?? version.processingMode },
            { key: 'handler', label: template.direction === 'IMPORT' ? '导入处理器编码' : '查询版本 ID', children: version.queryVersionId ?? version.importHandlerCode ?? '—' },
            { key: 'commit', label: '提交模式', children: version.importCommitMode ? commitModeLabels[version.importCommitMode] : '—' },
            { key: 'execution', label: '执行模式', children: executionOptions.find(option => option.value === version.importExecutionMode)?.label ?? '—' },
            { key: 'rows', label: '最大行数', children: version.maxRows },
            { key: 'timeout', label: '超时秒数', children: version.timeoutSeconds },
            { key: 'source', label: '来源', children: sourceLabels[version.source] },
            { key: 'status', label: '状态', children: <Tag color={versionStatusColor(version.status)}>{versionStatusLabel(version.status)}</Tag> }
          ]} />}
          <Form.Item label="模板配置" extra="配置工作表、表头及列映射。校验和发布由服务端检查定义与能力。"><JsonObjectEditor ref={jsonEditor} value={definition} disabled={busy || !editable || (!creating && !canUpdate)} onEdit={() => { markEdited(); setConfigDirty(true); }} ariaLabelPrefix="模板配置" /></Form.Item>
          <Space className="exchange-template-actions" wrap>{creating ? <Button type="primary" disabled={busy || !canCreate || !ready} loading={lock.pending} htmlType="submit">创建版本草稿</Button>
            : version?.status === 'DRAFT' && canUpdate && <Button disabled={busy} onClick={() => void updateVersion(version, id => api.updateExchangeTemplateDraft(id, version.contentDigest, jsonEditor.current?.validate() ?? definition))}>保存模板配置</Button>}
            {feedback === 'saved' && <span ref={resultNotice} role="status" tabIndex={-1}>模板配置已保存</span>}
          </Space>
        </Form>
          </> },
          { key: 'workbook', label: '模板工作簿', forceRender: true, children: <>
          {!creating && version?.status === 'DRAFT' && effectiveMode !== 'DIRECT_WRITE' && canUpdate && <Form.Item label="模板工作簿" extra={configDirty ? '请先保存模板配置，再上传并封存工作簿。' : undefined} style={{ marginTop: 16 }}>
            <Upload accept=".xlsx" maxCount={1} beforeUpload={value => { if (!value.name.toLowerCase().endsWith('.xlsx')) { setFeedback({ error: '请选择 .xlsx 工作簿' }); return Upload.LIST_IGNORE; } markEdited(); setFile(value); return false; }}
              fileList={file ? [{ uid: 'workbook', name: file.name }] : []}
              onRemove={() => { setFile(undefined); markEdited(); focusDialogButton(workbookButton.current); }} disabled={busy}>
              <Button ref={workbookButton} disabled={busy}>选择模板工作簿</Button>
            </Upload><Button disabled={busy || !file || configDirty} style={{ marginTop: 8 }} onClick={() => void uploadWorkbook()}>上传并封存工作簿</Button>
          </Form.Item>}

          {(creating || effectiveMode === 'DIRECT_WRITE') && <Alert type="info" message={creating ? '请先创建版本草稿，再上传模板工作簿。' : '直接输出模式无需模板工作簿。'} />}
          {!creating && version && (version.templateFileCode || version.status !== 'DRAFT') &&
            <Typography.Paragraph><span ref={feedback === 'sealed' ? resultNotice : undefined} tabIndex={-1} role="status">
              工作簿引用：{version.templateFileCode ?? '无'}
            </span></Typography.Paragraph>}
          </> },
          { key: 'lifecycle', label: '校验与发布', forceRender: true, children: <>
          <Typography.Paragraph type="secondary">保存配置、封存工作簿后，再进行校验与审核。版本的状态和权限决定可用操作。</Typography.Paragraph>
          {!creating && version && <span ref={feedback === 'transition' ? resultNotice : undefined} tabIndex={-1} role="status">
            版本状态：{versionStatusLabel(version.status)}
          </span>}
          {feedback === 'validated' && <div><span ref={resultNotice} tabIndex={-1} role="status">模板校验通过</span></div>}
          {!creating && version && <Descriptions size="small" items={[{
            key: 'digest', label: '内容摘要值', children: <CopyableText label="内容摘要值" value={version.contentDigest} />
          }]} />}
        {!creating && version && <Space className="exchange-template-actions" wrap style={{ marginTop: 16 }}>
          {version.status === 'DRAFT' && canUpdate && <Button disabled={busy || configDirty || !!file} onClick={() => void validateVersion()}>校验模板</Button>}
          {version.status === 'DRAFT' && canSubmit && <Button disabled={busy || configDirty || !!file} onClick={() => void updateVersion(version, api.submitExchangeTemplateVersion)}>提交审核</Button>}
          {version.status === 'PENDING_REVIEW' && canApprove && <>
            <Button type="primary" disabled={busy} onClick={() => void confirm({ title: '发布模板版本？', content: '发布后可用于导入导出任务。除超级管理员外，创建人、最后编辑人和提交人不能批准此版本。', okText: '发布' }).then(approved => { if (approved) void updateVersion(version, api.approveExchangeTemplateVersion); })}>审批发布</Button>
            <Input aria-label="驳回原因" value={reason} disabled={busy} onChange={event => { markEdited(); setReason(event.target.value); }} placeholder="填写驳回原因" />
            <Button danger disabled={busy || !reason.trim()} onClick={() => void updateVersion(version, id => api.rejectExchangeTemplateVersion(id, reason.trim()))}>驳回版本</Button>
          </>}
          {version.status === 'PUBLISHED' && canArchive && <Button danger disabled={busy} onClick={() => confirmArchiveVersion(version)}>归档版本</Button>}
          {['PUBLISHED', 'ARCHIVED'].includes(version.status) && version.templateFileCode && canDownload && <Button disabled={busy} onClick={() => void run(async () => { const controller = new AbortController(); uploadController.current = controller;
              await downloadExchangeFile(version.templateFileCode!, 'exchange_template_version', version.versionId, controller.signal); })}>下载模板工作簿</Button>}
        </Space>}

          </> }
        ]} />
      </ManagementWorkspace>}
    </Space>
  </ExchangeTemplateSurface>
  </>;
}
function errorText(caught: unknown) {
  if (caught instanceof ApiError && caught.code === 'EXCHANGE_SELF_APPROVAL_FORBIDDEN') {
    return '请由其他审核人处理。创建人、最后编辑人和提交人不能执行此操作。';
  }
  return caught instanceof Error ? caught.message : '模板操作失败，输入已保留';
}

function ExchangeTemplateSurface({ inline, onBack, children, ...props }: DrawerProps & { inline: boolean; onBack: () => void; children: ReactNode; returnFocusTo?: DrawerFocusReturnTarget }) {
  if (inline) return <ManagementWorkspace title={props.title} backLabel="返回数据接入" backDisabled={props.closable === false} onBack={onBack}>{children}</ManagementWorkspace>;
  return <DetailDrawer {...props} footer={null}>{children}</DetailDrawer>;
}
