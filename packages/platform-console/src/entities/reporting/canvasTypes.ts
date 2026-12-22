import type { ReportCellDefinition, ReportCellPosition, ReportCellStyle } from './definitionTypes';
import type { ReportExpression, ReportScalar } from './formulaTypes';

export type ReportGridRange = {
  startRowIndex: number;
  startColumnIndex: number;
  endRowIndex: number;
  endColumnIndex: number;
};

export type ReportCanvasSelection = {
  sheetKey: string;
  range: ReportGridRange;
  activeCellKey?: string;
};

export type ReportCanvasCellHighlight = {
  sheetKey: string;
  cellKey: string;
  kind: 'FORMULA_DEPENDENCY';
};

export type ReportCanvasCellEditCommand =
  | { type: 'SET_CELL_VALUE'; sheetKey: string; position: Omit<ReportCellPosition, 'sheetKey'>; value: ReportScalar | null }
  | { type: 'SET_CELL_EXPRESSION'; sheetKey: string; cellKey: string; expression: ReportExpression | null; valueType?: ReportCellDefinition['valueType'] };

export type ReportCanvasCommand =
  | ReportCanvasCellEditCommand
  | { type: 'SELECT'; selection: ReportCanvasSelection }
  | { type: 'MOVE_CELL'; sheetKey: string; cellKey: string; to: ReportCellPosition }
  | { type: 'RESIZE_COLUMN'; sheetKey: string; columnIndex: number; width: number }
  | { type: 'RESIZE_ROW'; sheetKey: string; rowIndex: number; height: number }
  | { type: 'MERGE_RANGE'; sheetKey: string; range: ReportGridRange }
  | { type: 'UNMERGE_RANGE'; sheetKey: string; range: ReportGridRange }
  | { type: 'SET_CELL_STYLE'; sheetKey: string; cellKey: string; style: ReportCellStyle }
  | { type: 'BATCH_CELL_EDITS'; sheetKey: string; edits: ReportCanvasCellEditCommand[] }
  | {
    type: 'COPY_RANGE';
    sheetKey: string;
    from: ReportGridRange;
    to: { rowIndex: number; columnIndex: number };
    keyPrefix: string;
  };

export type ReportCanvasEvent =
  | { type: 'SELECTION_CHANGED'; selection: ReportCanvasSelection }
  | { type: 'COMMAND_APPLIED'; command: ReportCanvasCommand }
  | { type: 'UNSUPPORTED_COMMAND'; reason: 'UNIVER_COMMAND_NOT_MAPPED' | 'UNIVER_FORMULA_NOT_MAPPED' };
