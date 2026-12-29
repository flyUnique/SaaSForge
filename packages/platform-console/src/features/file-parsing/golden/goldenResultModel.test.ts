import { describe, expect, it } from 'vitest';
import { parseJsonSource } from '../../../shared/utils/jsonSource';
import { fixtureEntry } from '../diagnostics/diagnosticFixtures';
import { matchingSourceEntries, automaticDiagnostic, goldenFields, goldenFieldDiagnostics, diagnosticIdentity, findDiagnosticField, findDifferenceField } from './goldenResultModel';
import type { FileParseDebugOutcome } from '../../../entities/file-parsing/debugTypes';

describe('lossless field selection', () => {
  it('keeps exact numeric tokens and escaped full pointers across nested objects and table rows', () => {
    const rows = goldenFields(parseJsonSource('{"a/b":{"~x":9007199254740993123},"items":[{"amount":123.4500},{"amount":-1e-20}]}')).fields;
    expect(rows.find(row => row.pointer === '/a~1b/~0x')?.node.literal).toBe('9007199254740993123');
    expect(rows.find(row => row.pointer === '/items/0/amount')?.node.literal).toBe('123.4500');
    expect(rows.find(row => row.pointer === '/items/1/amount')?.node.literal).toBe('-1e-20');
  });
  it.each(['null', 'false', '9007199254740993123', '"value"'])('makes a %s root selectable', literal => {
    expect(goldenFields(parseJsonSource(literal)).fields.map(row => [row.pointer, row.node.literal])).toEqual([['', literal]]);
  });
  it('pages a large field tree without dropping access to the remaining rows', () => {
    const source = parseJsonSource('{"items":[1,2,3,4,5]}');
    expect(goldenFields(source, 0, 3)).toMatchObject({ hasMore: true, fields: [{ pointer: '' }, { pointer: '/items' }, { pointer: '/items/0' }] });
    expect(goldenFields(source, 3, 3).fields.map(row => row.pointer)).toEqual(['/items/1', '/items/2', '/items/3']);
  });
});

const evidence = '[{"target":"/amount","sourceArtifactId":"20","debugRawFileId":"900","sources":[{"providerPath":"/pages/0/blocks/0","blockId":"block"}]}]';
const candidate: FileParseDebugOutcome['candidates'][number] = { rootCode: 'root', sourceGroupId: null, sourceRefs: ['artifact:20'], value: parseJsonSource('{"fields":{"amount":"1280"},"fieldEvidence":'+evidence+'}'), evidence: parseJsonSource(evidence) };
const outcome: FileParseDebugOutcome = { completeness: 'PARTIAL_DEBUG', candidates: [candidate], issues: [], transformations: parseJsonSource('[]'), diagnostics: parseJsonSource('[]'), decisions: [], counts: { pageCount: 1, candidateCount: 1 } };
it('links only an owned direct field with matching root, raw source, native block and accepted state', () => {
  const accepted = { ...fixtureEntry(), layer: 'VALUE' as const, state: 'SUCCEEDED' };
  const field = goldenFields(candidate.value).fields.find(row => row.pointer === '/fields/amount')!;
  const other = { ...accepted, rootCode: 'other-root' };
  const failed = { ...accepted, location: 'failed-attempt', state: 'CONTENT_FAILURE' };
  const wrongRaw = { ...accepted, debugRawFileId: '901' };
  expect(goldenFieldDiagnostics(outcome, candidate, field, [other, failed, wrongRaw, accepted])).toEqual([accepted]);
});
it('does not infer a mapped field source from the same leaf name or a retained old evidence array', () => {
  const field = { pointer: '/amount', label: 'amount', depth: 1, node: parseJsonSource('1280'), container: false };
  expect(goldenFieldDiagnostics(outcome, candidate, field, [fixtureEntry()])).toEqual([]);
  const transformed = { ...outcome, transformations: parseJsonSource('[{"sourcePointer":"/other","targetPointer":"/fields/amount"}]') };
  const direct = goldenFields(candidate.value).fields.find(row => row.pointer === '/fields/amount')!;
  expect(goldenFieldDiagnostics(transformed, candidate, direct, [{ ...fixtureEntry(), state: 'SUCCEEDED' }])).toEqual([]);
});
it('uses execution and source identities rather than target alone when selecting an entry', () => {
  const entry = fixtureEntry();
  expect(diagnosticIdentity(entry)).not.toBe(diagnosticIdentity({ ...entry, location: 'other' }));
  expect(diagnosticIdentity(entry)).not.toBe(diagnosticIdentity({ ...entry, debugRawFileId: '901' }));
});

it('resolves differences against the actual single-value or ordered multi-candidate comparison contract', () => {
  expect(findDifferenceField(outcome, '/fields/amount')).toEqual({ candidateIndex: 0, pointer: '/fields/amount', offset: 0 });
  const multi = { ...outcome, candidates: [candidate, { ...candidate, rootCode: 'other' }] };
  expect(findDifferenceField(multi, '/1/fields/amount')).toEqual({ candidateIndex: 1, pointer: '/fields/amount', offset: 0 });
  expect(findDifferenceField(multi, '/01/fields/amount')).toBeNull();
  expect(findDifferenceField(multi, '/2/fields/amount')).toBeNull();
  expect(findDifferenceField(outcome, '/fields/missing')).toBeNull();
  const large = { ...outcome, candidates: [{ ...candidate, value: parseJsonSource(JSON.stringify(Object.fromEntries(Array.from({ length: 150 }, (_, i) => ['f'+i, i])))) }] };
  expect(findDifferenceField(large, '/f149')).toEqual({ candidateIndex: 0, pointer: '/f149', offset: 100 });
  expect(findDifferenceField(large, '/f149', 20)?.offset).toBe(140);
});

it('prefers the value layer from one source and never chooses between two source pages for one rule', () => {
  const anchor = fixtureEntry();
  const value = { ...anchor, layer: 'VALUE' as const };
  expect(automaticDiagnostic([anchor, value])).toBe(value);
  expect(automaticDiagnostic([value, { ...value, geometry: { ...value.geometry, pageIndex: 99 } }])).toBeUndefined();
  expect(automaticDiagnostic([anchor, { ...value, sourceArtifactId: '801' }])).toBeUndefined();
});

it('locates a direct field across pages only when the source proves a unique match', () => {
  const accepted = { ...fixtureEntry(), layer: 'VALUE' as const, state: 'SUCCEEDED' };
  const envelope = candidate.value.literal;
  const root = parseJsonSource('{"decoy":{"amount":0},"rows":[' + envelope + ']}');
  const locate = (value: typeof root) => findDiagnosticField(outcome, { ...candidate, value }, accepted, { root: value, prefix: '', limit: 3 });
  expect(locate(root)).toEqual({ pointer: '/rows/0/fields/amount', offset: 6 });
  expect(locate(parseJsonSource('[' + envelope + ',' + envelope + ']'))).toBeNull();
  expect(locate(parseJsonSource(envelope.replace('"900"', '"901"')))).toBeNull();
  expect(findDiagnosticField(outcome, candidate, accepted, {
    root: candidate.value.children.fields, prefix: '/fields', limit: 10
  })).toEqual({ pointer: '/fields/amount', offset: 0 });
});

it('checks the source namespace on each diagnostic page and preserves ambiguous matches', () => {
  const entries = [fixtureEntry(), { ...fixtureEntry(), target: '/code' }];
  expect(matchingSourceEntries(entries, { sourceKind: 'DEBUG_TECHNICAL_FILE', sourceId: '800' })).toEqual(entries);
  expect(matchingSourceEntries(entries, { sourceKind: 'DEBUG_TECHNICAL_FILE', sourceId: '900' })).toEqual(entries);
  expect(matchingSourceEntries(entries, { sourceKind: 'DEBUG_SOURCE', sourceId: '20' })).toEqual(entries);
  expect(matchingSourceEntries(entries, { sourceKind: 'ARTIFACT', sourceId: '10' })).toEqual(entries);
  expect(matchingSourceEntries(entries, { sourceKind: 'ARTIFACT', sourceId: '800' })).toEqual([]);
  expect(matchingSourceEntries(entries, { sourceKind: 'GROUP', sourceId: '10' })).toEqual([]);
  expect(matchingSourceEntries(entries, { sourceKind: 'DEBUG_TECHNICAL_FILE', sourceId: '20' })).toEqual([]);
});
