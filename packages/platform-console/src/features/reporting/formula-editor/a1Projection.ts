import type { ReportCellPosition } from '../../../entities/reporting/definitionTypes';
import type { ReportExpression } from '../../../entities/reporting/formulaTypes';
import { binaryPrecedence, binarySymbol, readBinaryOperator, supportsA1, type BinaryOperator } from './reportBinaryOperators';

export type ReportCellAddressIndex = {
  addressToCellKey: Record<string, string>;
  cellKeyToAddress: Record<string, string>;
};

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
    throw new Error('A1 公式须以等号开头');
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
        throw new Error(`无法显示为 A1 常量 ${expression.value.type}`);
      }
      return String(expression.value.value);
    case 'UNARY':
      if (expression.operator !== 'NEGATE') throw new Error('无法显示为 A1 一元表达式');
      return '-' + formatExpression(expression.operand, index, 5);
    case 'BINARY': {
      if (!supportsA1(expression.operator)) {
        throw new Error(`无法显示为 A1 运算符 ${expression.operator}`);
      }
      const precedence = binaryPrecedence(expression.operator);
      const left = formatExpression(expression.left, index, precedence);
      const rightPrecedence = precedence + 1;
      const right = formatExpression(expression.right, index, rightPrecedence);
      const value = `${left}${binarySymbol(expression.operator)}${right}`;
      return precedence < parentPrecedence ? `(${value})` : value;
    }
    case 'FUNCTION_CALL':
      return `${expression.functionKey}(${expression.arguments.map((argument) => formatExpression(argument, index, 0)).join(',')})`;
    default:
      throw new Error(`无法显示为 A1 表达式 ${expression.type}`);
  }
}

function requireAddress(cellKey: string, index: ReportCellAddressIndex): string {
  const address = index.cellKeyToAddress[cellKey];
  if (address === undefined) {
    throw new Error(`当前工作表中找不到单元格 ${cellKey}`);
  }
  return address;
}

type Token =
  | { type: 'NUMBER'; value: number }
  | { type: 'REFERENCE'; address: string }
  | { type: 'IDENTIFIER'; value: string }
  | { type: 'OPERATOR'; value: BinaryOperator }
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
    while (current.type === 'OPERATOR' && binaryPrecedence(current.value) >= minPrecedence) {
      this.consume();
      const right = this.parseBinaryExpression(binaryPrecedence(current.value) + 1);
      left = {
        type: 'BINARY',
        operator: current.value,
        left,
        right
      };
      current = this.current();
    }
    return left;
  }

  private parsePrimary(): ReportExpression {
    const token = this.consume();
    if (token.type === 'OPERATOR' && (token.value === 'SUBTRACT' || token.value === 'ADD')) {
      const operand = this.parsePrimary();
      return token.value === 'SUBTRACT' ? { type: 'UNARY', operator: 'NEGATE', operand } : operand;
    }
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
    throw new Error('缺少运算内容，请补充数值、单元格或函数。');
  }

  private parseFunctionCall(functionKey: string): ReportExpression {
    const normalizedFunctionKey = functionKey.toUpperCase();
    if (volatileFunctions.has(normalizedFunctionKey)) {
      throw new Error(`不支持此函数 ${functionKey}`);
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
      throw new Error(`当前工作表中找不到单元格 ${address}，请检查地址或在画布上点选。`);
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
      if (type === 'LPAREN') throw new Error('请在函数名后输入左括号。');
      if (type === 'RPAREN') throw new Error('缺少右括号，请检查函数参数和括号。');
      throw new Error('公式中有多余内容，请检查运算符和括号。');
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
    const operator = readBinaryOperator(rest);
    if (operator && supportsA1(operator.operator)) {
      tokens.push({ type: 'OPERATOR', value: operator.operator });
      position += operator.text.length;
      continue;
    }
    if (character === '(') {
      tokens.push({ type: 'LPAREN' });
    } else if (character === ')') {
      tokens.push({ type: 'RPAREN' });
    } else if (character === ',') {
      tokens.push({ type: 'COMMA' });
    } else {
      if (character === ':') throw new Error('暂不支持区域引用，请逐个选择单元格。');
      throw new Error(`公式中不支持符号“${character}”。`);
    }
    position += 1;
  }
  tokens.push({ type: 'EOF' });
  return tokens;
}
