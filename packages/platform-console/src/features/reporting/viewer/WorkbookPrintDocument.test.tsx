import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it } from 'vitest';
import type { ReportWorkbookViewDefinition } from '../../../entities/reporting/definitionTypes';
import type { ReportSnapshotView } from '../../../entities/reporting/snapshotTypes';
import { defaultReportCellStyle } from '../spreadsheet-canvas/reportWorkbookModel';
import { WorkbookPrintDocument } from './WorkbookPrintDocument';

afterEach(cleanup);
describe('WorkbookPrintDocument', () => {
  it('renders every row of both sheets without a virtual viewport and preserves status notes', () => {
    const definition = { title: '财务报表', resultSlots: [], workbook: { sheets: ['profit_loss', 'balance_sheet'].map(key => ({
      sheetKey: key, title: key, mergedRanges: [], cells: [{ cellKey: key, position: { sheetKey: key, rowIndex: 0, columnIndex: 0 },
        kind: 'FORMULA', valueType: 'NUMBER', style: { ...defaultReportCellStyle(), numberFormat: '#,##0.00' } }],
      repeatRegions: [{ regionKey: key, datasetKey: 'data', rowAlias: 'row', maximumRows: 1000, overflowPolicy: 'SHIFT_DOWN', itemBand: { startRowIndex: 0, endRowIndex: 0 } }]
    })) } } as ReportWorkbookViewDefinition;
    const snapshot = { id: 'secret_snapshot_id', manifest: { executedAt: '2026-09-10T00:00:00Z' }, cellValues: {}, regionResults: Object.fromEntries(
      ['profit_loss', 'balance_sheet'].map(key => [key, { regionKey: key, groups: [], regionAggregates: {}, rows: Array.from({ length: 150 }, (_, index) => ({
        rowIndex: index, rowKey: { type: 'TEXT', value: String(index) }, sourceValues: {}, calculatedCells: { [key]: { type: 'NUMBER', value: '9007199254740993.12' } }
      })) }])) } as unknown as ReportSnapshotView;
    const { container } = render(<WorkbookPrintDocument definition={definition} snapshot={snapshot} annotation={{ text: '需重新试算', version: 'state_2' }} />);
    expect(container.querySelectorAll('[data-print-sheet]')).toHaveLength(2);
    expect(container.querySelectorAll('tbody tr')).toHaveLength(300);
    expect(screen.getAllByText('9,007,199,254,740,993.12')).toHaveLength(300);
    expect(screen.getAllByText('需重新试算')).toHaveLength(2);
    expect(screen.queryByText('secret_snapshot_id')).not.toBeInTheDocument();
    expect(container.querySelector('.spreadsheet-viewer-virtual-spacer')).toBeNull();
  });
});
