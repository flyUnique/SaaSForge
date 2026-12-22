import { useLayoutEffect, useRef, useState } from 'react';
import type { ContractPdfDocumentHandle, ContractPdfViewport } from './pdfJsAdapter';

type PageState = { viewport?: ContractPdfViewport; failed?: boolean };

/** Keep the bitmap and its interactive layer on the same document, page and zoom level. */
export function useContractPdfPage(document: ContractPdfDocumentHandle, pageNo: number, scale: number) {
  const canvasRef = useRef<HTMLCanvasElement>(null);
  const [attempt, setAttempt] = useState(0);
  const [result, setResult] = useState<PageState>({});

  useLayoutEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const controller = new AbortController();
    const { signal } = controller;
    setResult({});

    async function draw(target: HTMLCanvasElement) {
      const page = await document.getPage(pageNo);
      if (signal.aborted) return;
      const viewport = page.getViewport(scale);
      target.width = Math.round(viewport.width);
      target.height = Math.round(viewport.height);
      await page.render(target, viewport, signal);
      if (!signal.aborted) setResult({ viewport });
    }

    void draw(canvas).catch(() => {
      if (!signal.aborted) setResult({ failed: true });
    });
    return () => controller.abort();
  }, [document, pageNo, scale, attempt]);

  return { canvasRef, ...result, retry: () => setAttempt(value => value + 1) };
}
