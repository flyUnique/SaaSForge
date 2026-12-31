import { beforeEach, describe, expect, it, vi } from 'vitest';

import type { ReportWorkbookDocument } from '../../../entities/reporting/definitionTypes';
import type { ReportExpression } from '../../../entities/reporting/formulaTypes';
import { UniverSpreadsheetCanvasAdapter } from './UniverSpreadsheetCanvasAdapter';
import { applyReportCanvasCommand } from './reportWorkbookModel';

type NativeCommand = { id: string; params: Record<string, unknown> };
type CommandListener = (command: NativeCommand, options?: { fromFormula?: boolean }) => void;

const univerState = vi.hoisted(() => {
  let workbookData: { sheets?: Record<string, unknown> } | undefined;
  let commandListener: CommandListener | undefined;
  let lifecycleStage = 2;
  let editable = true;
  const lifecycleListeners = new Set<(event: { stage: number }) => void>();
  const commands: Array<{ id: string; params: Record<string, unknown> }> = [];
  const rejectedCommands: string[] = [];
  const nativeCells = new Map<string, unknown>();
  const applyCellMatrix = (sheetId: string, matrix: unknown) => {
    Object.entries(matrix as Record<string, Record<string, unknown>>).forEach(([row, columns]) => {
      Object.entries(columns).forEach(([column, cell]) => {
        const key = `${sheetId}:${row}:${column}`;
        const previous = nativeCells.get(key) as Record<string, unknown> & { s?: Record<string, unknown> } | undefined;
        const next = cell as Record<string, unknown> & { s?: Record<string, unknown> };
        const style = { ...previous?.s };
        Object.entries(next.s ?? {}).forEach(([name, value]) => {
          if (value === null) delete style[name];
          else if (value !== undefined) style[name] = value;
        });
        const projected: Record<string, unknown> = { ...previous, ...next, s: style };
        for (const carrier of ['f', 'p', 'si']) {
          if (next[carrier] === null) delete projected[carrier];
          else if (next[carrier] === undefined && previous?.[carrier] !== undefined) projected[carrier] = previous[carrier];
        }
        nativeCells.set(key, projected);
      });
    });
  };
  const workbooks: Array<{ sheets?: Record<string, unknown> }> = [];
  const workbook = {
    setActiveSheet: vi.fn(),
    setEditable: vi.fn((value: boolean) => { editable = value; }),
    getSheetBySheetId: vi.fn((sheetId: string) => {
      if (workbookData?.sheets?.[sheetId] === undefined) {
        return undefined;
      }
      return {
        getSheetId: () => sheetId,
        getMergedRanges: () => []
      };
    })
  };
  const univerAPI = {
    Event: { LifeCycleChanged: 'LifeCycleChanged' },
    getCurrentLifecycleStage: vi.fn(() => lifecycleStage),
    addEvent: vi.fn((_event: string, listener: (event: { stage: number }) => void) => {
      lifecycleListeners.add(listener);
      return { dispose: vi.fn(() => lifecycleListeners.delete(listener)) };
    }),
    createWorkbook: vi.fn((data: { sheets?: Record<string, unknown> }) => {
      workbookData = data;
      workbooks.push(data);
      nativeCells.clear();
      Object.entries(data.sheets ?? {}).forEach(([sheetId, sheet]) => {
        applyCellMatrix(sheetId, (sheet as { cellData: unknown }).cellData);
      });
      return workbook;
    }),
    executeCommand: vi.fn(async (id: string, params: Record<string, unknown>) => {
      if (id === 'set-range-values' && !editable) {
        rejectedCommands.push(id);
        throw new Error('No permission to edit readonly workbook');
      }
      commands.push({ id, params });
      if (id === 'set-range-values-mutation') {
        applyCellMatrix(params.subUnitId as string, params.cellValue);
        commandListener?.({ id, params });
      }
      return true;
    }),
    getActiveSheet: vi.fn(() => ({ worksheet: { getSheetId: () => 'summary' } })),
    getActiveWorkbook: vi.fn(() => workbook),
    onBeforeCommandExecute: vi.fn<[CommandListener], { dispose(): void }>(() => ({ dispose: vi.fn() })),
    onCommandExecuted: vi.fn((listener: CommandListener) => {
      commandListener = listener;
      return { dispose: vi.fn() };
    }),
    syncExecuteCommand: vi.fn((id: string, params: Record<string, unknown>) => {
      commands.push({ id, params });
      return true;
    })
  };

  return {
    commands,
    rejectedCommands,
    nativeCell: (sheetId: string, row: number, column: number) => nativeCells.get(`${sheetId}:${row}:${column}`),
    createUniver: vi.fn((options?: { presets?: Array<{ config: { container: HTMLElement } }> }) => {
      void options;
      return { univer: { dispose: vi.fn() }, univerAPI };
    }),
    univerAPI,
    workbook,
    lifecycleListeners,
    isEditable: () => editable,
    completePermissionInitialization: () => { editable = true; },
    lifecycle(stage: number) {
      lifecycleStage = stage;
      lifecycleListeners.forEach((listener) => listener({ stage }));
    },
    reset: () => {
      workbookData = undefined;
      commandListener = undefined;
      commands.length = 0;
      rejectedCommands.length = 0;
      nativeCells.clear();
      workbooks.length = 0;
      lifecycleStage = 2;
      editable = true;
      lifecycleListeners.clear();
      workbook.getSheetBySheetId.mockClear();
      workbook.setEditable.mockClear();
      workbook.setActiveSheet.mockClear();
      Object.values(univerAPI).forEach((mock) => { if (typeof mock === 'function') mock.mockClear(); });
    },
    emitCommand: (command: NativeCommand, options?: { fromFormula?: boolean }) => commandListener?.(command, options),
    workbooks
  };
});

vi.mock('./univerRuntime', () => ({
  createUniver: univerState.createUniver
}));

vi.mock('@univerjs/preset-sheets-core', () => ({
  AddWorksheetMergeCommand: { id: 'add-merge' },
  CalculationMode: { NO_CALCULATION: 2 },
  RemoveWorksheetMergeCommand: { id: 'remove-merge' },
  ScrollToCellCommand: { id: 'scroll-to-cell' },
  SelectRangeCommand: { id: 'select-range' },
  SetActivateCellEditOperation: { id: 'activate-editor' },
  SetColWidthCommand: { id: 'set-col-width' },
  SetFrozenCommand: { id: 'set-frozen' },
  SetRangeValuesCommand: { id: 'set-range-values' },
  SetRangeValuesMutation: { id: 'set-range-values-mutation' },
  SetRowHeightCommand: { id: 'set-row-height' },
  SetSelectionsOperation: { id: 'set-selections' },
  UniverSheetsCorePreset: vi.fn((config) => ({ config }))
}));

vi.mock('@univerjs/preset-sheets-core/locales/zh-CN', () => ({ default: {} }));

const defaultStyle = {
  bold: false,
  italic: false,
  horizontalAlignment: 'LEFT' as const,
  verticalAlignment: 'TOP' as const,
  border: 'NONE' as const,
  fill: 'NONE' as const,
  visible: true
};

describe('UniverSpreadsheetCanvasAdapter', () => {
  beforeEach(() => {
    univerState.reset();
    univerState.createUniver.mockClear();
  });

  it.each(['enter', 'cancel', 'dispose'])('respects a grid entry request before Rendered: %s', async (action) => {
    univerState.lifecycle(1);
    const adapter = new UniverSpreadsheetCanvasAdapter();
    const container = document.createElement('div');
    const entry = document.createElement('button');
    document.body.append(entry, container);
    try {
      adapter.mount(container, workbook());
      entry.focus();
      adapter.focusGrid();
      expect(document.activeElement).toBe(entry);
      if (action === 'cancel') adapter.cancelGridFocus();
      if (action === 'dispose') {
        adapter.dispose();
        adapter.mount(container, workbook());
      }
      const grid = document.createElement('canvas');
      grid.id = 'univer-sheet-main-canvas_report';
      grid.dataset.uComp = 'render-canvas';
      container.firstElementChild!.appendChild(grid);
      univerState.lifecycle(2);
      await Promise.resolve();
      expect(document.activeElement).toBe(action === 'enter' ? grid : entry);
    } finally {
      adapter.dispose();
      container.remove();
      entry.remove();
    }
  });

  it('initializes native selection only after Rendered and only once for the current session', () => {
    univerState.lifecycle(1);
    const adapter = new UniverSpreadsheetCanvasAdapter();
    adapter.mount(document.createElement('div'), workbook());

    expect(univerState.commands.filter((command) => command.id === 'select-range')).toHaveLength(0);
    univerState.lifecycle(2);
    expect(univerState.commands.filter((command) => command.id === 'select-range')).toHaveLength(1);
    expect(univerState.commands.find(command => command.id === 'select-range')?.params)
      .toMatchObject({ unitId: 'reporting-workbook', subUnit: 'summary' });
    univerState.lifecycle(3);
    expect(univerState.commands.filter((command) => command.id === 'select-range')).toHaveLength(1);
    adapter.dispose();
  });

  it('prevents deferred editor activation from taking focus outside the sheet and permits grid entry', async () => {
    const adapter = new UniverSpreadsheetCanvasAdapter();
    const container = document.createElement('div');
    const formula = document.createElement('input');
    const portal = document.createElement('div');
    portal.id = 'univer-doc-selection-container-test';
    const editor = document.createElement('div');
    editor.dataset.uComp = 'editor';
    editor.setAttribute('contenteditable', 'true');
    portal.appendChild(editor);
    document.body.append(formula, container, portal);
    try {
      adapter.mount(container, workbook());
      await Promise.resolve();
      const before = univerState.univerAPI.onBeforeCommandExecute.mock.calls.at(-1)![0];
      const viewport = container.firstElementChild as HTMLElement;
      formula.focus();
      before({ id: 'activate-editor', params: {} });
      expect(editor.inert).toBe(true);
      await Promise.resolve();
      expect(editor.inert).toBe(false);
      viewport.appendChild(editor);
      before({ id: 'activate-editor', params: {} });
      expect(editor.inert).toBe(true);
      await Promise.resolve();
      expect(editor.inert).toBe(false);
      const grid = document.createElement('canvas');
      grid.tabIndex = -1;
      viewport.appendChild(grid);
      grid.focus();
      before({ id: 'activate-editor', params: {} });
      expect(editor.inert).toBe(false);
    } finally {
      adapter.dispose();
      portal.remove();
      container.remove();
      formula.remove();
    }
  });

  it('applies only the latest sheet and range after rendering, including during a document rebuild', async () => {
    const adapter = new UniverSpreadsheetCanvasAdapter();
    const initial = workbook();
    adapter.mount(document.createElement('div'), initial);
    const second = { ...initial.sheets[0], sheetKey: 'cash', title: '现金流', cells: [] };
    const next = { ...initial, sheets: [...initial.sheets, second] };
    const acknowledge = vi.fn();
    adapter.subscribe(acknowledge);
    const select = (row: number) => adapter.execute({
      type: 'SELECT',
      selection: {
        sheetKey: 'cash',
        range: { startRowIndex: row, endRowIndex: row, startColumnIndex: 0, endColumnIndex: 0 }
      }
    });
    univerState.commands.length = 0;
    univerState.lifecycle(1);
    adapter.applyDocument(next);
    select(0);
    await vi.waitFor(() => expect(univerState.createUniver).toHaveBeenCalledTimes(2));
    select(3);
    expect(univerState.commands).toEqual([]);
    univerState.lifecycle(2);
    await Promise.resolve();
    expect(univerState.workbook.setActiveSheet).toHaveBeenCalledWith('cash');
    expect(univerState.commands.map((command) => command.id)).toEqual(['select-range', 'scroll-to-cell']);
    expect(univerState.commands[0].params).toMatchObject({ subUnitId: 'cash', range: { startRow: 3 } });
    expect(adapter.getSelection().sheetKey).toBe('cash');
    expect(acknowledge.mock.calls.map(([event]) => event.type)).toEqual(['COMMAND_APPLIED']);
    expect(acknowledge).toHaveBeenCalledWith({ type: 'COMMAND_APPLIED', command: { type: 'SELECT', selection: adapter.getSelection() } });
    adapter.applyDocument({ ...next, sheets: [initial.sheets[0], { ...second, title: '明细' }] });
    await vi.waitFor(() => expect(univerState.createUniver).toHaveBeenCalledTimes(3));
    expect(univerState.commands.at(-2)?.params).toMatchObject({ subUnitId: 'cash', range: { startRow: 3 } });
    adapter.applyDocument(initial);
    await vi.waitFor(() => expect(univerState.createUniver).toHaveBeenCalledTimes(4));
    expect(adapter.getSelection().sheetKey).toBe('summary');
    adapter.dispose();
  });

  it('disposes pending native lifecycle initialization and ignores a prior session late event after remount', () => {
    univerState.lifecycle(1);
    const adapter = new UniverSpreadsheetCanvasAdapter();
    const container = document.createElement('div');
    adapter.mount(container, workbook());
    expect(univerState.lifecycleListeners.size).toBe(1);
    const oldListener = [...univerState.lifecycleListeners][0];
    adapter.dispose();
    expect(univerState.lifecycleListeners.size).toBe(0);
    adapter.mount(container, workbook());
    const permissionUpdates = univerState.workbook.setEditable.mock.calls.length;
    oldListener({ stage: 2 });
    expect(univerState.commands.filter((command) => command.id === 'select-range')).toHaveLength(0);
    expect(univerState.workbook.setEditable).toHaveBeenCalledTimes(permissionUpdates);
    univerState.lifecycle(2);
    expect(univerState.commands.filter((command) => command.id === 'select-range')).toHaveLength(1);
    adapter.dispose();
  });

  it.each([true, false])('reapplies the current readonly=%s after native permission initialization before selecting', (readOnly) => {
    univerState.lifecycle(1);
    const adapter = new UniverSpreadsheetCanvasAdapter();
    adapter.setReadOnly(true);
    adapter.mount(document.createElement('div'), workbook());
    expect(univerState.isEditable()).toBe(false);
    adapter.setReadOnly(readOnly);
    univerState.completePermissionInitialization();
    expect(univerState.isEditable()).toBe(true);
    univerState.workbook.setEditable.mockClear();

    univerState.lifecycle(2);

    expect(univerState.isEditable()).toBe(!readOnly);
    expect(univerState.workbook.setEditable).toHaveBeenLastCalledWith(!readOnly);
    expect(univerState.workbook.setEditable.mock.invocationCallOrder[0])
      .toBeLessThan(univerState.univerAPI.syncExecuteCommand.mock.invocationCallOrder[0]);
    adapter.dispose();
  });

  it('applies native workbook readonly on creation, permission changes and projection remount without cell mutations', () => {
    const adapter = new UniverSpreadsheetCanvasAdapter();
    expect(adapter).toHaveProperty('setReadOnly');
    adapter.setReadOnly(true);
    adapter.mount(document.createElement('div'), workbook());
    expect(univerState.workbook.setEditable).toHaveBeenLastCalledWith(false);
    const count = univerState.createUniver.mock.calls.length;
    adapter.setReadOnly(false);
    expect(univerState.workbook.setEditable).toHaveBeenLastCalledWith(true);
    expect(univerState.createUniver).toHaveBeenCalledTimes(count);
    adapter.setReadOnly(true);
    adapter.dispose();
    adapter.mount(document.createElement('div'), workbook());
    expect(univerState.workbook.setEditable).toHaveBeenLastCalledWith(false);
    expect(univerState.commands.some((command) => command.id === 'set-range-values')).toBe(false);
    adapter.dispose();
  });

  it('keeps the new canvas visible when old session cleanup runs after remount', () => {
    vi.useFakeTimers();
    try {
      const container = document.createElement('div');
      const adapter = new UniverSpreadsheetCanvasAdapter();
      const disposals: Array<ReturnType<typeof vi.fn>> = [];
      for (const marker of ['first', 'second']) {
        univerState.createUniver.mockImplementationOnce((options) => {
          const mount = options?.presets?.[0]?.config.container ?? container;
          mount.textContent = marker;
          const dispose = vi.fn(() => mount.replaceChildren());
          disposals.push(dispose);
          return {
            univer: { dispose },
            univerAPI: univerState.univerAPI
          };
        });
      }

      adapter.mount(container, workbook());
      adapter.dispose();
      expect(disposals[0]).not.toHaveBeenCalled();
      adapter.mount(container, workbook());
      vi.runOnlyPendingTimers();

      expect(disposals[0]).toHaveBeenCalledOnce();
      expect(container.textContent).toBe('second');
    } finally {
      vi.useRealTimers();
    }
  });

  it('projects semantic formulas as display text without letting Univer calculate them', () => {
    const adapter = new UniverSpreadsheetCanvasAdapter();

    adapter.mount(document.createElement('div'), workbook());

    expect(univerState.createUniver.mock.calls[0][0]?.presets?.[0]?.config).toMatchObject({
      formula: { initialFormulaComputing: 2 }
    });
    const sheet = firstWorkbookSheet('summary');
    const profitCell = sheet.cellData[2][7] as { v?: unknown; f?: unknown };
    expect(profitCell.v).toBe('=B3-E3');
    expect(profitCell).not.toHaveProperty('f');
  });

  it('projects a different readonly history version without enabling editing or accepting user commands', async () => {
    const adapter = new UniverSpreadsheetCanvasAdapter();
    adapter.setReadOnly(true);
    const initialDocument = workbook();
    initialDocument.sheets[0].cells[2].style = { ...defaultStyle, fill: 'BLUE', fontSize: 24, fontColor: '#ff0000', numberFormat: '0.0' };
    adapter.mount(document.createElement('div'), initialDocument);
    const listener = vi.fn();
    adapter.subscribe(listener);
    const renderCount = univerState.createUniver.mock.calls.length;
    const nextDocument = workbook();
    nextDocument.sheets[0].cells[2] = {
      ...nextDocument.sheets[0].cells[2], kind: 'VALUE', valueType: 'TEXT', expression: null,
      literal: { type: 'TEXT', value: '历史版本二' }
    };

    adapter.applyDocument(nextDocument);
    await new Promise((resolve) => setTimeout(resolve, 0));

    expect(univerState.nativeCell('summary', 2, 7)).toMatchObject({ v: '历史版本二' });
    for (const property of ['bg', 'fs', 'cl', 'n']) expect(univerState.nativeCell('summary', 2, 7)).not.toHaveProperty(`s.${property}`);
    expect(univerState.createUniver).toHaveBeenCalledTimes(renderCount);
    expect(univerState.rejectedCommands).toEqual([]);
    expect(listener).not.toHaveBeenCalled();
    expect(univerState.workbook.setEditable.mock.calls.every(([value]) => value === false)).toBe(true);
    adapter.execute({ type: 'SET_CELL_VALUE', sheetKey: 'summary', position: { rowIndex: 2, columnIndex: 7 }, value: { type: 'TEXT', value: '越权输入' } });
    await new Promise((resolve) => setTimeout(resolve, 0));
    expect(univerState.rejectedCommands).toEqual(['set-range-values']);
    expect(univerState.nativeCell('summary', 2, 7)).toMatchObject({ v: '历史版本二' });
    expect(listener).toHaveBeenCalledWith({ type: 'UNSUPPORTED_COMMAND', reason: 'UNIVER_COMMAND_NOT_MAPPED' });
    adapter.dispose();
  });

  it('coalesces an expanded paste and a sheet rename into a single complete, correctly sized remount', () => {
    vi.useFakeTimers();
    const adapter = new UniverSpreadsheetCanvasAdapter();
    try {
      adapter.mount(document.createElement('div'), workbook());
      const expanded = workbook({
        cellKey: 'new_value', kind: 'VALUE', valueType: 'TEXT', literal: { type: 'TEXT', value: '末行' },
        style: defaultStyle, position: { sheetKey: 'summary', rowIndex: 499, columnIndex: 30 }
      });
      adapter.applyDocument(expanded);
      const renamed = structuredClone(expanded);
      renamed.sheets[0].title = '汇总';
      adapter.applyDocument(renamed);
      adapter.applyHighlights([{ sheetKey: 'summary', cellKey: 'total_cost', kind: 'FORMULA_DEPENDENCY' }]);
      vi.runOnlyPendingTimers();

      expect(univerState.createUniver).toHaveBeenCalledTimes(2);
      expect(univerState.workbooks[1].sheets?.summary).toMatchObject({ name: '汇总', rowCount: 500, columnCount: 31 });
      expect(univerState.nativeCell('summary', 499, 30)).toMatchObject({ v: '末行' });
      expect(univerState.nativeCell('summary', 2, 4)).toMatchObject({ s: { bg: { rgb: '#fff7e6' } } });
      expect(univerState.commands.filter(command => command.id === 'set-range-values-mutation')).toHaveLength(0);
    } finally {
      adapter.dispose();
      vi.useRealTimers();
    }
  });

  it('projects only changed highlight keys in one mutation per sheet, including removal', async () => {
    const adapter = new UniverSpreadsheetCanvasAdapter();
    adapter.mount(document.createElement('div'), workbook());
    const highlights = ['total_revenue', 'total_cost'].map(cellKey => ({
      sheetKey: 'summary', cellKey, kind: 'FORMULA_DEPENDENCY' as const
    }));
    const mutations = () => univerState.commands.filter(command => command.id === 'set-range-values-mutation');

    adapter.applyHighlights(highlights);
    expect(mutations()).toHaveLength(1);
    expect(univerState.nativeCell('summary', 2, 1)).toMatchObject({ s: { bg: { rgb: '#fff7e6' } } });
    expect(univerState.nativeCell('summary', 2, 4)).toMatchObject({ s: { bg: { rgb: '#fff7e6' } } });
    adapter.applyHighlights([...highlights].reverse());
    expect(mutations()).toHaveLength(1);
    adapter.applyHighlights([highlights[1]]);
    expect(mutations()).toHaveLength(2);
    expect(mutations()[1].params.cellValue).toMatchObject({ 2: { 1: { s: { bg: null } } } });
    expect(mutations()[1].params.cellValue).not.toHaveProperty('2.4');
    expect(univerState.nativeCell('summary', 2, 4)).toMatchObject({ s: { bg: { rgb: '#fff7e6' } } });
    await Promise.resolve();
    adapter.dispose();
  });

  it('projects a format change as one sparse worksheet patch and ignores a repeated document', () => {
    const adapter = new UniverSpreadsheetCanvasAdapter();
    adapter.mount(document.createElement('div'), workbook());
    const next = workbook();
    next.sheets[0].cells.slice(0, 2).forEach(cell => { cell.style = { ...cell.style, italic: true }; });
    adapter.applyDocument(next);
    adapter.applyDocument(structuredClone(next));

    const mutations = univerState.commands.filter(command => command.id === 'set-range-values-mutation');
    expect(mutations).toHaveLength(1);
    expect(mutations[0].params.cellValue).toMatchObject({ 2: { 1: { s: { it: 1 } }, 4: { s: { it: 1 } } } });
    expect(mutations[0].params.cellValue).not.toHaveProperty('2.7');
    expect(univerState.createUniver).toHaveBeenCalledOnce();
    adapter.dispose();
  });

  it('projects and clears dependency highlights in readonly without document edit events', async () => {
    const adapter = new UniverSpreadsheetCanvasAdapter();
    adapter.setReadOnly(true);
    adapter.mount(document.createElement('div'), workbook());
    const listener = vi.fn();
    adapter.subscribe(listener);

    adapter.applyHighlights([{ sheetKey: 'summary', cellKey: 'total_revenue', kind: 'FORMULA_DEPENDENCY' }]);
    await new Promise((resolve) => setTimeout(resolve, 0));
    expect(univerState.nativeCell('summary', 2, 1)).toMatchObject({ s: { bg: { rgb: '#fff7e6' } } });
    adapter.applyHighlights([]);
    await new Promise((resolve) => setTimeout(resolve, 0));
    expect(univerState.nativeCell('summary', 2, 1)).not.toHaveProperty('s.bg');
    expect(univerState.rejectedCommands).toEqual([]);
    expect(univerState.workbook.setEditable.mock.calls.every(([value]) => value === false)).toBe(true);
    expect(listener).not.toHaveBeenCalled();
    adapter.dispose();
  });

  it('normalizes a native F2 formula even when the semantic document is unchanged', async () => {
    const adapter = new UniverSpreadsheetCanvasAdapter();
    adapter.mount(document.createElement('div'), workbook());
    const listener = vi.fn();
    adapter.subscribe(listener);
    await univerState.univerAPI.executeCommand('set-range-values-mutation', {
      subUnitId: 'summary', cellValue: { 2: { 7: { f: '=B3-E3', v: null, p: null, si: null } } }
    });
    expect(listener).toHaveBeenCalledWith(expect.objectContaining({ command: expect.objectContaining({ type: 'SET_CELL_EXPRESSION' }) }));
    listener.mockClear();

    adapter.applyDocument(workbook());
    await new Promise((resolve) => setTimeout(resolve, 0));

    expect(univerState.nativeCell('summary', 2, 7)).toMatchObject({ v: '=B3-E3' });
    expect(univerState.nativeCell('summary', 2, 7)).not.toHaveProperty('f');
    expect(listener).not.toHaveBeenCalled();
    adapter.dispose();
  });

  it('removes unsupported native formula, rich text and shared formula carriers from trusted projection', async () => {
    const adapter = new UniverSpreadsheetCanvasAdapter();
    adapter.mount(document.createElement('div'), workbook());
    await univerState.univerAPI.executeCommand('set-range-values-mutation', {
      subUnitId: 'summary', cellValue: { 2: { 7: { f: '=B3-E3', p: { body: { dataStream: '旧富文本\r\n' } }, si: 'shared-formula', v: 123 } } }
    });
    const nextDocument = workbook();
    nextDocument.sheets[0].cells[2] = {
      ...nextDocument.sheets[0].cells[2], kind: 'VALUE', valueType: 'TEXT', expression: null,
      literal: { type: 'TEXT', value: '当前语义文本' }
    };

    adapter.applyDocument(nextDocument);
    await new Promise((resolve) => setTimeout(resolve, 0));

    expect(univerState.nativeCell('summary', 2, 7)).toMatchObject({ v: '当前语义文本' });
    for (const carrier of ['f', 'p', 'si']) expect(univerState.nativeCell('summary', 2, 7)).not.toHaveProperty(carrier);
    adapter.dispose();
  });

  it('keeps expression edits as display text when patching the canvas projection', async () => {
    const adapter = new UniverSpreadsheetCanvasAdapter();
    adapter.mount(document.createElement('div'), workbook());
    univerState.commands.length = 0;

    adapter.execute({
      type: 'SET_CELL_EXPRESSION',
      sheetKey: 'summary',
      cellKey: 'total_profit',
      expression: profitExpression()
    });
    await Promise.resolve();

    const valueCommand = univerState.commands.find((command) => command.id === 'set-range-values');
    expect(valueCommand?.params.value).toMatchObject({ v: '=B3-E3' });
    expect(valueCommand?.params.value).not.toHaveProperty('f');
  });

  it('brings the selected address into view without turning a jump into an edit', async () => {
    const adapter = new UniverSpreadsheetCanvasAdapter();
    adapter.mount(document.createElement('div'), workbook());
    univerState.commands.length = 0;
    adapter.execute({
      type: 'SELECT', selection: {
        sheetKey: 'summary', range: { startRowIndex: 69, startColumnIndex: 25, endRowIndex: 69, endColumnIndex: 25 }
      }
    });
    await Promise.resolve();
    expect(univerState.commands.map(item => item.id)).toEqual(['select-range', 'scroll-to-cell']);
    expect(univerState.commands[1].params.range).toMatchObject({ startRow: 69, startColumn: 25 });
    adapter.dispose();
  });

  it('patches a newly styled placeholder cell without recreating the workbook or resetting selection', async () => {
    const adapter = new UniverSpreadsheetCanvasAdapter();
    adapter.mount(document.createElement('div'), workbook());
    adapter.execute({
      type: 'SELECT',
      selection: {
        sheetKey: 'summary',
        range: { startRowIndex: 5, startColumnIndex: 2, endRowIndex: 5, endColumnIndex: 2 }
      }
    });
    await Promise.resolve();
    univerState.commands.length = 0;
    const renderCountAfterMount = univerState.createUniver.mock.calls.length;

    adapter.applyDocument(workbook({
      cellKey: 'cell_r6_c3',
      position: { sheetKey: 'summary', rowIndex: 5, columnIndex: 2 },
      kind: 'PLACEHOLDER',
      valueType: 'NULL',
      style: { ...defaultStyle, fill: 'YELLOW' }
    }));
    await new Promise((resolve) => setTimeout(resolve, 0));

    expect(univerState.createUniver).toHaveBeenCalledTimes(renderCountAfterMount);
    expect(adapter.getSelection()).toEqual({
      sheetKey: 'summary',
      range: { startRowIndex: 5, startColumnIndex: 2, endRowIndex: 5, endColumnIndex: 2 }
    });
    const valueCommand = univerState.commands.find((command) => command.id === 'set-range-values-mutation');
    expect(valueCommand?.params).toMatchObject({
      subUnitId: 'summary',
      cellValue: { 5: { 2: { s: { bg: { rgb: '#fff1b8' } } } } }
    });
  });

  it('maps in-cell formula text edits back to semantic expression commands', () => {
    const adapter = new UniverSpreadsheetCanvasAdapter();
    const listener = vi.fn();
    adapter.mount(document.createElement('div'), workbook());
    adapter.subscribe(listener);

    univerState.emitCommand({
      id: 'set-range-values',
      params: {
        subUnitId: 'summary',
        range: { startRow: 2, endRow: 2, startColumn: 7, endColumn: 7 },
        value: { v: '=B3-E3' }
      }
    });

    expect(listener).toHaveBeenCalledWith({
      type: 'COMMAND_APPLIED',
      command: {
        type: 'SET_CELL_EXPRESSION',
        sheetKey: 'summary',
        cellKey: 'total_profit',
        expression: profitExpression()
      }
    });
  });

  it('resolves new paste targets before parsing formulas and ignores delayed Univer calculations', () => {
    const adapter = new UniverSpreadsheetCanvasAdapter();
    const original = workbook();
    original.sheets.push({ ...original.sheets[0], sheetKey: 'other', cells: [{
      ...original.sheets[0].cells[0], cellKey: 'cell_r3_c3', position: { sheetKey: 'other', rowIndex: 0, columnIndex: 0 }
    }] });
    let draft = original;
    adapter.mount(document.createElement('div'), original);
    const events: string[] = [];
    adapter.subscribe(event => {
      if (event.type === 'COMMAND_APPLIED') {
        events.push(event.command.type);
        draft = applyReportCanvasCommand(draft, event.command);
      } else events.push(event.type);
    });
    const id = 'set-range-values-mutation';
    univerState.emitCommand({ id, params: { subUnitId: 'summary', cellValue: {
      2: { 2: { v: 42 }, 3: { f: '=C3*2', v: null }, 5: { v: '=G3' }, 6: { v: '备注' } }
    } } });
    univerState.emitCommand({ id, params: { subUnitId: 'summary', cellValue: { 2: { 3: { v: 84, t: 2 } } } } }, { fromFormula: true });
    expect(events).toEqual(['BATCH_CELL_EDITS']);
    expect(original.sheets[0].cells).toHaveLength(3);
    const cells = draft.sheets[0].cells;
    expect(cells).toHaveLength(7);
    expect(cells).toEqual(expect.arrayContaining([
      expect.objectContaining({ cellKey: 'cell_r3_c3_2', literal: { type: 'NUMBER', value: 42 } }),
      expect.objectContaining({ cellKey: 'cell_r3_c4', kind: 'FORMULA', valueType: 'NUMBER', expression: {
        type: 'BINARY', operator: 'MULTIPLY', left: { type: 'CELL_REF', cellKey: 'cell_r3_c3_2' },
        right: { type: 'LITERAL', value: { type: 'NUMBER', value: 2 } }
      } }),
      expect.objectContaining({ cellKey: 'cell_r3_c6', kind: 'FORMULA', valueType: 'TEXT', expression: {
        type: 'CELL_REF', cellKey: 'cell_r3_c7'
      } })
    ]));
    adapter.dispose();
  });

  it('maps a formula entered in a blank cell without requiring a previous style edit', () => {
    const adapter = new UniverSpreadsheetCanvasAdapter();
    let draft = workbook();
    adapter.mount(document.createElement('div'), draft);
    adapter.subscribe(event => {
      if (event.type === 'COMMAND_APPLIED') draft = applyReportCanvasCommand(draft, event.command);
    });
    univerState.emitCommand({ id: 'set-range-values', params: { subUnitId: 'summary',
      range: { startRow: 3, endRow: 3, startColumn: 0, endColumn: 0 }, value: { v: '=B3-E3' } } });
    expect(draft.sheets[0].cells[3]).toMatchObject({
      cellKey: 'cell_r4_c1', kind: 'FORMULA', valueType: 'NUMBER', expression: profitExpression()
    });
    adapter.dispose();
  });

  it('resolves pasted formula chains in both directions using the new values and types', () => {
    const adapter = new UniverSpreadsheetCanvasAdapter();
    let draft = workbook();
    adapter.mount(document.createElement('div'), draft);
    adapter.subscribe(event => {
      if (event.type === 'COMMAND_APPLIED') draft = applyReportCanvasCommand(draft, event.command);
    });
    univerState.emitCommand({ id: 'set-range-values-mutation', params: { subUnitId: 'summary', cellValue: {
      2: { 1: { f: '=C3' }, 2: { f: '=UPPER(D3)' }, 3: { v: 'text' } },
      3: { 0: { v: 42 }, 1: { f: '=A4*2' }, 2: { f: '=B4' }, 3: { f: '=ROUND(C4)' }, 4: { f: '=D4' } }
    } } });
    const cells = draft.sheets[0].cells;
    const at = (row: number, column: number) => cells.find(cell => cell.position.rowIndex === row && cell.position.columnIndex === column);
    expect(at(2, 1)).toMatchObject({ kind: 'FORMULA', valueType: 'TEXT', expression: { type: 'CELL_REF', cellKey: at(2, 2)!.cellKey } });
    expect(at(2, 2)).toMatchObject({ kind: 'FORMULA', valueType: 'TEXT' });
    for (const column of [1, 2, 3, 4]) expect(at(3, column)).toMatchObject({ kind: 'FORMULA', valueType: 'NUMBER' });
    adapter.dispose();
  });

  it('rolls back the whole native paste and warns when a formula cannot be mapped', async () => {
    const adapter = new UniverSpreadsheetCanvasAdapter();
    const listener = vi.fn();
    adapter.mount(document.createElement('div'), workbook());
    adapter.subscribe(listener);
    await univerState.univerAPI.executeCommand('set-range-values-mutation', {
      subUnitId: 'summary', cellValue: { 2: { 1: { v: 42 }, 3: { f: '=Z99', v: null } } }
    });
    await new Promise(resolve => setTimeout(resolve, 0));
    expect(listener).toHaveBeenCalledTimes(1);
    expect(listener).toHaveBeenCalledWith({ type: 'UNSUPPORTED_COMMAND', reason: 'UNIVER_FORMULA_NOT_MAPPED' });
    expect(univerState.nativeCell('summary', 2, 1)).toEqual(firstWorkbookSheet('summary').cellData[2][1]);
    expect(univerState.nativeCell('summary', 2, 3)).toBeUndefined();
    adapter.dispose();
  });

  it('maps plain in-cell text edits back to semantic value commands', () => {
    const adapter = new UniverSpreadsheetCanvasAdapter();
    const listener = vi.fn();
    adapter.mount(document.createElement('div'), workbook());
    adapter.subscribe(listener);

    univerState.emitCommand({
      id: 'set-range-values',
      params: {
        subUnitId: 'summary',
        range: { startRow: 5, endRow: 5, startColumn: 2, endColumn: 2 },
        value: { v: '销售表头' }
      }
    });

    expect(listener).toHaveBeenCalledWith({
      type: 'COMMAND_APPLIED',
      command: {
        type: 'SET_CELL_VALUE',
        sheetKey: 'summary',
        position: { rowIndex: 5, columnIndex: 2 },
        value: { type: 'TEXT', value: '销售表头' }
      }
    });
  });

  it('accepts native clear markers when undoing a paste without discarding the other cells', () => {
    const adapter = new UniverSpreadsheetCanvasAdapter();
    const listener = vi.fn();
    adapter.mount(document.createElement('div'), workbook());
    adapter.subscribe(listener);
    univerState.emitCommand({
      id: 'set-range-values-mutation',
      params: { subUnitId: 'summary', cellValue: { 2: { 1: null, 4: { v: 25 } } } }
    });
    expect(listener).toHaveBeenCalledWith({
      type: 'COMMAND_APPLIED',
      command: {
        type: 'BATCH_CELL_EDITS', sheetKey: 'summary',
        edits: [
          { type: 'SET_CELL_VALUE', sheetKey: 'summary', position: { rowIndex: 2, columnIndex: 1 }, value: null },
          { type: 'SET_CELL_VALUE', sheetKey: 'summary', position: { rowIndex: 2, columnIndex: 4 }, value: { type: 'NUMBER', value: 25 } }
        ]
      }
    });
    adapter.dispose();
  });

  it('maps a multi-cell paste mutation to one semantic batch', () => {
    const adapter = new UniverSpreadsheetCanvasAdapter();
    const listener = vi.fn();
    adapter.mount(document.createElement('div'), workbook());
    adapter.subscribe(listener);

    univerState.emitCommand({
      id: 'set-range-values-mutation',
      params: {
        subUnitId: 'summary',
        cellValue: { 5: { 2: { v: '科目编码' }, 3: { v: '科目名称' } } }
      }
    });

    expect(listener).toHaveBeenCalledWith({
      type: 'COMMAND_APPLIED',
      command: {
        type: 'BATCH_CELL_EDITS',
        sheetKey: 'summary',
        edits: [
          { type: 'SET_CELL_VALUE', sheetKey: 'summary', position: { rowIndex: 5, columnIndex: 2 }, value: { type: 'TEXT', value: '科目编码' } },
          { type: 'SET_CELL_VALUE', sheetKey: 'summary', position: { rowIndex: 5, columnIndex: 3 }, value: { type: 'TEXT', value: '科目名称' } }
        ]
      }
    });
  });

  it('maps a multi-cell range command to the same semantic batch', () => {
    const adapter = new UniverSpreadsheetCanvasAdapter();
    const listener = vi.fn();
    adapter.mount(document.createElement('div'), workbook());
    adapter.subscribe(listener);

    univerState.emitCommand({
      id: 'set-range-values',
      params: { subUnitId: 'summary', value: { 5: { 2: { v: '科目编码' }, 3: { v: '科目名称' } } } }
    });

    expect(listener).toHaveBeenCalledWith({
      type: 'COMMAND_APPLIED',
      command: {
        type: 'BATCH_CELL_EDITS',
        sheetKey: 'summary',
        edits: [
          { type: 'SET_CELL_VALUE', sheetKey: 'summary', position: { rowIndex: 5, columnIndex: 2 }, value: { type: 'TEXT', value: '科目编码' } },
          { type: 'SET_CELL_VALUE', sheetKey: 'summary', position: { rowIndex: 5, columnIndex: 3 }, value: { type: 'TEXT', value: '科目名称' } }
        ]
      }
    });
  });
});

function firstWorkbookSheet(sheetKey: string) {
  const workbookData = univerState.workbooks[0] as {
    sheets: Record<string, { cellData: Record<number, Record<number, unknown>> }>;
  } | undefined;
  if (workbookData === undefined) {
    throw new Error('Expected workbook to be created');
  }
  return workbookData.sheets[sheetKey];
}

function workbook(extraCell?: ReportWorkbookDocument['sheets'][number]['cells'][number]): ReportWorkbookDocument {
  return {
    sheets: [{
      sheetKey: 'summary',
      title: '收入利润分析',
      cells: [{
        cellKey: 'total_revenue',
        position: { sheetKey: 'summary', rowIndex: 2, columnIndex: 1 },
        kind: 'FORMULA',
        valueType: 'NUMBER',
        expression: aggregateExpression('revenue'),
        style: defaultStyle
      }, {
        cellKey: 'total_cost',
        position: { sheetKey: 'summary', rowIndex: 2, columnIndex: 4 },
        kind: 'FORMULA',
        valueType: 'NUMBER',
        expression: aggregateExpression('cost'),
        style: defaultStyle
      }, {
        cellKey: 'total_profit',
        position: { sheetKey: 'summary', rowIndex: 2, columnIndex: 7 },
        kind: 'FORMULA',
        valueType: 'NUMBER',
        expression: profitExpression(),
        style: defaultStyle
      }, ...(extraCell === undefined ? [] : [extraCell])],
      mergedRanges: [],
      repeatRegions: []
    }]
  };
}

function profitExpression(): ReportExpression {
  return {
    type: 'BINARY',
    operator: 'SUBTRACT',
    left: { type: 'CELL_REF', cellKey: 'total_revenue' },
    right: { type: 'CELL_REF', cellKey: 'total_cost' }
  };
}

function aggregateExpression(fieldKey: string): ReportExpression {
  return {
    type: 'AGGREGATE',
    operation: 'SUM',
    scope: 'DATASET',
    expression: {
      type: 'DATASET_FIELD_REF',
      datasetKey: 'sales',
      fieldKey
    }
  };
}
