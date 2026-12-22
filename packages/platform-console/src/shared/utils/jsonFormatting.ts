const jsonToken = /"(?:\\[\s\S]|[^"\\])*"|-?(?:0|[1-9]\d*)(?:\.\d+)?(?:[eE][+-]?\d+)?|true|false|null|[{}[\],:]/g;

/** UTF-16 selections in a validated JSON array, excluding surrounding whitespace and separators. */
export function jsonArrayItemRanges(json: string): [number, number][] {
  const ranges: [number, number][] = [];
  let depth = 0;
  let start = -1;
  for (const match of json.matchAll(jsonToken)) {
    const token = match[0];
    if (depth === 1 && token !== ',' && token !== ']') start = match.index;
    if (token === '[' || token === '{') depth++;
    if (token === ']' || token === '}') depth--;
    if (depth === 1 && start >= 0) {
      ranges.push([start, match.index + token.length]);
      start = -1;
    }
  }
  return ranges;
}

/** Read-only snapshots may contain free text, incomplete fragments or very large number literals. */
export function formatJsonPreview(text: string): string {
  try { JSON.parse(text); }
  catch { return text; }
  return formatJsonWhitespace(text);
}

/** Validated JSON only: copy every token verbatim and adjust whitespace outside strings. */
export function formatJsonWhitespace(json: string): string {
  const tokens = json.match(jsonToken) ?? [];
  let formatted = '', depth = 0;
  // Bound indentation overhead for deeply nested snapshots.
  const newline = () => `\n${'  '.repeat(Math.min(depth, 32))}`;
  tokens.forEach((token, index) => {
    if (token === '{' || token === '[') {
      formatted += token;
      ++depth;
      if (tokens[index + 1] !== (token === '{' ? '}' : ']')) formatted += newline();
    } else if (token === '}' || token === ']') {
      --depth;
      if (tokens[index - 1] !== (token === '}' ? '{' : '[')) formatted += newline();
      formatted += token;
    } else if (token === ',') formatted += token + newline();
    else formatted += token === ':' ? ': ' : token;
  });
  return formatted;
}
