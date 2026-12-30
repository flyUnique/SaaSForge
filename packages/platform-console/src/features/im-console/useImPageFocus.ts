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
    remember: actions.remember
  };
}
