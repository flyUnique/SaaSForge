import {
  BooleanNumber,
  BorderStyleTypes,
  CellValueType,
  HorizontalAlign,
  LifecycleStages,
  LocaleType,
  VerticalAlign,
  type ICommandInfo,
  type IStyleData,
  type IWorkbookData
} from '@univerjs/core';
import {
  AddWorksheetMergeCommand,
  CalculationMode,
  RemoveWorksheetMergeCommand,
  ScrollToCellCommand,
  SelectRangeCommand,
  SetActivateCellEditOperation,
  SetColWidthCommand,
  SetFrozenCommand,
  SetRangeValuesCommand,
  SetRangeValuesMutation,
  SetRowHeightCommand,
  SetSelectionsOperation,
  UniverSheetsCorePreset,
  type ISetSelectionsOperationParams
} from '@univerjs/preset-sheets-core';
import '@univerjs/preset-sheets-core/lib/index.css';
import zhCN from '@univerjs/preset-sheets-core/locales/zh-CN';

import type { ReportCanvasCellEditCommand, ReportCanvasCellHighlight, ReportCanvasCommand, ReportCanvasEvent, ReportCanvasSelection } from '../../../entities/reporting/canvasTypes';
import type { ReportCellDefinition, ReportCellStyle, ReportSheetDefinition, ReportWorkbookDocument } from '../../../entities/reporting/definitionTypes';
import type { ReportExpression, ReportScalar } from '../../../entities/reporting/formulaTypes';
import { a1ToExpression, formatCellAddress, type ReportCellAddressIndex } from '../formula-editor/a1Projection';
import { reportExpressionDisplay } from '../formula-editor/reportExpressionDisplay';
import { inferPastedFormulaTypes } from '../formula-editor/reportFormulaValueType';
import { reserveCellKey, workbookCellKeys } from './reportWorkbookModel';
import { initialReportGridSize, type SpreadsheetCanvasAdapter } from './SpreadsheetCanvasAdapter';
import { createUniver } from './univerRuntime';

const workbookId = 'reporting-workbook';
const editorSelector = '[data-u-comp="editor"][contenteditable="true"]';
type UniverCellValue = { f?: unknown; v?: unknown } | null;
type NativeEdit = { rowIndex: number; columnIndex: number; value: UniverCellValue };
type SheetHighlights = Map<string, ReportCanvasCellHighlight['kind']>;
type WorkbookHighlights = Map<string, SheetHighlights>;
type SheetIndex = ReturnType<typeof indexSheet>;
type WorkbookIndex = Map<string, SheetIndex>;

// Both Univer canvases get a positive tab index. The hidden contenteditable
// also takes Tab by default even when its tabIndex property reads -1.
// Only the host entry should start spreadsheet navigation. Keep live messages polite
// without exposing the two internal notification outlets as duplicate page landmarks.
function prepareGridAccessibility(container: HTMLElement) {
  container.querySelectorAll<HTMLCanvasElement>('canvas[data-u-comp="render-canvas"]').forEach(canvas => {
    canvas.tabIndex = -1;
  });
  container.querySelectorAll<HTMLElement>(editorSelector).forEach(editor => {
    editor.tabIndex = -1;
    if (!editor.hasAttribute('role')) editor.setAttribute('role', 'textbox');
    if (!editor.hasAttribute('aria-label') && !editor.hasAttribute('aria-labelledby')) {
      editor.setAttribute('aria-label', '工作表单元格');
    }
  });
  container.querySelectorAll('section[aria-live="polite"][aria-label="Notifications alt+T"]').forEach(outlet => {
    outlet.setAttribute('role', 'status');
    outlet.setAttribute('aria-label', '工作表通知 Alt+T');
  });

  // A collapsed native sidebar leaves its close button in the tab order at width zero.
  const sidebars = container.querySelectorAll('aside');
  if (!sidebars.length || typeof ResizeObserver === 'undefined') return;
  const observer = new ResizeObserver(entries => {
    for (const entry of entries) {
      if (entry.target instanceof HTMLElement) entry.target.inert = entry.contentRect.width === 0;
    }
  });
  sidebars.forEach(sidebar => observer.observe(sidebar));
  return observer;
}

export class UniverSpreadsheetCanvasAdapter implements SpreadsheetCanvasAdapter {
  private container: HTMLElement | undefined;
  private document: ReportWorkbookDocument | undefined;
  private session: ReturnType<typeof createUniver> | undefined;
  private activationListener: { dispose(): void } | undefined;
  private commandListener: { dispose(): void } | undefined;
  private lifecycleListener: { dispose(): void } | undefined;
  private sidebarObserver?: ResizeObserver;
  private readOnly = false;
  private renderProjectionTimer: ReturnType<typeof setTimeout> | undefined;
  private highlights: WorkbookHighlights = new Map();
  private indexes: WorkbookIndex = new Map();
  private nativeCellEdits = new Set<string>();
  private projectionDepth = 0;
  private rendered = false;
  private pendingGridFocus = false;
  private pendingSelection?: ReportCanvasSelection;
  private listeners = new Set<(event: ReportCanvasEvent) => void>();
  private selection: ReportCanvasSelection = {
    sheetKey: '',
    range: { startRowIndex: 0, startColumnIndex: 0, endRowIndex: 0, endColumnIndex: 0 }
  };

  mount(container: HTMLElement, document: ReportWorkbookDocument): void {
    this.container = container;
    this.document = document;
    this.indexes = indexWorkbook(document);
    this.resetSelection(document);
    this.renderProjection();
  }

  focusGrid(): void {
    // The entry button is reachable before the native sheet has a focusable canvas.
    this.pendingGridFocus = !this.rendered || this.renderProjectionTimer !== undefined;
    if (this.pendingGridFocus) return;
    this.container?.querySelector<HTMLCanvasElement>('canvas[id^="univer-sheet-main-canvas"]')?.focus();
  }

  cancelGridFocus(): void {
    this.pendingGridFocus = false;
  }

  isCellEditing(): boolean {
    return this.session?.univerAPI.getActiveWorkbook()?.isCellEditing() ?? false;
  }

  setReadOnly(readOnly: boolean): void {
    this.readOnly = readOnly;
    this.session?.univerAPI.getActiveWorkbook()?.setEditable(!readOnly);
  }

  applyDocument(document: ReportWorkbookDocument): void {
    const previous = this.document;
    const previousIndexes = this.indexes;
    this.document = document;
    this.indexes = indexWorkbook(document, previousIndexes);
    if (previous !== undefined && this.renderProjectionTimer === undefined && this.patchDocument(previous, document, previousIndexes)) {
      return;
    }
    if (!this.indexes.has(this.selection.sheetKey)) this.resetSelection(document);
    if (this.pendingSelection && !this.indexes.has(this.pendingSelection.sheetKey)) this.pendingSelection = undefined;
    this.scheduleRenderProjection();
  }

  applyHighlights(highlights: ReportCanvasCellHighlight[]): void {
    const previous = this.highlights;
    this.highlights = normalizeHighlights(highlights);
    this.projectHighlightChanges(previous, this.highlights);
  }

  getSelection(): ReportCanvasSelection {
    return this.selection;
  }

  execute(command: ReportCanvasCommand): void {
    // A new sheet is present in the document before the native viewport has a scroll controller.
    if (command.type === 'SELECT' && (!this.rendered || this.renderProjectionTimer !== undefined)
      && this.indexes.has(command.selection.sheetKey)) {
      this.pendingSelection = command.selection;
      return;
    }
    const projection = this.projectCommand(command);
    if (projection === undefined) {
      this.emitUnsupportedCommand();
      return;
    }
    void projection.then((succeeded) => {
      if (!succeeded) {
        this.emitUnsupportedCommand();
        return;
      }
      if (command.type === 'SELECT') {
        // The designer already selected this range. Only native grid changes are user picks.
        this.selection = command.selection;
      }
      this.emit({ type: 'COMMAND_APPLIED', command });
    });
  }

  freezeFirstRow(): void {
    const session = this.session;
    if (session === undefined) {
      return;
    }
    const activeSheet = session.univerAPI.getActiveSheet();
    if (activeSheet === null || activeSheet === undefined) {
      return;
    }
    void this.executeUniverCommand(session, SetFrozenCommand.id, {
      unitId: workbookId,
      subUnitId: activeSheet.worksheet.getSheetId(),
      startRow: 1,
      startColumn: 0,
      ySplit: 1,
      xSplit: 0
    });
  }

  subscribe(listener: (event: ReportCanvasEvent) => void): () => void {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }

  getDebugCanvasState(sheetKey: string): { mergedRangeCount: number } | undefined {
    const workbook = this.session?.univerAPI.getActiveWorkbook();
    const sheet = workbook?.getSheetBySheetId(sheetKey);
    return sheet === null || sheet === undefined ? undefined : { mergedRangeCount: sheet.getMergedRanges().length };
  }

  dispose(): void {
    if (this.renderProjectionTimer !== undefined) {
      clearTimeout(this.renderProjectionTimer);
      this.renderProjectionTimer = undefined;
    }
    const session = this.session;
    this.session = undefined;
    this.rendered = false;
    this.pendingGridFocus = false;
    this.pendingSelection = undefined;
    this.sidebarObserver?.disconnect();
    this.lifecycleListener?.dispose();
    this.lifecycleListener = undefined;
    this.activationListener?.dispose();
    this.activationListener = undefined;
    this.commandListener?.dispose();
    this.commandListener = undefined;
    this.container = undefined;
    this.document = undefined;
    this.indexes.clear();
    this.highlights.clear();
    this.nativeCellEdits.clear();
    if (session !== undefined) {
      setTimeout(() => session.univer.dispose(), 0);
    }
  }

  private renderProjection(): void {
    if (this.container === undefined || this.document === undefined) {
      return;
    }
    if (this.renderProjectionTimer !== undefined) {
      clearTimeout(this.renderProjectionTimer);
      this.renderProjectionTimer = undefined;
    }
    this.activationListener?.dispose();
    this.activationListener = undefined;
    this.commandListener?.dispose();
    this.sidebarObserver?.disconnect();
    this.lifecycleListener?.dispose();
    this.lifecycleListener = undefined;
    this.nativeCellEdits.clear();
    this.rendered = false;
    const previousSession = this.session;
    const sessionContainer = document.createElement('div');
    // Initial range projection activates the internal cell editor even with
    // disableAutoFocus. Keep the host focus until that synchronous work finishes.
    sessionContainer.inert = true;
    sessionContainer.style.width = '100%';
    sessionContainer.style.height = '100%';
    this.container.replaceChildren(sessionContainer);
    if (previousSession !== undefined) {
      setTimeout(() => previousSession.univer.dispose(), 0);
    }
    this.session = createUniver({
      locale: LocaleType.ZH_CN,
      locales: {
        [LocaleType.ZH_CN]: zhCN
      },
      presets: [UniverSheetsCorePreset({
        container: sessionContainer,
        disableAutoFocus: true,
        header: false,
        toolbar: false,
        formulaBar: false,
        // Report expressions are projected as text. There are no native formulas to recalculate on startup.
        formula: { initialFormulaComputing: CalculationMode.NO_CALCULATION },
        footer: false,
        statusBarStatistic: false
      })]
    });
    const session = this.session;
    // Rebuilding the sheet activates its editor after rendering. Keep the address
    // or formula input focused during that synchronous command.
    this.activationListener = session.univerAPI.onBeforeCommandExecute(({ id }) => {
      if (id !== SetActivateCellEditOperation.id) return;
      const { body, activeElement } = sessionContainer.ownerDocument;
      if (!activeElement || activeElement === body || sessionContainer.contains(activeElement)) return;
      // Univer temporarily mounts the selection editor under body if the layout isn't ready.
      const editor = sessionContainer.querySelector<HTMLElement>(editorSelector)
        ?? body.querySelector<HTMLElement>(`:scope > [id^="univer-doc-selection-container-"] ${editorSelector}`);
      if (!editor || editor.inert || editor.contains(activeElement)) return;
      editor.inert = true;
      queueMicrotask(() => {
        editor.inert = false;
      });
    });
    const workbook = session.univerAPI.createWorkbook(toUniverWorkbook(this.document, this.indexes, this.highlights));
    workbook.setEditable(!this.readOnly);
    this.commandListener = session.univerAPI.onCommandExecuted((command, options) => {
      // Formula normalization and computed values are projections, never edits to the draft.
      if (session === this.session && !options?.fromFormula) this.handleUniverCommand(command);
    });
    let initialized = false;
    const initializeSelection = (stage: LifecycleStages) => {
      if (initialized || stage < LifecycleStages.Rendered || this.session !== session || this.renderProjectionTimer !== undefined) return;
      initialized = true;
      // Native Ready initialization restores default permissions after workbook creation.
      workbook.setEditable(!this.readOnly);
      this.rendered = true;
      const selection = this.pendingSelection;
      this.pendingSelection = undefined;
      if (selection) this.execute({ type: 'SELECT', selection });
      else void this.projectCommand({ type: 'SELECT', selection: this.selection });
      queueMicrotask(() => {
        if (this.session !== session) return;
        this.sidebarObserver = prepareGridAccessibility(sessionContainer);
        sessionContainer.inert = false;
        if (this.pendingGridFocus) this.focusGrid();
      });
    };
    this.lifecycleListener = session.univerAPI.addEvent(session.univerAPI.Event.LifeCycleChanged,
      ({ stage }) => initializeSelection(stage));
    initializeSelection(session.univerAPI.getCurrentLifecycleStage());
  }

  private scheduleRenderProjection(): void {
    if (this.renderProjectionTimer !== undefined) {
      clearTimeout(this.renderProjectionTimer);
    }
    this.renderProjectionTimer = setTimeout(() => this.renderProjection(), 0);
  }

  private patchDocument(previous: ReportWorkbookDocument, document: ReportWorkbookDocument, previousIndexes: WorkbookIndex): boolean {
    const session = this.session;
    if (session === undefined || !hasPatchableWorkbookShape(previous, document, previousIndexes, this.indexes)) return false;
    const workbook = session.univerAPI.getActiveWorkbook();
    if (workbook == null) return false;
    for (const sheet of document.sheets) {
      const before = previousIndexes.get(sheet.sheetKey)!;
      const next = this.indexes.get(sheet.sheetKey)!;
      if (before === next && this.nativeCellEdits.size === 0) continue;
      const activeSheet = workbook.getSheetBySheetId(sheet.sheetKey);
      if (activeSheet == null) return false;
      const changes: ReportCellDefinition[] = [];
      for (const cell of sheet.cells) {
        const previousCell = before.cellsByKey.get(cell.cellKey);
        const nativeCellChanged = this.nativeCellEdits.size > 0
          && this.nativeCellEdits.delete(cellProjectionIdentity(sheet.sheetKey, cell.position.rowIndex, cell.position.columnIndex));
        if (!nativeCellChanged && previousCell && sameDisplay(previousCell, cell, before, next)) continue;
        changes.push(cell);
      }
      this.projectCells(session, activeSheet.getSheetId(), next, changes);
    }
    return true;
  }

  private projectHighlightChanges(previous: WorkbookHighlights, current: WorkbookHighlights): void {
    const session = this.session;
    if (!session || this.renderProjectionTimer !== undefined || (!previous.size && !current.size)) return;
    for (const sheetKey of new Set([...previous.keys(), ...current.keys()])) {
      const sheet = this.indexes.get(sheetKey);
      if (!sheet) continue;
      const before = previous.get(sheetKey);
      const after = current.get(sheetKey);
      const changes: ReportCellDefinition[] = [];
      const keys = new Set([...(before?.keys() ?? []), ...(after?.keys() ?? [])]);
      for (const key of keys) {
        if (before?.get(key) === after?.get(key)) continue;
        const cell = sheet.cellsByKey.get(key);
        if (cell) changes.push(cell);
      }
      if (!changes.length) continue;
      const activeSheet = session.univerAPI.getActiveWorkbook()?.getSheetBySheetId(sheetKey);
      if (activeSheet) this.projectCells(session, activeSheet.getSheetId(), sheet, changes);
    }
  }

  private projectCells(
    session: ReturnType<typeof createUniver>,
    sheetId: string,
    index: SheetIndex,
    cells: ReportCellDefinition[]
  ): void {
    if (!cells.length) return;
    const cellValue: Record<number, Record<number, object>> = {};
    for (const cell of cells) {
      const value = toUniverCell(cell, index, this.highlightKind(index.sheet.sheetKey, cell.cellKey));
      const row = cellValue[cell.position.rowIndex] ??= {};
      row[cell.position.columnIndex] = {
        ...value,
        f: null,
        p: null,
        si: null,
        s: { ...value.s, fs: value.s.fs ?? null, cl: value.s.cl ?? null, bg: value.s.bg ?? null, n: value.s.n ?? null }
      };
    }
    // One trusted, sparse mutation per worksheet. Native user writes remain blocked in readonly mode.
    void this.executeUniverCommand(session, SetRangeValuesMutation.id, { unitId: workbookId, subUnitId: sheetId, cellValue });
  }

  private highlightKind(sheetKey: string, cellKey: string): ReportCanvasCellHighlight['kind'] | undefined {
    return this.highlights.get(sheetKey)?.get(cellKey);
  }

  private handleUniverCommand(command: Readonly<ICommandInfo>): void {
    if (this.projectionDepth > 0) {
      return;
    }
    if (command.id === SetSelectionsOperation.id) {
      if (!this.rendered || this.renderProjectionTimer !== undefined) return;
      const selection = this.toReportSelection(command.params as Partial<ISetSelectionsOperationParams> | undefined);
      if (selection !== undefined) {
        this.selection = selection;
      }
      this.emit({ type: 'SELECTION_CHANGED', selection: this.selection });
      return;
    }
    const mappedCommand = this.toReportCommand(command);
    if (mappedCommand !== undefined) {
      this.markNativeCellEdits(mappedCommand);
      this.emit({ type: 'COMMAND_APPLIED', command: mappedCommand });
    }
  }

  private markNativeCellEdits(command: ReportCanvasCommand): void {
    const edits = command.type === 'BATCH_CELL_EDITS' ? command.edits : [command];
    for (const edit of edits) {
      if (edit.type !== 'SET_CELL_VALUE' && edit.type !== 'SET_CELL_EXPRESSION') continue;
      const position = edit.type === 'SET_CELL_VALUE' ? edit.position
        : this.indexes.get(edit.sheetKey)?.cellsByKey.get(edit.cellKey)?.position;
      if (position !== undefined) this.nativeCellEdits.add(cellProjectionIdentity(edit.sheetKey, position.rowIndex, position.columnIndex));
    }
  }

  private projectCommand(command: ReportCanvasCommand): Promise<boolean> | undefined {
    const session = this.session;
    if (session === undefined) {
      return undefined;
    }
    const sheetKey = command.type === 'SELECT' ? command.selection.sheetKey : command.sheetKey;
    const workbook = session.univerAPI.getActiveWorkbook();
    if (workbook === null || workbook === undefined) {
      return undefined;
    }
    const sheet = workbook.getSheetBySheetId(sheetKey);
    if (sheet === null || sheet === undefined) {
      return undefined;
    }
    const range = command.type === 'MERGE_RANGE' || command.type === 'UNMERGE_RANGE'
      ? toUniverGridRange(command.range)
      : undefined;
    const sheetParams = { unitId: workbookId, subUnitId: sheet.getSheetId() };
    switch (command.type) {
      case 'SELECT': {
        this.projectionDepth += 1;
        try {
          if (session.univerAPI.getActiveSheet()?.worksheet.getSheetId() !== sheetKey) workbook.setActiveSheet(sheetKey);
          const target = toUniverGridRange(command.selection.range);
          const selected = session.univerAPI.syncExecuteCommand(SelectRangeCommand.id, {
            ...sheetParams,
            subUnit: sheet.getSheetId(),
            range: target
          });
          if (selected) session.univerAPI.syncExecuteCommand(ScrollToCellCommand.id, { range: target });
          return Promise.resolve(selected);
        } finally {
          this.projectionDepth -= 1;
        }
      }
      case 'RESIZE_COLUMN':
        return this.executeUniverCommand(session, SetColWidthCommand.id, {
          ...sheetParams,
          ranges: [{ startRow: 0, endRow: 999, startColumn: command.columnIndex, endColumn: command.columnIndex }],
          value: command.width
        });
      case 'RESIZE_ROW':
        return this.executeUniverCommand(session, SetRowHeightCommand.id, {
          ...sheetParams,
          ranges: [{ startRow: command.rowIndex, endRow: command.rowIndex, startColumn: 0, endColumn: 999 }],
          value: command.height
        });
      case 'MERGE_RANGE':
        return this.executeUniverCommand(session, AddWorksheetMergeCommand.id, { ...sheetParams, selections: [range], defaultMerge: true });
      case 'UNMERGE_RANGE':
        return this.executeUniverCommand(session, RemoveWorksheetMergeCommand.id, { ...sheetParams, ranges: [range] });
      case 'SET_CELL_VALUE': {
        const addressIndex = this.indexes.get(command.sheetKey);
        const cell = addressIndex?.cellAt(command.position.rowIndex, command.position.columnIndex);
        if (!cell || !addressIndex) return undefined;
        const projectedCell = command.value === null || command.value.type === 'NULL'
          ? { ...cell, kind: 'PLACEHOLDER' as const, valueType: 'NULL' as const, literal: undefined, expression: null }
          : { ...cell, kind: 'VALUE' as const, valueType: command.value.type, literal: command.value, expression: undefined };
        return this.executeUniverCommand(session, SetRangeValuesCommand.id, {
          ...sheetParams,
          range: {
            startRow: command.position.rowIndex,
            endRow: command.position.rowIndex,
            startColumn: command.position.columnIndex,
            endColumn: command.position.columnIndex
          },
          value: toUniverCell(projectedCell, addressIndex, this.highlightKind(command.sheetKey, cell.cellKey))
        });
      }
      case 'SET_CELL_EXPRESSION': {
        const addressIndex = this.indexes.get(command.sheetKey);
        const cell = addressIndex?.cellsByKey.get(command.cellKey);
        if (!cell || !addressIndex) return undefined;
        const highlightKind = this.highlightKind(command.sheetKey, command.cellKey);
        return this.executeUniverCommand(session, SetRangeValuesCommand.id, {
          ...sheetParams,
          range: { startRow: cell.position.rowIndex, endRow: cell.position.rowIndex, startColumn: cell.position.columnIndex, endColumn: cell.position.columnIndex },
          value: toUniverCell({ ...cell, expression: command.expression }, addressIndex, highlightKind)
        });
      }
      case 'COPY_RANGE':
        return this.projectCopyRange(command, sheetParams);
      case 'BATCH_CELL_EDITS':
      case 'MOVE_CELL':
      case 'SET_CELL_STYLE':
        return undefined;
    }
  }

  private projectCopyRange(command: Extract<ReportCanvasCommand, { type: 'COPY_RANGE' }>, sheetParams: { unitId: string; subUnitId: string }): Promise<boolean> | undefined {
    const sheet = this.document?.sheets.find((current) => current.sheetKey === command.sheetKey);
    if (sheet === undefined) {
      return undefined;
    }
    const addressIndex = this.indexes.get(sheet.sheetKey)!;
    const value: Record<number, Record<number, ReturnType<typeof toUniverCell>>> = {};
    sheet.cells.filter((cell) => isWithinRange(cell, command.from)).forEach((cell) => {
      const row = command.to.rowIndex + cell.position.rowIndex - command.from.startRowIndex;
      const column = command.to.columnIndex + cell.position.columnIndex - command.from.startColumnIndex;
      (value[row] ??= {})[column] = toUniverCell(cell, addressIndex, this.highlightKind(sheet.sheetKey, cell.cellKey));
    });
    const session = this.session;
    if (session === undefined) {
      return undefined;
    }
    return this.executeUniverCommand(session, SetRangeValuesCommand.id, { ...sheetParams, value });
  }

  private executeUniverCommand(session: ReturnType<typeof createUniver>, commandId: string, params: object): Promise<boolean> {
    this.projectionDepth += 1;
    return session.univerAPI.executeCommand(commandId, params).then(
      (succeeded) => succeeded,
      () => false
    ).finally(() => {
      this.projectionDepth -= 1;
    });
  }

  private emitUnsupportedCommand(): void {
    this.emit({ type: 'UNSUPPORTED_COMMAND', reason: 'UNIVER_COMMAND_NOT_MAPPED' });
  }

  private toReportCommand(command: Readonly<ICommandInfo>): ReportCanvasCommand | undefined {
    if (command.id === SetColWidthCommand.id) {
      const params = command.params as { subUnitId?: string; ranges?: Array<{ startColumn: number }>; value?: number };
      if (params.subUnitId !== undefined && params.ranges?.[0] !== undefined && typeof params.value === 'number') {
        return { type: 'RESIZE_COLUMN', sheetKey: params.subUnitId, columnIndex: params.ranges[0].startColumn, width: params.value };
      }
    }
    if (command.id === SetRowHeightCommand.id) {
      const params = command.params as { subUnitId?: string; ranges?: Array<{ startRow: number }>; value?: number };
      if (params.subUnitId !== undefined && params.ranges?.[0] !== undefined && typeof params.value === 'number') {
        return { type: 'RESIZE_ROW', sheetKey: params.subUnitId, rowIndex: params.ranges[0].startRow, height: params.value };
      }
    }
    if (command.id === AddWorksheetMergeCommand.id || command.id === RemoveWorksheetMergeCommand.id) {
      const params = command.params as { subUnitId?: string; selections?: Array<{ startRow: number; startColumn: number; endRow: number; endColumn: number }>; ranges?: Array<{ startRow: number; startColumn: number; endRow: number; endColumn: number }> };
      const range = params.selections?.[0] ?? params.ranges?.[0];
      if (params.subUnitId !== undefined && range !== undefined) {
        return {
          type: command.id === AddWorksheetMergeCommand.id ? 'MERGE_RANGE' : 'UNMERGE_RANGE',
          sheetKey: params.subUnitId,
          range: toReportGridRange(range)
        };
      }
    }
    if (command.id === SetRangeValuesCommand.id || command.id === SetRangeValuesMutation.id) {
      const { subUnitId, range, value, cellValue } = command.params as {
        subUnitId?: string; range?: { startRow: number; endRow: number; startColumn: number; endColumn: number };
        value?: unknown;
        cellValue?: Record<number, Record<number, UniverCellValue>>;
      };
      if (subUnitId === undefined) return undefined;
      const matrix = command.id === SetRangeValuesMutation.id ? cellValue : isCellValueMatrix(value) ? value : undefined;
      if (matrix) {
        const entries = Object.entries(matrix).flatMap(([row, columns]) =>
          Object.entries(columns).map(([column, cell]) => ({ rowIndex: Number(row), columnIndex: Number(column), value: cell })));
        return this.toCellEdits(subUnitId, entries);
      }
      if (range && range.startRow === range.endRow && range.startColumn === range.endColumn && value) {
        return this.toCellEdits(subUnitId, [{
          rowIndex: range.startRow, columnIndex: range.startColumn, value: value as UniverCellValue
        }]);
      }
    }
    return undefined;
  }

  private toCellEdits(sheetKey: string, entries: NativeEdit[]): ReportCanvasCommand | undefined {
    const sheet = this.indexes.get(sheetKey);
    if (!this.document || !sheet || !entries.length) return undefined;
    const edits: ReportCanvasCellEditCommand[] = [];
    const formulas: Array<{ rowIndex: number; columnIndex: number; text: string }> = [];
    for (const { rowIndex, columnIndex, value } of entries) {
      const text = formulaTextFromValue(value);
      if (text !== undefined) {
        formulas.push({ rowIndex, columnIndex, text });
        if (sheet.cellAt(rowIndex, columnIndex)) continue;
      }
      const scalar = text === undefined ? scalarFromUniverValue(value) : null;
      if (scalar === undefined) {
        if (entries.some(entry => formulaTextFromValue(entry.value) !== undefined)) this.rejectFormulaEdit();
        return undefined;
      }
      edits.push({ type: 'SET_CELL_VALUE', sheetKey, position: { rowIndex, columnIndex }, value: scalar });
    }
    const batch = { type: 'BATCH_CELL_EDITS' as const, sheetKey, edits };
    if (formulas.length) {
      // Stage only this paste's addresses and types. Cloning the workbook here would apply the batch twice.
      const addressToCellKey: Record<string, string> = Object.create(sheet.addressToCellKey);
      const stagedTypes = new Map<string, ReportCellDefinition['valueType']>();
      let keys: Set<string> | undefined;
      for (const edit of edits) {
        if (edit.type !== 'SET_CELL_VALUE') continue;
        const { rowIndex, columnIndex } = edit.position;
        const address = formatCellAddress(edit.position);
        const cellKey = addressToCellKey[address] ??= reserveCellKey(keys ??= workbookCellKeys(this.document), rowIndex, columnIndex);
        stagedTypes.set(cellKey, edit.value?.type ?? 'NULL');
      }
      const currentType = (key: string) => stagedTypes.get(key) ?? sheet.cellsByKey.get(key)?.valueType;
      try {
        const expressions = new Map<string, ReportExpression>();
        for (const { rowIndex, columnIndex, text } of formulas) {
          const key = addressToCellKey[formatCellAddress({ rowIndex, columnIndex })];
          expressions.set(key, a1ToExpression(text, { addressToCellKey, cellKeyToAddress: sheet.cellKeyToAddress }));
        }
        const types = inferPastedFormulaTypes(expressions, currentType);
        for (const [cellKey, expression] of expressions) {
          const valueType = types.get(cellKey);
          edits.push({
            type: 'SET_CELL_EXPRESSION', sheetKey, cellKey, expression,
            ...(valueType && valueType !== currentType(cellKey) ? { valueType } : {})
          });
        }
      } catch {
        this.rejectFormulaEdit();
        return undefined;
      }
    }
    return edits.length === 1 ? edits[0] : batch;
  }

  private rejectFormulaEdit(): void {
    // Univer has already applied the paste. Restore the last accepted workbook after its command completes.
    this.scheduleRenderProjection();
    this.emit({ type: 'UNSUPPORTED_COMMAND', reason: 'UNIVER_FORMULA_NOT_MAPPED' });
  }

  private resetSelection(document: ReportWorkbookDocument): void {
    const sheet = document.sheets[0];
    const cell = sheet?.cells[0];
    this.selection = {
      sheetKey: sheet?.sheetKey ?? '',
      range: {
        startRowIndex: cell?.position.rowIndex ?? 0,
        startColumnIndex: cell?.position.columnIndex ?? 0,
        endRowIndex: cell?.position.rowIndex ?? 0,
        endColumnIndex: cell?.position.columnIndex ?? 0
      },
      activeCellKey: cell?.cellKey
    };
  }

  private emit(event: ReportCanvasEvent): void {
    this.listeners.forEach((listener) => listener(event));
  }

  private toReportSelection(params: Partial<ISetSelectionsOperationParams> | undefined): ReportCanvasSelection | undefined {
    const range = params?.selections?.[0]?.range;
    const sheetKey = params?.subUnitId;
    if (range === undefined || sheetKey === undefined) {
      return undefined;
    }
    const activeCell = this.indexes.get(sheetKey)?.cellAt(range.startRow, range.startColumn);
    return {
      sheetKey,
      range: {
        startRowIndex: range.startRow,
        startColumnIndex: range.startColumn,
        endRowIndex: range.endRow,
        endColumnIndex: range.endColumn
      },
      activeCellKey: activeCell?.cellKey
    };
  }
}

function formulaTextFromValue(value: UniverCellValue | undefined): string | undefined {
  if (typeof value?.f === 'string' && value.f.trim()) {
    return value.f.trim();
  }
  if (typeof value?.v !== 'string') {
    return undefined;
  }
  const text = value.v.trim();
  return text.startsWith('=') ? text : undefined;
}

function isCellValueMatrix(value: unknown): value is Record<number, Record<number, UniverCellValue>> {
  if (value === null || typeof value !== 'object' || Array.isArray(value)) return false;
  const rows = Object.entries(value);
  return rows.length > 0 && rows.every(([row, columns]) =>
    /^\d+$/.test(row) && columns !== null && typeof columns === 'object' && !Array.isArray(columns)
    && Object.entries(columns).every(([column, cell]) =>
      /^\d+$/.test(column) && (cell === null || (typeof cell === 'object' && !Array.isArray(cell)))));
}

function scalarFromUniverValue(value: UniverCellValue | undefined): ReportScalar | null | undefined {
  // Native undo uses a null cell to clear its previous content.
  if (value === null) return null;
  if (value === undefined || !Object.prototype.hasOwnProperty.call(value, 'v')) {
    return undefined;
  }
  if (value.v === null || value.v === undefined || value.v === '') {
    return null;
  }
  if (typeof value.v === 'number') {
    return { type: 'NUMBER', value: value.v };
  }
  if (typeof value.v === 'boolean') {
    return { type: 'BOOLEAN', value: value.v };
  }
  if (typeof value.v === 'string') {
    return { type: 'TEXT', value: value.v };
  }
  return undefined;
}

function toUniverWorkbook(document: ReportWorkbookDocument, indexes: WorkbookIndex, highlights: WorkbookHighlights): Partial<IWorkbookData> {
  return {
    id: workbookId,
    name: 'Reporting workbook',
    appVersion: '0.25.1',
    locale: LocaleType.ZH_CN,
    styles: {},
    sheetOrder: document.sheets.map((sheet) => sheet.sheetKey),
    sheets: Object.fromEntries(document.sheets.map((sheet) => [sheet.sheetKey, toUniverSheet(indexes.get(sheet.sheetKey)!, highlights.get(sheet.sheetKey))]))
  };
}

function hasPatchableWorkbookShape(
  previous: ReportWorkbookDocument, document: ReportWorkbookDocument, previousIndexes: WorkbookIndex, indexes: WorkbookIndex
): boolean {
  if (previous.sheets.length !== document.sheets.length) {
    return false;
  }
  return document.sheets.every((sheet, sheetIndex) => {
    const previousSheet = previous.sheets[sheetIndex];
    if (previousSheet === sheet) return true;
    if (previousSheet === undefined
      || previousSheet.sheetKey !== sheet.sheetKey
      || previousSheet.title !== sheet.title
      || JSON.stringify(previousSheet.mergedRanges) !== JSON.stringify(sheet.mergedRanges)
      || JSON.stringify(previousSheet.rowHeights ?? {}) !== JSON.stringify(sheet.rowHeights ?? {})
      || JSON.stringify(previousSheet.columnWidths ?? {}) !== JSON.stringify(sheet.columnWidths ?? {})
      || JSON.stringify(previousSheet.freeze ?? null) !== JSON.stringify(sheet.freeze ?? null)) {
      return false;
    }
    const before = previousIndexes.get(sheet.sheetKey)!;
    const next = indexes.get(sheet.sheetKey)!;
    if (next.rowCount > before.rowCount || next.columnCount > before.columnCount) return false;
    return previousSheet.cells.every((previousCell) => {
      const cell = next.cellsByKey.get(previousCell.cellKey);
      return cell !== undefined
        && previousCell.cellKey === cell.cellKey
        && previousCell.position.sheetKey === cell.position.sheetKey
        && previousCell.position.rowIndex === cell.position.rowIndex
        && previousCell.position.columnIndex === cell.position.columnIndex;
    });
  });
}

function toUniverSheet(index: SheetIndex, highlightMap?: SheetHighlights) {
  const { sheet, cellsByKey, rowCount, columnCount } = index;
  return {
    id: sheet.sheetKey,
    name: sheet.title,
    tabColor: '',
    hidden: BooleanNumber.FALSE,
    freeze: sheet.freeze ?? { startRow: 0, startColumn: 0, xSplit: 0, ySplit: 0 },
    rowCount,
    columnCount,
    zoomRatio: 1,
    scrollTop: 0,
    scrollLeft: 0,
    defaultColumnWidth: 88,
    defaultRowHeight: 24,
    mergeData: sheet.mergedRanges.flatMap((range) => toUniverRange(cellsByKey.get(range.startCellKey), cellsByKey.get(range.endCellKey))),
    cellData: toUniverCellData(sheet.cells, index, highlightMap),
    rowData: Object.fromEntries(Object.entries(sheet.rowHeights ?? {}).map(([row, height]) => [row, { h: height }])),
    columnData: Object.fromEntries(Object.entries(sheet.columnWidths ?? {}).map(([column, width]) => [column, { w: width }])),
    rowHeader: { width: 46 },
    columnHeader: { height: 24 },
    showGridlines: BooleanNumber.TRUE,
    rightToLeft: BooleanNumber.FALSE
  };
}

function toUniverCellData(
  cells: ReportCellDefinition[],
  addressIndex: ReportCellAddressIndex,
  highlightMap: ReadonlyMap<string, ReportCanvasCellHighlight['kind']> = new Map()
) {
  return cells.reduce<Record<number, Record<number, ReturnType<typeof toUniverCell>>>>((rows, cell) => {
    const row = rows[cell.position.rowIndex] ?? {};
    row[cell.position.columnIndex] = toUniverCell(cell, addressIndex, highlightMap.get(cell.cellKey));
    rows[cell.position.rowIndex] = row;
    return rows;
  }, {});
}

function toUniverRange(start: ReportCellDefinition | undefined, end: ReportCellDefinition | undefined) {
  if (start === undefined || end === undefined) {
    return [];
  }
  return [{
    startRow: start.position.rowIndex,
    startColumn: start.position.columnIndex,
    endRow: end.position.rowIndex,
    endColumn: end.position.columnIndex
  }];
}

function toUniverGridRange(range: { startRowIndex: number; startColumnIndex: number; endRowIndex: number; endColumnIndex: number }) {
  return {
    startRow: range.startRowIndex,
    startColumn: range.startColumnIndex,
    endRow: range.endRowIndex,
    endColumn: range.endColumnIndex
  };
}

function toReportGridRange(range: { startRow: number; startColumn: number; endRow: number; endColumn: number }) {
  return {
    startRowIndex: range.startRow,
    startColumnIndex: range.startColumn,
    endRowIndex: range.endRow,
    endColumnIndex: range.endColumn
  };
}

function isWithinRange(cell: ReportCellDefinition, range: { startRowIndex: number; startColumnIndex: number; endRowIndex: number; endColumnIndex: number }): boolean {
  return cell.position.rowIndex >= range.startRowIndex
    && cell.position.rowIndex <= range.endRowIndex
    && cell.position.columnIndex >= range.startColumnIndex
    && cell.position.columnIndex <= range.endColumnIndex;
}

function toUniverCell(
  cell: ReportCellDefinition,
  addressIndex: ReportCellAddressIndex,
  highlightKind?: ReportCanvasCellHighlight['kind']
) {
  const expressionDisplay = cell.expression === null || cell.expression === undefined
    ? undefined
    : reportExpressionDisplay(cell.expression, addressIndex);
  const value = expressionDisplay === undefined ? scalarValue(cell) : expressionDisplay.text;
  return {
    v: value,
    t: typeof value === 'number' ? CellValueType.NUMBER : typeof value === 'boolean' ? CellValueType.BOOLEAN : CellValueType.STRING,
    s: toUniverStyle(cell.style, highlightKind)
  };
}

function scalarValue(cell: ReportCellDefinition): string | number | boolean {
  if (cell.literal !== null && cell.literal !== undefined) {
    if (cell.literal.type === 'NUMBER' || cell.literal.type === 'TEXT' || cell.literal.type === 'BOOLEAN') {
      return cell.literal.value;
    }
    if (cell.literal.type === 'DATE' || cell.literal.type === 'DATETIME') {
      return cell.literal.value;
    }
    if (cell.literal.type === 'ERROR') {
      return cell.literal.message;
    }
  }
  return cell.label ?? '';
}

function toUniverStyle(style: ReportCellStyle, highlightKind?: ReportCanvasCellHighlight['kind']): IStyleData {
  const styles = { NONE: BorderStyleTypes.NONE, THIN: BorderStyleTypes.THIN, MEDIUM: BorderStyleTypes.MEDIUM, THICK: BorderStyleTypes.THICK };
  const edge = (value: ReportCellStyle['border'] | null | undefined) => ({ s: styles[value ?? style.border], cl: { rgb: '#8c8c8c' } });
  const border = { t: edge(style.borderTop), r: edge(style.borderRight), b: edge(style.borderBottom), l: edge(style.borderLeft) };
  const base: IStyleData = {
    ...(style.fontSize == null ? {} : { fs: style.fontSize }),
    ...(style.fontColor == null ? {} : { cl: { rgb: style.fontColor } }),
    bl: style.bold ? BooleanNumber.TRUE : BooleanNumber.FALSE,
    it: style.italic ? BooleanNumber.TRUE : BooleanNumber.FALSE,
    ht: ({ LEFT: HorizontalAlign.LEFT, CENTER: HorizontalAlign.CENTER, RIGHT: HorizontalAlign.RIGHT })[style.horizontalAlignment],
    vt: ({ TOP: VerticalAlign.TOP, MIDDLE: VerticalAlign.MIDDLE, BOTTOM: VerticalAlign.BOTTOM })[style.verticalAlignment],
    bg: style.fill === 'NONE' ? undefined : { rgb: ({ GRAY: '#d9d9d9', BLUE: '#91caff', GREEN: '#b7eb8f', YELLOW: '#fff1b8', RED: '#ffccc7' })[style.fill] },
    bd: border,
    n: style.numberFormat === null || style.numberFormat === undefined ? undefined : { pattern: style.numberFormat }
  };
  if (highlightKind !== 'FORMULA_DEPENDENCY') {
    return base;
  }
  const dependencyBorder = {
    t: { s: BorderStyleTypes.MEDIUM, cl: { rgb: '#fa8c16' } },
    r: { s: BorderStyleTypes.MEDIUM, cl: { rgb: '#fa8c16' } },
    b: { s: BorderStyleTypes.MEDIUM, cl: { rgb: '#fa8c16' } },
    l: { s: BorderStyleTypes.MEDIUM, cl: { rgb: '#fa8c16' } }
  };
  return {
    ...base,
    bg: base.bg ?? { rgb: '#fff7e6' },
    bd: dependencyBorder
  };
}

function normalizeHighlights(highlights: ReportCanvasCellHighlight[]): WorkbookHighlights {
  const result: WorkbookHighlights = new Map();
  for (const { sheetKey, cellKey, kind } of highlights) {
    const sheet = result.get(sheetKey) ?? new Map();
    sheet.set(cellKey, kind);
    result.set(sheetKey, sheet);
  }
  return result;
}

function cellProjectionIdentity(sheetKey: string, rowIndex: number, columnIndex: number): string {
  return JSON.stringify([sheetKey, rowIndex, columnIndex]);
}

function indexWorkbook(document: ReportWorkbookDocument, previous?: WorkbookIndex): WorkbookIndex {
  const indexes: WorkbookIndex = new Map();
  for (const sheet of document.sheets) {
    const existing = previous?.get(sheet.sheetKey);
    indexes.set(sheet.sheetKey, existing?.sheet === sheet ? existing : indexSheet(sheet));
  }
  return indexes;
}

function indexSheet(sheet: ReportSheetDefinition) {
  const cellsByKey = new Map<string, ReportCellDefinition>();
  const addressToCellKey: Record<string, string> = Object.create(null);
  const cellKeyToAddress: Record<string, string> = Object.create(null);
  let rowCount = initialReportGridSize.rows;
  let columnCount = initialReportGridSize.columns;
  for (const cell of sheet.cells) {
    const address = formatCellAddress(cell.position);
    rowCount = Math.max(rowCount, cell.position.rowIndex + 1);
    columnCount = Math.max(columnCount, cell.position.columnIndex + 1);
    cellsByKey.set(cell.cellKey, cell);
    addressToCellKey[address] = cell.cellKey;
    cellKeyToAddress[cell.cellKey] = address;
  }
  return {
    sheet, rowCount, columnCount, cellsByKey, addressToCellKey, cellKeyToAddress,
    cellAt(rowIndex: number, columnIndex: number) {
      return cellsByKey.get(addressToCellKey[formatCellAddress({ rowIndex, columnIndex })]);
    }
  };
}

function sameDisplay(before: ReportCellDefinition, after: ReportCellDefinition, oldIndex: SheetIndex, nextIndex: SheetIndex) {
  if (before.style !== after.style) {
    // Style fields are scalars. Avoid building native styles and serializing four border objects per unchanged cell.
    for (const key of Object.keys(before.style) as (keyof ReportCellStyle)[]) {
      if (before.style[key] !== after.style[key]) return false;
    }
    for (const key of Object.keys(after.style) as (keyof ReportCellStyle)[]) {
      if (before.style[key] !== after.style[key]) return false;
    }
  }
  if (before.expression == null && after.expression == null) return scalarValue(before) === scalarValue(after);
  if (!before.expression || !after.expression) return false;
  return reportExpressionDisplay(before.expression, oldIndex).text === reportExpressionDisplay(after.expression, nextIndex).text;
}
