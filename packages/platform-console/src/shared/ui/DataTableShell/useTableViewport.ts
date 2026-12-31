import { useLayoutEffect, useState, type KeyboardEvent } from 'react';
import { useNarrowContainer } from '../../hooks/useNarrowContainer';
import { useResponsiveListFocus } from '../../hooks/useResponsiveListFocus';
import { scrollTableWithArrows } from './scrollTableWithArrows';
import './DataTableShell.css';

const scrollTarget = '.ant-table-content, .ant-table-body';

function scrollWithArrows(event: KeyboardEvent<HTMLDivElement>) {
  const viewport = event.target;
  if (!(viewport instanceof HTMLElement) || !viewport.matches(scrollTarget) || viewport.tabIndex !== 0) return;
  scrollTableWithArrows(event, viewport);
}

/** Ant renders the actual scrolling element inside Table. Keep one tab stop only while it overflows. */
export function useTableViewport({ loading, scrollX = 'max-content', scrollY, disabled, disableWhenNarrow, expandedColumns, breakpoint, fullWidth }: {
  loading: boolean;
  scrollX?: string | number | true;
  scrollY?: string | number;
  disabled?: boolean;
  disableWhenNarrow?: boolean;
  expandedColumns?: boolean;
  breakpoint?: number;
  fullWidth?: number;
}) {
  // A column swap unmounts its child drawers. Measure again as soon as the last one closes.
  const [rowDrawers, setRowDrawers] = useState(0);
  const { ref, narrow, constrained, element } = useNarrowContainer(breakpoint, fullWidth, rowDrawers > 0);
  const rowFocus = useResponsiveListFocus(narrow, constrained);
  // Ant can replace its inner viewport when columns expand without an outer resize.
  useLayoutEffect(() => {
    if (!element || !scrollX || disabled || (disableWhenNarrow && narrow)) return;
    const viewport = element.querySelector<HTMLElement>(scrollTarget);
    if (!viewport) return;
    const clear = () => {
      viewport.removeAttribute('tabindex');
      viewport.removeAttribute('role');
      viewport.removeAttribute('aria-label');
    };
    const measure = () => {
      if (viewport.scrollWidth > viewport.clientWidth || (narrow && !viewport.clientWidth)) {
        viewport.tabIndex = 0;
        viewport.setAttribute('role', 'group');
        viewport.setAttribute('aria-label', '使用左右方向键横向滚动表格');
      } else clear();
    };
    measure();
    const observer = typeof ResizeObserver === 'undefined' ? undefined : new ResizeObserver(measure);
    observer?.observe(viewport);
    const table = viewport.querySelector('table');
    if (table) observer?.observe(table);
    return () => {
      observer?.disconnect();
      clear();
    };
  }, [element, disabled, disableWhenNarrow, narrow, constrained, expandedColumns, loading, scrollX, scrollY]);

  return { narrow, constrained, setRowDrawers, viewportProps: { ref, ...rowFocus, onKeyDown: scrollWithArrows, 'data-table-viewport': '' } };
}
