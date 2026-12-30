import { PushpinFilled, PushpinOutlined } from '@ant-design/icons';
import { Button, Tooltip, type InputRef } from 'antd';
import { useLayoutEffect, useRef, useState, type RefObject } from 'react';

import type { ProjectedSheet } from './snapshotWorkbookProjection';

export function useWorkbookPin(sheet: ProjectedSheet | undefined, sheetId: string, search: RefObject<InputRef>) {
  const toggle = useRef<HTMLButtonElement>(null);
  const viewport = useRef<HTMLDivElement>(null);
  const [width, setWidth] = useState(0);
  const measuredWidth = useRef(0);
  const [choice, setChoice] = useState<{ sheetId: string; pinned: boolean }>();

  useLayoutEffect(() => {
    const grid = viewport.current;
    // A page can be projected again while React commits a pending region or slot request.
    // Avoid scheduling a synchronous layout update when the geometry hasn't changed.
    const updateWidth = (next: number) => {
      if (measuredWidth.current === next) return;
      if (!next && toggle.current === document.activeElement) search.current?.focus({ preventScroll: true });
      measuredWidth.current = next;
      setWidth(next);
    };
    // A merged heading must move as a whole. A pinned key must leave room to read the next column.
    if (!grid || !sheet || sheet.columnCount < 2
      || sheet.mergedRanges.some(range => range.startColumnIndex === 0 && range.endColumnIndex > 0)
      || !sheet.rows.some(row => {
        const first = row.cells[0];
        return first?.columnIndex === 0 && first.style.visible && first.value && first.value.type !== 'NULL';
      })) {
      updateWidth(0);
      return;
    }
    const measure = () => {
      const available = grid.clientWidth;
      if (grid.scrollWidth <= available) return updateWidth(0);
      // WebKit may give <col> an empty rect. Skip virtual spacer rows when measuring the key.
      const first = grid.querySelector('col')?.getBoundingClientRect().width
        || grid.querySelector('tr[data-row-index] > td:first-child')?.getBoundingClientRect().width || 0;
      updateWidth(first <= available / 2 ? first : 0);
    };
    measure();
    const observer = typeof ResizeObserver === 'undefined' ? undefined : new ResizeObserver(measure);
    observer?.observe(grid);
    window.addEventListener('resize', measure);
    return () => { observer?.disconnect(); window.removeEventListener('resize', measure); };
  }, [sheet, search]);

  const pinned = choice?.sheetId === sheetId ? choice.pinned : sheet?.freeze?.xSplit === 1;
  const active = width > 0 && pinned;
  const control = width > 0 && sheet && <Tooltip title={active ? '取消固定首列' : '横向滚动时保留首列'}>
    <Button ref={toggle} aria-label="固定首列" aria-pressed={active} icon={active ? <PushpinFilled /> : <PushpinOutlined />}
      onClick={() => setChoice({ sheetId, pinned: !active })}>固定首列</Button>
  </Tooltip>;
  return { viewport, width: active ? width : 0, control };
}
