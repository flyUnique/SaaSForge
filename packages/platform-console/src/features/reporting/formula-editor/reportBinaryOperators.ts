import type { ReportExpression } from '../../../entities/reporting/formulaTypes';

export type BinaryOperator = Extract<ReportExpression, { type: 'BINARY' }>['operator'];

// The semantic syntax also has infix logical operators and modulo. In A1,
// AND/OR are functions and a percent sign is not a modulo expression.
const operators = {
  OR: ['OR', 0], AND: ['AND', 1],
  GREATER_THAN_OR_EQUAL: ['>=', 2], LESS_THAN_OR_EQUAL: ['<=', 2], NOT_EQUAL: ['<>', 2],
  EQUAL: ['=', 2], GREATER_THAN: ['>', 2], LESS_THAN: ['<', 2],
  ADD: ['+', 3], SUBTRACT: ['-', 3],
  MULTIPLY: ['*', 4], DIVIDE: ['/', 4], MODULO: ['%', 4]
} as const satisfies Record<BinaryOperator, readonly [string, number]>;

export function supportsA1(operator: BinaryOperator) {
  return operator !== 'OR' && operator !== 'AND' && operator !== 'MODULO';
}

export function binaryPrecedence(operator: BinaryOperator): number {
  return operators[operator][1];
}

export function binarySymbol(operator: BinaryOperator) {
  const [symbol] = operators[operator];
  return operator === 'OR' || operator === 'AND' ? ' ' + symbol + ' ' : symbol;
}

const tokens = (Object.keys(operators) as BinaryOperator[])
  .map(operator => ({ operator, text: operators[operator][0], precedence: binaryPrecedence(operator) }))
  .sort((left, right) => right.text.length - left.text.length);

export function readBinaryOperator(expression: string) {
  const prefix = expression.slice(0, 3).toUpperCase();
  return tokens.find(token => prefix.startsWith(token.text));
}
