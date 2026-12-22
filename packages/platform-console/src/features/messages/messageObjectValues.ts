export function toRecord(value: unknown): Record<string, unknown> | undefined {
  if (value && typeof value === 'object' && !Array.isArray(value)) {
    return value as Record<string, unknown>;
  }
  return undefined;
}

export function blankToUndefined(value?: string) {
  if (value == null || value.trim() === '') {
    return undefined;
  }
  return value;
}

export function optionalText(value?: string) {
  const normalized = value?.trim();
  return normalized || undefined;
}
