import { expect, it } from 'vitest';

import { formatJsonPreview, formatJsonWhitespace } from './jsonFormatting';

it('formats snapshots without coercing numbers, removing repeated keys or changing escapes', () => {
  const raw = String.raw`{"n":0.123456789012345678901,"n":9007199254740993,"word":"\u0031\"{ }","list":[1.00e-003]}`;
  expect(formatJsonPreview(raw)).toBe(String.raw`{
  "n": 0.123456789012345678901,
  "n": 9007199254740993,
  "word": "\u0031\"{ }",
  "list": [
    1.00e-003
  ]
}`);
  for (const text of ['not JSON', 'x: [1, 2]', '{"truncated":', '', '[]', 'null']) {
    expect(formatJsonPreview(text)).toBe(text);
  }
});

it('bounds indentation growth when a source contains deeply nested arrays', () => {
  const raw = '['.repeat(1000) + '9007199254740993' + ']'.repeat(1000);
  const formatted = formatJsonWhitespace(raw);
  expect(formatted.length).toBeLessThan(raw.length * 100);
  expect(formatted.replace(/\s/g, '')).toBe(raw);
});
