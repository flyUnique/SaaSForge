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

// The prototype evaluates local values and references only. It never runs user code or SQL.
export function previewWorkbook(
  definition: ReportDefinitionPayload,
  parameters: Record<string, ReportScalar> = {}
): ReportPreviewResult {
  const cells = new Map(
    definition.workbook.sheets.flatMap((sheet) => sheet.cells.map((cell) => [cell.cellKey, cell] as const))
  );
  const cellValues: Record<string, ReportScalar> = Object.create(null);
  const visiting = new Set<string>();
  const empty: ReportScalar = { type: 'NULL' };
  const unsupported: ReportScalar = { type: 'ERROR', code: 'MOCK_FORMULA', message: '此公式需要服务端数据' };
  function read(key: string): ReportScalar {
    if (visiting.has(key)) return { type: 'ERROR', code: 'CYCLE', message: '循环引用' };
    if (cellValues[key]) return cellValues[key];
    const cell = cells.get(key);
    if (!cell) return empty;
    visiting.add(key);
    const result = cell.expression
      ? evaluate(cell.expression)
      : (cell.literal ?? (cell.label ? { type: 'TEXT' as const, value: cell.label } : empty));
    visiting.delete(key);
    cellValues[key] = result;
    return result;
  }
  function evaluate(expr: ReportExpression): ReportScalar {
    switch (expr.type) {
      case 'LITERAL':
        return expr.value;
      case 'PARAM_REF':
        return parameters[expr.parameterKey] ?? empty;
      case 'CELL_REF':
        return read(expr.cellKey);
      case 'BINARY': {
        const l = evaluate(expr.left);
        const r = evaluate(expr.right);
        if (l.type !== 'NUMBER' || r.type !== 'NUMBER') return unsupported;
        const a = Number(l.value),
          b = Number(r.value);
        const values: Record<string, number | boolean> = {
          ADD: a + b,
          SUBTRACT: a - b,
          MULTIPLY: a * b,
          DIVIDE: a / b,
          MODULO: a % b,
          EQUAL: a === b,
          NOT_EQUAL: a !== b,
          GREATER_THAN: a > b,
          GREATER_THAN_OR_EQUAL: a >= b,
          LESS_THAN: a < b,
          LESS_THAN_OR_EQUAL: a <= b
        };
        const value = values[expr.operator];
        if (typeof value === 'boolean') return { type: 'BOOLEAN', value };
        return Number.isFinite(value) ? { type: 'NUMBER', value } : unsupported;
      }
      case 'CONDITIONAL': {
        const condition = evaluate(expr.condition);
        return condition.type === 'BOOLEAN' ? evaluate(condition.value ? expr.whenTrue : expr.whenFalse) : unsupported;
      }
      default:
        return unsupported;
    }
  }
  const result: ReportPreviewResult = {
    cellValues,
    regionResults: {},
    slotResults: {},
    diagnostics: [],
    dependencies: [],
    datasetExecutionStamps: {}
  };
  cells.forEach((cell) => {
    const value = read(cell.cellKey);
    if (value.type === 'ERROR')
      result.diagnostics.push({
        code: value.code,
        message: value.message,
        location: cell.cellKey,
        logicalPath: [cell.cellKey]
      });
  });
  for (const slot of definition.resultSlots) {
    if (slot.type === 'SCALAR')
      result.slotResults[slot.slotKey] = { slotKey: slot.slotKey, type: 'SCALAR', value: read(slot.cellKey) };
    if (slot.type === 'TABLE' && slot.datasetKey) {
      result.slotResults[slot.slotKey] = {
        slotKey: slot.slotKey,
        type: 'TABLE',
        value: {
          columns: [
            { columnKey: 'region', valueType: 'TEXT' },
            { columnKey: 'amount', valueType: 'NUMBER' }
          ],
          rowCount: String(sales.length),
          rows: sales.map((row) => ({
            values: {
              region: { type: 'TEXT' as const, value: row.region },
              amount: { type: 'NUMBER' as const, value: row.amount }
            }
          }))
        }
      };
    }
  }
  return result;
}
