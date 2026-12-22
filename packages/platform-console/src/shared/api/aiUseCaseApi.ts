import { loadModelCatalogPages } from './modelCatalogPages';
import { versionString } from './strictValues';
import type {
  AiExecutionMode,
  CreateAiUseCasePayload,
  AiModelProfileSummary,
  AiPromptTemplateSnapshot,
  AiPromptTemplateStatus,
  AiUseCaseDetail,
  AiUseCaseScope,
  AiUseCaseSnapshot,
  AiUseCaseSummary,
  SaveAiUseCaseDraftPayload
} from '../../entities/ai/types';
import { requestJson } from './httpClient';

const executionModes: AiExecutionMode[] = ['SYNC', 'ASYNC'];
const scopes: AiUseCaseScope[] = ['APP_SHARED', 'TENANT_OVERRIDE'];
const templateStatuses: AiPromptTemplateStatus[] = ['DRAFT', 'ACTIVE', 'RETIRED'];

export async function listAiUseCases(signal?: AbortSignal): Promise<AiUseCaseSummary[]> {
  return array(await requestJson<unknown>('/ai/use-cases', { signal, cache: 'no-store' }), 'Invalid AI use case list').map(parseSummary);
}

export async function createAiUseCase(payload: CreateAiUseCasePayload): Promise<AiUseCaseDetail> {
  return parseDetail(await requestJson<unknown>('/ai/use-cases', {
    method: 'POST', body: JSON.stringify(payload)
  }));
}

export async function getAiUseCase(useCaseCode: string, signal?: AbortSignal): Promise<AiUseCaseDetail> {
  return parseDetail(await requestJson<unknown>(buildUseCasePath(useCaseCode), { signal, cache: 'no-store' }));
}

export async function createAiUseCaseTenantOverride(useCaseCode: string): Promise<AiUseCaseDetail> {
  return parseDetail(await requestJson<unknown>(`${buildUseCasePath(useCaseCode)}/tenant-override`, { method: 'POST' }));
}

export async function createAiUseCaseDraft(useCaseCode: string): Promise<AiUseCaseDetail> {
  return parseDetail(await requestJson<unknown>(`${buildUseCasePath(useCaseCode)}/draft`, { method: 'POST' }));
}

export async function saveAiUseCaseDraft(
  useCaseCode: string,
  payload: SaveAiUseCaseDraftPayload
): Promise<AiUseCaseDetail> {
  return parseDetail(await requestJson<unknown>(`${buildUseCasePath(useCaseCode)}/draft`, {
    method: 'PUT',
    body: JSON.stringify(payload)
  }));
}

export async function activateAiUseCaseTemplate(
  useCaseCode: string,
  templateVersion: number,
  expectedUseCaseVersionNo: string,
  expectedTemplateVersionNo: string
): Promise<AiUseCaseDetail> {
  return parseDetail(await requestJson<unknown>(
    `${buildUseCasePath(useCaseCode)}/templates/${templateVersion}/activate`,
    {
      method: 'POST',
      body: JSON.stringify({ expectedUseCaseVersionNo, expectedTemplateVersionNo })
    }
  ));
}

export async function createAiUseCaseSharedDraft(useCaseCode: string): Promise<AiUseCaseDetail> {
  return parseDetail(await requestJson<unknown>(`${buildUseCasePath(useCaseCode)}/shared-draft`, { method: 'POST' }));
}

export async function saveAiUseCaseSharedDraft(useCaseCode: string, payload: SaveAiUseCaseDraftPayload): Promise<AiUseCaseDetail> {
  return parseDetail(await requestJson<unknown>(`${buildUseCasePath(useCaseCode)}/shared-draft`, {
    method: 'PUT', body: JSON.stringify(payload)
  }));
}

export async function activateAiUseCaseSharedTemplate(useCaseCode: string, templateVersion: number,
  expectedUseCaseVersionNo: string, expectedTemplateVersionNo: string): Promise<AiUseCaseDetail> {
  return parseDetail(await requestJson<unknown>(`${buildUseCasePath(useCaseCode)}/shared-templates/${templateVersion}/activate`, {
    method: 'POST', body: JSON.stringify({ expectedUseCaseVersionNo, expectedTemplateVersionNo })
  }));
}

export async function enableAiUseCaseOverride(
  useCaseCode: string,
  expectedUseCaseVersionNo: string
): Promise<AiUseCaseDetail> {
  return parseDetail(await requestJson<unknown>(`${buildUseCasePath(useCaseCode)}/enable`, {
    method: 'POST',
    body: JSON.stringify({ expectedUseCaseVersionNo })
  }));
}

export async function disableAiUseCaseOverride(
  useCaseCode: string,
  expectedUseCaseVersionNo: string
): Promise<AiUseCaseDetail> {
  return parseDetail(await requestJson<unknown>(`${buildUseCasePath(useCaseCode)}/disable`, {
    method: 'POST',
    body: JSON.stringify({ expectedUseCaseVersionNo })
  }));
}

export async function deleteAiUseCaseTenantOverride(
  useCaseCode: string,
  expectedUseCaseVersionNo: string
): Promise<void> {
  await requestJson<unknown>(`${buildUseCasePath(useCaseCode)}/tenant-override`, {
    method: 'DELETE',
    body: JSON.stringify({ expectedUseCaseVersionNo })
  });
}

export async function listAiModelProfiles(): Promise<AiModelProfileSummary[]> {
  return loadModelCatalogPages('/ai/model-profiles', parseModelProfile);
}

export async function updateAiUseCaseModelProfile(
  useCaseCode: string, modelProfileCode: string, expectedUseCaseVersionNo: string
): Promise<AiUseCaseDetail> {
  return parseDetail(await requestJson<unknown>(`${buildUseCasePath(useCaseCode)}/model-profile`, {
    method: 'PUT',
    body: JSON.stringify({ modelProfileCode, expectedUseCaseVersionNo })
  }));
}

function buildUseCasePath(useCaseCode: string): string {
  return `/ai/use-cases/${encodeURIComponent(useCaseCode)}`;
}

function parseSummary(value: unknown): AiUseCaseSummary {
  const raw = object(value, 'Invalid AI use case summary');
  return {
    useCaseCode: text(raw.useCaseCode, 'Invalid AI use case code'),
    executionMode: enumValue(raw.executionMode, executionModes, 'Invalid AI execution mode'),
    modelProfileCode: text(raw.modelProfileCode, 'Invalid AI model profile code'),
    activeTemplateVersion: number(raw.activeTemplateVersion, 'Invalid AI template version'),
    enabled: booleanValue(raw.enabled, 'Invalid AI use case enabled flag'),
    scope: enumValue(raw.scope, scopes, 'Invalid AI use case scope'),
    hasTenantOverride: booleanValue(raw.hasTenantOverride, 'Invalid AI tenant override flag')
  };
}

function parseDetail(value: unknown): AiUseCaseDetail {
  const raw = object(value, 'Invalid AI use case detail');
  return {
    useCaseCode: text(raw.useCaseCode, 'Invalid AI use case code'),
    sharedUseCase: raw.sharedUseCase == null ? undefined : parseSnapshot(raw.sharedUseCase),
    tenantUseCase: raw.tenantUseCase == null ? undefined : parseSnapshot(raw.tenantUseCase),
    sharedTemplates: array(raw.sharedTemplates, 'Invalid shared prompt templates').map(parseTemplate),
    tenantTemplates: array(raw.tenantTemplates, 'Invalid tenant prompt templates').map(parseTemplate)
  };
}

function parseSnapshot(value: unknown): AiUseCaseSnapshot {
  const raw = object(value, 'Invalid AI use case snapshot');
  return {
    useCaseCode: text(raw.useCaseCode, 'Invalid AI use case code'),
    executionMode: enumValue(raw.executionMode, executionModes, 'Invalid AI execution mode'),
    allowRawInput: booleanValue(raw.allowRawInput, 'Invalid allowRawInput'),
    requiredSensitivePermission: optionalText(raw.requiredSensitivePermission),
    modelProfileCode: text(raw.modelProfileCode, 'Invalid AI model profile code'),
    activeTemplateVersion: number(raw.activeTemplateVersion, 'Invalid AI template version'),
    enabled: booleanValue(raw.enabled, 'Invalid AI use case enabled flag'),
    versionNo: versionString(raw.versionNo, 'Invalid AI use case version'),
    createdAt: text(raw.createdAt, 'Invalid createdAt'),
    updatedAt: text(raw.updatedAt, 'Invalid updatedAt')
  };
}

function parseTemplate(value: unknown): AiPromptTemplateSnapshot {
  const raw = object(value, 'Invalid prompt template');
  return {
    templateVersion: number(raw.templateVersion, 'Invalid template version'),
    systemPromptTemplate: text(raw.systemPromptTemplate, 'Invalid system prompt'),
    userPromptTemplate: text(raw.userPromptTemplate, 'Invalid user prompt'),
    variableSchemaJson: text(raw.variableSchemaJson, 'Invalid variable schema'),
    outputJsonSchema: text(raw.outputJsonSchema, 'Invalid output schema'),
    temperature: decimal(raw.temperature, 'Invalid temperature'),
    maxOutputTokens: number(raw.maxOutputTokens, 'Invalid maxOutputTokens'),
    status: enumValue(raw.status, templateStatuses, 'Invalid prompt status'),
    versionNo: versionString(raw.versionNo, 'Invalid prompt version'),
    createdAt: text(raw.createdAt, 'Invalid createdAt'),
    updatedAt: text(raw.updatedAt, 'Invalid updatedAt')
  };
}

function parseModelProfile(value: unknown): AiModelProfileSummary {
  const raw = object(value, 'Invalid AI model profile');
  const inputModalities = array(raw.inputModalities, 'Invalid AI input modalities')
    .map(value => enumValue(value, ['TEXT', 'IMAGE', 'AUDIO'] as const, 'Invalid AI input modality'));
  if (!inputModalities.includes('TEXT') || new Set(inputModalities).size !== inputModalities.length) {
    throw new Error('Invalid AI input modalities');
  }
  return {
    code: text(raw.code, 'Invalid AI model profile code'),
    providerCode: text(raw.providerCode, 'Invalid AI provider code'),
    modelName: text(raw.modelName, 'Invalid AI model name'),
    inputModalities,
    maxInputTokens: positiveNumber(raw.maxInputTokens, 'Invalid maxInputTokens'),
    maxOutputTokens: positiveNumber(raw.maxOutputTokens, 'Invalid maxOutputTokens')
  };
}

function positiveNumber(value: unknown, message: string): number {
  const parsed = number(value, message);
  if (parsed < 1) throw new Error(message);
  return parsed;
}

function array(value: unknown, message: string): unknown[] {
  if (!Array.isArray(value)) {
    throw new Error(message);
  }
  return value;
}

type RawRecord = Record<string, unknown>;

function object(value: unknown, message: string): RawRecord {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error(message);
  }
  return value as RawRecord;
}

function enumValue<T extends string>(value: unknown, candidates: readonly T[], message: string): T {
  const normalized = text(value, message);
  if (!candidates.includes(normalized as T)) {
    throw new Error(message);
  }
  return normalized as T;
}



function text(value: unknown, message: string): string {
  if (typeof value !== 'string' || !value.trim()) {
    throw new Error(message);
  }
  return value.trim();
}

function optionalText(value: unknown): string | undefined {
  return typeof value === 'string' && value.trim() ? value.trim() : undefined;
}

function booleanValue(value: unknown, message: string): boolean {
  if (typeof value !== 'boolean') {
    throw new Error(message);
  }
  return value;
}

function number(value: unknown, message: string): number {
  const parsed = typeof value === 'number' ? value : Number.NaN;
  if (!Number.isSafeInteger(parsed) || parsed < 0) {
    throw new Error(message);
  }
  return parsed;
}

function decimal(value: unknown, message: string): string {
  if (typeof value === 'number' && Number.isFinite(value)) {
    return String(value);
  }
  if (typeof value === 'string' && value.trim() && Number.isFinite(Number(value))) {
    return value.trim();
  }
  throw new Error(message);
}
