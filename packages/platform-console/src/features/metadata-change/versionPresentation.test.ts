import { expect, it } from 'vitest';
import { chronologicalVersions, contentFields, fieldLabel, formatField, parseContent } from './versionPresentation';
import type { MetadataRevision } from '../../entities/metadata-change/types';

it('keeps absent values distinct from null and empty strings even with a resource formatter', () => {
  const presentation = { fields: [{ path: '/mode', label: '模式', formatValue: (value: unknown) => `模式：${String(value)}` }] };
  expect(formatField(undefined, '/mode', presentation)).toBe('（不存在）');
  expect(formatField(null, '/mode', presentation)).toBe('空值');
  expect(formatField('', '/other')).toBe('（空文本）');
});
it('preserves unknown nested arrays, empty containers and JSON pointer escaping', () => {
  expect(contentFields({ 'a/b': { '~key': false }, entries: [{ value: 1 }], empty: {} })).toEqual([
    { path: '/a~1b/~0key', label: 'a/b / ~key', value: '否' },
    { path: '/entries', label: 'entries', value: '[\n  {\n    "value": 1\n  }\n]' },
    { path: '/empty', label: 'empty', value: '{}' }
  ]);
  expect(parseContent('not JSON')).toEqual({ value: 'not JSON', formatted: 'not JSON', valid: false });
});
it('uses the closest field label for changed properties without formatting a child as its parent', () => {
  const presentation = { fields: [
    { path: '/config', label: '配置', formatValue: () => '父项' },
    { path: '/config/rules', label: '匹配规则' },
    { path: '/config/rules/enabled', label: '启用匹配' }
  ] };
  expect(fieldLabel('/config/rules/enabled', presentation)).toBe('启用匹配');
  expect(fieldLabel('/config/rules/a~1b/~0key', presentation)).toBe('匹配规则 / a/b / ~key');
  expect(fieldLabel('/configuration/mode', presentation)).toBe('configuration / mode');
  expect(fieldLabel('/config/mode', presentation)).toBe('配置 / mode');
  expect(formatField('A', '/config/mode', presentation)).toBe('A');
});
it('orders large version numbers without loss of precision', () => {
  const base = { identity: { scope: 'APP' as const, resourceType: 'CUSTOM', resourceKey: 'one' }, changedAt: '', current: false, canRestore: false };
  const versions: MetadataRevision[] = [
    { ...base, id: '3', versionNo: '9007199254740993' },
    { ...base, id: '1', versionNo: '10' },
    { ...base, id: '2', versionNo: '9007199254740992' }
  ];
  expect(chronologicalVersions(versions).map(row => row.id)).toEqual(['1', '2', '3']);
});
it('preserves adjacent unsafe integers and high precision numeric lexemes in content and differences', () => {
  const json = '{"before":9007199254740992,"after":9007199254740993,"decimal":0.12345678901234567890123456789,"exponent":1.2300e+004,"values":[9007199254740993,1.234567890123456789e-10]}';
  const content = parseContent(json);
  expect(content.valid).toBe(true);
  expect(contentFields(content.value)).toEqual([
    { path: '/before', label: 'before', value: '9007199254740992' },
    { path: '/after', label: 'after', value: '9007199254740993' },
    { path: '/decimal', label: 'decimal', value: '0.12345678901234567890123456789' },
    { path: '/exponent', label: 'exponent', value: '1.2300e+004' },
    { path: '/values', label: 'values', value: '[\n  9007199254740993,\n  1.234567890123456789e-10\n]' }
  ]);
  expect(content.formatted).toBe('{\n  "before": 9007199254740992,\n  "after": 9007199254740993,\n  "decimal": 0.12345678901234567890123456789,\n  "exponent": 1.2300e+004,\n  "values": [\n    9007199254740993,\n    1.234567890123456789e-10\n  ]\n}');
  expect(formatField(parseContent('9007199254740992').value, '/id')).toBe('9007199254740992');
  expect(formatField(parseContent('9007199254740993').value, '/id')).toBe('9007199254740993');
  expect(formatField(parseContent('0.12345678901234567890123456789').value, '/amount')).toBe('0.12345678901234567890123456789');
});
it('changes only whitespace outside strings when formatting raw JSON', () => {
  const source = String.raw`{"10": 1.0, "2":-0, "digits":"9007199254740993", "escaped":"\u0031\n\"x\\", "separator":"[,] {}: 1e10", "nested":{}}`;
  const content = parseContent(source);
  expect(content.valid).toBe(true);
  expect(content.formatted).toBe(String.raw`{
  "10": 1.0,
  "2": -0,
  "digits": "9007199254740993",
  "escaped": "\u0031\n\"x\\",
  "separator": "[,] {}: 1e10",
  "nested": {}
}`);
  expect(contentFields(content.value)).toContainEqual({ path: '/escaped', label: 'escaped', value: '1\n"x\\' });
});
it('uses overview summaries without hiding equal-sized array changes in comparisons', () => {
  const presentation = { fields: [{ path: '/datasets', label: '数据集', summarizeValue: (value: unknown) => `${(value as unknown[]).length} 个绑定` }] };
  const before = [{ versionId: '9007199254740992' }];
  const after = [{ versionId: '9007199254740993' }];
  expect(contentFields({ datasets: before }, presentation)[0].value).toBe('1 个绑定');
  expect(formatField(before, '/datasets', presentation)).toContain('9007199254740992');
  expect(formatField(after, '/datasets', presentation)).toContain('9007199254740993');
  expect(formatField(before, '/datasets', presentation)).not.toBe(formatField(after, '/datasets', presentation));
});
