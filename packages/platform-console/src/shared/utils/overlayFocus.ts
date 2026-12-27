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
    element.focus({ preventScroll: true });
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
