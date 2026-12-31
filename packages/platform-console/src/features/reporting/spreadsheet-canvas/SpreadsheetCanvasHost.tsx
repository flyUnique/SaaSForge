import { Button } from 'antd';
import { useEffect, useId, useRef } from 'react';

import type { ReportCanvasCellHighlight, ReportCanvasEvent } from '../../../entities/reporting/canvasTypes';
import type { ReportWorkbookDocument } from '../../../entities/reporting/definitionTypes';
import type { SpreadsheetCanvasAdapter } from './SpreadsheetCanvasAdapter';
import './SpreadsheetCanvasHost.css';

type SpreadsheetCanvasHostProps = {
  adapter: SpreadsheetCanvasAdapter;
  document: ReportWorkbookDocument;
  highlightedCells?: ReportCanvasCellHighlight[];
  readOnly?: boolean;
  onEvent: (event: ReportCanvasEvent) => void;
  onMountFailure?: () => void;
};

const emptyHighlights: ReportCanvasCellHighlight[] = [];

export function SpreadsheetCanvasHost({ adapter, document, highlightedCells = emptyHighlights, readOnly = false, onEvent, onMountFailure }: SpreadsheetCanvasHostProps) {
  const containerRef = useRef<HTMLDivElement>(null);
  const entryRef = useRef<HTMLButtonElement>(null);
  const hintId = useId();
  const documentRef = useRef(document);
  const highlightedCellsRef = useRef(highlightedCells);
  const onEventRef = useRef(onEvent);
  const failureRef = useRef(onMountFailure);
  const appliedHighlightsRef = useRef<ReportCanvasCellHighlight[]>();
  failureRef.current = onMountFailure;
  const appliedDocumentRef = useRef<ReportWorkbookDocument>();
  const readOnlyRef = useRef(readOnly);
  const appliedReadOnlyRef = useRef<boolean>();
  documentRef.current = document;
  highlightedCellsRef.current = highlightedCells;
  onEventRef.current = onEvent;
  readOnlyRef.current = readOnly;

  useEffect(() => {
    const container = containerRef.current;
    if (container === null) {
      return undefined;
    }
    // The native grid handles Escape on document capture and clears its editing flag
    // there. Check first so cancelling a cell edit never exits the sheet as well.
    function exitGrid(event: KeyboardEvent) {
      if (event.key !== 'Escape' || !entryRef.current || event.isComposing || event.defaultPrevented ||
          event.repeat || event.ctrlKey || event.metaKey || event.altKey || event.shiftKey ||
          !(event.target instanceof HTMLElement) || !container?.contains(event.target) ||
          !event.target.matches('canvas, [contenteditable="true"]') || adapter.isCellEditing?.()) return;
      event.preventDefault();
      event.stopPropagation();
      entryRef.current.focus();
    }
    if (adapter.focusGrid) window.addEventListener('keydown', exitGrid, true);
    let unsubscribe: (() => void) | undefined;
    function release() {
      window.removeEventListener('keydown', exitGrid, true);
      appliedDocumentRef.current = undefined;
      appliedReadOnlyRef.current = undefined;
      appliedHighlightsRef.current = undefined;
      unsubscribe?.();
      adapter.dispose();
    }
    try {
      unsubscribe = adapter.subscribe((event) => onEventRef.current(event));
      adapter.setReadOnly?.(readOnlyRef.current);
      appliedReadOnlyRef.current = readOnlyRef.current;
      adapter.mount(container, documentRef.current);
      appliedDocumentRef.current = documentRef.current;
      adapter.applyHighlights(highlightedCellsRef.current);
      appliedHighlightsRef.current = highlightedCellsRef.current;
      onEventRef.current({ type: 'SELECTION_CHANGED', selection: adapter.getSelection() });
      return release;
    } catch (error) {
      release();
      if (!failureRef.current) throw error;
      failureRef.current();
    }
  }, [adapter]);

  useEffect(() => {
    if (!appliedDocumentRef.current || appliedDocumentRef.current === document) {
      return;
    }
    appliedDocumentRef.current = document;
    adapter.applyDocument(document);
    adapter.applyHighlights(highlightedCellsRef.current);
    appliedHighlightsRef.current = highlightedCellsRef.current;
  }, [adapter, document]);

  useEffect(() => {
    if (!appliedDocumentRef.current || appliedHighlightsRef.current === highlightedCells) return;
    adapter.applyHighlights(highlightedCells);
    appliedHighlightsRef.current = highlightedCells;
  }, [adapter, highlightedCells]);

  useEffect(() => {
    if (!appliedDocumentRef.current || appliedReadOnlyRef.current === readOnly) return;
    adapter.setReadOnly?.(readOnly);
    appliedReadOnlyRef.current = readOnly;
  }, [adapter, readOnly]);

  return <div className="report-sheet-host" data-testid="report-spreadsheet-canvas">
    {adapter.focusGrid && <div className="report-sheet-entry">
      <Button
        type="primary"
        ref={entryRef}
        aria-describedby={hintId}
        onClick={() => adapter.focusGrid?.()}
        onBlur={() => adapter.cancelGridFocus?.()}
        onKeyDown={(event) => {
          if (event.key === 'Escape' && !event.nativeEvent.isComposing) adapter.cancelGridFocus?.();
        }}
      >
        进入工作表
      </Button>
      <span id={hintId}>Tab 跳过 · Esc 返回</span>
    </div>}
    <div ref={containerRef} style={{ height: '100%' }} />
  </div>;
}
