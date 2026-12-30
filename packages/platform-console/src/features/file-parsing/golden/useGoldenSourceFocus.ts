import { useActionGroupFocus } from '../../../shared/hooks/useActionGroupFocus';

type SourceList = 'root' | 'page' | 'replay';

// Both item lists share one request. Only advance in the list the user asked to read.
export function useGoldenSourceFocus(loading: boolean) {
  const action = useActionGroupFocus(loading);
  function follow(trigger: HTMLElement, list: SourceList, offset: number) {
    action.remember(trigger);
    action.focusResult(() => {
      const group = action.group.ref.current;
      if (!group) return null;
      const retry = group.querySelector<HTMLButtonElement>(
        list === 'root' ? '[data-retry="roots"]' : '[data-retry="items"]'
      );
      if (retry) return retry;
      const rows = Array.from(group.querySelectorAll<HTMLElement>(`[data-source-row="${list}"]`)).slice(offset);
      // A new replay may be unavailable until all of its pages are checked.
      for (const row of rows) {
        const control = row.querySelector<HTMLElement>('input:enabled, button:enabled');
        if (control) return control;
      }
      return rows[0] ?? group.querySelector<HTMLElement>(`[data-source-end="${list}"]`);
    });
  }
  return { group: action.group, follow };
}
