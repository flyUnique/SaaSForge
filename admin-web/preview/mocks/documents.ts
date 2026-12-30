import {
  documentCodeError,
  trimDocumentText
} from '../../../packages/platform-console/src/features/document-template/documentCode';
import { validateDocumentTemplateFile } from '../../../packages/platform-console/src/features/document-template/templateFileValidation';
import { demoDocumentBytes, demoDocumentSource, docx, readDocumentSource, type DocumentSource } from './documentSource';
import type { createFilesDemo } from './files';
import { historyResult } from './history';
import { checksum, advance, nextRevision, MockFailure, record, type DemoRequest, type Fields } from './runtime';

type Template = Fields & {
  id: string;
  versionNo: string;
  draftRevisionId: string | null;
  publishedRevisionId: string | null;
  mappings: Fields[];
};
const now = () => new Date().toISOString();
function text(value: unknown, label: string) {
  if (typeof value !== 'string' || !value.trim()) throw new MockFailure('请填写' + label);
  return trimDocumentText(value);
}

function code(value: unknown) {
  const result = text(value, '编码');
  const error = documentCodeError(result);
  if (error) throw new MockFailure(error, 400, 'DOCUMENT_TEMPLATE_CODE_INVALID');
  return result;
}

function compare(left: unknown, right: unknown) {
  return String(left) < String(right) ? -1 : String(left) > String(right) ? 1 : 0;
}

function changed(current: Fields, next: Fields) {
  return Object.entries(next).some(([key, value]) => JSON.stringify(current[key]) !== JSON.stringify(value));
}

function mappingDefinition(input: unknown) {
  const fields = (input as Fields)?.fields;
  if (!Array.isArray(fields)) throw new MockFailure('字段映射需要 fields 数组');
  const targets = new Set<string>();
  return {
    fields: fields.map((field: Fields) => {
      text(field.targetField, '目标字段');
      text(field.sourcePath, '来源路径');
      const target = String(field.targetField);
      if (targets.has(target)) throw new MockFailure('目标字段重复：' + target);
      targets.add(target);
      if (field.type === 'CHECKBOX') {
        text(field.onValue, '选中值');
        text(field.offValue, '未选中值');
      } else if (field.type !== 'TEXT') throw new MockFailure('字段类型只支持 TEXT 和 CHECKBOX');
      const transforms = field.transforms ?? [];
      if (
        !Array.isArray(transforms) ||
        transforms.some((item) => !['TRIM', 'UPPERCASE', 'DECIMAL', 'DATE', 'JOIN'].includes(item))
      )
        throw new MockFailure('字段转换规则不正确');
      return {
        targetField: field.targetField,
        sourcePath: field.sourcePath,
        type: field.type,
        required: field.required === true,
        defaultValue: field.defaultValue ?? null,
        transforms,
        onValue: field.onValue ?? null,
        offValue: field.offValue ?? null,
        invertBoolean: field.invertBoolean === true
      };
    })
  };
}

/** Revisions and mapping definitions belong to the App. Files stay in their uploading tenant. */
export function createDocumentApplication(appId: string, sampleTenantId: string) {
  let sequence = 9200;
  const next = () => String(++sequence);
  const bytes = demoDocumentBytes();
  const initial = demoDocumentSource(bytes);
  const sources = new Map<string, DocumentSource & { tenantId: string; file: File }>([
    ['demo-contract', { variables: ['customerName'], tenantId: sampleTenantId, file: initial }]
  ]);
  function sourceFor(snapshot: Template) {
    const source = sources.get(String((snapshot.currentFile as Fields).fileCode));
    if (!source)
      throw new MockFailure('模板源文件不存在，请替换文件后重试', 409, 'DOCUMENT_PUBLICATION_SOURCE_REQUIRED');
    return source;
  }
  const base: Template = {
    id: '4101',
    appId,
    templateCode: 'SERVICE_DOC',
    templateName: '服务协议文档',
    templateVersion: 'v1',
    templateType: 'DOCX_TEXT',
    sourceType: 'FILE_ASSET',
    contentType: docx,
    checksumSha256: '',
    status: 'ACTIVE',
    versionNo: '2',
    draftRevisionId: null,
    publishedRevisionId: '7101',
    createdAt: now(),
    configPayload: {},
    currentFile: {
      fileCode: 'demo-contract',
      filename: initial.name,
      contentType: docx,
      sizeBytes: String(initial.size),
      checksumSha256: ''
    },
    mappings: [
      {
        id: '4201',
        appId,
        templateId: '4101',
        versionNo: '0',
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
  base.mappings[0].definition = mappingDefinition(base.mappings[0].definition);
  const list = [base];
  const snapshots = new Map<string, Template>([['7101', structuredClone(base)]]);
  const publications = new Set(['7101']);
  // Digest the very same bytes the demo file endpoint serves, before the first read.
  let initialized: Promise<void> | undefined;
  function ready() {
    return (initialized ??= checksum(bytes).then((hash) => {
      for (const row of [base, snapshots.get('7101')!]) {
        row.checksumSha256 = hash;
        (row.currentFile as Fields).checksumSha256 = hash;
      }
    }));
  }
  function revisions(templateId: string) {
    return [...snapshots].filter(([, row]) => row.id === templateId);
  }
  return { appId, next, sources, sourceFor, list, snapshots, initial, sampleTenantId, publications, ready, revisions };
}

export function createDocuments(
  files: ReturnType<typeof createFilesDemo>,
  tenantId: string,
  application: ReturnType<typeof createDocumentApplication>,
  mappingInUse: (templateId: string, mappingId: string) => boolean
) {
  const { appId, next, sources, sourceFor, list, snapshots, initial, sampleTenantId } = application;
  if (tenantId === sampleTenantId) files.add('demo-contract', initial.name, async () => initial);

  function detail(item: Template) {
    return sourceFor(item).tenantId === tenantId ? item : { ...item, currentFile: null };
  }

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
            placeholders: sourceFor(published).variables,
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
  function metadata(body: Fields, existing?: Template) {
    const templateCode = code(body.templateCode);
    const templateVersion = text(body.templateVersion, '模板版本');
    const templateName = text(body.templateName, '模板名称');
    if (
      existing?.publishedRevisionId &&
      (templateCode !== existing.templateCode || templateVersion !== existing.templateVersion)
    )
      throw new MockFailure('已发布模板的编码和版本不能修改', 409, 'DOCUMENT_TEMPLATE_IDENTITY_IMMUTABLE');
    if (
      list.some(
        (row) => row !== existing && row.templateCode === templateCode && row.templateVersion === templateVersion
      )
    )
      throw new MockFailure('模板编码和版本已存在', 409);
    if (existing && body.templateType !== existing.templateType)
      throw new MockFailure('请通过替换文件更改模板类型', 409, 'DOCUMENT_TEMPLATE_TYPE_REPLACE_REQUIRED');
    return {
      templateCode,
      templateVersion,
      templateName,
      status: body.status ?? 'ACTIVE',
      configPayload: body.configPayload ?? {}
    };
  }

  function draft(item: Template) {
    // Each stage advances the template head separately from changes to the template or mapping itself.
    item.draftRevisionId = next();
    item.updatedAt = now();
    snapshots.set(item.draftRevisionId, structuredClone(item));
    item.versionNo = nextRevision(item.versionNo);
    return detail(item);
  }

  function versions(request: DemoRequest, item: Template) {
    const historyRows = () =>
      application.revisions(item.id).map(([id, snapshot], index) => {
        const draft = item.draftRevisionId === id;
        const published = item.publishedRevisionId === id;
        const {
          appId,
          templateCode,
          templateVersion,
          templateName,
          templateType,
          sourceType,
          contentType,
          checksumSha256,
          status,
          configPayload,
          versionNo,
          currentFile,
          mappings
        } = snapshot;
        const source = {
          type: sourceType,
          fileTenantId: sourceFor(snapshot).tenantId,
          fileCode: (currentFile as Fields).fileCode,
          localPath: null
        };
        return {
          id,
          versionNo: [id, item.versionNo, checksumSha256].join(':'),
          revisionNo: index + 1,
          native: true,
          changedAt: String(snapshot.updatedAt ?? snapshot.createdAt),
          snapshot: {
            template: {
              id: item.id,
              appId,
              templateCode,
              templateVersion,
              templateName,
              templateType,
              source,
              contentType,
              checksumSha256,
              status,
              configPayload,
              versionNo
            },
            mappings
          },
          effective: published && status === 'ACTIVE',
          status: draft ? 'DRAFT' : published ? 'PUBLISHED' : 'HISTORICAL',
          actions: [
            { action: 'PUBLISH', label: '发布', available: draft, reason: draft ? undefined : '仅当前草稿可以发布' }
          ],
          apply: () => {
            if (status !== 'ACTIVE' && status !== 'RETIRED')
              throw new MockFailure('请先将发布后的状态设为启用或停用', 409, 'DOCUMENT_PUBLICATION_SOURCE_REQUIRED');
            const { publicationError } = sourceFor(snapshot);
            if (status === 'ACTIVE' && publicationError)
              throw new MockFailure(publicationError, 409, 'DOCUMENT_TEMPLATE_FILE_INVALID');
            item.draftRevisionId = null;
            item.publishedRevisionId = id;
            application.publications.add(id);
            item.versionNo = nextRevision(item.versionNo);
            item.updatedAt = now();
          }
        };
      });
    return historyResult(request, historyRows, { scope: 'APP', appId });
  }

  async function upload({ body, params }: DemoRequest, existing?: Template) {
    const file = body.file;
    if (!(file instanceof File)) throw new MockFailure('请选择模板文件');
    const error = validateDocumentTemplateFile(file);
    if (error) throw new MockFailure(error, 400, 'DOCUMENT_TEMPLATE_FILE_INVALID');
    const templateType = file.type === 'application/pdf' ? 'PDF_ACROFORM' : 'DOCX_TEXT';
    const payload: Fields = body.metadata instanceof Blob ? JSON.parse(await body.metadata.text()) : {};
    if (!existing && payload.templateType !== templateType)
      throw new MockFailure('文件与模板类型不匹配', 400, 'DOCUMENT_TEMPLATE_FILE_INVALID');
    const bytes = await file.arrayBuffer();
    const [checksumSha256, source] = await Promise.all([checksum(bytes), readDocumentSource(bytes, templateType)]);
    const versionNo = existing ? advance(existing.versionNo, params.get('versionNo')) : '0';
    const item = existing ?? {
      ...metadata(payload),
      id: next(),
      appId,
      mappings: [] as Fields[],
      sourceType: 'FILE_ASSET',
      versionNo,
      draftRevisionId: null,
      publishedRevisionId: null,
      createdAt: now()
    };
    const fileCode = 'template-' + next();
    sources.set(fileCode, { ...source, tenantId, file });
    files.add(fileCode, file.name, async () => file);
    const currentFile = {
      fileCode,
      filename: file.name,
      sizeBytes: String(file.size),
      checksumSha256,
      contentType: file.type
    };
    Object.assign(item, { versionNo, templateType, contentType: file.type, checksumSha256, currentFile });
    if (!existing) {
      item.mappings.push({
        id: next(),
        appId: item.appId,
        templateId: item.id,
        mappingCode: 'default',
        mappingName: '默认字段映射',
        status: 'ACTIVE',
        definition: { fields: [] },
        versionNo: '0'
      });
      list.push(item);
    }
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
    if (!id && method === 'GET')
      return list
        .map(detail)
        .sort((a, b) => compare(a.templateCode, b.templateCode) || compare(a.templateVersion, b.templateVersion));
    if (!id && method === 'POST') return upload(request);
    const item = record(list, (row) => row.id === id);
    if (method === 'GET' && !op) return detail(item);
    if (op === 'file' && method === 'POST') return upload(request, item);
    if (op === 'mappings') {
      const mapping = mappingId ? record(item.mappings, (row) => row.id === mappingId) : undefined;
      const versionNo = mapping ? advance(String(mapping.versionNo), body.versionNo) : '0';
      if (method === 'DELETE' && mapping) {
        if (mappingInUse(id, mappingId))
          throw new MockFailure('合同模板正在使用此字段映射', 409, 'DOCUMENT_TEMPLATE_MAPPING_IN_USE');
        item.mappings.splice(item.mappings.indexOf(mapping), 1);
      } else if (method === 'POST' || method === 'PUT') {
        const mappingCode = code(body.mappingCode);
        if (item.mappings.some((entry) => entry !== mapping && entry.mappingCode === mappingCode))
          throw new MockFailure('字段映射编码重复');
        const payload = {
          mappingCode,
          mappingName: text(body.mappingName, '映射名称'),
          status: body.status ?? 'ACTIVE',
          definition: mappingDefinition(body.definition)
        };
        if (mapping && !changed(mapping, payload)) return { ...item, currentFile: null };
        if (mapping) Object.assign(mapping, payload, { versionNo });
        else item.mappings.push({ ...payload, versionNo, id: next(), appId: item.appId, templateId: id });
        item.mappings.sort((a, b) => compare(a.mappingCode, b.mappingCode));
      } else return;
      draft(item);
      return method === 'DELETE' ? null : { ...item, currentFile: null };
    }
    const versionNo = advance(item.versionNo, body.versionNo);
    if (method === 'DELETE') {
      if (item.status !== 'RETIRED')
        throw new MockFailure('请先停用模板', 409, 'DOCUMENT_TEMPLATE_DELETE_REQUIRES_RETIRED');
      if ([...snapshots.values()].some((row) => row.id === id))
        throw new MockFailure('存在内容历史的模板不能删除', 409, 'DOCUMENT_TEMPLATE_HISTORY_RETAINED');
      list.splice(list.indexOf(item), 1);
      return null;
    }
    if (method === 'PUT' && !op) {
      const changes = metadata(body, item);
      if (!changed(item, changes)) return detail(item);
      Object.assign(item, changes, { versionNo });
    } else if (op === 'retire' && method === 'POST') Object.assign(item, { status: 'RETIRED', versionNo });
    else return;
    return draft(item);
  }
  return { handle, options };
}
