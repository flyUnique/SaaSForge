import { internalId as validateInternalId } from './strictValues';
import { requestJson, requestMultipart } from './httpClient';
import { internalId, versionString, objectValue as object, textValue as text, longNumber as number, enumValue, booleanValue, arrayValue } from './strictValues';
export type DocumentTemplateType = 'DOCX_TEXT' | 'PDF_ACROFORM';
export type DocumentTemplateStatus = 'DRAFT' | 'ACTIVE' | 'RETIRED';
export type DocumentTemplateMappingStatus = 'DRAFT' | 'ACTIVE' | 'RETIRED';

export type DocumentFieldMappingRule = {
  targetField: string;
  sourcePath: string;
  type: 'TEXT' | 'CHECKBOX';
  required: boolean;
  defaultValue?: string | null;
  transforms?: unknown[];
  onValue?: string | null;
  offValue?: string | null;
  invertBoolean?: boolean;
};

export type DocumentTemplateMappingDefinition = {
  fields: DocumentFieldMappingRule[];
};

export type DocumentTemplateFile = {
  fileCode: string;
  filename: string;
  contentType: string;
  sizeBytes: number;
  checksumSha256: string;
};

export type DocumentTemplateMapping = {
  id: string;
  appId: string;
  templateId: string;
  mappingCode: string;
  mappingName: string;
  status: DocumentTemplateMappingStatus;
  definition: DocumentTemplateMappingDefinition;
  versionNo: string;
};

export type DocumentTemplate = {
  id: string;
  appId: string;
  templateCode: string;
  templateVersion: string;
  templateName: string;
  templateType: DocumentTemplateType;
  sourceType: 'FILE_ASSET' | 'LOCAL_PATH';
  contentType: string;
  checksumSha256: string;
  status: DocumentTemplateStatus;
  configPayload: Record<string, unknown>;
  versionNo: string;
  draftRevisionId: string | null;
  publishedRevisionId: string | null;
  currentFile: DocumentTemplateFile | null;
  mappings: DocumentTemplateMapping[];
};

export type SaveDocumentTemplatePayload = {
  versionNo?: string;
  templateCode: string;
  templateVersion: string;
  templateName: string;
  templateType: DocumentTemplateType;
  status?: DocumentTemplateStatus;
  configPayload?: Record<string, unknown>;
};

export type SaveDocumentTemplateMappingPayload = {
  versionNo?: string;
  mappingCode: string;
  mappingName: string;
  status?: DocumentTemplateMappingStatus;
  definition: DocumentTemplateMappingDefinition;
};

export async function listDocumentTemplates(signal?: AbortSignal): Promise<DocumentTemplate[]> {
  const data = await requestJson<unknown[]>('/document/templates', { method: 'GET', signal });
  return arrayValue(data, parseDocumentTemplate);
}

export async function createDocumentTemplate(
  payload: SaveDocumentTemplatePayload,
  file: File
): Promise<DocumentTemplate> {
  return uploadTemplate('/document/templates', payload, file);
}

export async function updateDocumentTemplate(
  templateId: string,
  payload: SaveDocumentTemplatePayload
): Promise<DocumentTemplate> {
  return parseDocumentTemplate(await requestJson<unknown>(
    `/document/templates/${encodeURIComponent(validateInternalId(templateId))}`,
    {
      method: 'PUT',
      body: JSON.stringify(compact(payload))
    }
  ));
}

export async function replaceDocumentTemplateFile(
  templateId: string,
  versionNo: string,
  file: File
): Promise<DocumentTemplate> {
  const path = `/document/templates/${encodeURIComponent(validateInternalId(templateId))}/file?versionNo=${encodeURIComponent(versionNo)}`;
  return uploadTemplate(path, null, file);
}

export async function retireDocumentTemplate(templateId: string, versionNo: string): Promise<DocumentTemplate> {
  return parseDocumentTemplate(await requestJson<unknown>(
    `/document/templates/${encodeURIComponent(validateInternalId(templateId))}/retire`,
    {
      method: 'POST',
      body: JSON.stringify({ versionNo })
    }
  ));
}

export async function deleteDocumentTemplate(
  templateId: string,
  versionNo: string,
  reason: string
): Promise<void> {
  await requestJson<unknown>(`/document/templates/${encodeURIComponent(validateInternalId(templateId))}`, {
    method: 'DELETE',
    body: JSON.stringify({ versionNo, reason })
  });
}

export async function createDocumentTemplateMapping(
  templateId: string,
  payload: SaveDocumentTemplateMappingPayload
): Promise<DocumentTemplate> {
  return parseDocumentTemplate(await requestJson<unknown>(
    `/document/templates/${encodeURIComponent(validateInternalId(templateId))}/mappings`,
    {
      method: 'POST',
      body: JSON.stringify(compact(payload))
    }
  ));
}

export async function updateDocumentTemplateMapping(
  templateId: string,
  mappingId: string,
  payload: SaveDocumentTemplateMappingPayload
): Promise<DocumentTemplate> {
  return parseDocumentTemplate(await requestJson<unknown>(
    `/document/templates/${encodeURIComponent(validateInternalId(templateId))}/mappings/${encodeURIComponent(validateInternalId(mappingId))}`,
    {
      method: 'PUT',
      body: JSON.stringify(compact(payload))
    }
  ));
}

export async function deleteDocumentTemplateMapping(
  templateId: string,
  mappingId: string,
  versionNo: string
): Promise<void> {
  await requestJson<unknown>(
    `/document/templates/${encodeURIComponent(validateInternalId(templateId))}/mappings/${encodeURIComponent(validateInternalId(mappingId))}`,
    {
      method: 'DELETE',
      body: JSON.stringify({ versionNo })
    }
  );
}

async function uploadTemplate(
  path: string,
  payload: SaveDocumentTemplatePayload | null,
  file: File
) {
  const formData = new FormData();
  if (payload) {
    formData.set('metadata', new Blob([JSON.stringify(compact(payload))], { type: 'application/json' }));
  }
  formData.set('file', file);

  return parseDocumentTemplate(await requestMultipart<unknown>(path, formData));
}

function parseDocumentTemplate(value: unknown): DocumentTemplate {
  const raw = object(value);
  return {
    id: internalId(raw.id),
    appId: internalId(raw.appId),
    templateCode: text(raw.templateCode),
    templateVersion: text(raw.templateVersion),
    templateName: text(raw.templateName),
    templateType: templateType(raw.templateType),
    sourceType: enumValue(raw.sourceType, ['FILE_ASSET', 'LOCAL_PATH']),
    contentType: text(raw.contentType),
    checksumSha256: text(raw.checksumSha256),
    status: status(raw.status),
    configPayload: object(raw.configPayload),
    versionNo: versionString(raw.versionNo),
    draftRevisionId: raw.draftRevisionId === null ? null : internalId(raw.draftRevisionId),
    publishedRevisionId: raw.publishedRevisionId === null ? null : internalId(raw.publishedRevisionId),
    currentFile: raw.currentFile === null ? null : parseFile(raw.currentFile),
    mappings: arrayValue(raw.mappings, parseMapping)
  };
}

function parseFile(value: unknown): DocumentTemplateFile {
  const raw = object(value);
  return {
    fileCode: text(raw.fileCode),
    filename: text(raw.filename),
    contentType: text(raw.contentType),
    sizeBytes: number(raw.sizeBytes),
    checksumSha256: text(raw.checksumSha256)
  };
}

function parseMapping(value: unknown): DocumentTemplateMapping {
  const raw = object(value);
  return {
    id: internalId(raw.id),
    appId: internalId(raw.appId),
    templateId: internalId(raw.templateId),
    mappingCode: text(raw.mappingCode),
    mappingName: text(raw.mappingName),
    status: mappingStatus(raw.status),
    definition: mappingDefinition(raw.definition),
    versionNo: versionString(raw.versionNo)
  };
}

function templateType(value: unknown): DocumentTemplateType { return enumValue(value, ['DOCX_TEXT', 'PDF_ACROFORM']); }
function status(value: unknown): DocumentTemplateStatus { return enumValue(value, ['DRAFT', 'ACTIVE', 'RETIRED']); }
function mappingStatus(value: unknown): DocumentTemplateMappingStatus { return enumValue(value, ['DRAFT', 'ACTIVE', 'RETIRED']); }

function mappingDefinition(value: unknown): DocumentTemplateMappingDefinition {
  const raw = object(value);
  return {
    fields: arrayValue(raw.fields, parseFieldRule)
  };
}

function parseFieldRule(value: unknown): DocumentFieldMappingRule {
  const raw = object(value);
  return {
    targetField: text(raw.targetField),
    sourcePath: text(raw.sourcePath),
    type: enumValue(raw.type, ['TEXT', 'CHECKBOX']),
    required: booleanValue(raw.required),
    defaultValue: raw.defaultValue == null ? null : text(raw.defaultValue),
    transforms: arrayValue(raw.transforms, value => value),
    onValue: raw.onValue == null ? null : text(raw.onValue),
    offValue: raw.offValue == null ? null : text(raw.offValue),
    invertBoolean: booleanValue(raw.invertBoolean)
  };
}

function compact<T extends Record<string, unknown>>(value: T): Record<string, unknown> {
  return Object.fromEntries(Object.entries(value).filter(([, entry]) => entry !== undefined));
}
