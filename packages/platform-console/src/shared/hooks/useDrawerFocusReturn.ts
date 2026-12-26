import { useCallback, useRef } from 'react';
import type { OverlayFocusReturnTarget } from '../utils/overlayFocus';
import { getAuthSessionVersion } from '../api/authSessionStorage';

/** Save the actual click target before async work; never restore it across an open drawer or session change. */
export function useDrawerFocusReturn(open: boolean, fallback?: OverlayFocusReturnTarget) {
  const opener = useRef<{ element: HTMLElement; session: string | null }>();
  const currentOpen = useRef(open);
  currentOpen.current = open;
  const captureOpener = useCallback((element: HTMLElement) => {
    opener.current = { element, session: getAuthSessionVersion() };
  }, []);
  const returnFocusTo = useCallback(() => {
    const original = opener.current;
    if (currentOpen.current || !original || original.session !== getAuthSessionVersion()) return;
    return original.element.isConnected && !original.element.matches(':disabled') ? original.element : fallback?.();
  }, [fallback]);
  return { captureOpener, returnFocusTo };
}
