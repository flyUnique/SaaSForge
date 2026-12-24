import { unzipSync } from 'fflate';
import { sampleImage } from './parseEvidence';
import { sampleDocument, attachmentUrl } from './parseRequests';
import { candidateOutput, expressionResult, objectValue } from './parseToolCandidates';
import { checksum, MockFailure, type Fields } from './runtime';

// A rejected form has no run id. A file that fails after submission does.
export class ToolRunFailure extends Error {
  constructor(
    readonly code: string,
    message: string
  ) {
    super(message);
  }
}

type Reference = { toolDebugArtifactId: string; checksumSha256: string };
export type ToolFile = { fileCode?: string; blob: Blob; ref: Reference };
export type StoreArtifact = (role: string, filename: string, blob: Blob) => Promise<Reference>;
type Command = {
  toolCode: string;
  sessionId: string;
  runId: string;
  input: Fields;
  parameters: Fields;
  execution: Fields;
  file?: ToolFile;
  store: StoreArtifact;
};

export const jsonBlob = (value: unknown) => new Blob([JSON.stringify(value)], { type: 'application/json' });

function index(value: unknown, label: string) {
  if (typeof value !== 'number' || !Number.isInteger(value) || value < 0 || value > 9999)
    throw new MockFailure('请填写 ' + label + '，范围为 0 至 9999');
  return value;
}

async function member(blob: Blob, order: number, parameters: Fields) {
  let current = 0;
  const allowed = parameters.allowedContentTypes;
  const maximum = Math.min(Number(parameters.maxMemberBytes ?? 20971520), 20971520);
  let tooLarge = false;
  try {
    const files = unzipSync(new Uint8Array(await blob.arrayBuffer()), {
      filter: (item) => {
        if (item.name.endsWith('/') || current++ !== order) return false;
        tooLarge = item.originalSize > maximum;
        return !tooLarge;
      }
    });
    const [entry] = Object.entries(files);
    if (entry) {
      const [path, data] = entry;
      const types: Record<string, string> = {
        pdf: 'application/pdf',
        txt: 'text/plain',
        json: 'application/json',
        csv: 'text/csv',
        jpeg: 'image/jpeg',
        jpg: 'image/jpeg',
        webp: 'image/webp',
        png: 'image/png'
      };
      const extension = path.split('.').pop()?.toLowerCase() ?? '';
      const type = types[extension];
      if (typeof type !== 'string' || (Array.isArray(allowed) && !allowed.includes(type)))
        throw new ToolRunFailure('FILE_PARSE_ARCHIVE_UNSUPPORTED_MEMBER_TYPE', '不支持此成员的文件类型');
      return { blob: new Blob([new Uint8Array(data)], { type }), extension };
    }
  } catch (error) {
    if (error instanceof ToolRunFailure) throw error;
    throw new ToolRunFailure('FILE_PARSE_ARCHIVE_DAMAGED', '压缩包无法读取，请重新选择 ZIP 文件');
  }
  if (tooLarge) throw new ToolRunFailure('FILE_PARSE_ARCHIVE_MEMBER_TOO_LARGE', '成员文件过大');
  throw new ToolRunFailure('TOOL_DEBUG_EXECUTION_FAILED', '该成员序号不存在，请核对压缩包后重新执行');
}

async function imageOutput(file: Blob, parameters: Fields, crop: boolean) {
  const rect = crop ? objectValue(parameters.rectangle, 'rectangle') : { x: 0, y: 0, width: 1, height: 1 };
  const { x, y, width, height } = rect as Record<string, number>;
  if (
    ![x, y, width, height].every(Number.isFinite) ||
    x < 0 ||
    y < 0 ||
    width <= 0 ||
    height <= 0 ||
    x + width > 1 ||
    y + height > 1
  )
    throw new MockFailure('裁剪矩形必须在图片范围内，请使用 0 到 1 之间的坐标');
  const image = await createImageBitmap(file).catch(() => {
    throw new ToolRunFailure('TOOL_DEBUG_IMAGE_INVALID', '无法读取图片，请重新上传');
  });
  try {
    const w = image.width * width,
      h = image.height * height;
    const scale = Math.min(1, Number(parameters.maxWidth ?? 4096) / w, Number(parameters.maxHeight ?? 4096) / h);
    if (!Number.isFinite(scale) || scale <= 0) throw new MockFailure('图片尺寸无效');
    const canvas = document.createElement('canvas');
    canvas.width = Math.max(1, Math.round(w * scale));
    canvas.height = Math.max(1, Math.round(h * scale));
    canvas
      .getContext('2d')!
      .drawImage(image, x * image.width, y * image.height, w, h, 0, 0, canvas.width, canvas.height);
    return new Promise<Blob>((resolve, reject) =>
      canvas.toBlob((blob) => (blob ? resolve(blob) : reject(new MockFailure('图片生成失败'))), 'image/png')
    );
  } finally {
    image.close();
  }
}

const textPages = ['资料提交确认单\n运营组\nTotal:123.45', '附件清单\n材料已核对'];
function extractCandidate(toolCode: string, parameters: Fields, execution: Fields, text: string) {
  if (toolCode === 'document.layout-extract') {
    const rules = objectValue(parameters.layoutRules, 'layoutRules');
    if (!Array.isArray(rules.fields) || !rules.fields.length)
      throw new MockFailure('请提供版面规则 layoutRules.fields');
    return Object.fromEntries(
      rules.fields.map((item) => {
        const { target, anchor } = objectValue(item, '版面规则');
        const marker = objectValue(anchor, 'anchor').text;
        if (typeof target !== 'string' || !/^\/[^/]+$/.test(target) || typeof marker !== 'string' || !marker)
          throw new MockFailure('请填写目标路径和锚点文字');
        const line = text.split('\n').find((line) => line.includes(marker));
        return [target.slice(1), line?.split(marker)[1]?.trim() ?? null];
      })
    );
  }
  if (toolCode === 'document.ai-extract') {
    const variables = objectValue(execution.variables, '模板变量');
    if ('page' in variables || 'outputSchema' in variables)
      throw new MockFailure('page 和 outputSchema 为保留变量，请从模板变量中移除');
    const schema = objectValue(execution.outputSchema, '输出结构');
    const values: Fields = {
      ...sampleDocument,
      summary: sampleDocument.title + ' · ' + sampleDocument.department,
      text
    };
    const names = Object.keys(objectValue(schema.properties ?? {}, 'properties'));
    return names.length ? Object.fromEntries(names.map((key) => [key, values[key] ?? null])) : values;
  }
  return { text };
}

export async function executeTool({ toolCode, sessionId, runId, input, parameters, execution, file, store }: Command) {
  if (toolCode === 'expression.eval') return expressionResult(input, execution);
  if (toolCode.startsWith('candidate.') || toolCode.startsWith('builtin.'))
    return candidateOutput(toolCode, input, parameters, sessionId, runId);
  if (!file) throw new MockFailure('请先上传文件');
  const { ref: source, blob } = file;
  const pageIndex = index(input.pageIndex ?? 0, 'pageIndex');
  if (blob.type === 'application/pdf' && pageIndex >= textPages.length)
    throw new MockFailure('演示 PDF 仅包含两页，请选择页码 0 或 1');
  if (toolCode === 'pdf.inspect') {
    const pages = textPages.map((_, pageIndex) => ({ pageIndex }));
    const inspection = { pageCount: pages.length, pages };
    await store('INSPECTION', 'inspection.json', jsonBlob(inspection));
    return { ...inspection, source };
  }
  if (toolCode === 'pdf.render') {
    const image = await sampleImage(pageIndex === 1 ? attachmentUrl : undefined);
    return { artifact: await store('PREPARED', 'page-' + (pageIndex + 1) + '.png', image) };
  }
  if (toolCode === 'zip.member') {
    const order = index(input.memberOrder, 'memberOrder');
    const data = await member(blob, order, parameters);
    return { artifact: await store('PREPARED', 'member-' + (order + 1) + '.' + data.extension, data.blob) };
  }
  if (toolCode === 'image.normalize' || toolCode === 'region.crop') {
    const crop = toolCode === 'region.crop';
    const image = await imageOutput(blob, parameters, crop);
    return { artifact: await store('PREPARED', crop ? 'crop.png' : 'normalized.png', image) };
  }
  const text =
    blob.type.startsWith('text/') || blob.type === 'application/json'
      ? await blob.text()
      : (textPages[pageIndex] ?? textPages[0]);
  if (toolCode === 'pdf.native-text')
    return {
      artifact: await store(
        'NATIVE_TEXT',
        'page-' + (pageIndex + 1) + '.txt',
        new Blob([text], { type: 'text/plain' })
      ),
      textLength: text.length
    };
  if (toolCode === 'document.inspect-page')
    return { nativeTextLength: blob.type.startsWith('image/') ? 0 : text.length };
  const candidate = extractCandidate(toolCode, parameters, execution, text);
  const projection = jsonBlob(candidate);
  const ai = toolCode === 'document.ai-extract';
  const native = toolCode === 'document.native-extract';
  const raw = native
    ? await store('NATIVE_RAW', 'native.txt', new Blob([text], { type: 'text/plain' }))
    : await store(
        ai ? 'AI_RAW' : 'OCR_RAW',
        ai ? 'ai-raw.json' : 'ocr-raw.json',
        jsonBlob({ executionProfile: execution.executionProfile, result: ai ? candidate : { text } })
      );
  const extracted = await store('EXTRACTED_JSON', 'candidate.json', projection);
  return {
    candidate,
    raw,
    extracted,
    source,
    page: { pageIndex, source },
    fieldEvidence: [],
    diagnostics: [],
    projectionDigest: await checksum(await projection.arrayBuffer()),
    ...(native ? {} : ai ? { nativeInvocationId: runId + '1' } : { nativeRecognitionId: runId + '2' })
  };
}
