import { requestBlob, requestJson, requestJsonSource, requestMultipart, type BlobResponse } from './httpClient';
import * as w from './wire';
import { listFileParseExpressionProviders } from './fileParsingToolFlowApi';
import { parseJsonSource, type JsonSourceNode } from '../utils/jsonSource';
import { parseJsonSchemaSource } from '../utils/jsonSchemaSource';

const base = '/file-parsing/tool-debug';
const state = w.oneOf(['PENDING', 'WAITING_RESOURCE', 'RUNNING', 'SUCCEEDED', 'FAILED', 'UNKNOWN'] as const);
const kind = w.oneOf(['OCR', 'AI'] as const);
export const parseToolDebugArtifact = w.record({ artifactId: w.id, role: w.text, filename: w.text, contentType: w.text, sizeBytes: w.long, checksumSha256: w.text });
export const parseToolDebugRun = w.record({ runId: w.id, sessionId: w.id, asyncJobId: w.id, toolCode: w.text, toolVersion: w.text, state, createdAt: w.webTime, startedAt: w.nullable(w.webTime), finishedAt: w.nullable(w.webTime), elapsedMillis: w.nullable((value: unknown) => { const n = w.integer(value); if (n > 2147483647) throw new w.WireContractError('elapsedMillis'); return n; }), resultAvailable: w.boolean, errorCode: w.nullable(w.text), errorMessage: w.nullable(w.string), artifacts: w.list(parseToolDebugArtifact) });
export const parseToolDebugSession = w.record({ sessionId: w.id, toolCode: w.text, toolVersion: w.text, implementationDigest: w.text, expiresAt: w.webTime, upload: w.record({ filePurpose: w.text, bizType: w.text, bizId: w.id, bizRole: w.text }) });
export const parseToolDebugFile = w.record({ fileCode: w.text, originalFilename: w.text, contentType: w.text, sizeBytes: w.long, checksumSha256: w.text, status: w.oneOf(['PENDING', 'AVAILABLE', 'DELETED'] as const) });
const parseCapability = w.record({ toolCode: w.text, toolVersion: w.text, implementationDigest: w.text, supported: w.boolean, unavailableReason: w.nullable(w.text), inputKind: w.oneOf(['FILE', 'JSON', 'EXPRESSION'] as const), contentTypes: w.list(w.text), maximumInputBytes: w.long, inputSchema: w.object, parameterSchema: w.object, requiresOutputSchema: w.boolean, targetKinds: w.list(kind) });
export type ToolDebugCapability = ReturnType<typeof parseCapability>;
export type ToolDebugRun = ReturnType<typeof parseToolDebugRun>;
export type ToolDebugSession = ReturnType<typeof parseToolDebugSession>;
export type ToolDebugFile = ReturnType<typeof parseToolDebugFile>;
export type ToolDebugTarget = { kind: 'OCR' | 'AI'; targetId: string; label: string; executionSource: string };
export type ToolDebugTargetPage = { items: ToolDebugTarget[]; pageNo: number; pageSize: number; total: string };
/** Source JSON is deliberately distinct from a normal DTO to retain arbitrary numeric tokens. */
export type ToolDebugCommand = { idempotencyKey: string; fileCode: string | null; inputArtifactId?: string | null; inputSource: string; parametersSource: string; executionSource: string };
function objectSource(source: string) { const node = parseJsonSource(source); if (!node.literal.startsWith('{')) throw new Error('调试输入必须为 JSON 对象'); return node.literal; }
export function serializeToolDebugCommand(command: ToolDebugCommand) {
  const artifactId = command.inputArtifactId == null ? null : w.id(command.inputArtifactId);
  if (artifactId !== null && command.fileCode !== null) throw new Error('上传文件与来源产物不能同时选择');
  const artifactSource = command.inputArtifactId === undefined ? '' : `,"inputArtifactId":${JSON.stringify(artifactId)}`;
  return `{"idempotencyKey":${JSON.stringify(w.text(command.idempotencyKey))},"fileCode":${JSON.stringify(command.fileCode === null ? null : w.text(command.fileCode))}${artifactSource},"input":${objectSource(command.inputSource)},"parameters":${objectSource(command.parametersSource)},"execution":${objectSource(command.executionSource)}}`;
}
export type FileParsingToolDebugApi = {
  expressionProviders: typeof listFileParseExpressionProviders;
  capabilities: (toolCode: string, toolVersion: string, signal?: AbortSignal) => Promise<ToolDebugCapability>;
  createSession: (tool: { toolCode: string; toolVersion: string; implementationDigest: string }, signal?: AbortSignal) => Promise<ToolDebugSession>;
  upload: (sessionId: string, file: File, signal?: AbortSignal) => Promise<ToolDebugFile>;
  submit: (sessionId: string, command: ToolDebugCommand, signal?: AbortSignal) => Promise<ToolDebugRun>;
  run: (runId: string, signal?: AbortSignal) => Promise<ToolDebugRun>;
  output: (runId: string, signal?: AbortSignal) => Promise<JsonSourceNode>;
  artifact: (runId: string, artifactId: string, signal?: AbortSignal) => Promise<BlobResponse>;
  targets: (kind: 'OCR' | 'AI', pageNo: number, signal?: AbortSignal) => Promise<ToolDebugTargetPage>;
};
export const fileParsingToolDebugApi: FileParsingToolDebugApi = {
  expressionProviders: listFileParseExpressionProviders,
  async capabilities(toolCode, toolVersion, signal) {
    const source = await requestJsonSource(`${base}/capabilities?${new URLSearchParams({ toolCode, toolVersion })}`, { signal, cache: 'no-store' });
    const parsed = parseCapability(JSON.parse(source.literal));
    return { ...parsed, inputSchema: parseJsonSchemaSource(source.children.inputSchema), parameterSchema: parseJsonSchemaSource(source.children.parameterSchema) };
  },
  async createSession(tool, signal) { return parseToolDebugSession(await requestJson<unknown>(`${base}/sessions`, { method: 'POST', body: JSON.stringify(tool), signal })); },
  async upload(sessionId, file, signal) { const body = new FormData(); body.set('file', file); return parseToolDebugFile(await requestMultipart<unknown>(`${base}/sessions/${encodeURIComponent(w.id(sessionId))}/files`, body, { signal })); },
  async submit(sessionId, command, signal) { return parseToolDebugRun(await requestJson<unknown>(`${base}/sessions/${encodeURIComponent(w.id(sessionId))}/runs`, { method: 'POST', body: serializeToolDebugCommand(command), signal })); },
  async run(runId, signal) { return parseToolDebugRun(await requestJson<unknown>(`${base}/runs/${encodeURIComponent(w.id(runId))}`, { signal, cache: 'no-store' })); },
  async output(runId, signal) { const response = await requestBlob(`${base}/runs/${encodeURIComponent(w.id(runId))}/output`, { signal, cache: 'no-store' }); return parseJsonSource(await response.blob.text()); },
  artifact(runId, artifactId, signal) { return requestBlob(`${base}/runs/${encodeURIComponent(w.id(runId))}/artifacts/${encodeURIComponent(w.id(artifactId))}/content`, { signal, cache: 'no-store' }); },
  async targets(targetKind, pageNo, signal) {
    const source = await requestJsonSource(`${base}/targets?${new URLSearchParams({ kind: targetKind, pageNo: String(w.positiveInteger(pageNo)), pageSize: '20' })}`, { signal, cache: 'no-store' });
    const raw = w.record({ items: w.list(w.record({ kind, targetId: w.text, label: w.text, execution: w.object })), pageNo: w.positiveInteger, pageSize: w.positiveInteger, total: w.long })(JSON.parse(source.literal));
    return { ...raw, items: raw.items.map((item, index) => ({ kind: item.kind, targetId: item.targetId, label: item.label, executionSource: source.children.items.entries[index].value.children.execution.literal })) };
  }
};
