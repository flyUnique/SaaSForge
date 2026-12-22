import { useEffect, useState } from 'react';
import { listFileParseTools, type FileParseToolCapability, type FileParseToolOption } from '../../../shared/api/fileParsingToolFlowApi';
import { getAuthSessionVersion } from '../../../shared/api/authSessionStorage';
import { ApiError } from '../../../shared/api/httpClient';
import type { PageResult } from '../../../shared/api/pageTypes';
import { usePaginationState } from '../../../shared/hooks/usePaginationState';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import type { FileParseStageCode } from '../../../entities/file-parsing/types';

export type ToolCatalogFilters = { stageCode?: FileParseStageCode; capability?: FileParseToolCapability };
export function useFileParseToolCatalog(identity: string) {
  const [filters, setFilters] = useState<ToolCatalogFilters>({});
  const pagination = usePaginationState();
  const [revision, setRevision] = useState(0);
  const [selected, setSelected] = useState<FileParseToolOption>();
  const requests = useRequestEpoch();
  const { pageNo, pageSize } = pagination.pageQuery;
  const queryKey = JSON.stringify([identity, filters, pageNo, pageSize, revision]);
  const [result, setResult] = useState<{ key: string; data?: PageResult<FileParseToolOption>; error?: string; loading: boolean }>({ key: '', loading: true });
  useEffect(() => {
    const current = requests.begin('catalog');
    const controller = new AbortController();
    const session = getAuthSessionVersion();
    const valid = () => current() && !controller.signal.aborted && session === getAuthSessionVersion();
    setSelected(undefined);
    setResult({ key: queryKey, loading: true });
    void listFileParseTools(filters.stageCode, pageNo, controller.signal, filters.capability, pageSize).then(data => {
      if (valid()) setResult({ key: queryKey, data, loading: false });
    }).catch((error: unknown) => {
      if (valid()) setResult({ key: queryKey, loading: false, error: error instanceof ApiError && error.status === 403
        ? '目录无访问权限，请检查文件解析配置读取权限' : error instanceof Error ? error.message : '工具目录加载失败，请重试' });
    });
    return () => { controller.abort(); };
  }, [queryKey, requests, filters, pageNo, pageSize]);
  const clear = () => { requests.invalidate('catalog'); setSelected(undefined); };
  return {
    filters, pageNo, pageSize,
    ...(result.key === queryKey ? result : { loading: true, data: undefined, error: undefined }),
    selected: result.key === queryKey && !result.loading ? selected : undefined,
    select: setSelected,
    applyFilters(next: ToolCatalogFilters) { clear(); pagination.setPage(1); setFilters(next); setRevision(value => value + 1); },
    onPageChange(nextPage: number, nextSize: number) { clear(); pagination.onTablePageChange(nextPage, nextSize); },
    reload() { clear(); setRevision(value => value + 1); }
  };
}
