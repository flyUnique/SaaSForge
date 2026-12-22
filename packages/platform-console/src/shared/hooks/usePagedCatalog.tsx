import { Alert, Button } from 'antd';
import { useEffect, useRef, useState, type UIEvent } from 'react';

import type { PageQuery, PageResult } from '../api/pageTypes';
import { useRequestEpoch } from './useRequestEpoch';

type CatalogQuery = PageQuery & { keyword?: string };
type Search<T> = {
  first: PageResult<T>;
  query: CatalogQuery;
  items: T[];
  page?: PageResult<T>;
  loading?: boolean;
  failed?: boolean;
};

export type PagedCatalog<T> = ReturnType<typeof usePagedCatalog<T>>;

/** The first page belongs to the parent resource. Never merge results from a previous parent. */
export function usePagedCatalog<T>(
  first: PageResult<T> | undefined,
  load: (query: CatalogQuery) => Promise<PageResult<T>>,
  key: (item: T) => string,
  label: string
) {
  const requests = useRequestEpoch();
  const timer = useRef<ReturnType<typeof setTimeout>>();
  const [last, setLast] = useState<Search<T>>();
  const search = last?.first === first ? last : undefined;
  const page = search ? search.page : first;
  const items = search?.items ?? first?.items ?? [];

  useEffect(() => {
    setLast(undefined);
    return () => {
      clearTimeout(timer.current);
      requests.invalidate('search');
    };
  }, [first, requests]);

  function request(query: CatalogQuery, previous: T[]) {
    if (!first) return;
    const current = requests.begin('search');
    const next = { first, query, items: previous };
    setLast({ ...next, loading: true });
    const run = async () => {
      try {
        const response = await load({ ...query, keyword: query.keyword?.trim() });
        if (!current()) return;
        const combined = new Map([...previous, ...response.items].map(item => [key(item), item]));
        setLast({ ...next, items: Array.from(combined.values()), page: response });
      } catch {
        if (current()) setLast({ ...next, failed: true });
      }
    };
    if (query.pageNo === 1) timer.current = setTimeout(() => void run(), 180);
    else void run();
  }

  function onSearch(text: string) {
    clearTimeout(timer.current);
    requests.invalidate('search');
    if (!text.trim() || !first) setLast(undefined);
    else request({ keyword: text, pageNo: 1, pageSize: first.pageSize }, []);
  }

  function loadMore() {
    if (!page?.hasNext) return;
    request({ keyword: search?.query.keyword, pageNo: page.pageNo + 1, pageSize: page.pageSize }, items);
  }

  const footer = search?.failed
    ? <Alert type="error" message={label + '加载失败'} action={<Button onClick={() => request(search.query, items)}>重试</Button>} />
    : page?.hasNext && <Button type="link" onMouseDown={event => event.preventDefault()} onClick={loadMore}>加载更多{label}</Button>;

  return {
    items, footer,
    selectProps: {
      showSearch: true,
      filterOption: false as const,
      onSearch,
      onPopupScroll: (event: UIEvent<HTMLElement>) => {
        const view = event.currentTarget;
        if (view.scrollHeight - view.scrollTop - view.clientHeight < 32) loadMore();
      },
      searchValue: search?.query.keyword ?? '',
      onSelect: () => onSearch(''),
      loading: search?.loading,
      notFoundContent: search?.loading ? '正在加载…' : search?.failed ? '加载失败，请重试' : '暂无可用选项'
    }
  };
}
