/** Set an optional text filter after trimming surrounding whitespace. */
export function setOptionalTextParam(params: URLSearchParams, key: string, value?: string): void {
  const trimmed = value?.trim();
  if (trimmed) {
    params.set(key, trimmed);
  }
}
