import { isoInstantMillis } from '../../shared/utils/isoInstant';
import type { TemplateTestVariableField, TemplateTestVariableType } from './messageTemplateTestModel';

export class TemplateVariableError extends Error {
  readonly variable: string;
  readonly code: string;

  constructor(variable: string, code: string, message: string) {
    super(message);
    this.variable = variable;
    this.code = code;
  }
}

const hints: Partial<Record<TemplateTestVariableType, string>> = {
  LONG_ID: '请输入有符号 64 位整数',
  DECIMAL: '请输入有效的十进制数',
  BOOLEAN: '请填写 true 或 false',
  DATE: '请填写有效日期，例如 2028-02-29',
  DATETIME: '请填写含时区偏移的日期时间，例如 2028-02-29T08:30:00+08:00'
};

// Long.parseLong and BigDecimal accept decimal digits from other BMP scripts, including fullwidth IME input.
function decimalDigits(value: string) {
  return value.replace(/\p{Nd}/gu, digit => {
    if (digit.length !== 1 || digit <= '9') return digit;
    const code = digit.charCodeAt(0);
    let zero = code;
    while (/\p{Nd}/u.test(String.fromCharCode(zero - 1))) zero--;
    return String((code - zero) % 10);
  });
}

// BigDecimal.toPlainString preserves scale, including trailing zeros. Never pass the coefficient through Number.
function decimal(value: string) {
  const match = /^([+-]?)(\d+(?:\.\d*)?|\.\d+)(?:[eE]([+-]?\d+))?$/.exec(value);
  if (!match) return;
  const [whole, fraction = ''] = match[2].split('.');
  const digits = (whole + fraction).replace(/^0+/, '') || '0';
  const scale = fraction.length - Number(match[3] ?? 0);
  // Bound expansion of compact exponents before allocating a string in the browser.
  if (Math.abs(scale) > 1_000_000) return;
  const sign = match[1] === '-' && digits !== '0' ? '-' : '';
  if (scale <= 0) return digits === '0' ? '0' : sign + digits + '0'.repeat(-scale);
  const padded = digits.padStart(scale + 1, '0');
  return sign + padded.slice(0, -scale) + '.' + padded.slice(-scale);
}

function calendarDate(value: string) {
  const parts = /^(\d{4}|\+\d{5,10}|-\d{4,10})(-\d{2}-\d{2})$/.exec(value);
  if (!parts) return;
  const year = Number(parts[1]);
  if (Object.is(year, -0) || Math.abs(year) > 999999999) return;
  // Validate expanded ISO years using the same Gregorian leap-year cycle as a four-digit year.
  const equivalent = 2000 + year % 400;
  if (isoInstantMillis(equivalent + parts[2] + 'T00:00:00Z') === null) return;
  const sign = year < 0 ? '-' : year > 9999 ? '+' : '';
  return sign + String(Math.abs(year)).padStart(4, '0') + parts[2];
}

// OffsetDateTime retains its offset, drops zero seconds and prints fractions in groups of three.
function dateTime(value: string) {
  const parts = /^([^T]+)T(\d{2}):(\d{2})(?::(\d{2})(?:\.(\d{0,9}))?)?(Z|([+-])(\d{2})(?::(\d{2})(?::(\d{2}))?)?)$/i.exec(value);
  if (!parts) return;
  const [, date, hour, minute, second = '00', fraction = '', , sign, hours = '00', minutes = '00', seconds = '00'] = parts;
  const day = calendarDate(date);
  if (!day || Number(hour) > 23 || Number(minute) > 59 || Number(second) > 59) return;
  const offset = Number(hours) * 3600 + Number(minutes) * 60 + Number(seconds);
  if (offset > 18 * 3600 || Number(minutes) > 59 || Number(seconds) > 59) return;
  const zone = offset ? sign + hours + ':' + minutes + (seconds === '00' ? '' : ':' + seconds) : 'Z';
  const nanos = fraction.padEnd(9, '0').replace(/(000)+$/, '');
  const time = hour + ':' + minute + (second === '00' && !nanos ? '' : ':' + second);
  return day + 'T' + time + (nanos ? '.' + nanos : '') + zone;
}

function normalize(type: TemplateTestVariableType, value: string) {
  switch (type) {
    case 'STRING':
    case 'ENUM': return value;
    case 'LONG_ID': {
      const digits = decimalDigits(value);
      if (!/^[+-]?0*\d{1,19}$/.test(digits)) return;
      const number = BigInt(digits);
      return BigInt.asIntN(64, number) === number ? number.toString() : undefined;
    }
    case 'DECIMAL': return decimal(decimalDigits(value));
    case 'BOOLEAN': return /^(true|false)$/i.test(value) ? value.toLowerCase() : undefined;
    case 'DATE': return calendarDate(value);
    case 'DATETIME': return dateTime(value);
  }
}

export function normalizeTemplateTestVariables(
  fields: readonly TemplateTestVariableField[],
  values: Record<string, unknown>
): Record<string, string> {
  const names = new Set(fields.map(field => field.name));
  for (const name of Object.keys(values)) {
    if (!names.has(name)) throw new TemplateVariableError(name, 'NOTIFICATION_TEMPLATE_TEST_VARIABLE_UNKNOWN',
      '变量 ' + name + ' 未在模板 Schema 中声明');
  }
  const entries: [string, string][] = [];
  for (const { name, type, required } of fields) {
    const value = Object.prototype.hasOwnProperty.call(values, name) ? values[name] : undefined;
    if (required && (value == null || (typeof value === 'string' && !value.trim()))) {
      throw new TemplateVariableError(name, 'NOTIFICATION_TEMPLATE_VARIABLE_MISSING', '请填写变量 ' + name);
    }
    if (value == null) continue;
    const normalized = typeof value === 'string' ? normalize(type, value) : undefined;
    if (normalized === undefined) throw new TemplateVariableError(name, 'NOTIFICATION_TEMPLATE_TEST_VARIABLE_TYPE_INVALID',
      '变量 ' + name + ' 格式不正确，' + (hints[type] ?? '请填写文本'));
    entries.push([name, normalized]);
  }
  return Object.fromEntries(entries);
}
