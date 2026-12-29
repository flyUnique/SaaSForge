import { useLayoutEffect, useRef, type MouseEvent } from 'react';
import { restoreOverlayFocus } from '../utils/overlayFocus';

/** For paired previous/next buttons. A shorter page can move the controls, and
 * a pending request or the first/last page can disable the focused button. */
export function usePageStepFocus(loading: boolean) {
  const ref = useRef<HTMLDivElement>(null);
  const pending = useRef<HTMLElement>();

  useLayoutEffect(() => {
    const pager = ref.current;
    const trigger = pending.current;
    if (!trigger) return;
    pending.current = undefined;
    if (!pager || pager.closest('[hidden], [inert], [aria-hidden="true"]')) return;
    // A retry can disappear as soon as the next request starts.
    if (trigger.isConnected && !pager.contains(trigger)) return;
    const doc = pager.ownerDocument;
    const active = doc.activeElement;
    if (active !== trigger && active !== doc.body && active !== pager) return;

    if (loading) {
      pending.current = trigger;
      if (active === doc.body || trigger.matches(':disabled')) pager.focus({ preventScroll: true });
      return;
    }
    restoreOverlayFocus(() => !trigger.isConnected || trigger.matches(':disabled')
      ? pager.querySelector<HTMLButtonElement>('button:enabled') ?? pager
      : trigger);
  });

  function onClickCapture(event: MouseEvent<HTMLDivElement>) {
    if (!(event.target instanceof Element)) return;
    const button = event.target.closest<HTMLButtonElement>('button:enabled');
    if (button && event.currentTarget.contains(button)) pending.current = button;
  }

  function rememberSize() {
    const input = ref.current?.querySelector<HTMLInputElement>('input[role="combobox"]');
    if (input) pending.current = input;
  }

  return { pager: { ref, tabIndex: -1, onClickCapture }, rememberSize };
}
