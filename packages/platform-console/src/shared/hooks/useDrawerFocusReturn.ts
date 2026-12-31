import { useCallback, useRef } from 'react';
import { captureRowAction, type OverlayFocusReturnTarget } from '../utils/overlayFocus';
import { getAuthSessionVersion } from '../api/authSessionStorage';

/** Save the actual click target before async work; never restore it across an open drawer or session change. */
export function useDrawerFocusReturn(open: boolean, fallback?: OverlayFocusReturnTarget) {
  const opener = useRef<{ element: HTMLElement; session: string | null; rowAction?: OverlayFocusReturnTarget }>();
  const currentOpen = useRef(open);
  currentOpen.current = open;
  const captureOpener = useCallback((element: HTMLElement) => {
    // While the drawer owns focus, switching table layouts can replace the entire row.
    const list = element.closest<HTMLElement>('.responsive-table');
    opener.current = { element, session: getAuthSessionVersion(), rowAction: list ? captureRowAction(element, list) : undefined };
  }, []);
  const returnFocusTo = useCallback(() => {
    const original = opener.current;
    if (currentOpen.current || !original || original.session !== getAuthSessionVersion()) return;
    if (!original.element.isConnected) return original.rowAction?.() ?? fallback?.();
    return original.element.matches(':disabled') ? fallback?.() : original.element;
  }, [fallback]);
  return { captureOpener, returnFocusTo };
}
