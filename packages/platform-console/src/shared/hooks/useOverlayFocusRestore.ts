import { useEffect, useRef } from 'react';
import { getAuthSessionVersion } from '../api/authSessionStorage';
import { restoreOverlayFocus, type OverlayFocusReturnTarget } from '../utils/overlayFocus';

// The initiating control can be replaced when the parent list is reconciled.
// Restore a surviving control only in the same session, without stealing focus.
export function captureOverlayOpener(trigger?: HTMLElement | null, fallback?: OverlayFocusReturnTarget) {
  if (typeof document === 'undefined') return;
  const element = trigger ?? document.activeElement;
  if (!(element instanceof HTMLElement) || element === document.body) return;
  const doc = element.ownerDocument;
  const session = getAuthSessionVersion();
  const parent = element.closest('[role="dialog"]');
  return (cancelled: () => boolean = () => false) => {
    // A newly disabled opener can still be the active element until the next focus update.
    const needsFocus = () => doc.activeElement === doc.body ||
      (doc.activeElement === element && element.matches(':disabled'));
    const restore = () => {
      if (cancelled() || session !== getAuthSessionVersion() || !needsFocus()) return;
      restoreOverlayFocus(() => element);
      if (parent && (!parent.isConnected || parent.closest('[hidden], [inert], [aria-hidden="true"]'))) return;
      if (needsFocus()) restoreOverlayFocus(fallback);
      if (parent && needsFocus()) {
        restoreOverlayFocus(() => parent.querySelector<HTMLElement>('[role="heading"][tabindex="-1"]'));
      }
    };
    queueMicrotask(() => {
      if (cancelled()) return;
      const focused = doc.activeElement;
      // Confirmations can still own focus at afterClose. Removal does not always emit blur.
      if (!focused?.closest('.ant-modal-confirm')) return restore();
      const onRelease = () => {
        observer.disconnect();
        focused.removeEventListener('blur', onRelease);
        queueMicrotask(restore);
      };
      const observer = new MutationObserver(() => {
        if (!focused.isConnected || doc.activeElement !== focused) onRelease();
      });
      observer.observe(doc.body, { childList: true, subtree: true });
      focused.addEventListener('blur', onRelease, { once: true });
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
