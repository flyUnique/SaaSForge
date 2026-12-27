import { expect, it } from 'vitest';
import { canonicalJsonSource, canonicalJsonValue } from './canonicalJsonValue';

it('applies one expansion budget to numbers across the entire sorted tree', () => {
  const data = { z: -0.01, a: [1, -200] };
  expect(canonicalJsonValue(data, 10)).toBe('{"a":[1,-200],"z":-0.01}');
  expect(() => canonicalJsonValue(data, 9)).toThrow('数值展开');
  expect(() => canonicalJsonValue({ value: Infinity })).toThrow('精度');
  expect(() => canonicalJsonValue(9007199254740992)).toThrow('精度');
  expect(canonicalJsonValue({ rawJSON: '123' })).toBe('{"rawJSON":"123"}');
});

const json = JSON as JSON & { rawJSON?: (source: string) => unknown };
it.runIf(json.rawJSON)('canonicalizes exact raw decimal tokens without using floating point', () => {
  const raw = json.rawJSON!;
  const data = [raw('9007199254740993'), raw('-0.0012500'), raw('12.30e4'), raw('1.25e-2'), raw('0e18')];
  expect(canonicalJsonValue(data)).toBe('[9007199254740993,-0.00125,123000,0.0125,0]');
  expect(() => canonicalJsonValue(raw('1e300000'), 262144)).toThrow('数值展开');
});

it('compares exact numeric sources, object keys and decoded string literals without changing array order', () => {
  const source = String.raw`{"z":[9007199254740993,0.01234567890123456789e1,1.2e-2,true,null],"a":"\u4e2d"}`;
  const expected = '{"a":"中","z":[9007199254740993,0.1234567890123456789,0.012,true,null]}';
  expect(canonicalJsonSource(source)).toBe(expected);
  expect(canonicalJsonSource(source.replace('993', '992'))).not.toBe(expected);
  expect(canonicalJsonSource(source.replace('789e1', '788e1'))).not.toBe(expected);
  expect(canonicalJsonSource('{"__proto__":{},"rawJSON":"4"}')).toBe('{"__proto__":{},"rawJSON":"4"}');
  expect(() => canonicalJsonSource('{"n":1,"n":1}')).toThrow('Duplicate');
  expect(() => canonicalJsonSource('[1e4,0.01]', 8)).toThrow('数值展开');
});
