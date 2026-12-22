import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type { ReportRepeatRegionDefinition } from '../../../entities/reporting/definitionTypes';
import type { ReportScalar } from '../../../entities/reporting/formulaTypes';
import type { ReportRepeatRowView, ReportSnapshotView } from '../../../entities/reporting/snapshotTypes';
import type { ReportRegionPageLoader } from '../renderer/ReportRendererRegistry';

export type RegionPageState = { items: ReportRepeatRowView[]; pageNo: number; total: number; totalPages: number; loading: boolean; error?: string };
const PAGE_SIZE = 100;

export function useReportRegionPages(snapshot: ReportSnapshotView, regions: ReportRepeatRegionDefinition[], loader?: ReportRegionPageLoader) {
  const [pages, setPages] = useState<Record<string, RegionPageState>>({});
  const requests = useRef<Record<string, symbol>>({});
  const loadPage = useCallback(async (regionKey: string, pageNo: number) => {
    const request = Symbol(regionKey);
    requests.current[regionKey] = request;
    const total = Number(snapshot.regionResults[regionKey]?.rowCount ?? snapshot.manifest.repeatRegionRowCounts[regionKey] ?? snapshot.regionResults[regionKey]?.rows.length ?? 0);
    const state = { items: [], pageNo, total, totalPages: Math.max(1, Math.ceil(total / PAGE_SIZE)), loading: true };
    setPages((previous) => ({ ...previous, [regionKey]: state }));
    try {
      const page = loader ? await loader(regionKey, pageNo, PAGE_SIZE) : {
        items: (snapshot.regionResults[regionKey]?.rows ?? []).slice((pageNo - 1) * PAGE_SIZE, pageNo * PAGE_SIZE), total, pageNo, totalPages: Math.max(1, Math.ceil(total / PAGE_SIZE))
      };
      if (requests.current[regionKey] !== request) return;
      setPages((previous) => ({ ...previous, [regionKey]: { ...page, total: Number(page.total), totalPages: Number(page.totalPages), loading: false } }));
    } catch (caught) {
      if (requests.current[regionKey] !== request) return;
      setPages((previous) => ({ ...previous, [regionKey]: { ...state, loading: false, error: caught instanceof Error ? caught.message : '明细加载失败' } }));
    }
  }, [snapshot, loader]);
  useEffect(() => {
    requests.current = {};
    setPages({});
    for (const region of regions) void loadPage(region.regionKey, 1);
    return () => { requests.current = {}; };
  }, [regions, loadPage]);
  const pagedSnapshot = useMemo(() => {
    const regionResults: ReportSnapshotView['regionResults'] = {};
    for (const region of regions) {
      const original = snapshot.regionResults[region.regionKey];
      if (!original) continue;
      const rows = pages[region.regionKey]?.items ?? [];
      const groupsByValue = new Map<string, ReportRepeatRowView[]>();
      for (const row of rows) {
        const key = scalarKey(row.groupValue ?? (region.groupByField ? row.sourceValues[region.groupByField] : undefined));
        const groupRows = groupsByValue.get(key) ?? [];
        groupRows.push(row); groupsByValue.set(key, groupRows);
      }
      // Group summaries remain whole-result summaries even when a group spans pages.
      const groups = original.groups.flatMap((group) => {
        const groupRows = groupsByValue.get(scalarKey(group.groupValue)) ?? [];
        return groupRows.length ? [{ ...group, rows: groupRows }] : [];
      });
      regionResults[region.regionKey] = { ...original, rows, groups };
    }
    return { ...snapshot, regionResults };
  }, [snapshot, pages, regions]);
  return { snapshot: pagedSnapshot, pages, loadPage };
}

function scalarKey(value?: ReportScalar): string {
  return !value || value.type === 'NULL' ? 'NULL' : value.type === 'ERROR' ? `ERROR:${value.message}` : `${value.type}:${String(value.value)}`;
}
