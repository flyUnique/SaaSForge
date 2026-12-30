import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { ReportDefinitionPayload } from '../../../entities/reporting/definitionTypes';
import type { ReportSnapshotView } from '../../../entities/reporting/snapshotTypes';
import * as fileApi from '../../../shared/api/fileApi';
import { reportingApi } from '../../../shared/api/reportingApi';
import { SpreadsheetViewer } from './SpreadsheetViewer';

const permissions = vi.hoisted(() => new Set<string>());

vi.mock('../../auth/AuthProvider', () => ({
  useAuth: () => ({ permissionsSet: permissions, rolesSet: new Set<string>(), isAuthenticated: true })
}));

describe('SpreadsheetViewer', () => {
  afterEach(() => { cleanup(); permissions.clear(); vi.restoreAllMocks(); });

  it.each([false, true])('settles both concurrent slots and pages independently (first fails: %s)', async (firstFails) => {
    const completions: Record<string, { resolve: (value: unknown) => void; reject: (error: Error) => void }> = {};
    const loader = vi.fn((key: string, pageNo: number) => new Promise((resolve, reject) => { completions[`${key}:${pageNo}`] = { resolve, reject }; }));
    render(<SpreadsheetViewer definition={definitionWithTwoSlots()} snapshot={snapshot()} loadTablePage={loader as never} allowExport={false} />);
    const result = (text: string, pageNo = 1) => ({ items: [{ values: { row: { type: 'TEXT', value: text } } }], total: '51', pageNo, pageSize: 50, totalPages: 2, hasNext: pageNo === 1 });
    expect(loader).toHaveBeenCalledTimes(2);
    await act(async () => {
      completions['refunds:1'].resolve(result('refund row'));
      if (firstFails) completions['sales_lines:1'].reject(new Error('sales unavailable'));
      else completions['sales_lines:1'].resolve(result('sales row'));
    });
    expect(screen.getByText(firstFails ? 'sales unavailable' : 'sales row')).toBeInTheDocument();
    expect(screen.getByText('refund row')).toBeInTheDocument();
    if (firstFails) {
      fireEvent.click(screen.getByRole('button', { name: '重试表格' }));
      await act(async () => completions['sales_lines:1'].resolve(result('sales row')));
    }
    fireEvent.click(within(screen.getByTestId('report-table-slot-sales_lines')).getByRole('button', { name: '下一页' }));
    await act(async () => completions['sales_lines:2'].resolve(result('sales page two', 2)));
    expect(screen.getByText('sales page two')).toBeInTheDocument();
    expect(screen.getByText('refund row')).toBeInTheDocument();
    expect(loader).not.toHaveBeenCalledWith('refunds', 2, 50);
  });

  it.each([{ col: 96, cell: 0 }, { col: 0, cell: 96 }])('pins a fitting key without splitting merged headings (col=$col, cell=$cell)', ({ col, cell }) => {
    const definition = styledWorkbookDefinition();
    const source = definition.workbook.sheets[0];
    const snapshot = styledWorkbookSnapshot();
    const available = vi.spyOn(Element.prototype, 'clientWidth', 'get').mockReturnValue(264);
    vi.spyOn(Element.prototype, 'scrollWidth', 'get').mockReturnValue(360);
    vi.spyOn(HTMLTableColElement.prototype, 'getBoundingClientRect').mockReturnValue({ width: col } as DOMRect);
    vi.spyOn(HTMLTableCellElement.prototype, 'getBoundingClientRect').mockReturnValue({ width: cell } as DOMRect);
    const view = render(<SpreadsheetViewer definition={definition} snapshot={snapshot} allowExport={false} />);
    const pin = () => screen.queryByRole('button', { name: '固定首列' });
    expect(pin()).toBeNull();
    const sheet = { ...source, mergedRanges: [], freeze: { xSplit: 1, ySplit: 0, startRow: 0, startColumn: 1 } };
    const simple = { ...definition, workbook: { sheets: [sheet] } };
    view.rerender(<SpreadsheetViewer definition={simple} snapshot={snapshot} allowExport={false} />);
    expect(pin()).toHaveAttribute('aria-pressed', 'true');
    expect(screen.getByRole('cell', { name: '月度经营报表' })).toHaveAttribute('data-pinned');
    fireEvent.click(pin()!);
    expect(screen.getByRole('cell', { name: '月度经营报表' })).not.toHaveAttribute('data-pinned');
    pin()!.focus();
    const search = screen.getByRole('textbox', { name: '查找当前页单元格' });
    for (const width of [180, 480]) {
      available.mockReturnValue(width);
      fireEvent(window, new Event('resize'));
      expect(pin()).toBeNull();
      expect(search).toHaveFocus();
    }
    available.mockReturnValue(264);
    fireEvent(window, new Event('resize'));
    expect(pin()).toHaveAttribute('aria-pressed', 'false');
    expect(search).toHaveFocus();
    view.rerender(<SpreadsheetViewer definition={simple} snapshot={snapshot} allowExport={false} options={{ mode: 'EMBEDDED' }} />);
    expect(pin()).toBeNull();
  });

  it('embeds a controlled sheet without metadata or hidden table requests', async () => {
    const pageLoader = vi.fn();
    const current = definition();
    const first = current.workbook.sheets[0];
    current.workbook.sheets.push({ ...first, sheetKey: 'other', title: '另一张', cells: first.cells.map(cell => ({ ...cell, position: { ...cell.position, sheetKey: 'other' } })) });
    const view = render(<SpreadsheetViewer definition={current} snapshot={snapshot()} loadTablePage={pageLoader}
      allowExport={false} options={{ mode: 'EMBEDDED', activeSheetKey: 'other', showSheetTabs: false }} />);
    expect(screen.getByRole('region', { name: '另一张 工作簿' })).toBeInTheDocument();
    expect(screen.queryByText('快照 ID')).not.toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: '本次结果' })).not.toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: '明细数据' })).not.toBeInTheDocument();
    expect(pageLoader).not.toHaveBeenCalled();
    view.rerender(<SpreadsheetViewer definition={current} snapshot={snapshot()} allowExport={false}
      options={{ mode: 'EMBEDDED', activeSheetKey: 'missing' }} />);
    expect(screen.getByRole('region', { name: '汇总 工作簿' })).toBeInTheDocument();
  });

  it('accepts null optional style fields from a published server definition', () => {
    const current = styledWorkbookDefinition();
    current.workbook.sheets[0].cells.forEach(cell => {
      cell.style = { ...cell.style, fill: null, border: null, horizontalAlignment: null, verticalAlignment: null } as never;
    });
    render(<SpreadsheetViewer definition={current} snapshot={styledWorkbookSnapshot()} allowExport={false} options={{ mode: 'EMBEDDED' }} />);
    expect(screen.getByRole('cell', { name: '月度经营报表' })).toHaveClass('spreadsheet-viewer-cell--align-left', 'spreadsheet-viewer-cell--valign-top');
  });

  it('presents executed snapshot context before the workbook grid', () => {
    render(<SpreadsheetViewer definition={definition()} snapshot={snapshot()} loadTablePage={loadTablePage} />);

    expect(screen.getByRole('heading', { name: '本次结果' })).toBeInTheDocument();
    expect(screen.getByText('销售报表')).toBeInTheDocument();
    expect(screen.getByText('执行 ID')).toBeInTheDocument();
    expect(screen.getByText('301')).toBeInTheDocument();
    expect(screen.getByRole('region', { name: '汇总 工作簿' })).toBeInTheDocument();
  });

  it('loads table slot page one on first render without recalculating formulas', async () => {
    vi.spyOn(reportingApi, 'getSnapshotSlot').mockResolvedValue({
      items: [{ values: { amount: { type: 'NUMBER', value: 100 } } }], total: '101', pageNo: 1, pageSize: 50, totalPages: 3, hasNext: true
    } as never);

    render(<SpreadsheetViewer definition={definition()} snapshot={snapshot()} loadTablePage={loadTablePage} />);

    await waitFor(() => expect(reportingApi.getSnapshotSlot).toHaveBeenCalledWith('401', 'sales_lines', 1, 50));
    expect(screen.getByText('100')).toBeInTheDocument();
  });

  it('uses its injected page loader instead of importing a snapshot-slot request path', async () => {
    const pageLoader = vi.fn().mockResolvedValue({ items: [], total: 0, pageNo: 1, pageSize: 50, totalPages: 0, hasNext: false });
    render(<SpreadsheetViewer definition={definition()} snapshot={snapshot()} loadTablePage={pageLoader} />);

    await waitFor(() => expect(pageLoader).toHaveBeenCalledWith('sales_lines', 1, 50));
    expect(await screen.findByText('本次查询没有明细')).toBeVisible();
    expect(screen.queryByText(/第 1 页 \/ 共 0 页/)).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '下一页' })).not.toBeInTheDocument();
  });

  it('makes a failed table page retryable without labelling previous rows as the new page', async () => {
    const pageLoader = vi.fn().mockResolvedValueOnce({ items: [{ values: { row: { type: 'TEXT', value: 'first page row' } } }], total: 51, pageNo: 1, totalPages: 2, hasNext: true })
      .mockRejectedValueOnce(new Error('page unavailable'))
      .mockResolvedValueOnce({ items: [{ values: { row: { type: 'TEXT', value: 'second page row' } } }], total: 51, pageNo: 2, totalPages: 2, hasNext: false });
    render(<SpreadsheetViewer definition={definition()} snapshot={snapshot()} loadTablePage={pageLoader} allowExport={false} />);
    expect(await screen.findByText('first page row')).toBeInTheDocument();
    const next = screen.getByRole('button', { name: '下一页' });
    next.focus();
    fireEvent.click(next);
    expect(await screen.findByText('page unavailable')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '重试表格' })).toHaveFocus();
    expect(screen.queryByText('first page row')).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '重试表格' }));
    expect(await screen.findByText('second page row')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '上一页' })).toHaveFocus();
  });

  it('keeps the repeat region pager and retries the requested page without moving to the table slot', async () => {
    const report = definition();
    report.workbook.sheets[0].repeatRegions = [{
      regionKey: 'lines', datasetKey: 'sales', rowAlias: 'line', maximumRows: 101,
      overflowPolicy: 'SHIFT_DOWN', itemBand: { startRowIndex: 0, endRowIndex: 0 }
    }];
    const view = snapshot();
    view.regionResults.lines = { regionKey: 'lines', rowCount: '101', rows: [], groups: [], regionAggregates: {} };
    const page = (pageNo: number) => ({
      pageNo, pageSize: 100, totalPages: 2, total: '101', hasNext: pageNo < 2, items: []
    });
    const region = vi.fn().mockResolvedValueOnce(page(1)).mockRejectedValueOnce(new Error('明细不可用'))
      .mockResolvedValueOnce(page(2));
    render(<SpreadsheetViewer definition={report} snapshot={view} loadRegionPage={region} allowExport={false} />);
    const navigation = within(screen.getByRole('group', { name: '明细分页' }));
    const next = await navigation.findByRole('button', { name: '下一页' });
    await waitFor(() => expect(next).toBeEnabled());
    next.focus();
    fireEvent.click(next);
    const retry = await navigation.findByRole('button', { name: '重试明细' });
    expect(retry).toHaveFocus();
    fireEvent.click(retry);
    await waitFor(() => expect(navigation.getByRole('button', { name: '上一页' })).toHaveFocus());
    expect(region.mock.calls).toEqual([['lines', 1, 100], ['lines', 2, 100], ['lines', 2, 100]]);
    expect(navigation.getByText('2 / 2')).toBeInTheDocument();
  });

  it('rejects the previous loader response when the business gateway changes', async () => {
    let finish!: (value: unknown) => void;
    const oldLoader = vi.fn().mockImplementation(() => new Promise((resolve) => { finish = resolve; }));
    const newLoader = vi.fn().mockResolvedValue({ items: [{ values: { row: { type: 'TEXT', value: 'new gateway row' } } }], total: 1, pageNo: 1, totalPages: 1, hasNext: false });
    const currentSnapshot = snapshot(); const currentDefinition = definition();
    const view = render(<SpreadsheetViewer definition={currentDefinition} snapshot={currentSnapshot} loadTablePage={oldLoader} allowExport={false} />);
    view.rerender(<SpreadsheetViewer definition={currentDefinition} snapshot={currentSnapshot} loadTablePage={newLoader} allowExport={false} />);
    expect(await screen.findByText('new gateway row')).toBeInTheDocument();
    await act(async () => { finish({ items: [], total: 0, pageNo: 1, totalPages: 1, hasNext: false }); });
    expect(screen.getByText('new gateway row')).toBeInTheDocument();
  });

  it('renders table slot rows as readable columns instead of one joined string', async () => {
    vi.spyOn(reportingApi, 'getSnapshotSlot').mockResolvedValue({
      items: [{
        values: {
          order_no: { type: 'TEXT', value: 'SO-1001' },
          region: { type: 'TEXT', value: '华东' },
          amount: { type: 'NUMBER', value: 8200 }
        }
      }],
      total: '1', pageNo: 1, pageSize: 50, totalPages: 1, hasNext: false
    } as never);

    render(<SpreadsheetViewer definition={definition()} snapshot={snapshot()} loadTablePage={loadTablePage} />);

    const slot = await screen.findByTestId('report-table-slot-sales_lines');
    expect(within(slot).getByRole('columnheader', { name: /order no/i })).toBeInTheDocument();
    expect(within(slot).getByRole('columnheader', { name: 'region' })).toBeInTheDocument();
    expect(within(slot).getByRole('columnheader', { name: 'amount' })).toBeInTheDocument();
    expect(within(slot).queryByText('SO-1001 | 华东 | 8200')).not.toBeInTheDocument();
  });

  it('shows both source values and calculated cells for repeat-region slot rows', async () => {
    vi.spyOn(reportingApi, 'getSnapshotSlot').mockResolvedValue({
      items: [{
        rowIndex: 0,
        rowKey: { type: 'TEXT', value: 'SO-1001' },
        sourceValues: {
          sale_id: { type: 'TEXT', value: 'SO-1001' },
          region: { type: 'TEXT', value: '华东' }
        },
        calculatedCells: {
          row_revenue: { type: 'NUMBER', value: 15600 }
        }
      }],
      total: '1', pageNo: 1, pageSize: 50, totalPages: 1, hasNext: false
    } as never);

    render(<SpreadsheetViewer definition={definition()} snapshot={snapshotWithSlotSchema(['sale_id', 'region', 'row_revenue'])} loadTablePage={loadTablePage} />);

    const slot = await screen.findByTestId('report-table-slot-sales_lines');
    expect(within(slot).getByRole('columnheader', { name: /sale id/i })).toBeInTheDocument();
    expect(within(slot).getByText('SO-1001')).toBeInTheDocument();
    expect(within(slot).getByText('15600')).toBeInTheDocument();
  });

  it('keeps wide table slots inside a dedicated horizontal scroll region', async () => {
    vi.spyOn(reportingApi, 'getSnapshotSlot').mockResolvedValue({
      items: [{
        values: {
          sale_id: { type: 'TEXT', value: 'SO-1001' },
          region: { type: 'TEXT', value: '华东' },
          product_code: { type: 'TEXT', value: 'P-A' },
          product_name: { type: 'TEXT', value: '智能表单标准版' },
          quantity: { type: 'NUMBER', value: 12 },
          revenue: { type: 'NUMBER', value: 15600 },
          cost: { type: 'NUMBER', value: 8200 },
          row_category: { type: 'TEXT', value: '标准产品' },
          row_cost: { type: 'NUMBER', value: 8200 },
          row_date: { type: 'TEXT', value: '2026-08-01 ~ 2026-08-31' },
          row_margin_status: { type: 'TEXT', value: '达标' },
          row_product: { type: 'TEXT', value: '智能表单标准版' }
        }
      }],
      total: '1', pageNo: 1, pageSize: 50, totalPages: 1, hasNext: false
    } as never);

    render(<SpreadsheetViewer
      definition={definition()}
      loadTablePage={loadTablePage}
      snapshot={snapshotWithSlotSchema([
        'sale_id',
        'region',
        'product_code',
        'product_name',
        'quantity',
        'revenue',
        'cost',
        'row_category',
        'row_cost',
        'row_date',
        'row_margin_status',
        'row_product'
      ])}
    />);

    const slot = await screen.findByTestId('report-table-slot-sales_lines');
    const scrollRegion = within(slot).getByRole('region', { name: 'sales lines 明细表格' });

    expect(scrollRegion).toHaveStyle({ maxWidth: '100%', overflowX: 'auto' });
    expect(within(scrollRegion).getByRole('table')).toBeInTheDocument();
  });

  it('renders workbook cells with template merges, dimensions, and visual style', () => {
    render(<SpreadsheetViewer definition={styledWorkbookDefinition()} snapshot={styledWorkbookSnapshot()} loadTablePage={loadTablePage} />);

    const grid = screen.getByRole('region', { name: '样式 工作簿' });
    const titleCell = within(grid).getByText('月度经营报表').closest('td');
    expect(titleCell).toHaveAttribute('colspan', '3');
    expect(titleCell).toHaveClass('spreadsheet-viewer-cell--fill-blue');
    expect(titleCell).toHaveClass('spreadsheet-viewer-cell--border-thin');
    expect(titleCell).toHaveClass('spreadsheet-viewer-cell--align-center');
    expect(titleCell).toHaveClass('spreadsheet-viewer-cell--bold');
    expect(titleCell?.closest('tr')).toHaveStyle({ height: '32px' });
  });

  it('shows an export command only to permitted snapshot viewers', () => {
    render(<SpreadsheetViewer definition={definition()} snapshot={snapshot()} loadTablePage={loadTablePage} />);
    expect(screen.queryByRole('button', { name: '导出 XLSX' })).not.toBeInTheDocument();

    permissions.add('report:snapshot:export');
    render(<SpreadsheetViewer definition={definition()} snapshot={snapshot()} loadTablePage={loadTablePage} />);
    expect(screen.getByRole('button', { name: '导出 XLSX' })).toBeInTheDocument();
  });

  it('does not render workbook export when a public caller disables it despite stale permissions', () => {
    permissions.add('report:snapshot:export');

    render(<SpreadsheetViewer definition={definition()} snapshot={snapshot()} loadTablePage={loadTablePage} allowExport={false} />);

    expect(screen.queryByRole('button', { name: '导出 XLSX' })).not.toBeInTheDocument();
  });

  it('keeps TABLE slot pages independent for every declared slot', async () => {
    const user = userEvent.setup();
    vi.spyOn(reportingApi, 'getSnapshotSlot').mockImplementation(async (_snapshotId, slotKey, pageNo) => ({
      items: [], total: '51', pageNo, pageSize: 50, totalPages: 2, hasNext: pageNo === 1,
      slotKey
    }) as never);

    render(<SpreadsheetViewer definition={definitionWithTwoSlots()} snapshot={snapshot()} loadTablePage={loadTablePage} />);
    await waitFor(() => {
      expect(reportingApi.getSnapshotSlot).toHaveBeenCalledWith('401', 'sales_lines', 1, 50);
      expect(reportingApi.getSnapshotSlot).toHaveBeenCalledWith('401', 'refunds', 1, 50);
    });
    await user.click(within(screen.getByTestId('report-table-slot-refunds')).getByRole('button', { name: '下一页' }));

    await waitFor(() => expect(reportingApi.getSnapshotSlot).toHaveBeenCalledWith('401', 'refunds', 2, 50));
    expect(reportingApi.getSnapshotSlot).not.toHaveBeenCalledWith('401', 'sales_lines', 2, 50);
  });

  it('polls a submitted export and exposes an authorized download when it succeeds', async () => {
    const user = userEvent.setup();
    permissions.add('report:snapshot:export');
    vi.spyOn(reportingApi, 'getSnapshotSlot').mockResolvedValue({
      items: [], total: '0', pageNo: 1, pageSize: 50, totalPages: 0, hasNext: false
    } as never);
    vi.spyOn(reportingApi, 'createSnapshotExport').mockResolvedValue({
      id: '801', snapshotId: '401', format: 'XLSX', status: 'QUEUED', asyncJobId: '901', fileCode: null,
      errorCode: null, errorMessage: null, createdAt: '2026-08-23T00:00:00Z', finishedAt: null
    } as never);
    vi.spyOn(reportingApi, 'getSnapshotExport').mockResolvedValue({
      id: '801', snapshotId: '401', format: 'XLSX', status: 'SUCCEEDED', asyncJobId: '901', fileCode: 'report-export-801',
      errorCode: null, errorMessage: null, createdAt: '2026-08-23T00:00:00Z', finishedAt: '2026-08-23T00:00:01Z'
    } as never);
    vi.spyOn(fileApi, 'createFileAccessUrl').mockResolvedValue({
      fileCode: 'report-export-801', action: 'DOWNLOAD', url: 'https://files.example/report.xlsx', method: 'GET', headers: {},
      expiresAt: '2026-08-23T00:05:00Z', contentType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet', filename: 'report.xlsx'
    });
    const open = vi.spyOn(window, 'open').mockImplementation(() => null);

    render(<SpreadsheetViewer definition={definition()} snapshot={snapshot()} loadTablePage={loadTablePage} />);
    await user.click(screen.getByRole('button', { name: '导出 XLSX' }));

    expect(reportingApi.createSnapshotExport).toHaveBeenCalledWith('401', {
      format: 'XLSX',
      idempotencyKey: expect.stringMatching(/^report-export-401-[\da-f-]{36}$/)
    });
    await waitFor(() => expect(reportingApi.getSnapshotExport).toHaveBeenCalledWith('401', '801'));
    expect(await screen.findByText('report-export-801')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '下载 XLSX' }));

    expect(fileApi.createFileAccessUrl).toHaveBeenCalledWith('report-export-801', {
      action: 'DOWNLOAD', bizType: 'REPORT_SNAPSHOT', bizId: '401'
    });
    expect(open).toHaveBeenCalledWith('https://files.example/report.xlsx', '_blank', 'noopener,noreferrer');
  });

  it('continues polling when one export status request fails transiently', async () => {
    const user = userEvent.setup();
    permissions.add('report:snapshot:export');
    vi.spyOn(reportingApi, 'getSnapshotSlot').mockResolvedValue({
      items: [], total: '0', pageNo: 1, pageSize: 50, totalPages: 0, hasNext: false
    } as never);
    vi.spyOn(reportingApi, 'createSnapshotExport').mockResolvedValue({
      id: '801', snapshotId: '401', format: 'XLSX', status: 'QUEUED', asyncJobId: '901', fileCode: null,
      errorCode: null, errorMessage: null, createdAt: '2026-08-23T00:00:00Z', finishedAt: null
    } as never);
    vi.spyOn(reportingApi, 'getSnapshotExport')
      .mockResolvedValueOnce({
        id: '801', snapshotId: '401', format: 'XLSX', status: 'RUNNING', asyncJobId: '901', fileCode: null,
        errorCode: null, errorMessage: null, createdAt: '2026-08-23T00:00:00Z', finishedAt: null
      } as never)
      .mockRejectedValueOnce(new Error('network timeout'))
      .mockResolvedValueOnce({
        id: '801', snapshotId: '401', format: 'XLSX', status: 'SUCCEEDED', asyncJobId: '901', fileCode: 'report-export-801',
        errorCode: null, errorMessage: null, createdAt: '2026-08-23T00:00:00Z', finishedAt: '2026-08-23T00:00:02Z'
      } as never);

    render(<SpreadsheetViewer definition={definition()} snapshot={snapshot()} loadTablePage={loadTablePage} />);
    await user.click(screen.getByRole('button', { name: '导出 XLSX' }));
    await waitFor(() => expect(reportingApi.getSnapshotExport).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(screen.getByText('导出状态暂时不可用，正在重试查询。')).toBeInTheDocument(), { timeout: 2500 });
    await waitFor(() => expect(screen.getByText('report-export-801')).toBeInTheDocument(), { timeout: 2500 });
    expect(reportingApi.getSnapshotExport).toHaveBeenCalledTimes(3);
  });
});

function loadTablePage(slotKey: string, pageNo: number, pageSize: number) {
  return reportingApi.getSnapshotSlot('401', slotKey, pageNo, pageSize);
}

function definition(): ReportDefinitionPayload {
  return { schemaVersion: 1, title: '销售报表', parameters: [], datasets: [], workbook: { sheets: [{ sheetKey: 'summary', title: '汇总', cells: [], mergedRanges: [], repeatRegions: [] }] }, resultSlots: [{ slotKey: 'sales_lines', type: 'TABLE', datasetKey: 'sales' }], presentation: { viewType: 'WORKBOOK', rendererKey: null, rendererContractVersion: null, rendererConfig: null }, zoneId: 'Asia/Shanghai', locale: 'zh-CN' };
}

function snapshot(): ReportSnapshotView {
  return { id: '401', executionId: '301', reportDefinitionId: '101', reportVersionId: '201', createdAt: '2026-08-22T00:00:00Z', manifest: { schemaVersion: 1, executionId: '301', reportDefinitionId: '101', reportVersionId: '201', definitionContentDigest: 'definition', compiledPlanDigest: 'plan', compilerVersion: '1', executedAt: '2026-08-22T00:00:00Z', zoneId: 'Asia/Shanghai', locale: 'zh-CN', datasetExecutionStamps: {}, slotSchemas: {}, repeatRegionRowCounts: {}, encodedPayloadBytes: '1' }, cellValues: {}, regionResults: {}, slotResults: {} };
}

function snapshotWithSlotSchema(columns: string[]): ReportSnapshotView {
  return {
    ...snapshot(),
    manifest: {
      ...snapshot().manifest,
      slotSchemas: { sales_lines: columns }
    }
  };
}

function definitionWithTwoSlots(): ReportDefinitionPayload {
  return { ...definition(), resultSlots: [{ slotKey: 'sales_lines', type: 'TABLE', datasetKey: 'sales' }, { slotKey: 'refunds', type: 'TABLE', datasetKey: 'refunds' }] };
}

function styledWorkbookDefinition(): ReportDefinitionPayload {
  const titleStyle = {
    bold: true,
    italic: false,
    horizontalAlignment: 'CENTER' as const,
    verticalAlignment: 'MIDDLE' as const,
    border: 'THIN' as const,
    fill: 'BLUE' as const,
    visible: true
  };
  const defaultStyle = {
    bold: false,
    italic: false,
    horizontalAlignment: 'LEFT' as const,
    verticalAlignment: 'TOP' as const,
    border: 'NONE' as const,
    fill: 'NONE' as const,
    visible: true
  };
  return {
    schemaVersion: 1,
    title: '月度经营报表',
    parameters: [],
    datasets: [],
    workbook: {
      sheets: [{
        sheetKey: 'styled',
        title: '样式',
        columnWidths: { 0: 96, 1: 120, 2: 144 },
        rowHeights: { 0: 32 },
        cells: [{
          cellKey: 'title_start',
          position: { sheetKey: 'styled', rowIndex: 0, columnIndex: 0 },
          kind: 'VALUE',
          valueType: 'TEXT',
          literal: { type: 'TEXT', value: '旧标题' },
          style: titleStyle
        }, {
          cellKey: 'title_mid',
          position: { sheetKey: 'styled', rowIndex: 0, columnIndex: 1 },
          kind: 'PLACEHOLDER',
          valueType: 'TEXT',
          literal: null,
          style: titleStyle
        }, {
          cellKey: 'title_end',
          position: { sheetKey: 'styled', rowIndex: 0, columnIndex: 2 },
          kind: 'PLACEHOLDER',
          valueType: 'TEXT',
          literal: null,
          style: titleStyle
        }, {
          cellKey: 'amount',
          position: { sheetKey: 'styled', rowIndex: 1, columnIndex: 2 },
          kind: 'VALUE',
          valueType: 'NUMBER',
          literal: null,
          style: defaultStyle
        }],
        mergedRanges: [{ startCellKey: 'title_start', endCellKey: 'title_end' }],
        repeatRegions: []
      }]
    },
    resultSlots: [],
    presentation: { viewType: 'WORKBOOK', rendererKey: null, rendererContractVersion: null, rendererConfig: null },
    zoneId: 'Asia/Shanghai',
    locale: 'zh-CN'
  };
}

function styledWorkbookSnapshot(): ReportSnapshotView {
  return {
    ...snapshot(),
    cellValues: {
      title_start: { type: 'TEXT', value: '月度经营报表' },
      amount: { type: 'NUMBER', value: 12800 }
    }
  };
}
