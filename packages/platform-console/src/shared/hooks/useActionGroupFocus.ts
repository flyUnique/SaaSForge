import { useLayoutEffect, useRef } from 'react';
import { restoreOverlayFocus, type OverlayFocusReturnTarget } from '../utils/overlayFocus';

/** Retain keyboard position when an action temporarily disables its own button.
 * Only follow the result if the user has stayed in the group during the request. */
export function useActionGroupFocus(loading: boolean) {
  const ref = useRef<HTMLDivElement>(null);
  const pending = useRef<{ trigger: HTMLElement; result?: OverlayFocusReturnTarget }>();

  useLayoutEffect(() => {
    const container = ref.current;
    const action = pending.current;
    if (!action) return;
    const { trigger } = action;
    pending.current = undefined;
    if (!container || container.closest('[hidden], [inert], [aria-hidden="true"]')) return;
    // A retry can disappear as soon as the next request starts.
    if (trigger.isConnected && !container.contains(trigger)) return;
    const doc = container.ownerDocument;
    const active = doc.activeElement;
    if (active !== trigger && active !== doc.body && active !== container) return;

    if (loading) {
      pending.current = action;
      if (active === doc.body || trigger.matches(':disabled')) container.focus({ preventScroll: true });
      return;
    }
    const result = action.result?.();
    if (result && !result.closest('[hidden], [inert], [aria-hidden="true"]')) {
      restoreOverlayFocus(() => result);
      result.scrollIntoView?.({ block: 'nearest' });
      return;
    }
    restoreOverlayFocus(() => !trigger.isConnected || trigger.matches(':disabled')
      ? container.querySelector<HTMLButtonElement>('button:enabled') ?? container
      : trigger);
  });

  function remember(trigger: HTMLElement) {
    pending.current = { trigger };
  }

  function focusResult(result: OverlayFocusReturnTarget) {
    if (pending.current) pending.current.result = result;
  }

  return { group: { ref, tabIndex: -1 }, remember, focusResult };
}
