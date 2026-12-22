import type { ReportCellStyle } from '../../../entities/reporting/definitionTypes';
import type { ReportScalar } from '../../../entities/reporting/formulaTypes';

export type FormattedReportScalar = { text: string; color?: string };
const ACCOUNTING_FORMAT = '#,##0.00;[Red](#,##0.00);"—"';
const NUMBER_FORMATS = new Set(['0', '0.00', '#,##0.00', ACCOUNTING_FORMAT]);

/** Display-only decimal formatting; values and sums remain in the snapshot. */
export function formatReportScalar(
  scalar: ReportScalar | null | undefined,
  style: Pick<ReportCellStyle, 'numberFormat' | 'dateFormat'>
): FormattedReportScalar {
  if (!scalar || scalar.type === 'NULL') return { text: '' };
  if (scalar.type === 'ERROR') return { text: scalar.message };
  const raw = String(scalar.value);
  if (scalar.type !== 'NUMBER' || !style.numberFormat || !NUMBER_FORMATS.has(style.numberFormat)) return { text: raw };
  const decimals = style.numberFormat === '0' ? 0 : 2;
  const rounded = roundDecimal(raw, decimals);
  if (!rounded) return { text: raw };
  const accounting = style.numberFormat === ACCOUNTING_FORMAT;
  if (rounded.zero && accounting) return { text: '—' };
  const integer = style.numberFormat.startsWith('#,##')
    ? rounded.integer.replace(/\B(?=(\d{3})+(?!\d))/g, ',') : rounded.integer;
  const magnitude = integer + (decimals ? `.${rounded.fraction}` : '');
  if (rounded.negative && accounting) return { text: `(${magnitude})`, color: '#ff0000' };
  return { text: `${rounded.negative ? '-' : ''}${magnitude}` };
}

function roundDecimal(raw: string, places: number) {
  const match = /^([+-]?)(\d+)(?:\.(\d*))?(?:[eE]([+-]?\d+))?$/.exec(raw);
  if (!match) return undefined;
  // The exponent controls string positions, never monetary arithmetic. Bound allocation.
  const exponent = match[4] ? parseInt(match[4], 10) : 0;
  if (!Number.isSafeInteger(exponent) || Math.abs(exponent) > 10000 || raw.length > 10000) return undefined;
  const digits = match[2] + (match[3] ?? '');
  const boundary = match[2].length + exponent + places;
  const kept = boundary <= 0 ? '0' : digits.slice(0, boundary).padEnd(boundary, '0');
  const discarded = boundary < 0 ? '0' : digits.slice(boundary);
  let units = (kept || '0').replace(/^0+(?=\d)/, '');
  const leading = discarded[0] ?? '0';
  if (leading > '5' || (leading === '5' && (/[1-9]/.test(discarded.slice(1)) || /[13579]$/.test(units)))) units = incrementDigits(units);
  const fixed = units.padStart(places + 1, '0');
  return {
    integer: places ? fixed.slice(0, -places) : fixed,
    fraction: places ? fixed.slice(-places) : '',
    zero: !/[1-9]/.test(units),
    negative: match[1] === '-' && /[1-9]/.test(units)
  };
}

function incrementDigits(value: string) {
  const digits = value.split('');
  for (let index = digits.length - 1; index >= 0; index -= 1) {
    if (digits[index] !== '9') {
      digits[index] = String(Number(digits[index]) + 1);
      return digits.join('');
    }
    digits[index] = '0';
  }
  return `1${digits.join('')}`;
}
