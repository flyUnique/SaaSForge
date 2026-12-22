import { act, renderHook, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import type { ReportRepeatRegionDefinition } from '../../../entities/reporting/definitionTypes';
import type { ReportSnapshotView, ReportRepeatRowView } from '../../../entities/reporting/snapshotTypes';
import { useReportRegionPages } from './useReportRegionPages';

const regions: ReportRepeatRegionDefinition[] = [{ regionKey: 'lines', datasetKey: 'data', itemBand: { startRowIndex: 0, endRowIndex: 0 }, groupByField: 'group' } as ReportRepeatRegionDefinition];
function row(index: number): ReportRepeatRowView { return { rowIndex: index, rowKey: { type: 'NUMBER', value: index }, sourceValues: { group: { type: 'TEXT', value: 'A' } }, calculatedCells: {} }; }
function snapshot(): ReportSnapshotView {
  return { id: '1', regionResults: { lines: { regionKey: 'lines', rowCount: '201', rows: [], groups: [{ groupValue: { type: 'TEXT', value: 'A' }, rowCount: '201', rows: [], aggregates: { total: { type: 'NUMBER', value: 999 } } }], regionAggregates: {} } }, manifest: { repeatRegionRowCounts: { lines: '201' } } } as unknown as ReportSnapshotView;
}
describe('useReportRegionPages', () => {
  it('loads bounded detail pages while preserving full group summaries', async () => {
    const data = snapshot();
    const loader = vi.fn().mockImplementation(async (_key, pageNo) => ({ items: [row((pageNo - 1) * 100)], total: 201, pageNo, pageSize: 100, totalPages: 3, hasNext: pageNo < 3, hasPrevious: pageNo > 1 }));
    const { result } = renderHook(() => useReportRegionPages(data, regions, loader));
    await waitFor(() => expect(result.current.snapshot.regionResults.lines.rows).toHaveLength(1));
    expect(loader).toHaveBeenCalledWith('lines', 1, 100);
    expect(result.current.snapshot.regionResults.lines.groups[0].aggregates.total).toEqual({ type: 'NUMBER', value: 999 });
    await act(async () => { await result.current.loadPage('lines', 2); });
    expect(result.current.snapshot.regionResults.lines.rows[0].rowIndex).toBe(100);
    expect(result.current.snapshot.regionResults.lines.groups[0].rows).toHaveLength(1);
    expect(data.regionResults.lines.rows).toHaveLength(0);
  });
  it('ignores a stale page and exposes failures with retry rather than keeping old rows', async () => {
    const data = snapshot();
    let finish!: (value: unknown) => void;
    const loader = vi.fn().mockImplementationOnce(() => new Promise((resolve) => { finish = resolve; })).mockRejectedValueOnce(new Error('page failed')).mockResolvedValue({ items: [row(100)], total: 201, pageNo: 2, pageSize: 100, totalPages: 3, hasNext: true });
    const { result } = renderHook(() => useReportRegionPages(data, regions, loader));
    await act(async () => { await result.current.loadPage('lines', 2); });
    expect(result.current.pages.lines.error).toBe('page failed');
    await act(async () => { finish({ items: [row(0)], total: 201, pageNo: 1 }); });
    expect(result.current.snapshot.regionResults.lines.rows).toHaveLength(0);
    await act(async () => { await result.current.loadPage('lines', 2); });
    expect(result.current.snapshot.regionResults.lines.rows[0].rowIndex).toBe(100);
  });
});
