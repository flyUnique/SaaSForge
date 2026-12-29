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
