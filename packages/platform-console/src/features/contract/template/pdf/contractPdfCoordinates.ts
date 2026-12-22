import type { ContractPdfViewport } from './pdfJsAdapter';

export type PdfRect = {
  x: number;
  y: number;
  width: number;
  height: number;
};

export type SerializedPdfRect = {
  x: string;
  y: string;
  width: string;
  height: string;
};

export type CssRect = {
  left: number;
  top: number;
  width: number;
  height: number;
};

export type PdfPageSize = {
  width: number;
  height: number;
};

export function cssRectToPdfRect(viewport: ContractPdfViewport, rect: CssRect): SerializedPdfRect {
  const topLeft = viewport.convertToPdfPoint(rect.left, rect.top);
  const bottomRight = viewport.convertToPdfPoint(rect.left + rect.width, rect.top + rect.height);
  return serializePdfRect({
    x: Math.min(topLeft[0], bottomRight[0]),
    y: Math.min(topLeft[1], bottomRight[1]),
    width: Math.abs(bottomRight[0] - topLeft[0]),
    height: Math.abs(bottomRight[1] - topLeft[1])
  });
}

export function pdfRectToCssRect(viewport: ContractPdfViewport, rect: PdfRect): CssRect {
  const corners = [
    viewport.convertToViewportPoint(rect.x, rect.y),
    viewport.convertToViewportPoint(rect.x + rect.width, rect.y),
    viewport.convertToViewportPoint(rect.x, rect.y + rect.height),
    viewport.convertToViewportPoint(rect.x + rect.width, rect.y + rect.height)
  ];
  const xs = corners.map(([x]) => x);
  const ys = corners.map(([, y]) => y);
  const left = Math.min(...xs);
  const top = Math.min(...ys);
  return {
    left,
    top,
    width: Math.max(...xs) - left,
    height: Math.max(...ys) - top
  };
}

export function clampPdfRect(rect: PdfRect, page: PdfPageSize): PdfRect {
  const width = clamp(rect.width, 0, page.width);
  const height = clamp(rect.height, 0, page.height);
  return {
    x: clamp(rect.x, 0, page.width - width),
    y: clamp(rect.y, 0, page.height - height),
    width,
    height
  };
}

export function serializePdfRect(rect: PdfRect): SerializedPdfRect {
  return {
    x: formatPdfDecimal(rect.x),
    y: formatPdfDecimal(rect.y),
    width: formatPdfDecimal(rect.width),
    height: formatPdfDecimal(rect.height)
  };
}

export function parsePdfRect(rect: SerializedPdfRect): PdfRect {
  return {
    x: parsePdfDecimal(rect.x),
    y: parsePdfDecimal(rect.y),
    width: parsePdfDecimal(rect.width),
    height: parsePdfDecimal(rect.height)
  };
}

export function formatPdfDecimal(value: number): string {
  if (!Number.isFinite(value)) {
    throw new Error('Invalid PDF coordinate');
  }
  if (Object.is(value, -0) || value === 0) {
    return '0';
  }
  return value.toFixed(4).replace(/0+$/, '').replace(/\.$/, '');
}

export function parsePdfDecimal(value: string): number {
  const parsed = Number(value);
  if (!Number.isFinite(parsed)) {
    throw new Error('Invalid PDF coordinate');
  }
  return parsed;
}

function clamp(value: number, min: number, max: number) {
  return Math.min(Math.max(value, min), max);
}
