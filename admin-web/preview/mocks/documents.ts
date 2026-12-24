import { strToU8, zipSync } from 'fflate';
import type { createFilesDemo } from './files';
import { historyResult, publicationActions } from './history';
import { checksum, advance, MockFailure, record, type DemoRequest, type Fields } from './runtime';

type Template = Fields & {
  id: string;
  versionNo: string;
  draftRevisionId: string | null;
  publishedRevisionId: string | null;
  mappings: Fields[];
};
const now = () => new Date().toISOString();
const docx = 'application/vnd.openxmlformats-officedocument.wordprocessingml.document';
function source() {
  const files = {
    '[Content_Types].xml': strToU8(
      '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Override PartName="/word/document.xml" ContentType="' +
        docx +
        '.main+xml"/></Types>'
    ),
    '_rels/.rels': strToU8(
      '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="doc" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>'
    ),
    'word/document.xml': strToU8(
      '<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:t>服务协议</w:t></w:r></w:p><w:p><w:r><w:t>签约单位：{{customerName}}</w:t></w:r></w:p></w:body></w:document>'
    )
  };
  return new File([zipSync(files)], '服务协议.docx', { type: docx });
}
export function createDocuments(files: ReturnType<typeof createFilesDemo>) {
  let sequence = 9200;
  const next = () => String(++sequence);
  const initial = source();
  files.add('demo-contract', initial.name, async () => initial);
  const base: Template = {
    id: '4101',
    appId: '10',
    templateCode: 'SERVICE_DOC',
    templateName: '服务协议文档',
    templateVersion: 'v1',
    templateType: 'DOCX_TEXT',
    sourceType: 'FILE_ASSET',
    contentType: docx,
    checksumSha256: 'demo-contract',
    status: 'ACTIVE',
    versionNo: '1',
    draftRevisionId: null,
    publishedRevisionId: '7101',
    createdAt: now(),
    configPayload: {},
    currentFile: {
      fileCode: 'demo-contract',
      filename: initial.name,
      contentType: docx,
      sizeBytes: String(initial.size),
      checksumSha256: 'demo-contract'
    },
    mappings: [
      {
        id: '4201',
        appId: '10',
        templateId: '4101',
        versionNo: '1',
        mappingCode: 'DEFAULT',
        mappingName: '默认映射',
        status: 'ACTIVE',
        definition: {
          fields: [
            {
              targetField: 'customerName',
              sourcePath: 'customerName',
              type: 'TEXT',
              required: true,
              transforms: [],
              invertBoolean: false
            }
          ]
        }
      }
    ]
  };
  const list = [base];
  const snapshots = new Map<string, Template>([['7101', structuredClone(base)]]);
  function options() {
    return {
      documents: list.flatMap((template) => {
        const published = template.publishedRevisionId && snapshots.get(template.publishedRevisionId);
        if (!published || published.status !== 'ACTIVE') return [];
        return [
          {
            documentTemplateId: published.id,
            documentRevisionId: template.publishedRevisionId,
            templateCode: published.templateCode,
            templateVersion: published.templateVersion,
            templateName: published.templateName,
            templateType: published.templateType,
            placeholders: [],
            mappings: published.mappings
              .filter((item) => item.status === 'ACTIVE')
              .map((item) => ({
                documentMappingId: item.id,
                mappingCode: item.mappingCode,
                mappingName: item.mappingName,
                definition: item.definition
              }))
          }
        ];
      })
    };
  }
  function draft(item: Template) {
    item.draftRevisionId = next();
    item.updatedAt = now();
    snapshots.set(item.draftRevisionId, structuredClone(item));
    return item;
  }
  function versions(request: DemoRequest, item: Template) {
    return historyResult(request, () =>
      [...snapshots]
        .filter(([, row]) => row.id === item.id)
        .map(([id, snapshot], index) => {
          const draft = item.draftRevisionId === id,
            effective = item.publishedRevisionId === id;
          return {
            id,
            versionNo: snapshot.versionNo,
            revisionNo: index + 1,
            snapshot,
            effective,
            status: draft ? 'DRAFT' : effective ? 'PUBLISHED' : 'ARCHIVED',
            actions: publicationActions(draft, true),
            apply: () => {
              item.draftRevisionId = null;
              item.publishedRevisionId = item.status === 'ACTIVE' ? id : null;
              item.versionNo = String(Number(item.versionNo) + 1);
            }
          };
        })
    );
  }
  async function upload({ body, params }: DemoRequest, existing?: Template) {
    const file = body.file;
    if (!(file instanceof File) || !file.size) throw new MockFailure('请选择模板文件');
    const metadata: Fields = body.metadata instanceof Blob ? JSON.parse(await body.metadata.text()) : {};
    if (
      !existing &&
      list.some((row) => row.templateCode === metadata.templateCode && row.templateVersion === metadata.templateVersion)
    )
      throw new MockFailure('模板编码和版本已存在');
    const checksumSha256 = await checksum(await file.arrayBuffer());
    const versionNo = existing ? advance(existing.versionNo, params.get('versionNo')) : '1';
    const fileCode = 'template-' + next();
    files.add(fileCode, file.name, async () => file);
    const currentFile = {
      fileCode,
      filename: file.name,
      sizeBytes: String(file.size),
      checksumSha256,
      contentType: file.type
    };
    const item = existing ?? {
      id: next(),
      appId: '10',
      mappings: [],
      configPayload: {},
      sourceType: 'FILE_ASSET',
      versionNo,
      draftRevisionId: null,
      publishedRevisionId: null,
      createdAt: now(),
      ...metadata
    };
    Object.assign(item, { versionNo, contentType: file.type, checksumSha256, currentFile });
    if (!existing) list.unshift(item);
    return draft(item);
  }
  function handle(request: DemoRequest) {
    const { path, method, body } = request;
    const [, area, resource, id, op, mappingId] = path.split('/');
    if (resource === 'DOCUMENT_TEMPLATE' && area === 'metadata-changes')
      return versions(
        request,
        record(list, (row) => row.id === id)
      );
    if (path === '/contracts/templates/document-options') return options();
    if (area !== 'document' || resource !== 'templates') return;
    if (!id && method === 'GET') return list;
    if (!id && method === 'POST') return upload(request);
    const item = record(list, (row) => row.id === id);
    if (op === 'file' && method === 'POST') return upload(request, item);
    if (op === 'mappings') {
      const mapping = mappingId ? record(item.mappings, (row) => row.id === mappingId) : undefined;
      const versionNo = mapping ? advance(String(mapping.versionNo), body.versionNo) : '1';
      if (method === 'DELETE' && mapping) {
        if (mapping.id === '4201') throw new MockFailure('合同模板正在使用此字段映射');
        item.mappings.splice(item.mappings.indexOf(mapping), 1);
      } else if (method === 'POST' || method === 'PUT') {
        if (item.mappings.some((entry) => entry !== mapping && entry.mappingCode === body.mappingCode))
          throw new MockFailure('字段映射编码重复');
        const fields = (body.definition as Fields).fields as Fields[];
        const payload = {
          ...body,
          versionNo,
          definition: { fields: fields.map((field) => ({ transforms: [], invertBoolean: false, ...field })) }
        };
        if (mapping) Object.assign(mapping, payload);
        else item.mappings.unshift({ ...payload, id: next(), appId: '10', templateId: id });
      } else return;
      item.versionNo = String(Number(item.versionNo) + 1);
      draft(item);
      return method === 'DELETE' ? null : item;
    }
    const versionNo = advance(item.versionNo, body.versionNo);
    if (method === 'DELETE') {
      if (item.status !== 'RETIRED' || item.draftRevisionId || item.publishedRevisionId || item === base)
        throw new MockFailure('模板仍在使用，无法删除');
      list.splice(list.indexOf(item), 1);
      return null;
    }
    if (method === 'PUT' && !op) Object.assign(item, body, { versionNo });
    else if (op === 'retire' && method === 'POST') Object.assign(item, { status: 'RETIRED', versionNo });
    else return;
    return draft(item);
  }
  return { handle, options };
}
