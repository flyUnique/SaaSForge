import { ApiError } from '../../../shared/api/httpClient';
import type { FileParsingToolDebugApi, ToolDebugRun } from '../../../shared/api/fileParsingToolDebugApi';
import type { FileParseToolOption } from '../../../shared/api/fileParsingToolFlowApi';
import { parseJsonSource } from '../../../shared/utils/jsonSource';

export type ToolDebugFixtureScenario = 'SUCCEEDED' | 'VALIDATION' | 'FAILED' | 'WAITING_RESOURCE' | 'UNKNOWN';
export function fixtureTool(kind: 'FILE' | 'JSON' | 'EXPRESSION'): FileParseToolOption {
  return { requiresTargetBinding: false, descriptor: { code: kind === 'FILE' ? 'pdf.render' : kind === 'JSON' ? 'builtin.clean' : 'expression.eval', version: '1', implementationDigest: 'fixture-only-digest', allowedStages: ['PREPROCESS'], supportedTargets: ['IN_PROCESS'], inputSchema: { type: 'object' }, parameterSchema: { type: 'object', properties: kind === 'FILE' ? { pageIndex: { type: 'integer', minimum: 0 }, dpi: { type: 'integer', minimum: 36, maximum: 300 } } : { trimStrings: { type: 'boolean' } } }, outputSchema: { type: 'object', properties: kind === 'EXPRESSION' ? { value: { type: 'boolean' } } : kind === 'FILE' ? { artifact: { type: 'object' } } : { projection: { type: 'object' } } }, effectClass: 'PURE', resourceLimits: { maximumInputBytes: 10485760, maximumOutputBytes: 65536, maximumArtifactBytes: 10485760, maximumPixels: 10000000, timeoutSeconds: 30 }, supportedContentFailures: [], replayContract: 'PURE_RECOMPUTE', debugSupport: [], outputRoles: [], provenanceContract: kind === 'EXPRESSION' ? 'typed-shared-eval-binding/v1' : kind === 'FILE' ? 'native-preprocess-artifact/v1' : 'projection-transform/v1', retryContract: { retryableFailures: [], maximumAttempts: 1, nativeQuerySupported: false, nativeIdempotencySupported: false }, portGrants: [] } };
}
/** Explicit preview-only transport. Production callers never select this adapter. */
export function createToolDebugFixtureTransport(tool: FileParseToolOption, inputKind: 'FILE' | 'JSON' | 'EXPRESSION', scenario: ToolDebugFixtureScenario): FileParsingToolDebugApi {
  let sequence = 100;
  const runs = new Map<string, ToolDebugRun>();
  const keys = new Map<string, ToolDebugRun>();
  const time = '2026-11-06T00:00:00Z';
  const checksum = 'f'.repeat(64);
  const previewPng = Uint8Array.from(atob('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+a7ZkAAAAASUVORK5CYII='), character => character.charCodeAt(0));
  const output = (runId: string) => parseJsonSource(JSON.stringify(inputKind === 'EXPRESSION' ? { value: true }
    : inputKind === 'FILE' ? { artifact: { toolDebugArtifactId: '301', checksumSha256: checksum } }
      : { projection: { source: { toolDebugSessionId: '2', toolDebugRunId: runId, targetDigest: checksum, rootCodes: ['TEST_INPUT'], artifacts: [{ toolDebugArtifactId: '300', checksumSha256: checksum }] },
        candidates: [{ rootCode: 'TEST_INPUT', sourceRefs: ['tool-debug-artifact:300'], value: { amount: 12, name: '样例' } }], retainedProblems: [], problemSources: [], transformations: [], executions: [] } }));
  return {
    expressionProviders: async () => [{ coordinates: { providerCode: 'fixture-expression', providerContractVersion: '1', dialectVersion: '1' }, securityProfileVersion: 'fixture', engineArtifactVersion: 'fixture', authoringProfile: {}, capabilities: { deterministic: true, supportedResultTypes: ['BOOLEAN', 'NUMBER', 'STRING'], functions: [], implementation: {} } }],
    capabilities: async () => ({ toolCode: tool.descriptor.code, toolVersion: tool.descriptor.version, implementationDigest: tool.descriptor.implementationDigest, supported: true, unavailableReason: null, inputKind, contentTypes: ['application/pdf', 'image/png', 'image/jpeg'], maximumInputBytes: '10485760', inputSchema: tool.descriptor.inputSchema, parameterSchema: tool.descriptor.parameterSchema, requiresOutputSchema: false, targetKinds: [] }),
    createSession: async () => ({ sessionId: '2', toolCode: tool.descriptor.code, toolVersion: tool.descriptor.version, implementationDigest: tool.descriptor.implementationDigest, expiresAt: '2099-01-01T00:00:00Z', upload: { filePurpose: 'FIXTURE_ONLY', bizType: 'FIXTURE_ONLY', bizId: '2', bizRole: 'INPUT' } }),
    upload: async (_session, file) => ({ fileCode: 'fixture-only-file', originalFilename: file.name, contentType: file.type, sizeBytes: String(file.size), checksumSha256: 'f'.repeat(64), status: 'AVAILABLE' }),
    submit: async (_session, command) => {
      if (scenario === 'VALIDATION') throw new ApiError('validation', '样例参数错误：页码超出测试文件范围，请修改参数后执行。', 400, 'FIXTURE_PAGE_RANGE');
      const previous = keys.get(command.idempotencyKey); if (previous) return previous;
      const value: ToolDebugRun = { runId: String(++sequence), sessionId: '2', asyncJobId: String(sequence + 1000), toolCode: tool.descriptor.code, toolVersion: tool.descriptor.version, state: scenario, createdAt: time, startedAt: scenario === 'WAITING_RESOURCE' ? null : time, finishedAt: scenario === 'WAITING_RESOURCE' ? null : time, elapsedMillis: scenario === 'WAITING_RESOURCE' ? null : 128, resultAvailable: scenario === 'SUCCEEDED', errorCode: scenario === 'FAILED' ? 'FIXTURE_TOOL_FAILED' : null, errorMessage: scenario === 'FAILED' ? '样例执行失败：文件内容无法读取。输入与参数仍可修改。' : null, artifacts: scenario === 'SUCCEEDED' ? [
        { artifactId: '302', role: 'OUTPUT', filename: 'fixture-output.json', contentType: 'application/json', sizeBytes: String(new Blob([output(String(sequence)).literal]).size), checksumSha256: checksum },
        ...(inputKind === 'FILE' ? [{ artifactId: '301', role: 'PREPROCESS_PAGE', filename: 'fixture-rendered.png', contentType: 'image/png', sizeBytes: String(previewPng.length), checksumSha256: checksum }] : [])
      ] : [] };
      runs.set(value.runId, value); keys.set(command.idempotencyKey, value); return value;
    },
    run: async id => { const value = runs.get(id); if (!value) throw new ApiError('validation', '样例运行不存在', 404); return value; },
    output: async id => output(id),
    artifact: async (runId, artifactId) => {
      if (inputKind === 'FILE' && artifactId === '301') return { blob: new Blob([previewPng], { type: 'image/png' }), filename: 'fixture-rendered.png', contentType: 'image/png' };
      return { blob: new Blob([output(runId).literal], { type: 'application/json' }), filename: 'fixture-output.json', contentType: 'application/json' };
    },
    targets: async () => ({ items: [], pageNo: 1, pageSize: 20, total: '0' })
  };
}
