import { ResponsiveTable } from '../../../shared/ui/DataTableShell/ResponsiveTable';
import { Alert, Button, Descriptions, Progress, Space, Typography, Upload } from 'antd';
import { DetailDrawer, type DrawerFocusReturnTarget } from '../../../shared/design/DetailDrawer';
import { useCallback, useEffect, useRef, useState } from 'react';
import * as api from '../../../shared/api/dataExchangeJobApi';
import { focusDialogButton } from '../../../shared/utils/overlayFocus';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../../shared/hooks/useSubmissionLock';
import { useEditorInteraction } from '../../../shared/hooks/useEditorInteraction';
import { useConfirmAction, useFeedback } from '../../../shared/design/useFeedback';
import { usePermission } from '../../permissions/usePermission';
import { downloadExchangeFile } from './exchangeFiles';
import { exchangeJobOutcomeLabel, exchangeJobStatusLabel } from './exchangeJobPresentation';

export function ExchangeJobDrawer({ jobId, onClose, onChanged, returnFocusTo }: {
  jobId: string; onClose: () => void; onChanged: () => void; returnFocusTo?: DrawerFocusReturnTarget;
}) {
  const [job, setJob] = useState<api.ExchangeJob>();
  const previousJob = useRef<api.ExchangeJob>();
  const sourceButton = useRef<HTMLButtonElement>(null);
  const [file, setFile] = useState<File>();
  const [uploaded, setUploaded] = useState(false);
  const [loading, setLoading] = useState(false);
  const [loadError, setLoadError] = useState<string>();
  const [error, setError] = useState<string>();
  const { message } = useFeedback();
  const [pollStopped, setPollStopped] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const requests = useRequestEpoch();
  const lock = useSubmissionLock();
  const controller = useRef<AbortController>();
  const canImport = usePermission(['data-exchange:job:import']);
  const canConfirm = usePermission(['data-exchange:job:confirm']);
  const canRetry = usePermission(['data-exchange:job:retry']);
  const canCancel = usePermission(['data-exchange:job:cancel']);
  const canDownload = usePermission(['data-exchange:job:download']);
  const confirm = useConfirmAction();
  const editor = useEditorInteraction({ open: true, identity: jobId, busy: lock.pending, onClose });
  // Polling and manual refresh can finish an operation after its submission receipt.
  useEffect(() => {
    const previous = previousJob.current;
    previousJob.current = job;
    if (job && previous?.jobId === job.jobId && (previous.status !== job.status ||
      previous.progressPercent !== job.progressPercent || previous.statistics.businessOutcome !== job.statistics.businessOutcome)) {
      onChanged();
    }
  }, [job, onChanged]);
  const refresh = useCallback(async () => {
    const current = requests.begin('detail'); setLoading(true);
    try {
      const result = await api.getExchangeJob(jobId);
      if (!current()) return;
      if (result.jobId !== jobId) throw new Error('任务响应与当前对象不一致');
      setJob(result); setLoadError(undefined); setError(undefined); setPollStopped(false);
    } catch (caught) { if (current()) { setLoadError(errorText(caught)); setPollStopped(true); } }
    finally { if (current()) setLoading(false); }
  }, [requests, jobId]);
  useEffect(() => { void refresh(); return () => { requests.invalidate('detail'); controller.current?.abort(); }; }, [requests, refresh]);
  useEffect(() => {
    if (!job || !['PENDING', 'RUNNING', 'WAITING_RETRY', 'WAITING_CALLBACK'].includes(job.status) || pollStopped || lock.pending) return;
    const timer = window.setTimeout(() => { void refresh().finally(() => setAttempt(value => value + 1)); }, 2000);
    return () => window.clearTimeout(timer);
  }, [job, pollStopped, lock.pending, refresh, attempt]);
  async function mutate(action: () => Promise<api.ExchangeJob>, acknowledgement: string, propagateFailure = false) {
    await lock.run(async () => {
      const current = requests.begin('action'); requests.invalidate('detail'); setLoading(false); setError(undefined);
      try {
        const next = await action();
        if (!current()) return;
        if (next.jobId !== jobId) throw new Error('任务响应与当前对象不一致');
        setJob(next); setPollStopped(false); message.success(acknowledgement);
      } catch (caught) {
        if (!current()) return;
        setError(errorText(caught));
        if (propagateFailure) throw caught;
      }
    });
  }
  function chooseSource(next?: File) {
    const valid = next?.name.toLowerCase().endsWith('.xlsx') && next.size > 0;
    setFile(valid ? next : undefined);
    setError(next && !valid ? '请选择 .xlsx 工作簿，文件不能为空。' : undefined);
    if (valid) editor.markDirty();
    else editor.markClean();
    return next && !valid ? Upload.LIST_IGNORE : false;
  }
  async function upload() {
    if (!file) return;
    await lock.run(async () => {
      const current = requests.begin('action'); setError(undefined);
      try {
        controller.current = new AbortController();
        await api.uploadExchangeImportSource(jobId, file, controller.current.signal);
        if (!current()) return;
        setUploaded(true); setFile(undefined); editor.markClean();
      } catch (caught) { if (current()) setError(errorText(caught)); }
    });
  }
  function download(fileCode: unknown) {
    if (typeof fileCode !== 'string' || !fileCode) return;
    void lock.run(async () => {
      const current = requests.begin('download');
      setError(undefined);
      try { controller.current = new AbortController(); await downloadExchangeFile(fileCode, 'async_job', jobId, controller.current.signal); }
      catch (caught) { if (current()) setError(errorText(caught)); }
    });
  }
  const waitingConfirmation = job?.jobType === 'data_exchange_import' && job.status === 'WAITING_INPUT'
    && job.progressDescription === 'waiting for import confirmation'
    && ['validate:template', 'validate:rows'].every(step => job.steps.some(item => item.stepName === step && item.status === 'SUCCEEDED'));
  const waitingSource = job?.jobType === 'data_exchange_import' && job.status === 'WAITING_INPUT' && job.progressDescription === 'waiting for import source';
  const busy = loading || lock.pending || Boolean(loadError);
  const outcome = job?.statistics.businessOutcome;
  return <DetailDrawer returnFocusTo={returnFocusTo} footer={null} aria-label={`交换任务 ${jobId}`} title={`交换任务 · ${jobId}`} open width={760}
    onClose={() => void editor.close()} maskClosable={!lock.pending} keyboard={!lock.pending} closable={!lock.pending}
    extra={<Button disabled={lock.pending} onClick={() => void editor.close()}>关闭任务详情</Button>}>
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      {loadError && <Alert type="error" showIcon message={loadError} action={<Button disabled={lock.pending || loading} onClick={() => void refresh()}>重试加载</Button>} />}
      {error && <Alert type="error" showIcon message={error} />}
      <Button disabled={lock.pending} loading={loading} onClick={() => void refresh()}>刷新任务</Button>
      {job && <>
        <Descriptions items={[{ key: 'type', label: '用途', children: job.jobType === 'data_exchange_import' ? '导入' : '导出' },
          { key: 'status', label: '任务状态', children: exchangeJobStatusLabel(job.status) }, { key: 'outcome', label: '业务结果', children: exchangeJobOutcomeLabel(outcome) },
          { key: 'description', label: '当前处理', children: job.progressDescription ?? '—' }]} />
        <Progress percent={job.progressPercent} status={job.status === 'FAILED' || outcome === 'VALIDATION_FAILED' ? 'exception' : job.status === 'SUCCEEDED' ? 'success' : 'active'} />
        {outcome === 'VALIDATION_FAILED' && <Alert type="error" message="导入校验失败，业务数据未提交。请下载错误报告并处理后重新发起导入。" />}
        {job.lastError && <Alert type="error" message={job.lastError} />}
        <ResponsiveTable
          recordLayout={{ title: 'stepName', status: 'status' }}
          rowKey="stepName" size="small" pagination={false} dataSource={job.steps} columns={[
          { title: '步骤', dataIndex: 'stepName' }, { title: '状态', dataIndex: 'status' },
          { title: '结果', key: 'result', render: (_, row) => <Typography.Text>{Object.entries(row.statistics).map(([key, value]) => `${key}: ${String(value)}`).join('，') || '—'}</Typography.Text> }
        ]} />
        {waitingSource && canImport && <>
          <Upload accept=".xlsx" maxCount={1} disabled={busy || uploaded} fileList={file ? [{ uid: 'import', name: file.name }] : []}
            beforeUpload={chooseSource} onRemove={() => { chooseSource(); focusDialogButton(sourceButton.current); }}>
            <Button ref={sourceButton} disabled={busy || uploaded}>选择导入源文件</Button>
          </Upload>
          <Space wrap><Button disabled={busy || !file || uploaded} onClick={() => void upload()}>上传导入源文件</Button>
            <Button disabled={busy || !!file} onClick={() => void mutate(() => api.startExchangeImportValidation(jobId), '已提交校验任务')}>开始校验</Button></Space>
          <Typography.Text type="secondary">{uploaded ? '源文件已上传，可开始校验' : '开始校验会检查任务已绑定的源文件；重新打开任务后可直接重试校验。'}</Typography.Text>
        </>}
        {waitingConfirmation && canConfirm && <Button type="primary" disabled={busy} onClick={() => void confirm({ title: '确认执行导入？', content: '校验已通过，确认后由注册处理器提交数据。', okText: '确认导入',
          onConfirm: () => mutate(() => api.confirmExchangeImport(jobId), '已确认执行导入', true) })}>确认执行导入</Button>}
        <Space wrap>
          {['FAILED', 'TIMEOUT'].includes(job.status) && canRetry && <Button disabled={busy} onClick={() => void mutate(() => api.retryExchangeJob(jobId), '重试已提交')}>重试任务</Button>}
          {['PENDING', 'RUNNING', 'WAITING_RETRY', 'WAITING_INPUT', 'WAITING_CALLBACK'].includes(job.status) && canCancel && <Button danger disabled={busy}
            onClick={() => void confirm({ title: '取消交换任务？', content: '运行中的任务将在安全点响应取消请求。', okText: '取消任务', danger: true,
              onConfirm: () => mutate(() => api.cancelExchangeJob(jobId), '取消请求已提交，状态以服务端结果为准', true) })}>取消任务</Button>}
          {canDownload && typeof job.statistics.resultFileCode === 'string' && <Button disabled={busy} onClick={() => download(job.statistics.resultFileCode)}>下载导出结果</Button>}
          {canDownload && typeof job.statistics.errorReportFileCode === 'string' && <Button disabled={busy} onClick={() => download(job.statistics.errorReportFileCode)}>下载错误报告</Button>}
        </Space>
      </>}
    </Space>
  </DetailDrawer>;
}
function errorText(caught: unknown) { return caught instanceof Error ? caught.message : '任务操作失败，请刷新后确认服务端结果'; }
