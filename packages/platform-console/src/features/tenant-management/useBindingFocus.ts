import { useEffect, useRef } from 'react';
import { captureOverlayOpener } from '../../shared/hooks/useOverlayFocusRestore';
import type { OverlayFocusReturnTarget } from '../../shared/utils/overlayFocus';

// A direct bind replaces its own trigger without a confirmation dialog. Wait for the
// refreshed rows and the write lock to settle before returning to a safe control.
export function useBindingFocus(pending: boolean) {
  const opener = useRef<ReturnType<typeof captureOverlayOpener>>();
  useEffect(() => {
    if (pending || !opener.current) return;
    opener.current();
    opener.current = undefined;
  });
  return (fallback: OverlayFocusReturnTarget) => {
    opener.current = captureOverlayOpener(undefined, fallback);
  };
}
