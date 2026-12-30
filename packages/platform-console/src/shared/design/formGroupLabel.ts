import type { MouseEvent } from 'react';

/** A composite field has no single native label target. Its caption moves focus
 * within its own field without toggling a value or activating a button. */
export function formGroupLabel(findTarget: (field: HTMLElement) => HTMLElement | null | undefined) {
  return {
    htmlFor: undefined,
    onClick(event: MouseEvent<HTMLElement>) {
      const caption = event.target instanceof Element && event.target.closest('.ant-form-item-label > label');
      if (!caption || caption.closest('.ant-form-item-row') !== event.currentTarget) return;
      findTarget(event.currentTarget)?.focus();
    }
  };
}
