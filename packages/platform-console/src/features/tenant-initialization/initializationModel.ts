import { ApiError } from '../../shared/api/httpClient';
import type {
  IamAppCatalogItem,
  IamDataScope,
  IamPermission,
  IamRole,
  IamTenantAppInitializationDataScopeDefinition,
  IamTenantAppInitializationRoleDataScopeGrantDefinition,
  IamTenantAppInitializationRoleDefinition,
  IamTenantAppInitializationRolePermissionGrantDefinition,
  IamTenantAppInitializationTemplate,
  IamTenantAppInitializationTemplateVersion
} from '../../shared/api/iamApi';

export function toRoleDefinitions(
  selectedRoleCodes: string[],
  roleByCode: Map<string, IamRole>
): IamTenantAppInitializationRoleDefinition[] {
  return selectedRoleCodes.reduce<IamTenantAppInitializationRoleDefinition[]>((definitions, roleCode) => {
    const role = roleByCode.get(roleCode);
    if (!role) {
      return definitions;
    }
    definitions.push({
      roleCode: role.roleCode,
      roleName: role.roleName,
      userType: role.userType,
      description: optionalTrim(role.description)
    });
    return definitions;
  }, []);
}

export function toDataScopeDefinitions(
  selectedDataScopeKeys: string[],
  dataScopeByKey: Map<string, IamDataScope>
): IamTenantAppInitializationDataScopeDefinition[] {
  return selectedDataScopeKeys.reduce<IamTenantAppInitializationDataScopeDefinition[]>((definitions, key) => {
    const scope = dataScopeByKey.get(key);
    if (!scope) {
      return definitions;
    }
    definitions.push({
      resourceCode: scope.resourceCode,
      scopeType: scope.scopeType,
      bindingType: optionalTrim(scope.bindingType),
      bindingId: optionalTrim(scope.bindingId),
      description: optionalTrim(scope.description)
    });
    return definitions;
  }, []);
}

export function toRolePermissionGrantDefinitions(
  grantsByRoleCode: Record<string, string[]>,
  roleCodes: Set<string>,
  permissionByCode: Map<string, IamPermission>
): IamTenantAppInitializationRolePermissionGrantDefinition[] {
  return Object.entries(grantsByRoleCode).flatMap(([roleCode, permissionCodes]) => {
    if (!roleCodes.has(roleCode)) {
      return [];
    }
    return uniqueValues(permissionCodes)
      .filter((permissionCode) => permissionByCode.has(permissionCode))
      .map((permissionCode) => ({
        roleCode,
        permissionCode
      }));
  });
}

export function toRoleDataScopeGrantDefinitions(
  dataScopeGrantRoleCodes: Record<string, string[]>,
  dataScopeByKey: Map<string, IamDataScope>,
  roleCodes: Set<string>,
  selectedDataScopeKeys: Set<string>
): IamTenantAppInitializationRoleDataScopeGrantDefinition[] {
  return Object.entries(dataScopeGrantRoleCodes).flatMap(([key, grantRoleCodes]) => {
    if (!selectedDataScopeKeys.has(key)) {
      return [];
    }
    const scope = dataScopeByKey.get(key);
    if (!scope) {
      return [];
    }
    return uniqueValues(grantRoleCodes)
      .filter((roleCode) => roleCodes.has(roleCode))
      .map((roleCode) => ({
        roleCode,
        resourceCode: scope.resourceCode,
        scopeType: scope.scopeType,
        bindingType: optionalTrim(scope.bindingType),
        bindingId: optionalTrim(scope.bindingId)
      }));
  });
}

export function groupPermissionGrantsByRole(
  grants: IamTenantAppInitializationRolePermissionGrantDefinition[]
) {
  return grants.reduce<Record<string, string[]>>((groups, grant) => {
    const roleCode = trim(grant.roleCode);
    const permissionCode = trim(grant.permissionCode);
    if (!roleCode || !permissionCode) {
      return groups;
    }
    groups[roleCode] = uniqueValues([...(groups[roleCode] ?? []), permissionCode]);
    return groups;
  }, {});
}

export function groupDataScopeGrantsByScope(
  grants: IamTenantAppInitializationRoleDataScopeGrantDefinition[]
) {
  return grants.reduce<Record<string, string[]>>((groups, grant) => {
    const roleCode = trim(grant.roleCode);
    if (!roleCode) {
      return groups;
    }
    const key = dataScopeKey(grant);
    groups[key] = uniqueValues([...(groups[key] ?? []), roleCode]);
    return groups;
  }, {});
}

export function countRolePermissionGrants(
  grantsByRoleCode: Record<string, string[]>,
  roleCodes: Set<string>
) {
  return Object.entries(grantsByRoleCode)
    .filter(([roleCode]) => roleCodes.has(roleCode))
    .reduce((total, [, permissionCodes]) => total + uniqueValues(permissionCodes).length, 0);
}

export function countRoleDataScopeGrants(
  dataScopeGrantRoleCodes: Record<string, string[]>,
  roleCodes: Set<string>,
  selectedDataScopeKeys: Set<string>
) {
  return Object.entries(dataScopeGrantRoleCodes)
    .filter(([key]) => selectedDataScopeKeys.has(key))
    .reduce(
      (total, [, grantRoleCodes]) => total + uniqueValues(grantRoleCodes).filter((roleCode) => roleCodes.has(roleCode)).length,
      0
    );
}

export function pickRecord<T>(record: Record<string, T>, allowedKeys: Set<string>) {
  return Object.fromEntries(Object.entries(record).filter(([key]) => allowedKeys.has(key)));
}

export function mapRecordValues<T>(
  record: Record<string, T[]>,
  mapper: (values: T[]) => T[]
) {
  return Object.fromEntries(
    Object.entries(record)
      .map(([key, values]) => [key, mapper(values)] as const)
      .filter(([, values]) => values.length > 0)
  );
}

export function uniqueValues(values: string[]) {
  return [...new Set(values.filter(Boolean))];
}

export function dataScopeKey(scope: Pick<IamDataScope, 'resourceCode' | 'scopeType' | 'bindingType' | 'bindingId'>) {
  return [
    scope.resourceCode,
    scope.scopeType,
    scope.bindingType ?? '',
    scope.bindingId ?? ''
  ].join('|');
}

export function formatBinding(bindingType?: string, bindingId?: string) {
  if (!bindingType && !bindingId) {
    return '—';
  }
  if (!bindingType) {
    return bindingId;
  }
  if (!bindingId) {
    return bindingType;
  }
  return `${bindingType}:${bindingId}`;
}

export function matchesKeyword(keyword: string, values: Array<string | undefined>) {
  const needle = keyword.trim().toLowerCase();
  if (!needle) {
    return true;
  }
  return values.some((value) => value?.toLowerCase().includes(needle) ?? false);
}

export function sortTemplates(templates: IamTenantAppInitializationTemplate[]) {
  return [...templates].sort((left, right) => right.updatedAt.localeCompare(left.updatedAt));
}

export function sortVersions(versions: IamTenantAppInitializationTemplateVersion[]) {
  return [...versions].sort((left, right) => right.versionNo - left.versionNo);
}

export function sortRoles(roles: IamRole[]) {
  return [...roles].sort((left, right) => left.roleCode.localeCompare(right.roleCode));
}

export function sortDataScopes(dataScopes: IamDataScope[]) {
  return [...dataScopes].sort((left, right) => dataScopeKey(left).localeCompare(dataScopeKey(right)));
}

export function defaultTemplateCode(app: IamAppCatalogItem) {
  return `${app.appCode}-default`;
}

export function defaultTemplateName(app: IamAppCatalogItem) {
  return `${app.appName} 默认初始化`;
}

export function defaultTemplateDescription(app: IamAppCatalogItem) {
  return `${app.appName} 租户开通默认初始化配置`;
}

export function trim(value?: string) {
  const nextValue = value?.trim();
  return nextValue ? nextValue : undefined;
}

export function optionalTrim(value?: string) {
  return trim(value);
}


export function initializationErrorMessage(error: unknown, fallback: string) {
  if (!(error instanceof ApiError)) {
    return fallback;
  }
  switch (error.code) {
    case 'IAM_TENANT_APP_INIT_TEMPLATE_NOT_FOUND':
      return '初始化配置不存在';
    case 'IAM_TENANT_APP_INIT_ACTIVE_TEMPLATE_NOT_FOUND':
      return '该应用还没有已发布的初始化配置';
    case 'IAM_TENANT_APP_INIT_TEMPLATE_VERSION_NOT_FOUND':
      return '初始化配置版本不存在';
    case 'IAM_TENANT_APP_INIT_TEMPLATE_VERSION_NOT_PUBLISHED':
      return '只能切换到已发布的初始化配置版本';
    case 'IAM_TENANT_APP_INIT_PUBLISHED_VERSION_DELETE_FORBIDDEN':
      return '已发布版本必须保留，不能删除';
    case 'IAM_TENANT_APP_INIT_CURRENT_TENANT_APP_NOT_ALLOWED':
      return '当前租户当前应用不允许初始化';
    case 'IAM_TENANT_APP_INIT_EXECUTION_NOT_FOUND':
      return '初始化执行记录不存在';
    case 'IAM_TENANT_APP_INIT_PERMISSION_NOT_FOUND':
      return '初始化配置引用的权限点不存在或当前 App 不可见';
    case 'IAM_TENANT_APP_INIT_ROLE_NOT_FOUND':
      return '初始化配置引用的角色未定义';
    case 'IAM_TENANT_APP_INIT_DATA_SCOPE_NOT_FOUND':
      return '初始化配置引用的数据范围未定义';
    case 'IAM_TENANT_APP_INIT_ASYNC_UNAVAILABLE':
      return '当前环境未启用异步任务能力，无法提交初始化执行';
    default:
      return error.message;
  }
}
