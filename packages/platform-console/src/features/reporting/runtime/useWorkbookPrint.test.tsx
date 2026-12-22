import { act, cleanup, renderHook } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { ReportWorkbookViewDefinition } from '../../../entities/reporting/definitionTypes';
import type { ReportSnapshotView } from '../../../entities/reporting/snapshotTypes';
import type { ReportRuntimeGateway } from './ReportRuntimeGateway';
import { useWorkbookPrint } from './useWorkbookPrint';

const definition = { title: 'Report', resultSlots: [], workbook: { sheets: ['a', 'b'].map(key => ({ sheetKey: key, title: key, cells: [], mergedRanges: [], repeatRegions: [{ regionKey: key, datasetKey: 'data', rowAlias: 'row', maximumRows: 1000, overflowPolicy: 'SHIFT_DOWN', itemBand: { startRowIndex: 0, endRowIndex: 0 } }] })) } } as ReportWorkbookViewDefinition;
const snapshot = { id: '1', reportVersionId: '2', executionId: '3', manifest: { executedAt: 'now', repeatRegionRowCounts: { a: '150', b: '150' } }, cellValues: {}, regionResults: Object.fromEntries(['a', 'b'].map(key => [key, { regionKey: key, rowCount: '150', rows: [], groups: [], regionAggregates: {} }])) } as unknown as ReportSnapshotView;
const page = (pageNo: number) => ({ items: Array.from({ length: pageNo === 1 ? 100 : 50 }, (_, i) => ({ rowIndex: (pageNo - 1) * 100 + i, rowKey: { type: 'TEXT', value: String(i) }, sourceValues: {}, calculatedCells: {} })), pageNo, pageSize: 100, total: '150' });
function gateway(loader = vi.fn().mockImplementation(async (_id, _key, pageNo) => page(pageNo))): ReportRuntimeGateway {
  return { getSnapshot: vi.fn().mockResolvedValue(snapshot), getSnapshotRegion: loader, getSnapshotSlot: vi.fn() } as unknown as ReportRuntimeGateway;
}
afterEach(() => { cleanup(); vi.restoreAllMocks(); vi.unstubAllGlobals(); });

describe('useWorkbookPrint', () => {
  it('never opens a print document when the second sheet fails', async () => {
    const api = gateway(vi.fn().mockImplementation(async (_id, key, pageNo) => { if (key === 'b') throw new Error('permission revoked'); return page(pageNo); }));
    const { result } = renderHook(() => useWorkbookPrint(definition, snapshot, api, true));
    await act(async () => { await result.current.print(); });
    expect(result.current.error).toBe('permission revoked');
    expect(document.querySelector('iframe[title="完整工作簿打印"]')).toBeNull();
  });
  it('prints all rows from both sheets only after final authorization', async () => {
    vi.stubGlobal('requestAnimationFrame', (callback: FrameRequestCallback) => { callback(0); return 1; });
    const printed = vi.fn();
    const original = document.body.appendChild.bind(document.body);
    vi.spyOn(document.body, 'appendChild').mockImplementation((node) => {
      const result = original(node);
      if (node instanceof HTMLIFrameElement) {
        vi.spyOn(node.contentWindow!, 'print').mockImplementation(printed);
        vi.spyOn(node.contentWindow!, 'focus').mockImplementation(() => undefined);
      }
      return result;
    });
    const api = gateway();
    const { result } = renderHook(() => useWorkbookPrint(definition, snapshot, api, true));
    await act(async () => { await result.current.print(); });
    expect(printed).toHaveBeenCalledOnce();
    expect(api.getSnapshot).toHaveBeenCalledTimes(2);
    const frame = document.querySelector('iframe')!;
    expect(frame.contentDocument!.querySelectorAll('[data-print-sheet]')).toHaveLength(2);
    expect(frame.contentDocument!.querySelectorAll('tbody tr')).toHaveLength(300);
    act(() => result.current.cancel());
    expect(document.querySelector('iframe')).toBeNull();
  });
  it('cancels in-flight page loading before constructing a print surface', async () => {
    let finish!: (value: unknown) => void;
    const api = gateway(vi.fn().mockImplementation(() => new Promise(resolve => { finish = resolve; })));
    const { result } = renderHook(() => useWorkbookPrint(definition, snapshot, api, true));
    let pending!: Promise<void>;
    await act(async () => { pending = result.current.print(); await Promise.resolve(); });
    act(() => result.current.cancel());
    await act(async () => { finish(page(1)); await pending; });
    expect(document.querySelector('iframe')).toBeNull();
    expect(result.current.error).toBeUndefined();
  });
});
