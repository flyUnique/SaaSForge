import { useLayoutEffect, useRef, type FocusEvent } from 'react';
import { captureRowAction, collapsedCardDisclosure, restoreOverlayFocus, type OverlayFocusReturnTarget } from '../utils/overlayFocus';

/** Keep the current row action reachable when a table reflows or switches to cards. */
export function useResponsiveListFocus(compact: boolean, constrained = false) {
  const current = useRef<{ control: HTMLElement; find: OverlayFocusReturnTarget; stop: () => void }>();

  useLayoutEffect(() => {
    const action = current.current;
    if (!action) return;
    const doc = action.control.ownerDocument;
    if (!action.control.isConnected && doc.activeElement === doc.body) restoreOverlayFocus(action.find);
  }, [compact, constrained]);

  // A filter or a page load can unmount a control without dispatching blur.
  // Drop it now so a later resize cannot revive a previous page's action.
  useLayoutEffect(() => {
    const action = current.current;
    if (action && !action.control.isConnected) action.stop();
  });

  useLayoutEffect(() => () => current.current?.stop(), []);

  function onFocusCapture(event: FocusEvent<HTMLElement>) {
    const previous = current.current;
    previous?.stop();
    const control = event.target;
    const list = event.currentTarget;
    // A collapsed card can only offer its disclosure. Keep the original
    // destination while that substitute has focus, in case the table returns.
    const find = previous && !previous.control.isConnected && control.matches(collapsedCardDisclosure) && previous.find() === control
      ? previous.find : captureRowAction(control, list, { allowDisclosure: true });
    if (!find) return;
    // Controls and wrapped rows can keep changing height after the width settles.
    const observer = typeof ResizeObserver === 'undefined' ? undefined : new ResizeObserver(() => {
      if (control.ownerDocument.activeElement === control) restoreOverlayFocus(() => control);
    });
    observer?.observe(list);
    observer?.observe(control);
    current.current = { control, find, stop: () => {
      observer?.disconnect();
      current.current = undefined;
    } };
  }

  function onBlurCapture() {
    const action = current.current;
    // The previous control can blur during the same commit that mounts its replacement.
    if (action) queueMicrotask(() => { if (current.current === action) action.stop(); });
  }

  return { onFocusCapture, onBlurCapture };
}
