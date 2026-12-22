import { useCallback, useEffect, useState } from 'react';
import type { CachePolicyPublication, CachePolicyRecord, CacheRuntime, CacheScene } from '../../entities/cache/types';
import type { MetadataScope } from '../../entities/metadata-change/types';
import { getCacheRuntime, listCachePolicies, listCachePolicyPublications, listCacheScenes } from '../../shared/api/cacheApi';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';

type Catalog = {
  scenes: CacheScene[];
  policies: CachePolicyRecord[];
  publications: CachePolicyPublication[];
};

type Read<T> = {
  scope: MetadataScope;
  loading: boolean;
  data?: T;
  error?: string;
};

/** Policy contents and publication versions belong together. Node observations can fail independently. */
export function useCachePolicyData(scope: MetadataScope, canRuntime: boolean) {
  const requests = useRequestEpoch();
  const [catalog, setCatalog] = useState<Read<Catalog>>();
  const [runtime, setRuntime] = useState<Read<CacheRuntime>>();
  const active = catalog?.scope === scope ? catalog : undefined;

  const loadCatalog = useCallback(async (saved?: Catalog) => {
    const current = requests.begin('catalog');
    setCatalog({ scope, loading: true, data: saved });
    try {
      const [scenes, policies, publications] = await Promise.all([
        saved?.scenes ?? listCacheScenes(),
        listCachePolicies(scope),
        listCachePolicyPublications(scope)
      ]);
      if (current()) setCatalog({ scope, loading: false, data: { scenes, policies, publications } });
    } catch {
      if (current()) setCatalog({
        scope, loading: false, data: saved,
        error: saved ? '操作已保存，状态刷新失败，请刷新状态' : '缓存策略加载失败'
      });
    }
  }, [requests, scope]);

  const loadRuntime = useCallback(async () => {
    const current = requests.begin('runtime');
    if (!canRuntime) {
      setRuntime(undefined);
      return;
    }
    setRuntime({ scope, loading: true });
    try {
      const data = await getCacheRuntime(scope);
      if (current()) setRuntime({ scope, loading: false, data });
    } catch {
      if (current()) setRuntime({ scope, loading: false, error: '节点应用状态加载失败' });
    }
  }, [canRuntime, requests, scope]);

  useEffect(() => { void loadCatalog(); }, [loadCatalog]);
  useEffect(() => { void loadRuntime(); }, [loadRuntime]);

  return {
    policies: active?.data?.policies ?? [],
    publications: active?.data?.publications ?? [],
    scenes: active?.data?.scenes ?? [],
    loading: active?.loading ?? true,
    catalogError: active?.error,
    runtime: canRuntime && runtime?.scope === scope ? runtime : undefined,
    loadRuntime,
    reload: () => loadCatalog(),
    refreshRecords: () => loadCatalog(active?.data)
  };
}
