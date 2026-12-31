import { useEffect, useRef } from 'react';
import { getAuthSessionVersion } from '../api/authSessionStorage';
import { captureRowAction, restoreOverlayFocus, type OverlayFocusReturnTarget } from '../utils/overlayFocus';

// The initiating control can be replaced when the parent list is reconciled.
// Restore a surviving control only in the same session, without stealing focus.
export function captureOverlayOpener(trigger?: HTMLElement | null, fallback?: OverlayFocusReturnTarget) {
  if (typeof document === 'undefined') return;
  const element = trigger ?? document.activeElement;
  if (!(element instanceof HTMLElement) || element === document.body) return;
  const doc = element.ownerDocument;
  const session = getAuthSessionVersion();
  const parent = element.closest('[role="dialog"]');
  const results = !fallback && !parent ? element.closest<HTMLElement>('.data-table-shell[role="region"][tabindex]') : null;
  const list = element.closest<HTMLElement>('.responsive-table');
  const rowAction = list || results ? captureRowAction(element, list ?? undefined) : undefined;
  return (cancelled: () => boolean = () => false) => {
    // DetailDrawer temporarily focuses its title when a busy action disappears.
    // An explicit replacement can then take over, unless the user moved to another control.
    // An inert button can still be active until the browser blurs the outgoing
    // panel. A refreshed list may already have replaced the original opener.
    const needsFocus = () => doc.activeElement === doc.body ||
      Boolean(doc.activeElement?.closest('.console-detail-drawer:not(.ant-drawer-open) [inert]')) ||
      (doc.activeElement === element && element.matches(':disabled')) ||
      (fallback && parent && (!element.isConnected || element.matches(':disabled')) &&
        doc.activeElement === parent.querySelector('[role="heading"][tabindex="-1"]'));
    const restore = () => {
      if (cancelled() || session !== getAuthSessionVersion()) return;
      // Modal focus restoration can precede afterClose without scrolling a reordered row into view.
      if (doc.activeElement !== element && !needsFocus()) return;
      restoreOverlayFocus(() => element);
      if (parent && (!parent.isConnected || parent.closest('[hidden], [inert], [aria-hidden="true"]'))) return;
      if (rowAction && !element.isConnected && needsFocus()) restoreOverlayFocus(rowAction);
      if (needsFocus()) restoreOverlayFocus(fallback);
      // A refreshed filter can remove the opening row while the detail drawer is still open.
      if (results && (!element.isConnected || element.matches(':disabled')) &&
        !results.closest('[hidden], [aria-hidden="true"]') && needsFocus()) {
        restoreOverlayFocus(() => results);
      }
      if (parent && needsFocus()) {
        restoreOverlayFocus(() => parent.querySelector<HTMLElement>('[role="heading"][tabindex="-1"]'));
      }
    };
    queueMicrotask(() => {
      if (cancelled()) return;
      const focused = doc.activeElement;
      // A closing overlay can still own focus until the exit animation removes it.
      const closingDetail = (results || rowAction) && !element.isConnected &&
        focused?.closest('.ant-drawer:not(.ant-drawer-open), .ant-modal');
      if (!focused || (!closingDetail && !focused.closest('.ant-modal-confirm, .ant-popconfirm'))) return restore();
      // A pointer press can blur the closing popup before the next control takes focus.
      // Scrolling the opener into view at that point changes what receives pointerup.
      const stop = () => {
        observer.disconnect();
        focused.removeEventListener('blur', onRelease);
        doc.removeEventListener('pointerdown', stop, true);
      };
      const onRelease = () => {
        stop();
        queueMicrotask(restore);
      };
      const observer = new MutationObserver(() => {
        if (!focused.isConnected || doc.activeElement !== focused) onRelease();
      });
      observer.observe(doc.body, { childList: true, subtree: true });
      focused.addEventListener('blur', onRelease, { once: true });
      doc.addEventListener('pointerdown', stop, true);
    });
  };
}

/** Conditional overlays may disappear before Ant's afterClose. Capture once per opening, before auto-focus. */
export function useOverlayFocusRestore(open = true, trigger?: HTMLElement | null, fallback?: OverlayFocusReturnTarget) {
  const opener = useRef<ReturnType<typeof captureOverlayOpener>>();
  const active = useRef(false);
  if (!open) opener.current = undefined;
  else if (!opener.current) opener.current = captureOverlayOpener(trigger, fallback);
  useEffect(() => {
    if (!open) return;
    const original = opener.current;
    active.current = true;
    return () => {
      active.current = false;
      original?.(() => active.current);
    };
  }, [open]);
}
