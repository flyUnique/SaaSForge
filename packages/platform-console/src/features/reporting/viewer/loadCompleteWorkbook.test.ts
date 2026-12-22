import { describe, expect, it, vi } from 'vitest';
import type { ReportRepeatRegionDefinition, ReportWorkbookDocument } from '../../../entities/reporting/definitionTypes';
import type { ReportRepeatRowView, ReportSnapshotView } from '../../../entities/reporting/snapshotTypes';
import { loadCompleteWorkbook } from './loadCompleteWorkbook';

const region = (key: string): ReportRepeatRegionDefinition => ({ regionKey: key, datasetKey: 'data', rowAlias: 'row', itemBand: { startRowIndex: 0, endRowIndex: 0 }, maximumRows: 1000, overflowPolicy: 'SHIFT_DOWN', groupByField: 'group' });
const workbook: ReportWorkbookDocument = { sheets: ['left', 'right'].map(key => ({ sheetKey: key, title: key, cells: [], mergedRanges: [], repeatRegions: [region(key)] })) };
const row = (index: number): ReportRepeatRowView => ({ rowIndex: index, rowKey: { type: 'TEXT', value: String(index) }, sourceValues: { group: { type: 'TEXT', value: 'A' } }, calculatedCells: {} });
function snapshot(): ReportSnapshotView {
  return { id: 'fixed', manifest: { repeatRegionRowCounts: { left: '150', right: '150' } }, cellValues: {}, slotResults: {}, regionResults: Object.fromEntries(['left', 'right'].map(key => [key, { regionKey: key, rowCount: '150', rows: [row(149)], groups: [{ groupValue: { type: 'TEXT', value: 'A' }, rowCount: '150', rows: [], aggregates: { total: { type: 'NUMBER', value: '999' } } }], regionAggregates: {} }])) } as unknown as ReportSnapshotView;
}
const page = (pageNo: number) => ({ items: Array.from({ length: pageNo === 1 ? 100 : 50 }, (_, i) => row((pageNo - 1) * 100 + i)), total: '150', pageNo, pageSize: 100, totalPages: 2, hasNext: pageNo === 1 });

describe('loadCompleteWorkbook', () => {
  it('loads both sheets from page one, independent of the visible page, preserving full group totals', async () => {
    const loader = vi.fn().mockImplementation(async (_key, pageNo) => page(pageNo));
    const result = await loadCompleteWorkbook(workbook, snapshot(), loader, new AbortController().signal);
    expect(loader.mock.calls).toEqual([['left', 1, 100], ['left', 2, 100], ['right', 1, 100], ['right', 2, 100]]);
    expect(result.regionResults.right.rows).toHaveLength(150);
    expect(result.regionResults.right.groups[0].rows).toHaveLength(150);
    expect(result.regionResults.right.groups[0].aggregates.total).toEqual({ type: 'NUMBER', value: '999' });
  });
  it('reattaches normalized groups from persisted group values without reevaluating source categories', async () => {
    const loader = vi.fn().mockImplementation(async (_key, pageNo) => ({ ...page(pageNo), items: page(pageNo).items.map(item => ({
      ...item, groupValue: { type: 'TEXT', value: 'A' }, sourceValues: { group: { type: 'TEXT', value: 'legacy_alias' } }
    })) }));
    const result = await loadCompleteWorkbook(workbook, snapshot(), loader, new AbortController().signal);
    expect(result.regionResults.right.groups[0].rows).toHaveLength(150);
    expect(result.regionResults.right.groups[0].rows[0].sourceValues.group).toEqual({ type: 'TEXT', value: 'legacy_alias' });
  });
  it('rejects partial pages, changed totals, cancellation and byte budget overflow', async () => {
    for (const response of [{ ...page(1), items: [] }, { ...page(1), total: '151' }]) {
      await expect(loadCompleteWorkbook(workbook, snapshot(), vi.fn().mockResolvedValue(response), new AbortController().signal)).rejects.toThrow('不完整');
    }
    const aborted = new AbortController(); aborted.abort();
    await expect(loadCompleteWorkbook(workbook, snapshot(), vi.fn(), aborted.signal)).rejects.toThrow();
    await expect(loadCompleteWorkbook(workbook, snapshot(), vi.fn(), new AbortController().signal, { maximumBytes: 1 })).rejects.toThrow('PDF');
  });
});
