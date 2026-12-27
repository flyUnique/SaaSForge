import { expect, it } from 'vitest';
import { canonicalJsonValue } from './canonicalJsonValue';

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
