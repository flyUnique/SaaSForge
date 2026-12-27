import { useCallback, useEffect, useMemo, useRef, useState } from 'react';

import type { PageQuery, PageResult } from '../../../shared/api/pageTypes';
import { DEFAULT_PAGE_QUERY } from '../../../shared/api/pageTypes';
import { useListScrollRestore } from '../../../shared/hooks/useListScrollRestore';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';

export type ReportListControls<Q extends PageQuery> = {
  appliedQuery?: Q;
  onQueryChange?: (query: Q) => void;
  restoreScrollY?: number;
  refreshKey?: number;
};

export function cleanFilters<T extends object>(filters: T): T {
  return Object.fromEntries(Object.entries(filters).filter(([, value]) => value !== undefined && value !== '')) as T;
}

/** Only the applied query drives server reads. Editing filters or paging must not submit half-filled fields. */
export function useReportList<T, Q extends PageQuery>(
  load: (query: Q) => Promise<PageResult<T>>,
  label: string,
  { appliedQuery, onQueryChange, restoreScrollY, refreshKey }: ReportListControls<Q>,
  prepare?: (items: T[]) => Promise<void>,
  initial: Q = DEFAULT_PAGE_QUERY as Q
) {
  const [local, setLocal] = useState(initial);
  const query = appliedQuery ?? local;
  const requests = useRequestEpoch();
  const [result, setResult] = useState<{ query: Q; page?: PageResult<T>; error?: string }>();
  const [loading, setLoading] = useState(true);
  const owner = useRef({ load, query });
  owner.current = { load, query };
  const current = result?.query === query ? result : undefined;

  const reload = useCallback(async () => {
    const active = requests.begin('page');
    const ownsResult = () => active() && owner.current.load === load && owner.current.query === query;
    setLoading(true);
    try {
      const page = await load(query);
      if (ownsResult() && prepare) await prepare(page.items);
      if (!ownsResult()) return;
      setResult({ query, page });
      return page;
    } catch (error) {
      if (ownsResult()) setResult({ query, error: error instanceof Error && error.message.trim() || label + '加载失败' });
    } finally {
      if (ownsResult()) setLoading(false);
    }
  }, [load, label, requests, query, prepare]);

  useEffect(() => {
    void reload();
    return () => requests.invalidate('page');
  }, [requests, reload, refreshKey]);
  useListScrollRestore(restoreScrollY, !!current?.page && !loading);

  const change = onQueryChange ?? setLocal;
  function apply(filters: Omit<Q, keyof PageQuery>) {
    change({ ...cleanFilters(filters), pageNo: 1, pageSize: query.pageSize } as Q);
  }

  function replaceItem(item: T, matches: (row: T) => boolean) {
    setResult(previous => {
      if (previous?.query !== query || !previous.page) return previous;
      return { query, page: { ...previous.page, items: previous.page.items.map(row => matches(row) ? item : row) } };
    });
  }

  const table = useMemo(() => ({
    dataSource: current?.page?.items ?? [],
    loading: loading || !current,
    error: current?.error,
    onRetry: reload,
    pagination: {
      pageNo: query.pageNo,
      pageSize: query.pageSize,
      total: current?.page?.total ?? 0,
      onChange: (pageNo: number, pageSize: number) => change({ ...query, pageNo: pageSize === query.pageSize ? pageNo : 1, pageSize })
    }
  }), [change, current, loading, query, reload]);

  return { query, table, reload, apply, replaceItem };
}
