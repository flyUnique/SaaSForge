import type { ReportCellDefinition, ReportDefinitionPayload } from '../../../entities/reporting/definitionTypes';
import type { ReportExpression } from '../../../entities/reporting/formulaTypes';
import type { ReportCatalogDataset } from '../../../shared/api/reportingApi';
import { collectExpressionDependencies } from '../designer/reportDesignerModel';

type ValueType = ReportCellDefinition['valueType'];

const valueTypes: readonly ValueType[] = ['NULL', 'NUMBER', 'TEXT', 'BOOLEAN', 'DATE', 'DATETIME', 'ERROR', 'TABLE'];

/** Resolve formula types from the exact dataset version pinned in the report. */
export function inferReportExpressionValueType(
  expression: ReportExpression,
  definition: ReportDefinitionPayload,
  catalogDatasets: readonly ReportCatalogDataset[],
  sheetKey: string,
  rowIndex: number
): ValueType | undefined {
  const datasetFieldType = (datasetKey: string, fieldKey: string): ValueType | undefined => {
    const binding = definition.datasets.find((dataset) => dataset.datasetKey === datasetKey);
    const catalog = catalogDatasets.find((dataset) => dataset.datasetVersionId === binding?.datasetVersionId);
    const type = catalog?.outputFields.find((field) => field.fieldKey === fieldKey)?.valueType;
    return valueTypes.find((candidate) => candidate === type);
  };
  const infer = (node: ReportExpression): ValueType | undefined => {
    switch (node.type) {
      case 'PARAM_REF':
        return definition.parameters.find((parameter) => parameter.parameterKey === node.parameterKey)?.valueType;
      case 'DATASET_FIELD_REF':
        return datasetFieldType(node.datasetKey, node.fieldKey);
      case 'ROW_FIELD_REF': {
        const regions = definition.workbook.sheets.flatMap((sheet) => sheet.repeatRegions);
        const region = node.regionKey
          ? regions.find((candidate) => candidate.regionKey === node.regionKey)
          : definition.workbook.sheets.find((sheet) => sheet.sheetKey === sheetKey)?.repeatRegions
            .find((candidate) => rowIndex >= candidate.itemBand.startRowIndex && rowIndex <= candidate.itemBand.endRowIndex);
        return region === undefined ? undefined : datasetFieldType(region.datasetKey, node.fieldKey);
      }
      case 'AGGREGATE':
        return node.operation === 'MIN' || node.operation === 'MAX' ? infer(node.expression) : 'NUMBER';
      case 'LOOKUP':
        return datasetFieldType(node.datasetKey, node.valueField);
      case 'CONDITIONAL': {
        const trueType = infer(node.whenTrue);
        return trueType === infer(node.whenFalse) ? trueType : undefined;
      }
      default:
        return inferCellExpressionType(node, key => definition.workbook.sheets.flatMap(sheet => sheet.cells)
          .find(cell => cell.cellKey === key)?.valueType);
    }
  };
  return infer(expression);
}

export function inferCellExpressionType(
  node: ReportExpression, cellType: (key: string) => ValueType | undefined
): ValueType | undefined {
  switch (node.type) {
    case 'LITERAL':
      return node.value.type;
    case 'CELL_REF':
      return cellType(node.cellKey);
    case 'UNARY':
      return node.operator === 'NOT' ? 'BOOLEAN' : 'NUMBER';
    case 'BINARY':
      return ['EQUAL', 'NOT_EQUAL', 'GREATER_THAN', 'GREATER_THAN_OR_EQUAL', 'LESS_THAN', 'LESS_THAN_OR_EQUAL', 'AND', 'OR']
        .includes(node.operator) ? 'BOOLEAN' : 'NUMBER';
    case 'FUNCTION_CALL': {
      // Only infer declared built-in return types. Argument and scope validation stays with the compiler.
      const key = node.functionKey.toUpperCase();
      if (key === 'IF' && node.arguments[1]) return inferCellExpressionType(node.arguments[1], cellType);
      if (key === 'COALESCE' || key === 'NULLIF') {
        for (const argument of node.arguments) {
          const type = inferCellExpressionType(argument, cellType);
          if (type !== 'NULL') return type;
        }
        return 'NULL';
      }
      return fixedFunctionTypes.get(key);
    }
    default:
      return undefined;
  }
}

const fixedFunctionTypes = new Map<string, ValueType>();
for (const key of [
  'ABS', 'ROUND', 'ROUND_EVEN', 'CEILING', 'FLOOR', 'POWER', 'SQRT', 'MOD', 'DIVIDE', 'MIN', 'MAX',
  'LENGTH', 'YEAR', 'MONTH', 'DAY', 'DATE_DIFF', 'SUM', 'COUNT', 'COUNT_DISTINCT', 'AVG'
]) fixedFunctionTypes.set(key, 'NUMBER');
for (const key of ['CONCAT', 'TRIM', 'UPPER', 'LOWER', 'LEFT', 'RIGHT', 'SUBSTRING', 'REPLACE', 'DATE_FORMAT']) {
  fixedFunctionTypes.set(key, 'TEXT');
}
for (const key of ['AND', 'OR', 'NOT', 'IS_NULL', 'IS_ERROR']) fixedFunctionTypes.set(key, 'BOOLEAN');
for (const key of ['DATE', 'ADD_DAYS', 'TODAY']) fixedFunctionTypes.set(key, 'DATE');
fixedFunctionTypes.set('NOW', 'DATETIME');

/** Resolve in dependency order without recursing through long pasted reference chains. */
export function inferPastedFormulaTypes(
  formulas: ReadonlyMap<string, ReportExpression>, currentType: (key: string) => ValueType | undefined
) {
  const pending = new Map<string, number>();
  const dependents = new Map<string, string[]>();
  const ready: string[] = [];
  for (const [key, expression] of formulas) {
    let count = 0;
    for (const dependency of collectExpressionDependencies(expression)) {
      if (dependency.type !== 'CELL' || !formulas.has(dependency.cellKey)) continue;
      const targets = dependents.get(dependency.cellKey) ?? [];
      targets.push(key);
      dependents.set(dependency.cellKey, targets);
      count += 1;
    }
    if (count) pending.set(key, count);
    else ready.push(key);
  }
  const types = new Map<string, ValueType>();
  for (const key of ready) {
    const type = inferCellExpressionType(formulas.get(key)!, ref => formulas.has(ref) ? types.get(ref) : currentType(ref));
    if (type) types.set(key, type);
    for (const target of dependents.get(key) ?? []) {
      const count = pending.get(target)! - 1;
      pending.set(target, count);
      if (!count) ready.push(target);
    }
  }
  // Cycles have no inferred type. Preserve the expressions for the compiler's cycle diagnostics.
  return types;
}
