import { internalId as validateInternalId } from './strictValues';
import { internalId as id, optionalInternalId as optionalId, versionString } from './strictValues';
import type {
  CreateExternalSiteAccountPayload,
  ExternalAccountVerificationJob,
  ExternalAuthMode,
  ExternalSiteAccount,
  ExternalSiteAccountStatus,
  UpdateExternalSiteAccountPayload
} from '../../entities/external-automation/types';
import { requestJson } from './httpClient';
import { setOptionalTextParam } from './queryParams';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import type { PageQuery, PageResult } from './pageTypes';

export type ListExternalSiteAccountsQuery = PageQuery & {
  ownerType?: string;
  ownerId?: string;
  siteCode?: string;
};

const authModes = ['PASSWORD','MFA','CERTIFICATE','OAUTH'] as const;
const accountStatuses = [
  'PENDING_VERIFICATION',
  'ACTIVE',
  'REAUTH_REQUIRED',
  'LOCKED',
  'REVOKED'
] as const;

export type ExternalAuthChallenge = {
  challengeId: string;
  externalSiteAccountId: string;
  jobId: string;
  type: 'SMS' | 'EMAIL' | 'TOTP';
  status: 'PENDING' | 'ANSWERED' | 'CONSUMED' | 'EXPIRED' | 'CANCELLED';
  expiresAt: string;
  attemptCount: number;
};

export async function getExternalAuthChallenge(challengeId: string): Promise<ExternalAuthChallenge> {
  return parseExternalAuthChallenge(await requestJson<unknown>(`/external-auth-challenges/${encodeURIComponent(id(challengeId))}`));
}

export async function answerExternalAuthChallenge(challengeId: string, code: string): Promise<ExternalAuthChallenge> {
  if (!code.trim()) throw new Error('请输入验证码');
  return parseExternalAuthChallenge(await requestJson<unknown>(`/external-auth-challenges/${encodeURIComponent(id(challengeId))}/response`, {
    method: 'POST', body: JSON.stringify({ code, confirmed: true })
  }));
}

function parseExternalAuthChallenge(value: unknown): ExternalAuthChallenge {
  const raw = object(value);
  if (!Number.isSafeInteger(raw.attemptCount) || Number(raw.attemptCount) < 0 || !Number.isFinite(Date.parse(text(raw.expiresAt)))) throw new Error('Invalid external auth challenge');
  return {
    challengeId: id(raw.challengeId), externalSiteAccountId: id(raw.externalSiteAccountId), jobId: id(raw.jobId),
    type: enumValue(raw.type, ['SMS', 'EMAIL', 'TOTP'] as const),
    status: enumValue(raw.status, ['PENDING', 'ANSWERED', 'CONSUMED', 'EXPIRED', 'CANCELLED'] as const),
    expiresAt: text(raw.expiresAt), attemptCount: Number(raw.attemptCount)
  };
}

export async function listExternalSiteAccounts(
  query: ListExternalSiteAccountsQuery
): Promise<PageResult<ExternalSiteAccount>> {
  const params = toPageQuerySearchParams(query);
  if (Boolean(query.ownerType?.trim()) !== Boolean(query.ownerId?.trim())) {
    throw new Error('Owner type and ID must be supplied together');
  }
  setOptionalTextParam(params, 'ownerType', query.ownerType);
  setOptionalTextParam(params, 'ownerId', query.ownerId);
  setOptionalTextParam(params, 'siteCode', query.siteCode);
  return parsePageResult(
    await requestJson<unknown>(`/external-site-accounts?${params}`),
    parseExternalSiteAccount
  );
}

export async function createExternalSiteAccount(
  payload: CreateExternalSiteAccountPayload
): Promise<ExternalSiteAccount> {
  return parseExternalSiteAccount(await requestJson<unknown>('/external-site-accounts', {
    method: 'POST',
    body: JSON.stringify({
      ownerType: payload.ownerType,
      ownerId: payload.ownerId,
      siteCode: payload.siteCode,
      accountAlias: payload.accountAlias,
      loginId: payload.loginId,
      authMode: payload.authMode,
      credentialId:id(payload.credentialId),
      oauthConnectionId:optionalId(payload.oauthConnectionId),
      siteProfile: payload.siteProfile
    })
  }));
}

export async function getExternalSiteAccount(accountId: string): Promise<ExternalSiteAccount> {
  const account = parseExternalSiteAccount(await requestJson<unknown>(accountPath(accountId)));
  if (account.accountId !== accountId) throw new Error('Invalid external site account');
  return account;
}

export async function updateExternalSiteAccount(
  accountId: string,
  payload: UpdateExternalSiteAccountPayload
): Promise<ExternalSiteAccount> {
  return parseExternalSiteAccount(await requestJson<unknown>(accountPath(accountId), {
    method: 'PUT',
    body: JSON.stringify({
      accountAlias: payload.accountAlias,
      siteProfile: payload.siteProfile
    })
  }));
}

export async function replaceExternalSiteAccountCredentials(
  accountId: string,
  credential: import('../../entities/external-automation/types').ExternalCredentialSelection & {versionNo:string}
): Promise<ExternalSiteAccount> {
  return parseExternalSiteAccount(await requestJson<unknown>(`${accountPath(accountId)}/credentials`, {
    method: 'PUT',
    body: JSON.stringify({credentialId:id(credential.credentialId),oauthConnectionId:optionalId(credential.oauthConnectionId),versionNo:versionString(credential.versionNo)})
  }));
}

export async function verifyExternalSiteAccount(
  accountId: string
): Promise<ExternalAccountVerificationJob> {
  const raw = object(await requestJson<unknown>(`${accountPath(accountId)}/verify`, {
    method: 'POST'
  }));
  return {
    jobId: id(raw.jobId),
    status: text(raw.status)
  };
}

export async function disableExternalSiteAccount(accountId: string): Promise<ExternalSiteAccount> {
  return parseExternalSiteAccount(await requestJson<unknown>(`${accountPath(accountId)}/disable`, {
    method: 'POST'
  }));
}

export async function activateExternalSiteAccount(accountId: string): Promise<ExternalSiteAccount> {
  return parseExternalSiteAccount(await requestJson<unknown>(`${accountPath(accountId)}/activate`, {
    method: 'POST'
  }));
}

export async function deleteExternalSiteAccount(accountId: string): Promise<void> {
  await requestJson<unknown>(accountPath(accountId), {
    method: 'DELETE'
  });
}

function accountPath(accountId: string) {
  return `/external-site-accounts/${encodeURIComponent(validateInternalId(accountId))}`;
}

function parseExternalSiteAccount(value: unknown): ExternalSiteAccount {
  const raw = object(value);
  rejectSensitiveFields(raw);
  return {
    accountId: id(raw.accountId),
    ownerType: text(raw.ownerType),
    ownerId: id(raw.ownerId),
    siteCode: text(raw.siteCode),
    accountAlias: text(raw.accountAlias),
    accountDisplayMask: text(raw.accountDisplayMask),
    authMode: enumValue<ExternalAuthMode>(raw.authMode, authModes),
    siteProfile: optionalObject(raw.siteProfile),
    status: enumValue<ExternalSiteAccountStatus>(raw.status, accountStatuses),
    credentialId:id(raw.credentialId),credentialBindingId:id(raw.credentialBindingId),accountBindingGeneration:versionString(raw.accountBindingGeneration),
    currentCredentialIdentity:identity(raw.currentCredentialIdentity),verifiedCredentialIdentity:raw.verifiedCredentialIdentity==null?undefined:identity(raw.verifiedCredentialIdentity),
    currentIdentityVerified:boolean(raw.currentIdentityVerified),versionNo:versionString(raw.versionNo),
    createdAt: text(raw.createdAt),
    updatedAt: text(raw.updatedAt)
  };
}

function rejectSensitiveFields(raw: Record<string, unknown>) {
  if ('credential' in raw || 'credentialCiphertext' in raw || 'loginIdFingerprint' in raw) {
    throw new Error('Invalid external site account');
  }
}

function object(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error('Invalid external site account');
  }
  return value as Record<string, unknown>;
}

function optionalObject(value: unknown): Record<string, unknown> {
  if (value == null) {
    return {};
  }
  return object(value);
}

function text(value: unknown): string {
  if (typeof value !== 'string' || !value.trim()) {
    throw new Error('Invalid external site account');
  }
  return value;
}





function enumValue<T extends string>(value: unknown, candidates: readonly T[]): T {
  if (typeof value !== 'string' || !candidates.includes(value as T)) {
    throw new Error('Invalid external site account');
  }
  return value as T;
}

function identity(value:unknown){const r=object(value);return {credentialId:id(r.credentialId),materialVersion:versionString(r.materialVersion),accountBindingGeneration:versionString(r.accountBindingGeneration)};}
function boolean(value:unknown){if(typeof value!=='boolean')throw Error('Invalid boolean');return value;}
