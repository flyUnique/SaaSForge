import { useCallback, useEffect, useReducer, useRef, useState } from 'react';
import type { PageResult } from '../api/pageTypes';

type Loader<T> = (pageNo: number, signal: AbortSignal) => Promise<Pick<PageResult<T>, 'items' | 'hasNext'>>;
type Options<T> = {
  owner?: Loader<T>;
  items: T[];
  next?: number;
  failed?: number;
  loading: boolean;
};

/** The loader identifies a particular search. An absent loader owns no options or requests. */
export function usePagedOptions<T>(loader: Loader<T> | undefined, key: (item: T) => string, delay = 0) {
  const [state, setState] = useState<Options<T>>({ items: [], loading: false });
  const request = useRef<AbortController>();
  const [revision, reload] = useReducer((value: number) => value + 1, 0);
  const load = useCallback(async (pageNo: number) => {
    if (!loader || request.current) return;
    const controller = new AbortController();
    request.current = controller;
    setState(previous => ({ ...previous, loading: true }));
    try {
      const page = await loader(pageNo, controller.signal);
      if (controller.signal.aborted) return;
      setState(previous => {
        const items = pageNo === 1 ? page.items : [...previous.items, ...page.items];
        return {
          owner: loader, items: Array.from(new Map(items.map(item => [key(item), item])).values()),
          next: page.hasNext ? pageNo + 1 : undefined, loading: false
        };
      });
    } catch {
      if (!controller.signal.aborted) setState(previous => ({ ...previous, failed: pageNo, loading: false }));
    } finally {
      if (request.current === controller) request.current = undefined;
    }
  }, [loader, key]);

  useEffect(() => {
    setState({ owner: loader, items: [], loading: Boolean(loader) });
    if (!loader) return;
    const timer = delay ? window.setTimeout(() => void load(1), delay) : undefined;
    if (!delay) void load(1);
    return () => {
      window.clearTimeout(timer);
      request.current?.abort();
      request.current = undefined;
    };
  }, [loader, load, delay, revision]);

  const current = state.owner === loader ? state : undefined;
  const next = current?.next;
  const failed = current?.failed;
  return {
    reload,
    items: current?.items ?? [],
    loading: current?.loading ?? Boolean(loader),
    loadMore: next && !failed ? () => void load(next) : undefined,
    retry: failed ? () => void load(failed) : undefined
  };
}

export function optionId(item: { id: string }) { return item.id; }
