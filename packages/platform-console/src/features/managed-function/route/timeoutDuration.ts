import { normalizeTimeout } from '../../../shared/api/managedFunctionApi';

export type TimeoutUnit = 's' | 'm' | 'h';

export type TimeoutParts = {
  amount: number | null;
  unit: TimeoutUnit;
};

export const timeoutUnitOptions: { value: TimeoutUnit; label: string }[] = [
  { value: 's', label: '秒' },
  { value: 'm', label: '分钟' },
  { value: 'h', label: '小时' }
];

export function parseTimeoutParts(value?: string | null): TimeoutParts {
  const match = /^(-?\d+(?:\.\d+)?)([smh])$/i.exec(normalizeTimeout(value ?? ''));
  return match
    ? { amount: Number(match[1]), unit: match[2].toLowerCase() as TimeoutUnit }
    : { amount: null, unit: 's' };
}

export async function validateTimeout(_: unknown, value?: string) {
  if (!value) return;
  const { amount, unit } = parseTimeoutParts(value);
  if (amount == null || amount <= 0) {
    throw new Error('超时时间必须大于 0');
  }
  if (unit === 's' && !/^\d+(?:\.\d{1,3})?$/.test(String(amount))) {
    throw new Error('秒数最多保留三位小数');
  }
  if (unit !== 's' && !Number.isInteger(amount)) {
    throw new Error('分钟和小时必须是整数');
  }
}
