import { describe, expect, it } from 'vitest';

import type { WorkflowStartField } from '../../shared/api/workflowManualStartApi';
import { buildStartInput, incompatibleStartPaths, StartFieldError } from './workflowStartInput';

const fields: WorkflowStartField[] = [
  { path: 'order.total', type: 'NUMBER', required: true, nullable: false, elementType: null },
  { path: 'order.accepted', type: 'BOOLEAN', required: true, nullable: true, elementType: null },
  { path: 'tags', type: 'LIST', required: false, nullable: false, elementType: 'STRING' }
];

describe('workflow manual start values', () => {
  it('requires review for a different scope, removed paths, item types and explicit null no longer supported', () => {
    const previous = { flowCode: 'first', metadataScope: 'APP' as const, fields };
    const draft = { 'order.total': '0', 'order.accepted': null, tags: '["a"]' };
    expect(incompatibleStartPaths(previous, { ...previous, flowCode: 'second' }, draft))
      .toEqual(['order.total', 'order.accepted', 'tags']);
    expect(incompatibleStartPaths(previous, { ...previous, metadataScope: 'TENANT' }, draft))
      .toEqual(['order.total', 'order.accepted', 'tags']);
    expect(incompatibleStartPaths(previous, { ...previous, fields: [
      { ...fields[0], required: false }, { ...fields[1], nullable: false }, { ...fields[2], elementType: 'NUMBER' }
    ] }, draft)).toEqual(['order.accepted', 'tags']);
    expect(incompatibleStartPaths(previous, { ...previous, fields: [] }, { ...draft, tags: '', 'order.accepted': undefined }))
      .toEqual(['order.total']);
  });

  it('preserves explicit false and null, omits absent optionals and maps paths to closed objects', () => {
    expect(buildStartInput(fields, { 'order.total': '0', 'order.accepted': 'false', extra: 'unused' })).toEqual({
      order: { total: 0, accepted: false }
    });
    expect(buildStartInput(fields, { 'order.total': '9.2', 'order.accepted': null, tags: '["blue"]' })).toEqual({
      order: { total: 9.2, accepted: null }, tags: ['blue']
    });
    expect(buildStartInput([], {})).toEqual({});
  });
  it.each(['100000000000000.01', '0.1234567890123456789', '1e-400', '-9007199254740991.4'])(
    'refuses a scalar changed by JSON serialization (%s)', raw => {
      expect(() => buildStartInput([fields[0]], { 'order.total': raw })).toThrow(/order.total.*精度/);
    }
  );

  it.each(['1e-400', '0.1234567890123456789', '9007199254740993', '1e400'])(
    'reports the position of changed or unsupported list numbers (%s) without repeating them', raw => {
      const field = { ...fields[2], elementType: 'NUMBER' as const };
      const invalid = () => buildStartInput([field], { tags: '[0, ' + raw + ', 2]' });
      expect(invalid).toThrow(/tags.*第 2 项.*精度/);
      expect(invalid).not.toThrow(raw);
    }
  );

  it('identifies the first invalid list item without echoing data or descending into nested entries', () => {
    const invalid = (tags: string) => () => buildStartInput([fields[2]], { tags });
    expect(invalid('["sample", null, 2]')).toThrow(/tags 第 2 项.*文本/);
    expect(invalid('["sample", {"v":3}]')).toThrow(/tags 第 2 项.*文本/);
    const long = '界'.repeat(1366);
    expect(invalid(JSON.stringify(['short', long]))).toThrow(/tags 第 2 项.*4096 字节/);
    expect(invalid(JSON.stringify(['short', long]))).not.toThrow(/界/);
    expect(invalid(JSON.stringify(Array(129).fill('a')))).toThrow(/129 项.*128 项/);
  });

  it('selects the original list item after escaped text, including a nested value or an overlong string', () => {
    const prefix = ' [ "😀, null", "a\\"],b", "\\u0061",\n  ';
    for (const token of ['null', 'false', '1.00e+2', '{"a":["]", 4],"a":true}', '"' + '界'.repeat(1366) + '"',
      '['.repeat(12000) + ']'.repeat(12000)]) {
      const tags = prefix + token + ', "keep" ]';
      try {
        buildStartInput([fields[2]], { tags });
        throw new Error('Expected a list validation error');
      } catch (cause) {
        expect(cause).toBeInstanceOf(StartFieldError);
        expect(cause).toMatchObject({ path: 'tags', selection: [prefix.length, prefix.length + token.length] });
        expect((cause as StartFieldError).message).toMatch(/第 4 项/);
      }
    }
  });

  it('reports an earlier precision error before a later type error', () => {
    const numeric = { ...fields[2], elementType: 'NUMBER' as const };
    expect(() => buildStartInput([numeric], { tags: '[10, 1e-400, false]' })).toThrow(/第 2 项.*精度/);
  });

  it('reports actual usage for the combined entry and byte limits', () => {
    const lists = ['a', 'b', 'c', 'd'].map(path => ({ ...fields[2], path }));
    const value = JSON.stringify(Array(128).fill('x'));
    expect(() => buildStartInput(lists, { a: value, b: value, c: value, d: value })).toThrow(/516 项.*512 项/);
    const tags = JSON.stringify(Array(8).fill('x'.repeat(4096)));
    expect(() => buildStartInput([fields[2]], { tags })).toThrow(/32802 字节.*32768 字节/);
  });

  it('counts a shared parent once and allows exactly 512 entries or 32768 bytes', () => {
    const lists = ['a', 'b', 'c', 'd'].map(path => ({ ...fields[2], path: 'group.' + path }));
    const full = JSON.stringify(Array(128).fill('x'));
    const draft = { 'group.a': full, 'group.b': full, 'group.c': full, 'group.d': JSON.stringify(Array(123).fill('x')) };
    expect(buildStartInput(lists, draft)).toHaveProperty('group.d', JSON.parse(draft['group.d']));
    expect(() => buildStartInput(lists, { ...draft, 'group.d': JSON.stringify(Array(124).fill('x')) })).toThrow(/513 项/);
    const values = [...Array(7).fill('x'.repeat(4096)), '界'.repeat(1354)];
    const tags = JSON.stringify(values);
    expect(new TextEncoder().encode(JSON.stringify({ tags: values }))).toHaveLength(32768);
    expect(buildStartInput([fields[2]], { tags })).toEqual({ tags: values });
    expect(() => buildStartInput([fields[2]], { tags: tags.replace('界', '界x') })).toThrow(/32769 字节/);
  });

  it('accepts equivalent exponent, fraction, sign and zero spellings', () => {
    const list = { ...fields[2], elementType: 'NUMBER' as const };
    expect(buildStartInput([fields[0], list], {
      'order.total': ' -123.4000e-01 ', tags: '[0, -0.0, 1e-7, 2.5, 10.00, 9.007199254740991e15]'
    })).toEqual({ order: { total: -12.34 }, tags: [0, -0, 1e-7, 2.5, 10, 9007199254740991] });
  });

  it.each([
    [{ 'order.total': '', 'order.accepted': 'true' }, /order.total/],
    [{ 'order.total': '9007199254740993', 'order.accepted': 'true' }, /order.total/],
    [{ 'order.total': '1.0', 'order.accepted': 'not boolean' }, /order.accepted/],
    [{ 'order.total': '3', 'order.accepted': null, tags: '[2]' }, /tags/],
    [{ 'order.total': '3', 'order.accepted': null, tags: 'null' }, /tags/],
    [{ 'order.total': '3', 'order.accepted': null, tags: '["unfinished' }, /tags/]
  ] as const)('rejects invalid values with the affected path', (values, message) => {
    expect(() => buildStartInput(fields, values)).toThrow(message);
  });
});
