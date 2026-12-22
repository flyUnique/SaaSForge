import { expect, it } from 'vitest';
import { DuplicateJsonKeyError, parseJsonForSubmission, parseJsonSource } from './jsonSource';
import { JsonNumberPrecisionError } from './jsonNumber';

it('distinguishes source-only values from numbers that must round-trip through JSON.stringify', () => {
  for (const raw of ['1e309', '1e-400', '-9007199254740993', '0.000000000000000000100000000000000001']) {
    const input = `{"items":[{"numeric":${raw}}]}`;
    expect(parseJsonSource(input).literal).toBe(input);
    expect(() => parseJsonForSubmission(input)).toThrow(JsonNumberPrecisionError);
  }
  expect(JSON.stringify(parseJsonForSubmission('0.00000000000000000010000000000000001'))).toBe('1.0000000000000001e-19');
  expect(parseJsonForSubmission('{"items":[-1.234e02,"1e-400",9007199254740991,true,null]}')).toEqual({
    items: [-123.4, '1e-400', 9007199254740991, true, null]
  });
  expect(() => parseJsonForSubmission('{"n":1,"\\u006e":2}')).toThrow(DuplicateJsonKeyError);
  expect(() => parseJsonForSubmission('plain text')).toThrow(SyntaxError);
});

it('retains numeric tokens and escaped strings in nested arrays without interpreting their precision', () => {
  const tree = parseJsonSource(String.raw`{"ids":[9007199254740992,9007199254740993],"amount":0.123456789012345678901,"exponent":1.2300e+004,"text":"\u0031\\9007199254740993"}`);
  expect(tree.children.ids.children['0'].literal).toBe('9007199254740992');
  expect(tree.children.ids.children['1'].literal).toBe('9007199254740993');
  expect(tree.children.amount.literal).toBe('0.123456789012345678901');
  expect(tree.children.exponent.literal).toBe('1.2300e+004');
  expect(tree.children.text.literal).toBe(String.raw`"\u0031\\9007199254740993"`);
});
it('keeps source order and protects magic object keys', () => {
  const tree = parseJsonSource('{"10":1,"2":2,"__proto__":{"value":9007199254740993}}');
  expect(tree.entries.map(entry => entry.key)).toEqual(['10', '2', '__proto__']);
  expect(tree.children.__proto__.children.value.literal).toBe('9007199254740993');
  expect(Object.getPrototypeOf(tree.children)).toBeNull();
});
it('rejects malformed, trailing, and duplicate input unless duplicate retention is explicitly requested', () => {
  expect(() => parseJsonSource('1 true')).toThrow(SyntaxError);
  expect(() => parseJsonSource('{"x":}')).toThrow(SyntaxError);
  expect(() => parseJsonSource('{"a":1,"\\u0061":2}')).toThrow(DuplicateJsonKeyError);
  expect(parseJsonSource('{"a":1,"a":2}', false).entries.map(entry => entry.value.literal)).toEqual(['1', '2']);
});
