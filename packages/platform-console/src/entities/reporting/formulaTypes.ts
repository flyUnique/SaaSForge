export type ReportScalar =
  | { type: 'NULL' }
  | { type: 'NUMBER'; value: number | string }
  | { type: 'TEXT'; value: string }
  | { type: 'BOOLEAN'; value: boolean }
  | { type: 'DATE'; value: string }
  | { type: 'DATETIME'; value: string }
  | { type: 'ERROR'; code: string; message: string };

export type ReportExpression =
  | { type: 'LITERAL'; value: ReportScalar }
  | { type: 'PARAM_REF'; parameterKey: string }
  | { type: 'CELL_REF'; cellKey: string }
  | { type: 'ROW_FIELD_REF'; regionKey: string; fieldKey: string }
  | { type: 'DATASET_FIELD_REF'; datasetKey: string; fieldKey: string }
  | { type: 'METRIC_REF'; metricId?: string | number | null; metricVersionId?: string | number | null }
  | { type: 'UNARY'; operator: 'NEGATE' | 'NOT'; operand: ReportExpression }
  | {
    type: 'BINARY';
    operator:
      | 'ADD'
      | 'SUBTRACT'
      | 'MULTIPLY'
      | 'DIVIDE'
      | 'MODULO'
      | 'EQUAL'
      | 'NOT_EQUAL'
      | 'GREATER_THAN'
      | 'GREATER_THAN_OR_EQUAL'
      | 'LESS_THAN'
      | 'LESS_THAN_OR_EQUAL'
      | 'AND'
      | 'OR';
    left: ReportExpression;
    right: ReportExpression;
  }
  | { type: 'FUNCTION_CALL'; functionKey: string; arguments: ReportExpression[] }
  | { type: 'CONDITIONAL'; condition: ReportExpression; whenTrue: ReportExpression; whenFalse: ReportExpression }
  | {
    type: 'AGGREGATE';
    operation: 'SUM' | 'COUNT' | 'COUNT_DISTINCT' | 'AVG' | 'MIN' | 'MAX';
    scope: 'CURRENT_GROUP' | 'CURRENT_REGION' | 'DATASET';
    expression: ReportExpression;
  }
  | {
    type: 'LOOKUP';
    datasetKey: string;
    keyField: string;
    valueField: string;
    key: ReportExpression;
    defaultValue?: ReportExpression | null;
  }
  | { type: 'NODE_REF'; nodeKey: string }
  | { type: 'INDEXED_LOOKUP'; indexKey: string; key: ReportExpression; defaultValue?: ReportExpression | null };
