import { id as positiveLong } from '../../shared/api/wire';

export const maxBudgetCount = 2_147_483_647;
export const textBudgetError = '请输入 1 到 9223372036854775807 之间的整数';

// The service reads decimal strings and returns canonical Long values. Keep the digits exact.
export function normalizeTextBudget(value: string) {
  return value.trim().replace(/^0+(?=[0-9])/, '');
}

export function validTextBudget(value: string | undefined) {
  try {
    positiveLong(value);
    return true;
  } catch {
    return false;
  }
}

export const mcpToolLimits = [
  { name: 'timeoutMillis', label: '超时毫秒', max: 120_000 },
  { name: 'maxInputBytes', label: '输入字节上限', max: 131_072 },
  { name: 'maxOutputBytes', label: '输出字节上限', max: 524_288 }
] as const;

export function validMcpToolLimit(value: unknown, max: number) {
  return typeof value === 'string' && validTextBudget(value) && BigInt(value) <= BigInt(max);
}
