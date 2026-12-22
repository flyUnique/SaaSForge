import { isInternalId } from '../utils/internalId';
import { requestJson } from './httpClient';
import { parseMetadataOwner, type MetadataOwner } from './metadataOwnerContract';

export type ExchangeInstallationReview = {
  state: 'NOT_SUBMITTED' | 'PENDING' | 'APPROVED' | 'REJECTED';
  submittedBy?: string; submittedAt?: string; reviewedBy?: string; reviewedAt?: string;
  authority?: 'ORDINARY' | 'SUPER_ADMIN_OVERRIDE'; reason?: string;
};
export type ExchangeInstallationCandidate = {
  versionId: string; resourceId: string; resourceType: 'EXCHANGE_DATA_SOURCE' | 'EXCHANGE_QUERY_VERSION' | 'EXCHANGE_TEMPLATE';
  resourceCode: string; owner: MetadataOwner; subjectDigest: string; contentDigest: string; bindingDigest: string; inputJson: string;
  createdBy: string; lastEditedBy: string; createdAt: string; review: ExchangeInstallationReview;
  validationState: 'VALID' | 'MISSING' | 'CHANGED' | 'EXPIRED'; validationExpiresAt?: string;
  canSubmit: boolean; canReview: boolean; canOverride: boolean;
};
export type ExchangeInstallationCandidatePage = { installationId: string; items: ExchangeInstallationCandidate[]; total: string; pageNo: number; pageSize: number };
export type ExchangeInstallationDecision = { subjectDigest: string; outcome: 'APPROVED' | 'REJECTED'; superAdministratorOverride: boolean; reason?: string };

export async function listExchangeInstallationCandidates(installationId: string, pageNo = 1, pageSize = 10): Promise<ExchangeInstallationCandidatePage> {
  const query = new URLSearchParams({ pageNo: String(integer(pageNo, 1, 2147483647)), pageSize: String(integer(pageSize, 1, 100)) });
  const raw = record(await requestJson<unknown>(`${root(installationId)}?${query.toString()}`));
  if (id(raw.installationId) !== installationId || !Array.isArray(raw.items)) invalid();
  return { installationId, items: raw.items.map(candidate), total: decimal(raw.total),
    pageNo: integer(raw.pageNo, 1, 2147483647), pageSize: integer(raw.pageSize, 1, 100) };
}

export async function submitExchangeInstallationCandidate(installationId: string, versionId: string, subjectDigest: string): Promise<ExchangeInstallationCandidate> {
  const result = exact(await requestJson<unknown>(`${root(installationId)}/${id(versionId)}/submissions`, post({ subjectDigest: digest(subjectDigest) })), versionId, subjectDigest);
  if (result.review.state === 'NOT_SUBMITTED') invalid();
  return result;
}

export async function decideExchangeInstallationCandidate(installationId: string, versionId: string, input: ExchangeInstallationDecision): Promise<ExchangeInstallationCandidate> {
  const command: ExchangeInstallationDecision = { subjectDigest: digest(input.subjectDigest), outcome: outcome(input.outcome),
    superAdministratorOverride: boolean(input.superAdministratorOverride), reason: optional(input.reason, (value) => text(value, 2000)) };
  if (command.superAdministratorOverride && !command.reason) invalid();
  const result = exact(await requestJson<unknown>(`${root(installationId)}/${id(versionId)}/decisions`, post(command)), versionId, input.subjectDigest);
  if (result.review.state !== input.outcome || result.review.authority !== (input.superAdministratorOverride ? 'SUPER_ADMIN_OVERRIDE' : 'ORDINARY')) invalid();
  return result;
}

function exact(value: unknown, versionId: string, subjectDigest: string) { const result = candidate(value); if (result.versionId !== versionId || result.subjectDigest !== subjectDigest) invalid(); return result; }
function root(installationId: string) { return `/metadata-releases/installations/${id(installationId)}/exchange-candidates`; }
function candidate(value: unknown): ExchangeInstallationCandidate {
  const raw = record(value);
  const resourceType = raw.resourceType;
  if (resourceType !== 'EXCHANGE_DATA_SOURCE' && resourceType !== 'EXCHANGE_QUERY_VERSION' && resourceType !== 'EXCHANGE_TEMPLATE') invalid();
  const owner = parseMetadataOwner(raw.owner);
  if (owner.scope === 'GLOBAL') invalid();
  const validationState = raw.validationState;
  if (validationState !== 'VALID' && validationState !== 'MISSING' && validationState !== 'CHANGED' && validationState !== 'EXPIRED') invalid();
  if (typeof raw.inputJson !== 'string' || raw.inputJson.length > 262144) invalid();
  try { const input: unknown = JSON.parse(raw.inputJson); record(input); } catch { invalid(); }
  return { versionId: id(raw.versionId), resourceId: id(raw.resourceId), resourceType, resourceCode: text(raw.resourceCode), owner,
    subjectDigest: digest(raw.subjectDigest), contentDigest: digest(raw.contentDigest), bindingDigest: digest(raw.bindingDigest), inputJson: raw.inputJson,
    createdBy: id(raw.createdBy), lastEditedBy: id(raw.lastEditedBy), createdAt: timestamp(raw.createdAt), review: review(raw.review), validationState,
    validationExpiresAt: optional(raw.validationExpiresAt, timestamp), canSubmit: boolean(raw.canSubmit), canReview: boolean(raw.canReview), canOverride: boolean(raw.canOverride) };
}
function review(value: unknown): ExchangeInstallationReview {
  const raw = record(value);
  const state = raw.state;
  if (state !== 'NOT_SUBMITTED' && state !== 'PENDING' && state !== 'APPROVED' && state !== 'REJECTED') invalid();
  const authority = raw.authority;
  if (authority != null && authority !== 'ORDINARY' && authority !== 'SUPER_ADMIN_OVERRIDE') invalid();
  const result = { state, submittedBy: optional(raw.submittedBy, id), submittedAt: optional(raw.submittedAt, timestamp),
    reviewedBy: optional(raw.reviewedBy, id), reviewedAt: optional(raw.reviewedAt, timestamp), authority: authority ?? undefined,
    reason: optional(raw.reason, (entry) => text(entry, 2000)) };
  if (state !== 'NOT_SUBMITTED' && (!result.submittedBy || !result.submittedAt)) invalid();
  if ((state === 'APPROVED' || state === 'REJECTED') && (!result.reviewedBy || !result.reviewedAt || !result.authority)) invalid();
  return result as ExchangeInstallationReview;
}
function post(body: unknown): RequestInit { return { method: 'POST', body: JSON.stringify(body) }; }
function record(value: unknown): Record<string, unknown> { if (!value || typeof value !== 'object' || Array.isArray(value)) invalid(); return value as Record<string, unknown>; }
function optional<T>(value: unknown, parse: (value: unknown) => T): T | undefined { return value == null ? undefined : parse(value); }
function text(value: unknown, max = 2000): string { if (typeof value !== 'string' || !value.trim() || value.length > max) invalid(); return value.trim(); }
function id(value: unknown): string { if (typeof value !== 'string' || !isInternalId(value)) invalid(); return value; }
function decimal(value: unknown): string { if (value !== '0' && (typeof value !== 'string' || !isInternalId(value))) invalid(); return value as string; }
function digest(value: unknown): string { if (typeof value !== 'string' || !/^[a-f0-9]{64}$/.test(value)) invalid(); return value; }
function timestamp(value: unknown): string { const result = text(value, 100); if (!Number.isFinite(Date.parse(result))) invalid(); return result; }
function integer(value: unknown, min: number, max: number): number { if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < min || value > max) invalid(); return value; }
function boolean(value: unknown): boolean { if (typeof value !== 'boolean') invalid(); return value; }
function outcome(value: unknown): 'APPROVED' | 'REJECTED' { if (value !== 'APPROVED' && value !== 'REJECTED') invalid(); return value; }
function invalid(): never { throw new Error('安装候选审核响应或请求无效'); }
