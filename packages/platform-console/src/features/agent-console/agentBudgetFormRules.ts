import { maxBudgetCount, textBudgetError, validTextBudget } from '../../entities/agent/budget';

export const positiveIntegerBudgetRule = {
  required: true,
  type: 'integer' as const,
  min: 1,
  max: maxBudgetCount,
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

export const textBudgetRule = {
  required: true,
  validator: async (_: unknown, value?: string) => {
    if (!validTextBudget(value)) throw new Error(textBudgetError);
  }
};
