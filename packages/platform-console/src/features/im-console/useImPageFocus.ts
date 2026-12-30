import type { MouseEvent } from 'react';
import { useActionGroupFocus } from '../../shared/hooks/useActionGroupFocus';

export const imPageRow = { tabIndex: -1, 'data-im-page-row': true };

/** Keep paging inside the current drawer, including retries and the empty terminal page. */
export function useImPageFocus(busy: boolean, load: () => void) {
  const actions = useActionGroupFocus(busy);
  // Channel cards can contain independently paged identity lists.
  function local(selector: string) {
    const group = actions.group.ref.current;
    return Array.from(group?.querySelectorAll<HTMLElement>(selector) ?? [])
      .filter(element => element.closest('[data-im-page]') === group);
  }
  const rows = () => local('[data-im-page-row]');
  function next(event: MouseEvent<HTMLElement>) {
    const before = new Set(rows());
    actions.remember(event.currentTarget);
    actions.focusResult(() => {
      const after = rows();
      return after.find(row => !before.has(row))
        ?? local('[data-im-page-next]:enabled')[0]
        ?? after.at(-1);
    });
    load();
  }
  return {
    group: { ...actions.group, 'data-im-page': true, 'aria-busy': busy },
    row: imPageRow,
    next: { disabled: busy, onClick: next, 'data-im-page-next': true },
    remember: actions.remember,
    rememberRow(trigger: HTMLElement) {
      const row = trigger.closest<HTMLElement>('[data-im-page-row]');
      actions.remember(trigger);
      actions.focusResult(() => trigger.isConnected && !trigger.matches(':disabled') ? trigger : row);
    }
  };
}

/** Retry failed choices in place, returning to the select on recovery or the last page. */
export function useImOptionFocus(busy: boolean, retry: boolean, load: () => void) {
  const actions = useActionGroupFocus(busy);
  function next(event: MouseEvent<HTMLElement>) {
    const trigger = event.currentTarget;
    actions.remember(trigger);
    actions.focusResult(() => {
      const group = actions.group.ref.current;
      const retryButton = group?.querySelector<HTMLButtonElement>('button[data-retry]');
      if (retryButton) return retryButton;
      if (!retry && trigger.isConnected) return trigger;
      return group?.querySelector<HTMLInputElement>('input[role="combobox"]:enabled') ?? group;
    });
    load();
  }
  return { ...actions, next: { disabled: busy, onClick: next, 'data-retry': retry || undefined } };
}
