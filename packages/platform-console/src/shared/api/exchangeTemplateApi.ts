import { metadataScopeField } from './metadataScopeContract';
import { requestJson } from './httpClient';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import type { PageQuery } from './pageTypes';
import { arrayValue, booleanValue, enumValue, integerValue, longString, objectValue, optionalId, optionalText, textValue } from './strictValues';
import type { ExchangeListQuery, ExchangeVersionStatus } from './dataExchangeApi';

export type ExchangeTemplate = { id: string; templateCode: string; direction: 'IMPORT' | 'EXPORT'; metadataScope: 'APP' | 'TENANT'; tenantId?: string; currentPublishedVersionId?: string; enabled: boolean; updatedAt?: string };
export async function listExchangeTemplates(page: ExchangeListQuery) {
  const params = toPageQuerySearchParams(page);
  if (page.keyword?.trim()) params.set('keyword', page.keyword.trim());
  if (page.enabled !== undefined) params.set('enabled', String(page.enabled));
  return parsePageResult(await requestJson<unknown>(`/data-exchange/templates?${params}`), parseTemplate);
}
function parseTemplate(value: unknown): ExchangeTemplate {
    const row = objectValue(value);
    const template: ExchangeTemplate = { id: longString(row.id), templateCode: textValue(row.templateCode), direction: enumValue(row.direction, ['IMPORT', 'EXPORT']), metadataScope: metadataScopeField(row, ['APP', 'TENANT']), tenantId: optionalId(row.tenantId), currentPublishedVersionId: optionalId(row.currentPublishedVersionId), enabled: booleanValue(row.enabled), updatedAt: optionalText(row.updatedAt) };
    if ((template.metadataScope === 'TENANT') !== Boolean(template.tenantId)) throw new Error('模板归属范围无效');
    return template;
}
export function exchangeMetadataScope(metadataScope: 'APP' | 'TENANT') {
  return enumValue(metadataScope, ['APP', 'TENANT']);
}

export type ExchangeTemplateVersion = {
  versionId: string; resourceId: string; versionNo: number; source: 'ONLINE' | 'CODE'; status: ExchangeVersionStatus;
  contentDigest: string; processingMode: 'DIRECT_WRITE' | 'TEMPLATE_FILL' | 'STRICT_TEMPLATE'; templateFileCode?: string;
  queryVersionId?: string; importHandlerCode?: string; importCommitMode?: 'ATOMIC' | 'PARTIAL';
  importExecutionMode?: 'AUTO_EXECUTE' | 'REQUIRE_CONFIRMATION'; definition: Record<string, unknown>; maxRows: number; timeoutSeconds: number;
};
export type CreateExchangeTemplateVersion = Pick<ExchangeTemplateVersion, 'processingMode' | 'queryVersionId' | 'importHandlerCode' |
  'importCommitMode' | 'importExecutionMode' | 'definition' | 'maxRows' | 'timeoutSeconds'>;
export type ExchangeImportHandler = { handlerCode: string; supportedCommitModes: Array<'ATOMIC' | 'PARTIAL'> };
export type TemplateVersionReceipt = Pick<ExchangeTemplateVersion,
  'resourceId' | 'versionId' | 'versionNo' | 'source' | 'status' | 'contentDigest'>;
export type TemplateValidation = { versionId: string; valid: boolean; validationStatus: string; templateFileCode?: string; contentDigest: string };
const statuses = ['DRAFT', 'PENDING_REVIEW', 'PUBLISHED', 'REJECTED', 'ARCHIVED'] as const;
function templatePath(id: string) { return `/data-exchange/templates/${longString(id)}`; }
function versionPath(id: string) { return `/data-exchange/template-versions/${longString(id)}`; }
function mutation(path: string, body?: unknown, method = 'POST') {
  return requestJson<unknown>(path, { method, body: body === undefined ? undefined : JSON.stringify(body) });
}
export async function createExchangeTemplate(input: Pick<ExchangeTemplate, 'templateCode' | 'direction' | 'metadataScope'>) {
  return parseTemplate(await mutation('/data-exchange/templates', input));
}
export async function getExchangeTemplate(id: string) { return parseTemplate(await requestJson(templatePath(id))); }
export async function listExchangeTemplateVersions(id: string, page: PageQuery) {
  return parsePageResult(await requestJson(`${templatePath(id)}/versions?${toPageQuerySearchParams(page)}`), parseVersion);
}
export async function getExchangeTemplateVersion(id: string) { return parseVersion(await requestJson(versionPath(id))); }
export async function createExchangeTemplateVersion(id: string, input: CreateExchangeTemplateVersion) {
  const receipt = parseReceipt(await mutation(`${templatePath(id)}/versions`, input), 'DRAFT');
  if (receipt.resourceId !== id) throw new Error('版本归属与当前模板不一致');
  return parseVersion({ ...input, ...receipt });
}

// The write receipt is authoritative. A second GET can fail or refer to a later edit.
export async function updateExchangeTemplateDraft(id: string, expectedContentDigest: string, definition: Record<string, unknown>) {
  const result = await mutation(versionPath(id), { expectedContentDigest, definition }, 'PUT');
  return { ...parseReceipt(result, 'DRAFT', id), definition };
}
export async function validateExchangeTemplateVersion(id: string) {
  return parseValidation(await mutation(`${versionPath(id)}/validate`), id);
}
export async function uploadExchangeTemplateWorkbook(id: string, expectedContentDigest: string, fileCode: string) {
  return parseValidation(await mutation(`${versionPath(id)}/workbook`, { expectedContentDigest, fileCode }, 'PUT'), id);
}
export async function submitExchangeTemplateVersion(id: string) {
  return parseReceipt(await mutation(`${versionPath(id)}/submit`), 'PENDING_REVIEW', id);
}
export async function approveExchangeTemplateVersion(id: string) {
  return parseReceipt(await mutation(`${versionPath(id)}/approve`), 'PUBLISHED', id);
}
export async function rejectExchangeTemplateVersion(id: string, reason: string) {
  return parseReceipt(await mutation(`${versionPath(id)}/reject`, { reason }), 'REJECTED', id);
}
export async function archiveExchangeTemplateVersion(id: string) {
  return parseReceipt(await mutation(`${versionPath(id)}/archive`), 'ARCHIVED', id);
}
export async function setExchangeTemplateEnabled(id: string, enabled: boolean) { await mutation(`${templatePath(id)}/${enabled ? 'enable' : 'disable'}`); }
export async function listExchangeImportHandlers(): Promise<ExchangeImportHandler[]> {
  return arrayValue(await requestJson('/data-exchange/import-handlers'), value => {
    const raw = objectValue(value);
    return { handlerCode: textValue(raw.handlerCode), supportedCommitModes: arrayValue(raw.supportedCommitModes,
      item => enumValue(item, ['ATOMIC', 'PARTIAL'])) };
  });
}
function parseVersionHeader(raw: Record<string, unknown>): TemplateVersionReceipt {
  return {
    versionId: longString(raw.versionId), resourceId: longString(raw.resourceId), versionNo: integerValue(raw.versionNo, 1),
    source: enumValue(raw.source, ['ONLINE', 'CODE']), status: enumValue(raw.status, statuses), contentDigest: textValue(raw.contentDigest)
  };
}

function parseReceipt(value: unknown, status: ExchangeVersionStatus, versionId?: string) {
  const raw = objectValue(value);
  const receipt = parseVersionHeader(raw);
  if (raw.resourceType !== 'TEMPLATE' || receipt.status !== status || (versionId && receipt.versionId !== versionId)) {
    throw new Error('模板操作结果与请求不一致，请重新打开版本核对');
  }
  return receipt;
}

function parseVersion(value: unknown): ExchangeTemplateVersion {
  const raw = objectValue(value);
  return { ...parseVersionHeader(raw),
    processingMode: enumValue(raw.processingMode, ['DIRECT_WRITE', 'TEMPLATE_FILL', 'STRICT_TEMPLATE']),
    templateFileCode: optionalText(raw.templateFileCode), queryVersionId: optionalId(raw.queryVersionId),
    importHandlerCode: optionalText(raw.importHandlerCode), importCommitMode: raw.importCommitMode == null ? undefined : enumValue(raw.importCommitMode, ['ATOMIC', 'PARTIAL'] as const),
    importExecutionMode: raw.importExecutionMode == null ? undefined : enumValue(raw.importExecutionMode, ['AUTO_EXECUTE', 'REQUIRE_CONFIRMATION'] as const),
    definition: objectValue(raw.definition), maxRows: integerValue(raw.maxRows, 1), timeoutSeconds: integerValue(raw.timeoutSeconds, 1) };
}
function parseValidation(value: unknown, versionId: string): TemplateValidation {
  const raw = objectValue(value);
  const valid = booleanValue(raw.valid);
  const validationStatus = textValue(raw.validationStatus);
  if (longString(raw.versionId) !== versionId || valid !== (validationStatus === 'VALID')) {
    throw new Error('模板校验结果与请求不一致，请重新打开版本核对');
  }
  return { versionId, valid, validationStatus,
    templateFileCode: optionalText(raw.templateFileCode), contentDigest: textValue(raw.contentDigest) };
}
