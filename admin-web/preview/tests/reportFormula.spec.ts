import { expect, test } from '@playwright/test';
import { aggregate, applyFunction, binary, empty, formulaError } from '../mocks/reportFormula';

const n = (value: number | string) => ({ type: 'NUMBER' as const, value });
const s = (value: string) => ({ type: 'TEXT' as const, value });

test('报表十进制运算保留有效位，舍入规则和空集汇总与报表引擎一致', () => {
  expect(binary('ADD', n('0.1'), n(0.2))).toEqual(n(0.3));
  expect(binary('ADD', n('9007199254740992'), n(1))).toEqual(n('9007199254740993'));
  expect(applyFunction('ROUND', [n(-2.5)])).toEqual(n(-3));
  expect(applyFunction('ROUND_EVEN', [n(-2.5)])).toEqual(n(-2));
  expect(applyFunction('ROUND', [n(1785), n(-1)])).toEqual(n(1790));
  expect(aggregate('SUM', [])).toEqual(n(0));
  expect(aggregate('AVG', [empty])).toEqual(empty);
  expect(aggregate('AVG', [n('0.1'), empty, n(0.2)])).toEqual(n(0.15));
  expect(aggregate('COUNT_DISTINCT', [n('1.00'), n(1), n('1.5'), empty])).toEqual(n(2));
});

test('报表条件函数允许处理除零，校验错误和循环依赖不能被空值或分支隐藏', () => {
  const err = binary('DIVIDE', n(2), n(0));
  expect(err).toMatchObject({ type: 'ERROR', message: '除数不能为零' });
  expect(applyFunction('IF', [applyFunction('IS_ERROR', [err]), n(0), err])).toEqual(n(0));
  expect(applyFunction('COALESCE', [empty, n(7), err])).toEqual(n(7));
  const cycle = formulaError('循环引用', 'REPORT_FORMULA_CYCLE');
  expect(applyFunction('IS_ERROR', [cycle])).toEqual(cycle);
  expect(applyFunction('UNKNOWN', [n(1)])).toMatchObject({ code: 'REPORT_UNKNOWN_FUNCTION' });
  expect(applyFunction('ROUND', [n(2), n(1), n(1)])).toMatchObject({ type: 'ERROR' });
  expect(binary('ADD', err, cycle)).toEqual(cycle);
});

test('文本截取从一开始，日期按报表时区计算并拒绝非法日期', () => {
  const local = { zoneId: 'Asia/Shanghai', locale: 'zh-CN' };
  const at = { type: 'DATETIME' as const, value: '2026-12-31T16:00:00Z' };
  expect(applyFunction('SUBSTRING', [s('区域合计'), n(3), n(2)])).toEqual(s('合计'));
  expect(applyFunction('RIGHT', [s('地区'), n(0)])).toEqual(s(''));
  expect(applyFunction('DATE_FORMAT', [at, s('yyyy-MM-dd')], local)).toEqual(s('2027-01-01'));
  expect(applyFunction('DATE', [n(2026), n(2), n(29)], local)).toMatchObject({ type: 'ERROR' });
  const next = applyFunction('ADD_DAYS', [at, n(1)], local);
  expect(applyFunction('DATE_DIFF', [at, next, s('DAY')], local)).toEqual(n(1));
});
