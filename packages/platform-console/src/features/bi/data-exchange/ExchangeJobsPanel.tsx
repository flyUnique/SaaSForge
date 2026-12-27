import { ResponsiveTable } from '../../../shared/ui/DataTableShell/ResponsiveTable';
import { Alert, Button, Card, Form, Modal, Select, Space, Tag } from 'antd';
import { useEffect, useId, useRef, useState, useSyncExternalStore } from 'react';
import * as api from '../../../shared/api/dataExchangeJobApi';
import type { ExchangeTemplate } from '../../../shared/api/exchangeTemplateApi';
import { ApiError } from '../../../shared/api/httpClient';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { useEditorInteraction } from '../../../shared/hooks/useEditorInteraction';
import { JsonObjectEditor } from '../../../shared/ui/JsonEditor/JsonObjectEditor';
import { JsonEntryError } from '../../../shared/ui/JsonEditor/jsonObjectEditorModel';
import type { JsonObjectEditorHandle } from '../../../shared/ui/JsonEditor/JsonObjectEditor';
import { usePermission } from '../../permissions/usePermission';
import { ExchangeJobDrawer } from './ExchangeJobDrawer';
import { ExchangeTemplatePicker } from './ExchangeTemplatePicker';
import { exchangeJobOutcomeLabel, exchangeJobStatusLabel } from './exchangeJobPresentation';

import { getAuthSessionVersion, subscribeAuthSession } from '../../../shared/api/authSessionStorage';
import { useConfirmAction } from '../../../shared/design/useFeedback';
import { recoverExchangeRequest, rememberExchangeRequest, type ExchangeRequest } from './exchangeRequestRecovery';

export function ExchangeJobsPanel() {
  const session = useSyncExternalStore(subscribeAuthSession, getAuthSessionVersion);
  return <SessionExchangeJobs key={session} session={session} />;
}

function SessionExchangeJobs({ session }: { session: string | null }) {
  const confirm = useConfirmAction();
  const [pending, setPending] = useState<ExchangeRequest | undefined>(recoverExchangeRequest);
  const [persisted, setPersisted] = useState(true);
  const uncertain = pending !== undefined;
  const [page, setPage] = useState(1);
  const [jobType, setJobType] = useState<api.ExchangeJob['jobType']>();
  const [status, setStatus] = useState<api.ExchangeJobStatus>();
  const [items, setItems] = useState<api.ExchangeJob[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string>();
  const [refresh, setRefresh] = useState(0);
  const [createOpen, setCreateOpen] = useState(false);
  const [direction, setDirection] = useState<'IMPORT' | 'EXPORT'>(pending?.direction ?? 'EXPORT');
  const [template, setTemplate] = useState<ExchangeTemplate>();
  const [format, setFormat] = useState<'XLSX' | 'CSV'>(pending?.format ?? 'XLSX');
  const [selectedJob, setSelectedJob] = useState<string>();
  const jobActions = useId();
  const refreshJobs = useRef<HTMLButtonElement>(null);
  const jsonEditor = useRef<JsonObjectEditorHandle>(null);
  const requests = useRequestEpoch();
  const canImport = usePermission(['data-exchange:job:import']);
  const canExport = usePermission(['data-exchange:job:export']);
  const editor = useEditorInteraction({ open: createOpen, onClose: () => setCreateOpen(false) });
  useEffect(() => {
    const current = requests.begin('list'); setLoading(true); setItems([]); setError(undefined);
    void api.listExchangeJobs({ pageNo: page, pageSize: 20, jobType, status }).then(result => { if (current()) { setItems(result.items); setTotal(result.total); } })
      .catch(caught => { if (current()) setError(caught instanceof Error ? caught.message : '交换任务加载失败'); })
      .finally(() => { if (current()) setLoading(false); });
    return () => requests.invalidate('list');
  }, [requests, page, jobType, status, refresh]);
  function openCreate(next: 'IMPORT' | 'EXPORT') {
    if (uncertain) return;
    setDirection(next);
    setTemplate(undefined);
    setFormat('XLSX');
    setCreateOpen(true);
  }
  function closeCreate() {
    if (editor.isLocked()) return;
    if (!pending) return void editor.close();
    setCreateOpen(false);
    setJobType(pending.direction === 'IMPORT' ? 'data_exchange_import' : 'data_exchange_export');
    setStatus(undefined);
    setPage(1);
    setRefresh(value => value + 1);
  }
  function clearRequest() {
    rememberExchangeRequest();
    setPending(undefined);
    setTemplate(undefined);
  }
  async function finishChecking() {
    if (await confirm({ title: '已核对任务受理结果？', content: '将清除本次请求及重试凭据，不会取消已受理的任务。若结果仍不明确，请保留原请求。', okText: '已核对，清除记录', cancelText: '保留请求', danger: true })
      && getAuthSessionVersion() === session) clearRequest();
  }
  const templateError = !pending && !template?.currentPublishedVersionId ? editor.error : undefined;
  function changeInput() {
    editor.markDirty();
    if (!templateError) editor.setError(undefined);
  }
  const permitted = direction === 'IMPORT' ? canImport : canExport;
  async function create() {
    if (!permitted || session !== getAuthSessionVersion()) return;
    await editor.submit(async current => {
      let command = pending;
      try {
        if (!command) {
          if (!template?.currentPublishedVersionId) { editor.setError('请选择已发布模板'); return; }
          const parameters = direction === 'EXPORT' ? jsonEditor.current?.validate(values => {
            // The export request accepts nested nulls, but its top-level parameter map cannot contain null.
            const key = Object.keys(values).find(name => values[name] === null);
            if (key !== undefined) return { path: [key], field: 'value', message: '导出参数不能为 null，请选择其他类型或删除该参数' };
          }) ?? {} : {};
          command = {
            direction, key: crypto.randomUUID(), templateId: template.id, templateVersionId: template.currentPublishedVersionId,
            format, parameters
          };
          setPersisted(rememberExchangeRequest(command));
        }
        const result = command.direction === 'IMPORT' ? await api.createExchangeImportJob(command.templateVersionId, command.key)
          : await api.createExchangeExportJob(command.templateVersionId, command.format, command.parameters, command.key);
        if (!current() || session !== getAuthSessionVersion()) return;
        clearRequest();
        editor.markClean();
        setCreateOpen(false);
        setSelectedJob(result.jobId);
        setPage(1);
        setRefresh(value => value + 1);
      } catch (caught) {
        if (!current() || session !== getAuthSessionVersion()) return;
        if (!command && caught instanceof JsonEntryError) return;
        if (command && (!(caught instanceof ApiError) || caught.kind === 'network' || caught.kind === 'server')) {
          setPending(command);
          return;
        }
        if (!pending) rememberExchangeRequest();
        editor.setError(caught instanceof Error ? caught.message : '任务输入无效');
      }
    });
  }
  const note = pending && <Alert type="warning" showIcon message="尚未确认任务受理结果"
    description={<>
      {pending.direction === 'IMPORT' ? '导入' : '导出'}模板版本 {pending.templateVersionId}。请先核对任务列表，重试会复用原请求。
      {!persisted && '浏览器无法保存本次请求，核对前请勿刷新或离开页面。'}
    </>}
    action={!createOpen && <Space wrap>
      {permitted && <Button onClick={() => setCreateOpen(true)}>返回待核对请求</Button>}
      <Button onClick={() => void finishChecking()}>已核对任务</Button>
    </Space>} />;
  return <Card size="small" role="region" aria-label="导入导出任务" extra={(canImport || canExport) && <Space wrap>{canImport && <Button disabled={createOpen || uncertain} onClick={() => openCreate('IMPORT')}>新增导入任务</Button>}
    {canExport && <Button type="primary" disabled={createOpen || uncertain} onClick={() => openCreate('EXPORT')}>新增导出任务</Button>}</Space>}>
    {!createOpen && note}
    {error && <Alert type="error" message={error} action={<Button onClick={() => setRefresh(value => value + 1)}>重试加载</Button>} />}
    <Space wrap style={{ marginBottom: 16 }}>
      <Select aria-label="交换任务用途" allowClear placeholder="全部用途" value={jobType} style={{ width: 180 }} options={[
        { value: 'data_exchange_import', label: '导入' }, { value: 'data_exchange_export', label: '导出' }]}
        onChange={value => { requests.invalidate('list'); setJobType(value); setPage(1); }} />
      <Select aria-label="交换任务状态" allowClear placeholder="全部状态" value={status} style={{ width: 180 }} options={api.exchangeJobStatuses.map(value => ({ value, label: exchangeJobStatusLabel(value) }))}
        onChange={value => { requests.invalidate('list'); setStatus(value); setPage(1); }} />
      <Button onClick={() => { requests.invalidate('list'); setJobType(undefined); setStatus(undefined); setPage(1); setRefresh(value => value + 1); }}>重置</Button>
      <Button ref={refreshJobs} onClick={() => setRefresh(value => value + 1)}>刷新任务列表</Button>
    </Space>
    <ResponsiveTable
      recordLayout={{ title: 'jobId', showTitleLabel: true, status: 'status', fields: ['use', 'progress', 'result'] }}
      size="small" rowKey="jobId" loading={loading} dataSource={items} scroll={{ x: 650 }} pagination={{ current: page, pageSize: 20, total, showSizeChanger: false,
      showTotal: value => `共 ${value} 条`, onChange: value => { requests.invalidate('list'); setPage(value); } }} columns={[
      { title: '任务 ID', dataIndex: 'jobId' }, { title: '用途', key: 'use', render: (_, row) => row.jobType === 'data_exchange_import' ? '导入' : '导出' },
      { title: '状态', dataIndex: 'status', render: (value: api.ExchangeJobStatus) => <Tag>{exchangeJobStatusLabel(value)}</Tag> }, { title: '进度', key: 'progress', render: (_, row) => `${row.progressPercent}%` },
      { title: '业务结果', key: 'result', render: (_, row) => exchangeJobOutcomeLabel(row.statistics.businessOutcome) },
      { title: '操作', key: 'actions', render: (_, row) => <Button id={`${jobActions}-${row.jobId}`} aria-label={`查看交换任务 ${row.jobId}`} onClick={() => setSelectedJob(row.jobId)}>详情</Button> }
    ]} />
    <Modal aria-label={`新增${direction === 'IMPORT' ? '导入' : '导出'}任务`} title={`新增${direction === 'IMPORT' ? '导入' : '导出'}任务`} open={createOpen}
      destroyOnHidden onCancel={closeCreate} maskClosable={!editor.pending} closable={!editor.pending} keyboard={!editor.pending}
      footer={<Space wrap><Button disabled={editor.pending} onClick={closeCreate}>{uncertain ? '收起并核对任务' : '取消'}</Button>
        <Button type="primary" disabled={!permitted} loading={editor.pending} onClick={() => void create()}>{uncertain ? '重试同一请求' : '创建交换任务'}</Button></Space>}>
      {createOpen && note}
      {editor.error && !templateError && <Alert type="error" showIcon message={editor.error} />}
      <Form layout="vertical" scrollToFirstError={{ focus: true }}>
        <Form.Item label="已发布模板" required validateStatus={templateError ? 'error' : undefined} help={templateError}>
          <ExchangeTemplatePicker key={direction} direction={direction} value={pending?.templateId ?? template?.id}
            disabled={editor.pending || uncertain} invalid={Boolean(templateError)}
            onChange={value => { editor.markDirty(); editor.setError(undefined); setTemplate(value); }} />
        </Form.Item>
        {direction === 'EXPORT' && <>
          <Form.Item label="输出格式"><Select aria-label="输出格式" value={format} disabled={editor.pending || uncertain} options={[{ value: 'XLSX', label: 'XLSX 工作簿' }, { value: 'CSV', label: 'CSV' }]}
            onChange={value => { changeInput(); setFormat(value); }} /></Form.Item>
          <Form.Item label="查询参数"><JsonObjectEditor ref={jsonEditor} value={pending?.parameters} disabled={editor.pending || uncertain} ariaLabelPrefix="导出参数" onEdit={changeInput} /></Form.Item>
        </>}
      </Form>
    </Modal>
    {selectedJob && <ExchangeJobDrawer key={selectedJob} jobId={selectedJob} onClose={() => setSelectedJob(undefined)}
      returnFocusTo={() => document.getElementById(`${jobActions}-${selectedJob}`) ?? refreshJobs.current}
      onChanged={() => setRefresh(value => value + 1)} />}
  </Card>;
}
