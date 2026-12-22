import { normalizeTimeout } from '../../../shared/api/managedFunctionApi';

export type TimeoutUnit = 's' | 'm' | 'h';

export type TimeoutParts = {
  amount: number;
  unit: TimeoutUnit;
};

export const timeoutUnitOptions: { value: TimeoutUnit; label: string }[] = [
  { value: 's', label: '秒' },
  { value: 'm', label: '分钟' },
  { value: 'h', label: '小时' }
];

export function parseTimeoutParts(value?: string | null): TimeoutParts {
  if (!value?.trim()) {
    return { amount: 60, unit: 's' };
  }
  const normalized = normalizeTimeout(value.trim());
  const match = /^(\d+(?:\.\d+)?)([smh])$/i.exec(normalized);
  if (!match) {
    return { amount: 60, unit: 's' };
  }
  const amount = Number(match[1]);
  if (!Number.isFinite(amount) || amount <= 0) {
    return { amount: 60, unit: 's' };
  }
  return {
    amount: Number.isInteger(amount) ? amount : Math.round(amount),
    unit: match[2].toLowerCase() as TimeoutUnit
  };
}

export function formatTimeout(amount: number, unit: TimeoutUnit): string {
  if (!Number.isFinite(amount) || amount <= 0) {
    throw new Error('timeout must be a positive number');
  }
  const normalized = Number.isInteger(amount) ? amount : Math.round(amount);
  return `${normalized}${unit}`;
}
