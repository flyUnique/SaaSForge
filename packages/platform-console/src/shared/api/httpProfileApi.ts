import type { HttpEndpointProfile, HttpProfilePayload, HttpProfileStatus } from '../../entities/http-profile/types';
import { requestJson } from './httpClient';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import type { PageQuery, PageResult } from './pageTypes';
import { arrayValue, booleanValue, enumValue, internalId, longNumber, objectValue, optionalInternalId, optionalText, textValue, versionString } from './strictValues';
export type HttpProfileQuery = PageQuery & { status?: HttpProfileStatus; keyword?: string };
const path = (id: string) => `/http-endpoint-profiles/${encodeURIComponent(internalId(id))}`;
export function parseHttpProfile(value: unknown): HttpEndpointProfile {
  const raw = objectValue(value);
  return {
    id: internalId(raw.id), profileCode: textValue(raw.profileCode), profileName: textValue(raw.profileName), baseUrl: textValue(raw.baseUrl),
    allowedPathPatterns: arrayValue(raw.allowedPathPatterns, textValue),
    allowedMethods: arrayValue(raw.allowedMethods, value => enumValue(value, ['GET', 'POST', 'PUT', 'PATCH', 'DELETE'] as const)),
    allowedHeaderNames: arrayValue(raw.allowedHeaderNames, textValue), allowPrivateNetwork: booleanValue(raw.allowPrivateNetwork),
    authType: enumValue(raw.authType, ['NONE','BASIC','BEARER','API_KEY','OAUTH2_CLIENT_CREDENTIALS','OAUTH2_AUTHORIZATION_CODE','HTTP_MESSAGE_SIGNATURE','AWS_SIGV4'] as const), enabled: booleanValue(raw.enabled),
    credentialId:optionalInternalId(raw.credentialId),tlsCredentialId:optionalInternalId(raw.tlsCredentialId),oauthConnectionId:optionalInternalId(raw.oauthConnectionId),scopes:raw.scopes==null?[]:arrayValue(raw.scopes,textValue),audience:optionalText(raw.audience),authOptions:raw.authOptions==null?{}:objectValue(raw.authOptions), timeoutSeconds: longNumber(raw.timeoutSeconds), versionNo: versionString(raw.versionNo),
    createdAt: optionalText(raw.createdAt), updatedAt: optionalText(raw.updatedAt), createdBy: optionalInternalId(raw.createdBy), updatedBy: optionalInternalId(raw.updatedBy)
  };
}
export async function listHttpEndpointProfiles(query: HttpProfileQuery, signal?: AbortSignal): Promise<PageResult<HttpEndpointProfile>> {
  const params = toPageQuerySearchParams(query);
  if (query.status) params.set('status', query.status);
  if (query.keyword) params.set('keyword', query.keyword);
  return parsePageResult(await requestJson<unknown>(`/http-endpoint-profiles?${params}`, { signal, cache: 'no-store' }), parseHttpProfile);
}
export async function getHttpEndpointProfile(id: string, signal?: AbortSignal) {
  const profile = parseHttpProfile(await requestJson<unknown>(path(id), { signal, cache: 'no-store' }));
  if (profile.id !== id) throw new Error('端点详情与当前选择不一致');
  return profile;
}
export async function createHttpEndpointProfile(payload: HttpProfilePayload) {
  return parseHttpProfile(await requestJson<unknown>('/http-endpoint-profiles', { method: 'POST', body: JSON.stringify(payload) }));
}
export async function updateHttpEndpointProfile(id: string, payload: HttpProfilePayload & { versionNo: string }) {
  return parseHttpProfile(await requestJson<unknown>(path(id), { method: 'PUT', body: JSON.stringify({ ...payload, versionNo: versionString(payload.versionNo) }) }));
}
export async function enableHttpEndpointProfile(id: string, versionNo: string) {
  return parseHttpProfile(await requestJson<unknown>(`${path(id)}/activate`, { method: 'POST', body: JSON.stringify({ versionNo: versionString(versionNo) }) }));
}
export async function disableHttpEndpointProfile(id: string, versionNo: string) {
  return parseHttpProfile(await requestJson<unknown>(`${path(id)}/disable`, { method: 'POST', body: JSON.stringify({ versionNo: versionString(versionNo) }) }));
}

export type HttpCallbackPayload = { path: string; method: string; headers: Record<string, string>; body: string; idempotencyKey: string };
export async function submitHttpCallback(profileId: string, payload: HttpCallbackPayload): Promise<{ jobId: string }> {
  const raw = objectValue(await requestJson<unknown>(`${path(profileId)}/async-invocations`, { method: 'POST', body: JSON.stringify(payload) }));
  return { jobId: internalId(raw.jobId) };
}
