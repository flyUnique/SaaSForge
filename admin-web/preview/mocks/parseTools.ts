import { fixtureTool } from '../../../packages/platform-console/src/features/file-parsing/tool-debug/toolDebugFixtureTransport';
import {
  fileParseStageCodes,
  type FileParseStageCode
} from '../../../packages/platform-console/src/entities/file-parsing/types';
import type { FileParseToolCapability } from '../../../packages/platform-console/src/shared/api/fileParsingToolFlowApi';
import { pageOf, record, MockFailure, checksum, type DemoRequest, type Fields } from './runtime';
import { sampleImage } from './parseEvidence';
import { sampleDocument, attachmentUrl } from './parseRequests';
import type { Enqueue } from './operations';

type Kind = 'FILE' | 'JSON' | 'EXPRESSION';
function tool(inputKind: Kind, code: string, stage: FileParseStageCode, portGrants: FileParseToolCapability[] = []) {
  const { descriptor } = fixtureTool(inputKind);
  return {
    descriptor: { ...descriptor, code, allowedStages: [stage], portGrants, implementationDigest: code + '-v1' },
    inputKind,
    requiresTargetBinding: portGrants.some((item) => item === 'OCR' || item === 'AI')
  };
}
const tools = [
  tool('FILE', 'pdf.render', 'PREPROCESS', ['ARTIFACT_READ', 'ARTIFACT_WRITE', 'PREPROCESS']),
  tool('JSON', 'builtin.clean', 'CLEAN'),
  tool('EXPRESSION', 'expression.eval', 'ROUTE'),
  tool('FILE', 'document.ocr-extract', 'EXTRACT', ['OCR', 'ARTIFACT_READ']),
  tool('FILE', 'document.ai-extract', 'EXTRACT', ['AI', 'ARTIFACT_READ']),
  tool('JSON', 'candidate.normalize', 'NORMALIZE'),
  tool('JSON', 'builtin.map', 'MAP'),
  tool('JSON', 'builtin.aggregate', 'AGGREGATE')
];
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
function output(toolCode: string, body: Fields) {
  if (toolCode === 'expression.eval')
    return { value: (body.execution as { definition?: { source: string } }).definition?.source.trim() !== 'false' };
  const input = body.input as Fields,
    parameters = body.parameters as Fields;
  if (toolCode.startsWith('builtin.') || toolCode === 'candidate.normalize') {
    const projection = Object.fromEntries(
      Object.entries(input).map(([key, value]) => [
        key,
        typeof value === 'string' && parameters.trimStrings ? value.trim() : value
      ])
    );
    return { projection };
  }
  return { fileCode: body.fileCode, toolCode, candidates: [sampleDocument], parameters };
}
export function createParseTools(enqueue: Enqueue) {
  let seq = 5100;
  const next = () => String(++seq);
  const sessions = new Map<string, Fields>();
  const runs = new Map<string, { run: Fields; blob: Blob; outputs: Map<string, Blob> }>();
  const receipts = new Map<string, Fields>();
  async function upload(file: File) {
    return {
      fileCode: 'input-' + next(),
      originalFilename: file.name,
      contentType: file.type,
      sizeBytes: String(file.size),
      checksumSha256: await checksum(await file.arrayBuffer()),
      status: 'AVAILABLE'
    };
  }
  async function submit(session: Fields, body: Fields) {
    const key = String(body.idempotencyKey);
    if (receipts.has(key)) return receipts.get(key);
    const { sessionId, toolCode, toolVersion } = session;
    const runId = next(),
      artifactId = next();
    const blob = new Blob([JSON.stringify(output(String(toolCode), body))], { type: 'application/json' });
    const hash = await checksum(await blob.arrayBuffer());
    const at = new Date().toISOString();
    const run = {
      runId,
      sessionId,
      toolCode,
      toolVersion,
      asyncJobId: '',
      state: 'SUCCEEDED',
      createdAt: at,
      startedAt: at,
      finishedAt: at,
      elapsedMillis: 18,
      resultAvailable: true,
      errorCode: null,
      errorMessage: null,
      artifacts: [
        {
          artifactId,
          role: 'OUTPUT',
          filename: 'output.json',
          contentType: blob.type,
          sizeBytes: String(blob.size),
          checksumSha256: hash
        }
      ]
    };
    const outputs = new Map([[artifactId, blob]]);
    if (toolCode === 'pdf.render') {
      const index = Number((body.parameters as Fields).pageIndex ?? 0);
      if (![0, 1].includes(index)) throw new MockFailure('示例仅包含两页，请选择页码 0 或 1');
      const image = await sampleImage(index === 1 ? attachmentUrl : undefined);
      const code = next();
      outputs.set(code, image);
      run.artifacts.push({
        artifactId: code,
        role: 'PREPROCESS_PAGE',
        filename: 'page-' + (index + 1) + '.png',
        contentType: image.type,
        sizeBytes: String(image.size),
        checksumSha256: await checksum(await image.arrayBuffer())
      });
    }
    run.asyncJobId = enqueue('file.parse.tool', 'file-tool', runId, { toolCode, artifactId }).jobId;
    runs.set(runId, { run, blob, outputs });
    receipts.set(key, run);
    return run;
  }
  return ({ path, params, body }: DemoRequest) => {
    const [, , section, op, id, action, artifactId] = path.split('/');
    if (section === 'catalog') {
      if (op === 'expressions') return providers;
      if (op === 'flow-stage-schemas') return stages;
      if (op === 'tools')
        return pageOf(
          tools.filter(
            ({ descriptor }) =>
              (!params.get('stageCode') ||
                descriptor.allowedStages.includes(params.get('stageCode') as FileParseStageCode)) &&
              (!params.get('capability') ||
                descriptor.portGrants.includes(params.get('capability') as FileParseToolCapability))
          ),
          params
        );
      return;
    }
    if (section !== 'tool-debug') return;
    if (op === 'capabilities') {
      const { inputKind, descriptor } = record(tools, (item) => item.descriptor.code === params.get('toolCode'));
      return {
        toolCode: descriptor.code,
        toolVersion: descriptor.version,
        implementationDigest: descriptor.implementationDigest,
        supported: true,
        unavailableReason: null,
        inputKind,
        contentTypes: ['application/pdf', 'image/jpeg', 'image/png'],
        maximumInputBytes: '10485760',
        inputSchema: descriptor.inputSchema,
        parameterSchema: descriptor.parameterSchema,
        requiresOutputSchema: descriptor.code.startsWith('document.'),
        targetKinds: descriptor.portGrants.filter((item) => item === 'OCR' || item === 'AI')
      };
    }
    if (op === 'targets') {
      const kind = params.get('kind');
      return pageOf(
        [
          {
            kind,
            targetId: '1',
            label: kind === 'AI' ? '文档提取模型' : '通用文字识别',
            execution: { executionProfile: { kind, profileCode: 'demo-document' } }
          }
        ],
        params
      );
    }
    if (op === 'sessions') {
      if (!id) {
        const sessionId = next();
        const session = {
          ...body,
          sessionId,
          expiresAt: new Date(Date.now() + 3600000).toISOString(),
          upload: { filePurpose: 'FILE_PARSE', bizType: 'TOOL_DEBUG', bizId: sessionId, bizRole: 'INPUT' }
        };
        sessions.set(sessionId, session);
        return session;
      }
      const session = sessions.get(id);
      if (!session) throw new MockFailure('调试会话已结束');
      if (action === 'files' && body.file instanceof File) return upload(body.file);
      if (action === 'runs') return submit(session, body);
    }
    if (op === 'runs') {
      const result = runs.get(id);
      if (!result) throw new MockFailure('运行记录不存在', 404);
      if (!action) return result.run;
      if (action === 'output') return new Response(result.blob);
      if (action === 'artifacts') {
        const artifact = record(result.run.artifacts as Fields[], (item) => item.artifactId === artifactId);
        return new Response(result.outputs.get(artifactId), {
          headers: { 'Content-Disposition': 'attachment; filename="' + artifact.filename + '"' }
        });
      }
    }
  };
}
