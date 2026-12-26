import { id as positiveLong } from '../../shared/api/wire';

export const positiveIntegerBudgetRule = {
  required: true,
  type: 'integer' as const,
  min: 1,
  max: 2147483647,
  message: '请输入正整数'
};

// InputNumber suppresses onChange for typed values below min, so retain raw input for validation.
export function parseBudgetInput(value: string): number | null {
  return value.trim() === '' ? null : Number(value);
}

export const textBudgetFields = [
  { name: 'maxWallClockMillis', label: '最大耗时 ms' },
  { name: 'maxInputTokens', label: '最大输入 Token' },
  { name: 'maxOutputTokens', label: '最大输出 Token' },
  { name: 'maxOutputBytes', label: '最大输出字节' }
] as const;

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

export const textBudgetRule = {
  required: true,
  validator: async (_: unknown, value?: string) => {
    if (!validTextBudget(value)) throw new Error('请输入 1 到 9223372036854775807 之间的整数');
  }
};
