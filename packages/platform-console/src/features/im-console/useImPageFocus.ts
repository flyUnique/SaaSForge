import type { MouseEvent } from 'react';
import { useActionGroupFocus } from '../../shared/hooks/useActionGroupFocus';

export const imPageRow = { tabIndex: -1, 'data-im-page-row': true };

/** Keep paging inside the current drawer, including retries and the empty terminal page. */
export function useImPageFocus(busy: boolean, load: () => void) {
  const actions = useActionGroupFocus(busy);
  const rows = () => Array.from(actions.group.ref.current?.querySelectorAll<HTMLElement>('[data-im-page-row]') ?? []);
  function next(event: MouseEvent<HTMLElement>) {
    const before = new Set(rows());
    actions.remember(event.currentTarget);
    actions.focusResult(() => {
      const after = rows();
      return after.find(row => !before.has(row))
        ?? actions.group.ref.current?.querySelector<HTMLElement>('[data-im-page-next]:enabled')
        ?? after.at(-1);
    });
    load();
  }
  return {
    group: { ...actions.group, 'aria-busy': busy },
    row: imPageRow,
    next: { disabled: busy, onClick: next, 'data-im-page-next': true },
    remember: actions.remember
  };
}
