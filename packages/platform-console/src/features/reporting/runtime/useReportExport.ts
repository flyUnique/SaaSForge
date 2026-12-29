import { useCallback, useEffect, useRef, useState } from 'react';
import type { CreateReportExportPayload, ReportExportFormat, ReportExportView } from '../../../entities/reporting/snapshotTypes';
import { ApiError } from '../../../shared/api/httpClient';
import { createReportRequestKey } from '../execution/reportRequestKey';
import type { ReportRuntimeGateway } from './ReportRuntimeGateway';

export type ReportExportGateway = Pick<ReportRuntimeGateway, 'createSnapshotExport' | 'getSnapshotExport' | 'downloadExport'>;

export function useReportExport(snapshotId: string | undefined, gateway: ReportExportGateway) {
  const [result, setResult] = useState<ReportExportView>();
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);
  const [activeFormat, setActiveFormat] = useState<ReportExportFormat>();
  const [retryCommand, setRetryCommand] = useState<CreateReportExportPayload>();
  const [pollStopped, setPollStopped] = useState(false);
  const [pollAttempt, setPollAttempt] = useState(0);
  const generation = useRef(0);
  const tracking = Boolean(result && isPending(result) && !pollStopped);
  const locked = useRef(false);
  const downloadController = useRef<AbortController>();

  useEffect(() => {
    generation.current++;
    locked.current = false;
    setActiveFormat(undefined); setPollAttempt(0);
    setResult(undefined); setError(undefined); setRetryCommand(undefined); setBusy(false); setPollStopped(false);
    return () => { generation.current += 1; downloadController.current?.abort(); };
  }, [snapshotId, gateway]);

  const refresh = useCallback(async (target: ReportExportView, current: number, requestedSnapshotId: string, failures = 0) => {
    if (!gateway.getSnapshotExport) return;
    try {
      const next = await gateway.getSnapshotExport(requestedSnapshotId, target.id);
      if (current !== generation.current) return;
      if (next.id !== target.id || next.snapshotId !== requestedSnapshotId || next.format !== target.format) {
        setError('导出状态与当前任务不一致，已暂停查询。');
        setPollStopped(true);
        return;
      }
      setError(undefined); setResult({ ...next }); setPollStopped(false); setPollAttempt(0);
    } catch (caught) {
      if (current !== generation.current) return;
      const definitive = caught instanceof ApiError && (['permission', 'auth', 'validation'].includes(caught.kind)
        || (caught.status !== undefined && caught.status >= 400 && caught.status < 500 && ![408, 429].includes(caught.status)));
      if (definitive || failures >= 2) {
        setError(definitive ? errorText(caught, '导出状态加载失败') : '连续三次无法获取导出状态，已暂停查询。');
        setPollStopped(true);
      } else {
        setPollStopped(false);
        setPollAttempt(failures + 1);
      }
    }
  }, [gateway]);

  useEffect(() => {
    if (!snapshotId || !result || !isPending(result) || busy || pollStopped) return;
    const current = generation.current;
    const timer = window.setTimeout(() => { void refresh(result, current, snapshotId, pollAttempt); }, 1000 * 2 ** Math.max(0, pollAttempt - 1));
    return () => window.clearTimeout(timer);
  }, [snapshotId, result, pollAttempt, busy, pollStopped, refresh]);

  async function submit(format: ReportExportFormat, command?: CreateReportExportPayload) {
    if (!snapshotId || !gateway.createSnapshotExport || locked.current || tracking) return;
    const request = command ?? { format, idempotencyKey: createReportRequestKey(`report-export-${snapshotId}`) };
    const current = ++generation.current;
    setActiveFormat(format); setPollAttempt(0);
    locked.current = true; setBusy(true); setError(undefined); setResult(undefined); setRetryCommand(undefined); setPollStopped(false);
    try {
      const created = await gateway.createSnapshotExport(snapshotId, request);
      if (current !== generation.current) return;
      if (created.snapshotId !== snapshotId || created.format !== request.format) { setError('导出任务与当前快照不一致'); return; }
      setResult(created);
      if (isPending(created)) await refresh(created, current, snapshotId);
    } catch (caught) {
      if (current !== generation.current) return;
      setError(errorText(caught, '导出任务创建失败'));
      if (!(caught instanceof ApiError) || caught.kind === 'network' || caught.kind === 'server') setRetryCommand(request);
    } finally {
      if (current === generation.current) { locked.current = false; setBusy(false); }
    }
  }

  async function download() {
    if (!snapshotId || !result || result.status !== 'SUCCEEDED' || !result.fileCode || !gateway.downloadExport || locked.current) return;
    const current = generation.current;
    const controller = new AbortController();
    downloadController.current = controller;
    locked.current = true; setBusy(true); setError(undefined);
    try { await gateway.downloadExport(snapshotId, result, controller.signal); }
    catch (caught) { if (current === generation.current) setError(errorText(caught, '导出文件下载失败')); }
    finally { if (current === generation.current) { locked.current = false; setBusy(false); } }
  }

  async function retryPoll() {
    if (!snapshotId || !result || locked.current) return;
    locked.current = true; setBusy(true); setError(undefined); setPollAttempt(0);
    const current = ++generation.current;
    try { await refresh(result, current, snapshotId); }
    finally { if (current === generation.current) { locked.current = false; setBusy(false); } }
  }

  return {
    result, error, busy, submit, download, activeFormat, tracking, pollAttempt, pollStopped,
    retry: busy ? undefined : retryCommand ? () => submit(retryCommand.format, retryCommand) : pollStopped ? retryPoll : undefined
  };
}

function isPending(result: ReportExportView) { return result.status === 'QUEUED' || result.status === 'RUNNING'; }
function errorText(caught: unknown, fallback: string) { return caught instanceof Error && caught.message ? caught.message : fallback; }
