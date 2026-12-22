import { expect, it } from 'vitest';
import { sourceEditorEntry } from './jsonSourceEditorModel';
import { schemaEntryErrors } from './jsonSchemaEditorModel';
it('checks integer and numeric boundaries without rounding source tokens', () => {
  expect(
    schemaEntryErrors(
      { type: 'integer' },
      sourceEditorEntry('1.0000000000000000001')
    )
  ).not.toEqual([]);
  expect(
    schemaEntryErrors({ type: 'integer' }, sourceEditorEntry('1e-10000'))
  ).not.toEqual([]);
  expect(
    schemaEntryErrors({ type: 'integer' }, sourceEditorEntry('100e-2'))
  ).toEqual([]);
  expect(
    schemaEntryErrors(
      { type: 'number', minimum: 1 },
      sourceEditorEntry('0.99999999999999999999')
    )
  ).not.toEqual([]);
  expect(
    schemaEntryErrors(
      { type: 'number', exclusiveMaximum: 1 },
      sourceEditorEntry('1')
    )
  ).not.toEqual([]);
});
it('compares literal constraints by JSON value and enforces enum even for nullable values', () => {
  expect(
    schemaEntryErrors({ type: 'number', const: 1 }, sourceEditorEntry('1.0'))
  ).toEqual([]);
  expect(
    schemaEntryErrors(
      { type: 'object', const: { a: 1, b: true } },
      sourceEditorEntry('{"b":true,"a":1.00}')
    )
  ).toEqual([]);
  expect(
    schemaEntryErrors(
      { type: ['string', 'null'], enum: ['yes'] },
      sourceEditorEntry('null')
    )
  ).not.toEqual([]);
});
it('accepts numeric whitespace consistently in ordinary, enum and const validation', () => {
  for (const value of ['1 ', ' 1', ' 1.0 ']) {
    const entry = { type: 'NUMBER' as const, value };
    expect(schemaEntryErrors({ type: 'number', minimum: 0 }, entry)).toEqual(
      []
    );
    expect(schemaEntryErrors({ type: 'number', enum: [1] }, entry)).toEqual([]);
    expect(schemaEntryErrors({ type: 'number', const: 1 }, entry)).toEqual([]);
  }
});
it('uses original high precision Schema boundaries rather than rounded transport values', async () => {
  const { parseJsonSchemaSource } = await import(
    '../../utils/jsonSchemaSource'
  );
  const { parseJsonSource } = await import('../../utils/jsonSource');
  const schema = parseJsonSchemaSource(
    parseJsonSource('{"type":"number","minimum":0.123456789012345678901}')
  );
  expect(
    schemaEntryErrors(schema, sourceEditorEntry('0.123456789012345678901'))
  ).toEqual([]);
  expect(
    schemaEntryErrors(schema, sourceEditorEntry('0.123456789012345678900'))
  ).not.toEqual([]);
});

it.each([
  { types: ['string', 'number'], value: '42' },
  { types: ['number', 'string'], value: '"kept"' },
  { types: ['integer', 'number'], value: '1.5' },
  { types: ['integer', 'string'], value: '"kept"' },
  { types: ['object', 'array'], value: '[]' },
  { types: ['null', 'boolean'], value: 'false' },
  { types: ['null', 'string'], value: 'null' },
  { types: ['null'], value: 'null' }
])('accepts every compatible declared union branch: %j', ({ types, value }) => {
  expect(schemaEntryErrors({ type: types }, sourceEditorEntry(value))).toEqual([]);
});

it.each([
  { types: ['string', 'number'], value: 'true' },
  { types: ['integer', 'null'], value: '1.5' },
  { types: ['null'], value: '42' },
  { types: ['integer', 'string'], value: 'false' }
])('rejects values outside the declared type union: %j', ({ types, value }) => {
  expect(schemaEntryErrors({ type: types }, sourceEditorEntry(value))).not.toEqual([]);
});

it.each([
  { schema: { type: ['null', 'number'], enum: [1] }, value: 'null' },
  { schema: { type: ['string', 'number'], const: 'kept' }, value: '42' }
])('retains enum and const constraints across a type union: %j', ({ schema, value }) => {
  expect(schemaEntryErrors(schema, sourceEditorEntry(value))).not.toEqual([]);
});

it.each([
  { schema: { type: 'object', oneOf: [true, false] }, value: '{}' },
  { schema: { type: 'object', oneOf: [{ required: ['a'] }, { anyOf: [{ required: ['b'] }, { required: ['c'] }] }] }, value: '{"a":1}' }
])('defers unsupported oneOf decisions without treating partial validation as a wildcard match: %j', ({ schema, value }) => {
  expect(schemaEntryErrors(schema, sourceEditorEntry(value))).toEqual([]);
});

it('leaves valid anyOf composition to authoritative server validation', () => {
  expect(schemaEntryErrors({ anyOf: [{ type: 'string' }, { type: 'number' }] }, sourceEditorEntry('42'))).toEqual([]);
});
