import type {
  ReportDefinitionPayload,
  ReportCellDefinition
} from '../../../packages/platform-console/src/entities/reporting/definitionTypes';
import type {
  ReportExpression,
  ReportScalar
} from '../../../packages/platform-console/src/entities/reporting/formulaTypes';
import type { ReportPreviewResult } from '../../../packages/platform-console/src/entities/reporting/executionTypes';
import { createEmptyReportDefinition } from '../../../packages/platform-console/src/features/reporting/resource-center/ReportCreateModal';
import { sales } from './biFixtures';
import { collectExpressionDependencies } from '../../../packages/platform-console/src/features/reporting/designer/reportDesignerModel';
import type {
  ReportTableView,
  ReportRepeatRegionView
} from '../../../packages/platform-console/src/entities/reporting/snapshotTypes';
import { loadReportTables, type ReportDataset } from './reportDataset';
import { MockFailure } from './runtime';
import { aggregate, applyFunction, binary, compareValues, empty, formulaError, scalarKey } from './reportFormula';

export function sampleWorkbook(name: string) {
  const definition = createEmptyReportDefinition(name);
  const sheet = definition.workbook.sheets[0];
  sheet.title = '地区汇总';
  sheet.columnWidths = { 0: 180, 1: 150, 2: 150, 3: 150 };
  const values = [
    [name, '日期', '销售金额', '订单量'],
    ...sales.map((row) => [row.region, row.day, row.amount, Number(row.quantity)])
  ];
  sheet.cells = values.flatMap((row, rowIndex) =>
    row.map(
      (value, columnIndex): ReportCellDefinition => ({
        cellKey: 'r' + rowIndex + 'c' + columnIndex,
        kind: 'VALUE',
        valueType: typeof value === 'string' ? 'TEXT' : 'NUMBER',
        literal: typeof value === 'string' ? { type: 'TEXT', value } : { type: 'NUMBER', value },
        position: { sheetKey: sheet.sheetKey, rowIndex, columnIndex },
        style: {
          bold: rowIndex === 0,
          italic: false,
          horizontalAlignment: columnIndex < 2 ? 'LEFT' : 'RIGHT',
          verticalAlignment: 'TOP',
          border: 'NONE',
          fill: rowIndex === 0 ? 'BLUE' : 'NONE',
          visible: true
        }
      })
    )
  );
  return definition;
}

type Values = Record<string, ReportScalar>;
type TableRow = ReportTableView['rows'][number];
type RowContext = { values: Values; region?: string; all?: TableRow[]; group?: TableRow[] };

// Resolve the saved model locally for the designer, viewer, snapshot and exports.
export function previewWorkbook(
  definition: ReportDefinitionPayload,
  parameters: Values,
  sources: ReportDataset[],
  validating = false
): ReportPreviewResult {
  const cells = new Map(
    definition.workbook.sheets.flatMap((sheet) => sheet.cells.map((cell) => [cell.cellKey, cell] as const))
  );
  const result: ReportPreviewResult = {
    cellValues: Object.create(null),
    regionResults: Object.create(null),
    slotResults: Object.create(null),
    diagnostics: [],
    dependencies: [],
    datasetExecutionStamps: Object.create(null)
  };
  const visiting = new Set<string>();
  const inputs = new Map(
    definition.parameters.map((p) => [p.parameterKey, parameters[p.parameterKey] ?? p.defaultValue ?? empty])
  );
  const tables = loadReportTables(definition, sources, (expr) => evaluate(expr), result, validating);

  function read(key: string, row?: RowContext): ReportScalar {
    if (visiting.has(key)) return formulaError('单元格存在循环引用', 'REPORT_FORMULA_CYCLE');
    if (!row && result.cellValues[key]) return result.cellValues[key];
    const cell = cells.get(key);
    if (!cell) return formulaError('找不到引用的单元格 ' + key, 'REPORT_UNKNOWN_CELL');
    visiting.add(key);
    const value: ReportScalar = cell.expression
      ? evaluate(cell.expression, row)
      : (cell.literal ?? (cell.label ? { type: 'TEXT', value: cell.label } : empty));
    visiting.delete(key);
    if (!row) result.cellValues[key] = value;
    if (value.type === 'ERROR')
      result.diagnostics.push({ code: value.code, message: value.message, location: key, logicalPath: [key] });
    return value;
  }
  function evaluate(expr: ReportExpression, row?: RowContext): ReportScalar {
    const compute = (child: ReportExpression) => evaluate(child, row);
    switch (expr.type) {
      case 'LITERAL':
        return expr.value;
      case 'PARAM_REF':
        return (
          inputs.get(expr.parameterKey) ??
          formulaError('找不到报表参数 ' + expr.parameterKey, 'REPORT_UNKNOWN_PARAMETER')
        );
      case 'CELL_REF':
        return read(expr.cellKey, row);
      case 'BINARY':
        return binary(expr.operator, compute(expr.left), compute(expr.right));
      case 'UNARY':
        return expr.operator === 'NEGATE'
          ? binary('SUBTRACT', { type: 'NUMBER', value: 0 }, compute(expr.operand))
          : applyFunction('NOT', [compute(expr.operand)]);
      case 'CONDITIONAL':
        return applyFunction('IF', [compute(expr.condition), compute(expr.whenTrue), compute(expr.whenFalse)]);
      case 'FUNCTION_CALL':
        return applyFunction(expr.functionKey, expr.arguments.map(compute), definition);
      case 'ROW_FIELD_REF':
      case 'DATASET_FIELD_REF':
        if (row) return row.values[expr.fieldKey] ?? empty;
        return formulaError('字段引用需要重复区域或汇总范围', 'REPORT_FUNCTION_SCOPE');
      case 'AGGREGATE': {
        const field = collectExpressionDependencies(expr.expression).find((dep) => dep.type === 'DATASET_FIELD');
        const rows =
          expr.scope === 'DATASET'
            ? field?.type === 'DATASET_FIELD'
              ? tables.get(field.datasetKey)?.rows
              : undefined
            : expr.scope === 'CURRENT_GROUP'
              ? row?.group
              : row?.all;
        if (!rows) return formulaError('请检查汇总的数据集和适用范围', 'REPORT_FUNCTION_SCOPE');
        return aggregate(
          expr.operation,
          rows.map((item) => evaluate(expr.expression, item))
        );
      }
      case 'LOOKUP': {
        const binding = definition.datasets.find((item) => item.datasetKey === expr.datasetKey);
        if (!binding?.uniqueLookupFields.includes(expr.keyField))
          return formulaError('请选择唯一查找字段 ' + expr.keyField, 'REPORT_LOOKUP_KEY');
        const key = compute(expr.key);
        if (key.type === 'ERROR') return key;
        const hit = tables
          .get(expr.datasetKey)
          ?.rows.find((item) => compareValues(key, item.values[expr.keyField]) === 0);
        const match = hit?.values[expr.valueField];
        return match && match.type !== 'NULL' ? match : expr.defaultValue ? compute(expr.defaultValue) : empty;
      }
      default:
        return formulaError('无法解析当前工作簿的引用 ' + expr.type, 'REPORT_FUNCTION_SCOPE');
    }
  }

  for (const sheet of definition.workbook.sheets) {
    const repeated = new Set<string>();
    for (const region of sheet.repeatRegions) {
      const { regionKey, datasetKey, itemBand, groupByField, rowKeyField } = region;
      const template = sheet.cells.filter(
        ({ position: p }) =>
          p.rowIndex >= itemBand.startRowIndex &&
          p.rowIndex <= itemBand.endRowIndex &&
          (!region.layout ||
            (p.columnIndex >= region.layout.startColumnIndex && p.columnIndex <= region.layout.endColumnIndex))
      );
      template.forEach((cell) => repeated.add(cell.cellKey));
      const rows = tables.get(datasetKey)?.rows;
      if (!rows) {
        result.diagnostics.push({
          code: 'REPORT_REPEAT_DATASET',
          message: '请为重复区域绑定数据集',
          location: regionKey,
          logicalPath: [regionKey]
        });
        continue;
      }
      if (result.diagnostics.some((issue) => issue.location === regionKey)) continue;
      const view: ReportRepeatRegionView = { regionKey, rows: [], groups: [], regionAggregates: {} };
      const all = rows.filter((item) => {
        if (!region.rowFilter) return true;
        const keep = evaluate(region.rowFilter, item);
        return keep.type === 'BOOLEAN' && keep.value;
      });
      if (all.length > region.maximumRows) throw new MockFailure('重复区域 ' + regionKey + ' 超过最大行数');
      const keys = new Set<string>();
      const groups = new Map<string, ReportRepeatRegionView['groups'][number]>();
      all.forEach(({ values }, rowIndex) => {
        const rowKey = rowKeyField ? values[rowKeyField] : empty;
        if (rowKeyField && keys.has(scalarKey(rowKey)))
          throw new MockFailure('重复区域 ' + regionKey + ' 的行键不唯一');
        keys.add(scalarKey(rowKey));
        const groupValue = groupByField ? values[groupByField] : null;
        const group = groupValue
          ? all.filter((other) => compareValues(groupValue, other.values[groupByField!]) === 0)
          : all;
        const ctx = { values, all, group, region: regionKey };
        const calculatedCells = Object.fromEntries(template.map((cell) => [cell.cellKey, read(cell.cellKey, ctx)]));
        const output = { rowIndex, rowKey, sourceValues: values, calculatedCells, groupValue };
        view.rows.push(output);
        if (groupValue) {
          const key = scalarKey(groupValue);
          if (!groups.has(key)) groups.set(key, { groupValue, rows: [], aggregates: {} });
          groups.get(key)!.rows.push(output);
        }
      });
      view.groups = Array.from(groups.values(), (group) => ({ ...group, rowCount: String(group.rows.length) }));
      view.rowCount = String(view.rows.length);
      result.regionResults[regionKey] = view;
    }
    for (const cell of sheet.cells) if (!repeated.has(cell.cellKey)) read(cell.cellKey);
  }
  fillSlots(definition, tables, result);
  return result;
}

function fillSlots(
  definition: ReportDefinitionPayload,
  tables: Map<string, ReportTableView>,
  result: ReportPreviewResult
) {
  const slots = new Map(definition.resultSlots.map((slot) => [slot.slotKey, slot]));
  const resolving = new Set<string>();
  function resolve(slotKey: string) {
    const slot = slots.get(slotKey);
    if (!slot || resolving.has(slotKey) || result.slotResults[slotKey]) return;
    resolving.add(slotKey);
    if (slot.type === 'SCALAR')
      result.slotResults[slotKey] = { slotKey, type: 'SCALAR', value: result.cellValues[slot.cellKey] ?? empty };
    if (slot.type === 'TABLE') {
      if (slot.sourceSlotKey) resolve(slot.sourceSlotKey);
      const previous = slot.sourceSlotKey && result.slotResults[slot.sourceSlotKey];
      const value = slot.datasetKey
        ? tables.get(slot.datasetKey)
        : slot.regionKey
          ? result.regionResults[slot.regionKey]
          : previous && previous.type === 'TABLE'
            ? previous.value
            : undefined;
      if (value) result.slotResults[slotKey] = { slotKey, type: 'TABLE', value };
    }
    if (slot.type === 'CHART') {
      const { chartSpec } = slot;
      resolve(chartSpec.tableSlotKey);
      const table = result.slotResults[chartSpec.tableSlotKey];
      if (table?.type === 'TABLE')
        result.slotResults[slotKey] = { slotKey, type: 'CHART', value: { chartSpec, tableValue: table.value } };
    }
    if (slot.type === 'CELL_RANGE') {
      const { startCellKey, endCellKey } = slot;
      const cells = definition.workbook.sheets.flatMap((sheet) => sheet.cells);
      const start = cells.find((c) => c.cellKey === startCellKey)?.position;
      const end = cells.find((c) => c.cellKey === endCellKey)?.position;
      if (start && end) {
        const selected = cells.filter(
          ({ position: p }) =>
            p.sheetKey === start.sheetKey &&
            p.rowIndex >= start.rowIndex &&
            p.rowIndex <= end.rowIndex &&
            p.columnIndex >= start.columnIndex &&
            p.columnIndex <= end.columnIndex
        );
        const values = Object.fromEntries(selected.map((c) => [c.cellKey, result.cellValues[c.cellKey] ?? empty]));
        result.slotResults[slotKey] = { slotKey, type: 'CELL_RANGE', value: { startCellKey, endCellKey, values } };
      }
    }
    resolving.delete(slotKey);
    if (!result.slotResults[slotKey])
      result.diagnostics.push({
        code: 'REPORT_SLOT_SOURCE_NOT_FOUND',
        message: '请检查结果槽位的来源',
        location: 'resultSlots/' + slotKey,
        logicalPath: ['resultSlots', slotKey]
      });
  }
  slots.forEach((slot) => resolve(slot.slotKey));
}
