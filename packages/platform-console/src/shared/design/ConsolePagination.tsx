import { Pagination, type PaginationProps } from 'antd';
import { usePaginationFocus } from '../hooks/usePaginationFocus';

/** Keep a stable focus target while server paging temporarily removes the page buttons. */
export function ConsolePagination({ loading = false, ...props }: PaginationProps & { loading?: boolean }) {
  const capturePageKey = usePaginationFocus(props.current, loading, props.pageSize);
  // rc-pagination's simple mode uses the previous page's availability for both tab stops.
  function syncSimpleTabOrder(container: HTMLDivElement | null) {
    const next = container?.querySelector<HTMLElement>('.ant-pagination-next');
    if (next) next.tabIndex = props.disabled || next.getAttribute('aria-disabled') === 'true' ? -1 : 0;
  }
  const singlePage = props.hideOnSinglePage && (props.total ?? 0) <= (props.pageSize ?? 10);
  if (singlePage && !loading) return null;
  return (
    <div ref={props.simple ? syncSimpleTabOrder : undefined} onKeyDownCapture={capturePageKey} tabIndex={-1}>
      {loading && !props.total ? null : <Pagination {...props} />}
    </div>
  );
}
