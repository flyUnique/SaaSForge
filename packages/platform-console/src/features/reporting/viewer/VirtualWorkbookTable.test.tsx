import { act, cleanup, fireEvent, render } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { useWorkbookSearch } from './WorkbookSearch';
import { VirtualWorkbookTable } from './VirtualWorkbookTable';
import type { ProjectedCell, ProjectedSheet } from './snapshotWorkbookProjection';

const style: ProjectedCell['style'] = { bold: false, italic: false, horizontalAlignment: 'LEFT', verticalAlignment: 'TOP', border: 'NONE', fill: 'NONE', visible: true };

describe('VirtualWorkbookTable', () => {
  afterEach(() => { cleanup(); vi.restoreAllMocks(); vi.unstubAllGlobals(); });
  it('finds formatted visible values across the virtual window, wraps and skips hidden content', async () => {
    const sheet: ProjectedSheet = {
      sheetKey: 's', title: '汇总', columnWidths: {}, rowHeights: {}, mergedRanges: [], columnCount: 1,
      rows: Array.from({ length: 2000 }, (_, i) => ({
        key: String(i), displayRowIndex: i,
        cells: [{ cellKey: String(i), columnIndex: 0, value: { type: 'NUMBER', value: i === 0 || i > 1997 ? 9000 : 0 },
          style: { ...style, numberFormat: '#,##0.00', visible: i !== 1998 } }]
      }))
    };
    function Searchable() {
      const search = useWorkbookSearch(sheet);
      return <>{search.controls}<VirtualWorkbookTable sheet={sheet} match={search.match}
        renderCell={(cell, rowIndex) => <td key={cell.cellKey}
          data-search-match={search.match?.rowIndex === rowIndex || undefined}>{cell.cellKey}</td>} /></>;
    }
    const view = render(<Searchable />);
    const field = view.getByRole('textbox', { name: '查找当前页单元格' });
    fireEvent.change(field, { target: { value: '9,000.00' } });
    expect(await view.findByText('1 / 2')).toBeVisible();
    fireEvent.keyDown(field, { key: 'Enter' });
    expect(view.container.querySelector('[data-search-match]')).toHaveTextContent('1999');
    expect(view.container.querySelectorAll('tr[data-row-index]').length).toBeLessThan(100);
    fireEvent.click(view.getByRole('button', { name: '下一个匹配' }));
    expect(view.container.querySelector('[data-search-match]')).toHaveTextContent('0');
    fireEvent.keyDown(field, { key: 'Enter', shiftKey: true });
    expect(view.container.querySelector('[data-search-match]')).toHaveTextContent('1999');
    fireEvent.keyDown(field, { key: 'Escape' });
    expect(field).toHaveValue('');
    expect(view.container.querySelector('[data-search-match]')).toBeNull();
  });

  it('bounds DOM rows and makes the final row reachable by scrolling', () => {
    const sheet: ProjectedSheet = { sheetKey: 's', title: 'Sheet', columnWidths: {}, rowHeights: {}, mergedRanges: [], columnCount: 1,
      rows: Array.from({ length: 2000 }, (_, i) => ({ key: String(i), displayRowIndex: i, cells: [] })) };
    const view = render(<VirtualWorkbookTable sheet={sheet} renderCell={() => null} />);
    expect(view.getByRole('region', { name: 'Sheet 工作簿' })).toHaveAttribute('tabindex', '0');
    expect(view.container.querySelectorAll('tr[data-row-index]').length).toBeLessThan(100);
    fireEvent.scroll(view.getByTestId('spreadsheet-viewer-grid'), { target: { scrollTop: 100000 } });
    expect(view.container.querySelector('tr[data-row-index="1999"]')).not.toBeNull();
  });

  it('clips very tall vertical merges while preserving their content and resetting a changed page', () => {
    const sheet: ProjectedSheet = { sheetKey: 's', title: 'Sheet', columnWidths: {}, rowHeights: {}, columnCount: 1,
      mergedRanges: [{ startRowIndex: 0, endRowIndex: 1999, startColumnIndex: 0, endColumnIndex: 0 }],
      rows: Array.from({ length: 2000 }, (_, i) => ({ key: String(i), displayRowIndex: i,
        cells: i === 0 ? [{ cellKey: 'anchor', columnIndex: 0, value: { type: 'TEXT', value: 'Merged title' }, style, rowSpan: 2000 }] : [] })) };
    const renderCell = (cell: typeof sheet.rows[number]['cells'][number]) => <td key={cell.cellKey} rowSpan={cell.rowSpan}>{cell.value?.type === 'TEXT' ? cell.value.value : ''}</td>;
    const merges = sheet.mergedRanges;
    const readMerges = vi.fn(() => merges);
    Object.defineProperty(sheet, 'mergedRanges', { get: readMerges, enumerable: true });
    const view = render(<VirtualWorkbookTable sheet={sheet} renderCell={renderCell} />);
    const readsOnMount = readMerges.mock.calls.length;
    const viewport = view.getByTestId('spreadsheet-viewer-grid');
    for (const scrollTop of [0, 32000, 100000]) {
      fireEvent.scroll(viewport, { target: { scrollTop } });
      const count = view.container.querySelectorAll('tr[data-row-index]').length;
      expect(count).toBeLessThan(100);
      expect(view.getByText('Merged title').getAttribute('rowspan')).toBe(String(count));
    }
    expect(view.container.querySelector('tr[data-row-index="1999"]')).not.toBeNull();
    expect(readMerges).toHaveBeenCalledTimes(readsOnMount);
    view.rerender(<VirtualWorkbookTable sheet={{ ...sheet, rows: sheet.rows.slice(0, 220) }} renderCell={renderCell} />);
    expect(viewport.scrollTop).toBe(0);
  });

  it('uses measured populated row heights instead of assuming the configured minimum fits cell content', () => {
    vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockImplementation(function (this: HTMLElement) {
      return { height: this.matches('tr[data-row-index]') ? 64 : 0 } as DOMRect;
    });
    const sheet: ProjectedSheet = { sheetKey: 's', title: 'Sheet', columnWidths: {}, rowHeights: {}, mergedRanges: [], columnCount: 1,
      rows: Array.from({ length: 2000 }, (_, i) => ({ key: String(i), displayRowIndex: i, height: 20,
        cells: [{ cellKey: String(i), columnIndex: 0, value: { type: 'TEXT', value: 'Populated row' }, style }] })) };
    const view = render(<VirtualWorkbookTable sheet={sheet} renderCell={(cell) => <td key={cell.cellKey}>{cell.value?.type === 'TEXT' ? cell.value.value : ''}</td>} />);
    fireEvent.scroll(view.getByTestId('spreadsheet-viewer-grid'), { target: { scrollTop: 640 } });
    expect(view.container.querySelector('tr[data-row-index]')?.getAttribute('data-row-index')).toBe('2');
    expect(view.container.querySelector('.spreadsheet-viewer-virtual-spacer td')).toHaveStyle({ height: '128px' });
    const lastRow = view.container.querySelectorAll('tr[data-row-index]').item(view.container.querySelectorAll('tr[data-row-index]').length - 1);
    expect(view.container.querySelector('tbody > tr:last-child td')).toHaveStyle({ height: `${(1999 - Number(lastRow.getAttribute('data-row-index'))) * 64}px` });
  });

  it('invalidates off-screen geometry when the host changes the shared row styling', () => {
    let height = 64;
    let notifyResize = () => {};
    vi.stubGlobal('ResizeObserver', class {
      constructor(callback: () => void) { notifyResize = callback; }
      observe() {}
      disconnect() {}
    });
    vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockImplementation(function (this: HTMLElement) {
      return { height: this.matches('tr[data-row-index]') ? height : 0 } as DOMRect;
    });
    const sheet: ProjectedSheet = { sheetKey: 's', title: 'Sheet', columnWidths: {}, rowHeights: {}, mergedRanges: [], columnCount: 1,
      rows: Array.from({ length: 2000 }, (_, i) => ({ key: String(i), displayRowIndex: i, cells: [{ cellKey: String(i), columnIndex: 0, value: { type: 'TEXT', value: String(i) }, style }] })) };
    const view = render(<VirtualWorkbookTable sheet={sheet} renderCell={(cell) => <td key={cell.cellKey}>Row</td>} />);
    fireEvent.scroll(view.getByTestId('spreadsheet-viewer-grid'), { target: { scrollTop: 640 } });
    act(() => { height = 36; notifyResize(); });
    const first = view.container.querySelector('tr[data-row-index]')!;
    expect(view.container.querySelector('.spreadsheet-viewer-virtual-spacer td')).toHaveStyle({ height: `${Number(first.getAttribute('data-row-index')) * 36}px` });
    const rows = view.container.querySelectorAll('tr[data-row-index]');
    expect(view.container.querySelector('tbody > tr:last-child td')).toHaveStyle({ height: `${(1999 - Number(rows.item(rows.length - 1).getAttribute('data-row-index'))) * 36}px` });
  });
});
