import type { MouseEvent } from 'react';

export type OverlayFocusReturnTarget = () => HTMLElement | null | undefined;

/** Keep WebKit from moving focus to the parent overlay between a primary press and its click. */
export function focusOverlayButtonOnMouseDown(event: MouseEvent<HTMLElement>) {
  if (event.defaultPrevented || event.button !== 0 || !(event.target instanceof Element)) return;
  const button = event.target.closest<HTMLButtonElement>('button:not(:disabled)');
  if (!button || !event.currentTarget.contains(button)) return;
  event.preventDefault();
  button.focus({ preventScroll: true });
}

/** Restore an overlay's opener only while it is still available to the user. */
export function restoreOverlayFocus(
  target: OverlayFocusReturnTarget | undefined
) {
  const element = target?.();
  if (
    element?.isConnected &&
    !element.matches(':disabled') &&
    !element.closest('[inert]')
  ) {
    if (element.ownerDocument.activeElement !== element) element.focus({ preventScroll: true });
    // Inserting a row behind an open drawer can move its opener out of view.
    const view = element.ownerDocument.defaultView;
    if (view && element.ownerDocument.activeElement === element) {
      const bounds = element.getBoundingClientRect();
      if (bounds.top < 0 || bounds.bottom > view.innerHeight || bounds.left < 0 || bounds.right > view.innerWidth) {
        // Aligning an opener above the viewport to the very top can hide it behind a sticky header.
        // Centering a long list after removing a row can leave its heading several screens above focus.
        const block = bounds.height > view.innerHeight ? 'start' : bounds.top < 0 ? 'center' : 'nearest';
        element.scrollIntoView?.({ block, inline: 'nearest' });
      }
    }
  }
}

/** A disabled action can leave focus on the drawer title. Do not take it back if the user continued editing. */
export function focusDrawerResult(target: HTMLElement | null, trigger?: HTMLElement) {
  if (!target?.isConnected || target.closest('[hidden], [inert], [aria-hidden="true"]')) return;
  const doc = target.ownerDocument;
  const active = doc.activeElement;
  const drawer = target.closest('[role="dialog"]');
  if (active === trigger || active === doc.body || (drawer && (active === drawer.querySelector('[role="heading"][tabindex="-1"]')
      || (active?.matches(':disabled') && drawer.contains(active))))) {
    target.focus();
  }
}

/** Ant Design can attach the portal after the first commit. Focus before the next keyboard event. */
export function focusDialogButton(node: HTMLElement | null) {
  if (node) queueMicrotask(() => restoreOverlayFocus(() => node.closest('button')));
}
