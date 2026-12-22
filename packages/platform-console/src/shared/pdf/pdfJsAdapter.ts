import type {
  PDFDocumentProxy,
  PDFPageProxy,
  RenderTask
} from 'pdfjs-dist/types/src/pdf';
import * as pdfjs from 'pdfjs-dist';
import PdfJsWorker from 'pdfjs-dist/build/pdf.worker.min.mjs?worker';
import type { FileAccessUrl } from '../api/fileApi';

export type PdfViewport = ReturnType<PDFPageProxy['getViewport']>;

export type PdfPageHandle = {
  pageNo: number;
  getViewport: (scale: number, rotation?: number) => PdfViewport;
  render: (canvas: HTMLCanvasElement, viewport: PdfViewport, signal?: AbortSignal) => Promise<void>;
};

export type PdfDocumentHandle = {
  pageCount: number;
  getPage: (pageNo: number) => Promise<PdfPageHandle>;
  destroy: () => Promise<void>;
};

export async function loadPdfPreviewDocument(
  accessUrl: FileAccessUrl,
  signal?: AbortSignal
): Promise<PdfDocumentHandle> {
  if (accessUrl.method.toUpperCase() !== 'GET') {
    throw new Error('PDF 预览只支持 GET 访问地址');
  }
  if (signal?.aborted) {
    throw abortError('PDF 预览加载已取消');
  }

  return loadDocument({ url: accessUrl.url, httpHeaders: accessUrl.headers, withCredentials: false }, signal);
}

export function loadPdfBytesDocument(data: Uint8Array, signal?: AbortSignal): Promise<PdfDocumentHandle> {
  return loadDocument({ data, isEvalSupported: false, useSystemFonts: true }, signal);
}

async function loadDocument(source: Parameters<typeof pdfjs.getDocument>[0], signal?: AbortSignal): Promise<PdfDocumentHandle> {
  if (signal?.aborted) throw abortError('PDF 预览加载已取消');
  const worker = new PdfJsWorker();
  let loadingTask: ReturnType<typeof pdfjs.getDocument> | undefined;
  let startupTimeout: ReturnType<typeof setTimeout> | undefined;
  const listeners = new AbortController();
  try {
    loadingTask = loadWithWorkerPort(pdfjs, worker, source);
    // An explicit PDF.js worker port is considered ready before its script is fetched.
    // Bound startup only. Large documents can keep downloading after the first worker message.
    const workerFailure = new Promise<never>((_, reject) => {
      const fail = () => reject(new Error('PDF 预览组件加载失败，请重试'));
      const options = { signal: listeners.signal };
      worker.addEventListener('error', fail, options);
      worker.addEventListener('messageerror', fail, options);
      worker.addEventListener('message', () => clearTimeout(startupTimeout), { ...options, once: true });
      startupTimeout = setTimeout(fail, 30_000);
    });
    const document = await abortable(
      Promise.race([loadingTask.promise, workerFailure]),
      signal,
      'PDF 预览加载已取消'
    );
    if (signal?.aborted) {
      throw abortError('PDF 预览加载已取消');
    }
    return createDocumentHandle(document, worker);
  } catch (error) {
    // A failed worker may never acknowledge destroy. Preserve the original load error.
    void loadingTask?.destroy().catch(() => undefined);
    worker.terminate();
    if (signal?.aborted) {
      throw abortError('PDF 预览加载已取消');
    }
    throw error;
  } finally {
    clearTimeout(startupTimeout);
    listeners.abort();
  }
}

function loadWithWorkerPort(
  pdfjsModule: typeof pdfjs,
  worker: Worker,
  source: Parameters<typeof pdfjs.getDocument>[0]
) {
  const previousWorkerPort = pdfjsModule.GlobalWorkerOptions.workerPort;
  pdfjsModule.GlobalWorkerOptions.workerPort = worker;
  try {
    return pdfjsModule.getDocument(source);
  } finally {
    pdfjsModule.GlobalWorkerOptions.workerPort = previousWorkerPort;
  }
}

function createDocumentHandle(document: PDFDocumentProxy, worker: Worker): PdfDocumentHandle {
  return {
    pageCount: document.numPages,
    getPage: async (pageNo: number) => {
      const page = await document.getPage(pageNo);
      return createPageHandle(pageNo, page);
    },
    destroy: async () => {
      try {
        await document.destroy();
      } finally {
        worker.terminate();
      }
    }
  };
}

function createPageHandle(pageNo: number, page: PDFPageProxy): PdfPageHandle {
  return {
    pageNo,
    getViewport: (scale: number, rotation?: number) => page.getViewport({
      scale,
      rotation
    }),
    render: (canvas: HTMLCanvasElement, viewport: PdfViewport, signal?: AbortSignal) => renderPage(page, canvas, viewport, signal)
  };
}

async function renderPage(
  page: PDFPageProxy,
  canvas: HTMLCanvasElement,
  viewport: PdfViewport,
  signal?: AbortSignal
): Promise<void> {
  if (signal?.aborted) {
    throw abortError('PDF 页面渲染已取消');
  }
  const canvasContext = canvas.getContext('2d');
  if (!canvasContext) {
    throw new Error('无法创建 PDF 画布上下文');
  }

  const renderTask = page.render({
    canvasContext,
    viewport
  });
  try {
    await abortable(
      renderTask.promise,
      signal,
      'PDF 页面渲染已取消',
      () => cancelRender(renderTask)
    );
    if (signal?.aborted) {
      throw abortError('PDF 页面渲染已取消');
    }
  } catch (error) {
    if (signal?.aborted) {
      throw abortError('PDF 页面渲染已取消');
    }
    throw error;
  }
}

function cancelRender(renderTask: RenderTask) {
  renderTask.cancel();
}

function abortError(message: string) {
  return new DOMException(message, 'AbortError');
}

function abortable<T>(
  promise: Promise<T>,
  signal: AbortSignal | undefined,
  message: string,
  onAbort?: () => void
): Promise<T> {
  if (!signal) {
    return promise;
  }
  if (signal.aborted) {
    onAbort?.();
    return Promise.reject(abortError(message));
  }
  return new Promise<T>((resolve, reject) => {
    const abortListener = () => {
      try {
        onAbort?.();
      } finally {
        reject(abortError(message));
      }
    };
    signal.addEventListener('abort', abortListener, { once: true });
    promise.then(
      (value) => {
        signal.removeEventListener('abort', abortListener);
        resolve(value);
      },
      (error: unknown) => {
        signal.removeEventListener('abort', abortListener);
        reject(error);
      }
    );
  });
}
