import { isInternalId } from '../../shared/utils/internalId';
import { readListSource } from '../../shared/utils/listReturn';
import type { ListSource } from '../../shared/utils/listReturn';

export const installationListPath = '/platform/metadata-releases';
export const releaseTargetSectionId = 'release-targets';
type InstallationListSource = ListSource & {
  owner: string;
  pageNo: number;
  targetPageNo: number;
  bundleCursors: string[];
};

export function installationListOwner(appId?: string, tenantId?: string, sessionVersion?: string | null) {
  return JSON.stringify([appId, tenantId, sessionVersion]);
}

export function readInstallationListSource(value: unknown, owner: string): InstallationListSource | undefined {
  const source = readListSource(value, installationListPath);
  if (!source || !value || typeof value !== 'object' || !('owner' in value) || value.owner !== owner
    || !('pageNo' in value) || typeof value.pageNo !== 'number' || !Number.isSafeInteger(value.pageNo) || value.pageNo < 1) {
    return undefined;
  }
  const targetPageNo = 'targetPageNo' in value ? value.targetPageNo : 1;
  const bundleCursors = 'bundleCursors' in value ? value.bundleCursors : [];
  if (typeof targetPageNo !== 'number' || !Number.isSafeInteger(targetPageNo) || targetPageNo < 1
    || !Array.isArray(bundleCursors) || !bundleCursors.every(isInternalId)) return undefined;
  return { ...source, owner, pageNo: value.pageNo, targetPageNo, bundleCursors };
}
