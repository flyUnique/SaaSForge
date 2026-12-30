import { useLayoutEffect, useMemo, useRef, useState, type ReactNode, type RefObject } from 'react';
import { scrollTableWithArrows } from '../../../shared/ui/DataTableShell/scrollTableWithArrows';
import type { WorkbookMatch } from './WorkbookSearch';
import type { ProjectedCell, ProjectedSheet } from './snapshotWorkbookProjection';

const DEFAULT_HEIGHT = 36;
const VIEWPORT_HEIGHT = 640;
const OVERSCAN = 8;

/** Windowed screen rows with measured geometry and window-clipped merged cells. */
export function VirtualWorkbookTable({ sheet, match, pin, renderCell }: {
  sheet: ProjectedSheet;
  match?: WorkbookMatch;
  pin?: { viewport: RefObject<HTMLDivElement>; width: number };
  renderCell: (cell: ProjectedCell, rowIndex: number) => ReactNode;
}) {
  const [scrollTop, setScrollTop] = useState(0);
  const [measurements, setMeasurements] = useState<{ sheet: ProjectedSheet; heights: Map<number, number> }>();
  const fallback = useRef<HTMLDivElement>(null);
  const viewport = pin?.viewport ?? fallback;
  const pinnedWidth = pin?.width ?? 0;
  useLayoutEffect(() => {
    if (viewport.current) viewport.current.scrollTop = 0;
    setScrollTop(0);
  }, [sheet, viewport]);
  const offsets = useMemo(() => {
    const estimates = new Map<number, { total: number; count: number }>();
    if (measurements?.sheet === sheet) measurements.heights.forEach((height, index) => {
      const hint = sheet.rows[index].height ?? DEFAULT_HEIGHT;
      const estimate = estimates.get(hint) ?? { total: 0, count: 0 };
      estimate.total += height; estimate.count++;
      estimates.set(hint, estimate);
    });
    const positions = [0];
    sheet.rows.forEach((row, index) => {
      const hint = row.height ?? DEFAULT_HEIGHT;
      const estimate = estimates.get(hint);
      const height = (measurements?.sheet === sheet ? measurements.heights.get(index) : undefined)
        ?? (estimate ? estimate.total / estimate.count : Math.max(DEFAULT_HEIGHT, hint));
      positions.push(positions[positions.length - 1] + height);
    });
    return positions;
  }, [sheet, measurements]);
  const virtual = sheet.rows.length > 200;
  const position = Math.min(scrollTop, Math.max(0, offsets.at(-1)! - VIEWPORT_HEIGHT));
  const start = virtual ? Math.max(0, findRow(offsets, position) - OVERSCAN) : 0;
  const end = virtual ? Math.min(sheet.rows.length, findRow(offsets, position + VIEWPORT_HEIGHT) + OVERSCAN + 1) : sheet.rows.length;
  // Seek once per search action. Ordinary scrolling must not snap back to the match.
  const lastRevealed = useRef<{ match: WorkbookMatch; pinnedWidth: number }>();
  useLayoutEffect(() => {
    const container = viewport.current;
    if (!match) {
      lastRevealed.current = undefined;
      return;
    }
    if (!container || (match === lastRevealed.current?.match && pinnedWidth === lastRevealed.current.pinnedWidth)) return;
    if (match.rowIndex < start || match.rowIndex >= end) {
      const top = Math.max(0, offsets[match.rowIndex] - VIEWPORT_HEIGHT / 3);
      container.scrollTop = top;
      setScrollTop(top);
      return;
    }
    const cell = container.querySelector<HTMLElement>('[data-search-match]');
    cell?.scrollIntoView?.({ block: 'nearest', inline: 'nearest' });
    lastRevealed.current = { match, pinnedWidth };
  }, [match, offsets, start, end, viewport, pinnedWidth]);

  // Keep a visible match readable when the grid narrows. A manual scroll
  // away from the match must not cause the viewport or the page to jump.
  useLayoutEffect(() => {
    const grid = viewport.current;
    if (!grid || !match) return;
    let previousWidth = grid.clientWidth;
    const keepVisible = () => {
      const before = previousWidth;
      previousWidth = grid.clientWidth;
      if (!previousWidth || previousWidth >= before) return;
      const cell = grid.querySelector<HTMLElement>('[data-search-match]:not([data-pinned])');
      if (!cell) return;
      const left = grid.getBoundingClientRect().left + grid.clientLeft;
      const bounds = cell.getBoundingClientRect();
      const right = bounds.right - left;
      if (right > before + 1 || right <= previousWidth) return;
      const room = bounds.left - left - pinnedWidth;
      if (room > 0) grid.scrollLeft += Math.min(right - previousWidth, room);
    };
    if (typeof ResizeObserver === 'undefined') {
      window.addEventListener('resize', keepVisible);
      return () => window.removeEventListener('resize', keepVisible);
    }
    const observer = new ResizeObserver(keepVisible);
    observer.observe(grid);
    return () => observer.disconnect();
  }, [match, viewport, pinnedWidth]);

  const verticalMerges = useMemo(() => {
    if (!virtual) return [];
    const ranges = sheet.mergedRanges.filter(range => range.startRowIndex !== range.endRowIndex);
    if (!ranges.length) return [];
    const indices = new Map(sheet.rows.map((row, index) => [row.displayRowIndex, index]));
    return ranges.flatMap(merge => {
      const anchorIndex = indices.get(merge.startRowIndex);
      if (anchorIndex === undefined) return [];
      const anchor = sheet.rows[anchorIndex].cells.find(cell => cell.columnIndex === merge.startColumnIndex);
      return anchor ? [{ merge, anchorIndex, anchor }] : [];
    });
  }, [sheet, virtual]);
  const visibleRows = useMemo(() => {
    const rows = sheet.rows.slice(start, end).map((row) => ({ ...row, cells: [...row.cells] }));
    if (!virtual || rows.length === 0) return rows;
    for (const { merge, anchorIndex, anchor } of verticalMerges) {
      if (anchorIndex >= end || merge.endRowIndex < rows[0].displayRowIndex) continue;
      const first = Math.max(anchorIndex, start) - start;
      const rowSpan = rows.slice(first).filter((row) => row.displayRowIndex <= merge.endRowIndex).length;
      // Recreate an off-screen anchor in the first visible row; never mount its full span.
      rows[first].cells = rows[first].cells.filter((cell) => cell.columnIndex !== anchor.columnIndex);
      rows[first].cells.push({ ...anchor, rowSpan });
      rows[first].cells.sort((left, right) => left.columnIndex - right.columnIndex);
    }
    return rows;
  }, [sheet, start, end, virtual, verticalMerges]);
  useLayoutEffect(() => {
    const rows = Array.from(viewport.current?.querySelectorAll<HTMLTableRowElement>('tr[data-row-index]') ?? []);
    const measure = () => {
      const values = rows.map((row) => [Number(row.getAttribute('aria-rowindex')) - 1, row.getBoundingClientRect().height] as const)
        .filter(([, height]) => height > 0);
      if (values.length === 0) return;
      setMeasurements((previous) => {
        const heights = new Map(previous?.sheet === sheet ? previous.heights : []);
        let changed = previous?.sheet !== sheet;
        const resizedHints = new Set(values.filter(([index, height]) => heights.has(index)
          && Math.abs(heights.get(index)! - height) > 0.5).map(([index]) => sheet.rows[index].height ?? DEFAULT_HEIGHT));
        // Host fonts/CSS can change every row. Do not retain old off-screen measurements
        // for the resized row class while estimating unseen rows from the new geometry.
        if (resizedHints.size > 0) {
          const mounted = new Set(values.map(([index]) => index));
          for (const index of heights.keys()) {
            if (!mounted.has(index) && resizedHints.has(sheet.rows[index].height ?? DEFAULT_HEIGHT)) heights.delete(index);
          }
        }
        for (const [index, height] of values) {
          if (Math.abs((heights.get(index) ?? 0) - height) > 0.5) { heights.set(index, height); changed = true; }
        }
        return changed ? { sheet, heights } : previous;
      });
    };
    measure();
    if (typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver(measure);
    rows.forEach((row) => observer.observe(row));
    return () => observer.disconnect();
  }, [sheet, start, end, viewport]);
  const width = Array.from({ length: sheet.columnCount }, (_, index) => sheet.columnWidths[index] ?? 128).reduce((sum, value) => sum + value, 0);
  return <div ref={viewport} className="spreadsheet-viewer-grid" data-testid="spreadsheet-viewer-grid" role="region" tabIndex={0} aria-label={`${sheet.title} 工作簿`}
    onKeyDown={scrollTableWithArrows} onScroll={(event) => setScrollTop(event.currentTarget.scrollTop)} style={{
    ...(virtual ? { maxHeight: VIEWPORT_HEIGHT, overflow: 'auto' } : {}),
    scrollPaddingInlineStart: pinnedWidth || undefined
  }}>
    <table style={{ minWidth: width }} aria-rowcount={sheet.rows.length}>
      <colgroup>{Array.from({ length: sheet.columnCount }, (_, index) => <col key={index} data-column-index={index} style={{ width: sheet.columnWidths[index] ?? 128 }} />)}</colgroup>
      <tbody>
        {start > 0 && <tr className="spreadsheet-viewer-virtual-spacer" aria-hidden="true"><td colSpan={sheet.columnCount} style={{ height: offsets[start], padding: 0, border: 0 }} /></tr>}
        {visibleRows.map((row, index) => <tr key={row.key} data-row-index={row.displayRowIndex} aria-rowindex={start + index + 1} style={{ height: row.height ?? DEFAULT_HEIGHT }}>{row.cells.map(cell => renderCell(cell, start + index))}</tr>)}
        {end < sheet.rows.length && <tr className="spreadsheet-viewer-virtual-spacer" aria-hidden="true"><td colSpan={sheet.columnCount} style={{ height: offsets.at(-1)! - offsets[end], padding: 0, border: 0 }} /></tr>}
      </tbody>
    </table>
  </div>;
}

function findRow(offsets: number[], position: number): number {
  let low = 0; let high = offsets.length - 1;
  while (low < high) { const middle = Math.floor((low + high + 1) / 2); if (offsets[middle] <= position) low = middle; else high = middle - 1; }
  return Math.min(low, Math.max(0, offsets.length - 2));
}
