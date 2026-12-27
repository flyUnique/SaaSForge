import { decimalParts, isRawNumber } from './jsonNumber';
import { parseJsonSource, type JsonSourceNode } from './jsonSource';

function decimalWriter(maxNumberBytes = 20 * 1024 * 1024) {
  return function decimal(token: string) {
    const parts = decimalParts(token);
    const sign = parts.digits.startsWith('-') ? '-' : '';
    const digits = parts.digits.slice(sign.length);
    const point = digits.length + parts.power;
    const length = parts.power >= 0 ? point : point <= 0 ? 2 - parts.power : digits.length + 1;
    maxNumberBytes -= sign.length + length;
    if (maxNumberBytes < 0) throw new Error('数值展开后超出长度限制');
    if (point <= 0) return sign + '0.' + '0'.repeat(-point) + digits;
    if (parts.power >= 0) return sign + digits + '0'.repeat(parts.power);
    return sign + digits.slice(0, point) + '.' + digits.slice(point);
  };
}

/** Canonicalize original numeric tokens without requiring JSON.rawJSON support. */
export function canonicalJsonSource(source: string, maxNumberBytes?: number): string {
  const decimal = decimalWriter(maxNumberBytes);
  function write(node: JsonSourceNode): string {
    const first = node.literal[0];
    if (first === '{') return '{' + Object.keys(node.children).sort()
      .map(key => JSON.stringify(key) + ':' + write(node.children[key])).join(',') + '}';
    if (first === '[') return '[' + node.entries.map(entry => write(entry.value)).join(',') + ']';
    if (first === '"') return JSON.stringify(JSON.parse(node.literal));
    if (/^[-0-9]/.test(first)) return decimal(node.literal);
    return node.literal;
  }
  return write(parseJsonSource(source));
}

/** Match file-parsing CanonicalJson. Imprecise JS numbers cannot be recovered, even when raw tokens are supported. */
export function canonicalJsonValue(value: unknown, maxNumberBytes?: number): string {
  const decimal = decimalWriter(maxNumberBytes);
  function write(item: unknown): string {
    if (item === null) return 'null';
    if (typeof item === 'string' || typeof item === 'boolean') return JSON.stringify(item);
    if (typeof item === 'number') {
      if (!Number.isFinite(item) || (Number.isInteger(item) && !Number.isSafeInteger(item))) throw new Error('无法验证存在精度风险的规则数值');
      return decimal(String(item));
    }
    if (isRawNumber(item)) return decimal(item.rawJSON);
    if (Array.isArray(item)) return `[${item.map(write).join(',')}]`;
    if (typeof item === 'object') return `{${Object.keys(item).sort().map(key => `${JSON.stringify(key)}:${write((item as Record<string, unknown>)[key])}`).join(',')}}`;
    throw new Error('规则不是可验证 JSON');
  }
  return write(value);
}
