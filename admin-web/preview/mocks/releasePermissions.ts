import type { EnvironmentBindingCandidate } from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import type { IamPermission } from '../../../packages/platform-console/src/shared/api/iamApi';
import type { PermissionCatalog } from './security';
import type { Requirement } from './portableResources';
import { MockFailure } from './runtime';

function contract({ resourceCode, actionCode, permissionType }: IamPermission) {
  return { schemaVersion: 1, resourceCode, actionCode, permissionType };
}

export function releasePermissions(catalog: PermissionCatalog, appId: string) {
  const entries = () =>
    catalog(appId).filter(
      (item) =>
        item.status === 'ACTIVE' &&
        (item.metadataScope === 'GLOBAL' || (item.metadataScope === 'APP' && item.appId === appId))
    );
  function requireActive(code: string) {
    const source = entries().find((item) => item.permissionCode === code);
    if (!source) throw new MockFailure('所需权限已停用或不在当前应用中，请重新选择发布版本', 409);
    return source;
  }
  function requirement(code: string, slot: string) {
    return { kind: 'PERMISSION', slot, contract: contract(requireActive(code)) };
  }
  function candidates({ kind, contractJson }: Requirement): EnvironmentBindingCandidate[] | undefined {
    if (kind !== 'PERMISSION') return;
    return entries()
      .filter((item) => JSON.stringify(contract(item)) === contractJson)
      .map((item) => ({
        value: {
          kind: 'PERMISSION',
          code: item.permissionCode,
          owner:
            item.metadataScope === 'GLOBAL'
              ? { scope: 'GLOBAL', appId: null, tenantId: null }
              : { scope: 'APP', appId, tenantId: null }
        },
        label: item.permissionCode,
        targetConfigRevision: item.permissionId + ':' + item.updatedAt
      }));
  }
  return { requireActive, requirement, candidates };
}
