import { useCallback, useMemo, useState } from 'react';

import { DEFAULT_PAGE_QUERY } from '../api/pageTypes';
import { normalizePageQuery } from '../api/pageResult';
import type { PageQuery } from '../api/pageTypes';

export function usePaginationState(initialQuery: Partial<PageQuery> = {}) {
  const [pageQuery, setPageQuery] = useState<PageQuery>(() => normalizePageQuery(initialQuery));

  const setPage = useCallback((pageNo: number) => {
    setPageQuery((current) => normalizePageQuery({ ...current, pageNo }));
  }, []);

  const setPageSize = useCallback((pageSize: number) => {
    setPageQuery(
      normalizePageQuery({
        pageNo: DEFAULT_PAGE_QUERY.pageNo,
        pageSize
      })
    );
  }, []);

  const onTablePageChange = useCallback(
    (pageNo: number, pageSize: number) => {
      if (pageSize !== pageQuery.pageSize) {
        setPageSize(pageSize);
        return;
      }

      setPage(pageNo);
    },
    [pageQuery.pageSize, setPage, setPageSize]
  );

  return useMemo(
    () => ({
      pageQuery,
      setPage,
      setPageSize,
      onTablePageChange
    }),
    [onTablePageChange, pageQuery, setPage, setPageSize]
  );
}
