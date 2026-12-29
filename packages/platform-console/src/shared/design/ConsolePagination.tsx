import { Pagination, type PaginationProps } from 'antd';
import { usePaginationFocus } from '../hooks/usePaginationFocus';

/** Keep a stable focus target while server paging temporarily removes the page buttons. */
export function ConsolePagination({ loading = false, ...props }: PaginationProps & { loading?: boolean }) {
  const capturePageKey = usePaginationFocus(props.current, loading);
  const singlePage = props.hideOnSinglePage && (props.total ?? 0) <= (props.pageSize ?? 10);
  if (singlePage && !loading) return null;
  return (
    <div onKeyDownCapture={capturePageKey} tabIndex={-1}>
      {loading && !props.total ? null : <Pagination {...props} />}
    </div>
  );
}
