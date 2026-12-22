import { act, cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../../test-support/renderWithDesign';
import type { ContractSignFieldDefinition } from '../../../../entities/contract/types';
import type { ContractPdfDocumentHandle, ContractPdfPageHandle, ContractPdfViewport } from './pdfJsAdapter';
import { ContractPdfPageCanvas, type ContractPdfPageCanvasProps } from './ContractPdfPageCanvas';

afterEach(cleanup);

const field: ContractSignFieldDefinition = {
  fieldKey: 'A', signerKey: 'S', actionsBySignerType: {}, positionType: 'COORDINATE', pageNo: 1,
  x: '24', y: '60', width: '96', height: '40', coordinateOrigin: 'PDF_BOTTOM_LEFT'
};

// 90° rotation exchanges the axes. A CSS pixel is half a PDF unit at twice the scale.
function createPage(pageNo = 1): ContractPdfPageHandle {
  return {
    pageNo, render: vi.fn(async () => undefined),
    getViewport: scale => ({
      width: 800 * scale, height: 600 * scale,
      convertToViewportPoint: (x: number, y: number) => [y * scale, x * scale],
      convertToPdfPoint: (x: number, y: number) => [y / scale, x / scale]
    } as ContractPdfViewport)
  };
}

function config(getPage: ContractPdfDocumentHandle['getPage'] = async number => createPage(number)) {
  return {
    document: { pageCount: 2, getPage, destroy: vi.fn() },
    pageNo: 1, pageSize: { width: 600, height: 800 }, fields: [field], selectedFieldIndex: 0,
    signerColors: new Map(), onSelect: vi.fn(), onFieldsChange: vi.fn()
  } satisfies ContractPdfPageCanvasProps;
}

it('keeps the current page when an older request returns late', async () => {
  let finish!: (page: ContractPdfPageHandle) => void;
  const oldPage = createPage();
  const props = config(pageNo => pageNo === 1
    ? new Promise(resolve => { finish = resolve; }) : Promise.resolve(createPage(2)));
  const view = renderWithDesign(<ContractPdfPageCanvas {...props} />);
  view.rerender(<ContractPdfPageCanvas {...props} pageNo={2} scale={2} fields={[{ ...field, pageNo: 2 }]} />);
  const region = screen.getByRole('group', { name: '合同 PDF 第 2 页' });
  expect(await screen.findByRole('button', { name: '签署区 A' })).toBeVisible();
  await act(async () => finish(oldPage));
  expect(oldPage.render).not.toHaveBeenCalled();
  expect(region).toHaveStyle({ width: '1600px' });
  expect(region.querySelector('canvas')).toHaveAttribute('height', '1200');
});

it('aborts an obsolete paint when the scale changes and ignores its late rejection', async () => {
  const page = createPage();
  let fail!: () => void;
  let paint: AbortSignal | undefined;
  page.render = vi.fn(async (_, viewport, signal) => {
    if (viewport.width !== 800) return;
    paint = signal;
    await new Promise<void>((_, reject) => { fail = () => reject(new Error('cancelled')); });
  });
  const props = config(async () => page);
  const view = renderWithDesign(<ContractPdfPageCanvas {...props} />);
  await waitFor(() => expect(paint).toBeDefined());
  expect(screen.queryByRole('button', { name: '签署区 A' })).toBeNull();
  view.rerender(<ContractPdfPageCanvas {...props} scale={2} />);
  expect(paint?.aborted).toBe(true);
  await act(async () => fail());
  expect(await screen.findByRole('button', { name: '签署区 A' })).toHaveStyle({ left: '120px' });
  expect(screen.queryByRole('alert')).toBeNull();
});

it('retries only the failed page and retains the draft', async () => {
  const page = createPage();
  page.render = vi.fn().mockRejectedValueOnce(new Error('paint')).mockResolvedValue(undefined);
  const props = config(async () => page);
  renderWithDesign(<ContractPdfPageCanvas {...props} />);
  await userEvent.click(await screen.findByRole('button', { name: '重试' }));
  expect(await screen.findByRole('button', { name: '签署区 A' })).toHaveAttribute('aria-pressed', 'true');
  expect(page.render).toHaveBeenCalledTimes(2);
  expect(props.onFieldsChange).not.toHaveBeenCalled();
});

it('moves and resizes in screen coordinates, then returns focus after deletion', async () => {
  const props = config();
  renderWithDesign(<ContractPdfPageCanvas {...props} scale={2} />);
  const button = await screen.findByRole('button', { name: '签署区 A' });
  button.focus();
  fireEvent.keyDown(button, { key: 'ArrowRight' });
  expect(props.onFieldsChange).toHaveBeenLastCalledWith([{ ...field, y: '60.5' }]);
  fireEvent.keyDown(button, { key: 'ArrowDown', shiftKey: true });
  expect(props.onFieldsChange).toHaveBeenLastCalledWith([{ ...field, width: '96.5' }]);
  fireEvent.keyDown(button, { key: 'ArrowDown', metaKey: true });
  expect(props.onFieldsChange).toHaveBeenCalledTimes(2);
  fireEvent.keyDown(button, { key: 'Delete' });
  expect(props.onFieldsChange).toHaveBeenLastCalledWith([]);
  expect(screen.getByRole('group', { name: '合同 PDF 第 1 页' })).toHaveFocus();
});

it('permits selection but never mutates a read-only preview', async () => {
  const props = config();
  renderWithDesign(<ContractPdfPageCanvas {...props} readonly />);
  const button = await screen.findByRole('button', { name: '签署区 A' });
  button.focus();
  await userEvent.keyboard('{Enter}{Space}{ArrowRight}{Delete}{Backspace}');
  expect(props.onSelect).toHaveBeenCalledWith(0);
  expect(props.onFieldsChange).not.toHaveBeenCalled();
  expect(button.querySelector('[data-corner]')).toBeNull();
});

it('targets one row while the author is editing duplicate identifiers', async () => {
  const props = config();
  const second = { ...field, y: '192' };
  renderWithDesign(<ContractPdfPageCanvas {...props} fields={[field, second]} selectedFieldIndex={1} />);
  const buttons = await screen.findAllByRole('button', { name: '签署区 A' });
  expect(buttons[0]).toHaveAttribute('aria-pressed', 'false');
  expect(buttons[1]).toHaveAttribute('aria-pressed', 'true');
  fireEvent.keyDown(buttons[1], { key: 'ArrowRight' });
  expect(props.onFieldsChange).toHaveBeenLastCalledWith([field, { ...second, y: '193' }]);
  fireEvent.keyDown(buttons[1], { key: 'Delete' });
  expect(props.onFieldsChange).toHaveBeenLastCalledWith([field]);
  expect(props.onSelect).toHaveBeenCalledWith(0);
});
