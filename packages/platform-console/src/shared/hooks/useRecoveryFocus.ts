import { useCallback, useEffect, useRef } from 'react';
import type { MouseEvent } from 'react';
import { getAuthSessionVersion } from '../api/authSessionStorage';

/** A retry may remove the only focused control. Resume in the closest surviving part of this view. */
export function useRecoveryFocus() {
  const cancel = useRef<() => void>();
  useEffect(() => () => cancel.current?.(), []);

  return useCallback((event: MouseEvent<HTMLElement>) => {
    cancel.current?.();
    if (event.detail !== 0 || !(event.target instanceof Element)) return;
    const root = event.currentTarget;
    const button = event.target.closest('button');
    if (!button || !root.contains(button) || !button.closest('[role="alert"]')) return;

    const doc = root.ownerDocument;
    if (doc.activeElement !== button) return;
    const session = getAuthSessionVersion();
    const targets: HTMLElement[] = [];
    for (let node = button.parentElement; node && node !== root; node = node.parentElement) {
      if (node.matches('[role="region"][tabindex], section[aria-label][tabindex], [role="tabpanel"][tabindex]')) targets.push(node);
    }
    targets.push(root);

    const changes = new MutationObserver(() => {
      if (button.isConnected && !button.disabled) return;
      stop();
      if (doc.activeElement !== doc.body || session !== getAuthSessionVersion()) return;
      const next = targets.find(node => node.isConnected && !node.closest('[hidden], [inert], [aria-hidden="true"]'));
      next?.focus({ preventScroll: true });
    });
    function stop() {
      changes.disconnect();
      doc.removeEventListener('focusin', stop, true);
      doc.removeEventListener('pointerdown', stop, true);
      doc.removeEventListener('keydown', stop, true);
      cancel.current = undefined;
    }

    cancel.current = stop;
    changes.observe(root, { childList: true, subtree: true });
    changes.observe(button, { attributes: true, attributeFilter: ['disabled'] });
    doc.addEventListener('focusin', stop, true);
    doc.addEventListener('pointerdown', stop, true);
    doc.addEventListener('keydown', stop, true);
  }, []);
}
