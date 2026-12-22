import { requestJson } from './httpClient';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import type { PageQuery } from './pageTypes';
import * as w from './wire';

const externalUuid: w.Parser<string> = value => {
  const text = w.string(value);
  if (!/^(0|-?[1-9][0-9]*)$/.test(text) || text.length > 80) throw new w.WireContractError('external UUID');
  return text;
};
const parseRun = w.record({ runId: w.id, sourceCode: w.text, jobId: w.id,
  status: w.oneOf(['QUEUED', 'RUNNING', 'COMPLETED', 'COMPLETED_WITH_ISSUES', 'FAILED'] as const), attempt: w.integer,
  scanComplete: w.boolean, sourceTotal: w.nullable(w.long), processedCount: w.long, createdCount: w.long,
  updatedCount: w.long, unchangedCount: w.long, departedCount: w.long, conflictCount: w.long, failedCount: w.long,
  errorCode: w.nullable(w.text), requestedAt: w.webTime, completedAt: w.nullable(w.webTime) });
const parseIdentity = w.record({ identityId: w.id, sourceCode: w.text, externalUuid, dingUserId: w.nullable(w.text),
  status: w.oneOf(['ACTIVE', 'INACTIVE'] as const), bindingStatus: w.oneOf(['BOUND', 'UNBOUND'] as const),
  maintenanceMode: w.oneOf(['DIRECTORY_MANAGED', 'AUTHENTICATION_ONLY'] as const),
  userId: w.nullable(w.id), username: w.nullable(w.text), displayName: w.nullable(w.text) });
const parseItem = w.record({ itemId: w.id, runId: w.id, attempt: w.positiveInteger, pageNo: w.positiveInteger,
  itemPosition: w.positiveInteger, externalUuid, externalIdentityId: w.nullable(w.id), userId: w.nullable(w.id),
  outcome: w.oneOf(['CREATED', 'UPDATED', 'UNCHANGED', 'DEPARTED', 'CONFLICT', 'FAILED'] as const),
  errorCode: w.nullable(w.text), occurredAt: w.webTime });
const parseUser = w.record({ userId: w.id, username: w.text, displayName: w.text });
export type DirectorySyncRun = ReturnType<typeof parseRun>;
export type DirectoryIdentity = ReturnType<typeof parseIdentity>;
export type DirectorySyncItem = ReturnType<typeof parseItem>;
export type GlobalUserCandidate = ReturnType<typeof parseUser>;
const root = '/iam/identity-sync';
export async function listDirectorySources() {
  return w.list(w.record({ sourceCode: w.text, displayName: w.text }))(await requestJson(`${root}/sources`));
}
export async function startDirectorySync(sourceCode: string, requestId: string) {
  return parseRun(await requestJson(`${root}/runs`, { method: 'POST', body: JSON.stringify({ sourceCode: w.text(sourceCode), requestId: w.text(requestId) }) }));
}
export async function pageDirectorySyncRuns(query: PageQuery) {
  return parsePageResult(await requestJson(`${root}/runs?${toPageQuerySearchParams(query)}`), parseRun);
}
export async function getDirectorySyncRun(runId: string) { return parseRun(await requestJson(`${root}/runs/${w.id(runId)}`)); }
export async function pageDirectorySyncItems(runId: string, query: PageQuery) {
  return parsePageResult(await requestJson(`${root}/runs/${w.id(runId)}/items?${toPageQuerySearchParams(query)}`), parseItem);
}
export async function pageDirectoryIdentityCandidates(sourceCode: string, query: PageQuery & { keyword?: string }) {
  const params = toPageQuerySearchParams(query); params.set('sourceCode', w.text(sourceCode));
  if (query.keyword?.trim()) params.set('keyword', query.keyword.trim());
  return parsePageResult(await requestJson(`${root}/identities?${params}`), parseIdentity);
}
export async function searchGlobalUserCandidates(query: PageQuery & { keyword?: string }) {
  const params = toPageQuerySearchParams(query); if (query.keyword?.trim()) params.set('keyword', query.keyword.trim());
  return parsePageResult(await requestJson(`${root}/user-candidates?${params}`), parseUser);
}
export async function bindDirectoryIdentity(sourceCode: string, uuid: string, localUserId: string): Promise<string> {
  return w.id(await requestJson(`${root}/bindings`, { method: 'POST', body: JSON.stringify({ sourceCode: w.text(sourceCode), externalUuid: externalUuid(uuid), localUserId: w.id(localUserId) }) }));
}
export async function unbindDirectoryIdentity(identityId: string) {
  await requestJson(`${root}/bindings/${w.id(identityId)}`, { method: 'DELETE' });
}
