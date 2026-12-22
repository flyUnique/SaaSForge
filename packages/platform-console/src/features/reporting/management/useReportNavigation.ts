import { useMemo } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';

import type { ReportDefinitionSummary } from '../../../entities/reporting/definitionTypes';
import { DEFAULT_PAGE_QUERY } from '../../../shared/api/pageTypes';
import { captureListSource, readListSource } from '../../../shared/utils/listReturn';
import {
  readExecutionQuery, readResourceQuery, readScheduleQuery, readSnapshotListQuery, reportsListPath,
  writeExecutionQuery, writeResourceQuery, writeScheduleQuery, writeSnapshotListQuery
} from './snapshotListQuery';
import { cleanFilters } from './useReportList';

export function useReportNavigation() {
  const location = useLocation();
  const navigate = useNavigate();
  const search = useMemo(() => new URLSearchParams(location.search), [location.search]);
  const queries = useMemo(() => ({
    resources: cleanFilters(readResourceQuery(search)),
    executions: cleanFilters(readExecutionQuery(search)),
    schedules: cleanFilters(readScheduleQuery(search)),
    snapshots: cleanFilters(readSnapshotListQuery(search))
  }), [search]);
  const scrollY = location.state?.listRestoreScrollY;

  function update(write: (next: URLSearchParams) => void) {
    const next = new URLSearchParams(search);
    write(next);
    navigate({ pathname: location.pathname, search: next.toString(), hash: location.hash }, { replace: true });
  }

  function list<K extends keyof typeof queries>(tab: K, write: (next: URLSearchParams, value: typeof queries[K]) => void) {
    return {
      appliedQuery: queries[tab],
      restoreScrollY: scrollY,
      onQueryChange: (value: typeof queries[K]) => update(next => write(next, value))
    };
  }

  function open(path: string) {
    const source = captureListSource(location);
    if (source.href === reportsListPath && !source.scrollY) navigate(path);
    else navigate(path, { state: { listSource: source } });
  }

  function records(tab: 'executions' | 'snapshots' | 'schedules', reportId: string, status?: 'FAILED') {
    update(next => {
      next.set('tab', tab);
      const query = { ...DEFAULT_PAGE_QUERY, reportDefinitionId: reportId };
      if (tab === 'executions') writeExecutionQuery(next, { ...query, status });
      else if (tab === 'snapshots') writeSnapshotListQuery(next, query);
      else writeScheduleQuery(next, query);
    });
  }

  return {
    requestedTab: search.get('tab'),
    changeTab: (key: string) => update(next => key === 'resources' ? next.delete('tab') : next.set('tab', key)),
    resources: list('resources', writeResourceQuery),
    executions: list('executions', writeExecutionQuery),
    schedules: list('schedules', writeScheduleQuery),
    snapshots: list('snapshots', writeSnapshotListQuery),
    records,
    openDraft: (report: Pick<ReportDefinitionSummary, 'id'>) => open(`${reportsListPath}/${report.id}/designer`),
    openPublished: (report: ReportDefinitionSummary) => open(`${reportsListPath}/${encodeURIComponent(report.code)}/published-designer`),
    openViewer: (report: ReportDefinitionSummary) => open(`${reportsListPath}/${encodeURIComponent(report.code)}/viewer`),
    openSnapshot: (id: string) => open(`${reportsListPath}/snapshots/${id}/viewer`)
  };
}

export function useReportReturn() {
  const location = useLocation();
  const navigate = useNavigate();
  const source = readListSource(location.state?.listSource, reportsListPath);
  return {
    back: () => source ? navigate(source.href, { state: { listRestoreScrollY: source.scrollY } }) : navigate(reportsListPath),
    viewer: (code: string) => navigate(`${reportsListPath}/${encodeURIComponent(code)}/viewer`,
      { replace: true, state: source ? { listSource: source } : undefined }),
    draft: (id: string, replace = false) => {
      const path = `${reportsListPath}/${id}/designer`;
      if (source) navigate(path, { replace, state: { listSource: source } });
      else if (replace) navigate(path, { replace: true });
      else navigate(path);
    }
  };
}
