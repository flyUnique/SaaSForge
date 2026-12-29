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

const sizeInput = '.ant-pagination-options-size-changer input';

function pagerTarget(container: HTMLElement, resizing: boolean) {
  const selector = container.matches('.responsive-table') ? '.ant-table-pagination' : ':scope > .ant-pagination';
  const pager = container.querySelector(selector);
  const size = resizing && pager?.querySelector<HTMLElement>(sizeInput);
  return size || pager?.querySelector<HTMLElement>('.ant-pagination-item-active, .ant-pagination-simple-pager input');
}

function revealPageControl(container: HTMLElement, control: HTMLElement, resizing: boolean) {
  if (!container.isConnected || container.closest('[hidden], [inert], [aria-hidden="true"]')) return;
  const doc = container.ownerDocument;
  const active = doc.activeElement;
  if (active !== control && active !== doc.body && active !== container) return;
  // Returning from a short final page can move a still-focused page number below a drawer footer.
  const target = active === control && !control.matches('[aria-disabled="true"], :disabled')
    ? control : pagerTarget(container, resizing);
  if (!target) return;
  if (target !== active) target.focus({ preventScroll: true });
  // The transparent search input is shorter than the visible selector and its focus ring.
  const frame = target.closest<HTMLElement>('.ant-pagination-options') ?? target;
  if (doc.activeElement === target) frame.scrollIntoView?.({ block: 'nearest', inline: 'nearest' });
}

/** Ant removes tabIndex from the previous/next control when it reaches a boundary.
 * A server-paged list may also remove the entire pager. Keep keyboard paging in view unless focus moved elsewhere. */
export function usePaginationFocus(current: number | undefined, loading: boolean, pageSize?: number) {
  const pending = useRef<{ container: HTMLElement; control: HTMLElement; from: number; resizing: boolean }>();

  function onKeyDownCapture(event: KeyboardEvent<HTMLDivElement>) {
    pending.current = undefined;
    const view = event.currentTarget.ownerDocument.defaultView;
    if (event.key !== 'Enter' || !view || !(event.target instanceof view.HTMLElement)) return;
    const { currentTarget: container, target: control } = event;
    if (!ownsPager(container, control)) return;
    const resizing = control.matches(sizeInput) && control.getAttribute('aria-expanded') === 'true';
    const step = pageControl(control, container);
    if (!resizing && !control.matches('.ant-pagination-options-quick-jumper input') && !step) return;
    // rc-pagination already changes page on keydown. Its Enter must not also
    // activate a newly focused retry button when the request fails immediately.
    if (step) event.preventDefault();
    const from = resizing ? pageSize : current;
    if (from) {
      pending.current = { container, control, from, resizing };
      return;
    }
    // A client-paged Ant table updates its own rows without rerendering the wrapper.
    const before = pagerTarget(container, resizing);
    view.requestAnimationFrame(() => {
      if (resizing || pagerTarget(container, false) !== before) revealPageControl(container, control, resizing);
    });
  }

  useLayoutEffect(() => {
    const request = pending.current;
    if (!request) return;
    const { container, control, from, resizing } = request;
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
    const next = resizing ? pageSize : current;
    if (next && next !== from) revealPageControl(container, control, resizing);
  }, [current, pageSize, loading]);

  return onKeyDownCapture;
}
