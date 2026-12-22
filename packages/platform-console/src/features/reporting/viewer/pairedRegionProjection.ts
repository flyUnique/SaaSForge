import type { ProjectedRow } from './snapshotWorkbookProjection';

/** Joins already calculated row streams; missing side cells are filled by workbook layout. */
export function pairProjectedRows(left: ProjectedRow[], right: ProjectedRow[]): ProjectedRow[] {
  const rows = new Map<number, ProjectedRow>();
  for (const row of [...left, ...right]) {
    const existing = rows.get(row.displayRowIndex);
    if (!existing) rows.set(row.displayRowIndex, { ...row, cells: [...row.cells] });
    else {
      existing.key = `${existing.key}:${row.key}`;
      existing.height = existing.height == null ? row.height : Math.max(existing.height, row.height ?? 0);
      existing.cells.push(...row.cells);
    }
  }
  return [...rows.values()].sort((a, b) => a.displayRowIndex - b.displayRowIndex);
}
