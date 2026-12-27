import type {
  ReportCellDefinition,
  ReportDefinitionPayload,
  ReportRepeatBand,
  ReportRepeatRegionDefinition,
  ReportSheetDefinition,
  ReportWorkbookDocument
} from '../../../entities/reporting/definitionTypes';
import type { ReportExpression } from '../../../entities/reporting/formulaTypes';

export type RepeatRegionModelError =
  | 'REPORT_REPEAT_REGION_INVALID_BAND'
  | 'REPORT_REPEAT_REGION_OVERLAP'
  | 'REPORT_REPEAT_REGION_NESTED'
  | 'REPORT_REPEAT_REGION_CROSS_BOUNDARY_MERGE'
  | 'REPORT_REPEAT_REGION_INVALID_ROW_SCOPE';

export type CreateRepeatRegionInput = {
  sheetKey: string;
  regionKey: string;
  datasetKey: string;
  anchor: { rowIndex: number; columnIndex: number };
  width: number;
  itemBandRowCount: number;
  rowAlias: string;
  maximumRows?: number;
};

export type RepeatRegionBandCounts = {
  headerBandRowCount: number;
  itemBandRowCount: number;
  footerBandRowCount: number;
};

export function nextRepeatRegionKey(document: ReportWorkbookDocument): string {
  const existing = new Set(document.sheets.flatMap(sheet => sheet.repeatRegions.map(region => region.regionKey)));
  let number = existing.size + 1;
  while (existing.has('repeat_region_' + number)) number += 1;
  return 'repeat_region_' + number;
}

export function createRepeatRegion(document: ReportWorkbookDocument, input: CreateRepeatRegionInput): ReportWorkbookDocument {
  const next = cloneDocument(document);
  const sheet = requireSheet(next, input.sheetKey);
  const itemBand = band(input.anchor.rowIndex, input.itemBandRowCount);
  const region: ReportRepeatRegionDefinition = {
    regionKey: input.regionKey,
    datasetKey: input.datasetKey,
    rowAlias: input.rowAlias,
    itemBand,
    layout: {
      startColumnIndex: input.anchor.columnIndex,
      endColumnIndex: input.anchor.columnIndex + input.width - 1
    },
    maximumRows: input.maximumRows ?? 100,
    overflowPolicy: 'SHIFT_DOWN'
  };
  const candidateBounds = {
    startRowIndex: itemBand.startRowIndex,
    endRowIndex: itemBand.endRowIndex,
    startColumnIndex: input.anchor.columnIndex,
    endColumnIndex: input.anchor.columnIndex + input.width - 1
  };
  for (const existingRegion of sheet.repeatRegions) {
    const existingBounds = bounds(sheet, existingRegion);
    if (rowBandsIntersect(candidateBounds, existingBounds)) {
      throw modelError(contains(candidateBounds, existingBounds) || contains(existingBounds, candidateBounds)
        ? 'REPORT_REPEAT_REGION_NESTED'
        : 'REPORT_REPEAT_REGION_OVERLAP');
    }
  }
  addTemplateCells(sheet, region, input.anchor.columnIndex, input.width);
  sheet.repeatRegions.push(region);
  validateMergeBounds(sheet, candidateBounds);
  return next;
}

export function updateRepeatRegionBands(
  document: ReportWorkbookDocument,
  sheetKey: string,
  regionKey: string,
  counts: RepeatRegionBandCounts
): ReportWorkbookDocument {
  const next = cloneDocument(document);
  const region = requireRegion(requireSheet(next, sheetKey), regionKey);
  const itemStart = region.itemBand.startRowIndex;
  const headerEnd = region.groupHeaderBand?.startRowIndex ?? itemStart;
  region.headerBand = optionalBand(headerEnd - counts.headerBandRowCount, counts.headerBandRowCount);
  region.itemBand = band(itemStart, counts.itemBandRowCount);
  if (region.groupFooterBand && region.groupFooterBand.startRowIndex <= region.itemBand.endRowIndex) {
    throw modelError('REPORT_REPEAT_REGION_INVALID_BAND');
  }
  const footerStart = (region.groupFooterBand ?? region.itemBand).endRowIndex + 1;
  region.footerBand = optionalBand(footerStart, counts.footerBandRowCount);
  validateSheetRegions(requireSheet(next, sheetKey));
  return next;
}

export function bindRepeatRegionDataset(
  document: ReportWorkbookDocument,
  sheetKey: string,
  regionKey: string,
  datasetKey: string
): ReportWorkbookDocument {
  const next = cloneDocument(document);
  const sheet = requireSheet(next, sheetKey);
  requireRegion(sheet, regionKey).datasetKey = datasetKey;
  validateSheetRegions(sheet);
  return next;
}

export function setRepeatRegionGroup(
  document: ReportWorkbookDocument,
  sheetKey: string,
  regionKey: string,
  groupByField: string | null
): ReportWorkbookDocument {
  const next = cloneDocument(document);
  const region = requireRegion(requireSheet(next, sheetKey), regionKey);
  if (region.groupByField !== groupByField) region.groupByExpression = null;
  region.groupByField = groupByField;
  if (groupByField === null) {
    region.groupHeaderBand = null;
    region.groupFooterBand = null;
  }
  validateSheetRegions(requireSheet(next, sheetKey));
  return next;
}

export function setRepeatRegionSort(
  definition: ReportDefinitionPayload,
  sheetKey: string,
  regionKey: string,
  sort: { fieldKey: string; direction: 'ASC' | 'DESC' } | null
): ReportDefinitionPayload {
  const region = requireRegion(requireSheet(definition.workbook, sheetKey), regionKey);
  return {
    ...definition,
    datasets: definition.datasets.map(dataset => {
      if (dataset.datasetKey !== region.datasetKey) return dataset;
      const secondary = dataset.orderBy.slice(1);
      const orderBy = sort === null ? secondary : [sort, ...secondary.filter(order => order.fieldKey !== sort.fieldKey)];
      return { ...dataset, orderBy };
    })
  };
}

export function updateRepeatRegionSettings(
  document: ReportWorkbookDocument,
  sheetKey: string,
  regionKey: string,
  settings: Pick<ReportRepeatRegionDefinition, 'rowAlias' | 'rowKeyField' | 'maximumRows' | 'rowFilter' | 'groupByExpression'>
): ReportWorkbookDocument {
  const next = cloneDocument(document);
  if ((settings.rowFilter && containsForeignRowFieldReference(settings.rowFilter, regionKey))
      || (settings.groupByExpression && containsForeignRowFieldReference(settings.groupByExpression, regionKey))) {
    throw modelError('REPORT_REPEAT_REGION_INVALID_ROW_SCOPE');
  }
  Object.assign(requireRegion(requireSheet(next, sheetKey), regionKey), structuredClone(settings));
  validateSheetRegions(requireSheet(next, sheetKey));
  return next;
}

export function setItemBandCellExpression(
  document: ReportWorkbookDocument,
  sheetKey: string,
  regionKey: string,
  cellKey: string,
  expression: ReportExpression
): ReportWorkbookDocument {
  const next = cloneDocument(document);
  const sheet = requireSheet(next, sheetKey);
  const region = requireRegion(sheet, regionKey);
  const cell = sheet.cells.find((candidate) => candidate.cellKey === cellKey);
  if (cell === undefined || !isInBand(cell, region.itemBand) || containsForeignRowFieldReference(expression, regionKey)) {
    throw modelError('REPORT_REPEAT_REGION_INVALID_ROW_SCOPE');
  }
  cell.kind = 'FORMULA';
  cell.literal = null;
  cell.expression = expression;
  validateSheetRegions(sheet);
  return next;
}

export function findRegionCell(
  document: ReportWorkbookDocument,
  sheetKey: string,
  regionKey: string,
  cellKey: string
): ReportCellDefinition | undefined {
  const sheet = document.sheets.find((candidate) => candidate.sheetKey === sheetKey);
  const region = sheet?.repeatRegions.find((candidate) => candidate.regionKey === regionKey);
  const cell = sheet?.cells.find((candidate) => candidate.cellKey === cellKey);
  return region !== undefined && cell !== undefined && isInBand(cell, region.itemBand) ? cell : undefined;
}

function validateSheetRegions(sheet: ReportSheetDefinition): void {
  for (let index = 0; index < sheet.repeatRegions.length; index += 1) {
    const left = bounds(sheet, sheet.repeatRegions[index]);
    for (let otherIndex = index + 1; otherIndex < sheet.repeatRegions.length; otherIndex += 1) {
      const right = bounds(sheet, sheet.repeatRegions[otherIndex]);
      const leftRegion = sheet.repeatRegions[index];
      const rightRegion = sheet.repeatRegions[otherIndex];
      const paired = sheet.pairedRegions?.some(pair =>
        (pair.leftRegionKey === leftRegion.regionKey && pair.rightRegionKey === rightRegion.regionKey)
        || (pair.rightRegionKey === leftRegion.regionKey && pair.leftRegionKey === rightRegion.regionKey));
      if (paired && left.startRowIndex === right.startRowIndex && left.endRowIndex === right.endRowIndex
          && (left.endColumnIndex < right.startColumnIndex || right.endColumnIndex < left.startColumnIndex)) continue;
      if (rowBandsIntersect(left, right)) {
        throw modelError(contains(left, right) || contains(right, left)
          ? 'REPORT_REPEAT_REGION_NESTED'
          : 'REPORT_REPEAT_REGION_OVERLAP');
      }
    }
  }
  for (const region of sheet.repeatRegions) {
    validateMergeBounds(sheet, bounds(sheet, region));
  }
}

function validateMergeBounds(sheet: ReportSheetDefinition, regionBounds: RegionBounds): void {
  for (const mergedRange of sheet.mergedRanges) {
    const start = sheet.cells.find((cell) => cell.cellKey === mergedRange.startCellKey);
    const end = sheet.cells.find((cell) => cell.cellKey === mergedRange.endCellKey);
    if (start === undefined || end === undefined) continue;
    const mergeBounds: RegionBounds = {
      startRowIndex: Math.min(start.position.rowIndex, end.position.rowIndex),
      endRowIndex: Math.max(start.position.rowIndex, end.position.rowIndex),
      startColumnIndex: Math.min(start.position.columnIndex, end.position.columnIndex),
      endColumnIndex: Math.max(start.position.columnIndex, end.position.columnIndex)
    };
    if (intersects(mergeBounds, regionBounds) && !contains(regionBounds, mergeBounds)) {
      throw modelError('REPORT_REPEAT_REGION_CROSS_BOUNDARY_MERGE');
    }
  }
}

function addTemplateCells(sheet: ReportSheetDefinition, region: ReportRepeatRegionDefinition, columnIndex: number, width: number): void {
  for (let rowIndex = region.itemBand.startRowIndex; rowIndex <= region.itemBand.endRowIndex; rowIndex += 1) {
    for (let offset = 0; offset < width; offset += 1) {
      const currentColumn = columnIndex + offset;
      if (!sheet.cells.some((cell) => cell.position.rowIndex === rowIndex && cell.position.columnIndex === currentColumn)) {
        sheet.cells.push({
          cellKey: `${region.regionKey}_${rowIndex}_${currentColumn}`,
          position: { sheetKey: sheet.sheetKey, rowIndex, columnIndex: currentColumn },
          kind: 'PLACEHOLDER', valueType: 'NULL', style: defaultStyle()
        });
      }
    }
  }
}

function cloneDocument(document: ReportWorkbookDocument): ReportWorkbookDocument {
  return {
    ...document,
    sheets: document.sheets.map((sheet) => ({
      ...sheet,
      ...(sheet.pairedRegions === undefined ? {} : { pairedRegions: sheet.pairedRegions.map(pair => ({ ...pair })) }),
      cells: sheet.cells.map((cell) => ({ ...cell, position: { ...cell.position }, style: { ...cell.style } })),
      mergedRanges: sheet.mergedRanges.map((range) => ({ ...range })),
      repeatRegions: sheet.repeatRegions.map((region) => ({
        ...region,
        ...(region.rowFilter === undefined ? {} : { rowFilter: structuredClone(region.rowFilter) }),
        ...(region.groupByExpression === undefined ? {} : { groupByExpression: structuredClone(region.groupByExpression) }),
        headerBand: cloneBand(region.headerBand),
        itemBand: { ...region.itemBand },
        groupHeaderBand: cloneBand(region.groupHeaderBand),
        groupFooterBand: cloneBand(region.groupFooterBand),
        footerBand: cloneBand(region.footerBand),
        layout: region.layout === null || region.layout === undefined ? region.layout : { ...region.layout }
      }))
    }))
  };
}

function cloneBand(value: ReportRepeatBand | null | undefined): ReportRepeatBand | null | undefined {
  return value === null || value === undefined ? value : { ...value };
}

function requireSheet(document: ReportWorkbookDocument, sheetKey: string): ReportSheetDefinition {
  const sheet = document.sheets.find((candidate) => candidate.sheetKey === sheetKey);
  if (sheet === undefined) throw new Error(`Unknown sheet: ${sheetKey}`);
  return sheet;
}

function requireRegion(sheet: ReportSheetDefinition, regionKey: string): ReportRepeatRegionDefinition {
  const region = sheet.repeatRegions.find((candidate) => candidate.regionKey === regionKey);
  if (region === undefined) throw new Error(`Unknown repeat region: ${regionKey}`);
  return region;
}

function band(startRowIndex: number, count: number): ReportRepeatBand {
  const endRowIndex = startRowIndex + count - 1;
  if (!Number.isSafeInteger(startRowIndex) || startRowIndex < 0 || !Number.isSafeInteger(count)
      || count < 1 || endRowIndex > 2_147_483_647) {
    throw modelError('REPORT_REPEAT_REGION_INVALID_BAND');
  }
  return { startRowIndex, endRowIndex };
}

function optionalBand(startRowIndex: number, count: number): ReportRepeatBand | null {
  return count === 0 ? null : band(startRowIndex, count);
}

function bounds(sheet: ReportSheetDefinition, region: ReportRepeatRegionDefinition) {
  const bands = [region.headerBand, region.groupHeaderBand, region.itemBand, region.groupFooterBand, region.footerBand]
    .filter((value): value is ReportRepeatBand => value !== null && value !== undefined);
  const startRowIndex = Math.min(...bands.map((value) => value.startRowIndex));
  const endRowIndex = Math.max(...bands.map((value) => value.endRowIndex));
  if (region.layout !== null && region.layout !== undefined) {
    return { startRowIndex, endRowIndex, ...region.layout };
  }
  const templateCells = sheet.cells.filter((cell) => isInBand(cell, region.itemBand) && (
    containsRegionRowFieldReference(cell.expression, region.regionKey)
  ));
  const cells = templateCells.length > 0
    ? templateCells
    : sheet.cells.filter((cell) => cell.position.rowIndex >= startRowIndex && cell.position.rowIndex <= endRowIndex);
  return {
    startRowIndex,
    endRowIndex,
    startColumnIndex: cells.reduce((min, cell) => Math.min(min, cell.position.columnIndex), Infinity),
    endColumnIndex: cells.reduce((max, cell) => Math.max(max, cell.position.columnIndex), -Infinity)
  };
}

type RegionBounds = {
  startRowIndex: number;
  endRowIndex: number;
  startColumnIndex: number;
  endColumnIndex: number;
};

function intersects(left: RegionBounds, right: RegionBounds): boolean {
  return left.startRowIndex <= right.endRowIndex && right.startRowIndex <= left.endRowIndex
    && left.startColumnIndex <= right.endColumnIndex && right.startColumnIndex <= left.endColumnIndex;
}

function rowBandsIntersect(left: RegionBounds, right: RegionBounds): boolean {
  return left.startRowIndex <= right.endRowIndex && right.startRowIndex <= left.endRowIndex;
}

function contains(outer: RegionBounds, inner: RegionBounds): boolean {
  return outer.startRowIndex <= inner.startRowIndex && outer.endRowIndex >= inner.endRowIndex
    && outer.startColumnIndex <= inner.startColumnIndex && outer.endColumnIndex >= inner.endColumnIndex;
}

function isInBand(cell: ReportCellDefinition, repeatBand: ReportRepeatBand): boolean {
  return cell.position.rowIndex >= repeatBand.startRowIndex && cell.position.rowIndex <= repeatBand.endRowIndex;
}

function containsForeignRowFieldReference(expression: ReportExpression, regionKey: string): boolean {
  if (expression.type === 'ROW_FIELD_REF') return expression.regionKey !== regionKey;
  if (expression.type === 'BINARY') return containsForeignRowFieldReference(expression.left, regionKey)
    || containsForeignRowFieldReference(expression.right, regionKey);
  if (expression.type === 'UNARY') return containsForeignRowFieldReference(expression.operand, regionKey);
  if (expression.type === 'FUNCTION_CALL') return expression.arguments.some((argument) => containsForeignRowFieldReference(argument, regionKey));
  if (expression.type === 'CONDITIONAL') return containsForeignRowFieldReference(expression.condition, regionKey)
    || containsForeignRowFieldReference(expression.whenTrue, regionKey)
    || containsForeignRowFieldReference(expression.whenFalse, regionKey);
  if (expression.type === 'AGGREGATE') return containsForeignRowFieldReference(expression.expression, regionKey);
  if (expression.type === 'LOOKUP') return containsForeignRowFieldReference(expression.key, regionKey)
    || containsOptionalForeignRowFieldReference(expression.defaultValue, regionKey);
  if (expression.type === 'INDEXED_LOOKUP') return containsForeignRowFieldReference(expression.key, regionKey)
    || containsOptionalForeignRowFieldReference(expression.defaultValue, regionKey);
  return false;
}

function containsRegionRowFieldReference(expression: ReportExpression | null | undefined, regionKey: string): boolean {
  if (expression === null || expression === undefined) return false;
  if (expression.type === 'ROW_FIELD_REF') return expression.regionKey === regionKey;
  if (expression.type === 'BINARY') return containsRegionRowFieldReference(expression.left, regionKey)
    || containsRegionRowFieldReference(expression.right, regionKey);
  if (expression.type === 'UNARY') return containsRegionRowFieldReference(expression.operand, regionKey);
  if (expression.type === 'FUNCTION_CALL') return expression.arguments.some((argument) => containsRegionRowFieldReference(argument, regionKey));
  if (expression.type === 'CONDITIONAL') return containsRegionRowFieldReference(expression.condition, regionKey)
    || containsRegionRowFieldReference(expression.whenTrue, regionKey)
    || containsRegionRowFieldReference(expression.whenFalse, regionKey);
  if (expression.type === 'AGGREGATE') return containsRegionRowFieldReference(expression.expression, regionKey);
  if (expression.type === 'LOOKUP') return containsRegionRowFieldReference(expression.key, regionKey)
    || containsRegionRowFieldReference(expression.defaultValue, regionKey);
  if (expression.type === 'INDEXED_LOOKUP') return containsRegionRowFieldReference(expression.key, regionKey)
    || containsRegionRowFieldReference(expression.defaultValue, regionKey);
  return false;
}

function containsOptionalForeignRowFieldReference(
  expression: ReportExpression | null | undefined,
  regionKey: string
): boolean {
  return expression !== null && expression !== undefined && containsForeignRowFieldReference(expression, regionKey);
}

function defaultStyle() {
  return {
    bold: false, italic: false, horizontalAlignment: 'LEFT' as const, verticalAlignment: 'TOP' as const,
    border: 'NONE' as const, fill: 'NONE' as const, visible: true
  };
}

function modelError(code: RepeatRegionModelError): Error {
  return new Error(code);
}
