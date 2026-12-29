// Compare base-10 values without expanding exponents. Equivalent spellings such as
// 1.20 and 12e-1 are safe, but rounding or underflow must be visible before submission.
export function decimalParts(token: string) {
  const [mantissa, exponent = '0'] = token.trim().toLowerCase().split('e');
  const [whole, fraction = ''] = mantissa.split('.');
  const digits = (whole + fraction).replace(/^[+-]?0*/, '');
  if (!digits) return { digits: '0', power: 0 };
  let end = digits.length;
  while (digits[end - 1] === '0') end--;
  const power = Number(exponent) - fraction.length + digits.length - end;
  return { digits: (mantissa.startsWith('-') ? '-' : '') + digits.slice(0, end), power };
}

function decimalKey(token: string) {
  const { digits, power } = decimalParts(token);
  return digits + 'e' + power;
}

/** Only for validated decimal tokens projected through a JS number and then encoded as JSON. */
export function canSerializeJsonNumber(source: string, value: number) {
  return Number.isFinite(value) && (!Number.isInteger(value) || Number.isSafeInteger(value))
    && decimalKey(source) === decimalKey(JSON.stringify(value));
}

const decimalInput = /^[+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][+-]?\d+)?$/;

// Preserve incomplete or lossy text until the form can report a numeric type error.
export function parseJsonNumberInput(input: string) {
  const text = input.trim();
  if (!text) return undefined;
  const value = Number(text);
  return decimalInput.test(text) && canSerializeJsonNumber(text, value) ? value : input;
}

export function losesJsonNumberPrecision(value: unknown) {
  return typeof value === 'string' && decimalInput.test(value.trim()) && typeof parseJsonNumberInput(value) === 'string';
}

export class JsonNumberPrecisionError extends Error {
  constructor() {
    super('超出可保证的数值精度，请调整数字。编号等需要保留原文的值请使用字符串。');
    this.name = 'JsonNumberPrecisionError';
  }
}

/** Only native JSON.rawJSON numbers are authoritative. A plain object with a rawJSON field remains data. */
export function isRawNumber(value: unknown): value is { rawJSON: string } {
  const json = JSON as JSON & { isRawJSON?: (value: unknown) => boolean };
  return json.isRawJSON?.(value) === true && /^-?\d/.test((value as { rawJSON: string }).rawJSON);
}
