import type {
  ContractSignFieldDefinition,
  ContractSignerDefinition,
  ContractTemplatePreviewJob,
  ContractTemplatePreviewKeywordMatch,
  ContractTemplatePreviewResolvedField
} from '../../../../entities/contract/types';
import {
  compatibleSignAction
} from '../contractTemplateEditorModel';
import type { ContractPdfViewport } from './pdfJsAdapter';
import type { CssRect, PdfPageSize, PdfRect } from './contractPdfCoordinates';
import {
  clampPdfRect,
  cssRectToPdfRect,
  formatPdfDecimal,
  parsePdfRect,
  pdfRectToCssRect,
  serializePdfRect
} from './contractPdfCoordinates';

export type ResizeCorner = 'top-left' | 'top-right' | 'bottom-left' | 'bottom-right';

const signerPalette = ['#2563eb', '#16a34a', '#f97316', '#9333ea', '#dc2626', '#0891b2'];
const initialRect: PdfRect = { x: 72, y: 72, width: 120, height: 48 };

export function createCoordinateSignField(input: {
  existingFields: ContractSignFieldDefinition[];
  signers: ContractSignerDefinition[];
  currentPage: number;
  preview?: Pick<ContractTemplatePreviewJob, 'pages' | 'keywordMatches' | 'resolvedFields'>;
}): ContractSignFieldDefinition {
  const signer = [...input.signers].sort((left, right) => left.signOrder - right.signOrder)[0];
  const fieldKey = nextFieldKey(input.existingFields);
  const pageNo = Math.max(1, input.currentPage);
  const page = input.preview?.pages.find(item => item.pageNo === pageNo);
  const occupied = input.existingFields.flatMap(field => {
    const area = field.positionType === 'COORDINATE' ? field : keywordResolvedRect(
      field, input.preview?.keywordMatches ?? [], input.preview?.resolvedFields ?? []
    );
    return area && (area.pageNo ?? 1) === pageNo ? [normalizedPdfRect(area)] : [];
  });
  return {
    fieldKey,
    signerKey: signer?.signerKey ?? '',
    actionsBySignerType: Object.fromEntries(
      (signer?.allowedSignerTypes ?? []).map((signerType) => [signerType, compatibleSignAction(signerType)])
    ),
    positionType: 'COORDINATE',
    pageNo,
    ...initialFieldRect(occupied, page && { width: Number(page.width), height: Number(page.height) }),
    coordinateOrigin: 'PDF_BOTTOM_LEFT'
  };
}

// Work in the PDF's unrotated coordinate space. Keep the first position stable,
// then try adjacent columns and rows without moving any existing signature.
function initialFieldRect(occupied: PdfRect[], page?: PdfPageSize) {
  const base = page ? clampPdfRect(initialRect, page) : initialRect;
  const gap = 12;
  const sorted = occupied.filter(rect => Object.values(rect).every(Number.isFinite)).sort((a, b) => a.x - b.x);
  const rows = new Set([base.y, ...sorted.map(rect => rect.y + rect.height + gap), gap]);
  for (const y of rows) {
    if (y < 0 || (page && y + base.height > page.height)) continue;
    for (const start of [base.x, gap]) {
      let x = start;
      for (const rect of sorted) {
        if (x + base.width <= rect.x) break;
        if (y + base.height > rect.y && y < rect.y + rect.height && x < rect.x + rect.width) {
          x = rect.x + rect.width + gap;
        }
      }
      if (!page || x + base.width <= page.width) return serializePdfRect({ ...base, x, y });
    }
  }
  return serializePdfRect(base);
}

export function resolveSignerColors(signers: ContractSignerDefinition[]): Map<string, string> {
  return new Map([...signers]
    .sort((left, right) => left.signOrder - right.signOrder)
    .map((signer, index) => [signer.signerKey, signerPalette[index % signerPalette.length]]));
}

export function fieldsForPage(
  fields: ContractSignFieldDefinition[],
  pageNo: number
): ContractSignFieldDefinition[] {
  return fields.filter((field) => (field.pageNo ?? 1) === pageNo);
}

export function deleteSignField(
  fields: ContractSignFieldDefinition[],
  index: number
): ContractSignFieldDefinition[] {
  return fields.filter((_, position) => position !== index);
}

export function moveFieldToPage(
  field: ContractSignFieldDefinition,
  pageNo: number
): ContractSignFieldDefinition {
  return {
    ...field,
    pageNo: Math.max(1, pageNo)
  };
}

export function fieldCssRect(
  field: ContractSignFieldDefinition,
  viewport: ContractPdfViewport
): CssRect {
  return pdfRectToCssRect(viewport, normalizedPdfRect(field));
}

export function moveFieldByCssDelta(
  field: ContractSignFieldDefinition,
  viewport: ContractPdfViewport,
  pageSize: PdfPageSize,
  deltaX: number,
  deltaY: number
): ContractSignFieldDefinition {
  const cssRect = fieldCssRect(field, viewport);
  return withCssRect(field, viewport, pageSize, {
    ...cssRect,
    left: cssRect.left + deltaX,
    top: cssRect.top + deltaY
  });
}

export function resizeFieldByCssDelta(
  field: ContractSignFieldDefinition,
  viewport: ContractPdfViewport,
  pageSize: PdfPageSize,
  corner: ResizeCorner,
  deltaX: number,
  deltaY: number
): ContractSignFieldDefinition {
  const rect = fieldCssRect(field, viewport);
  const next = { ...rect };
  if (corner.includes('left')) {
    next.left += deltaX;
    next.width -= deltaX;
  } else {
    next.width += deltaX;
  }
  if (corner.includes('top')) {
    next.top += deltaY;
    next.height -= deltaY;
  } else {
    next.height += deltaY;
  }
  return withCssRect(field, viewport, pageSize, {
    left: next.left,
    top: next.top,
    width: Math.max(8, next.width),
    height: Math.max(8, next.height)
  });
}

export function moveKeywordFieldByCssDelta(
  field: ContractSignFieldDefinition,
  viewport: ContractPdfViewport,
  pageSize: PdfPageSize,
  match: ContractTemplatePreviewKeywordMatch,
  deltaX: number,
  deltaY: number
): ContractSignFieldDefinition {
  if (field.positionType !== 'KEYWORD') {
    return field;
  }
  const baseCssRect = pdfRectToCssRect(viewport, {
    x: Number(match.x) + Number(field.keywordOffsetX ?? 0),
    y: Number(match.y) + Number(field.keywordOffsetY ?? 0),
    width: Number(field.width),
    height: Number(field.height)
  });
  const nextPdf = clampPdfRect(parsePdfRect(cssRectToPdfRect(viewport, {
    ...baseCssRect,
    left: baseCssRect.left + deltaX,
    top: baseCssRect.top + deltaY
  })), pageSize);
  return {
    ...field,
    keywordOffsetX: formatPdfDecimal(nextPdf.x - Number(match.x)),
    keywordOffsetY: formatPdfDecimal(nextPdf.y - Number(match.y)),
    x: undefined,
    y: undefined,
    pageNo: undefined,
    coordinateOrigin: undefined
  };
}

export function keywordResolvedRect(
  field: ContractSignFieldDefinition,
  keywordMatches: ContractTemplatePreviewKeywordMatch[],
  resolvedFields: ContractTemplatePreviewResolvedField[]
): ContractTemplatePreviewResolvedField | undefined {
  if (field.positionType !== 'KEYWORD') {
    return undefined;
  }
  const occurrence = field.keywordOccurrence ?? 1;
  const match = keywordMatches.find((item) => item.fieldKey === field.fieldKey && item.occurrence === occurrence);
  if (!match) {
    return selectedKeywordResolvedRect(field, resolvedFields);
  }
  const x = Number(match.x) + Number(field.keywordOffsetX ?? 0);
  const y = Number(match.y) + Number(field.keywordOffsetY ?? 0);
  const width = Number(field.width);
  const height = Number(field.height);
  if (![x, y, width, height].every(Number.isFinite)) {
    return selectedKeywordResolvedRect(field, resolvedFields);
  }
  return {
    fieldKey: field.fieldKey,
    positionType: 'KEYWORD',
    pageNo: match.pageNo,
    x: formatPdfDecimal(x),
    y: formatPdfDecimal(y),
    width: formatPdfDecimal(width),
    height: formatPdfDecimal(height)
  };
}

export function selectedKeywordResolvedRect(
  field: ContractSignFieldDefinition,
  resolvedFields: ContractTemplatePreviewResolvedField[]
): ContractTemplatePreviewResolvedField | undefined {
  if (field.positionType !== 'KEYWORD') {
    return undefined;
  }
  return resolvedFields.find((resolved) => resolved.fieldKey === field.fieldKey);
}

function withCssRect(
  field: ContractSignFieldDefinition,
  viewport: ContractPdfViewport,
  pageSize: PdfPageSize,
  cssRect: CssRect
): ContractSignFieldDefinition {
  const parsed = cssRectToPdfRect(viewport, cssRect);
  const clamped = clampPdfRect(parsePdfRect(parsed), pageSize);
  return {
    ...field,
    ...serializePdfRect(clamped),
    coordinateOrigin: 'PDF_BOTTOM_LEFT'
  };
}

function normalizedPdfRect(field: Pick<ContractSignFieldDefinition, 'x' | 'y' | 'width' | 'height'>): PdfRect {
  const width = Number(field.width);
  const height = Number(field.height);
  return {
    x: Number(field.x ?? 0),
    y: Number(field.y ?? 0),
    width,
    height
  };
}

function nextFieldKey(fields: ContractSignFieldDefinition[]) {
  const existing = new Set(fields.map((field) => field.fieldKey));
  let sequence = fields.length + 1;
  while (existing.has(`SIGN_FIELD_${sequence}`)) {
    sequence += 1;
  }
  return `SIGN_FIELD_${sequence}`;
}
