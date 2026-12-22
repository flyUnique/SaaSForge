import type { InputRef } from 'antd';
import { useCallback, useEffect, useLayoutEffect, useRef } from 'react';
import type { KeyboardEvent as ReactKeyEvent } from 'react';

const protectedArea = [
  'input', 'textarea', 'select', '[contenteditable]:not([contenteditable="false"])',
  '[role="textbox"]', '[role="combobox"]', '[role="grid"]', '[role="dialog"]', '[role="alertdialog"]'
].join(',');

function composing(event: KeyboardEvent) {
  return event.isComposing || event.keyCode === 229;
}

/** A shortcut can reveal the desktop sidebar, but never takes a key from an editor or an overlay. */
export function useNavigationSearchKeys({ mobile, collapsed, expand, clear, search }: {
  mobile: boolean; collapsed: boolean; expand: (collapsed: boolean) => void; clear: () => void; search: string;
}) {
  const input = useRef<InputRef>(null);
  const results = useRef<HTMLDivElement>(null);
  const origin = useRef<HTMLElement>();
  const awaitingFocus = useRef(false);

  useLayoutEffect(() => {
    if (mobile) awaitingFocus.current = false;
    if (collapsed || !awaitingFocus.current) return;
    awaitingFocus.current = false;
    input.current?.focus({ cursor: 'all' });
  }, [mobile, collapsed]);

  useEffect(() => {
    if (mobile) return;
    function shortcut(event: KeyboardEvent) {
      if (event.defaultPrevented || event.repeat || composing(event) || event.shiftKey || event.altKey ||
        event.ctrlKey === event.metaKey || event.key.toLowerCase() !== 'k') return;
      const target = event.target;
      if (target instanceof Element && target !== input.current?.input && target.closest(protectedArea)) return;
      const overlays = document.querySelectorAll('[aria-modal="true"]');
      if (Array.from(overlays).some(node => node.getClientRects().length && !node.closest('[aria-hidden="true"]'))) return;
      event.preventDefault();
      if (target instanceof HTMLElement && target !== input.current?.input) origin.current = target;
      if (collapsed) {
        awaitingFocus.current = true;
        expand(false);
      } else {
        input.current?.focus({ cursor: 'all' });
      }
    }
    window.addEventListener('keydown', shortcut);
    return () => window.removeEventListener('keydown', shortcut);
  }, [mobile, collapsed, expand]);

  const resetOrigin = useCallback(() => { origin.current = undefined; }, []);

  function onSearchKey(event: ReactKeyEvent<HTMLInputElement>) {
    if (event.defaultPrevented || composing(event.nativeEvent) || event.ctrlKey || event.metaKey || event.altKey || event.shiftKey) return;
    if (event.key === 'Escape') {
      if (search) clear();
      else if (!mobile && origin.current?.isConnected) {
        origin.current.focus();
        resetOrigin();
      } else return;
      event.preventDefault();
      event.stopPropagation();
      return;
    }

    if (!search.trim() || !['ArrowDown', 'ArrowUp', 'Enter'].includes(event.key)) return;
    // Only filtered leaf items in this Menu are candidates. Reuse their own activation path and keyPath.
    const choices = results.current?.querySelectorAll<HTMLElement>('[role="menuitem"]:not([aria-disabled="true"])');
    if (!choices?.length) return;
    event.preventDefault();
    if (event.key === 'Enter' && choices.length === 1) {
      if (!event.repeat) choices[0].click();
    } else {
      choices[event.key === 'ArrowUp' ? choices.length - 1 : 0].focus();
    }
  }

  function onResultKey(event: ReactKeyEvent<HTMLDivElement>) {
    if (search && event.key === 'Escape' && !composing(event.nativeEvent)) {
      event.stopPropagation();
      event.preventDefault();
      input.current?.focus({ cursor: 'all' });
    }
  }

  return { input, results, onSearchKey, onResultKey, resetOrigin };
}
