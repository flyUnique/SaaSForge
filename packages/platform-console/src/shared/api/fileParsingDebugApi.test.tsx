import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import * as api from './fileParsingApi';
import { JsonValueEditor } from '../ui/JsonEditor/JsonValueEditor';
import type { FileParseGoldenAssertions } from '../../entities/file-parsing/types';
import { clearAuthSession, setAuthSession } from './authSessionStorage';

const hash = 'a'.repeat(64);
const exact = '{"n":9007199254740993.01,"nested":[0.123456789012345678901,{"e":1.234567890123456789e+80}]}';
const assertions: FileParseGoldenAssertions = { ignoredPaths: [], decimalTolerances: { '/n': '0.000000000000000000123' }, arrayKeys: {}, requiredPaths: [], absentPaths: [], canonicalDatePaths: [], expectedErrorCode: null, maximumDifferences: 100, expectedPageCount: null, expectedCandidateCount: null };
const source = { sourceRequestId: '9007199254740993', roots: [{ groupId: '2', rootCode: 'root:2', pageArtifactIds: ['3'], replayArtifactIds: ['4'] }] };
const revision = { revisionId: '5', caseId: '6', revisionNo: 1, previousRevisionId: null, source, sourceDigest: hash, expectedDigest: hash, actionAt: '2026-10-28T01:00:00Z' };
const caseRecord = { caseId: '6', code: 'sample', description: 'sample case', tags: [], currentRevisionId: '5', archived: false, versionNo: '9007199254740993', createdAt: 'now', updatedAt: 'now' };
const target = { side: 'CANDIDATE' as const, kind: 'DRAFT_SNAPSHOT' as const, versionId: '9007199254740993', rowVersion: '9007199254740994', contentHash: hash, templates: [{ useCaseCode: 'ocr-structured', templateId: '9007199254740995', metadataScope: 'TENANT' as const }] };
const run = { runId: '7', asyncJobId: '17', mode: 'RULE_REPLAY', state: 'COMPLETED', frozenDigest: hash,
  resumeFromRunId: null, reuseDepth: 0, caseCount: 1, passCount: 0, failCount: 1, errorCount: 0, cancelledCount: 0,
  outputBytes: '9007199254740993', createdAt: 'now', deadline: 'later', completedAt: 'done',
  selections: [{ caseOrder: 0, revisionId: '5', sourceRequestId: '9007199254740993', targets: [{ ...target, profileId: '27', planDigest: hash }] }] };
const runCase = { runCaseId: '9007199254740994', revisionId: '5', caseOrder: 0, state: 'FAIL', attempt: 1,
  nextRunAt: null, reusedFromRunCaseId: null, outputBytes: '9007199254740995', resultAvailable: true, errorCode: null };
const wire = (data: string) => new Response(`{"success":true,"data":${data}}`, { headers: { 'Content-Type': 'application/json' } });
const revisionWire = () => wire(JSON.stringify({ ...revision, assertions }).replace('"0.000000000000000000123"', '0.000000000000000000123'));
afterEach(() => { cleanup(); clearAuthSession(); vi.unstubAllGlobals(); });

describe('Golden shared API source contract', () => {
  it('loads one authenticated no-store Run snapshot with exact string IDs and caller cancellation', async () => {
    setAuthSession({ accessToken: 'snapshot-token', refreshToken: 'refresh', sessionId: '1',
      accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshTokenExpiresAt: '2099-01-01T00:00:00Z' });
    const runId = '9007199254740993';
    const fetcher = vi.fn().mockResolvedValue(wire(JSON.stringify({ run: { ...run, runId }, cases: [runCase] })));
    vi.stubGlobal('fetch', fetcher);
    const controller = new AbortController();
    const snapshot = await api.getFileParseDebugRunSnapshot(runId, controller.signal);
    expect(snapshot.run.runId).toBe('9007199254740993');
    expect(snapshot.cases[0]).toEqual(runCase);
    expect(fetcher).toHaveBeenCalledOnce();
    expect(fetcher.mock.calls[0][0]).toBe('/api/v1/file-parsing/debug/runs/9007199254740993/snapshot');
    expect(fetcher.mock.calls[0][1].method ?? 'GET').toBe('GET');
    expect(fetcher.mock.calls[0][1]).toMatchObject({ cache: 'no-store', signal: controller.signal });
    expect(new Headers(fetcher.mock.calls[0][1].headers).get('Authorization')).toBe('Bearer snapshot-token');
  });

  it.each([
    ['numeric Run ID', { run: { ...run, runId: 7 }, cases: [] }],
    ['numeric RunCase ID', { run, cases: [{ ...runCase, runCaseId: 8 }] }],
    ['numeric revision ID', { run, cases: [{ ...runCase, revisionId: 5 }] }],
    ['numeric output bytes', { run, cases: [{ ...runCase, outputBytes: 0 }] }],
    ['missing result availability', { run, cases: [{ ...runCase, resultAvailable: null }] }],
    ['oversized case list', { run, cases: Array.from({ length: 101 }, () => runCase) }],
    ['null case list', { run, cases: null }],
    ['missing case list', { run }],
    ['invalid Run state', { run: { ...run, state: 'UNKNOWN' }, cases: [] }]
  ])('rejects malformed snapshot metadata without fallback requests: %s', async (_name, snapshot) => {
    const fetcher = vi.fn().mockResolvedValue(wire(JSON.stringify(snapshot)));
    vi.stubGlobal('fetch', fetcher);
    await expect(api.getFileParseDebugRunSnapshot('7')).rejects.toThrow('Invalid API response');
    expect(fetcher).toHaveBeenCalledOnce();
  });

  it('refuses a snapshot for a different Run identity without fallback requests', async () => {
    const fetcher = vi.fn().mockResolvedValue(wire(JSON.stringify({ run: { ...run, runId: '8' }, cases: [] })));
    vi.stubGlobal('fetch', fetcher);
    await expect(api.getFileParseDebugRunSnapshot('7')).rejects.toThrow('different selection');
    expect(fetcher).toHaveBeenCalledOnce();
  });

  it('preserves HTTP numeric bytes through expected decode, structured edit and immutable revision write', async () => {
    const requests: RequestInit[] = [];
    vi.stubGlobal('fetch', vi.fn((_url: string, init: RequestInit) => { requests.push(init); return Promise.resolve(init.method === 'POST' ? revisionWire() : wire(exact)); }));
    const expected = await api.getFileParseDebugExpected('5');
    let edited = expected.literal;
    render(<JsonValueEditor mode="source" label="Golden" value={edited} onChange={value => { edited = value; }} />);
    fireEvent.change(screen.getByLabelText('Golden值 1.1'), { target: { value: '9007199254740993.02' } });
    const saved = await api.appendFileParseDebugRevision('6', { expectedVersion: '9007199254740993', source, captureMode: 'RULE_REPLAY', expected: edited, assertions });
    expect(saved.assertions.decimalTolerances['/n']).toBe('0.000000000000000000123');
    expect(requests[1].body).toContain('"expected":{"n":9007199254740993.02,"nested":[0.123456789012345678901,{"e":1.234567890123456789e+80}]}');
    expect(requests[1].body).toContain('"decimalTolerances":{"/n":0.000000000000000000123}');
    expect(requests[1].body).toContain('"expectedVersion":"9007199254740993"');
    expect(requests[1].body).not.toContain('"actorId"');
  });

  it('rejects numeric metadata IDs, ambiguous expected JSON, and invalid decimal tolerance before submit', async () => {
    const fetcher = vi.fn().mockResolvedValue(wire(JSON.stringify({ ...caseRecord, caseId: 6 })));
    vi.stubGlobal('fetch', fetcher);
    await expect(api.getFileParseDebugCase('6')).rejects.toThrow();
    const append = { expectedVersion: '1', source, captureMode: 'RULE_REPLAY' as const, expected: '{"n":1,"n":2}', assertions };
    await expect(api.appendFileParseDebugRevision('6', append)).rejects.toThrow();
    await expect(api.appendFileParseDebugRevision('6', { ...append, expected: 'null', assertions: { ...assertions, decimalTolerances: { '/n': '1, "injected": true' } } })).rejects.toThrow();
    expect(fetcher).toHaveBeenCalledTimes(1);
  });

  it('keeps exact expected/actual difference values and technical ERROR separate from FAIL', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(wire(`{"schemaVersion":"file-parse-debug-diff/v2","candidateGolden":{"status":"FAIL","differences":[{"path":"/n","reason":"DECIMAL","expectedKind":"NUMBER","actualKind":"NUMBER","expected":9007199254740993.01,"actual":9007199254740993.02}],"truncated":true,"errorCode":null},"baselineGolden":{"status":"ERROR","differences":[],"truncated":false,"errorCode":"DEBUG_OCR_OUTCOME_UNKNOWN"}}`)));
    const diff = await api.getFileParseDebugDiff('7', '8');
    expect(diff.schemaVersion).toBe('file-parse-debug-diff/v2');
    expect(diff.candidateGolden.differences[0]).toMatchObject({ expectedKind: 'NUMBER', actualKind: 'NUMBER' });
    expect(diff.candidateGolden.differences[0].expected.literal).toBe('9007199254740993.01');
    expect(diff.candidateGolden.differences[0].actual.literal).toBe('9007199254740993.02');
    expect(diff.candidateGolden.truncated).toBe(true);
    expect(diff.baselineGolden?.status).toBe('ERROR');
    expect(diff.baselineGolden?.errorCode).toBe('DEBUG_OCR_OUTCOME_UNKNOWN');
    expect(diff.baselineCandidate).toBeUndefined();
  });

  it.each([
    ['MISSING', 'null'], ['NULL', 'null'], ['OBJECT', 'null'], ['ARRAY', 'null'],
    ['STRING', '"value"'], ['NUMBER', '123.4500'], ['BOOLEAN', 'false'],
    ['STRING', 'null'], ['NUMBER', 'null'], ['BOOLEAN', 'null']
  ])('retains v2 %s snapshots without guessing what JSON null means', async (kind, literal) => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(wire(`{"schemaVersion":"file-parse-debug-diff/v2","candidateGolden":{"status":"FAIL","truncated":false,"errorCode":null,"differences":[{"path":"/value","reason":"VALUE","expectedKind":"${kind}","actualKind":"NULL","expected":${literal},"actual":null}]}}`)));
    const difference = (await api.getFileParseDebugDiff('7', '8')).candidateGolden.differences[0];
    expect(difference.expectedKind).toBe(kind);
    expect(difference.expected.literal).toBe(literal);
    expect(difference.actualKind).toBe('NULL');
  });

  it('marks versionless immutable differences as unrecorded without inferring types', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(wire('{"candidateGolden":{"status":"FAIL","truncated":false,"errorCode":null,"differences":[{"path":"/pages","reason":"VALUE","expected":null,"actual":null},{"path":"/n","reason":"VALUE","expected":9007199254740993.01,"actual":123.4500}]}}')));
    const diff = await api.getFileParseDebugDiff('7', '8');
    expect(diff.schemaVersion).toBeUndefined();
    expect(diff.candidateGolden.differences[0]).toMatchObject({ expectedKind: 'UNRECORDED', actualKind: 'UNRECORDED' });
    expect(diff.candidateGolden.differences[1]).toMatchObject({ expectedKind: 'UNRECORDED', actualKind: 'UNRECORDED' });
    expect(diff.candidateGolden.differences[1].expected.literal).toBe('9007199254740993.01');
  });

  it.each([
    ['missing expected kind', '"actualKind":"NULL",', 'null', 'null'],
    ['missing actual kind', '"expectedKind":"NULL",', 'null', 'null'],
    ['unknown kind', '"expectedKind":"UNKNOWN","actualKind":"NULL",', 'null', 'null'],
    ['unrecorded wire kind', '"expectedKind":"UNRECORDED","actualKind":"NULL",', 'null', 'null'],
    ['missing with a value', '"expectedKind":"MISSING","actualKind":"NULL",', '1', 'null'],
    ['null with a value', '"expectedKind":"NULL","actualKind":"NULL",', '"value"', 'null'],
    ['object with an inline object', '"expectedKind":"OBJECT","actualKind":"NULL",', '{}', 'null'],
    ['array with an inline array', '"expectedKind":"ARRAY","actualKind":"NULL",', '[]', 'null'],
    ['string with a number', '"expectedKind":"STRING","actualKind":"NULL",', '1', 'null'],
    ['number with a string', '"expectedKind":"NUMBER","actualKind":"NULL",', '"1"', 'null'],
    ['boolean with a number', '"expectedKind":"BOOLEAN","actualKind":"NULL",', '1', 'null'],
    ['invalid actual snapshot', '"expectedKind":"NULL","actualKind":"ARRAY",', 'null', '{}']
  ])('rejects malformed v2 differences: %s', async (_name, kinds, expected, actual) => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(wire(`{"schemaVersion":"file-parse-debug-diff/v2","candidateGolden":{"status":"FAIL","truncated":false,"errorCode":null,"differences":[{"path":"/value","reason":"VALUE",${kinds}"expected":${expected},"actual":${actual}}]}}`)));
    await expect(api.getFileParseDebugDiff('7', '8')).rejects.toThrow('Invalid API response');
  });

  it.each([
    '"schemaVersion":"file-parse-debug-diff/v3",',
    '"schemaVersion":null,'
  ])('refuses unknown diff schema versions instead of treating them as history', async version => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(wire(`{${version}"candidateGolden":{"status":"PASS","truncated":false,"errorCode":null,"differences":[]}}`)));
    await expect(api.getFileParseDebugDiff('7', '8')).rejects.toThrow('Invalid API response');
  });

  it.each(['"expectedKind":"NULL",', '"actualKind":"NULL",', '"expectedKind":"NULL","actualKind":"NULL",'])('rejects versionless documents that partially or fully claim typed differences', async kinds => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(wire(`{"candidateGolden":{"status":"PASS","truncated":false,"errorCode":null,"differences":[]},"baselineGolden":{"status":"FAIL","truncated":false,"errorCode":null,"differences":[{"path":"/value","reason":"VALUE",${kinds}"expected":null,"actual":null}]}}`)));
    await expect(api.getFileParseDebugDiff('7', '8')).rejects.toThrow('Invalid API response');
  });

  it('enforces bounded list pages without inferring hasMore from authorization-filtered empty rows', async () => {
    const fetcher = vi.fn().mockResolvedValue(wire('[]'));
    vi.stubGlobal('fetch', fetcher);
    expect(await api.listFileParseDebugCases({ offset: 200, limit: 100 })).toEqual([]);
    expect(fetcher.mock.calls[0][0]).toBe('/api/v1/file-parsing/debug/cases?offset=200&limit=100');
    await expect(api.listFileParseDebugRuns({ limit: 101 })).rejects.toThrow();
    expect(fetcher).toHaveBeenCalledTimes(1);
  });

  it('retains caller idempotency key and exact draft/template metadata; PARSE_COMPARE requires both sides', async () => {
    const fetcher = vi.fn().mockImplementation(() => Promise.resolve(wire(JSON.stringify(run))));
    vi.stubGlobal('fetch', fetcher);
    const command = { idempotencyKey: 'same-command', mode: 'RULE_REPLAY' as const, cases: [{ revisionId: '5', targets: [target] }] };
    const accepted = await api.submitFileParseDebugRun(command);
    expect(accepted.failCount).toBe(1); expect(accepted.state).toBe('COMPLETED');
    expect(accepted.outputBytes).toBe('9007199254740993');
    expect(fetcher.mock.calls[0][1].body).toBe(JSON.stringify(command));
    await expect(api.submitFileParseDebugRun({ ...command, mode: 'PARSE_COMPARE' })).rejects.toThrow();
    expect(fetcher).toHaveBeenCalledTimes(1);
    const compare = { ...command, mode: 'PARSE_COMPARE' as const, cases: [{ revisionId: '5', targets: [target, { ...target, side: 'BASELINE' as const, kind: 'PUBLISHED' as const }] }] };
    await api.submitFileParseDebugRun(compare);
    expect(fetcher.mock.calls[1][1].body).toBe(JSON.stringify(compare));
    expect(fetcher.mock.calls[1][1].body).not.toContain('tenantId');
    await api.resumeFileParseDebugRun('7', 'explicit-resume-key');
    expect(fetcher.mock.calls[2][0]).toBe('/api/v1/file-parsing/debug/runs/7/resume');
    expect(fetcher.mock.calls[2][1].body).toBe('{"idempotencyKey":"explicit-resume-key"}');
  });

  it('prevents invalid case fields before transport and passes zero as the first edit version', async () => {
    const fields = { code: 'case-v1.2:doc_A', description: '说明', tags: ['已核对', '试用'] };
    const saved = { ...fields, versionNo: '1', archived: false, currentRevisionId: null, caseId: '6',
      createdAt: '2026-09-21T00:00:00Z', updatedAt: '2026-09-21T00:00:00Z' };
    const fetcher = vi.fn().mockResolvedValue(wire(JSON.stringify(saved)));
    vi.stubGlobal('fetch', fetcher);
    for (const invalid of [{ code: 'x/y' }, { description: 'x'.repeat(4001) },
      { tags: ['x\u007fy'] }, { tags: ['x'.repeat(81)] }, { tags: Array(21).fill('x') }]) {
      await expect(api.createFileParseDebugCase({ ...fields, ...invalid })).rejects.toThrow();
      await expect(api.updateFileParseDebugCase('6', { ...fields, ...invalid, expectedVersion: '0' })).rejects.toThrow();
    }
    expect(fetcher).not.toHaveBeenCalled();
    const command = { ...fields, expectedVersion: '0' };
    await expect(api.updateFileParseDebugCase('6', command)).resolves.toMatchObject(saved);
    expect(fetcher.mock.calls[0][1].body).toBe(JSON.stringify(command));
  });

  it('surfaces CAS conflicts without retrying or modifying the submitted draft', async () => {
    const fetcher = vi.fn().mockResolvedValue(new Response('{"success":false,"code":"DEBUG_CASE_VERSION_CONFLICT","message":"reload case"}', { status: 409 }));
    vi.stubGlobal('fetch', fetcher);
    const command = { code: 'sample', description: 'edited', tags: [], expectedVersion: '9007199254740993' };
    await expect(api.updateFileParseDebugCase('6', command)).rejects.toMatchObject({ status: 409, code: 'DEBUG_CASE_VERSION_CONFLICT' });
    expect(command.expectedVersion).toBe('9007199254740993');
    expect(fetcher).toHaveBeenCalledTimes(1);
    expect(fetcher.mock.calls[0][1].body).toBe(JSON.stringify(command));
  });

  it('keeps output values, provenance bodies and transformations as source nodes', async () => {
    const output = `{"candidate":{"completeness":"PARTIAL_DEBUG","candidates":[{"rootCode":"root:2","sourceGroupId":"2","sourceRefs":["artifact:3"],"value":${exact},"evidence":{"sourceArtifactId":"9007199254740993"}}],"issues":[{"rootCode":"root:2","code":"DEBUG_OCR_OUTCOME_UNKNOWN","path":"","message":"unknown call","blocking":true}],"transformations":[{"before":9007199254740993.01,"after":9007199254740993.02}],"counts":{"pageCount":1,"candidateCount":1},"diagnostics":[],"decisions":[{"rootCode":"root:2","location":"page:0","callLocations":["page:0","page:1"],"strategyCode":null,"state":"SELECTED","errorCode":null}]},"candidateValue":${exact}}`;
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(wire(output)));
    const result = await api.getFileParseDebugOutput('7', '8');
    expect(result.candidateValue.literal).toBe(exact);
    expect(result.candidate.candidates[0].value.literal).toBe(exact);
    expect(result.candidate.candidates[0].evidence.children.sourceArtifactId.literal).toBe('"9007199254740993"');
    expect(result.candidate.transformations.literal).toBe('[{"before":9007199254740993.01,"after":9007199254740993.02}]');
    expect(result.candidate.issues[0].blocking).toBe(true);
    expect(result.candidate.decisions[0]).toMatchObject({ location: 'page:0', callLocations: ['page:0', 'page:1'], state: 'SELECTED' });
    expect(result.baseline).toBeUndefined();
  });

  it('uses lifecycle endpoints with original CAS versions and does not mutate revision content', async () => {
    const fetcher = vi.fn().mockImplementation((url: string) => Promise.resolve(url.endsWith('/retire') ? wire('true') : wire(JSON.stringify(caseRecord))));
    vi.stubGlobal('fetch', fetcher);
    await api.archiveFileParseDebugCase('6', '9007199254740993');
    await api.retireFileParseDebugRevision('5', '9007199254740993');
    expect(fetcher.mock.calls.map(call => [call[0], call[1].method, call[1].body])).toEqual([
      ['/api/v1/file-parsing/debug/cases/6/archive', 'POST', '{"expectedVersion":"9007199254740993"}'],
      ['/api/v1/file-parsing/debug/revisions/5/retire', 'POST', '{"expectedVersion":"9007199254740993"}']
    ]);
  });

  it('refuses a current selection response carrying a foreign object ID', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(wire(JSON.stringify({ ...caseRecord, caseId: '666' }))));
    await expect(api.getFileParseDebugCase('6')).rejects.toThrow('different selection');
  });
});

const geometry = { space: 'SOURCE_NORMALIZED_TOP_LEFT', artifactId: '3', pageIndex: 0, width: 1000, height: 800, polygon: [{ x: .1, y: .2 }, { x: .3, y: .2 }, { x: .3, y: .4 }, { x: .1, y: .4 }], chain: [], unlocatableReason: null };
const entry = { evidenceArtifactId: '11', sourceArtifactId: '3', rawArtifactId: '4', debugRawFileId: null, rulePath: '/fields/0', ruleDigest: hash, target: '/amount', layer: 'TITLE', reason: 'SELECTED', pageId: 'page-1', frameIndex: 0, blockId: 'title', providerPath: '/blocks/0', inputBounds: { left: .1, top: .2, right: .3, bottom: .4 }, geometry, rootCode: 'root:2', location: 'primary', state: 'HARD_FAILED', errorCode: 'MISSING_FIELD' };
const page = (overrides: object = {}) => ({ version: 2, schema: 'layout-diagnostics-v2', entries: [{ ...entry, ...overrides }], offset: 0, limit: 100, hasMore: false, truncated: true, truncatedRules: ['/fields/0'], contexts: [{ rootCode: 'root:2', location: 'primary', state: 'HARD_FAILED', errorCode: 'MISSING_FIELD', unitId: '9', generation: '9007199254740993', attempt: 2 }] });

describe('diagnostic query and protected body contracts', () => {
  it('reads ordinary receipt diagnostics without inventing a ROOT or execution unit', async () => {
    const location = 'stage:EXTRACT/receipt:9007199254740993';
    const data = { ...page({ rootCode: null, location, state: 'SUCCEEDED', errorCode: null }),
      contexts: [{ rootCode: null, location, state: 'SUCCEEDED', errorCode: null, unitId: null, generation: null, attempt: 1 }] };
    const fetcher = vi.fn().mockResolvedValue(wire(JSON.stringify(data)));
    vi.stubGlobal('fetch', fetcher);
    const result = await api.getFileParseRequestDiagnostics('1', '11');
    expect(result.entries[0]).toMatchObject({ rootCode: null, location, state: 'SUCCEEDED' });
    expect(result.contexts[0]).toEqual(data.contexts[0]);
    expect(fetcher).toHaveBeenCalledOnce();
    expect(fetcher.mock.calls[0][0]).toContain('/file-parsing/requests/1/diagnostics/11');
  });
  it.each([undefined, '', 3])('requires an explicit valid ROOT value or null in entries and contexts: %j', async invalid => {
    for (const part of ['entry', 'context'] as const) {
      const data = page();
      const malformed = part === 'entry' ? { ...data, entries: [{ ...entry, rootCode: invalid }] }
        : { ...data, contexts: [{ ...data.contexts[0], rootCode: invalid }] };
      vi.stubGlobal('fetch', vi.fn().mockResolvedValue(wire(JSON.stringify(malformed))));
      await expect(api.getFileParseRequestDiagnostics('1', '11')).rejects.toThrow();
    }
  });
  it('sends exact page/origin/rule filters and preserves independent truncated and hasMore facts', async () => {
    const fetcher = vi.fn().mockResolvedValue(wire(JSON.stringify(page())));
    vi.stubGlobal('fetch', fetcher);
    const result = await api.getFileParseDebugDiagnostics('7', '8', { side: 'BASELINE', originalArtifactId: '3', originalPageIndex: 0, ruleDigest: hash, layer: 'TITLE' });
    expect(result.entries[0].geometry.polygon[0]).toEqual({ x: .1, y: .2 });
    expect(result.contexts[0].generation).toBe('9007199254740993');
    expect(result.truncated).toBe(true); expect(result.hasMore).toBe(false);
    const url = new URL(fetcher.mock.calls[0][0], 'http://localhost');
    expect(url.searchParams.get('originalPageIndex')).toBe('0');
    expect(url.searchParams.get('side')).toBe('BASELINE');
    expect(url.searchParams.has('tenantId')).toBe(false);
  });
  it.each([
    { geometry: { ...geometry, polygon: [{ x: 1.2, y: .2 }] } },
    { geometry: { ...geometry, width: null } },
    { sourceArtifactId: 3 },
    { geometry: { ...geometry, space: 'EDITOR' } },
    { geometry: { ...geometry, chain: [{ kind: 'PREPROCESS', sourceArtifactId: '3', artifactId: '12', technicalFileId: null, sourceDigest: hash, outputDigest: hash, recipeDigest: hash, pageIndex: 0, outputToSource: { sourceWidth: 1000, sourceHeight: 800, outputWidth: 1000, outputHeight: 800, a: 0, b: 0, c: 0, d: 0, tx: 0, ty: 0 } }] } }
  ])('refuses malformed geometry/metadata without inventing a fallback', async overrides => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(wire(JSON.stringify(page(overrides)))));
    await expect(api.getFileParseDebugDiagnostics('7', '8')).rejects.toThrow();
  });
  it('keeps genuinely unlocatable evidence explicit', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(wire(JSON.stringify(page({ geometry: { ...geometry, width: null, height: null, polygon: [], unlocatableReason: 'MISSING_GEOMETRY' } })))));
    expect((await api.getFileParseDebugDiagnostics('7', '8')).entries[0].geometry.polygon).toEqual([]);
  });
  it('loads actual native File bodies through the authenticated transport with abort and no cache', async () => {
    const fetcher = vi.fn().mockResolvedValue(new Response('synthetic png bytes', { headers: { 'Content-Type': 'image/png' } }));
    vi.stubGlobal('fetch', fetcher);
    const controller = new AbortController();
    const result = await api.getFileParseDebugTechnicalBody('7', '8', '9007199254740993', controller.signal);
    const { blob } = result;
    const body = typeof blob.text === 'function'
      ? await blob.text()
      : await new Promise<string>((resolve, reject) => {
        const reader = new FileReader();
        reader.onload = () => resolve(String(reader.result));
        reader.onerror = () => reject(reader.error);
        reader.readAsText(blob);
      });
    expect(body).toBe('synthetic png bytes');
    expect(fetcher.mock.calls[0][0]).toBe('/api/v1/file-parsing/debug/runs/7/cases/8/technical-files/9007199254740993/content');
    expect(fetcher.mock.calls[0][1]).toMatchObject({ signal: controller.signal, cache: 'no-store' });
  });
});
