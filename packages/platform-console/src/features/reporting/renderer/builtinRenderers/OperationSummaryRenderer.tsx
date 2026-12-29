import { PrinterOutlined, ShareAltOutlined } from '@ant-design/icons';
import { Alert, Button, Space, Typography } from 'antd';
import { useCallback, useEffect, useLayoutEffect, useState } from 'react';

import type { ReportTablePageRow } from '../../../../entities/reporting/snapshotTypes';
import type { PageResult } from '../../../../shared/api/pageTypes';
import { ReportDetailPager, ReportDetailTable } from '../../viewer/ReportDetailTable';
import { scalarClassName, scalarText } from '../../viewer/reportTableValues';
import type { ReportRendererProps, ReportRendererSlotAccessor } from '../ReportRendererRegistry';
import './OperationSummaryRenderer.css';

type OperationSummaryConfig = { density: 'COMPACT' | 'COMFORTABLE'; title?: string; emptyText: string; showSlotTitles: boolean; tablePageSize: number };

export function OperationSummaryRenderer({ manifest, slotAccessor, commands, config, capabilities }: ReportRendererProps) {
  const options = normalizedConfig(config);
  const [commandError, setCommandError] = useState<string>();
  async function invoke(command: (() => void | Promise<void>) | undefined) {
    setCommandError(undefined);
    try { await command?.(); }
    catch (caught) { setCommandError(caught instanceof Error ? caught.message : '操作失败，请重试'); }
  }
  const tables = Object.entries(slotAccessor.tableSlots);
  const metrics = Object.entries(slotAccessor.scalarSlots);
  const [ready, setReady] = useState(() => new Set<string>());
  const markReady = useCallback((key: string, loaded: boolean) => {
    setReady(previous => {
      if (previous.has(key) === loaded) return previous;
      const next = new Set(previous);
      if (loaded) next.add(key);
      else next.delete(key);
      return next;
    });
  }, []);
  const printable = !slotAccessor.paged || tables.every(([key]) => ready.has(key));
  const canPrint = capabilities.includes('PRINT') && !!commands.print;
  const canPdf = capabilities.includes('PDF') && !!commands.exportPdf;
  const canPng = capabilities.includes('IMAGE') && !!commands.exportPng;
  const hasActions = canPrint || canPdf || canPng || !!commands.share;
  return <section className={`operation-summary operation-summary--${options.density.toLowerCase()}`}>
    {(options.title || hasActions) && <header>
      {options.title && <h1>{options.title}</h1>}
      {hasActions && <Space wrap className="operation-summary-actions">
        {canPdf && <Button onClick={() => void invoke(commands.exportPdf)}>PDF</Button>}
        {canPng && <Button onClick={() => void invoke(commands.exportPng)}>PNG</Button>}
        {canPrint && <Button icon={<PrinterOutlined aria-hidden />} aria-label="打印" disabled={!printable} title={printable ? '打印当前视图' : '明细加载完成后可打印'} onClick={() => void invoke(commands.print)}>打印</Button>}
        {commands.share && <Button icon={<ShareAltOutlined aria-hidden />} aria-label="分享" onClick={() => void invoke(commands.share)}>分享</Button>}
      </Space>}
    </header>}
    {commandError && <Alert type="error" showIcon message={commandError} />}
    {metrics.length > 0 && <div role="group" aria-label="汇总指标">
      <dl>{metrics.map(([key, value]) => <div key={key}>
        <dt>{key}</dt><dd className={scalarClassName(value)}>{scalarText(value) || '—'}</dd>
      </div>)}</dl>
    </div>}
    {!metrics.length && !tables.length && <Typography.Text type="secondary">{options.emptyText}</Typography.Text>}
    {tables.map(([key, table]) => <SummaryTable key={`${manifest.executionId}:${key}`}
      slotKey={key} table={table} accessor={slotAccessor} options={options} canPrint={canPrint} markReady={markReady} />)}
  </section>;
}

function SummaryTable({ slotKey, table, accessor, options, canPrint, markReady }: {
  canPrint: boolean;
  markReady: (key: string, ready: boolean) => void;
  slotKey: string;
  table: ReportRendererSlotAccessor['tableSlots'][string];
  accessor: ReportRendererSlotAccessor;
  options: OperationSummaryConfig;
}) {
  const [pageNo, setPageNo] = useState(1);
  const [page, setPage] = useState<PageResult<ReportTablePageRow>>();
  const [error, setError] = useState<string>();
  const [loading, setLoading] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const loader = accessor.loadTablePage;
  const pageSize = options.tablePageSize;
  useEffect(() => {
    if (!accessor.paged) return;
    let active = true;
    setLoading(true);
    setPage(undefined);
    setError(undefined);
    void loader(slotKey, pageNo, pageSize).then((result) => {
      if (active) setPage(result);
    }).catch((caught: unknown) => {
      if (active) setError(caught instanceof Error ? caught.message : '明细加载失败');
    }).finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [accessor.paged, loader, slotKey, pageNo, pageSize, attempt]);
  const total = accessor.paged ? Number(page?.total ?? table.rowCount ?? 0) : table.rows.length;
  const rows = accessor.paged ? page?.items ?? [] : table.rows.slice((pageNo - 1) * pageSize, pageNo * pageSize);
  const schema = 'columns' in table ? table.columns.map(column => column.columnKey) : [];
  const totalPages = Math.max(1, Math.ceil(total / pageSize));
  const pending = loading || (accessor.paged && !page && !error);
  useLayoutEffect(() => {
    markReady(slotKey, !pending && !error);
  }, [markReady, slotKey, pending, error]);

  return <section tabIndex={-1} aria-label={`${slotKey} 明细`} className="operation-summary-table">
    <header>
      {options.showSlotTitles && <h2>{slotKey}</h2>}
      {!pending && <Typography.Text type="secondary">共 {total} 行</Typography.Text>}
    </header>
    {pending ? <span role="status">加载中</span> : !error && (rows.length > 0
      ? <ReportDetailTable label={`${slotKey} 表格滚动区域`} rows={rows} schema={schema} compact={options.density === 'COMPACT'} />
      : <Typography.Text type="secondary">{options.emptyText}</Typography.Text>)}
    {canPrint && totalPages > 1 && <Typography.Text type="secondary">打印只包含当前页明细。</Typography.Text>}
    <ReportDetailPager page={{ pageNo, totalPages, hasNext: page?.hasNext }}
      loading={pending} error={error}
      onRetry={() => { setLoading(true); setAttempt(value => value + 1); }}
      onChange={next => { if (accessor.paged) setLoading(true); setPageNo(next); }} />
  </section>;
}

function normalizedConfig(config: Readonly<Record<string, unknown>>): OperationSummaryConfig {
  return {
    density: config.density === 'COMPACT' ? 'COMPACT' : 'COMFORTABLE',
    title: typeof config.title === 'string' && config.title.trim() ? config.title : undefined,
    emptyText: typeof config.emptyText === 'string' ? config.emptyText : '暂无数据',
    showSlotTitles: typeof config.showSlotTitles === 'boolean' ? config.showSlotTitles : true,
    tablePageSize: Math.max(1, Math.min(100, Math.trunc(typeof config.tablePageSize === 'number' && Number.isFinite(config.tablePageSize) ? config.tablePageSize : 20)))
  };
}
