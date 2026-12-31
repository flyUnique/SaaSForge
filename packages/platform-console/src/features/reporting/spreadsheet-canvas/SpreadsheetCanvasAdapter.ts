import type { ReportCanvasCellHighlight, ReportCanvasCommand, ReportCanvasEvent, ReportCanvasSelection } from '../../../entities/reporting/canvasTypes';
import type { ReportWorkbookDocument } from '../../../entities/reporting/definitionTypes';

export interface SpreadsheetCanvasAdapter {
  focusGrid?(): void;
  cancelGridFocus?(): void;
  isCellEditing?(): boolean;
  setReadOnly?(readOnly: boolean): void;
  mount(container: HTMLElement, document: ReportWorkbookDocument): void;
  applyDocument(document: ReportWorkbookDocument): void;
  applyHighlights(highlights: ReportCanvasCellHighlight[]): void;
  getSelection(): ReportCanvasSelection;
  execute(command: ReportCanvasCommand): void;
  subscribe(listener: (event: ReportCanvasEvent) => void): () => void;
  dispose(): void;
}

export const initialReportGridSize = { rows: 100, columns: 26 };
