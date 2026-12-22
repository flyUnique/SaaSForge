import { useEffect, useState } from 'react';
import type { ReportWorkbookDocument } from '../../../entities/reporting/definitionTypes';
import type { ReportSnapshotView } from '../../../entities/reporting/snapshotTypes';
import type { ReportRegionPageLoader } from '../renderer/ReportRendererRegistry';
import { loadCompleteWorkbook, WorkbookBudgetExceeded } from './loadCompleteWorkbook';

export function useCompleteWorkbook(workbook: ReportWorkbookDocument, snapshot: ReportSnapshotView,
  loader: ReportRegionPageLoader | undefined, enabled: boolean) {
  const [attempt, setAttempt] = useState(0);
  const [state, setState] = useState<{ source: ReportSnapshotView; complete?: ReportSnapshotView; error?: string; budgetExceeded?: boolean }>();
  useEffect(() => {
    const controller = new AbortController();
    setState(undefined);
    if (enabled) void loadCompleteWorkbook(workbook, snapshot, loader, controller.signal,
      { maximumRows: 5000, maximumSheetRows: 2000 }).then(complete => {
      if (!controller.signal.aborted) setState({ source: snapshot, complete });
    }).catch(caught => {
      if (!controller.signal.aborted) setState({ source: snapshot, error: caught instanceof Error ? caught.message : '完整明细加载失败', budgetExceeded: caught instanceof WorkbookBudgetExceeded });
    });
    return () => controller.abort();
  }, [workbook, snapshot, loader, enabled, attempt]);
  const current = state?.source === snapshot ? state : undefined;
  return { ...current, loading: enabled && !current, retry: () => setAttempt(value => value + 1) };
}
