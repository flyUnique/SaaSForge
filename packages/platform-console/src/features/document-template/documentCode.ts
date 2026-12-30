// Match the document service's String.trim() without changing case or dropping non-ASCII spaces.
export function trimDocumentText(input: string) {
  let start = 0;
  let end = input.length;
  while (start < end && input.charCodeAt(start) <= 32) start++;
  while (end > start && input.charCodeAt(end - 1) <= 32) end--;
  return input.slice(start, end);
}

export function documentCodeError(code: string) {
  return /^[A-Za-z0-9_-]+$/.test(code) ? undefined : '编码只能包含字母、数字、下划线和短横线';
}

// Matches DocumentTemplateIdentity.resourceCode(). Both lengths count UTF-16 code units.
export function documentResourceCode(code: string, version: string) {
  return `${code.length}:${code}${version.length}:${version};`;
}

export function documentResourceLabel(value: string) {
  const part = (offset: number) => {
    const separator = value.indexOf(':', offset);
    const size = Number(value.slice(offset, separator));
    if (separator < offset + 1 || !Number.isInteger(size) || size < 1 || size > 64) return;
    return { text: value.slice(separator + 1, separator + 1 + size), next: separator + 1 + size };
  };
  const code = part(0);
  const version = code && part(code.next);
  if (!code || !version || documentResourceCode(code.text, version.text) !== value) return value;
  return `${code.text} / ${version.text}`;
}
