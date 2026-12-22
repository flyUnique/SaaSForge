import type { ReportScalar } from '../../../entities/reporting/formulaTypes';
import type { ReportTablePageRow } from '../../../entities/reporting/snapshotTypes';

export function scalarText(value: ReportScalar | null | undefined): string {
  if (value === null || value === undefined || value.type === 'NULL') return '';
  if (value.type === 'ERROR') return value.message;
  return String(value.value);
}

export function tableRowValues(row: ReportTablePageRow): Record<string, ReportScalar> {
  if ('values' in row && row.values !== undefined) return row.values;
  return { ...row.sourceValues, ...row.calculatedCells };
}

export function humanizeKey(key: string): string {
  return key.replace(/[_-]+/g, ' ').trim() || key;
}

export function scalarClassName(value: ReportScalar | null | undefined): string {
  if (value?.type === 'NUMBER') return 'spreadsheet-viewer-cell--number';
  if (value?.type === 'DATE') return 'spreadsheet-viewer-cell--date';
  if (value?.type === 'BOOLEAN') return 'spreadsheet-viewer-cell--boolean';
  if (value?.type === 'ERROR') return 'spreadsheet-viewer-cell--error';
  return 'spreadsheet-viewer-cell--text';
}
