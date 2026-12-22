import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { Link, MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { reportingApi } from '../../../shared/api/reportingApi';
import type { ReportWorkbookViewDefinition } from '../../../entities/reporting/definitionTypes';
import { PublicReportSharePage } from './PublicReportSharePage';

describe('PublicReportSharePage', () => {
  afterEach(() => { cleanup(); vi.restoreAllMocks(); });

  it('clears the old share immediately when navigating to another token', async () => {
    vi.spyOn(reportingApi, 'getPublicShareForViewer').mockResolvedValueOnce(snapshot({ presentation: { viewType: 'CUSTOM', rendererKey: 'operation_summary', rendererContractVersion: 'v2', rendererConfig: { title: 'Old share' } } }) as never)
      .mockImplementationOnce(() => new Promise<never>(() => undefined));
    render(<MemoryRouter initialEntries={['/share/reports/first']}><Link to="/share/reports/second">switch share</Link><Routes><Route path="/share/reports/:token" element={<PublicReportSharePage />} /></Routes></MemoryRouter>);
    expect(await screen.findByRole('heading', { name: 'Old share' })).toBeInTheDocument();
    fireEvent.click(screen.getByText('switch share'));
    expect(screen.queryByRole('heading', { name: 'Old share' })).not.toBeInTheDocument();
    expect(screen.getByText('加载中')).toBeInTheDocument();
  });

  it('can retry a failed public link without exposing the request URL or a previous report', async () => {
    const load = vi.spyOn(reportingApi, 'getPublicShareForViewer').mockRejectedValueOnce(new Error('unexpected public-token'))
      .mockResolvedValueOnce(snapshot({ presentation: { viewType: 'CUSTOM', rendererKey: 'operation_summary',
        rendererContractVersion: 'v2', rendererConfig: { title: 'Recovered summary' } } }) as never);
    renderPage();
    expect(await screen.findByRole('alert')).toHaveTextContent('共享报表不可用');
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent('共享报表不可用');
    expect(screen.queryByText(/public-token/)).not.toBeInTheDocument();
    const retry = screen.getByRole('button', { name: '重试加载' });
    retry.focus();
    fireEvent.click(retry);
    expect(await screen.findByRole('heading', { name: 'Recovered summary' })).toBeInTheDocument();
    expect(screen.getByRole('main')).toHaveFocus();
    expect(screen.queryByText('共享报表不可用')).not.toBeInTheDocument();
    expect(load).toHaveBeenCalledTimes(2);
  });

  it('renders public share page without management actions', async () => {
    vi.spyOn(reportingApi, 'getPublicShareForViewer').mockResolvedValue({
      id: '401', executionId: '301', reportDefinitionId: '101', reportVersionId: '201', createdAt: '2026-08-23T00:00:00Z',
      presentation: { viewType: 'WORKBOOK', rendererKey: null, rendererContractVersion: null, rendererConfig: null },
      manifest: { schemaVersion: 1, executionId: '301', reportDefinitionId: '101', reportVersionId: '201', definitionContentDigest: 'definition', compiledPlanDigest: 'plan', compilerVersion: '1', executedAt: '2026-08-23T00:00:00Z', zoneId: 'Asia/Hong_Kong', locale: 'zh-CN', datasetExecutionStamps: {}, slotSchemas: {}, repeatRegionRowCounts: {}, encodedPayloadBytes: '1' },
      cellValues: { title: { type: 'TEXT', value: '经营日报' } }, regionResults: {}, slotResults: {},
      workbookProjection: workbookProjection()
    });
    vi.spyOn(reportingApi, 'getPublicShareSlot').mockResolvedValue({
      items: [], total: 0, pageNo: 1, pageSize: 50, totalPages: 0, hasNext: false
    });
    render(<MemoryRouter initialEntries={['/share/reports/public-token']}><Routes><Route path="/share/reports/:token" element={<PublicReportSharePage />} /></Routes></MemoryRouter>);

    expect(await screen.findByRole('heading', { name: 'Shared workbook', level: 1 })).toBeInTheDocument();
    expect(screen.getByText('只读分享')).toBeInTheDocument();
    expect(screen.queryByText('执行 ID')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /导出|分享|运行|编辑/ })).not.toBeInTheDocument();
  });

  it('renders a registered CUSTOM renderer with its public configuration and only Print', async () => {
    vi.spyOn(reportingApi, 'getPublicShareForViewer').mockResolvedValue({
      ...snapshot({
        presentation: {
          viewType: 'CUSTOM', rendererKey: 'operation_summary', rendererContractVersion: 'v2',
          rendererConfig: { title: 'Public summary', density: 'COMPACT', emptyText: 'No public rows', showSlotTitles: false, tablePageSize: 1 }
        },
        slotResults: { sales_table: tableSlot() }
      })
    } as never);
    vi.spyOn(reportingApi, 'getPublicShareSlot').mockResolvedValue({ items: tableSlot().value.rows, total: 1, pageNo: 1, pageSize: 1, totalPages: 1, hasNext: false } as never);
    const print = vi.spyOn(window, 'print').mockImplementation(() => undefined);
    renderPage();

    expect(await screen.findByRole('heading', { name: 'Public summary' })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'sales_table' })).not.toBeInTheDocument();
    expect(await screen.findByText('north')).toBeInTheDocument();
    await screen.findByRole('button', { name: '打印' });
    expect(screen.queryByRole('button', { name: 'PDF' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'PNG' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Share' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /rerun/i })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '导出 XLSX' })).not.toBeInTheDocument();
    screen.getByRole('button', { name: '打印' }).click();
    expect(print).toHaveBeenCalledOnce();
  });

  it('renders the allow-listed workbook projection, repeat rows, and public slot pages', async () => {
    vi.spyOn(reportingApi, 'getPublicShareForViewer').mockResolvedValue({
      ...snapshot({
        workbookProjection: workbookProjection(),
        regionResults: {
          details: {
            regionKey: 'details',
            rows: [{ rowIndex: 0, rowKey: { type: 'TEXT', value: 'SO-1001' }, sourceValues: { order_no: { type: 'TEXT', value: 'SO-1001' } }, calculatedCells: {} }],
            groups: [], regionAggregates: {}
          }
        }
      })
    } as never);
    vi.spyOn(reportingApi, 'getPublicShareRegion').mockResolvedValue({ items: [{ rowIndex: 0, rowKey: { type: 'TEXT', value: 'SO-1001' }, sourceValues: { order_no: { type: 'TEXT', value: 'SO-1001' } }, calculatedCells: {} }], total: 1, pageNo: 1, pageSize: 100, totalPages: 1, hasNext: false });
    const page = vi.spyOn(reportingApi, 'getPublicShareSlot').mockResolvedValue({
      items: [{ values: { order_no: { type: 'TEXT', value: 'SO-1002' } } }],
      total: 1, pageNo: 1, pageSize: 50, totalPages: 1, hasNext: false
    });
    renderPage();

    expect(await screen.findByText('Shared workbook')).toBeInTheDocument();
    const cell = await screen.findByRole('cell', { name: 'SO-1001' });
    const search = screen.getByRole('textbox', { name: '查找当前页单元格' });
    fireEvent.change(search, { target: { value: 'SO-' } });
    await waitFor(() => expect(cell).toHaveAttribute('aria-current', 'true'));
    expect(screen.getByText('1 / 1')).toBeInTheDocument();
    expect(screen.getByRole('cell', { name: 'SO-1002' })).toBeInTheDocument();
    expect(screen.queryByText(/请导出/)).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '下一页' })).not.toBeInTheDocument();
    expect(reportingApi.getPublicShareRegion).toHaveBeenCalledTimes(1);
    await waitFor(() => expect(page).toHaveBeenCalledWith('public-token', 'details', 1, 50));
    expect(screen.queryByRole('button', { name: '导出 XLSX' })).not.toBeInTheDocument();
  });

  it('explains when a public workbook share has no allow-listed projection', async () => {
    vi.spyOn(reportingApi, 'getPublicShareForViewer').mockResolvedValue(snapshot() as never);
    renderPage();

    expect(await screen.findByRole('alert')).toHaveTextContent('工作簿定义不可用');
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent('共享报表');
  });
});

function renderPage() {
  return render(<MemoryRouter initialEntries={['/share/reports/public-token']}><Routes><Route path="/share/reports/:token" element={<PublicReportSharePage />} /></Routes></MemoryRouter>);
}

function snapshot(overrides: Record<string, unknown> = {}) {
  return {
    id: '401', executionId: '301', reportDefinitionId: '101', reportVersionId: '201', createdAt: '2026-08-23T00:00:00Z',
    presentation: { viewType: 'WORKBOOK', rendererKey: null, rendererContractVersion: null, rendererConfig: null },
    manifest: { schemaVersion: 1, executionId: '301', reportDefinitionId: '101', reportVersionId: '201', definitionContentDigest: 'definition', compiledPlanDigest: 'plan', compilerVersion: '1', executedAt: '2026-08-23T00:00:00Z', zoneId: 'Asia/Hong_Kong', locale: 'zh-CN', datasetExecutionStamps: {}, slotSchemas: { details: ['order_no'] }, repeatRegionRowCounts: { details: '1' }, encodedPayloadBytes: '1' },
    cellValues: { title: { type: 'TEXT', value: '经营日报' } }, regionResults: {}, slotResults: {},
    ...overrides
  };
}

function tableSlot() {
  return {
    slotKey: 'sales_table', type: 'TABLE',
    value: {
      columns: [{ columnKey: 'region', valueType: 'TEXT' }],
      rows: [{ values: { region: { type: 'TEXT', value: 'north' } } }]
    }
  };
}

function workbookProjection(): ReportWorkbookViewDefinition {
  return {
    title: 'Shared workbook',
    workbook: {
      sheets: [{
        sheetKey: 'summary', title: '汇总', cells: [{
          cellKey: 'order_no', position: { sheetKey: 'summary', rowIndex: 0, columnIndex: 0 }, kind: 'BINDING', valueType: 'TEXT',
          style: { bold: false, italic: false, horizontalAlignment: 'LEFT', verticalAlignment: 'TOP', border: 'NONE', fill: 'NONE', visible: true }
        }], mergedRanges: [], repeatRegions: [{
          regionKey: 'details', datasetKey: 'sales', rowAlias: 'row', itemBand: { startRowIndex: 0, endRowIndex: 0 }, maximumRows: 100, overflowPolicy: 'SHIFT_DOWN'
        }]
      }]
    },
    resultSlots: [{ slotKey: 'details', type: 'TABLE', datasetKey: 'sales' }]
  };
}
