import type { ReportExpression, ReportScalar } from '../../../entities/reporting/formulaTypes';
import { a1ToExpression, expressionToA1, type ReportCellAddressIndex } from './a1Projection';

export type ReportExpressionDisplay = {
  text: string;
  a1Formula: string | null;
  editableAsA1: boolean;
};

export type ReportExpressionTextParseContext = {
  addressIndex: ReportCellAddressIndex;
  datasetKeys: readonly string[];
  regionKeys: readonly string[];
};

const binaryOperators = {
  ADD: '+',
  SUBTRACT: '-',
  MULTIPLY: '*',
  DIVIDE: '/',
  MODULO: '%',
  EQUAL: '=',
  NOT_EQUAL: '<>',
  GREATER_THAN: '>',
  GREATER_THAN_OR_EQUAL: '>=',
  LESS_THAN: '<',
  LESS_THAN_OR_EQUAL: '<=',
  AND: 'AND',
  OR: 'OR'
} as const;

export function reportExpressionDisplay(
  expression: ReportExpression,
  index: ReportCellAddressIndex
): ReportExpressionDisplay {
  try {
    const a1Formula = `=${expressionToA1(expression, index)}`;
    return { text: a1Formula, a1Formula, editableAsA1: true };
  } catch {
    return { text: semanticExpressionText(expression, index), a1Formula: null, editableAsA1: false };
  }
}

function semanticExpressionText(
  expression: ReportExpression,
  index: ReportCellAddressIndex,
  parentPrecedence = 0
): string {
  switch (expression.type) {
    case 'LITERAL':
      return scalarLiteralText(expression.value);
    case 'PARAM_REF':
      return `PARAM(${expression.parameterKey})`;
    case 'CELL_REF':
      return index.cellKeyToAddress[expression.cellKey] ?? expression.cellKey;
    case 'DATASET_FIELD_REF':
      return `${expression.datasetKey}.${expression.fieldKey}`;
    case 'METRIC_REF':
      return `METRIC(${expression.metricId ?? expression.metricVersionId})`;
    case 'UNARY':
      return expression.operator === 'NEGATE'
        ? `-${semanticExpressionText(expression.operand, index, 4)}`
        : `NOT(${semanticExpressionText(expression.operand, index)})`;
    case 'ROW_FIELD_REF':
      return `${expression.regionKey}.${expression.fieldKey}`;
    case 'BINARY': {
      const precedence = binaryPrecedence(expression.operator);
      const left = semanticExpressionText(expression.left, index, precedence);
      const rightPrecedence = expression.operator === 'SUBTRACT' || expression.operator === 'DIVIDE'
        ? precedence + 1
        : precedence;
      const right = semanticExpressionText(expression.right, index, rightPrecedence);
      const value = `${left}${binaryOperators[expression.operator]}${right}`;
      return precedence < parentPrecedence ? `(${value})` : value;
    }
    case 'FUNCTION_CALL':
      return `${expression.functionKey}(${expression.arguments
        .map((argument) => semanticExpressionText(argument, index))
        .join(', ')})`;
    case 'CONDITIONAL':
      return `IF(${semanticExpressionText(expression.condition, index)}, ${semanticExpressionText(expression.whenTrue, index)}, ${semanticExpressionText(expression.whenFalse, index)})`;
    case 'AGGREGATE':
      return `${expression.operation}(${expression.scope}:${semanticExpressionText(expression.expression, index)})`;
    case 'LOOKUP': {
      const fallback = expression.defaultValue === null || expression.defaultValue === undefined
        ? ''
        : `, ${semanticExpressionText(expression.defaultValue, index)}`;
      return `LOOKUP(${expression.datasetKey}.${expression.keyField}->${expression.valueField}, ${semanticExpressionText(expression.key, index)}${fallback})`;
    }
    case 'NODE_REF':
      return `NODE(${expression.nodeKey})`;
    case 'INDEXED_LOOKUP': {
      const fallback = expression.defaultValue === null || expression.defaultValue === undefined
        ? ''
        : `, ${semanticExpressionText(expression.defaultValue, index)}`;
      return `LOOKUP_INDEX(${expression.indexKey}, ${semanticExpressionText(expression.key, index)}${fallback})`;
    }
  }
}

function scalarLiteralText(value: ReportScalar): string {
  switch (value.type) {
    case 'NULL':
      return 'NULL';
    case 'NUMBER':
      return String(value.value);
    case 'TEXT':
      return JSON.stringify(value.value);
    case 'BOOLEAN':
      return value.value ? 'TRUE' : 'FALSE';
    case 'DATE':
      return `DATE(${value.value})`;
    case 'DATETIME':
      return `DATETIME(${value.value})`;
    case 'ERROR':
      return `ERROR(${value.code})`;
  }
}

function binaryPrecedence(operator: Extract<ReportExpression, { type: 'BINARY' }>['operator']): number {
  if (operator === 'OR') return 0;
  if (operator === 'AND') return 1;
  if (operator === 'EQUAL'
    || operator === 'NOT_EQUAL'
    || operator === 'GREATER_THAN'
    || operator === 'GREATER_THAN_OR_EQUAL'
    || operator === 'LESS_THAN'
    || operator === 'LESS_THAN_OR_EQUAL') return 2;
  if (operator === 'MULTIPLY' || operator === 'DIVIDE' || operator === 'MODULO') return 4;
  return 3;
}

export function parseReportExpressionText(
  text: string,
  context: ReportExpressionTextParseContext
): ReportExpression {
  const trimmed = text.trim();
  if (trimmed.startsWith('=')) {
    return a1ToExpression(trimmed, context.addressIndex);
  }
  return new SemanticExpressionParser(trimmed, context).parse();
}

class SemanticExpressionParser {
  private position = 0;
  private readonly datasetKeys: ReadonlySet<string>;
  private readonly regionKeys: ReadonlySet<string>;

  constructor(
    private readonly text: string,
    private readonly context: ReportExpressionTextParseContext
  ) {
    this.datasetKeys = new Set(context.datasetKeys);
    this.regionKeys = new Set(context.regionKeys);
  }

  parse(): ReportExpression {
    const expression = this.parseExpression(0);
    this.skipWhitespace();
    if (!this.isEnd()) {
      throw new Error(`Unexpected token near ${this.text.slice(this.position)}`);
    }
    return expression;
  }

  private parseExpression(minPrecedence: number): ReportExpression {
    let left = this.parseUnary();
    for (;;) {
      this.skipWhitespace();
      const operator = this.readBinaryOperator();
      if (operator === undefined || operator.precedence < minPrecedence) {
        return left;
      }
      this.position += operator.text.length;
      const right = this.parseExpression(operator.precedence + 1);
      left = { type: 'BINARY', operator: operator.operator, left, right };
    }
  }

  private parseUnary(): ReportExpression {
    this.skipWhitespace();
    if (this.peek('-')) {
      this.position += 1;
      return { type: 'UNARY', operator: 'NEGATE', operand: this.parseExpression(4) };
    }
    return this.parsePrimary();
  }

  private parsePrimary(): ReportExpression {
    this.skipWhitespace();
    if (this.peek('(')) {
      this.position += 1;
      const expression = this.parseExpression(0);
      this.expect(')');
      return expression;
    }
    if (this.peek('"')) {
      return { type: 'LITERAL', value: { type: 'TEXT', value: this.readStringLiteral() } };
    }
    const number = this.readNumber();
    if (number !== undefined) {
      return { type: 'LITERAL', value: { type: 'NUMBER', value: number } };
    }
    const cellReference = this.readCellReference();
    if (cellReference !== undefined) {
      return cellReference;
    }
    const identifier = this.readIdentifier();
    if (identifier === undefined) {
      throw new Error(`Expected expression near ${this.text.slice(this.position)}`);
    }
    if (identifier === 'TRUE') {
      return { type: 'LITERAL', value: { type: 'BOOLEAN', value: true } };
    }
    if (identifier === 'FALSE') {
      return { type: 'LITERAL', value: { type: 'BOOLEAN', value: false } };
    }
    if (identifier === 'NULL') {
      return { type: 'LITERAL', value: { type: 'NULL' } };
    }
    if (this.peek('.')) {
      this.position += 1;
      return this.fieldReference(identifier, this.requireIdentifier('field key'));
    }
    if (!this.peek('(')) {
      throw new Error(`Unexpected identifier ${identifier}`);
    }
    return this.functionLikeExpression(identifier);
  }

  private functionLikeExpression(functionKey: string): ReportExpression {
    if (functionKey === 'PARAM') {
      return { type: 'PARAM_REF', parameterKey: this.readSingleKeyArgument(functionKey) };
    }
    if (functionKey === 'METRIC') {
      return { type: 'METRIC_REF', metricId: this.readSingleKeyArgument(functionKey), metricVersionId: null };
    }
    if (functionKey === 'NODE') {
      return { type: 'NODE_REF', nodeKey: this.readSingleKeyArgument(functionKey) };
    }
    if (functionKey === 'DATE') {
      return { type: 'LITERAL', value: { type: 'DATE', value: this.readRawSingleArgument(functionKey) } };
    }
    if (functionKey === 'DATETIME') {
      return { type: 'LITERAL', value: { type: 'DATETIME', value: this.readRawSingleArgument(functionKey) } };
    }
    if (functionKey === 'ERROR') {
      const code = this.readRawSingleArgument(functionKey);
      return { type: 'LITERAL', value: { type: 'ERROR', code, message: code } };
    }
    if (isAggregateOperation(functionKey)) {
      this.expect('(');
      const scope = this.requireIdentifier('aggregate scope');
      if (!isAggregateScope(scope)) {
        throw new Error(`Unsupported aggregate scope ${scope}`);
      }
      this.expect(':');
      const expression = this.parseExpression(0);
      this.expect(')');
      return { type: 'AGGREGATE', operation: functionKey, scope, expression };
    }
    if (functionKey === 'LOOKUP') {
      return this.lookupExpression();
    }
    if (functionKey === 'LOOKUP_INDEX') {
      return this.indexedLookupExpression();
    }
    const args = this.readExpressionArguments(functionKey);
    if (functionKey === 'IF' && args.length === 3) {
      return { type: 'CONDITIONAL', condition: args[0], whenTrue: args[1], whenFalse: args[2] };
    }
    return { type: 'FUNCTION_CALL', functionKey, arguments: args };
  }

  private lookupExpression(): ReportExpression {
    this.expect('(');
    const datasetKey = this.requireIdentifier('lookup dataset');
    this.expect('.');
    const keyField = this.requireIdentifier('lookup key field');
    this.expect('->');
    const valueField = this.requireIdentifier('lookup value field');
    this.expect(',');
    const key = this.parseExpression(0);
    const defaultValue = this.readOptionalExpressionArgument();
    this.expect(')');
    return { type: 'LOOKUP', datasetKey, keyField, valueField, key, defaultValue };
  }

  private indexedLookupExpression(): ReportExpression {
    this.expect('(');
    const indexKey = this.requireIdentifier('lookup index');
    this.expect(',');
    const key = this.parseExpression(0);
    const defaultValue = this.readOptionalExpressionArgument();
    this.expect(')');
    return { type: 'INDEXED_LOOKUP', indexKey, key, defaultValue };
  }

  private readExpressionArguments(functionKey: string): ReportExpression[] {
    this.expect('(');
    const args: ReportExpression[] = [];
    this.skipWhitespace();
    if (this.peek(')')) {
      this.position += 1;
      return args;
    }
    args.push(this.parseExpression(0));
    while (this.tryConsume(',')) {
      args.push(this.parseExpression(0));
    }
    this.expect(')');
    if (functionKey === 'IF' && args.length !== 3) {
      throw new Error('IF requires exactly 3 arguments');
    }
    return args;
  }

  private readOptionalExpressionArgument(): ReportExpression | null {
    this.skipWhitespace();
    if (!this.tryConsume(',')) {
      return null;
    }
    return this.parseExpression(0);
  }

  private readSingleKeyArgument(functionKey: string): string {
    this.expect('(');
    const key = this.readKeyValue();
    this.expect(')');
    if (key.length === 0) {
      throw new Error(`${functionKey} requires a key`);
    }
    return key;
  }

  private readRawSingleArgument(functionKey: string): string {
    this.expect('(');
    const start = this.position;
    let depth = 0;
    while (!this.isEnd()) {
      const char = this.text[this.position];
      if (char === '(') {
        depth += 1;
      } else if (char === ')') {
        if (depth === 0) {
          const value = this.text.slice(start, this.position).trim();
          this.position += 1;
          if (value.length === 0) {
            throw new Error(`${functionKey} requires a value`);
          }
          return value;
        }
        depth -= 1;
      }
      this.position += 1;
    }
    throw new Error(`Unclosed ${functionKey} expression`);
  }

  private readKeyValue(): string {
    this.skipWhitespace();
    if (this.peek('"')) {
      return this.readStringLiteral();
    }
    const start = this.position;
    while (!this.isEnd() && ![')', ','].includes(this.text[this.position])) {
      this.position += 1;
    }
    return this.text.slice(start, this.position).trim();
  }

  private fieldReference(qualifier: string, fieldKey: string): ReportExpression {
    if (qualifier === 'ROW') {
      throw new Error('Row references require an explicit repeat region key');
    }
    if (this.regionKeys.has(qualifier)) {
      return { type: 'ROW_FIELD_REF', regionKey: qualifier, fieldKey };
    }
    if (this.datasetKeys.size === 0 || this.datasetKeys.has(qualifier)) {
      return { type: 'DATASET_FIELD_REF', datasetKey: qualifier, fieldKey };
    }
    throw new Error(`Unknown field qualifier ${qualifier}`);
  }

  private readCellReference(): ReportExpression | undefined {
    const match = /^[A-Za-z]+[1-9]\d*/.exec(this.text.slice(this.position));
    if (match === null) {
      return undefined;
    }
    const address = match[0].toUpperCase();
    const cellKey = this.context.addressIndex.addressToCellKey[address];
    if (cellKey === undefined) {
      return undefined;
    }
    this.position += match[0].length;
    return { type: 'CELL_REF', cellKey };
  }

  private readStringLiteral(): string {
    const start = this.position;
    this.position += 1;
    let escaped = false;
    while (!this.isEnd()) {
      const char = this.text[this.position];
      this.position += 1;
      if (escaped) {
        escaped = false;
      } else if (char === '\\') {
        escaped = true;
      } else if (char === '"') {
        return JSON.parse(this.text.slice(start, this.position)) as string;
      }
    }
    throw new Error('Unclosed string literal');
  }

  private readNumber(): number | undefined {
    const match = /^(?:\d+(?:\.\d+)?|\.\d+)/.exec(this.text.slice(this.position));
    if (match === null) {
      return undefined;
    }
    this.position += match[0].length;
    return Number(match[0]);
  }

  private readBinaryOperator():
    | { operator: Extract<ReportExpression, { type: 'BINARY' }>['operator']; precedence: number; text: string }
    | undefined {
    const candidates = [
      ['>=', 'GREATER_THAN_OR_EQUAL'],
      ['<=', 'LESS_THAN_OR_EQUAL'],
      ['<>', 'NOT_EQUAL'],
      ['+', 'ADD'],
      ['-', 'SUBTRACT'],
      ['*', 'MULTIPLY'],
      ['/', 'DIVIDE'],
      ['%', 'MODULO'],
      ['=', 'EQUAL'],
      ['>', 'GREATER_THAN'],
      ['<', 'LESS_THAN'],
      ['AND', 'AND'],
      ['OR', 'OR']
    ] as const;
    const current = this.text.slice(this.position).toUpperCase();
    const match = candidates.find(([text]) => current.startsWith(text));
    if (match === undefined) {
      return undefined;
    }
    return { operator: match[1], precedence: binaryPrecedence(match[1]), text: match[0] };
  }

  private requireIdentifier(label: string): string {
    const identifier = this.readIdentifier();
    if (identifier === undefined) {
      throw new Error(`Expected ${label}`);
    }
    return identifier;
  }

  private readIdentifier(): string | undefined {
    this.skipWhitespace();
    const match = /^[A-Za-z_][A-Za-z0-9_]*/.exec(this.text.slice(this.position));
    if (match === null) {
      return undefined;
    }
    this.position += match[0].length;
    return match[0];
  }

  private expect(token: string): void {
    this.skipWhitespace();
    if (!this.peek(token)) {
      throw new Error(`Expected ${token}`);
    }
    this.position += token.length;
  }

  private tryConsume(token: string): boolean {
    this.skipWhitespace();
    if (!this.peek(token)) {
      return false;
    }
    this.position += token.length;
    return true;
  }

  private peek(token: string): boolean {
    return this.text.slice(this.position, this.position + token.length) === token;
  }

  private skipWhitespace(): void {
    while (!this.isEnd() && /\s/.test(this.text[this.position])) {
      this.position += 1;
    }
  }

  private isEnd(): boolean {
    return this.position >= this.text.length;
  }
}

function isAggregateOperation(value: string): value is Extract<ReportExpression, { type: 'AGGREGATE' }>['operation'] {
  return value === 'SUM'
    || value === 'COUNT'
    || value === 'COUNT_DISTINCT'
    || value === 'AVG'
    || value === 'MIN'
    || value === 'MAX';
}

function isAggregateScope(value: string): value is Extract<ReportExpression, { type: 'AGGREGATE' }>['scope'] {
  return value === 'CURRENT_GROUP'
    || value === 'CURRENT_REGION'
    || value === 'DATASET';
}
