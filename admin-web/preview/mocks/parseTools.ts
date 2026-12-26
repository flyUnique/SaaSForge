import { fileParseStageCodes } from '../../../packages/platform-console/src/entities/file-parsing/types';
import type { ToolDebugRun } from '../../../packages/platform-console/src/shared/api/fileParsingToolDebugApi';
import {
  pageOf,
  record,
  MockFailure,
  parseExactCommand,
  checksum,
  contentDigest,
  type DemoRequest,
  type Fields
} from './runtime';
import type { Enqueue } from './operations';
import type { ExtractionProfiles } from './aiPrompts';
import { executeTool, jsonBlob, ToolRunFailure, type ToolFile, type StoreArtifact } from './parseToolExecution';
import catalog from './parseToolCatalog.json';

// Catalog descriptors describe flow inputs. The same registered version has
// a different form for standalone execution (BuiltinToolDebugOperations).
const tools = catalog.map(({ descriptor }) => ({
  descriptor,
  requiresTargetBinding: descriptor.effectClass !== 'PURE'
}));
function capability(code: unknown, version: unknown) {
  const { descriptor, debug } = record(
    catalog,
    (item) => item.descriptor.code === code && item.descriptor.version === version
  );
  return {
    ...debug,
    toolCode: descriptor.code,
    toolVersion: descriptor.version,
    implementationDigest: descriptor.implementationDigest,
    supported: true,
    unavailableReason: null
  };
}
type Capability = ReturnType<typeof capability>;
const ocrProfiles = Array.from({ length: 22 }, (_, i) => ({
  code: 'ocr-document-' + String(i + 1).padStart(2, '0'),
  version: '1'
}));
const providers = [
  {
    coordinates: { providerCode: 'aviator', providerContractVersion: '1', dialectVersion: '1' },
    securityProfileVersion: '1',
    engineArtifactVersion: '1',
    authoringProfile: {},
    capabilities: {
      supportedResultTypes: ['BOOLEAN', 'STRING', 'NUMBER'],
      deterministic: true,
      functions: [],
      implementation: {}
    }
  }
];
const schema = { type: 'object', additionalProperties: true };
const stages = fileParseStageCodes.map((stage) => ({
  code: 'flow.' + stage.toLowerCase().replace(/_/g, '-'),
  version: '1',
  implementationDigest: 'stage-' + stage,
  stage,
  input: { schema },
  output: { schema }
}));

export function createParseTools(enqueue: Enqueue, extractionProfiles: ExtractionProfiles) {
  let seq = 5100;
  const next = () => String(++seq);
  const sessions = new Map<string, { capability: Capability; expiresAt: string; file?: ToolFile }>();
  const runs = new Map<string, { run: ToolDebugRun; blob?: Blob; outputs: Map<string, ToolFile> }>();
  const receipts = new Map<string, ToolDebugRun>();

  function targets(kind: string | null) {
    const ai = kind === 'AI';
    const profiles = ai ? extractionProfiles() : ocrProfiles;
    return profiles.map(({ code, version, ...options }) => ({
      kind,
      targetId: code + '@' + version,
      label: code + ' · ' + version + (ai ? '' : ' · demo-ocr'),
      execution: { executionProfile: { code, version }, ...options }
    }));
  }

  async function submit(sessionId: string, tool: Capability, file: ToolFile | undefined, body: Fields) {
    const key = sessionId + '/' + body.idempotencyKey;
    const previous = receipts.get(key);
    if (previous) return previous;
    const { toolCode, toolVersion } = tool;
    const { input, parameters, execution } = body as { input: Fields; parameters: Fields; execution: Fields };
    const allowed = new Set<string>();
    if (tool.targetKinds.length) allowed.add('executionProfile');
    if (tool.requiresOutputSchema) allowed.add('outputSchema');
    if (tool.targetKinds.some((kind) => kind === 'AI')) allowed.add('variables');
    if (tool.inputKind === 'EXPRESSION') {
      allowed.add('definition');
      allowed.add('resultType');
      allowed.add('inputSchema');
    }
    const unexpected = Object.keys(execution).find((key) => !allowed.has(key));
    if (unexpected !== undefined) throw new MockFailure('不支持的执行配置字段：' + unexpected);
    for (const kind of tool.targetKinds) {
      const selected = execution.executionProfile as Fields | undefined;
      if (
        !selected ||
        !targets(kind).some(
          ({ execution: { executionProfile: p } }) => p.code === selected.code && p.version === selected.version
        )
      )
        throw new MockFailure('授权目标已变化，请重新选择');
    }
    if (body.inputArtifactId) {
      const id = String(body.inputArtifactId);
      file = Array.from(runs.values())
        .find((entry) => entry.outputs.has(id))
        ?.outputs.get(id);
    }
    if (
      tool.inputKind === 'FILE' &&
      (!file ||
        (!body.inputArtifactId && file.fileCode !== body.fileCode) ||
        !tool.contentTypes.some((type) => type === file?.blob.type))
    )
      throw new MockFailure('请选择与工具类型相符的输入文件');
    const runId = next();
    const outputs = new Map<string, ToolFile>();
    const artifacts: ToolDebugRun['artifacts'] = [];
    const store: StoreArtifact = async (role, filename, blob) => {
      const artifactId = next();
      const ref = { toolDebugArtifactId: artifactId, checksumSha256: await checksum(await blob.arrayBuffer()) };
      outputs.set(artifactId, { ref, blob });
      artifacts.push({
        artifactId,
        role,
        filename,
        contentType: blob.type,
        sizeBytes: String(blob.size),
        checksumSha256: ref.checksumSha256
      });
      return ref;
    };
    const createdAt = new Date().toISOString();
    let failure: ToolRunFailure | undefined;
    let blob: Blob | undefined;
    try {
      const result = await executeTool({ toolCode, sessionId, runId, input, parameters, execution, file, store });
      blob = jsonBlob(result);
      await store('OUTPUT', 'output.json', blob);
    } catch (error) {
      if (!(error instanceof ToolRunFailure)) throw error;
      failure = error;
    }
    const finishedAt = new Date().toISOString();
    const state = failure ? 'FAILED' : 'SUCCEEDED';
    const outputArtifactId = artifacts.find((item) => item.role === 'OUTPUT')?.artifactId;
    const job = enqueue(
      'file-parsing.tool-debug',
      'FILE_PARSE_TOOL_DEBUG_RUN',
      runId,
      failure ? { runId } : { runId, outputArtifactId },
      state,
      { runId, commandDigest: (await contentDigest(body)).slice(7), workloadClass: 'HEAVY' }
    );
    if (failure) job.lastError = failure.code;
    const run: ToolDebugRun = {
      runId,
      sessionId,
      toolCode,
      toolVersion,
      asyncJobId: job.jobId,
      state,
      createdAt,
      startedAt: createdAt,
      finishedAt,
      elapsedMillis: Date.parse(finishedAt) - Date.parse(createdAt),
      resultAvailable: !!blob,
      errorCode: failure?.code ?? null,
      errorMessage: failure?.message ?? null,
      artifacts
    };
    runs.set(runId, { run, blob, outputs });
    // Native calls are acknowledged first. The drawer polls the job by id,
    // including after the original editor is closed and reopened.
    const accepted: ToolDebugRun = tool.targetKinds.length
      ? {
          ...run,
          state: 'WAITING_RESOURCE',
          startedAt: null,
          finishedAt: null,
          elapsedMillis: null,
          resultAvailable: false,
          artifacts: []
        }
      : run;
    receipts.set(key, accepted);
    return accepted;
  }

  return function handle({ path, params, body, bodySource }: DemoRequest) {
    const [, , section, op, id, action, artifactId] = path.split('/');
    if (section === 'catalog') {
      if (op === 'expressions') return providers;
      if (op === 'flow-stage-schemas') return stages;
      if (op === 'tools') {
        const stage = params.get('stageCode'),
          grant = params.get('capability');
        return pageOf(
          tools.filter(
            ({ descriptor }) =>
              (!stage || descriptor.allowedStages.includes(stage)) &&
              (!grant || descriptor.portGrants.some((item) => item === grant))
          ),
          params
        );
      }
      return;
    }
    if (section !== 'tool-debug') return;
    if (op === 'capabilities') return capability(params.get('toolCode'), params.get('toolVersion'));
    if (op === 'targets') return pageOf(targets(params.get('kind')), params);
    if (op === 'sessions') {
      if (!id) {
        const sessionId = next();
        const descriptor = capability(body.toolCode, body.toolVersion);
        if (descriptor.implementationDigest !== body.implementationDigest)
          throw new MockFailure('工具实现已变化，请刷新目录');
        const expiresAt = new Date(Date.now() + 3600000).toISOString();
        sessions.set(sessionId, { capability: descriptor, expiresAt });
        return {
          ...body,
          sessionId,
          expiresAt,
          upload: { filePurpose: 'FILE_PARSE', bizType: 'TOOL_DEBUG', bizId: sessionId, bizRole: 'INPUT' }
        };
      }
      const session = sessions.get(id);
      if (!session || Date.parse(session.expiresAt) <= Date.now()) throw new MockFailure('调试会话已结束');
      if (action === 'files' && body.file instanceof File) {
        const file = body.file,
          fileCode = 'input-' + next();
        return file
          .arrayBuffer()
          .then(checksum)
          .then((checksumSha256) => {
            session.file = { fileCode, blob: file, ref: { toolDebugArtifactId: next(), checksumSha256 } };
            return {
              fileCode,
              originalFilename: file.name,
              contentType: file.type,
              sizeBytes: String(file.size),
              checksumSha256,
              status: 'AVAILABLE'
            };
          });
      }
      if (action === 'runs') {
        const command = session.capability.inputKind === 'JSON' && bodySource ? parseExactCommand(bodySource) : body;
        return submit(id, session.capability, session.file, command);
      }
    }
    if (op === 'runs') {
      const result = runs.get(id);
      if (!result) throw new MockFailure('运行记录不存在', 404);
      if (!action) return result.run;
      if (action === 'output') {
        if (!result.blob) throw new MockFailure('该运行没有可用结果', 404);
        return new Response(result.blob);
      }
      if (action === 'artifacts') {
        const artifact = record(result.run.artifacts, (item) => item.artifactId === artifactId);
        return new Response(result.outputs.get(artifactId)?.blob, {
          headers: { 'Content-Disposition': "attachment; filename*=UTF-8''" + encodeURIComponent(artifact.filename) }
        });
      }
    }
  };
}
