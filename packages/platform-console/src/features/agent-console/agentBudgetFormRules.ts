export const positiveIntegerBudgetRule = {
  required: true,
  type: 'integer' as const,
  min: 1,
  message: '请输入正整数'
};

// InputNumber suppresses onChange for typed values below min, so retain raw input for validation.
export function parseBudgetInput(value: string): number | null {
  return value.trim() === '' ? null : Number(value);
}
