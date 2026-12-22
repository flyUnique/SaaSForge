import type {
  ReportDefinitionPayload,
  ReportResultSlotDefinition,
  ReportWorkbookDocument
} from '../../../../entities/reporting/definitionTypes';
import type { ReportCatalogDataset } from '../../../../shared/api/reportingApi';
import type { ReportResourceDiagnostic } from './reportResourceModel';

export const resultSlotLabels: Record<ReportResultSlotDefinition['type'], string> = {
  SCALAR: '标量', TABLE: '表格', CELL_RANGE: '单元格范围', CHART: '图表'
};

export type ResultSlotOption = { value: string; label: string };

export type ResultSlotSourceOptions = {
  cells: ResultSlotOption[];
  datasets: ResultSlotOption[];
  regions: ResultSlotOption[];
  tableSlots: ResultSlotOption[];
};

export function resultSlotSourceOptions(
  definition: ReportDefinitionPayload,
  _catalogDatasets: readonly ReportCatalogDataset[],
  editingSlotKey?: string
): ResultSlotSourceOptions {
  return {
    cells: definition.workbook.sheets.flatMap((sheet) => sheet.cells.map((cell) => option(cell.cellKey))),
    datasets: definition.datasets.map((dataset) => option(dataset.datasetKey)),
    regions: definition.workbook.sheets.flatMap((sheet) => sheet.repeatRegions.map((region) => option(region.regionKey))),
    tableSlots: definition.resultSlots
      .filter((slot): slot is Extract<ReportResultSlotDefinition, { type: 'TABLE' }> => slot.type === 'TABLE' && slot.slotKey !== editingSlotKey)
      .map((slot) => option(slot.slotKey))
  };
}

export function resultSlotColumnKeys(
  definition: ReportDefinitionPayload,
  catalogs: readonly ReportCatalogDataset[],
  tableSlotKey: string
): string[] {
  const resolving = new Set<string>();

  function resolve(slotKey: string): string[] {
    if (resolving.has(slotKey)) return [];
    const slot = definition.resultSlots.find((candidate) => candidate.slotKey === slotKey);
    if (slot === undefined || slot.type !== 'TABLE') return [];
    resolving.add(slotKey);
    try {
      if (typeof slot.datasetKey === 'string') return datasetColumns(definition, catalogs, slot.datasetKey);
      if (typeof slot.regionKey === 'string') return regionColumns(definition, catalogs, slot.regionKey);
      return typeof slot.sourceSlotKey === 'string' ? resolve(slot.sourceSlotKey) : [];
    } finally {
      resolving.delete(slotKey);
    }
  }

  return unique(resolve(tableSlotKey));
}

export function resultSlotRangeEndOptions(
  definition: ReportDefinitionPayload,
  startCellKey: string | undefined
): ResultSlotOption[] {
  if (startCellKey === undefined) return [];
  const startSheet = definition.workbook.sheets.find((sheet) =>
    sheet.cells.some((cell) => cell.cellKey === startCellKey)
  );
  return startSheet?.cells.map((cell) => option(cell.cellKey)) ?? [];
}

export function validateResultSlotGraph(
  resultSlots: readonly ReportResultSlotDefinition[],
  definitionOrWorkbook?: ReportDefinitionPayload | ReportWorkbookDocument,
  catalogs: readonly ReportCatalogDataset[] = []
): ReportResourceDiagnostic[] {
  const definition = definitionOrWorkbook !== undefined && 'workbook' in definitionOrWorkbook
    ? definitionOrWorkbook
    : undefined;
  const workbook = definitionOrWorkbook === undefined
    ? undefined
    : 'workbook' in definitionOrWorkbook ? definitionOrWorkbook.workbook : definitionOrWorkbook;
  const datasetKeys = definitionOrWorkbook !== undefined && 'datasets' in definitionOrWorkbook
    ? new Set(definitionOrWorkbook.datasets.map((dataset) => dataset.datasetKey))
    : new Set<string>();
  const cellSheets = new Map(workbook?.sheets.flatMap((sheet) =>
    sheet.cells.map((cell) => [cell.cellKey, sheet.sheetKey] as const)
  ) ?? []);
  const cells = new Set(cellSheets.keys());
  const regions = new Set(workbook?.sheets.flatMap((sheet) => sheet.repeatRegions.map((region) => region.regionKey)) ?? []);
  const byKey = new Map(resultSlots.map((slot) => [slot.slotKey, slot]));
  const diagnostics: ReportResourceDiagnostic[] = [];
  const add = (code: string, location: string, message: string) => {
    if (!diagnostics.some((diagnostic) => diagnostic.code === code && diagnostic.location === location)) {
      diagnostics.push({ severity: 'ERROR', code, location, message });
    }
  };

  resultSlots.forEach((slot) => {
    const base = `resultSlots/${slot.slotKey}`;
    if (slot.type === 'SCALAR' && !cells.has(slot.cellKey)) {
      add('REPORT_SLOT_CELL_NOT_FOUND', `${base}/cellKey`, `单元格 ${slot.cellKey} 不存在`);
    }
    if (slot.type === 'CELL_RANGE') {
      if (!cells.has(slot.startCellKey)) add('REPORT_SLOT_CELL_NOT_FOUND', `${base}/startCellKey`, `单元格 ${slot.startCellKey} 不存在`);
      if (!cells.has(slot.endCellKey)) add('REPORT_SLOT_CELL_NOT_FOUND', `${base}/endCellKey`, `单元格 ${slot.endCellKey} 不存在`);
      const startSheetKey = cellSheets.get(slot.startCellKey);
      const endSheetKey = cellSheets.get(slot.endCellKey);
      if (startSheetKey !== undefined && endSheetKey !== undefined && startSheetKey !== endSheetKey) {
        add('REPORT_SLOT_RANGE_SHEET', `${base}/endCellKey`, '单元格范围的起止单元格必须位于同一工作表');
      }
    }
    if (slot.type === 'TABLE') {
      if (typeof slot.datasetKey === 'string' && !datasetKeys.has(slot.datasetKey)) {
        add('REPORT_SLOT_DATASET_NOT_FOUND', `${base}/datasetKey`, `数据集 ${slot.datasetKey} 不存在`);
      }
      if (typeof slot.regionKey === 'string' && !regions.has(slot.regionKey)) {
        add('REPORT_SLOT_REGION_NOT_FOUND', `${base}/regionKey`, `重复区域 ${slot.regionKey} 不存在`);
      }
      if (typeof slot.sourceSlotKey === 'string') {
        const source = byKey.get(slot.sourceSlotKey);
        if (source === undefined || source.type !== 'TABLE') {
          add('REPORT_SLOT_SOURCE_NOT_FOUND', `${base}/sourceSlotKey`, `表格 Slot 来源 ${slot.sourceSlotKey} 不存在或类型不兼容`);
        }
      }
    }
    if (slot.type === 'CHART') {
      const source = byKey.get(slot.chartSpec.tableSlotKey);
      if (source === undefined || source.type !== 'TABLE') {
        add('REPORT_SLOT_CHART_TABLE_NOT_FOUND', `${base}/chartSpec/tableSlotKey`, `图表表格 Slot ${slot.chartSpec.tableSlotKey} 不存在或类型不兼容`);
      }
      if (slot.chartSpec.dimensionColumnKey.trim() === '') {
        add('REPORT_SLOT_CHART_DIMENSION_REQUIRED', `${base}/chartSpec/dimensionColumnKey`, '图表必须选择一个维度列');
      }
      if (slot.chartSpec.measureColumnKeys.length === 0) {
        add('REPORT_SLOT_CHART_MEASURE_REQUIRED', `${base}/chartSpec/measureColumnKeys`, '图表至少需要一个度量列');
      }
      if (definition !== undefined && source?.type === 'TABLE') {
        const columns = new Set(resultSlotColumnKeys(definition, catalogs, slot.chartSpec.tableSlotKey));
        if (slot.chartSpec.dimensionColumnKey.trim() !== '' && !columns.has(slot.chartSpec.dimensionColumnKey)) {
          add(
            'REPORT_SLOT_CHART_DIMENSION_NOT_FOUND',
            `${base}/chartSpec/dimensionColumnKey`,
            `图表维度列 ${slot.chartSpec.dimensionColumnKey} 不在表格 Slot ${slot.chartSpec.tableSlotKey} 中`
          );
        }
        slot.chartSpec.measureColumnKeys.forEach((columnKey) => {
          if (!columns.has(columnKey)) {
            add(
              'REPORT_SLOT_CHART_MEASURE_NOT_FOUND',
              `${base}/chartSpec/measureColumnKeys/${columnKey}`,
              `图表度量列 ${columnKey} 不在表格 Slot ${slot.chartSpec.tableSlotKey} 中`
            );
          }
        });
      }
    }
  });

  const visited = new Set<string>();
  const visiting = new Set<string>();
  const path: string[] = [];
  function visit(slotKey: string): void {
    if (visiting.has(slotKey)) {
      const cycleStart = path.indexOf(slotKey);
      path.slice(cycleStart).forEach((cycleSlotKey) => {
        const slot = byKey.get(cycleSlotKey);
        if (slot?.type === 'TABLE' && typeof slot.sourceSlotKey === 'string') {
          add('REPORT_SLOT_REFERENCE_CYCLE', `resultSlots/${cycleSlotKey}/sourceSlotKey`, `TABLE Slot ${cycleSlotKey} 存在循环引用`);
        }
      });
      return;
    }
    if (visited.has(slotKey)) return;
    const slot = byKey.get(slotKey);
    if (slot === undefined || slot.type !== 'TABLE' || typeof slot.sourceSlotKey !== 'string') {
      visited.add(slotKey);
      return;
    }
    visiting.add(slotKey);
    path.push(slotKey);
    visit(slot.sourceSlotKey);
    path.pop();
    visiting.delete(slotKey);
    visited.add(slotKey);
  }
  resultSlots.filter((slot) => slot.type === 'TABLE').forEach((slot) => visit(slot.slotKey));
  return diagnostics;
}

function datasetColumns(
  definition: ReportDefinitionPayload,
  catalogs: readonly ReportCatalogDataset[],
  datasetKey: string
): string[] {
  const binding = definition.datasets.find((dataset) => dataset.datasetKey === datasetKey);
  if (binding === undefined) return [];
  const catalog = catalogs.find((candidate) => candidate.datasetVersionId === binding.datasetVersionId);
  if (catalog === undefined) return [];
  return binding.selectedFields.length > 0
    ? [...binding.selectedFields]
    : catalog.outputFields.map((field) => field.fieldKey);
}

function regionColumns(
  definition: ReportDefinitionPayload,
  catalogs: readonly ReportCatalogDataset[],
  regionKey: string
): string[] {
  for (const sheet of definition.workbook.sheets) {
    const region = sheet.repeatRegions.find((candidate) => candidate.regionKey === regionKey);
    if (region === undefined) continue;
    return unique([
      ...datasetColumns(definition, catalogs, region.datasetKey),
      ...sheet.cells
        .filter((cell) => cell.position.rowIndex >= region.itemBand.startRowIndex && cell.position.rowIndex <= region.itemBand.endRowIndex)
        .map((cell) => cell.cellKey)
    ]);
  }
  return [];
}

function option(value: string): ResultSlotOption {
  return { value, label: value };
}

function unique(values: readonly string[]): string[] {
  return [...new Set(values)];
}
