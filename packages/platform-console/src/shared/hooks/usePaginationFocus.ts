import { useLayoutEffect, useRef, type KeyboardEvent } from 'react';

function ownsPager(container: HTMLElement, control: Element) {
  const pager = control.closest('.ant-pagination');
  return pager?.parentElement === container || pager?.closest('.responsive-table') === container;
}

export function pageControl(target: EventTarget, container: HTMLElement) {
  const view = container.ownerDocument.defaultView;
  if (!view || !(target instanceof view.Element)) return;
  const control = target.closest('.ant-pagination > li');
  if (!control || !ownsPager(container, control)) return;
  if (control.matches('.ant-pagination-item-active, .ant-pagination-disabled, [aria-disabled="true"]')) return;
  if (control.matches('.ant-pagination-item, .ant-pagination-prev, .ant-pagination-next, .ant-pagination-jump-next, .ant-pagination-jump-prev')) {
    return control;
  }
}

/** Ant removes tabIndex from the previous/next control when it reaches a boundary.
 * A server-paged list may also remove the entire pager. Restore only lost keyboard focus. */
export function usePaginationFocus(current: number | undefined, loading: boolean) {
  const pending = useRef<{ container: HTMLElement; control: HTMLElement; from: number }>();

  function onKeyDownCapture(event: KeyboardEvent<HTMLDivElement>) {
    const view = event.currentTarget.ownerDocument.defaultView;
    if (!current || event.key !== 'Enter' || !view || !(event.target instanceof view.HTMLElement)) return;
    const jump = event.target.matches('.ant-pagination-options-quick-jumper input') &&
      ownsPager(event.currentTarget, event.target);
    if (jump || pageControl(event.target, event.currentTarget)) {
      pending.current = { container: event.currentTarget, control: event.target, from: current };
    }
  }

  useLayoutEffect(() => {
    if (!pending.current) return;
    const { container, control, from } = pending.current;
    const doc = container.ownerDocument;
    if (!container.isConnected || container.closest('[hidden], [inert], [aria-hidden="true"]')) {
      pending.current = undefined;
      return;
    }
    if (loading) {
      // Keep focus inside the list while the pager is absent, before a drawer restores its heading.
      if (!control.isConnected && doc.activeElement === doc.body) container.focus({ preventScroll: true });
      return;
    }
    pending.current = undefined;
    if (!current || current === from) return;
    const active = doc.activeElement;
    const disabled = active === control && control.matches('[aria-disabled="true"]');
    if (active !== doc.body && active !== container && !disabled) return;
    const selector = container.matches('.responsive-table') ? '.ant-table-pagination' : ':scope > .ant-pagination';
    const pager = container.querySelector(selector);
    pager?.querySelector<HTMLElement>('.ant-pagination-item-active, .ant-pagination-simple-pager input')?.focus();
  }, [current, loading]);

  return onKeyDownCapture;
}
