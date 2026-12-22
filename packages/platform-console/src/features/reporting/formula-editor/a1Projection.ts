import type { ReportCellPosition } from '../../../entities/reporting/definitionTypes';
import type { ReportExpression } from '../../../entities/reporting/formulaTypes';

export type ReportCellAddressIndex = {
  addressToCellKey: Record<string, string>;
  cellKeyToAddress: Record<string, string>;
};

const binaryOperators = {
  '+': 'ADD',
  '-': 'SUBTRACT',
  '*': 'MULTIPLY',
  '/': 'DIVIDE'
} as const;

const volatileFunctions = new Set(['INDIRECT', 'OFFSET', 'RAND', 'RANDBETWEEN', 'NOW', 'TODAY']);

export function formatCellAddress({ rowIndex, columnIndex }: Pick<ReportCellPosition, 'rowIndex' | 'columnIndex'>): string {
  let column = columnIndex + 1;
  let label = '';
  while (column > 0) {
    const remainder = (column - 1) % 26;
    label = String.fromCharCode(65 + remainder) + label;
    column = Math.floor((column - 1) / 26);
  }
  return `${label}${rowIndex + 1}`;
}

export function parseCellAddress(value: string): Pick<ReportCellPosition, 'rowIndex' | 'columnIndex'> | undefined {
  const match = /^([A-Z]+)([1-9]\d*)$/.exec(value.trim().toUpperCase());
  if (!match) return undefined;
  const row = Number(match[2]);
  let column = 0;
  for (const letter of match[1]) {
    column = column * 26 + letter.charCodeAt(0) - 64;
    if (!Number.isSafeInteger(column)) return undefined;
  }
  return Number.isSafeInteger(row) ? { rowIndex: row - 1, columnIndex: column - 1 } : undefined;
}

export function expressionToA1(expression: ReportExpression, index: ReportCellAddressIndex): string {
  return formatExpression(expression, index, 0);
}

export function a1ToExpression(text: string, index: ReportCellAddressIndex): ReportExpression {
  if (!text.startsWith('=')) {
    throw new Error('A1 expressions must start with =');
  }
  const parser = new A1ExpressionParser(text.slice(1), index);
  return parser.parse();
}

function formatExpression(expression: ReportExpression, index: ReportCellAddressIndex, parentPrecedence: number): string {
  switch (expression.type) {
    case 'CELL_REF':
      return requireAddress(expression.cellKey, index);
    case 'LITERAL':
      if (expression.value.type !== 'NUMBER') {
        throw new Error(`Unsupported A1 literal ${expression.value.type}`);
      }
      return String(expression.value.value);
    case 'BINARY': {
      if (!isA1BinaryOperator(expression.operator)) {
        throw new Error(`Unsupported A1 binary operator ${expression.operator}`);
      }
      const precedence = binaryPrecedence(expression.operator);
      const left = formatExpression(expression.left, index, precedence);
      const rightPrecedence = expression.operator === 'SUBTRACT' || expression.operator === 'DIVIDE'
        ? precedence + 1
        : precedence;
      const right = formatExpression(expression.right, index, rightPrecedence);
      const value = `${left}${symbolForOperator(expression.operator)}${right}`;
      return precedence < parentPrecedence ? `(${value})` : value;
    }
    case 'FUNCTION_CALL':
      return `${expression.functionKey}(${expression.arguments.map((argument) => formatExpression(argument, index, 0)).join(',')})`;
    default:
      throw new Error(`Unsupported A1 expression ${expression.type}`);
  }
}

function requireAddress(cellKey: string, index: ReportCellAddressIndex): string {
  const address = index.cellKeyToAddress[cellKey];
  if (address === undefined) {
    throw new Error(`Unknown cell key ${cellKey}`);
  }
  return address;
}

type A1BinaryOperator = 'ADD' | 'SUBTRACT' | 'MULTIPLY' | 'DIVIDE';

function isA1BinaryOperator(operator: Extract<ReportExpression, { type: 'BINARY' }>['operator']): operator is A1BinaryOperator {
  return operator === 'ADD' || operator === 'SUBTRACT' || operator === 'MULTIPLY' || operator === 'DIVIDE';
}

function binaryPrecedence(operator: A1BinaryOperator): number {
  return operator === 'MULTIPLY' || operator === 'DIVIDE' ? 2 : 1;
}

function symbolForOperator(operator: A1BinaryOperator): string {
  return ({ ADD: '+', SUBTRACT: '-', MULTIPLY: '*', DIVIDE: '/' } as const)[operator];
}

type Token =
  | { type: 'NUMBER'; value: number }
  | { type: 'REFERENCE'; address: string }
  | { type: 'IDENTIFIER'; value: string }
  | { type: 'OPERATOR'; value: keyof typeof binaryOperators }
  | { type: 'LPAREN' }
  | { type: 'RPAREN' }
  | { type: 'COMMA' }
  | { type: 'EOF' };

class A1ExpressionParser {
  private readonly tokens: Token[];
  private position = 0;

  constructor(text: string, private readonly index: ReportCellAddressIndex) {
    this.tokens = tokenize(text);
  }

  parse(): ReportExpression {
    const expression = this.parseBinaryExpression(0);
    this.expect('EOF');
    return expression;
  }

  private parseBinaryExpression(minPrecedence: number): ReportExpression {
    let left = this.parsePrimary();
    let current = this.current();
    while (current.type === 'OPERATOR' && operatorPrecedence(current.value) >= minPrecedence) {
      const token = this.consume();
      if (token.type !== 'OPERATOR') {
        throw new Error('Expected binary operator');
      }
      const precedence = operatorPrecedence(token.value);
      const right = this.parseBinaryExpression(precedence + 1);
      left = {
        type: 'BINARY',
        operator: binaryOperators[token.value],
        left,
        right
      };
      current = this.current();
    }
    return left;
  }

  private parsePrimary(): ReportExpression {
    const token = this.consume();
    if (token.type === 'NUMBER') {
      return { type: 'LITERAL', value: { type: 'NUMBER', value: token.value } };
    }
    if (token.type === 'REFERENCE') {
      return { type: 'CELL_REF', cellKey: this.requireCellKey(token.address) };
    }
    if (token.type === 'LPAREN') {
      const expression = this.parseBinaryExpression(0);
      this.expect('RPAREN');
      return expression;
    }
    if (token.type === 'IDENTIFIER') {
      return this.parseFunctionCall(token.value);
    }
    throw new Error(`Unexpected token ${token.type}`);
  }

  private parseFunctionCall(functionKey: string): ReportExpression {
    const normalizedFunctionKey = functionKey.toUpperCase();
    if (volatileFunctions.has(normalizedFunctionKey)) {
      throw new Error(`Unsupported A1 function ${functionKey}`);
    }
    this.expect('LPAREN');
    const argumentsList: ReportExpression[] = [];
    if (this.current().type !== 'RPAREN') {
      argumentsList.push(this.parseBinaryExpression(0));
      while (this.current().type === 'COMMA') {
        this.consume();
        argumentsList.push(this.parseBinaryExpression(0));
      }
    }
    this.expect('RPAREN');
    return { type: 'FUNCTION_CALL', functionKey: normalizedFunctionKey, arguments: argumentsList };
  }

  private requireCellKey(address: string): string {
    const cellKey = this.index.addressToCellKey[address];
    if (cellKey === undefined) {
      throw new Error(`Unknown cell reference ${address}`);
    }
    return cellKey;
  }

  private current(): Token {
    return this.tokens[this.position];
  }

  private consume(): Token {
    const token = this.current();
    this.position += 1;
    return token;
  }

  private expect(type: Token['type']): void {
    const token = this.consume();
    if (token.type !== type) {
      throw new Error(`Expected ${type} but found ${token.type}`);
    }
  }
}

function tokenize(text: string): Token[] {
  const tokens: Token[] = [];
  let position = 0;
  while (position < text.length) {
    const rest = text.slice(position);
    const whitespace = /^\s+/.exec(rest);
    if (whitespace !== null) {
      position += whitespace[0].length;
      continue;
    }
    const number = /^(?:\d+(?:\.\d+)?|\.\d+)/.exec(rest);
    if (number !== null) {
      tokens.push({ type: 'NUMBER', value: Number(number[0]) });
      position += number[0].length;
      continue;
    }
    const reference = /^[A-Za-z]+[1-9]\d*/.exec(rest);
    if (reference !== null) {
      tokens.push({ type: 'REFERENCE', address: reference[0].toUpperCase() });
      position += reference[0].length;
      continue;
    }
    const identifier = /^[A-Za-z_][A-Za-z0-9_]*/.exec(rest);
    if (identifier !== null) {
      tokens.push({ type: 'IDENTIFIER', value: identifier[0] });
      position += identifier[0].length;
      continue;
    }
    const character = rest[0];
    if (character === '+' || character === '-' || character === '*' || character === '/') {
      tokens.push({ type: 'OPERATOR', value: character });
    } else if (character === '(') {
      tokens.push({ type: 'LPAREN' });
    } else if (character === ')') {
      tokens.push({ type: 'RPAREN' });
    } else if (character === ',') {
      tokens.push({ type: 'COMMA' });
    } else {
      throw new Error(`Unsupported A1 token ${character}`);
    }
    position += 1;
  }
  tokens.push({ type: 'EOF' });
  return tokens;
}

function operatorPrecedence(operator: keyof typeof binaryOperators): number {
  return operator === '*' || operator === '/' ? 2 : 1;
}
