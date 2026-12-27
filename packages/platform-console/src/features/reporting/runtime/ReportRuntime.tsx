import { DownOutlined, DownloadOutlined, FileExcelOutlined, FileImageOutlined, FilePdfOutlined, PrinterOutlined, ShareAltOutlined } from '@ant-design/icons';
import { Alert, Button, Dropdown, Space, Spin } from 'antd';
import { useCallback, useEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import type { ReportVersionDetail, ReportWorkbookViewDefinition } from '../../../entities/reporting/definitionTypes';
import type { ReportExecutionView } from '../../../entities/reporting/executionTypes';
import type { ReportScalar } from '../../../entities/reporting/formulaTypes';
import type { ReportExportFormat, ReportSnapshotView } from '../../../entities/reporting/snapshotTypes';
import { ConsolePageHeader } from '../../../shared/design/ConsolePageHeader';
import { ApiError } from '../../../shared/api/httpClient';
import { useMediaQuery } from '../../../shared/hooks/useMediaQuery';
import { shareReportModuleLoad } from '../designer/reportWorkspaceModules';
import { useReportWorkspaceModule } from '../designer/useReportWorkspaceModule';
import type { ReportExecutionGateway } from '../execution/ReportRunPanel';
import { createDefaultReportRendererRegistry, type ReportSnapshotCommands } from '../renderer/ReportRendererRegistry';
import { ReportSnapshotViewer } from '../viewer/ReportSnapshotViewer';
import { defaultReportRuntimeGateway, type ReportRuntimeGateway } from './ReportRuntimeGateway';
import type { WorkbookViewerOptions } from '../viewer/WorkbookViewerOptions';
import './ReportRuntime.css';
import { useReportExport } from './useReportExport';
import { useWorkbookPrint } from './useWorkbookPrint';
import type { WorkbookPrintAnnotation } from '../viewer/WorkbookPrintDocument';

const exportIcons = { XLSX: <FileExcelOutlined aria-hidden />, PDF: <FilePdfOutlined aria-hidden />, PNG: <FileImageOutlined aria-hidden /> };
const loadRunPanel = shareReportModuleLoad(() => import('../execution/ReportRunPanel'));

export type ReportRuntimeProps = {
  toolbarTarget?: HTMLElement | null;
  allowedExportFormats?: ReportExportFormat[];
  workbookOptions?: WorkbookViewerOptions;
  printAnnotation?: WorkbookPrintAnnotation;
  reportCode?: string;
  snapshotId?: string;
  gateway?: ReportRuntimeGateway;
  initialParameters?: Record<string, ReportScalar>;
  lockedParameterKeys?: string[];
  permissions?: { run?: boolean; readExecution?: boolean; cancelExecution?: boolean; export?: boolean; print?: boolean };
  onExecutionChange?: (execution: ReportExecutionView | undefined) => void;
  onSnapshotAvailable?: (snapshot: ReportSnapshotView) => void;
  onShare?: (snapshot: ReportSnapshotView) => void;
};

/** Router- and authentication-provider-free report surface for platform and business pages. */
export function ReportRuntime({ toolbarTarget, allowedExportFormats, printAnnotation, workbookOptions, reportCode, snapshotId, gateway = defaultReportRuntimeGateway, initialParameters, lockedParameterKeys, permissions, onExecutionChange, onSnapshotAvailable, onShare }: ReportRuntimeProps) {
  const [version, setVersion] = useState<ReportVersionDetail>();
  const [managed, setManaged] = useState(false);
  const [snapshot, setSnapshot] = useState<ReportSnapshotView>();
  const [projection, setProjection] = useState<ReportWorkbookViewDefinition>();
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string>();
  const [attempt, setAttempt] = useState(0);
  const generation = useRef(0);
  const retrySnapshotId = useRef<string>();
  const acceptedExecution = useRef<ReportExecutionView>();
  const callbacks = useRef({ onSnapshotAvailable, onExecutionChange });
  const runCode = !snapshotId && permissions?.run !== false && gateway.submitExecution ? reportCode : undefined;
  callbacks.current = { onSnapshotAvailable, onExecutionChange };
  const exports = useReportExport(permissions?.export === true ? snapshot?.id : undefined, gateway);
  const workbookPrint = useWorkbookPrint(projection, snapshot, gateway,
    permissions?.print !== false && snapshot?.presentation?.viewType !== 'CUSTOM', printAnnotation);

  useEffect(() => {
    const current = ++generation.current;
    retrySnapshotId.current = undefined;
    acceptedExecution.current = undefined;
    setManaged(false);
    setVersion(undefined); setProjection(undefined); setSnapshot(undefined); setError(undefined); setLoading(true);
    const load = async () => {
      try {
        if (snapshotId) {
          const loaded = await gateway.getSnapshot(snapshotId);
          if (current !== generation.current) return;
          if (loaded.id !== snapshotId) throw new Error('快照响应与请求不一致');
          if (loaded.workbookProjection) setProjection(loaded.workbookProjection);
          else if (loaded.presentation?.viewType !== 'CUSTOM' && gateway.getVersion) {
            const pinned = await gateway.getVersion(loaded.reportDefinitionId, loaded.reportVersionId);
            if (current !== generation.current) return;
            if (pinned.id !== loaded.reportVersionId || pinned.reportDefinitionId !== loaded.reportDefinitionId) throw new Error('快照版本与定义不一致');
            setProjection(pinned.definition);
          } else if (loaded.presentation?.viewType !== 'CUSTOM') throw new Error('工作簿展示定义不可用');
          setSnapshot(loaded); callbacks.current.onSnapshotAvailable?.(loaded);
        } else if (runCode) {
          if (gateway.getRuntimeDefinitionByCode) {
            const selected = await gateway.getRuntimeDefinitionByCode(runCode);
            if (current === generation.current) { setVersion(selected.version); setManaged(selected.managed); }
          } else {
            if (!gateway.getPublishedByCode) throw new Error('当前接入未提供报表运行定义');
            const published = await gateway.getPublishedByCode(runCode);
            if (current === generation.current) setVersion(published);
          }
        }
      } catch (caught) {
        if (current === generation.current) setError(caught instanceof ApiError && caught.code === 'REPORT_RELEASE_UNAVAILABLE'
          ? '此租户当前未启用该报表，请检查发布范围或暂停状态。'
          : caught instanceof ApiError && caught.code === 'REPORT_NOT_FOUND'
            ? (snapshotId ? '快照结果不存在或已不可访问' : '当前报表没有可查看的发布版本')
            : caught instanceof Error ? caught.message : '报表加载失败');
      } finally { if (current === generation.current) setLoading(false); }
    };
    void load();
    return () => { generation.current += 1; };
  }, [gateway, runCode, snapshotId, attempt]);

  const openSnapshot = useCallback(async (id: string) => {
    const current = ++generation.current;
    const execution = acceptedExecution.current;
    retrySnapshotId.current = id;
    setLoading(true); setSnapshot(undefined); setError(undefined);
    try {
      const loaded = await gateway.getSnapshot(id);
      if (current !== generation.current) return;
      if (loaded.id !== id || (execution
        ? loaded.executionId !== execution.id || loaded.reportVersionId !== execution.reportVersionId || loaded.reportDefinitionId !== execution.reportDefinitionId
        : loaded.reportVersionId !== version?.id || loaded.reportDefinitionId !== version.reportDefinitionId)) throw new Error('快照响应与当前报表版本不一致');
      let workbook = loaded.workbookProjection;
      if (!workbook && loaded.reportVersionId === version?.id) workbook = version.definition;
      if (!workbook && loaded.presentation?.viewType !== 'CUSTOM') {
        if (!gateway.getVersion) throw new Error('工作簿展示定义不可用');
        const pinned = await gateway.getVersion(loaded.reportDefinitionId, loaded.reportVersionId);
        if (current !== generation.current) return;
        if (pinned.id !== loaded.reportVersionId || pinned.reportDefinitionId !== loaded.reportDefinitionId) throw new Error('快照版本与定义不一致');
        workbook = pinned.definition;
      }
      // The accepted execution owns its version, even if routing changed after the form was loaded.
      retrySnapshotId.current = undefined;
      setProjection(workbook);
      setSnapshot(loaded); callbacks.current.onSnapshotAvailable?.(loaded);
    } catch (caught) { if (current === generation.current) setError(caught instanceof Error ? caught.message : '快照加载失败'); }
    finally { if (current === generation.current) setLoading(false); }
  }, [gateway, version]);
  const loadTablePage = useCallback((key: string, page: number, size: number) => gateway.getSnapshotSlot(snapshot!.id, key, page, size), [gateway, snapshot]);
  const loadRegionPage = useCallback((key: string, page: number, size: number) => gateway.getSnapshotRegion(snapshot!.id, key, page, size), [gateway, snapshot]);
  const executionChanged = useCallback((execution: ReportExecutionView | undefined) => {
    acceptedExecution.current = execution;
    if (!execution || !execution.snapshotAvailable) { generation.current++; retrySnapshotId.current = undefined; setSnapshot(undefined); setError(undefined); setLoading(false); }
    callbacks.current.onExecutionChange?.(execution);
  }, []);
  const execution = useReportWorkspaceModule(loadRunPanel, '报表运行表单', runCode);
  const ReportRunPanel = execution.value?.ReportRunPanel;
  const canExport = permissions?.export === true && gateway.createSnapshotExport && gateway.getSnapshotExport;
  const formats = snapshot ? exportFormats(snapshot).filter(format => !allowedExportFormats || allowedExportFormats.includes(format)) : [];
  const custom = snapshot?.presentation?.viewType === 'CUSTOM';
  const embedded = workbookOptions?.mode === 'EMBEDDED';
  const inlineToolbar = !custom && !embedded && !toolbarTarget;
  const compact = useMediaQuery('(max-width: 767px)') && inlineToolbar;
  const availableFormats = formats.filter(format => !custom || toolbarTarget || format === 'XLSX');
  const commands: ReportSnapshotCommands = {
    ...(canExport && (!allowedExportFormats || allowedExportFormats.includes('XLSX')) ? { exportXlsx: () => exports.submit('XLSX') } : {}),
    ...(canExport && (!allowedExportFormats || allowedExportFormats.includes('PDF')) ? { exportPdf: () => exports.submit('PDF') } : {}),
    ...(canExport && (!allowedExportFormats || allowedExportFormats.includes('PNG')) ? { exportPng: () => exports.submit('PNG') } : {}),
    ...(permissions?.print !== false ? { print: () => snapshot?.presentation?.viewType === 'CUSTOM' ? window.print() : void workbookPrint.print() } : {}),
    ...(onShare && snapshot ? { share: () => onShare(snapshot) } : {})
  };
  if (!reportCode && !snapshotId) return null;
  if (!snapshotId && !runCode) {
    const notice = <Alert type="info" showIcon message="当前页面仅支持查看报表结果" description="请从报表列表选择已授权的历史快照。" />;
    return embedded ? notice : <ConsolePageHeader title="报表查看" status={notice} />;
  }
  const toolbar = <div className="report-result-actions" role="group" aria-label="结果操作">
    {!custom && permissions?.print !== false && <>
      <Button ref={workbookPrint.printButton} icon={<PrinterOutlined aria-hidden />} aria-label="打印整本报表" loading={workbookPrint.busy}
        onClick={() => void workbookPrint.print()}>{compact ? '打印' : '打印整本报表'}</Button>
      {workbookPrint.busy && <Button onClick={workbookPrint.cancel}>取消打印准备</Button>}
    </>}
    {canExport && (compact && availableFormats.length > 1
      ? <Dropdown trigger={['click']} placement="bottomRight" disabled={exports.tracking || exports.busy}
          menu={{ items: availableFormats.map(format => ({
            key: format, icon: exportIcons[format], label: `导出 ${format === 'XLSX' ? 'Excel' : format}`,
            onClick: () => void exports.submit(format)
          })) }}>
          <Button aria-label="导出报表" loading={exports.tracking || exports.busy}>导出 <DownOutlined aria-hidden /></Button>
        </Dropdown>
      : availableFormats.map(format =>
      <Button key={format} icon={exportIcons[format]} loading={exports.activeFormat === format && (exports.tracking || (exports.busy && !exports.result))}
        disabled={exports.busy || exports.tracking} onClick={() => void exports.submit(format)}>
        导出 {format === 'XLSX' ? 'Excel' : format}
      </Button>))}
    {!custom && onShare && snapshot && <Button icon={<ShareAltOutlined aria-hidden />} aria-label="分享" onClick={() => onShare(snapshot)}>分享</Button>}
  </div>;
  return <section className={`report-runtime${embedded ? ' report-runtime--embedded' : ''}`} aria-label="报表">
    {!embedded && !snapshot && (!version || !ReportRunPanel) &&
      <ConsolePageHeader title={snapshotId ? '报表结果' : '报表查看'} />}
    {error && <Alert type="error" showIcon message={error} action={<Button onClick={() => { if (retrySnapshotId.current) void openSnapshot(retrySnapshotId.current); else setAttempt((value) => value + 1); }}>重试加载</Button>} />}
    {!snapshotId && managed && version && <Alert type="info" showIcon message="按当前租户的发布策略运行" description="提交时由服务端选择可用版本；已受理的任务保持原版本。" />}
    {runCode && version && (ReportRunPanel ? <ReportRunPanel embedded={embedded} reportCode={runCode} reportVersionId={version.id} definition={version.definition} gateway={gateway as ReportExecutionGateway}
      canReadExecution={permissions?.readExecution !== false && !!gateway.getExecution}
      canCancelExecution={permissions?.cancelExecution !== false && !!gateway.cancelExecution}
      initialParameters={initialParameters} lockedParameterKeys={lockedParameterKeys} onExecutionChange={executionChanged} onSnapshotAvailable={(id) => { void openSnapshot(id); }} /> : execution.fallback)}
    {loading && <Space role="status" className="report-runtime-loading"><Spin />{snapshotId || version ? '正在加载报表结果…' : '正在加载运行参数…'}</Space>}
    {snapshot && <>
      {!inlineToolbar && (toolbarTarget ? createPortal(toolbar, toolbarTarget) : toolbar)}
      {workbookPrint.error && <Alert type="error" message={workbookPrint.error} action={<Space><Button onClick={() => void workbookPrint.print()}>重试打印</Button>{canExport && formats.includes('PDF') && <Button disabled={exports.tracking || exports.busy} onClick={() => void exports.submit('PDF')}>异步导出完整 PDF</Button>}</Space>} />}
      {canExport && exports.error && <Alert type="error" showIcon message={exports.error} action={exports.retry ? <Button onClick={() => void exports.retry?.()}>重试导出</Button> : undefined} />}
      {canExport && exports.tracking && exports.pollAttempt > 0 && <Alert showIcon type="warning" message="导出状态暂时不可用，正在重试查询。" />}
      {canExport && exports.result && !exports.pollStopped && !exports.pollAttempt && <Alert showIcon type={exports.result.status === 'SUCCEEDED' ? 'success' : ['FAILED', 'CANCELLED'].includes(exports.result.status) ? 'error' : 'info'} message={<span role="status">{exportStatus(exports.result.status, exports.result.errorMessage)}</span>} action={exports.result.status === 'SUCCEEDED' && exports.result.fileCode && gateway.downloadExport ? <Button type="primary" icon={<DownloadOutlined aria-hidden />} loading={exports.busy} onClick={() => void exports.download()}>下载 {exports.result.format}</Button> : undefined} />}
      <ReportSnapshotViewer toolbar={inlineToolbar ? toolbar : undefined} showReportName={!reportCode} definition={projection} snapshot={snapshot} loadTablePage={loadTablePage} loadRegionPage={loadRegionPage} commands={commands} allowWorkbookExport={false} workbookOptions={workbookOptions} />
    </>}
  </section>;
}

function exportFormats(snapshot: ReportSnapshotView): ReportExportFormat[] {
  const presentation = snapshot.presentation;
  if (presentation?.viewType !== 'CUSTOM') return ['XLSX', 'PDF', 'PNG'];
  const capabilities = createDefaultReportRendererRegistry().get(presentation.rendererKey, presentation.rendererContractVersion)?.capabilities ?? [];
  return ['XLSX', ...(capabilities.includes('PDF') ? ['PDF' as const] : []), ...(capabilities.includes('IMAGE') ? ['PNG' as const] : [])];
}
function exportStatus(status: string, error?: string | null) {
  if (status === 'SUCCEEDED') return '导出完成';
  if (status === 'FAILED' || status === 'CANCELLED') return error ?? '导出未完成';
  return status === 'RUNNING' ? '正在生成导出文件' : '导出任务排队中';
}
