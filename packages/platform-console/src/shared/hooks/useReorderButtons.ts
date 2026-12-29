import { useId, useLayoutEffect, useRef } from 'react';
import { restoreOverlayFocus } from '../utils/overlayFocus';

/** Keep repeated key presses on the moved item, even in lists keyed by position. */
export function useReorderButtons<T>(
  items: readonly T[],
  onChange: (next: T[]) => void,
  disabled?: boolean
) {
  const id = useId();
  const buttonId = (index: number, direction: number) => `${id}-move-${index}-${direction}`;
  const pending = useRef<string>();

  useLayoutEffect(() => {
    const moved = pending.current;
    pending.current = undefined;
    if (moved) restoreOverlayFocus(() => document.getElementById(moved));
  });

  return (index: number, direction: -1 | 1) => {
    const target = index + direction;
    const atLimit = target < 0 || target >= items.length;
    return {
      id: buttonId(index, direction),
      disabled,
      // A native disabled button drops focus on arrival. Keep the boundary out of the Tab order.
      'aria-disabled': atLimit || disabled || undefined,
      'aria-description': `第 ${index + 1} 项，共 ${items.length} 项`,
      className: atLimit ? 'ant-btn-disabled' : undefined,
      tabIndex: atLimit ? -1 : undefined,
      onClick: () => {
        if (disabled || atLimit) return;
        const next = [...items];
        [next[index], next[target]] = [next[target], next[index]];
        pending.current = buttonId(target, direction);
        onChange(next);
      }
    };
  };
}
