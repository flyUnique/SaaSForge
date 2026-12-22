import { afterEach, expect, it, vi } from 'vitest';
const mocks = vi.hoisted(() => ({
  getDocument: vi.fn(), terminate: vi.fn(), destroy: vi.fn().mockResolvedValue(undefined),
  getPage: vi.fn(), cancel: vi.fn(), render: vi.fn(), workers: [] as EventTarget[]
}));
vi.mock('pdfjs-dist', () => ({ GlobalWorkerOptions: { workerPort: null }, getDocument: mocks.getDocument }));
vi.mock('pdfjs-dist/build/pdf.worker.min.mjs?worker', () => ({
  default: class extends EventTarget {
    constructor() { super(); mocks.workers.push(this); }
    terminate = mocks.terminate;
  }
}));
import { loadPdfBytesDocument } from './pdfJsAdapter';
import { loadPdfPreviewDocument } from '../../features/contract/template/pdf/pdfJsAdapter';
afterEach(() => { vi.useRealTimers(); vi.clearAllMocks(); mocks.workers.length = 0; });
it('loads protected bytes and uses actual PDF pages while preserving contract URL consumer', async () => {
  const document = { numPages: 2, getPage: mocks.getPage, destroy: mocks.destroy };
  mocks.getDocument.mockReturnValue({ promise: Promise.resolve(document), destroy: mocks.destroy });
  const bytes = new Uint8Array([37, 80, 68, 70]);
  const handle = await loadPdfBytesDocument(bytes);
  expect(handle.pageCount).toBe(2); expect(mocks.getDocument.mock.calls[0][0]).toMatchObject({ data: bytes });
  expect(mocks.getDocument.mock.calls[0][0]).not.toHaveProperty('url');
  mocks.getPage.mockResolvedValue({ getViewport: ({ scale }: { scale: number }) => ({ width: 144 * scale, height: 72 * scale }), render: mocks.render });
  expect((await handle.getPage(2)).getViewport(1)).toEqual({ width: 144, height: 72 });
  await handle.destroy(); expect(mocks.terminate).toHaveBeenCalledOnce();
  const contract = await loadPdfPreviewDocument({ method: 'GET', url: '/signed/one', headers: {}, fileCode: 'f', action: 'PREVIEW', contentType: 'application/pdf', filename: 'test.pdf', expiresAt: 'future' });
  expect(mocks.getDocument.mock.calls[1][0]).toMatchObject({ url: '/signed/one' }); await contract.destroy();
});
it('aborts loading and terminates the worker; cancelled page rendering cannot resolve successfully', async () => {
  const controller = new AbortController();
  mocks.getDocument.mockReturnValue({ promise: new Promise(() => undefined), destroy: mocks.destroy });
  const pending = loadPdfBytesDocument(new Uint8Array([1]), controller.signal);
  controller.abort(); await expect(pending).rejects.toMatchObject({ name: 'AbortError' });
  expect(mocks.destroy).toHaveBeenCalledOnce(); expect(mocks.terminate).toHaveBeenCalledOnce();
});

it('releases a blocked PDF worker and can load the next preview with a fresh worker', async () => {
  mocks.getDocument.mockReturnValueOnce({ promise: new Promise(() => undefined), destroy: mocks.destroy });
  const pending = loadPdfBytesDocument(new Uint8Array([1]));
  mocks.workers[0].dispatchEvent(new Event('error'));
  await expect(pending).rejects.toThrow('PDF 预览组件加载失败');
  expect(mocks.destroy).toHaveBeenCalledOnce();
  expect(mocks.terminate).toHaveBeenCalledOnce();

  mocks.getDocument.mockReturnValueOnce({ promise: Promise.resolve({ numPages: 1, destroy: mocks.destroy }) });
  const next = await loadPdfBytesDocument(new Uint8Array([2]));
  expect(next.pageCount).toBe(1);
  expect(mocks.workers).toHaveLength(2);
  await next.destroy();
});

it('times out a silent worker without imposing a deadline on the PDF download', async () => {
  vi.useFakeTimers();
  mocks.getDocument.mockReturnValue({ promise: new Promise(() => undefined), destroy: mocks.destroy });
  const stalled = loadPdfBytesDocument(new Uint8Array([1]));
  vi.advanceTimersByTime(30_000);
  await expect(stalled).rejects.toThrow('PDF 预览组件加载失败');
  expect(mocks.terminate).toHaveBeenCalledOnce();

  const controller = new AbortController();
  const downloading = loadPdfBytesDocument(new Uint8Array([2]), controller.signal);
  mocks.workers[1].dispatchEvent(new Event('message'));
  await vi.advanceTimersByTimeAsync(60_000);
  expect(mocks.terminate).toHaveBeenCalledOnce();
  controller.abort();
  await expect(downloading).rejects.toMatchObject({ name: 'AbortError' });
  expect(vi.getTimerCount()).toBe(0);
});

it('terminates the worker when pdf.js rejects a source synchronously', async () => {
  mocks.getDocument.mockImplementationOnce(() => { throw new Error('Invalid source'); });
  await expect(loadPdfBytesDocument(new Uint8Array())).rejects.toThrow('Invalid source');
  expect(mocks.terminate).toHaveBeenCalledOnce();
});
