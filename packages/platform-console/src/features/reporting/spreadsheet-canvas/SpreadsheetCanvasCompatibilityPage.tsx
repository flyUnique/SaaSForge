import { Button } from 'antd';
import { useState } from 'react';

import type { ReportCanvasEvent } from '../../../entities/reporting/canvasTypes';
import type { ReportWorkbookDocument } from '../../../entities/reporting/definitionTypes';
import { SpreadsheetCanvasHost } from './SpreadsheetCanvasHost';
import { createReportCanvas } from '../designer/reportWorkspaceModules';
import { useReportWorkspaceModule } from '../designer/useReportWorkspaceModule';
import { applyReportCanvasCommand } from './reportWorkbookModel';

export function SpreadsheetCanvasCompatibilityPage() {
  const canvas = useReportWorkspaceModule(createReportCanvas, '工作簿画布', 'compatibility');
  const adapter = canvas.value;
  const [events, setEvents] = useState<ReportCanvasEvent[]>([]);
  const [document, setDocument] = useState(testWorkbook);
  const [univerMergedRangeCount, setUniverMergedRangeCount] = useState(0);
  if (!adapter) return <main>{canvas.fallback}</main>;
  const selection = adapter.getSelection();
  const actionRange = { startRowIndex: 0, startColumnIndex: 0, endRowIndex: 0, endColumnIndex: 1 };

  return (
    <main style={{ height: '100vh', padding: 16 }}>
      <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8, marginBottom: 8 }}>
        <Button onClick={() => adapter.execute({ type: 'MERGE_RANGE', sheetKey: 'sheet_1', range: actionRange })}>合并单元格</Button>
        <Button onClick={() => {
          adapter.freezeFirstRow();
          setDocument((current) => ({ ...current, sheets: current.sheets.map((sheet) => sheet.sheetKey === 'sheet_1' ? { ...sheet, freeze: { startRow: 1, startColumn: 0, ySplit: 1, xSplit: 0 } } : sheet) }));
        }}>冻结首行</Button>
        <Button onClick={() => adapter.execute({
          type: 'COPY_RANGE',
          sheetKey: 'sheet_1',
          from: actionRange,
          to: { rowIndex: 1, columnIndex: 0 },
          keyPrefix: 'copy'
        })}>复制区域</Button>
      </div>
      <output data-testid="report-cell-key">{selection.activeCellKey}</output>
      <output data-testid="report-canvas-events">{events.map((event) => event.type === 'COMMAND_APPLIED' ? event.command.type : event.type).join(',')}</output>
      <output data-testid="report-merged-range-count">{document.sheets[0].mergedRanges.length}</output>
      <output data-testid="report-univer-merged-range-count">{univerMergedRangeCount}</output>
      <output data-testid="report-cell-count">{document.sheets[0].cells.length}</output>
      <output data-testid="report-formula-count">{document.sheets[0].cells.filter(cell => cell.kind === 'FORMULA').length}</output>
      <div style={{ height: 'calc(100% - 64px)' }}>
        <SpreadsheetCanvasHost adapter={adapter} onMountFailure={canvas.onMountFailure} document={document} onEvent={(event) => {
          setEvents((current) => [...current, event]);
          if (event.type === 'COMMAND_APPLIED') {
            setUniverMergedRangeCount(adapter.getDebugCanvasState(event.command.type === 'SELECT' ? event.command.selection.sheetKey : event.command.sheetKey)?.mergedRangeCount ?? 0);
            setDocument((current) => applyReportCanvasCommand(current, event.command));
          }
        }} />
      </div>
    </main>
  );
}

const testWorkbook: ReportWorkbookDocument = {
  sheets: [{
    sheetKey: 'sheet_1',
    title: 'Compatibility',
    cells: [{
      cellKey: 'revenue',
      position: { sheetKey: 'sheet_1', rowIndex: 0, columnIndex: 0 },
      kind: 'VALUE',
      valueType: 'NUMBER',
      literal: { type: 'NUMBER', value: 100 },
      style: {
        bold: true,
        italic: false,
        horizontalAlignment: 'RIGHT',
        verticalAlignment: 'MIDDLE',
        border: 'THIN',
        fill: 'BLUE',
        visible: true
      }
    }, {
      cellKey: 'expense',
      position: { sheetKey: 'sheet_1', rowIndex: 0, columnIndex: 1 },
      kind: 'VALUE',
      valueType: 'NUMBER',
      literal: { type: 'NUMBER', value: 40 },
      style: {
        bold: false,
        italic: false,
        horizontalAlignment: 'RIGHT',
        verticalAlignment: 'MIDDLE',
        border: 'THIN',
        fill: 'NONE',
        visible: true
      }
    }],
    mergedRanges: [],
    repeatRegions: []
  }]
};
