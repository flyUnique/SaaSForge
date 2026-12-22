import type { AiDeploymentModel, AiManagedModel, AiModelConfig, AiModelRevision, UpdateAiModelPayload } from '../../entities/ai/modelTypes';
import { requestJson } from './httpClient';
import { normalizePageQuery, parsePageResult, toPageQuerySearchParams } from './pageResult';
import type { PageQuery, PageResult } from './pageTypes';
import { arrayValue, booleanValue, enumValue, integerValue, internalId, objectValue, versionString } from './strictValues';
import { text as requiredText } from './wire';

export async function listAiModels(query: Partial<PageQuery> & { search?: string } = {}): Promise<PageResult<AiManagedModel>> {
  const params = toPageQuerySearchParams(normalizePageQuery(query));
  if (query.search?.trim()) params.set('search', query.search.trim());
  return parsePageResult(await requestJson<unknown>(`/ai/models?${params}`), parseModel);
}
export async function listAiDeploymentDefaults(): Promise<AiDeploymentModel[]> {
  return arrayValue(await requestJson<unknown>('/ai/models/deployment-defaults'), parseDeployment);
}
export async function listAiGatewayModels(query: Partial<PageQuery> = {}): Promise<PageResult<AiDeploymentModel>> {
  const params = toPageQuerySearchParams(normalizePageQuery(query));
  return parsePageResult(await requestJson<unknown>(`/ai/models/gateway?${params}`), parseDeployment);
}
export async function syncAiGatewayModels(): Promise<{ imported: number; skipped: number }> {
  const raw = objectValue(await requestJson<unknown>('/ai/models/gateway/sync', { method: 'POST' }));
  return { imported: integerValue(raw.imported, 0), skipped: integerValue(raw.skipped, 0) };
}
export async function createAiModel(payload: AiModelConfig): Promise<AiManagedModel> {
  return parseModel(await requestJson<unknown>('/ai/models', { method: 'POST', body: JSON.stringify(payload) }));
}
export async function updateAiModel(code: string, payload: UpdateAiModelPayload): Promise<AiManagedModel> {
  return parseModel(await requestJson<unknown>(modelPath(code), { method: 'PUT', body: JSON.stringify(payload) }));
}
export async function setAiModelEnabled(code: string, enabled: boolean, expectedVersionNo: string): Promise<AiManagedModel> {
  return parseModel(await requestJson<unknown>(`${modelPath(code)}/${enabled ? 'enable' : 'disable'}`, {
    method: 'POST', body: JSON.stringify({ expectedVersionNo })
  }));
}
export async function listAiModelRevisions(code: string, query: Partial<PageQuery> = {}): Promise<PageResult<AiModelRevision>> {
  return parsePageResult(await requestJson<unknown>(`${modelPath(code)}/revisions?${toPageQuerySearchParams(normalizePageQuery(query))}`), value => {
    const raw = objectValue(value);
    return { ...parseModel(raw), action: enumValue(raw.action, ['CREATE', 'UPDATE', 'ENABLE', 'DISABLE'] as const),
      actorId: internalId(raw.actorId), occurredAt: requiredText(raw.occurredAt) };
  });
}
function modelPath(code: string) { return `/ai/models/${encodeURIComponent(code)}`; }
function parseDeployment(value: unknown): AiDeploymentModel {
  const raw = objectValue(value);
  const inputModalities = arrayValue(raw.inputModalities, value => enumValue(value, ['TEXT', 'IMAGE', 'AUDIO'] as const));
  if (!inputModalities.includes('TEXT') || new Set(inputModalities).size !== inputModalities.length) throw new Error('Invalid AI input modalities');
  return { code: requiredText(raw.code), modelName: requiredText(raw.modelName), inputModalities,
    maxInputTokens: integerValue(raw.maxInputTokens, 1), maxOutputTokens: integerValue(raw.maxOutputTokens, 1),
    imageInputTokenReserve: integerValue(raw.imageInputTokenReserve, 1), audioInputTokenReserve: integerValue(raw.audioInputTokenReserve, 1) };
}
function parseModel(value: unknown): AiManagedModel {
  const raw = objectValue(value);
  return { ...parseDeployment(raw), enabled: booleanValue(raw.enabled), versionNo: versionString(raw.versionNo),
    createdAt: requiredText(raw.createdAt), updatedAt: requiredText(raw.updatedAt) };
}
