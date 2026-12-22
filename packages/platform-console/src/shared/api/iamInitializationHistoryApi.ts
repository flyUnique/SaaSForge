import type { MetadataIdentity } from '../../entities/metadata-change/types';
import type { MetadataVersionDataSource } from '../../features/metadata-change/MetadataVersionDrawer';
import { requestJson } from './httpClient';
import { parseMetadataComparison, parseMetadataRevision, validateMetadataIdentity } from './metadataChangeApi';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import { longString } from './strictValues';

/** IAM resolves and authorizes the target App from this template; no client App override. */
export function iamInitializationHistorySource(templateId: string): MetadataVersionDataSource {
  const base = `/iam/tenant-app-initialization/templates/${longString(templateId)}/history`;
  function check(identity: MetadataIdentity) {
    validateMetadataIdentity(identity);
    if (identity.scope !== 'APP' || identity.resourceType !== 'IAM_INITIALIZATION_TEMPLATE' || identity.resourceKey !== templateId) throw new Error('初始化模板历史身份不匹配');
  }
  return {
    async list(identity, page) {
      check(identity);
      return parsePageResult(await requestJson<unknown>(`${base}?${toPageQuerySearchParams(page)}`), value => parseMetadataRevision(value, identity));
    },
    async get(identity, revisionId) {
      check(identity);
      return parseMetadataRevision(await requestJson<unknown>(`${base}/${longString(revisionId)}`), identity, revisionId);
    },
    async compare(identity, leftId, rightId) {
      check(identity);
      return parseMetadataComparison(await requestJson<unknown>(`${base}/compare?leftId=${longString(leftId)}&rightId=${longString(rightId)}`), leftId, rightId);
    }
  };
}
