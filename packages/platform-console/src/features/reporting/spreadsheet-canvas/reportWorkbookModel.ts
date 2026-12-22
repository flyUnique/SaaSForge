import type { ReportCanvasCellEditCommand, ReportCanvasCommand, ReportGridRange } from '../../../entities/reporting/canvasTypes';
import type {
  ReportCellDefinition,
  ReportCellStyle,
  ReportRepeatBand,
  ReportRepeatRegionDefinition,
  ReportSheetDefinition,
  ReportWorkbookDocument
} from '../../../entities/reporting/definitionTypes';
import type { ReportExpression, ReportScalar } from '../../../entities/reporting/formulaTypes';

export type ReportWorkbookModelError = 'REPORT_REPEAT_REGION_CROSS_BOUNDARY_MERGE';

export function defaultReportCellStyle(): ReportCellStyle {
  return {
    numberFormat: null,
    dateFormat: null,
    bold: false,
    italic: false,
    horizontalAlignment: 'LEFT',
    verticalAlignment: 'TOP',
    border: 'NONE',
    fill: 'NONE',
    visible: true
  };
}

export function ensurePlaceholderCellsInRange(
  document: ReportWorkbookDocument,
  sheetKey: string,
  range: ReportGridRange
): ReportWorkbookDocument {
  return applyStyleToRange(document, sheetKey, range);
}

export function applyStyleToRange(
  document: ReportWorkbookDocument,
  sheetKey: string,
  range: ReportGridRange,
  patch?: Partial<ReportCellStyle>
): ReportWorkbookDocument {
  const next = cloneDocument(document);
  const sheet = findSheet(next, sheetKey);
  if (sheet === undefined) return next;
  const normalized = normalizeGridRange(range);
  const edits = createEditIndex(next);
  for (let rowIndex = normalized.startRowIndex; rowIndex <= normalized.endRowIndex; rowIndex += 1) {
    for (let columnIndex = normalized.startColumnIndex; columnIndex <= normalized.endColumnIndex; columnIndex += 1) {
      const cell = ensurePlaceholderCellAt(next, sheet, rowIndex, columnIndex, edits);
      if (patch) cell.style = { ...cell.style, ...patch };
    }
  }
  return next;
}

export function applyReportCanvasCommand(
  document: ReportWorkbookDocument,
  command: ReportCanvasCommand
): ReportWorkbookDocument {
  const next = cloneDocument(document);

  switch (command.type) {
    case 'SELECT':
      return next;
    case 'RESIZE_COLUMN':
      resizeColumn(next, command.sheetKey, command.columnIndex, command.width);
      return next;
    case 'RESIZE_ROW':
      resizeRow(next, command.sheetKey, command.rowIndex, command.height);
      return next;
    case 'MOVE_CELL':
      updateCell(next, command.sheetKey, command.cellKey, (cell) => ({
        ...cell,
        position: { ...command.to, sheetKey: command.sheetKey }
      }));
      return next;
    case 'SET_CELL_STYLE':
      updateCell(next, command.sheetKey, command.cellKey, (cell) => ({
        ...cell,
        style: { ...command.style }
      }));
      return next;
    case 'SET_CELL_VALUE':
    case 'SET_CELL_EXPRESSION':
      applyCellEdit(next, command);
      return next;
    case 'BATCH_CELL_EDITS': {
      const edits = createEditIndex(next);
      command.edits.forEach((edit) => applyCellEdit(next, edit, edits));
      return next;
    }
    case 'MERGE_RANGE':
      mergeRange(next, command.sheetKey, command.range);
      return next;
    case 'UNMERGE_RANGE':
      unmergeRange(next, command.sheetKey, command.range);
      return next;
    case 'COPY_RANGE':
      copyRange(next, command);
      return next;
  }
}

function applyCellEdit(document: ReportWorkbookDocument, command: ReportCanvasCellEditCommand, edits?: EditIndex): void {
  if (command.type === 'SET_CELL_VALUE') {
    setCellValue(document, command, edits);
    return;
  }
  updateCell(document, command.sheetKey, command.cellKey, (cell) => {
    if (command.expression === null) {
      return {
        ...cell,
        kind: cell.kind === 'FORMULA' ? (cell.literal == null ? 'PLACEHOLDER' : 'VALUE') : cell.kind,
        expression: null
      };
    }
    const formulaCell = { ...cell };
    delete formulaCell.literal;
    return {
      ...formulaCell,
      kind: 'FORMULA',
      valueType: command.valueType ?? cell.valueType,
      expression: cloneExpression(command.expression)
    };
  }, edits);
}

function cloneDocument(document: ReportWorkbookDocument): ReportWorkbookDocument {
  return {
    sheets: document.sheets.map((sheet) => ({
      ...sheet,
      cells: sheet.cells.map(cloneCell),
      columnWidths: sheet.columnWidths === undefined ? undefined : { ...sheet.columnWidths },
      rowHeights: sheet.rowHeights === undefined ? undefined : { ...sheet.rowHeights },
      freeze: sheet.freeze === undefined ? undefined : { ...sheet.freeze },
      mergedRanges: sheet.mergedRanges.map((range) => ({ ...range })),
      repeatRegions: sheet.repeatRegions.map(cloneRepeatRegion)
    }))
  };
}

function cloneCell(cell: ReportCellDefinition): ReportCellDefinition {
  return {
    ...cell,
    position: { ...cell.position },
    literal: cloneOptionalScalar(cell.literal),
    expression: cell.expression === undefined || cell.expression === null ? cell.expression : cloneExpression(cell.expression),
    style: { ...cell.style }
  };
}

function cloneOptionalScalar(scalar: ReportScalar | null | undefined): ReportScalar | null | undefined {
  return scalar === undefined || scalar === null ? scalar : { ...scalar };
}

function cloneRepeatRegion(region: ReportRepeatRegionDefinition): ReportRepeatRegionDefinition {
  return {
    ...region,
    headerBand: region.headerBand === undefined || region.headerBand === null ? region.headerBand : { ...region.headerBand },
    itemBand: { ...region.itemBand },
    groupHeaderBand: region.groupHeaderBand === undefined || region.groupHeaderBand === null
      ? region.groupHeaderBand
      : { ...region.groupHeaderBand },
    groupFooterBand: region.groupFooterBand === undefined || region.groupFooterBand === null
      ? region.groupFooterBand
      : { ...region.groupFooterBand },
    footerBand: region.footerBand === undefined || region.footerBand === null ? region.footerBand : { ...region.footerBand }
  };
}

function cloneExpression(expression: ReportExpression): ReportExpression {
  switch (expression.type) {
    case 'LITERAL':
      return { type: 'LITERAL', value: { ...expression.value } };
    case 'PARAM_REF':
      return { ...expression };
    case 'CELL_REF':
      return { ...expression };
    case 'ROW_FIELD_REF':
      return { ...expression };
    case 'DATASET_FIELD_REF':
      return { ...expression };
    case 'METRIC_REF':
      return { ...expression };
    case 'UNARY':
      return { ...expression, operand: cloneExpression(expression.operand) };
    case 'BINARY':
      return {
        ...expression,
        left: cloneExpression(expression.left),
        right: cloneExpression(expression.right)
      };
    case 'FUNCTION_CALL':
      return { ...expression, arguments: expression.arguments.map(cloneExpression) };
    case 'CONDITIONAL':
      return {
        ...expression,
        condition: cloneExpression(expression.condition),
        whenTrue: cloneExpression(expression.whenTrue),
        whenFalse: cloneExpression(expression.whenFalse)
      };
    case 'AGGREGATE':
      return { ...expression, expression: cloneExpression(expression.expression) };
    case 'LOOKUP':
      return {
        ...expression,
        key: cloneExpression(expression.key),
        defaultValue: cloneOptionalExpression(expression.defaultValue)
      };
    case 'NODE_REF':
      return { ...expression };
    case 'INDEXED_LOOKUP':
      return {
        ...expression,
        key: cloneExpression(expression.key),
        defaultValue: cloneOptionalExpression(expression.defaultValue)
      };
  }
}

function cloneOptionalExpression(expression: ReportExpression | null | undefined): ReportExpression | null | undefined {
  return expression === undefined || expression === null ? expression : cloneExpression(expression);
}

// Local to a single cloned workbook. Positions and key offsets stay valid as a paste appends cells.
type SheetOffsets = { byPosition: Map<string, number>; byKey: Map<string, number> };
type EditIndex = { offsets: Map<ReportSheetDefinition, SheetOffsets>; keys: Set<string> };

function createEditIndex(document: ReportWorkbookDocument): EditIndex {
  const keys = new Set<string>();
  const offsets = new Map<ReportSheetDefinition, SheetOffsets>();
  for (const sheet of document.sheets) {
    const byPosition = new Map<string, number>();
    const byKey = new Map<string, number>();
    sheet.cells.forEach((cell, index) => {
      byPosition.set(`${cell.position.rowIndex}:${cell.position.columnIndex}`, index);
      byKey.set(cell.cellKey, index);
      keys.add(cell.cellKey);
    });
    offsets.set(sheet, { byPosition, byKey });
  }
  return { offsets, keys };
}

function updateCell(
  document: ReportWorkbookDocument,
  sheetKey: string,
  cellKey: string,
  update: (cell: ReportCellDefinition) => ReportCellDefinition,
  edits?: EditIndex
): void {
  const sheet = findSheet(document, sheetKey);
  if (sheet === undefined) {
    return;
  }
  const index = edits
    ? edits.offsets.get(sheet)?.byKey.get(cellKey) ?? -1
    : sheet.cells.findIndex((cell) => cell.cellKey === cellKey);
  if (index >= 0) {
    sheet.cells[index] = update(sheet.cells[index]);
  }
}

function resizeColumn(document: ReportWorkbookDocument, sheetKey: string, columnIndex: number, width: number): void {
  const sheet = findSheet(document, sheetKey);
  if (sheet !== undefined) {
    sheet.columnWidths = { ...sheet.columnWidths, [columnIndex]: width };
  }
}

function resizeRow(document: ReportWorkbookDocument, sheetKey: string, rowIndex: number, height: number): void {
  const sheet = findSheet(document, sheetKey);
  if (sheet !== undefined) {
    sheet.rowHeights = { ...sheet.rowHeights, [rowIndex]: height };
  }
}

function setCellValue(
  document: ReportWorkbookDocument,
  command: Extract<ReportCanvasCommand, { type: 'SET_CELL_VALUE' }>,
  edits?: EditIndex
): void {
  const sheet = findSheet(document, command.sheetKey);
  if (sheet === undefined) {
    return;
  }
  const cell = ensurePlaceholderCellAt(document, sheet, command.position.rowIndex, command.position.columnIndex, edits);
  updateCell(document, command.sheetKey, cell.cellKey, (current) => {
    if (command.value === null || command.value.type === 'NULL') {
      return {
        ...current,
        kind: 'PLACEHOLDER',
        valueType: 'NULL',
        label: undefined,
        literal: undefined,
        expression: null
      };
    }
    return {
      ...current,
      kind: 'VALUE',
      valueType: command.value.type,
      label: undefined,
      literal: { ...command.value },
      expression: undefined
    };
  }, edits);
}

function mergeRange(document: ReportWorkbookDocument, sheetKey: string, range: ReportGridRange): void {
  const sheet = findSheet(document, sheetKey);
  if (sheet === undefined) {
    return;
  }
  const normalized = normalizeGridRange(range);
  validateMergeDoesNotCrossRepeatRegionBoundary(sheet, normalized);
  const startCell = ensurePlaceholderCellAt(document, sheet, normalized.startRowIndex, normalized.startColumnIndex);
  const endCell = ensurePlaceholderCellAt(document, sheet, normalized.endRowIndex, normalized.endColumnIndex);
  if (!sheet.mergedRanges.some((merged) => merged.startCellKey === startCell.cellKey && merged.endCellKey === endCell.cellKey)) {
    sheet.mergedRanges.push({ startCellKey: startCell.cellKey, endCellKey: endCell.cellKey });
  }
}

function unmergeRange(document: ReportWorkbookDocument, sheetKey: string, range: ReportGridRange): void {
  const sheet = findSheet(document, sheetKey);
  const normalized = normalizeGridRange(range);
  const startCell = sheet === undefined ? undefined : findCellAt(sheet, normalized.startRowIndex, normalized.startColumnIndex);
  const endCell = sheet === undefined ? undefined : findCellAt(sheet, normalized.endRowIndex, normalized.endColumnIndex);
  if (sheet !== undefined && startCell !== undefined && endCell !== undefined) {
    sheet.mergedRanges = sheet.mergedRanges.filter((merged) => (
      merged.startCellKey !== startCell.cellKey || merged.endCellKey !== endCell.cellKey
    ));
  }
}

function copyRange(
  document: ReportWorkbookDocument,
  command: Extract<ReportCanvasCommand, { type: 'COPY_RANGE' }>
): void {
  const sheet = findSheet(document, command.sheetKey);
  if (sheet === undefined) {
    return;
  }

  const sourceCells = sheet.cells
    .filter((cell) => isWithinRange(cell, command.from))
    .sort((left, right) => left.position.rowIndex - right.position.rowIndex
      || left.position.columnIndex - right.position.columnIndex);
  const existingKeys = new Set(document.sheets.flatMap((currentSheet) => currentSheet.cells.map((cell) => cell.cellKey)));
  const copiedKeys = new Map<string, string>();

  sourceCells.forEach((cell, index) => {
    const copiedKey = nextCellKey(command.keyPrefix, index + 1, existingKeys);
    existingKeys.add(copiedKey);
    copiedKeys.set(cell.cellKey, copiedKey);
  });

  sourceCells.forEach((cell) => sheet.cells.push({
    ...cloneCell(cell),
    cellKey: copiedKeys.get(cell.cellKey) ?? cell.cellKey,
    position: {
      sheetKey: command.sheetKey,
      rowIndex: command.to.rowIndex + cell.position.rowIndex - command.from.startRowIndex,
      columnIndex: command.to.columnIndex + cell.position.columnIndex - command.from.startColumnIndex
    },
    expression: cell.expression === undefined || cell.expression === null
      ? cell.expression
      : rewriteCopiedReferences(cell.expression, copiedKeys)
  }));
}

function nextCellKey(prefix: string, initialSequence: number, existingKeys: Set<string>): string {
  let sequence = initialSequence;
  let candidate = `${prefix}_${sequence}`;
  while (existingKeys.has(candidate)) {
    sequence += 1;
    candidate = `${prefix}_${sequence}`;
  }
  return candidate;
}

function rewriteCopiedReferences(expression: ReportExpression, copiedKeys: Map<string, string>): ReportExpression {
  if (expression.type === 'CELL_REF') {
    return { type: 'CELL_REF', cellKey: copiedKeys.get(expression.cellKey) ?? expression.cellKey };
  }
  if (expression.type === 'BINARY') {
    return {
      ...expression,
      left: rewriteCopiedReferences(expression.left, copiedKeys),
      right: rewriteCopiedReferences(expression.right, copiedKeys)
    };
  }
  if (expression.type === 'UNARY') {
    return { ...expression, operand: rewriteCopiedReferences(expression.operand, copiedKeys) };
  }
  if (expression.type === 'FUNCTION_CALL') {
    return { ...expression, arguments: expression.arguments.map((argument) => rewriteCopiedReferences(argument, copiedKeys)) };
  }
  if (expression.type === 'CONDITIONAL') {
    return {
      ...expression,
      condition: rewriteCopiedReferences(expression.condition, copiedKeys),
      whenTrue: rewriteCopiedReferences(expression.whenTrue, copiedKeys),
      whenFalse: rewriteCopiedReferences(expression.whenFalse, copiedKeys)
    };
  }
  if (expression.type === 'AGGREGATE') {
    return { ...expression, expression: rewriteCopiedReferences(expression.expression, copiedKeys) };
  }
  if (expression.type === 'LOOKUP') {
    return {
      ...expression,
      key: rewriteCopiedReferences(expression.key, copiedKeys),
      defaultValue: rewriteOptionalCopiedReferences(expression.defaultValue, copiedKeys)
    };
  }
  if (expression.type === 'INDEXED_LOOKUP') {
    return {
      ...expression,
      key: rewriteCopiedReferences(expression.key, copiedKeys),
      defaultValue: rewriteOptionalCopiedReferences(expression.defaultValue, copiedKeys)
    };
  }
  return cloneExpression(expression);
}

function rewriteOptionalCopiedReferences(
  expression: ReportExpression | null | undefined,
  copiedKeys: Map<string, string>
): ReportExpression | null | undefined {
  return expression === undefined || expression === null ? expression : rewriteCopiedReferences(expression, copiedKeys);
}

function findSheet(document: ReportWorkbookDocument, sheetKey: string): ReportSheetDefinition | undefined {
  return document.sheets.find((sheet) => sheet.sheetKey === sheetKey);
}

function findCellAt(sheet: ReportSheetDefinition, rowIndex: number, columnIndex: number): ReportCellDefinition | undefined {
  return sheet.cells.find((cell) => (
    cell.position.rowIndex === rowIndex && cell.position.columnIndex === columnIndex
  ));
}

function ensurePlaceholderCellAt(
  document: ReportWorkbookDocument,
  sheet: ReportSheetDefinition,
  rowIndex: number,
  columnIndex: number,
  edits?: EditIndex
): ReportCellDefinition {
  const offsets = edits?.offsets.get(sheet);
  const position = `${rowIndex}:${columnIndex}`;
  const existing = offsets
    ? sheet.cells[offsets.byPosition.get(position) ?? -1]
    : findCellAt(sheet, rowIndex, columnIndex);
  if (existing !== undefined) {
    return existing;
  }
  const candidateKey = reserveCellKey(edits?.keys ?? workbookCellKeys(document), rowIndex, columnIndex);
  const placeholder: ReportCellDefinition = {
    cellKey: candidateKey,
    position: { sheetKey: sheet.sheetKey, rowIndex, columnIndex },
    kind: 'PLACEHOLDER',
    valueType: 'NULL',
    style: defaultReportCellStyle()
  };
  offsets?.byPosition.set(position, sheet.cells.length);
  offsets?.byKey.set(candidateKey, sheet.cells.length);
  sheet.cells.push(placeholder);
  return placeholder;
}

export function workbookCellKeys(document: ReportWorkbookDocument) {
  const keys = new Set<string>();
  for (const sheet of document.sheets) {
    for (const cell of sheet.cells) keys.add(cell.cellKey);
  }
  return keys;
}

export function reserveCellKey(keys: Set<string>, rowIndex: number, columnIndex: number) {
  const baseKey = `cell_r${rowIndex + 1}_c${columnIndex + 1}`;
  let candidateKey = baseKey;
  let sequence = 2;
  while (keys.has(candidateKey)) candidateKey = `${baseKey}_${sequence++}`;
  keys.add(candidateKey);
  return candidateKey;
}

export function normalizeGridRange(range: ReportGridRange): ReportGridRange {
  return {
    startRowIndex: Math.min(range.startRowIndex, range.endRowIndex),
    startColumnIndex: Math.min(range.startColumnIndex, range.endColumnIndex),
    endRowIndex: Math.max(range.startRowIndex, range.endRowIndex),
    endColumnIndex: Math.max(range.startColumnIndex, range.endColumnIndex)
  };
}

function isWithinRange(cell: ReportCellDefinition, range: ReportGridRange): boolean {
  const normalized = normalizeGridRange(range);
  return cell.position.rowIndex >= normalized.startRowIndex
    && cell.position.rowIndex <= normalized.endRowIndex
    && cell.position.columnIndex >= normalized.startColumnIndex
    && cell.position.columnIndex <= normalized.endColumnIndex;
}

function validateMergeDoesNotCrossRepeatRegionBoundary(sheet: ReportSheetDefinition, mergeBounds: ReportGridRange): void {
  sheet.repeatRegions.forEach((region) => {
    const regionBounds = repeatRegionBounds(sheet, region);
    if (rangesIntersect(mergeBounds, regionBounds) && !rangeContains(regionBounds, mergeBounds)) {
      throw modelError('REPORT_REPEAT_REGION_CROSS_BOUNDARY_MERGE');
    }
  });
}

function repeatRegionBounds(sheet: ReportSheetDefinition, region: ReportRepeatRegionDefinition): ReportGridRange {
  const bands = [
    region.headerBand,
    region.groupHeaderBand,
    region.itemBand,
    region.groupFooterBand,
    region.footerBand
  ].filter((band): band is ReportRepeatBand => band !== undefined && band !== null);
  const startRowIndex = Math.min(...bands.map((band) => band.startRowIndex));
  const endRowIndex = Math.max(...bands.map((band) => band.endRowIndex));
  if (region.layout !== undefined && region.layout !== null) {
    return {
      startRowIndex,
      startColumnIndex: region.layout.startColumnIndex,
      endRowIndex,
      endColumnIndex: region.layout.endColumnIndex
    };
  }
  const bandCells = sheet.cells.filter((cell) => (
    cell.position.rowIndex >= startRowIndex && cell.position.rowIndex <= endRowIndex
  ));
  if (bandCells.length === 0) {
    return { startRowIndex, startColumnIndex: 0, endRowIndex, endColumnIndex: 0 };
  }
  return {
    startRowIndex,
    startColumnIndex: bandCells.reduce((min, cell) => Math.min(min, cell.position.columnIndex), Infinity),
    endRowIndex,
    endColumnIndex: bandCells.reduce((max, cell) => Math.max(max, cell.position.columnIndex), -Infinity)
  };
}

function rangesIntersect(left: ReportGridRange, right: ReportGridRange): boolean {
  return left.startRowIndex <= right.endRowIndex
    && left.endRowIndex >= right.startRowIndex
    && left.startColumnIndex <= right.endColumnIndex
    && left.endColumnIndex >= right.startColumnIndex;
}

function rangeContains(outer: ReportGridRange, inner: ReportGridRange): boolean {
  return inner.startRowIndex >= outer.startRowIndex
    && inner.endRowIndex <= outer.endRowIndex
    && inner.startColumnIndex >= outer.startColumnIndex
    && inner.endColumnIndex <= outer.endColumnIndex;
}

function modelError(code: ReportWorkbookModelError): Error {
  return new Error(code);
}
