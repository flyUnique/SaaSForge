import { useLayoutEffect, useRef, type KeyboardEvent, type MouseEvent, type PointerEvent } from 'react';
import { pageControl, usePaginationFocus } from '../../hooks/usePaginationFocus';

// Ant resets its internal scroller, but a long card list scrolls the surrounding page.
function revealPageStart(event: MouseEvent<HTMLDivElement>) {
  if (!event.detail || event.defaultPrevented || !pageControl(event.target, event.currentTarget)) return;
  scrollToPageStart(event.currentTarget);
}

function scrollToPageStart(table: HTMLElement, sizePicker?: Element) {
  if (!table.isConnected || table.closest('[hidden], [inert], [aria-hidden="true"]')) return;
  const doc = table.ownerDocument;
  const active = doc.activeElement;
  if (sizePicker && active !== sizePicker && active !== doc.body && active !== table) return;
  const panel = table.closest('.ant-drawer-body, .ant-modal-body');
  if (table.getBoundingClientRect().top < (panel?.getBoundingClientRect().top ?? 0)) {
    // WebKit can scroll straight back to the focused size picker when the longer page finishes layout.
    if (sizePicker) {
      const region = table.closest<HTMLElement>('.data-table-shell[role="region"][tabindex]');
      (region ?? table).focus({ preventScroll: true });
    }
    table.scrollIntoView?.({ block: 'start', inline: 'nearest' });
  }
}

export function useTablePaging(current: number | undefined, pageSize: number | undefined, loading: boolean) {
  const capturePageKey = usePaginationFocus(current, loading);
  const resizing = useRef<{ table: HTMLElement; control: Element; size: number }>();

  // Ant portals the option list. Pointer events still bubble through the owning table.
  function onPointerDownCapture(event: PointerEvent<HTMLDivElement>) {
    const table = event.currentTarget;
    const active = table.ownerDocument.activeElement;
    const option = event.target instanceof Element && event.target.closest('.ant-select-item-option');
    resizing.current = pageSize && option && !option.matches('.ant-select-item-option-selected, .ant-select-item-option-disabled')
      && active?.closest('.ant-pagination-options')?.closest('.responsive-table') === table
      ? { table, control: active, size: pageSize } : undefined;
  }

  useLayoutEffect(() => {
    const request = resizing.current;
    if (request && pageSize && request.size !== pageSize && !loading) {
      resizing.current = undefined;
      scrollToPageStart(request.table, request.control);
    }
  }, [pageSize, loading]);

  function onKeyDownCapture(event: KeyboardEvent<HTMLDivElement>) {
    resizing.current = undefined;
    capturePageKey(event);
  }

  return { onClick: revealPageStart, onKeyDownCapture, onPointerDownCapture };
}
