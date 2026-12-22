import { readListSource } from '../../shared/utils/listReturn';
import type { ListSource } from '../../shared/utils/listReturn';

export const installationListPath = '/platform/metadata-releases';
export const releaseTargetSectionId = 'release-targets';
type InstallationListSource = ListSource & { owner: string; pageNo: number };

export function installationListOwner(appId?: string, tenantId?: string, sessionVersion?: string | null) {
  return JSON.stringify([appId, tenantId, sessionVersion]);
}

export function readInstallationListSource(value: unknown, owner: string): InstallationListSource | undefined {
  const source = readListSource(value, installationListPath);
  if (!source || !value || typeof value !== 'object' || !('owner' in value) || value.owner !== owner
    || !('pageNo' in value) || typeof value.pageNo !== 'number' || !Number.isSafeInteger(value.pageNo) || value.pageNo < 1) {
    return undefined;
  }
  return { ...source, owner, pageNo: value.pageNo };
}
