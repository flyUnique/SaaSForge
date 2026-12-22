import { useEffect, useMemo, useState } from 'react';
import type { ReportDefinitionPayload } from '../../../../entities/reporting/definitionTypes';
import { ApiError } from '../../../../shared/api/httpClient';
import type { PageResult } from '../../../../shared/api/pageTypes';
import { reportingApi, type ReportCatalogDataset } from '../../../../shared/api/reportingApi';

type CatalogPage = PageResult<ReportCatalogDataset>;
type CheckedBindings = {
  page: CatalogPage;
  ids: string;
  reportId?: string;
  reportVersionId?: string;
  datasets: ReportCatalogDataset[];
  failures: string[];
};

function lookupFailure(reason: unknown) {
  if (reason instanceof ApiError) {
    if (reason.kind === 'permission') return '无权查看此版本';
    if (reason.status === 404 || reason.code === 'BI_DEPENDENCY_UNAVAILABLE') return '版本不存在或已不可用';
  }
  return '暂时无法核对版本';
}

async function resolveBinding(id: string, reportId?: string, reportVersionId?: string) {
  try {
    return await reportingApi.getCatalogDataset(id);
  } catch (error) {
    if (reportId && reportVersionId && error instanceof ApiError
      && error.code === 'BI_DEPENDENCY_UNAVAILABLE' && error.kind !== 'permission' && error.kind !== 'auth') {
      return reportingApi.getBoundCatalogDataset(reportId, reportVersionId, id);
    }
    throw error;
  }
}

export function useReportDatasetCatalog(definition?: ReportDefinitionPayload, reportId?: string, reportVersionId?: string) {
  const [page, setPage] = useState<CatalogPage>();
  const [failure, setFailure] = useState<unknown>();
  const [attempt, setAttempt] = useState(0);
  const [checked, setChecked] = useState<CheckedBindings>();
  useEffect(() => {
    let active = true;
    setFailure(undefined);
    setPage(undefined);
    void reportingApi.listCatalogDatasets().then(result => {
      if (active) setPage(result);
    }).catch((caught: unknown) => {
      if (active) setFailure(caught);
    });
    return () => { active = false; };
  }, [attempt]);

  // Only inspect exact versions missing from the authorized page, never fall back to a newer revision.
  const missing = definition?.datasets.map(binding => binding.datasetVersionId)
    .filter(id => id && !page?.items.some(dataset => dataset.datasetVersionId === id)) ?? [];
  const ids = [...new Set(missing)].sort().join(',');
  useEffect(() => {
    if (!ids || !page) return;
    let active = true;
    const versions = ids.split(',');
    void Promise.allSettled(versions.map(id => resolveBinding(id, reportId, reportVersionId))).then(results => {
      if (!active) return;
      setChecked({
        page, ids, reportId, reportVersionId,
        datasets: results.flatMap(result => result.status === 'fulfilled' ? [result.value] : []),
        failures: results.flatMap((result, index) => result.status === 'rejected'
          ? ['数据集版本 ' + versions[index] + ' · ' + lookupFailure(result.reason)] : [])
      });
    });
    return () => { active = false; };
  }, [ids, page, reportId, reportVersionId]);

  const resolved = checked?.page === page && checked?.ids === ids
    && checked.reportId === reportId && checked.reportVersionId === reportVersionId ? checked : undefined;
  const datasets = useMemo(() => [...(page?.items ?? []), ...(resolved?.datasets ?? [])], [page, resolved]);
  return {
    page, datasets, failure,
    checking: Boolean(ids && !failure && !resolved),
    failures: resolved?.failures ?? [],
    retry: () => setAttempt(value => value + 1)
  };
}
