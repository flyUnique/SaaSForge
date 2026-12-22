/** Same key ordering / plain decimal representation as file-parsing CanonicalJson; reject already imprecise numbers. */
export function canonicalJsonValue(value: unknown): string {
  if (value === null) return 'null';
  if (typeof value === 'string' || typeof value === 'boolean') return JSON.stringify(value);
  if (typeof value === 'number') {
    if (!Number.isFinite(value) || (Number.isInteger(value) && !Number.isSafeInteger(value))) throw new Error('无法验证存在精度风险的规则数值');
    if (value === 0) return '0';
    const source = String(value);
    if (!/[eE]/.test(source)) return source;
    const [mantissa, exponentText] = source.toLowerCase().split('e');
    const negative = mantissa.startsWith('-');
    const parts = (negative ? mantissa.slice(1) : mantissa).split('.');
    const digits = parts.join('');
    const decimal = parts[0].length + Number(exponentText);
    const expanded = decimal <= 0 ? `0.${'0'.repeat(-decimal)}${digits}` : decimal >= digits.length ? digits + '0'.repeat(decimal - digits.length) : `${digits.slice(0, decimal)}.${digits.slice(decimal)}`;
    return (negative ? '-' : '') + expanded;
  }
  if (Array.isArray(value)) return `[${value.map(canonicalJsonValue).join(',')}]`;
  if (typeof value === 'object') return `{${Object.keys(value).sort().map(key => `${JSON.stringify(key)}:${canonicalJsonValue((value as Record<string, unknown>)[key])}`).join(',')}}`;
  throw new Error('规则不是可验证 JSON');
}
