import { useLayoutEffect, useRef, type KeyboardEvent, type MouseEvent, type PointerEvent } from 'react';

function pageControl(target: EventTarget, table: HTMLElement) {
  if (!(target instanceof Element)) return;
  const control = target.closest('.ant-pagination > li');
  if (!control || control.closest('.responsive-table') !== table) return;
  if (control.matches('.ant-pagination-item-active, .ant-pagination-disabled, [aria-disabled="true"]')) return;
  if (control.matches('.ant-pagination-item, .ant-pagination-prev, .ant-pagination-next, .ant-pagination-jump-next, .ant-pagination-jump-prev')) {
    return control;
  }
}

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

/** Some server-paged lists remove the pager while changing queries. Restore only lost keyboard focus. */
export function useTablePaging(current: number | undefined, pageSize: number | undefined, loading: boolean) {
  const pending = useRef<{ table: HTMLElement; control: HTMLElement; from: number }>();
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
    if (!current || event.key !== 'Enter' || !(event.target instanceof HTMLElement)) return;
    const jump = event.target.matches('.ant-pagination-options-quick-jumper input') &&
      event.target.closest('.responsive-table') === event.currentTarget;
    if (jump || pageControl(event.target, event.currentTarget)) {
      pending.current = { table: event.currentTarget, control: event.target, from: current };
    }
  }

  useLayoutEffect(() => {
    if (!pending.current) return;
    const { table, control, from } = pending.current;
    const doc = table.ownerDocument;
    if (!table.isConnected || table.closest('[hidden], [inert], [aria-hidden="true"]')) {
      pending.current = undefined;
      return;
    }
    if (loading) {
      // Keep focus inside the list while the pager is absent, before a drawer restores its heading.
      if (!control.isConnected && doc.activeElement === doc.body) table.focus({ preventScroll: true });
      return;
    }
    pending.current = undefined;
    if (!current || current === from || (doc.activeElement !== doc.body && doc.activeElement !== table)) return;
    table.querySelector<HTMLElement>('.ant-table-pagination .ant-pagination-item-active')?.focus();
  }, [current, loading]);

  return { onClick: revealPageStart, onKeyDownCapture, onPointerDownCapture };
}
