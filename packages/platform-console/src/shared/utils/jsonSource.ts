import { canSerializeJsonNumber, JsonNumberPrecisionError } from './jsonNumber';

/** Empty selects the full document. Individual wire contracts bound the length. */
export function isJsonPointer(value: string): boolean {
  return value === '' || (value.startsWith('/') && !/~(?![01])/.test(value));
}

/** The original tokens remain authoritative even for arbitrary-precision JSON numbers. */
export type JsonSourceNode = {
  literal: string;
  children: Record<string, JsonSourceNode>;
  /** Source order, including duplicate members when explicitly allowed. */
  entries: Array<{ key: string; value: JsonSourceNode }>;
};
export class DuplicateJsonKeyError extends Error {
  constructor() { super('Duplicate JSON key'); this.name = 'DuplicateJsonKeyError'; }
}

export function parseJsonSource(json: string, rejectDuplicateKeys = true): JsonSourceNode {
  // A source-only editor can keep numbers with arbitrary precision.
  return readJson(json, rejectDuplicateKeys, false).source;
}

/** JSON destined for a JS value and a later JSON.stringify must survive that projection. */
export function parseJsonForSubmission(json: string): unknown {
  return readJson(json, true, true).value;
}

export function jsonSubmissionError(error: unknown, fallback: string): string {
  if (error instanceof DuplicateJsonKeyError) return 'JSON 字段名不能重复，请检查后重试。';
  if (error instanceof JsonNumberPrecisionError) return error.message;
  return fallback;
}

function readJson(json: string, rejectDuplicateKeys: boolean, checkNumbers: boolean) {
  // Validate the entire grammar before walking the original tokens.
  const value: unknown = JSON.parse(json);
  let position = 0;
  const space = () => { while (/\s/.test(json[position] ?? '') && position < json.length) position++; };
  const string = () => {
    const start = position++;
    while (position < json.length) {
      const char = json[position++];
      if (char === '\\') position++;
      else if (char === '"') break;
    }
    return JSON.parse(json.slice(start, position)) as string;
  };
  const read = (): JsonSourceNode => {
    space();
    const start = position, first = json[position];
    const children: Record<string, JsonSourceNode> = Object.create(null);
    const entries: JsonSourceNode['entries'] = [];
    if (first === '{' || first === '[') {
      position++; space();
      const close = first === '{' ? '}' : ']';
      while (json[position] !== close) {
        let key = String(entries.length);
        if (first === '{') { key = string(); space(); position++; }
        if (rejectDuplicateKeys && Object.prototype.hasOwnProperty.call(children, key)) throw new DuplicateJsonKeyError();
        const value = read();
        children[key] = value; entries.push({ key, value });
        space(); if (json[position] === ',') { position++; space(); }
      }
      position++;
    } else if (first === '"') string();
    else {
      const token = /^(?:true|false|null|-?(?:0|[1-9]\d*)(?:\.\d+)?(?:[eE][+-]?\d+)?)/.exec(json.slice(position))?.[0];
      if (!token) throw new SyntaxError('Invalid JSON source');
      if (checkNumbers && /^[-0-9]/.test(token) && !canSerializeJsonNumber(token, Number(token))) {
        throw new JsonNumberPrecisionError();
      }
      position += token.length;
    }
    return { children, entries, literal: json.slice(start, position) };
  };
  return { source: read(), value };
}
