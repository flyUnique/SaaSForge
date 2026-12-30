import { Alert, Button } from 'antd';
import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import type { FocusEvent, RefObject } from 'react';
import { restoreOverlayFocus } from '../../../shared/utils/overlayFocus';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';

type CatalogState<T> = { request: () => Promise<T>; data?: T; error?: string; loading: boolean };

export function useExchangeCatalog<T>(enabled: boolean, request: () => Promise<T>) {
  const requests = useRequestEpoch();
  const target = enabled ? request : undefined;
  const visible = useRef(target);
  const [state, setState] = useState<CatalogState<T>>();

  useLayoutEffect(() => {
    visible.current = target;
    return () => {
      visible.current = undefined;
      requests.invalidate('catalog');
    };
  }, [requests, target]);

  const retry = useCallback(async (keepRows = false) => {
    const load = visible.current;
    if (!load) return;
    const current = requests.begin('catalog');
    setState(previous => ({
      request: load, loading: true, data: keepRows && previous?.request === load ? previous.data : undefined
    }));
    try {
      const data = await load();
      if (current()) setState({ request: load, data, loading: false });
    } catch (cause) {
      if (current()) setState({ request: load, error: cause instanceof Error && cause.message || '请稍后再试', loading: false });
    }
  }, [requests]);

  useEffect(() => {
    if (target) void retry();
    else setState(undefined);
  }, [retry, target]);

  // The pager must see the new page as loading before its first layout effect.
  // Otherwise it restores focus to the previous controls just as those rows unmount.
  const result = target && state?.request === target ? state : undefined;
  return { data: result?.data, error: result?.error, loading: enabled && (result?.loading ?? true), retry };
}

type CatalogFailure = { error?: string; retry: () => Promise<void>; retryRef?: RefObject<HTMLButtonElement> };

/** Keep a failed page reachable when its table, including the focused pager, is replaced by an alert. */
export function useExchangeListRecovery({ error, loading, retry }: CatalogFailure & { loading: boolean }) {
  const region = useRef<HTMLDivElement>(null);
  const table = useRef<HTMLElement | null>(null);
  const retryRef = useRef<HTMLButtonElement>(null);

  function onFocusCapture(event: FocusEvent<HTMLDivElement>) {
    table.current = event.target.closest('[data-table-viewport]');
  }

  useLayoutEffect(() => {
    if (!error || !table.current) return;
    const prior = table.current;
    table.current = null;
    if (!prior.isConnected && prior.ownerDocument.activeElement === prior.ownerDocument.body) {
      restoreOverlayFocus(() => retryRef.current);
    }
  }, [error]);

  function reload() {
    region.current?.focus({ preventScroll: true });
    return retry();
  }

  return {
    region: { ref: region, tabIndex: -1, 'aria-busy': loading, onFocusCapture },
    failure: { error, retryRef, retry: reload }
  };
}

export function ExchangeCatalogFailure({ label, catalog }: { label: string; catalog: CatalogFailure }) {
  if (!catalog.error) return null;
  return <Alert type="warning" showIcon message={label + '加载失败'} description={catalog.error}
    action={<Button ref={catalog.retryRef} aria-label={'重试加载' + label} onClick={() => void catalog.retry()}>重试</Button>} />;
}
