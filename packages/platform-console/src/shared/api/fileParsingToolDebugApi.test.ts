import { afterEach, expect, it, vi } from 'vitest';
import { clearAuthSession, setAuthSession } from './authSessionStorage';
import { fileParsingToolDebugApi, parseToolDebugRun, parseToolDebugSession, serializeToolDebugCommand } from './fileParsingToolDebugApi';

const run = { runId: '9007199254740993', sessionId: '2', asyncJobId: '3', toolCode: 'builtin.clean', toolVersion: '2', state: 'SUCCEEDED', createdAt: '2026-11-06T00:00:00Z', startedAt: null, finishedAt: null, elapsedMillis: null, resultAvailable: true, errorCode: null, errorMessage: null, artifacts: [] };
afterEach(() => { clearAuthSession(); vi.unstubAllGlobals(); });
it('rejects malformed or missing IDs, unknown state and numeric artifact sizes', () => {
  expect(parseToolDebugRun(run)).toMatchObject({ runId: '9007199254740993', toolVersion: '2' });
  for (const invalid of [{ ...run, runId: 123 }, { ...run, state: 'DONE' }, { ...run, errorCode: undefined }, { ...run, artifacts: [{ artifactId: '4', role: 'OUTPUT', filename: 'a.json', contentType: 'application/json', sizeBytes: 4, checksumSha256: 'a'.repeat(64) }] }]) expect(() => parseToolDebugRun(invalid)).toThrow();
  expect(() => parseToolDebugSession({ sessionId: 2 })).toThrow();
});
it('serializes source tokens without rounding numbers and rejects non-object input', () => {
  expect(serializeToolDebugCommand({ idempotencyKey: 'same-key', fileCode: null, inputSource: '{"amount":9007199254740993.123456789}', parametersSource: '{}', executionSource: '{}' })).toBe('{"idempotencyKey":"same-key","fileCode":null,"input":{"amount":9007199254740993.123456789},"parameters":{},"execution":{}}');
  expect(() => serializeToolDebugCommand({ idempotencyKey: 'x', fileCode: null, inputSource: '[]', parametersSource: '{}', executionSource: '{}' })).toThrow();
});
it('uses the authenticated source transport for capability schemas and output', async () => {
  setAuthSession({ accessToken: 'controlled', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  const outputText = '{"amount":9007199254740993.123456789}';
  const outputResponse = new Response(outputText, { headers: { 'Content-Type': 'application/json' } });
  const outputBlob = new Blob([outputText], { type: 'application/json' });
  // jsdom does not implement the browser Blob.text API. Keep the transport boundary complete.
  Object.defineProperty(outputBlob, 'text', { value: async () => outputText });
  vi.spyOn(outputResponse, 'blob').mockResolvedValue(outputBlob);
  const fetch = vi.fn().mockResolvedValueOnce(new Response('{"success":true,"data":{"toolCode":"builtin.clean","toolVersion":"1","implementationDigest":"sha","supported":true,"unavailableReason":null,"inputKind":"JSON","contentTypes":[],"maximumInputBytes":"1024","inputSchema":{"type":"object","minimum":9007199254740993.123456789},"parameterSchema":{"type":"object"},"requiresOutputSchema":false,"targetKinds":[]}}')).mockResolvedValueOnce(outputResponse);
  vi.stubGlobal('fetch', fetch);
  const capability = await fileParsingToolDebugApi.capabilities('builtin.clean', '1');
  expect(capability.toolVersion).toBe('1');
  expect(fetch.mock.calls[0]?.[0]).toContain('toolCode=builtin.clean&toolVersion=1');
  expect(capability.maximumInputBytes).toBe('1024');
  const { jsonSchemaSource } = await import('../utils/jsonSchemaSource');
  expect(jsonSchemaSource(capability.inputSchema)?.literal).toContain('9007199254740993.123456789');
  expect((await fileParsingToolDebugApi.output('1')).literal).toBe('{"amount":9007199254740993.123456789}');
  expect(fetch.mock.calls[0]?.[1].headers.Authorization).toBe('Bearer controlled');
});

it('serializes an explicit artifact source as a string and forbids combining it with an uploaded file', () => {
  const command = { idempotencyKey: 'artifact-input', fileCode: null, inputArtifactId: '9007199254740995', inputSource: '{}', parametersSource: '{}', executionSource: '{}' };
  expect(serializeToolDebugCommand(command)).toBe('{"idempotencyKey":"artifact-input","fileCode":null,"inputArtifactId":"9007199254740995","input":{},"parameters":{},"execution":{}}');
  expect(() => serializeToolDebugCommand({ ...command, fileCode: 'uploaded-file' })).toThrow();
});
