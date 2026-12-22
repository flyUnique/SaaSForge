import { Alert, Button, Spin } from 'antd';
import { useId, useRef } from 'react';
import { SignFieldOverlay, type Adjustment } from './SignFieldOverlay';
import { useContractPdfPage } from './useContractPdfPage';
import type {
  ContractSignFieldDefinition,
  ContractTemplatePreviewKeywordMatch,
  ContractTemplatePreviewResolvedField
} from '../../../../entities/contract/types';
import type { ContractPdfDocumentHandle, ContractPdfViewport } from './pdfJsAdapter';
import {
  deleteSignField,
  fieldCssRect,
  keywordResolvedRect,
  moveFieldByCssDelta,
  moveKeywordFieldByCssDelta,
  resizeFieldByCssDelta
} from './contractPdfEditorModel';
import { parsePdfRect, pdfRectToCssRect, type CssRect } from './contractPdfCoordinates';

export type ContractPdfPageCanvasProps = {
  document: ContractPdfDocumentHandle;
  pageNo: number;
  pageSize: { width: number; height: number };
  fields: ContractSignFieldDefinition[];
  selectedFieldIndex?: number;
  activeRef?: (element: HTMLElement | null) => void;
  keywordMatches?: ContractTemplatePreviewKeywordMatch[];
  resolvedFields?: ContractTemplatePreviewResolvedField[];
  signerColors: Map<string, string>;
  scale?: number;
  readonly?: boolean;
  onFieldsChange: (fields: ContractSignFieldDefinition[]) => void;
  onSelect: (index: number) => void;
};

export function ContractPdfPageCanvas({
  document,
  pageNo,
  pageSize,
  fields,
  selectedFieldIndex,
  activeRef,
  keywordMatches = [],
  resolvedFields = [],
  signerColors,
  scale = 1,
  readonly = false,
  onFieldsChange,
  onSelect
}: ContractPdfPageCanvasProps) {
  const { canvasRef, viewport, failed, retry } = useContractPdfPage(document, pageNo, scale);
  const instructions = useId();
  const pageRef = useRef<HTMLDivElement>(null);

  function adjust(index: number, start: ContractSignFieldDefinition, mode: Adjustment, dx: number, dy: number) {
    if (readonly || !viewport) return;
    const { fieldKey } = start;
    let next: ContractSignFieldDefinition;
    if (start.positionType === 'KEYWORD') {
      const match = keywordMatches.find(item => item.fieldKey === fieldKey
        && item.occurrence === (start.keywordOccurrence ?? 1) && item.pageNo === pageNo);
      // A projected rectangle alone cannot tell us the reference point of a keyword.
      if (!match) return;
      next = moveKeywordFieldByCssDelta(start, viewport, pageSize, match, dx, dy);
    } else {
      next = mode === 'move'
        ? moveFieldByCssDelta(start, viewport, pageSize, dx, dy)
        : resizeFieldByCssDelta(start, viewport, pageSize, mode, dx, dy);
    }
    onFieldsChange(fields.map((field, position) => position === index ? next : field));
  }

  function remove(index: number) {
    if (readonly) return;
    if (selectedFieldIndex !== undefined && index <= selectedFieldIndex) {
      onSelect(Math.max(0, selectedFieldIndex - 1));
    }
    onFieldsChange(deleteSignField(fields, index));
    pageRef.current?.focus({ preventScroll: true });
  }

  function overlay(field: ContractSignFieldDefinition, index: number) {
    if (!viewport) return null;
    let rect: CssRect;
    let invalid: boolean | undefined;
    let color = signerColors.get(field.signerKey) ?? '#64748b';
    if (field.positionType === 'COORDINATE') {
      if ((field.pageNo ?? 1) !== pageNo) return null;
      rect = fieldCssRect(field, viewport);
    } else {
      const resolved = keywordResolvedRect(field, keywordMatches, resolvedFields);
      if (!resolved || resolved.pageNo !== pageNo) return null;
      rect = pdfRectToCssRect(viewport, parsePdfRect(resolved));
      invalid = !rectInsidePage(rect, viewport);
      color = invalid ? '#dc2626' : '#0f766e';
    }
    return <SignFieldOverlay key={`${index}:${field.fieldKey}`} field={field} rect={rect} color={color}
      activeRef={activeRef} active={index === selectedFieldIndex} invalid={invalid} readonly={readonly}
      instructions={readonly ? undefined : instructions}
      onAdjust={(start, mode, dx, dy) => adjust(index, start, mode, dx, dy)}
      onSelect={() => onSelect(index)} onDelete={() => remove(index)} />;
  }

  return <div ref={pageRef} className="contract-pdf-page" role="group" tabIndex={-1}
    aria-label={`合同 PDF 第 ${pageNo} 页`}
    aria-busy={!viewport && !failed}
    style={viewport ? { width: viewport.width, height: viewport.height } : undefined}>
    <canvas ref={canvasRef} hidden={!viewport} />
    {!viewport && (failed
      ? <Alert type="error" showIcon message={`第 ${pageNo} 页绘制失败`}
          action={<Button onClick={retry}>重试</Button>} />
      : <Spin aria-label="正在绘制 PDF 页面" />)}
    {viewport && !readonly && <span className="console-visually-hidden" id={instructions}>
      回车或空格选中，方向键移动，Shift 加方向键调整坐标签署区尺寸，Delete 删除。
    </span>}
    {viewport && keywordMatches.filter(match => match.pageNo === pageNo).map(match => (
      <span key={`${match.fieldKey}:${match.occurrence}`} role="img"
        aria-label={`关键字 ${match.fieldKey} 第 ${match.occurrence} 处`}
        style={keywordMatchStyle(viewport, match)} />
    ))}
    {viewport && fields.map(overlay)}
  </div>;
}

function keywordMatchStyle(
  viewport: ContractPdfViewport,
  match: ContractTemplatePreviewKeywordMatch
): React.CSSProperties {
  const [left, top] = viewport.convertToViewportPoint(Number(match.x), Number(match.y));
  return {
    position: 'absolute',
    left: left - 4,
    top: top - 4,
    width: 8,
    height: 8,
    borderRadius: 999,
    background: '#f59e0b'
  };
}

function rectInsidePage(rect: CssRect, viewport: ContractPdfViewport) {
  return rect.left >= 0
    && rect.top >= 0
    && rect.left + rect.width <= viewport.width
    && rect.top + rect.height <= viewport.height;
}
