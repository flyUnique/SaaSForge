import { fireEvent, render } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';

import type { ReportCanvasEvent, ReportCanvasSelection } from '../../../entities/reporting/canvasTypes';
import type { ReportWorkbookDocument } from '../../../entities/reporting/definitionTypes';
import type { SpreadsheetCanvasAdapter } from './SpreadsheetCanvasAdapter';
import { SpreadsheetCanvasHost } from './SpreadsheetCanvasHost';

const defaultStyle = {
  bold: false,
  italic: false,
  horizontalAlignment: 'LEFT' as const,
  verticalAlignment: 'TOP' as const,
  border: 'NONE' as const,
  fill: 'NONE' as const,
  visible: true
};

const documentA = workbook('revenue');
const documentB = workbook('profit');

describe('SpreadsheetCanvasHost', () => {
  it('cancels a pending grid entry on Escape or when the user moves away', () => {
    const adapter = { ...fakeAdapter(), focusGrid: vi.fn(), cancelGridFocus: vi.fn() };
    const { getByRole } = render(
      <SpreadsheetCanvasHost adapter={adapter} document={documentA} onEvent={vi.fn()} />
    );
    const entry = getByRole('button', { name: '进入工作表' });
    entry.focus();
    fireEvent.click(entry);
    fireEvent.keyDown(entry, { key: 'Escape' });
    expect(adapter.cancelGridFocus).toHaveBeenCalledTimes(1);
    fireEvent.click(entry);
    entry.blur();
    expect(adapter.cancelGridFocus).toHaveBeenCalledTimes(2);
    expect(adapter.focusGrid).toHaveBeenCalledTimes(2);
  });

  it('releases a partially mounted native session on failure and can mount a fresh adapter', () => {
    const failed = fakeAdapter();
    const fallback = vi.fn();
    const changed = vi.fn();
    failed.mount.mockImplementationOnce(() => { throw new Error('initialization failed'); });
    const { rerender } = render(<SpreadsheetCanvasHost adapter={failed} document={documentA} onMountFailure={fallback} onEvent={changed} />);
    expect(fallback).toHaveBeenCalledOnce();
    expect(failed.dispose).toHaveBeenCalledOnce();
    expect(failed.applyDocument).not.toHaveBeenCalled();
    expect(failed.applyHighlights).not.toHaveBeenCalled();
    expect(changed).not.toHaveBeenCalled();
    const recovered = fakeAdapter();
    rerender(<SpreadsheetCanvasHost adapter={recovered} document={documentB} onMountFailure={fallback} onEvent={changed} />);
    expect(recovered.mount).toHaveBeenCalledWith(expect.any(HTMLElement), documentB);
    expect(recovered.applyHighlights).toHaveBeenCalledOnce();
    expect(failed.dispose).toHaveBeenCalledOnce();
  });

  it('applies readonly before native mount and updates it without remounting or applying a document', () => {
    const adapter = fakeAdapter();
    const onEvent = vi.fn();
    const { rerender, unmount } = render(<SpreadsheetCanvasHost adapter={adapter} document={documentA} readOnly onEvent={onEvent} />);
    expect(adapter.setReadOnly).toHaveBeenCalledWith(true);
    expect(adapter.setReadOnly.mock.invocationCallOrder[0]).toBeLessThan(adapter.mount.mock.invocationCallOrder[0]);
    rerender(<SpreadsheetCanvasHost adapter={adapter} document={documentA} readOnly={false} onEvent={onEvent} />);
    expect(adapter.setReadOnly).toHaveBeenLastCalledWith(false);
    expect(adapter.mount).toHaveBeenCalledOnce();
    expect(adapter.applyDocument).not.toHaveBeenCalled();
    expect(onEvent.mock.calls.every(([event]) => event.type === 'SELECTION_CHANGED')).toBe(true);
    unmount();
  });

  it('mounts adapter once, reports its initial selection, applies later document changes and disposes on unmount', () => {
    const adapter = fakeAdapter();
    const onEvent = vi.fn();
    const { rerender, unmount } = render(
      <SpreadsheetCanvasHost adapter={adapter} document={documentA} onEvent={onEvent} />
    );

    expect(adapter.mount).toHaveBeenCalledTimes(1);
    expect(adapter.applyDocument).not.toHaveBeenCalled();
    expect(onEvent).toHaveBeenCalledWith({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'sheet_1',
        range: { startRowIndex: 0, startColumnIndex: 0, endRowIndex: 0, endColumnIndex: 0 },
        activeCellKey: 'revenue'
      }
    });

    rerender(<SpreadsheetCanvasHost adapter={adapter} document={documentB} onEvent={vi.fn()} />);

    expect(adapter.mount).toHaveBeenCalledTimes(1);
    expect(adapter.applyDocument).toHaveBeenCalledTimes(1);
    expect(adapter.applyDocument).toHaveBeenLastCalledWith(documentB);

    unmount();

    expect(adapter.dispose).toHaveBeenCalledTimes(1);
  });
});

function fakeAdapter(): SpreadsheetCanvasAdapter & {
  mount: ReturnType<typeof vi.fn>;
  applyDocument: ReturnType<typeof vi.fn>;
  applyHighlights: ReturnType<typeof vi.fn>;
  dispose: ReturnType<typeof vi.fn>;
  setReadOnly: ReturnType<typeof vi.fn>;
} {
  const selection: ReportCanvasSelection = {
    sheetKey: 'sheet_1',
    range: { startRowIndex: 0, startColumnIndex: 0, endRowIndex: 0, endColumnIndex: 0 },
    activeCellKey: 'revenue'
  };
  const listeners = new Set<(event: ReportCanvasEvent) => void>();

  return {
    mount: vi.fn(),
    applyDocument: vi.fn(),
    applyHighlights: vi.fn(),
    getSelection: () => selection,
    execute: vi.fn(),
    subscribe: (listener) => {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    dispose: vi.fn(),
    setReadOnly: vi.fn()
  };
}

function workbook(cellKey: string): ReportWorkbookDocument {
  return {
    sheets: [{
      sheetKey: 'sheet_1',
      title: 'Sheet 1',
      cells: [{
        cellKey,
        position: { sheetKey: 'sheet_1', rowIndex: 0, columnIndex: 0 },
        kind: 'VALUE',
        valueType: 'NUMBER',
        literal: { type: 'NUMBER', value: 1 },
        style: defaultStyle
      }],
      mergedRanges: [],
      repeatRegions: []
    }]
  };
}
