import { useLayoutEffect, useRef, useState } from 'react';

export function useContractPdfZoom(pageWidth: number) {
  const widthRef = useRef<HTMLDivElement>(null);
  const [available, setAvailable] = useState(0);
  const [manual, setManual] = useState<number>();

  useLayoutEffect(() => {
    const element = widthRef.current;
    if (!element) return;
    const measure = () => {
      if (element.clientWidth) setAvailable(element.clientWidth);
    };
    measure();
    const observer = typeof ResizeObserver === 'undefined' ? undefined : new ResizeObserver(measure);
    observer?.observe(element);
    return () => observer?.disconnect();
  }, []);

  // The engine keeps PDF coordinates. Only the viewport is scaled, including on rotated pages.
  const fit = available && pageWidth > 0 ? Math.min(100, Math.max(1, Math.floor(available * 100 / pageWidth))) : 100;
  const minimum = Math.min(50, fit);
  const percent = manual ?? fit;

  return {
    widthRef, percent, minimum, fitting: manual === undefined,
    fitWidth: () => setManual(undefined),
    actualSize: () => setManual(100),
    zoomOut: () => setManual(Math.max(minimum, percent - 10)),
    zoomIn: () => setManual(Math.min(200, percent + 10))
  };
}
