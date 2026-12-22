import type { ReportWorkbookDocument } from '../../../entities/reporting/definitionTypes';
import type { ReportScalar } from '../../../entities/reporting/formulaTypes';
import type { ReportRepeatRowView, ReportSnapshotView } from '../../../entities/reporting/snapshotTypes';
import type { ReportRegionPageLoader } from '../renderer/ReportRendererRegistry';
import { projectSnapshotToWorkbook } from './snapshotWorkbookProjection';

export type WorkbookLoadBudget = { maximumBytes?: number; maximumRows?: number; maximumSheetRows?: number };
export class WorkbookBudgetExceeded extends Error {
  constructor() { super('报表超出完整展示预算，请使用异步 PDF 导出'); }
}

/** Every response comes through a loader pinned by its caller to the same snapshot. */
export async function loadCompleteWorkbook(workbook: ReportWorkbookDocument, snapshot: ReportSnapshotView,
  loader: ReportRegionPageLoader | undefined, signal: AbortSignal, budget: WorkbookLoadBudget = {}): Promise<ReportSnapshotView> {
  const maximumRows = budget.maximumRows ?? 5000;
  const maximumBytes = budget.maximumBytes ?? 20 * 1024 * 1024;
  let bytes = 0;
  const check = (value?: unknown) => {
    signal.throwIfAborted();
    if (value !== undefined) bytes += new TextEncoder().encode(JSON.stringify(value)).byteLength;
    if (bytes > maximumBytes) throw new WorkbookBudgetExceeded();
  };
  check(snapshot);
  const results: ReportSnapshotView['regionResults'] = {};
  for (const sheet of workbook.sheets) {
    for (const region of sheet.repeatRegions) {
      const original = snapshot.regionResults[region.regionKey];
      if (!original) throw new Error('报表区域结果不完整');
      const total = Number(original.rowCount ?? snapshot.manifest.repeatRegionRowCounts[region.regionKey] ?? original.rows.length);
      if (!Number.isSafeInteger(total) || total < 0) throw new Error('报表区域行数不完整');
      if (total > maximumRows * 2) throw new WorkbookBudgetExceeded();
      const rows: ReportRepeatRowView[] = [];
      const identities = new Set<number>();
      for (let pageNo = 1; rows.length < total; pageNo++) {
        check();
        const page = loader ? await loader(region.regionKey, pageNo, 100) : {
          items: original.rows.slice((pageNo - 1) * 100, pageNo * 100), total, pageNo
        };
        check(page);
        if (page.pageNo !== pageNo || Number(page.total) !== total || page.items.length !== Math.min(100, total - rows.length)) {
          throw new Error('报表分页结果不完整，请重新加载');
        }
        for (const row of page.items) {
          if (identities.has(row.rowIndex)) throw new Error('报表分页结果不完整：重复行');
          identities.add(row.rowIndex);
          rows.push(row);
        }
      }
      const groupRows = new Map<string, ReportRepeatRowView[]>();
      for (const row of rows) {
        const key = scalarKey(row.groupValue ?? (region.groupByField ? row.sourceValues[region.groupByField] : undefined));
        const current = groupRows.get(key) ?? []; current.push(row); groupRows.set(key, current);
      }
      const groups = original.groups.map(group => {
        const included = groupRows.get(scalarKey(group.groupValue)) ?? [];
        if (group.rowCount !== undefined && Number(group.rowCount) !== included.length) throw new Error('报表分组结果不完整');
        return { ...group, rows: included };
      });
      if (region.groupByField && groups.reduce((sum, group) => sum + group.rows.length, 0) !== total) throw new Error('报表分组结果不完整');
      results[region.regionKey] = { ...original, rows, groups };
    }
  }
  check();
  const complete = { ...snapshot, regionResults: results };
  const sheets = projectSnapshotToWorkbook(workbook, complete).sheets;
  if (sheets.reduce((sum, sheet) => sum + sheet.rows.length, 0) > maximumRows
      || sheets.some(sheet => sheet.rows.length > (budget.maximumSheetRows ?? maximumRows))) throw new WorkbookBudgetExceeded();
  return complete;
}

function scalarKey(value: ReportScalar | undefined): string {
  return !value || value.type === 'NULL' ? 'NULL' : value.type === 'ERROR' ? `ERROR:${value.code}` : `${value.type}:${String(value.value)}`;
}
