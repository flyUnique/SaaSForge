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
