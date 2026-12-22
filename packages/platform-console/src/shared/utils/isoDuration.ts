const nanosPerSecond = 1_000_000_000n;
const minimumSeconds = -9_223_372_036_854_775_808n;
const maximumSeconds = 9_223_372_036_854_775_807n;

/** Java Duration's day/time grammar, with exact nanoseconds and signed-long overflow checks. */
export function parseIsoDurationNanoseconds(value: unknown): bigint | undefined {
  if (typeof value !== 'string') return undefined;
  const match = /^([+-]?)P(?:([+-]?\d+)D)?(?:T(?:([+-]?\d+)H)?(?:([+-]?\d+)M)?(?:([+-]?\d+)(?:[.,](\d{0,9}))?S)?)?$/i.exec(value);
  if (!match || !match.slice(2, 6).some(part => part !== undefined)) return undefined;
  if (/T/i.test(value) && !match.slice(3, 6).some(part => part !== undefined)) return undefined;
  const factors = [86_400n, 3_600n, 60n, 1n];
  let seconds = 0n;
  for (let index = 0; index < factors.length; index += 1) {
    const component = BigInt(match[index + 2] ?? '0');
    if (component < minimumSeconds || component > maximumSeconds) return undefined;
    const scaled = component * factors[index];
    if (scaled < minimumSeconds || scaled > maximumSeconds) return undefined;
    seconds += scaled;
    if (seconds < minimumSeconds || seconds > maximumSeconds) return undefined;
  }
  const fraction = BigInt((match[6] ?? '').padEnd(9, '0'));
  let nanos = seconds * nanosPerSecond + (match[5]?.startsWith('-') ? -fraction : fraction);
  if (match[1] === '-') nanos = -nanos;
  if (nanos < minimumSeconds * nanosPerSecond || nanos > maximumSeconds * nanosPerSecond + nanosPerSecond - 1n) return undefined;
  return nanos;
}

export function formatIsoDuration(value: unknown): string {
  const nanos = parseIsoDurationNanoseconds(value);
  if (nanos === undefined) return '—';
  if (nanos === 0n) return '0 秒';
  let remaining = nanos < 0n ? -nanos : nanos;
  const parts: string[] = [];
  for (const [factor, label] of [[86_400n, '天'], [3_600n, '小时'], [60n, '分钟']] as const) {
    const unit = factor * nanosPerSecond;
    const count = remaining / unit;
    if (count) parts.push(`${count} ${label}`);
    remaining %= unit;
  }
  if (remaining) {
    const seconds = remaining / nanosPerSecond;
    const fraction = (remaining % nanosPerSecond).toString().padStart(9, '0').replace(/0+$/, '');
    parts.push(`${seconds}${fraction ? `.${fraction}` : ''} 秒`);
  }
  return `${nanos < 0n ? '-' : ''}${parts.join(' ')}`;
}
