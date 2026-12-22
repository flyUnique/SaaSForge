import { Alert, Button } from 'antd';
import type { KeyboardEvent, ReactNode } from 'react';
import { isComposingKey, isSelectPageDown } from '../utils/keyboard';

type MenuState = {
  resourceName: string;
  loading: boolean;
  hasSelectable: boolean;
  emptyText: string;
  retry?: () => void;
  loadMore?: () => void;
  loadMoreLabel?: string;
};

export function resourceSelectMenu({ resourceName, loading, hasSelectable, emptyText, retry, loadMore, loadMoreLabel }: MenuState) {
  const action = retry ?? loadMore;
  const button = action && <Button type={retry ? 'default' : 'link'} loading={loading}
    aria-keyshortcuts="PageDown" title="PageDown" onMouseDown={event => event.preventDefault()}
    onClick={action}>{retry ? '重试' : loadMoreLabel ?? '加载更多'}</Button>;
  const status = loading ? `正在读取${resourceName}…` : retry ? '可按 PageDown 重试' : emptyText;
  return {
    loading,
    virtual: false,
    // rc-select otherwise points at a nonexistent option with index -1.
    ...(!hasSelectable && { 'aria-activedescendant': undefined }),
    onInputKeyDown(event: KeyboardEvent<HTMLInputElement>) {
      // Chromium clears a search input on Escape, which can reopen a just-closed popup.
      if (event.key === 'Escape' && !isComposingKey(event.nativeEvent)
        && event.currentTarget.getAttribute('aria-expanded') === 'true') {
        event.preventDefault();
        return;
      }
      if (!action || loading || !isSelectPageDown(event)) return;
      event.preventDefault();
      action();
    },
    notFoundContent: <span role="option" aria-selected="false" aria-disabled="true">{status}</span>,
    // Keep controls and live alerts outside the listbox, including on the first page.
    popupRender: (menu: ReactNode) => <>{menu}
      {retry ? <Alert type="error" message={resourceName + '加载失败'} action={button} /> : button}
    </>
  };
}
