import dayjs from 'dayjs';
import timezone from 'dayjs/plugin/timezone';
import utc from 'dayjs/plugin/utc';
import Decimal from 'decimal.js';
import type {
  ReportExpression,
  ReportScalar
} from '../../../packages/platform-console/src/entities/reporting/formulaTypes';
import type { ReportDefinitionPayload } from '../../../packages/platform-console/src/entities/reporting/definitionTypes';

dayjs.extend(utc);
dayjs.extend(timezone);

// Keep the report engine's DECIMAL128 rounding local to this preview, independent of Univer.
const Number128 = Decimal.clone({ precision: 34, rounding: Decimal.ROUND_HALF_EVEN });
type BinaryOperator = Extract<ReportExpression, { type: 'BINARY' }>['operator'];
type Options = Pick<ReportDefinitionPayload, 'locale' | 'zoneId'>;
export const empty: ReportScalar = { type: 'NULL' };
const bool = (value: boolean): ReportScalar => ({ type: 'BOOLEAN', value });
const text = (value: string): ReportScalar => ({ type: 'TEXT', value });
export const formulaError = (message: string, code = 'REPORT_FORMULA_TYPE_ERROR'): ReportScalar => ({
  type: 'ERROR',
  code,
  message
});

export function numberValue(input: Decimal | number): ReportScalar {
  const value = new Number128(input);
  if (!value.isFinite() || Math.abs(value.e) > 1000) return formulaError('计算结果超出范围');
  const n = value.toNumber();
  return { type: 'NUMBER', value: value.equals(n) ? n : value.toFixed() };
}

export function scalarKey(value: ReportScalar) {
  return value.type === 'NUMBER' ? 'NUMBER:' + new Number128(value.value).toString() : JSON.stringify(value);
}

export function compareValues(a: ReportScalar, b: ReportScalar) {
  if (a.type === 'NULL' || a.type === 'ERROR') return b.type === a.type ? 0 : 1;
  if (b.type === 'NULL' || b.type === 'ERROR') return -1;
  if (a.type === 'NUMBER' && b.type === 'NUMBER') return new Number128(a.value).cmp(b.value);
  return a.value === b.value ? 0 : a.value < b.value ? -1 : 1;
}

export function binary(operator: BinaryOperator, a: ReportScalar, b: ReportScalar): ReportScalar {
  if (validationError(a)) return a;
  if (validationError(b)) return b;
  if (a.type === 'ERROR') return a;
  if (operator === 'AND' || operator === 'OR') return applyFunction(operator, [a, b]);
  if (b.type === 'ERROR') return b;
  if (a.type === 'NULL' || b.type === 'NULL') return empty;
  if (a.type !== b.type) return formulaError('运算两侧的值类型不一致', 'REPORT_FORMULA_ARGUMENT');
  switch (operator) {
    case 'EQUAL':
      return bool(compareValues(a, b) === 0);
    case 'NOT_EQUAL':
      return bool(compareValues(a, b) !== 0);
    case 'GREATER_THAN':
      return bool(compareValues(a, b) > 0);
    case 'GREATER_THAN_OR_EQUAL':
      return bool(compareValues(a, b) >= 0);
    case 'LESS_THAN':
      return bool(compareValues(a, b) < 0);
    case 'LESS_THAN_OR_EQUAL':
      return bool(compareValues(a, b) <= 0);
  }
  if (a.type !== 'NUMBER' || b.type !== 'NUMBER') return formulaError('算术运算需要数值', 'REPORT_FORMULA_ARGUMENT');
  const x = new Number128(a.value);
  const y = new Number128(b.value);
  if ((operator === 'DIVIDE' || operator === 'MODULO') && y.isZero()) return formulaError('除数不能为零');
  switch (operator) {
    case 'ADD':
      return numberValue(x.plus(y));
    case 'SUBTRACT':
      return numberValue(x.minus(y));
    case 'MULTIPLY':
      return numberValue(x.times(y));
    case 'DIVIDE':
      return numberValue(x.div(y));
    case 'MODULO':
      return numberValue(x.mod(y));
  }
}

function numeric(key: string, values: Decimal[]): ReportScalar {
  const [n, second] = values;
  switch (key) {
    case 'ABS':
      return numberValue(n.abs());
    case 'ROUND':
    case 'ROUND_EVEN': {
      const scale = second?.toNumber() ?? 0;
      if (!Number.isInteger(scale) || Math.abs(scale) > 1000) return formulaError('舍入位数应为范围内的整数');
      const mode = key === 'ROUND' ? Decimal.ROUND_HALF_UP : Decimal.ROUND_HALF_EVEN;
      if (scale >= 0) return numberValue(n.toDecimalPlaces(scale, mode));
      const factor = new Number128(10).pow(-scale);
      return numberValue(n.div(factor).toDecimalPlaces(0, mode).times(factor));
    }
    case 'CEILING':
      return numberValue(n.ceil());
    case 'FLOOR':
      return numberValue(n.floor());
    case 'POWER':
      return numberValue(Math.pow(n.toNumber(), second.toNumber()));
    case 'SQRT':
      return numberValue(Math.sqrt(n.toNumber()));
    case 'MIN':
      return numberValue(Number128.min(...values));
    case 'MAX':
      return numberValue(Number128.max(...values));
    case 'DIVIDE':
    case 'MOD':
      return binary(key === 'MOD' ? 'MODULO' : 'DIVIDE', numberValue(n), numberValue(second));
    default:
      return formulaError('未知函数 ' + key, 'REPORT_UNKNOWN_FUNCTION');
  }
}

const exactlyTwo = ['POWER', 'MOD', 'DIVIDE', 'NULLIF', 'LEFT', 'RIGHT', 'ADD_DAYS', 'DATE_FORMAT'];
const exactlyThree = ['IF', 'SUBSTRING', 'REPLACE', 'DATE_DIFF'];
const variadic = ['MIN', 'MAX', 'CONCAT', 'AND', 'OR', 'COALESCE'];

function acceptsCount(key: string, count: number) {
  if (key === 'ROUND' || key === 'ROUND_EVEN') return count === 1 || count === 2;
  if (key === 'DATE') return count === 1 || count === 3;
  if (exactlyTwo.includes(key)) return count === 2;
  if (exactlyThree.includes(key)) return count === 3;
  if (variadic.includes(key)) return count > 0;
  return count === 1;
}

export function validationError(value: ReportScalar | { code: string }) {
  return 'code' in value && value.code !== 'REPORT_FORMULA_TYPE_ERROR';
}

// Only interpret the typed expression nodes supplied by the report editor.
export function applyFunction(key: string, args: ReportScalar[], options?: Options): ReportScalar {
  const invalid = formulaError(key + ' 的参数类型或数量不正确', 'REPORT_FORMULA_ARGUMENT');
  const problem = args.find(validationError);
  if (problem) return problem;
  if (!acceptsCount(key, args.length)) return invalid;
  const [a, b, c] = args;
  if (key === 'IS_ERROR') return bool(a.type === 'ERROR');
  if (key === 'COALESCE') return args.find((item) => item.type !== 'NULL') ?? empty;
  if (key === 'IF') {
    if (a.type === 'ERROR' || a.type === 'NULL') return a;
    if (a.type !== 'BOOLEAN' || (b.type !== c.type && ![b, c].some((v) => v.type === 'NULL' || v.type === 'ERROR')))
      return invalid;
    return a.value ? b : c;
  }
  if (key === 'AND' || key === 'OR') {
    let hasNull = false;
    for (const value of args) {
      if (value.type === 'ERROR') return value;
      if (value.type === 'NULL') {
        hasNull = true;
        continue;
      }
      if (value.type !== 'BOOLEAN') return invalid;
      if (value.value === (key === 'OR')) return value;
    }
    return hasNull ? empty : bool(key === 'AND');
  }
  const error = args.find((item) => item.type === 'ERROR');
  if (error) return error;
  if (key === 'IS_NULL') return bool(a.type === 'NULL');
  if (key === 'NULLIF') return compareValues(a, b) === 0 ? empty : a;
  if (args.some((item) => item.type === 'NULL')) return empty;
  if (key === 'NOT') return a.type === 'BOOLEAN' ? bool(!a.value) : invalid;
  if (key === 'CONCAT')
    return args.every((v): v is Extract<ReportScalar, { type: 'TEXT' }> => v.type === 'TEXT')
      ? text(args.map((v) => v.value).join(''))
      : invalid;
  if (
    key === 'DATE' &&
    args.length === 3 &&
    args.every((v) => v.type === 'NUMBER' && Number.isInteger(Number(v.value)))
  ) {
    const date = args
      .map((v, index) => (v.type === 'NUMBER' ? String(v.value).padStart(index === 0 ? 4 : 2, '0') : ''))
      .join('-');
    return dayjs(date).format('YYYY-MM-DD') === date ? { type: 'DATE', value: date } : formulaError('日期无效');
  }
  if (args.every((v): v is Extract<ReportScalar, { type: 'NUMBER' }> => v.type === 'NUMBER'))
    return numeric(
      key,
      args.map((v) => new Number128(v.value))
    );
  if (a.type === 'TEXT') {
    const s = a.value;
    switch (key) {
      case 'TRIM':
        return text(s.trim());
      case 'UPPER':
        return text(s.toLocaleUpperCase(options?.locale));
      case 'LOWER':
        return text(s.toLocaleLowerCase(options?.locale));
      case 'LENGTH':
        return numberValue(s.length);
      case 'REPLACE':
        return b.type === 'TEXT' && c.type === 'TEXT' ? text(s.split(b.value).join(c.value)) : invalid;
      case 'LEFT':
      case 'RIGHT':
      case 'SUBSTRING': {
        const start = key === 'SUBSTRING' ? b : undefined;
        const length = start ? c : b;
        if (length.type !== 'NUMBER' || (start && start.type !== 'NUMBER')) return invalid;
        const count = Number(length.value);
        const offset = start ? Number(start.value) - 1 : key === 'RIGHT' ? Math.max(0, s.length - count) : 0;
        if ([count, offset].some((n) => n < 0 || !Number.isInteger(n))) return formulaError('截取位置或长度无效');
        return text(s.slice(offset, offset + count));
      }
    }
  }
  if (a.type === 'DATE' || a.type === 'DATETIME') {
    const localDate = (v: typeof a) => (v.type === 'DATE' ? dayjs(v.value) : dayjs(v.value).tz(options?.zoneId));
    const date = localDate(a);
    switch (key) {
      case 'DATE':
        return { type: 'DATE', value: date.format('YYYY-MM-DD') };
      case 'YEAR':
        return numberValue(date.year());
      case 'MONTH':
        return numberValue(date.month() + 1);
      case 'DAY':
        return numberValue(date.date());
      case 'DATE_DIFF':
        if ((b.type !== 'DATE' && b.type !== 'DATETIME') || c.type !== 'TEXT') return invalid;
        return c.value === 'DAY'
          ? numberValue(dayjs.utc(localDate(b).format('YYYY-MM-DD')).diff(dayjs.utc(date.format('YYYY-MM-DD')), 'day'))
          : formulaError('日期差单位应为 DAY');
      case 'ADD_DAYS':
        if (b.type !== 'NUMBER' || !Number.isInteger(Number(b.value))) return invalid;
        return { type: 'DATE', value: date.add(Number(b.value), 'day').format('YYYY-MM-DD') };
      case 'DATE_FORMAT':
        return b.type === 'TEXT' ? text(date.format(b.value.replace(/yyyy/g, 'YYYY').replace(/dd/g, 'DD'))) : invalid;
    }
  }
  return invalid;
}

export function aggregate(
  operation: Extract<ReportExpression, { type: 'AGGREGATE' }>['operation'],
  values: ReportScalar[]
): ReportScalar {
  const err = values.find((v) => v.type === 'ERROR');
  if (err) return err;
  const items = values.filter((v) => v.type !== 'NULL');
  if (operation === 'COUNT') return numberValue(items.length);
  if (operation === 'COUNT_DISTINCT') return numberValue(new Set(items.map(scalarKey)).size);
  if (operation === 'MIN' || operation === 'MAX') {
    if (!items.length) return empty;
    const direction = operation === 'MIN' ? 1 : -1;
    return items.reduce((a, b) => (compareValues(a, b) * direction <= 0 ? a : b));
  }
  let total = new Number128(0);
  for (const value of items) {
    if (value.type !== 'NUMBER') return formulaError('汇总字段必须是数值', 'REPORT_FORMULA_ARGUMENT');
    total = total.plus(value.value);
  }
  return operation === 'SUM' ? numberValue(total) : items.length ? numberValue(total.div(items.length)) : empty;
}
