import { DownloadOutlined } from '@ant-design/icons';
import { Alert, Button } from 'antd';
import { useLayoutEffect, useRef, type ComponentRef, type MutableRefObject } from 'react';
import type { useReportExport } from './useReportExport';

type Props = {
  state: ReturnType<typeof useReportExport>;
  canDownload: boolean;
  trigger: MutableRefObject<Element | null>;
};

function exportMessage({ error, busy, tracking, pollAttempt, pollStopped, result }: Props['state']) {
  if (error) return error;
  if (tracking && pollAttempt > 0) return '导出状态暂时不可用，正在重试查询。';
  if (!result) return busy ? '正在提交导出任务…' : undefined;
  if (pollStopped) return '正在查询导出状态…';
  switch (result.status) {
    case 'SUCCEEDED': return '导出完成';
    case 'FAILED':
    case 'CANCELLED': return result.errorMessage ?? '导出未完成';
    case 'RUNNING': return '正在生成导出文件';
    default: return '导出任务排队中';
  }
}

export function ReportExportNotice({ state, canDownload, trigger }: Props) {
  const { busy, error, result, retry, tracking, pollAttempt } = state;
  const label = useRef<HTMLSpanElement>(null);
  const action = useRef<ComponentRef<typeof Button>>(null);
  const warning = tracking && pollAttempt > 0;
  const complete = result?.status === 'SUCCEEDED';
  const failed = result?.status === 'FAILED' || result?.status === 'CANCELLED';
  const downloadable = complete && !!result.fileCode && canDownload;
  const message = exportMessage(state);

  useLayoutEffect(() => {
    const status = label.current;
    if (!status) return;
    const doc = status.ownerDocument;
    const from = trigger.current;
    trigger.current = null;
    // A submit disables its button or closes the menu. Follow the task only while
    // the user stays on its status, never after moving to a workbook control.
    if (doc.activeElement === status || (from && (doc.activeElement === from || doc.activeElement === doc.body))) {
      (action.current ?? status).focus();
    }
  }, [message, downloadable, retry, trigger]);

  if (!message) return null;
  return <Alert showIcon type={error || failed ? 'error' : warning ? 'warning' : complete ? 'success' : 'info'}
    message={<span ref={label} role="status" tabIndex={-1}>{message}</span>}
    action={retry
      ? <Button ref={action} onClick={(event) => { trigger.current = event.currentTarget; void retry(); }}>重试导出</Button>
      : downloadable
        ? <Button ref={action} type="primary" icon={<DownloadOutlined aria-hidden />} loading={busy}
            onClick={() => void state.download()}>下载 {result.format}</Button>
        : undefined}
  />;
}
