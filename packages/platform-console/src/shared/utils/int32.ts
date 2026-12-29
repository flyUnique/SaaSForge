export const maxInt32 = 2_147_483_647;

export function isInt32(value: unknown): value is number {
  return typeof value === 'number' && Number.isInteger(value) && value >= -maxInt32 - 1 && value <= maxInt32;
}

export function isNonNegativeInt32(value: unknown): value is number {
  return isInt32(value) && value >= 0;
}

export function isPositiveInt32(value: unknown): value is number {
  return isInt32(value) && value > 0;
}
