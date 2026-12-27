import { describe, expect, it } from 'vitest';

import {
  a1ToExpression,
  expressionToA1,
  parseCellAddress,
  type ReportCellAddressIndex
} from './a1Projection';

const index: ReportCellAddressIndex = {
  addressToCellKey: {
    B4: 'revenue',
    D4: 'profit',
    F6: 'tax'
  },
  cellKeyToAddress: {
    revenue: 'B4',
    profit: 'D4',
    tax: 'F6'
  }
};

describe('a1Projection', () => {
  it('reads one-based addresses without accepting ranges or overflowing indices', () => {
    expect(parseCellAddress(' aa10 ')).toEqual({ rowIndex: 9, columnIndex: 26 });
    expect(parseCellAddress('Z1')).toEqual({ rowIndex: 0, columnIndex: 25 });
    for (const address of ['A0', 'A01', 'A1:B8', 'A-1', '=B8', '1', 'A', 'A99999999999999999', 'A'.repeat(98) + '1']) {
      expect(parseCellAddress(address)).toBeUndefined();
    }
  });

  it('projects stable cell references to current A1 addresses', () => {
    expect(expressionToA1({ type: 'CELL_REF', cellKey: 'profit' }, index)).toBe('D4');
    expect(expressionToA1({
      type: 'BINARY',
      operator: 'DIVIDE',
      left: { type: 'CELL_REF', cellKey: 'profit' },
      right: { type: 'CELL_REF', cellKey: 'revenue' }
    }, index)).toBe('D4/B4');
  });

  it('parses supported A1 arithmetic and function-call expressions into stable references', () => {
    expect(a1ToExpression('=D4/B4', index)).toEqual({
      type: 'BINARY',
      operator: 'DIVIDE',
      left: { type: 'CELL_REF', cellKey: 'profit' },
      right: { type: 'CELL_REF', cellKey: 'revenue' }
    });
    expect(a1ToExpression('=SUM(B4, D4, 10)', index)).toEqual({
      type: 'FUNCTION_CALL',
      functionKey: 'SUM',
      arguments: [
        { type: 'CELL_REF', cellKey: 'revenue' },
        { type: 'CELL_REF', cellKey: 'profit' },
        { type: 'LITERAL', value: { type: 'NUMBER', value: 10 } }
      ]
    });
  });

  it('round-trips comparisons, unary minus and parentheses at equal precedence', () => {
    for (const symbol of ['>=', '<=', '<>', '=', '>', '<']) {
      const expression = a1ToExpression('=B4+1' + symbol + '-D4*2', index);
      expect(expression).toMatchObject({
        type: 'BINARY', left: { operator: 'ADD' },
        right: { operator: 'MULTIPLY', left: { type: 'UNARY', operator: 'NEGATE' } }
      });
      expect(expressionToA1(expression, index)).toBe('B4+1' + symbol + '-D4*2');
    }
    for (const text of ['B4*(D4/F6)', 'B4+(D4-F6)', '-(B4+D4)', 'IF(B4>=2,1,0)', 'B4=(D4>F6)']) {
      const expression = a1ToExpression('=' + text, index);
      expect(expressionToA1(expression, index)).toBe(text);
      expect(a1ToExpression('=' + expressionToA1(expression, index), index)).toEqual(expression);
    }
  });

  it('rejects unknown, range, and volatile A1 references', () => {
    expect(() => a1ToExpression('=Z99', index)).toThrow('找不到单元格 Z99');
    expect(() => a1ToExpression('=SUM(B4:D4)', index)).toThrow();
    expect(() => a1ToExpression('=OFFSET(B4,1,1)', index)).toThrow();
  });
});
