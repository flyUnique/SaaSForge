import { expect, it } from 'vitest';
import { authoringTool } from '../tool-flow/fileParseToolFlowAuthoringFixtures';
import { parseJsonSchemaSource } from '../../../shared/utils/jsonSchemaSource';
import { parseJsonSource } from '../../../shared/utils/jsonSource';
import { toolPresentation, schemaFields, schemaLiteral, dependencyLabels } from './fileParseToolCatalogModel';

it('describes only the exact registered built-in version and preserves unknown identities', () => {
  const tool = { ...authoringTool, descriptor: { ...authoringTool.descriptor, code: 'pdf.render' } };
  expect(toolPresentation(tool)).toMatchObject({ name: 'PDF 页面渲染', description: expect.stringContaining('图片') });
  expect(toolPresentation({ ...tool, descriptor: { ...tool.descriptor, version: '2' } }))
    .toMatchObject({ name: 'pdf.render', description: '此工具版本尚未提供中文用途说明' });
  expect(toolPresentation(authoringTool).name).toBe('fixture.read');
});

it('does not label an effectful tool as pure just because it has no port declarations', () => {
  expect(dependencyLabels(authoringTool)).toEqual(['纯计算']);
  expect(dependencyLabels({ ...authoringTool, descriptor: { ...authoringTool.descriptor, effectClass: 'LOCAL_ARTIFACT' } }))
    .toEqual(['未声明端口依赖']);
});

it('includes boolean property schemas rather than silently omitting their fields', () => {
  expect(schemaFields({ type: 'object', properties: { free: true, blocked: false } })[0]?.children).toEqual(expect.arrayContaining([
    expect.objectContaining({ path: 'free', type: '任意值' }), expect.objectContaining({ path: 'blocked', type: '禁止提供' })
  ]));
});

it('shows required nested schema fields and numeric constraints without rounding their source tokens', () => {
  const text = '{"type":"object","required":["amount"],"properties":{"amount":{"type":"number","minimum":9007199254740993.123456789},"options":{"type":"object","properties":{"enabled":{"type":"boolean"}}}}}';
  const schema = parseJsonSchemaSource(parseJsonSource(text));
  expect(schemaLiteral(schema)).toContain('\n  "type": "object",\n');
  expect(schemaLiteral(schema)).toContain('"minimum": 9007199254740993.123456789');
  expect(schemaFields(schema)[0]?.children).toEqual(expect.arrayContaining([
    expect.objectContaining({ path: 'amount', required: true, type: 'number', constraints: expect.stringContaining('9007199254740993.123456789') }),
    expect.objectContaining({ path: 'options', children: [expect.objectContaining({ path: 'options.enabled', name: 'enabled', required: false, type: 'boolean' })] })
  ]));
});

it('groups object properties, array items and union branches under their actual parents', () => {
  const [root] = schemaFields({ type: 'object', properties: {
    options: { type: 'object', required: ['enabled'], properties: { enabled: { type: 'boolean', description: '是否启用' } } },
    pages: { type: 'array', items: { type: 'object', properties: { index: { type: 'integer' } } } },
    choice: { oneOf: [{ type: 'string' }, { type: 'object', properties: { value: { type: 'number' } } }] }
  } });
  expect(root?.name).toBe('根节点');
  expect(root?.children?.map(row => row.name)).toEqual(['options', 'pages', 'choice']);
  expect(root?.children?.[0]?.children).toEqual([expect.objectContaining({ name: 'enabled', required: true, description: '是否启用' })]);
  expect(root?.children?.[1]?.children).toEqual([expect.objectContaining({ name: '数组项 []', children: [expect.objectContaining({ name: 'index' })] })]);
  expect(root?.children?.[2]?.children).toEqual([
    expect.objectContaining({ name: '分支 1', type: 'string' }),
    expect.objectContaining({ name: '分支 2', children: [expect.objectContaining({ name: 'value' })] })
  ]);
});

it.each([
  ['pdf.inspect', 'PDF 信息检查'], ['pdf.native-text', 'PDF 原生文本'], ['pdf.render', 'PDF 页面渲染'],
  ['image.normalize', '图片标准化'], ['region.crop', '区域裁剪'], ['zip.member', 'ZIP 成员提取'],
  ['document.inspect-page', '页面信息检查'], ['document.native-extract', '原生内容抽取'], ['document.ocr-extract', 'OCR 内容抽取'],
  ['document.layout-extract', '版面内容抽取'], ['document.ai-extract', 'AI 多模态抽取'], ['candidate.collect-pages', '页面结果收集'],
  ['candidate.normalize', '候选归一化'], ['builtin.clean', '数据清洗'], ['builtin.map', '字段映射'], ['builtin.aggregate', '数据聚合'],
  ['expression.eval', '表达式求值']
])('describes the current registered %s v1', (code, name) => {
  const tool = { ...authoringTool, descriptor: { ...authoringTool.descriptor, code, version: '1' } };
  expect(toolPresentation(tool)).toMatchObject({ name, description: expect.any(String) });
  if (code === 'expression.eval') expect(toolPresentation(tool).description).toContain('布尔');
});

it('does not infer a built-in identity from a v2 number or a copied standalone provenance alone', () => {
  for (const descriptor of [
    { code: 'extension.unknown', version: '2', provenanceContract: 'independent-tool-debug/v2' },
    { code: 'constructor', version: '2', provenanceContract: 'independent-tool-debug/v2' },
    { code: 'pdf.render', version: '3', provenanceContract: 'independent-tool-debug/v2' },
    { code: 'pdf.render', version: '2', provenanceContract: 'extension-provenance/v2' },
    { code: 'pdf.render', version: '2', provenanceContract: 'independent-tool-debug/v2' }
  ]) expect(toolPresentation({ ...authoringTool, descriptor: { ...authoringTool.descriptor, ...descriptor } }))
    .toEqual({ name: descriptor.code, description: '此工具版本尚未提供中文用途说明' });
});
