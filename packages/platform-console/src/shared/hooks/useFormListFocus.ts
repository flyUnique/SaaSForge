import { useRef } from 'react';
import { restoreOverlayFocus } from '../utils/overlayFocus';

/** Form.List renumbers surviving rows and can replace its add button without rendering the parent. */
export function useFormListFocus() {
  const target = useRef<number | 'add'>();

  // Bind the first editable field's container inside Form.List, excluding any header actions.
  function bind(index: number | 'add') {
    return (node: HTMLElement | null) => {
      if (!node || target.current !== index) return;
      target.current = undefined;
      restoreOverlayFocus(() =>
        index === 'add'
          ? node
          : node.querySelector<HTMLElement>(
              'input:not([type="hidden"],[type="file"],:disabled), textarea:not(:disabled), button:not(:disabled)'
            )
      );
    };
  }

  return {
    bind,
    adding(length: number) {
      target.current = length;
    },
    removing(index: number, length: number) {
      target.current = length === 1 ? 'add' : Math.min(index, length - 2);
    }
  };
}
