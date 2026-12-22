import type { ReportCellDefinition, ReportSheetDefinition, ReportWorkbookDocument } from '../../../entities/reporting/definitionTypes';
import type { ReportScalar } from '../../../entities/reporting/formulaTypes';
import type { ReportRepeatRegionView, ReportSnapshotView } from '../../../entities/reporting/snapshotTypes';

import { pairProjectedRows } from './pairedRegionProjection';

export type ProjectedWorkbook = {
  sheets: ProjectedSheet[];
  rows: ProjectedRow[];
};

export type ProjectedSheet = {
  sheetKey: string;
  title: string;
  freeze?: ReportSheetDefinition['freeze'];
  columnWidths: NonNullable<ReportSheetDefinition['columnWidths']>;
  rowHeights: NonNullable<ReportSheetDefinition['rowHeights']>;
  mergedRanges: ProjectedMergedRange[];
  columnCount: number;
  rows: ProjectedRow[];
};

export type ProjectedRow = {
  key: string;
  displayRowIndex: number;
  height?: number;
  cells: ProjectedCell[];
};

export type ProjectedCell = {
  cellKey: string;
  columnIndex: number;
  value: ReportScalar | null;
  style: ReportCellDefinition['style'];
  rowSpan?: number;
  colSpan?: number;
};

export type ProjectedMergedRange = {
  startRowIndex: number;
  endRowIndex: number;
  startColumnIndex: number;
  endColumnIndex: number;
};

const defaultCellStyle: ReportCellDefinition['style'] = {
  bold: false,
  italic: false,
  horizontalAlignment: 'LEFT',
  verticalAlignment: 'TOP',
  border: 'NONE',
  fill: 'NONE',
  visible: true
};

export function projectSnapshotToWorkbook(workbook: ReportWorkbookDocument, snapshot: ReportSnapshotView): ProjectedWorkbook {
  const sheets = workbook.sheets.map((sheet) => projectSheet(sheet, snapshot));
  return { sheets, rows: sheets[0]?.rows ?? [] };
}

function projectSheet(sheet: ReportSheetDefinition, snapshot: ReportSnapshotView): ProjectedSheet {
  const cellsByRow = groupCellsByRow(sheet.cells);
  const regions = [...sheet.repeatRegions].sort((left, right) => regionStart(left) - regionStart(right));
  const rows: ProjectedRow[] = [];
  const projectedRowsBySourceRow = new Map<number, number[]>();
  const pairedMerges: ProjectedMergedRange[] = [];
  const consumed = new Set<string>();
  const pairedCellKeys = new Set<string>();
  let sourceRowIndex = 0;
  let displayOffset = 0;

  for (const region of regions) {
    if (consumed.has(region.regionKey)) continue;
    while (sourceRowIndex < regionStart(region)) {
      appendOrdinaryRow(rows, sheet, cellsByRow.get(sourceRowIndex) ?? [], sourceRowIndex, sourceRowIndex + displayOffset, snapshot, projectedRowsBySourceRow);
      sourceRowIndex++;
    }

    const pair = sheet.pairedRegions?.find(candidate => candidate.leftRegionKey === region.regionKey || candidate.rightRegionKey === region.regionKey);
    if (pair) {
      const sides = [pair.leftRegionKey, pair.rightRegionKey].map(key => {
        const side = regions.find(candidate => candidate.regionKey === key);
        if (!side?.layout) throw new Error('配对区域缺少列范围');
        consumed.add(key);
        const cells = sheet.cells.filter(cell => cell.position.columnIndex >= side.layout!.startColumnIndex
          && cell.position.columnIndex <= side.layout!.endColumnIndex
          && cell.position.rowIndex >= regionStart(side) && cell.position.rowIndex <= regionEnd(side));
        const keys = new Set(cells.map(cell => cell.cellKey));
        keys.forEach(key => pairedCellKeys.add(key));
        const sideSheet = { ...sheet, cells, mergedRanges: sheet.mergedRanges.filter(range => keys.has(range.startCellKey) && keys.has(range.endCellKey)) };
        const mapping = new Map<number, number[]>();
        const rendered = renderRegion(sideSheet, key, snapshot.regionResults[key], snapshot, groupCellsByRow(cells), displayOffset, mapping);
        for (const range of projectMergedRanges(sideSheet, mapping)) pairedMerges.push(range);
        return rendered;
      });
      for (const row of pairProjectedRows(sides[0].rows, sides[1].rows)) rows.push(row);
      displayOffset += Math.max(sides[0].height, sides[1].height) - (regionEnd(region) - regionStart(region) + 1);
      sourceRowIndex = regionEnd(region) + 1;
      continue;
    }
    const result = snapshot.regionResults[region.regionKey];
    const rendered = renderRegion(sheet, region.regionKey, result, snapshot, cellsByRow, displayOffset, projectedRowsBySourceRow);
    for (const row of rendered.rows) rows.push(row);
    const templateHeight = regionEnd(region) - regionStart(region) + 1;
    displayOffset += rendered.height - templateHeight;
    sourceRowIndex = regionEnd(region) + 1;
  }

  for (const [rowIndex, cells] of [...cellsByRow.entries()].sort(([left], [right]) => left - right)) {
    if (rowIndex >= sourceRowIndex) appendOrdinaryRow(rows, sheet, cells, rowIndex, rowIndex + displayOffset, snapshot, projectedRowsBySourceRow);
  }

  const mergedRanges = [...projectMergedRanges({ ...sheet, mergedRanges: sheet.mergedRanges.filter(range => !pairedCellKeys.has(range.startCellKey)) }, projectedRowsBySourceRow), ...pairedMerges];
  const columnCount = projectColumnCount(sheet, mergedRanges);
  return {
    sheetKey: sheet.sheetKey,
    title: sheet.title,
    freeze: sheet.freeze,
    columnWidths: sheet.columnWidths ?? {},
    rowHeights: sheet.rowHeights ?? {},
    mergedRanges,
    columnCount,
    rows: applyCellLayout(rows, columnCount, mergedRanges)
  };
}

function renderRegion(
  sheet: ReportSheetDefinition,
  regionKey: string,
  result: ReportRepeatRegionView | undefined,
  snapshot: ReportSnapshotView,
  cellsByRow: Map<number, ReportCellDefinition[]>,
  displayOffset: number,
  projectedRowsBySourceRow: Map<number, number[]>
): { rows: ProjectedRow[]; height: number } {
  const region = sheet.repeatRegions.find((candidate) => candidate.regionKey === regionKey);
  if (region === undefined) return { rows: [], height: 0 };
  const rows: ProjectedRow[] = [];
  const regionSnapshot = { ...snapshot, cellValues: { ...snapshot.cellValues, ...result?.regionAggregates } };
  const groupValues = (group: ReportRepeatRegionView['groups'][number]) => {
    const values = { ...regionSnapshot.cellValues, ...group.aggregates };
    for (const cell of sheet.cells) {
      if (region.groupByField && (cell.cellKey === region.groupByField || cell.label === region.groupByField)
          && group.aggregates[cell.cellKey] === undefined) values[cell.cellKey] = group.groupValue;
    }
    return values;
  };
  let displayRowIndex = regionStart(region) + displayOffset;

  for (let sourceRow = region.headerBand?.startRowIndex; sourceRow !== undefined && sourceRow <= (region.headerBand?.endRowIndex ?? sourceRow); sourceRow++) {
    appendOrdinaryRow(rows, sheet, cellsByRow.get(sourceRow) ?? [], sourceRow, displayRowIndex++, regionSnapshot, projectedRowsBySourceRow);
  }

  const groupByRowIndex = new Map((result?.groups ?? []).flatMap((group) => group.rows.map((row) => [row.rowIndex, group] as const)));
  let previousGroup: ReportRepeatRegionView['groups'][number] | undefined;
  const regionRows = result?.groups.length ? result.groups.flatMap(group => group.rows) : result?.rows ?? [];
  for (let rowIndex = 0; rowIndex < regionRows.length; rowIndex++) {
    const row = regionRows[rowIndex];
    const group = groupByRowIndex.get(row.rowIndex);
    if (group !== previousGroup && group !== undefined && region.groupHeaderBand) {
      appendGroupRows(rows, sheet, cellsByRow, region.groupHeaderBand.startRowIndex, region.groupHeaderBand.endRowIndex, displayRowIndex, `${regionKey}:group:${row.rowIndex}:header`, groupValues(group), projectedRowsBySourceRow);
      displayRowIndex += bandHeight(region.groupHeaderBand.startRowIndex, region.groupHeaderBand.endRowIndex);
    }
    for (let sourceRow = region.itemBand.startRowIndex; sourceRow <= region.itemBand.endRowIndex; sourceRow++) {
      appendRepeatRow(rows, sheet, cellsByRow.get(sourceRow) ?? [], sourceRow, displayRowIndex++, `${regionKey}:row:${row.rowIndex}:template-row:${sourceRow}`, row.sourceValues, row.calculatedCells, projectedRowsBySourceRow);
    }
    const nextRow = regionRows[rowIndex + 1];
    const nextGroup = nextRow ? groupByRowIndex.get(nextRow.rowIndex) : undefined;
    if (group !== undefined && group !== nextGroup && region.groupFooterBand) {
      appendGroupRows(rows, sheet, cellsByRow, region.groupFooterBand.startRowIndex, region.groupFooterBand.endRowIndex, displayRowIndex, `${regionKey}:group:${row.rowIndex}:footer`, groupValues(group), projectedRowsBySourceRow);
      displayRowIndex += bandHeight(region.groupFooterBand.startRowIndex, region.groupFooterBand.endRowIndex);
    }
    previousGroup = group;
  }

  for (let sourceRow = region.footerBand?.startRowIndex; sourceRow !== undefined && sourceRow <= (region.footerBand?.endRowIndex ?? sourceRow); sourceRow++) {
    appendOrdinaryRow(rows, sheet, cellsByRow.get(sourceRow) ?? [], sourceRow, displayRowIndex++, regionSnapshot, projectedRowsBySourceRow);
  }
  return { rows, height: displayRowIndex - regionStart(region) - displayOffset };
}

function appendOrdinaryRow(
  rows: ProjectedRow[],
  sheet: ReportSheetDefinition,
  cells: ReportCellDefinition[],
  sourceRowIndex: number,
  displayRowIndex: number,
  snapshot: ReportSnapshotView,
  projectedRowsBySourceRow: Map<number, number[]>
) {
  if (cells.length === 0) return;
  appendProjectedRow(
    rows,
    sheet,
    sourceRowIndex,
    displayRowIndex,
    cells[0].cellKey,
    cells.map((cell) => projectedCell(cell, snapshot.cellValues[cell.cellKey] ?? staticCellValue(cell))),
    projectedRowsBySourceRow
  );
}

function appendRepeatRow(
  rows: ProjectedRow[],
  sheet: ReportSheetDefinition,
  cells: ReportCellDefinition[],
  sourceRowIndex: number,
  displayRowIndex: number,
  key: string,
  sourceValues: Record<string, ReportScalar>,
  calculatedCells: Record<string, ReportScalar>,
  projectedRowsBySourceRow: Map<number, number[]>
) {
  appendProjectedRow(
    rows,
    sheet,
    sourceRowIndex,
    displayRowIndex,
    key,
    cells.map((cell) => projectedCell(cell, calculatedCells[cell.cellKey] ?? sourceValues[cell.cellKey] ?? staticCellValue(cell))),
    projectedRowsBySourceRow
  );
}

function appendGroupRows(
  rows: ProjectedRow[],
  sheet: ReportSheetDefinition,
  cellsByRow: Map<number, ReportCellDefinition[]>,
  startRowIndex: number,
  endRowIndex: number,
  displayRowIndex: number,
  keyPrefix: string,
  values: Record<string, ReportScalar>,
  projectedRowsBySourceRow: Map<number, number[]>
) {
  for (let sourceRow = startRowIndex; sourceRow <= endRowIndex; sourceRow++) {
    const cells = cellsByRow.get(sourceRow) ?? [];
    appendProjectedRow(
      rows,
      sheet,
      sourceRow,
      displayRowIndex + sourceRow - startRowIndex,
      `${keyPrefix}:${sourceRow}`,
      cells.map((cell) => projectedCell(cell, values[cell.cellKey] ?? staticCellValue(cell))),
      projectedRowsBySourceRow
    );
  }
}

function appendProjectedRow(
  rows: ProjectedRow[],
  sheet: ReportSheetDefinition,
  sourceRowIndex: number,
  displayRowIndex: number,
  key: string,
  cells: ProjectedCell[],
  projectedRowsBySourceRow: Map<number, number[]>
) {
  if (cells.length > 0 && cells.every(cell => cell.style.visible === false)) return;
  const projectedIndexes = projectedRowsBySourceRow.get(sourceRowIndex) ?? [];
  projectedIndexes.push(displayRowIndex);
  projectedRowsBySourceRow.set(sourceRowIndex, projectedIndexes);
  rows.push({
    key,
    displayRowIndex,
    height: sheet.rowHeights?.[sourceRowIndex],
    cells
  });
}

function projectedCell(cell: ReportCellDefinition, value: ReportScalar | null): ProjectedCell {
  return { cellKey: cell.cellKey, columnIndex: cell.position.columnIndex, value: cell.style.visible === false ? null : value, style: {
    ...cell.style,
    fill: cell.style.fill ?? 'NONE', border: cell.style.border ?? 'NONE',
    horizontalAlignment: cell.style.horizontalAlignment ?? 'LEFT', verticalAlignment: cell.style.verticalAlignment ?? 'TOP'
  } };
}

function staticCellValue(cell: ReportCellDefinition): ReportScalar | null {
  if (cell.literal !== undefined && cell.literal !== null) {
    return cell.literal;
  }
  if (cell.kind === 'LABEL' && cell.label !== undefined && cell.label !== null) {
    return { type: 'TEXT', value: cell.label };
  }
  return null;
}

function projectMergedRanges(
  sheet: ReportSheetDefinition,
  projectedRowsBySourceRow: ReadonlyMap<number, number[]>
): ProjectedMergedRange[] {
  const cellsByKey = new Map(sheet.cells.map((cell) => [cell.cellKey, cell]));
  return sheet.mergedRanges.flatMap((range) => {
    const start = cellsByKey.get(range.startCellKey);
    const end = cellsByKey.get(range.endCellKey);
    if (start === undefined || end === undefined) return [];
    const startRows = projectedRowsBySourceRow.get(start.position.rowIndex) ?? [];
    const endRows = projectedRowsBySourceRow.get(end.position.rowIndex) ?? [];
    if (startRows.length !== endRows.length) return [];
    return startRows.map((startRow, index) => ({
      startRowIndex: Math.min(startRow, endRows[index]),
      endRowIndex: Math.max(startRow, endRows[index]),
      startColumnIndex: Math.min(start.position.columnIndex, end.position.columnIndex),
      endColumnIndex: Math.max(start.position.columnIndex, end.position.columnIndex)
    }));
  });
}

function projectColumnCount(sheet: ReportSheetDefinition, mergedRanges: ProjectedMergedRange[]): number {
  const lastColumn = sheet.cells.reduce((max, cell) => Math.max(max, cell.position.columnIndex), 1);
  return mergedRanges.reduce((max, range) => Math.max(max, range.startColumnIndex, range.endColumnIndex), lastColumn) + 1;
}

function applyCellLayout(
  rows: ProjectedRow[],
  columnCount: number,
  mergedRanges: ProjectedMergedRange[]
): ProjectedRow[] {
  // Projection emits rows in display order, including sparse gaps. Only carry merges that reach this row.
  const starts = new Map<number, ProjectedMergedRange[]>();
  for (const range of mergedRanges) {
    const ranges = starts.get(range.startRowIndex) ?? [];
    ranges.push(range);
    starts.set(range.startRowIndex, ranges);
  }
  let active: ProjectedMergedRange[] = [];
  return rows.map((row) => {
    if (active.length) active = active.filter(range => range.endRowIndex >= row.displayRowIndex);
    for (const range of starts.get(row.displayRowIndex) ?? []) active.push(range);
    const cellsByColumn = new Map(row.cells.map((cell) => [cell.columnIndex, cell]));
    const cells: ProjectedCell[] = [];
    for (let columnIndex = 0; columnIndex < columnCount; columnIndex++) {
      const mergedRange = active.find((range) => covers(range, row.displayRowIndex, columnIndex));
      if (mergedRange !== undefined && !startsAt(mergedRange, row.displayRowIndex, columnIndex)) {
        continue;
      }
      const cell = cellsByColumn.get(columnIndex) ?? blankCell(row.displayRowIndex, columnIndex);
      if (mergedRange === undefined) {
        cells.push(cell);
        continue;
      }
      cells.push({
        ...cell,
        rowSpan: mergedRange.endRowIndex - mergedRange.startRowIndex + 1,
        colSpan: mergedRange.endColumnIndex - mergedRange.startColumnIndex + 1
      });
    }
    return { ...row, cells };
  });
}

function covers(range: ProjectedMergedRange, rowIndex: number, columnIndex: number): boolean {
  return rowIndex >= range.startRowIndex
    && rowIndex <= range.endRowIndex
    && columnIndex >= range.startColumnIndex
    && columnIndex <= range.endColumnIndex;
}

function startsAt(range: ProjectedMergedRange, rowIndex: number, columnIndex: number): boolean {
  return range.startRowIndex === rowIndex && range.startColumnIndex === columnIndex;
}

function blankCell(rowIndex: number, columnIndex: number): ProjectedCell {
  return {
    cellKey: `__blank:${rowIndex}:${columnIndex}`,
    columnIndex,
    value: null,
    style: defaultCellStyle
  };
}

function groupCellsByRow(cells: ReportCellDefinition[]) {
  return cells.reduce((grouped, cell) => {
    const row = grouped.get(cell.position.rowIndex) ?? [];
    row.push(cell);
    grouped.set(cell.position.rowIndex, row);
    return grouped;
  }, new Map<number, ReportCellDefinition[]>());
}

function regionStart(region: ReportSheetDefinition['repeatRegions'][number]) { return region.headerBand?.startRowIndex ?? region.groupHeaderBand?.startRowIndex ?? region.itemBand.startRowIndex; }
function regionEnd(region: ReportSheetDefinition['repeatRegions'][number]) { return region.footerBand?.endRowIndex ?? region.groupFooterBand?.endRowIndex ?? region.itemBand.endRowIndex; }
function bandHeight(startRowIndex: number, endRowIndex: number) { return endRowIndex - startRowIndex + 1; }
