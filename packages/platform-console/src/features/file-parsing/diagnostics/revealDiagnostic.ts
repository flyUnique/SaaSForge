import { restoreOverlayFocus } from '../../../shared/utils/overlayFocus';

// The request, history and evidence sections can start below the visible drawer.
export function revealDiagnostic(target: HTMLElement | null) {
  if (!target?.isConnected) return;
  restoreOverlayFocus(() => target);
  target.scrollIntoView?.({ block: target.matches('button') ? 'center' : 'start', inline: 'nearest' });
}
