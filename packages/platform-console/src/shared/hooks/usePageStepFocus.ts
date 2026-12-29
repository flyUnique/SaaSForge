import type { MouseEvent } from 'react';
import { useActionGroupFocus } from './useActionGroupFocus';

/** For paired previous/next buttons. A shorter page can move the controls, and
 * a pending request or the first/last page can disable the focused button. */
export function usePageStepFocus(loading: boolean) {
  const { group, remember } = useActionGroupFocus(loading);

  function onClickCapture(event: MouseEvent<HTMLDivElement>) {
    if (!(event.target instanceof Element)) return;
    const button = event.target.closest<HTMLButtonElement>('button:enabled');
    if (button && event.currentTarget.contains(button)) remember(button);
  }

  function rememberSize() {
    const input = group.ref.current?.querySelector<HTMLInputElement>('input[role="combobox"]');
    if (input) remember(input);
  }

  return { pager: { ...group, onClickCapture }, rememberSize };
}
