import type { MouseEvent } from 'react';

export type OverlayFocusReturnTarget = () => HTMLElement | null | undefined;
export const collapsedCardDisclosure = '.record-card__more[aria-expanded="false"]';

/** Keep WebKit from moving focus to the parent overlay between a primary press and its click. */
export function focusOverlayButtonOnMouseDown(event: MouseEvent<HTMLElement>) {
  if (event.defaultPrevented || event.button !== 0 || !(event.target instanceof Element)) return;
  const button = event.target.closest<HTMLButtonElement>('button:not(:disabled)');
  if (!button || !event.currentTarget.contains(button)) return;
  event.preventDefault();
  button.focus({ preventScroll: true });
}

// Table cells can be rebuilt inside the keyed row. An explicit list scope also
// allows a card list to replace the table, but never match a row by position.
export function captureRowAction(element: HTMLElement, list?: HTMLElement, { allowDisclosure = false } = {}) {
  if (!(element instanceof HTMLButtonElement || element instanceof HTMLAnchorElement)) return;
  const href = element.getAttribute('href');
  if (element instanceof HTMLAnchorElement && !href) return;
  const selector = 'tr[data-row-key], li[data-row-key]';
  const row = element.closest<HTMLElement>(selector);
  if (!row || (list && !list.contains(row))) return;
  const key = row.dataset.rowKey;
  const label = (control: HTMLElement) => (control.getAttribute('aria-label') ?? control.textContent)?.trim();
  const name = label(element);
  if (!name || !key) return;
  const find = (record: HTMLElement, action: string) =>
    Array.from(record.querySelectorAll<HTMLElement>(href ? 'a[href]' : 'button')).filter(control =>
      control.closest(selector) === record && label(control) === action && control.getAttribute('href') === href);
  const original = find(row, name);
  if (original.length !== 1 || original[0] !== element) return;
  return () => {
    let record = row;
    if (!row.isConnected && list?.isConnected) {
      const matches = Array.from(list.querySelectorAll<HTMLElement>(selector)).filter(item => item.dataset.rowKey === key);
      if (matches.length !== 1) return;
      record = matches[0];
    }
    if (!record.isConnected || record.dataset.rowKey !== key) return;
    const action = record.matches('li') ? element.dataset.cardAction ?? name : name;
    const matches = find(record, action);
    // Only a layout change can move a field behind the disclosure. A completed
    // operation can replace its button with the opposite action instead.
    const replacement = allowDisclosure && !matches.length
      ? record.querySelector<HTMLButtonElement>(collapsedCardDisclosure)
      : matches.length === 1 ? matches[0] : undefined;
    if (replacement && !replacement.closest('[hidden], [inert], [aria-hidden="true"], [aria-disabled="true"], :disabled'))
      return replacement;
  };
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
    // Popconfirm mounts off screen before aligning to its trigger. Revealing the
    // temporary position would scroll the list behind the drawer to the top.
    if (element.closest('.ant-popconfirm')) return;
    // Inserting a row behind an open drawer can move its opener out of view.
    const view = element.ownerDocument.defaultView;
    if (view && element.ownerDocument.activeElement === element) {
      const bounds = element.getBoundingClientRect();
      // The parent overlay can clip its body above a fixed footer even inside the window.
      const body = element.closest('.ant-drawer-body, .ant-modal-body')?.getBoundingClientRect();
      const top = Math.max(0, body?.top ?? 0);
      const bottom = Math.min(view.innerHeight, body?.bottom ?? view.innerHeight);
      const left = Math.max(0, body?.left ?? 0);
      const right = Math.min(view.innerWidth, body?.right ?? view.innerWidth);
      if (bounds.top < top || bounds.bottom > bottom || bounds.left < left || bounds.right > right) {
        // Leave room for the focus ring at a sticky header or overlay footer.
        // A list taller than its viewport needs its heading at the top instead.
        const clippedVertically = bounds.top < top || (body && bounds.bottom > bottom);
        const block = bounds.height > bottom - top ? 'start' : clippedVertically ? 'center' : 'nearest';
        element.scrollIntoView?.({ block, inline: 'nearest' });
      }
    }
  }
}

/** Recover from initial overlay focus or a disabled action without interrupting an edit. */
export function focusDrawerResult(target: HTMLElement | null, trigger?: HTMLElement) {
  if (!target?.isConnected || target.closest('[hidden], [inert], [aria-hidden="true"]')) return;
  const doc = target.ownerDocument;
  const active = doc.activeElement;
  const drawer = target.closest('[role="dialog"]');
  // rc-dialog initially focuses the panel wrapping this modal's controls.
  const panelFocused = active?.parentElement === drawer && active.matches('[tabindex="0"]') && active.contains(target);
  if (active === trigger || active === doc.body || panelFocused || (drawer && (
    active === drawer.querySelector('[role="heading"][tabindex="-1"]') ||
    (active?.matches(':disabled') && drawer.contains(active))
  ))) {
    target.focus();
  }
}

/** Ant Design can attach the portal after the first commit. Focus before the next keyboard event. */
export function focusDialogButton(node: HTMLElement | null) {
  if (node) queueMicrotask(() => restoreOverlayFocus(() => node.closest('button')));
}
