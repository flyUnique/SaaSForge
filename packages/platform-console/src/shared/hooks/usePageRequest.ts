import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import type { PageQuery, PageResult } from '../api/pageTypes';
import { useRequestEpoch } from './useRequestEpoch';

type RequestOwner<Query, Item> = {
  query: Query;
  load: (query: Query) => Promise<PageResult<Item>>;
};

type ListResult<Query, Item> = {
  owner: RequestOwner<Query, Item>;
  page?: PageResult<Item>;
  error?: string;
  loading: boolean;
};

/**
 * Keep the query object stable until its submitted fields or scope change.
 * Only same-query refreshes retain rows. Late mutations reload the visible query.
 * 'paused' retains a mounted list behind detail so its opener survives. false drops the result.
 */
export function usePageRequest<Query extends PageQuery, Item>(
  active: boolean | 'paused',
  load: (query: Query) => Promise<PageResult<Item>>,
  query: Query,
  failureMessage: string,
  setPage?: (page: number) => void
) {
  const requests = useRequestEpoch();
  const enabled = active !== false;
  const owner = useMemo(() => enabled ? { load, query } : undefined, [enabled, load, query]);
  const visible = useRef(owner);
  const [result, setResult] = useState<ListResult<Query, Item>>();

  useLayoutEffect(() => {
    visible.current = active === true ? owner : undefined;
    return () => {
      visible.current = undefined;
      requests.invalidate('list');
    };
  }, [active, owner, requests]);

  const reload = useCallback(async () => {
    const target = visible.current;
    if (!target) return;
    const current = requests.begin('list');
    setResult(previous => ({
      owner: target,
      page: previous?.owner === target ? previous.page : undefined,
      loading: true
    }));
    try {
      const page = await target.load(target.query);
      if (!current()) return;
      if (setPage && !page.items.length && target.query.pageNo > Math.max(1, page.totalPages)) {
        setPage(Math.max(1, page.totalPages));
        return;
      }
      setResult({ owner: target, page, loading: false });
    } catch {
      if (current()) setResult(previous => ({
        owner: target,
        page: previous?.owner === target ? previous.page : undefined,
        error: failureMessage, loading: false
      }));
    }
  }, [failureMessage, requests, setPage]);

  useEffect(() => {
    if (active === true) void reload();
  }, [active, owner, reload]);

  const current = owner && result?.owner === owner ? result : undefined;
  return {
    page: current?.page ?? {
      pageNo: query.pageNo, pageSize: query.pageSize, items: [], total: 0, totalPages: 0, hasNext: false
    },
    loading: active === true && (current?.loading ?? true),
    hasResult: Boolean(current?.page),
    error: current?.error,
    reload
  };
}
