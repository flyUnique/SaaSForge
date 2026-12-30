import type { MouseEvent } from 'react';

/** Ant Form targets the group container, which is not a labelable input.
 * Keep the group's accessible name on the group. Clicking the title only moves focus. */
export const choiceGroupLabel = {
  htmlFor: undefined,
  onClick(event: MouseEvent<HTMLElement>) {
    if (!(event.target instanceof Element) || !event.target.closest('.ant-form-item-label > label')) return;
    const group = event.currentTarget.querySelector('[role="radiogroup"], [role="group"]');
    const choice = group?.querySelector<HTMLInputElement>('input:enabled:checked')
      ?? group?.querySelector<HTMLInputElement>('input:enabled');
    choice?.focus();
  }
};
