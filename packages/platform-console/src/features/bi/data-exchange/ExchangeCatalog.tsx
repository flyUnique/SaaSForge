import { Alert, Button } from 'antd';
import { useCallback, useEffect, useState } from 'react';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';

type CatalogState<T> = { data?: T; error?: string; loading: boolean };

export function useExchangeCatalog<T>(enabled: boolean, request: () => Promise<T>) {
  const requests = useRequestEpoch();
  const [state, setState] = useState<CatalogState<T>>({ loading: enabled });
  const retry = useCallback(async (keepRows = false) => {
    const current = requests.begin('catalog');
    setState(previous => ({ loading: enabled, data: enabled && keepRows ? previous.data : undefined }));
    if (!enabled) return;
    try {
      const data = await request();
      if (current()) setState({ data, loading: false });
    } catch (cause) {
      if (current()) setState({ error: cause instanceof Error && cause.message || '请稍后再试', loading: false });
    }
  }, [enabled, request, requests]);
  useEffect(() => {
    void retry();
    return () => requests.invalidate('catalog');
  }, [retry, requests]);
  return { ...state, retry };
}

export function ExchangeCatalogFailure({ label, catalog }: {
  label: string;
  catalog: { error?: string; retry: () => Promise<void> };
}) {
  if (!catalog.error) return null;
  return <Alert type="warning" showIcon message={label + '加载失败'} description={catalog.error}
    action={<Button aria-label={'重试加载' + label} onClick={() => void catalog.retry()}>重试</Button>} />;
}
