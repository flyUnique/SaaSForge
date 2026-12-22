import type { FileParseToolCapability, FileParseToolOption } from '../../../shared/api/fileParsingToolFlowApi';
import { jsonSchemaSource } from '../../../shared/utils/jsonSchemaSource';
import { formatJsonWhitespace } from '../../../shared/utils/jsonFormatting';

const descriptions: Record<string, [string, string]> = {
  'pdf.inspect': ['PDF 信息检查', '检查 PDF 页数及页面清单，供后续按页处理。'],
  'pdf.native-text': ['PDF 原生文本', '提取 PDF 内嵌文本并生成文本产物。'],
  'pdf.render': ['PDF 页面渲染', '将 PDF 页面渲染为图片，供识别或区域处理。'],
  'image.normalize': ['图片标准化', '调整图片尺寸和图像增强参数，生成标准化图片。'],
  'region.crop': ['区域裁剪', '根据区域引用或矩形参数裁剪图片。'],
  'zip.member': ['ZIP 成员提取', '按成员顺序提取压缩包中的文件。'],
  'document.inspect-page': ['页面信息检查', '读取冻结页面信息，供流程条件判断使用。'],
  'document.native-extract': ['原生内容抽取', '从原生内容抽取结构化候选与证据。'],
  'document.ocr-extract': ['OCR 内容抽取', '通过 OCR 识别页面，生成结构化候选与识别证据。'],
  'document.layout-extract': ['版面内容抽取', '依据版面结构与区域配置抽取内容。'],
  'document.ai-extract': ['AI 多模态抽取', '通过 AI 多模态能力抽取结构化候选与证据。'],
  'candidate.collect-pages': ['页面结果收集', '收集各页抽取结果，供后续候选处理。'],
  'expression.eval': ['表达式求值', '接收共享表达式引擎计算的布尔结果。'],
  'candidate.normalize': ['候选归一化', '按配置对完整候选执行归一化处理。'],
  'builtin.clean': ['数据清洗', '按规则清洗候选字段并保留转换证据。'],
  'builtin.map': ['字段映射', '按映射规则转换候选字段与结构。'],
  'builtin.aggregate': ['数据聚合', '聚合同组候选并保留各输入来源。']
};

export function toolPresentation(tool: FileParseToolOption) {
  const { code, version } = tool.descriptor;
  const entry = version === '1' && Object.prototype.hasOwnProperty.call(descriptions, code) ? descriptions[code] : undefined;
  return entry ? { name: entry[0], description: entry[1] } : { name: code, description: '此工具版本尚未提供中文用途说明' };
}

export const capabilityLabels: Record<FileParseToolCapability, string> = {
  ARTIFACT_READ: '文件读取', ARTIFACT_WRITE: '文件写入', PREPROCESS: '原生预处理',
  OCR: 'OCR 引擎', AI: 'AI 模型', BUSINESS_READ: '业务只读端口', REMOTE_TOOL: '远程工具执行器'
};
export const targetLabels: Record<FileParseToolOption['descriptor']['supportedTargets'][number], string> = {
  IN_PROCESS: '应用进程', MANAGED_FUNCTION: '受控函数', SANDBOX: '沙箱'
};
export function dependencyLabels(tool: FileParseToolOption): string[] {
  return tool.descriptor.portGrants.length ? tool.descriptor.portGrants.map(grant => capabilityLabels[grant])
    : [tool.descriptor.effectClass === 'PURE' ? '纯计算' : '未声明端口依赖'];
}
export const effectLabels: Record<FileParseToolOption['descriptor']['effectClass'], string> = {
  PURE: '纯计算', LOCAL_ARTIFACT: '本地产物', EXTERNAL_CALL: '外部调用', READ_ONLY_BUSINESS: '业务只读'
};

export function schemaLiteral(schema: Record<string, unknown>): string {
  return formatJsonWhitespace(jsonSchemaSource(schema)?.literal ?? JSON.stringify(schema));
}
export type SchemaField = { id: string; name: string; path: string; type: string; required: boolean; constraints: string; description: string; children?: SchemaField[] };
const constraintNames: Record<string, string> = {
  minimum: '最小值', maximum: '最大值', exclusiveMinimum: '大于', exclusiveMaximum: '小于',
  multipleOf: '倍数', minLength: '最短长度', maxLength: '最长长度', minItems: '最少项数', maxItems: '最多项数',
  minProperties: '最少属性', maxProperties: '最多属性', pattern: '格式', enum: '可选值', const: '固定值', default: '默认值',
  additionalProperties: '额外属性', $ref: 'Schema 引用'
};
function object(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === 'object' && !Array.isArray(value);
}
/** Bounded summary; the full source remains available for recursive/union/extension Schemas. */
export function schemaFields(schema: Record<string, unknown>): SchemaField[] {
  let count = 0;
  function walk(node: Record<string, unknown> | boolean, path: string, name: string, required: boolean, depth: number): SchemaField | undefined {
    if (count >= 200 || depth > 8) return;
    const id = String(count++);
    if (typeof node === 'boolean') {
      return { id, name, path, required, type: node ? '任意值' : '禁止提供', constraints: '—', description: '—' };
    }
    const source = jsonSchemaSource(node);
    const constraints = Object.entries(constraintNames).filter(([key]) => Object.prototype.hasOwnProperty.call(node, key)).map(([key, label]) =>
      `${label}：${source?.children[key]?.literal ?? JSON.stringify(node[key])}`).join('；');
    const row: SchemaField = { id, name, path, required,
      type: Array.isArray(node.type) ? node.type.join(' / ') : typeof node.type === 'string' ? node.type : node.oneOf ? 'oneOf' : node.$ref ? '$ref' : '未限定',
      constraints: constraints || '—', description: typeof node.description === 'string' ? node.description : '—' };
    const children: SchemaField[] = [];
    function append(child: Record<string, unknown> | boolean, childPath: string, childName: string, childRequired: boolean) {
      const result = walk(child, childPath, childName, childRequired, depth + 1);
      if (result) children.push(result);
    }
    const requiredKeys = Array.isArray(node.required) ? node.required : [];
    if (object(node.properties)) for (const [key, child] of Object.entries(node.properties)) {
      if (object(child) || typeof child === 'boolean') append(child, path === '$' ? key : `${path}.${key}`, key, requiredKeys.includes(key));
    }
    if (object(node.items) || typeof node.items === 'boolean') append(node.items, `${path}[]`, '数组项 []', false);
    if (Array.isArray(node.oneOf)) node.oneOf.forEach((variant, index) => {
      if (object(variant) || typeof variant === 'boolean') append(variant, `${path}（分支 ${index + 1}）`, `分支 ${index + 1}`, false);
    });
    if (children.length) row.children = children;
    return row;
  }
  const root = walk(schema, '$', '根节点', false, 0);
  return root ? [root] : [];
}
