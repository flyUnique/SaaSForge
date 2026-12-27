import { DownloadOutlined, FileExcelOutlined } from '@ant-design/icons';
import { Alert, Button, Empty, Space, Tabs, Typography } from 'antd';
import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';

import type { ReportWorkbookViewDefinition } from '../../../entities/reporting/definitionTypes';
import type { ReportExportView, ReportSnapshotView, ReportTablePageRow } from '../../../entities/reporting/snapshotTypes';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { formatDateTime } from '../../../shared/utils/dateTime';
import { PermissionGate } from '../../permissions/PermissionGate';
import type { ReportRegionPageLoader, ReportSlotPageLoader } from '../renderer/ReportRendererRegistry';
import { defaultReportRuntimeGateway } from '../runtime/ReportRuntimeGateway';
import { useReportExport } from '../runtime/useReportExport';
import { ReportDetailPager, ReportDetailTable } from './ReportDetailTable';
import { VirtualWorkbookTable } from './VirtualWorkbookTable';
import { useWorkbookSearch } from './WorkbookSearch';
import type { WorkbookViewerOptions } from './WorkbookViewerOptions';
import { formatReportScalar } from './formatReportScalar';
import { reportCellCss } from './reportCellCss';
import { humanizeKey, scalarClassName } from './reportTableValues';
import { projectSnapshotToWorkbook, type ProjectedCell } from './snapshotWorkbookProjection';
import { useCompleteWorkbook } from './useCompleteWorkbook';
import { useReportRegionPages } from './useReportRegionPages';
import { useWorkbookPin } from './useWorkbookPin';
import './SpreadsheetViewer.css';

type SpreadsheetViewerMode = 'snapshot' | 'preview';

export function SpreadsheetViewer({
  definition,
  snapshot,
  revisionNo,
  loadTablePage,
  loadRegionPage,
  mode = 'snapshot',
  allowExport = true,
  toolbar,
  showReportName = true,
  options
}: {
  definition: ReportWorkbookViewDefinition;
  snapshot: ReportSnapshotView;
  revisionNo?: number;
  loadTablePage?: ReportSlotPageLoader;
  loadRegionPage?: ReportRegionPageLoader;
  mode?: SpreadsheetViewerMode;
  allowExport?: boolean;
  toolbar?: ReactNode;
  showReportName?: boolean;
  options?: WorkbookViewerOptions;
}) {
  const requests = useRequestEpoch();
  const previewMode = mode === 'preview';
  const embedded = options?.mode === 'EMBEDDED';
  const showMetadata = options?.showMetadata ?? !embedded;
  const showTableSlots = options?.showTableSlots ?? !embedded;
  const [localSheetKey, setSheetKey] = useState(definition.workbook.sheets[0]?.sheetKey);
  const sheetKey = options?.activeSheetKey ?? localSheetKey;
  const changeSheet = (key: string) => { if (options?.activeSheetKey === undefined) setSheetKey(key); options?.onActiveSheetChange?.(key); };
  const activeSheet = definition.workbook.sheets.find((candidate) => candidate.sheetKey === sheetKey) ?? definition.workbook.sheets[0];
  const regions = useMemo(() => activeSheet?.repeatRegions ?? [], [activeSheet]);
  const continuous = options?.readingMode === 'CONTINUOUS';
  const complete = useCompleteWorkbook(definition.workbook, snapshot, previewMode ? undefined : loadRegionPage, continuous);
  const paged = !continuous || complete.budgetExceeded;
  const pagedRegions = useMemo(() => paged ? regions : [], [paged, regions]);
  const regionPages = useReportRegionPages(snapshot, pagedRegions, previewMode ? undefined : loadRegionPage);
  const displaySnapshot = complete.complete ?? regionPages.snapshot;
  const detailsPending = complete.loading || pagedRegions.some(({ regionKey }) => {
    const page = regionPages.pages[regionKey];
    return !page || page.loading;
  });
  const projected = useMemo(() => projectSnapshotToWorkbook({ sheets: activeSheet ? [activeSheet] : [] }, displaySnapshot), [activeSheet, displaySnapshot]);
  const showEmptyWorkbook = !detailsPending && !complete.error && pagedRegions.length === 0;
  const [slotPages, setSlotPages] = useState<Record<string, SlotPageState>>({});
  const exports = useReportExport(allowExport && !previewMode ? snapshot.id : undefined, defaultReportRuntimeGateway);
  const slotRequests = useRef<Record<string, symbol>>({});
  const sheet = projected.sheets.find((candidate) => candidate.sheetKey === sheetKey) ?? projected.sheets[0];
  const sheetId = `${snapshot.id}:${sheet?.sheetKey}`;
  const search = useWorkbookSearch(embedded ? undefined : sheet, sheetId);
  const pin = useWorkbookPin(embedded ? undefined : sheet, sheetId);
  const tableSlots = useMemo(
    () => (showTableSlots ? definition.resultSlots : []).filter((slot): slot is Extract<typeof slot, { type: 'TABLE' }> => slot.type === 'TABLE'),
    [definition.resultSlots, showTableSlots]
  );
  const tableSlotKeys = useMemo(() => tableSlots.map((slot) => slot.slotKey), [tableSlots]);

  const loadSlotPage = useCallback(async (slotKey: string, pageNo: number) => {
    const isCurrent = requests.begin(`loadSlotPage:${slotKey}`);
    const request = Symbol(slotKey);
    slotRequests.current[slotKey] = request;
    setSlotPages((pages) => ({ ...pages, [slotKey]: { items: [], pageNo, total: pages[slotKey]?.total ?? 0, totalPages: pages[slotKey]?.totalPages ?? 1, hasNext: false, loading: true } }));
    try {
      const page = !previewMode && loadTablePage ? await loadTablePage(slotKey, pageNo, 50) : inlineSlotPageFromSnapshot(snapshot, slotKey, pageNo);
      if (!isCurrent()) return;
      if (slotRequests.current[slotKey] !== request) return;
      setSlotPages((pages) => ({
        ...pages,
        [slotKey]: {
          items: page.items,
          pageNo: page.pageNo,
          total: Number(page.total),
          totalPages: Number(page.totalPages),
          hasNext: page.hasNext,
          loading: false
        }
      }));
    } catch (caught) {
      if (!isCurrent()) return;
      if (slotRequests.current[slotKey] !== request) return;
      setSlotPages((pages) => ({ ...pages, [slotKey]: { ...pages[slotKey], loading: false, error: caught instanceof Error ? caught.message : '表格结果加载失败' } }));
    }
  }, [requests, loadTablePage, snapshot, previewMode]);

  useEffect(() => {
    slotRequests.current = {};
    setSlotPages({});
    for (const slotKey of tableSlotKeys) {
      void loadSlotPage(slotKey, 1);
    }
    return () => { slotRequests.current = {}; };
  }, [loadSlotPage, tableSlotKeys]);

  return <section className={`spreadsheet-viewer${embedded ? ' spreadsheet-viewer--embedded' : ''}${options?.showGridlines === false ? ' spreadsheet-viewer--no-gridlines' : ''}`}>
    {!embedded && !previewMode && options?.showHeader !== false && <header className="spreadsheet-viewer-hero">
      <div className="spreadsheet-viewer-title">
        <Typography.Title level={showReportName ? 1 : 2}>本次结果</Typography.Title>
        {showReportName && <Typography.Text className="spreadsheet-viewer-report-name">{definition.title}</Typography.Text>}
      </div>
      {toolbar}
      {allowExport && <div className="spreadsheet-viewer-actions"><ExportCommand loading={exports.busy || exports.tracking} onExport={() => void exports.submit('XLSX')} /></div>}
    </header>}
    {showMetadata && <dl className="spreadsheet-viewer-meta">
      <div><dt>{previewMode ? '预览时间' : '执行时间'}</dt><dd>{formatDateTime(snapshot.manifest.executedAt)}</dd></div>
      <div><dt>{previewMode ? '结果类型' : '快照 ID'}</dt><dd>{previewMode ? '临时预览' : snapshot.id}</dd></div>
      <div><dt>{previewMode ? '快照状态' : '执行 ID'}</dt><dd>{previewMode ? '未生成正式快照' : snapshot.executionId}</dd></div>
      <div><dt>报表版本</dt><dd>{revisionNo == null
        ? `版本 ID ${snapshot.reportVersionId}`
        : `版本 ${revisionNo}（ID ${snapshot.reportVersionId}）`}</dd></div>
    </dl>}
    {exports.tracking && exports.pollAttempt > 0 && <Alert type="warning" showIcon message="导出状态暂时不可用，正在重试查询。" />}
    {exports.error && <Alert type="error" showIcon message={exports.error} action={exports.retry ? <Button onClick={() => void exports.retry?.()}>重试导出</Button> : undefined} />}
    {exports.result && !exports.pollStopped && <ExportResult result={exports.result} downloading={exports.busy} onDownload={() => void exports.download()} />}
    <section className="spreadsheet-viewer-section">
      <div className="spreadsheet-viewer-section-head">
        {options?.showSheetTabs !== false && definition.workbook.sheets.length > 1
          ? <Tabs className="spreadsheet-viewer-tabs" activeKey={sheet?.sheetKey} onChange={changeSheet}
              items={definition.workbook.sheets.map(candidate => ({ key: candidate.sheetKey, label: candidate.title }))} />
          : !embedded && <Typography.Title level={showReportName ? 2 : 3}>{sheet?.title || '工作簿结果'}</Typography.Title>}
        {search.controls && <div className="workbook-tools">{search.controls}{pin.control}</div>}
      </div>
      {complete.loading && <p role="status">正在加载完整报表明细</p>}
      {complete.error && <Alert type={complete.budgetExceeded ? 'warning' : 'error'} message={complete.error}
        description={complete.budgetExceeded ? '已切换至分页阅读，可逐页查看明细。' : '明细尚未完整加载。'}
        action={!complete.budgetExceeded ? <Button onClick={complete.retry}>重试完整明细</Button> : undefined} />}
      {pagedRegions.map((region) => {
        const page = regionPages.pages[region.regionKey];
        const label = embedded || pagedRegions.length === 1 ? '明细' : humanizeKey(region.regionKey);
        return <div key={region.regionKey} className="spreadsheet-viewer-region-pagination" role="group" aria-label={`${label}分页`}>
          {!page || page.loading ? <span role="status">{label}加载中</span> : page.error
            ? <Alert type="error" message={page.error} action={<Button onClick={() => void regionPages.loadPage(region.regionKey, page.pageNo)}>重试明细</Button>} />
            : <>
              <Typography.Text type="secondary">
                {label} · {page.total === 0 ? '本次查询没有明细' : `共 ${page.total} 行`}
                {page.totalPages > 1 && '，汇总和总计按全部明细计算'}
              </Typography.Text>
              <ReportDetailPager page={page} onChange={next => void regionPages.loadPage(region.regionKey, next)} />
            </>}
        </div>;
      })}
      <div className="spreadsheet-viewer-paper" aria-busy={detailsPending}>
        {!sheet?.rows.length ? showEmptyWorkbook &&
          <div className="spreadsheet-viewer-grid" data-testid="spreadsheet-viewer-grid" role="region" aria-label={`${sheet?.title ?? '默认'} 工作簿`}>
            <Empty description={previewMode ? '工作簿暂无可预览的内容' : '快照没有工作簿内容'} />
          </div> : <VirtualWorkbookTable key={sheetId} sheet={sheet} match={search.match} pin={pin} renderCell={(cell, rowIndex) => {
          const formatted = formatReportScalar(cell.value, cell.style);
          const text = cell.style.visible === false ? '' : formatted.text;
          const matched = search.match?.rowIndex === rowIndex && search.match.columnIndex === cell.columnIndex;
          return <td key={cell.cellKey} data-pinned={pin.width > 0 && cell.columnIndex === 0 || undefined} data-search-match={matched || undefined} aria-current={matched || undefined}
            style={{ ...reportCellCss(cell.style, options?.showGridlines), ...(formatted.color ? { color: formatted.color } : {}) }} className={cellClassName(cell)} colSpan={cell.colSpan} rowSpan={cell.rowSpan} title={text}>{text}</td>;
        }} />}
      </div>
    </section>
    {tableSlots.length > 0 && <section className="spreadsheet-viewer-section">
      <div className="spreadsheet-viewer-section-head">
        <Typography.Title level={2}>明细数据</Typography.Title>
      </div>
      <div className="spreadsheet-viewer-slots">
        {tableSlots.map((slot) => <TableSlot
          key={slot.slotKey}
          slotKey={slot.slotKey}
          schema={snapshot.manifest.slotSchemas[slot.slotKey] ?? []}
          page={slotPages[slot.slotKey]}
          onPageChange={loadSlotPage}
        />)}
      </div>
    </section>}
  </section>;
}

type SlotPageState = {
  items: ReportTablePageRow[];
  pageNo: number;
  total: number;
  totalPages: number;
  hasNext: boolean;
  loading?: boolean;
  error?: string;
};

function inlineSlotPageFromSnapshot(snapshot: ReportSnapshotView, slotKey: string, pageNo: number): SlotPageState {
  const slot = snapshot.slotResults[slotKey];
  const rows = slot?.type === 'TABLE' ? slot.value.rows : [];
  return {
    items: rows.slice((pageNo - 1) * 50, pageNo * 50),
    pageNo,
    total: rows.length,
    totalPages: Math.max(1, Math.ceil(rows.length / 50)),
    hasNext: pageNo * 50 < rows.length
  };
}

function TableSlot({ slotKey, schema, page, onPageChange }: { slotKey: string; schema: string[]; page: SlotPageState | undefined; onPageChange: (slotKey: string, pageNo: number) => Promise<void> }) {
  return <section className="spreadsheet-viewer-table-slot" data-testid={`report-table-slot-${slotKey}`}>
    {page?.error && <Alert type="error" message={page.error} action={<Button onClick={() => void onPageChange(slotKey, page.pageNo)}>重试表格</Button>} />}
    <div className="spreadsheet-viewer-table-slot-head">
      <div>
        <Typography.Title level={3}>{humanizeKey(slotKey)}</Typography.Title>
        {!page?.error && <Typography.Text type="secondary">{!page || page.loading ? '加载中' : page.total === 0 ? '本次查询没有明细' : `共 ${page.total} 行`}</Typography.Text>}
      </div>
    </div>
    {page && !page.error && !page.loading && page.total > 0 && <>
    <ReportDetailTable rows={page.items} schema={schema} label={`${humanizeKey(slotKey)} 明细表格`} />
    <ReportDetailPager page={page} onChange={next => void onPageChange(slotKey, next)} />
    </>}
  </section>;
}

function ExportCommand({ loading, onExport }: { loading: boolean; onExport: () => void }) {
  return <PermissionGate permissions={['report:snapshot:export']}><Button icon={<FileExcelOutlined aria-hidden="true" />} loading={loading} onClick={() => void onExport()}>导出 XLSX</Button></PermissionGate>;
}

function ExportResult({ result, downloading, onDownload }: { result: ReportExportView; downloading: boolean; onDownload: () => void }) {
  if (result.status === 'SUCCEEDED' && result.fileCode) {
    return <Alert type="success" showIcon message={<Space><Typography.Text>{result.fileCode}</Typography.Text><PermissionGate permissions={['report:snapshot:export']}><Button size="small" icon={<DownloadOutlined aria-hidden="true" />} loading={downloading} onClick={() => void onDownload()}>下载 XLSX</Button></PermissionGate></Space>} />;
  }
  if (result.status === 'FAILED' || result.status === 'CANCELLED') {
    return <Alert type="error" showIcon message={result.errorMessage ?? result.errorCode ?? '导出未完成'} />;
  }
  return <Alert type="info" showIcon message={result.status === 'RUNNING' ? '正在生成 XLSX' : '导出任务排队中'} />;
}

function cellClassName(cell: ProjectedCell): string {
  return [
    'spreadsheet-viewer-cell',
    scalarClassName(cell.value),
    cell.style.bold ? 'spreadsheet-viewer-cell--bold' : undefined,
    cell.style.italic ? 'spreadsheet-viewer-cell--italic' : undefined,
    cell.style.visible === false ? 'spreadsheet-viewer-cell--hidden' : undefined,
    cell.style.fill !== 'NONE' ? `spreadsheet-viewer-cell--fill-${cell.style.fill.toLowerCase()}` : undefined,
    cell.style.border !== 'NONE' ? `spreadsheet-viewer-cell--border-${cell.style.border.toLowerCase()}` : undefined,
    `spreadsheet-viewer-cell--align-${cell.style.horizontalAlignment.toLowerCase()}`,
    `spreadsheet-viewer-cell--valign-${cell.style.verticalAlignment.toLowerCase()}`
  ].filter(Boolean).join(' ');
}
