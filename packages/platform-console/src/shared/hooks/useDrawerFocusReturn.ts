import { useCallback, useRef } from 'react';
import { getAuthSessionVersion } from '../api/authSessionStorage';

/** Save the actual click target before async work; never restore it across an open drawer or session change. */
export function useDrawerFocusReturn(open: boolean) {
  const opener = useRef<{ element: HTMLElement; session: string | null }>();
  const currentOpen = useRef(open);
  currentOpen.current = open;
  const captureOpener = useCallback((element: HTMLElement) => {
    opener.current = { element, session: getAuthSessionVersion() };
  }, []);
  const returnFocusTo = useCallback(() => {
    const original = opener.current;
    return !currentOpen.current && original?.session === getAuthSessionVersion() ? original?.element : undefined;
  }, []);
  return { captureOpener, returnFocusTo };
}
