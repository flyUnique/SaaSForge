import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { ReportRendererProps } from '../ReportRendererRegistry';
import { OperationSummaryRenderer } from './OperationSummaryRenderer';

describe('OperationSummaryRenderer', () => {
  afterEach(cleanup);

  it('shows named scalar values without a contradictory empty table or unavailable print actions', () => {
    const base = props();
    base.slotAccessor.scalarSlots = {
      营业额: { type: 'TEXT', value: '9007199254740993.12' },
      退款笔数: { type: 'NUMBER', value: 0 }
    };
    render(<OperationSummaryRenderer {...base} />);
    expect(screen.getByText('营业额')).toBeInTheDocument();
    expect(screen.getByText('9007199254740993.12')).toBeInTheDocument();
    expect(screen.getByText('0')).toBeInTheDocument();
    expect(screen.queryByText('暂无数据')).not.toBeInTheDocument();
    expect(screen.queryByRole('button')).not.toBeInTheDocument();
  });

  it('uses calculated fields in the shared detail table and hides single-page navigation', () => {
    const base = props();
    base.slotAccessor.tableSlots.lines = {
      regionKey: 'lines', rows: [{ rowIndex: 0, rowKey: { type: 'TEXT', value: 'A' },
        sourceValues: { 销售额: { type: 'NUMBER', value: 129950 } },
        calculatedCells: { 净收入: { type: 'NUMBER', value: 121342 } } }],
      groups: [], regionAggregates: {}
    };
    render(<OperationSummaryRenderer {...base} />);
    expect(screen.getByRole('columnheader', { name: '净收入' })).toBeInTheDocument();
    expect(screen.getByRole('cell', { name: '121342' })).toBeInTheDocument();
    expect(screen.queryByText(/导出|打印/)).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '下一页' })).not.toBeInTheDocument();
  });

  it('lets users read every inline row instead of silently cutting off after the first page', () => {
    const base = props();
    base.slotAccessor.tableSlots.lines = { columns: [{ columnKey: 'name', valueType: 'TEXT' }], rows: Array.from({ length: 21 }, (_, i) => ({ values: { name: { type: 'TEXT' as const, value: `line-${i + 1}` } } })) };
    render(<OperationSummaryRenderer {...base} />);
    expect(screen.getByText('共 21 行')).toBeInTheDocument();
    expect(screen.queryByText('line-21')).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '下一页' }));
    expect(screen.getByText('line-21')).toBeInTheDocument();
    expect(screen.queryByText('line-1')).not.toBeInTheDocument();
  });

  it('loads lightweight snapshot rows through the injected page loader and retries a failed page', async () => {
    const base = props();
    base.slotAccessor.tableSlots.lines = { columns: [{ columnKey: 'name', valueType: 'TEXT' }], rows: [] };
    Object.assign(base.slotAccessor, { paged: true });
    base.slotAccessor.loadTablePage = vi.fn().mockRejectedValueOnce(new Error('暂时不可用')).mockResolvedValueOnce({
      items: [{ values: { name: { type: 'TEXT', value: 'loaded-line' } } }], total: '1', pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false
    });
    render(<OperationSummaryRenderer {...base} />);
    expect(await screen.findByText('暂时不可用')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '重试' }));
    expect(await screen.findByText('loaded-line')).toBeInTheDocument();
  });
  it('uses v2 defaults and gates commands by capability plus availability', () => {
    render(<OperationSummaryRenderer {...props({
      config: { density: 'COMPACT', title: '今日经营', emptyText: '没有明细', showSlotTitles: false, tablePageSize: 999 },
      capabilities: ['SCREEN', 'PRINT'], commands: { print: vi.fn(), exportPdf: vi.fn(), exportPng: vi.fn() }
    })} />);

    expect(screen.getByRole('heading', { name: '今日经营' })).toBeInTheDocument();
    expect(screen.getByText('没有明细')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'PDF' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'PNG' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '打印' })).toBeInTheDocument();
  });

  it('does not show broken PDF or PNG controls for v1 SCREEN-only renderers', () => {
    render(<OperationSummaryRenderer {...props()} />);
    expect(screen.queryByRole('button', { name: 'PDF' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'PNG' })).not.toBeInTheDocument();
  });

  it('surfaces rejected renderer commands without an unhandled promise rejection', async () => {
    render(<OperationSummaryRenderer {...props({ commands: { share: vi.fn().mockRejectedValue(new Error('分享权限不足')) } })} />);
    fireEvent.click(screen.getByRole('button', { name: '分享' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('分享权限不足');
  });

  it('keeps print disabled until all tables have loaded, including a failed table after retry', async () => {
    const print = vi.fn();
    const base = props({ commands: { print }, capabilities: ['SCREEN', 'PRINT'] });
    const table = { columns: [], rows: [], rowCount: '0' };
    base.slotAccessor.paged = true;
    base.slotAccessor.tableSlots = { orders: table, refunds: table };
    const empty = { items: [], total: '0', pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false };
    base.slotAccessor.loadTablePage = vi.fn().mockResolvedValueOnce(empty)
      .mockRejectedValueOnce(new Error('退款明细不可用')).mockResolvedValueOnce(empty);
    render(<OperationSummaryRenderer {...base} />);
    const button = screen.getByRole('button', { name: '打印' });
    expect(button).toBeDisabled();
    const retry = await screen.findByRole('button', { name: '重试' });
    expect(button).toBeDisabled();
    fireEvent.click(button);
    expect(print).not.toHaveBeenCalled();
    retry.focus();
    fireEvent.click(retry);
    await waitFor(() => expect(button).toBeEnabled());
    expect(screen.getByRole('region', { name: 'refunds 明细' })).toHaveFocus();
    fireEvent.click(button);
    expect(print).toHaveBeenCalledOnce();
  });

  it('does not show previous detail rows after the next page fails', async () => {
    const base = props();
    base.slotAccessor.paged = true;
    base.slotAccessor.tableSlots.lines = { rowCount: '21', columns: [], rows: [] };
    base.slotAccessor.loadTablePage = vi.fn().mockResolvedValueOnce({ items: [{ values: { label: { type: 'TEXT', value: 'first' } } }], total: 21, pageNo: 1, pageSize: 20, totalPages: 2, hasNext: true }).mockRejectedValueOnce(new Error('下一页失败'));
    // Declared columns preserve the schema even when a lightweight result has no inline rows.
    base.slotAccessor.tableSlots.lines = { rowCount: '21', columns: [{ columnKey: 'label', valueType: 'TEXT' }], rows: [] };
    render(<OperationSummaryRenderer {...base} />);
    expect(await screen.findByText('first')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '下一页' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('下一页失败');
    expect(screen.queryByText('first')).not.toBeInTheDocument();
    expect(screen.getByText('共 21 行')).toBeInTheDocument();
  });
});

function props(overrides: Partial<ReportRendererProps & { config: Record<string, unknown>; capabilities: string[] }> = {}): ReportRendererProps {
  return {
    manifest: { schemaVersion: 1, executionId: '1', reportDefinitionId: '1', reportVersionId: '1', definitionContentDigest: '', compiledPlanDigest: '', compilerVersion: '', executedAt: '', zoneId: 'Asia/Hong_Kong', locale: 'en', datasetExecutionStamps: {}, slotSchemas: {}, repeatRegionRowCounts: {}, encodedPayloadBytes: '0' },
    locale: 'en', zoneId: 'Asia/Hong_Kong', config: {}, capabilities: ['SCREEN'], commands: {},
    slotAccessor: { scalarSlots: {}, tableSlots: {}, cellRangeSlots: {}, chartSlots: {}, loadTablePage: vi.fn() },
    ...overrides
  } as ReportRendererProps;
}
