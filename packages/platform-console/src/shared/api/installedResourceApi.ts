import { isInternalId } from '../utils/internalId';
import { requestJson } from './httpClient';

export type InstalledResourceType = 'REPORT_VERSION' | 'BI_DATASET_VERSION' | 'EXCHANGE_QUERY_VERSION';
export type InstalledResourceStatus = {
  resourceId: string;
  /** Latest installation record, independent from the active route. */
  installationId: string;
  installationState: 'RECEIVED' | 'PREFLIGHTING' | 'BINDING_REQUIRED' | 'READY_TO_INSTALL'
    | 'INSTALLING' | 'READY' | 'BLOCKED' | 'FAILED';
  managed: boolean;
  routeStatus?: 'ACTIVE' | 'PAUSED' | null;
  applicationStatus?: 'APPLIED' | 'REVERTED' | 'LOCAL_CHANGED' | null;
  applicationId?: string | null;
};

export async function listInstalledResources(
  resourceType: InstalledResourceType, resourceIds: string[]
): Promise<InstalledResourceStatus[]> {
  if (resourceIds.length > 100 || resourceIds.some((id) => !isInternalId(id))) {
    throw new Error('安装资源 ID 无效或超出批量限制');
  }
  const ids = [...new Set(resourceIds)];
  if (!ids.length) return [];
  const query = new URLSearchParams({ resourceType, resourceIds: ids.join(',') });
  const raw = await requestJson<unknown>(`/installed-resources?${query.toString()}`);
  if (!Array.isArray(raw)) throw new Error('安装资源状态响应无效');
  return raw.map((item: unknown) => {
    if (!item || typeof item !== 'object') throw new Error('安装资源状态响应无效');
    const value = item as Record<string, unknown>;
    if (!isInternalId(value.resourceId) || !isInternalId(value.installationId) || !ids.includes(value.resourceId)
        || typeof value.managed !== 'boolean'
        || !['RECEIVED', 'PREFLIGHTING', 'BINDING_REQUIRED', 'READY_TO_INSTALL', 'INSTALLING', 'READY', 'BLOCKED', 'FAILED'].includes(value.installationState as string)
        || Object.prototype.hasOwnProperty.call(value, 'rolloutStatus') || Object.prototype.hasOwnProperty.call(value, 'releaseMode')
        || (value.routeStatus != null && !['ACTIVE', 'PAUSED'].includes(value.routeStatus as string))
        || (value.managed && value.routeStatus == null)
        || (value.applicationStatus != null && !['APPLIED', 'REVERTED', 'LOCAL_CHANGED'].includes(value.applicationStatus as string))
        || (value.applicationId != null && !isInternalId(value.applicationId))) {
      throw new Error('安装资源状态响应无效');
    }
    return value as InstalledResourceStatus;
  });
}
