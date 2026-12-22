import { ApiError } from '../../shared/api/httpClient';
import type { IamManagedTenant, IamManagedTenantStatus, IamManagedTenantType } from '../../shared/api/iamApi';

export const tenantTypes: Record<IamManagedTenantType, string> = {
  ADMIN: '管理租户', PLATFORM: '平台租户', ORGANIZATION: '组织租户'
};
export const tenantStatuses: Record<IamManagedTenantStatus, string> = {
  ACTIVE: '已启用', DISABLED: '已停用', SUSPENDED: '已暂停'
};

export function mountedAppNames(tenant: IamManagedTenant) {
  return tenant.apps
    .filter((app) => app.status === 'ACTIVE')
    .map((app) => app.appName)
    .join(', ');
}

export function activeAppIds(tenant: IamManagedTenant) {
  return tenant.apps.filter((app) => app.status === 'ACTIVE').map((app) => app.appId);
}

export function tenantErrorMessage(error: unknown, fallback: string) {
  if (!(error instanceof ApiError)) {
    return fallback;
  }
  switch (error.code) {
    case 'IAM_TENANT_ADMIN_REQUIRED':
      return '仅管理租户可以维护租户';
    case 'IAM_TENANT_CODE_DUPLICATE':
      return '租户编码已存在';
    case 'IAM_TENANT_TYPE_INVALID':
      return '不能创建或改为管理租户';
    case 'IAM_BUILTIN_TENANT_PROTECTED':
      return '内置管理租户不可停用、改类型或删除';
    case 'IAM_CURRENT_TENANT_PROTECTED':
      return '不能删除或停用当前登录租户';
    case 'IAM_TENANT_IN_USE':
      return '租户仍有关联数据，无法删除';
    case 'IAM_TENANT_NOT_FOUND':
      return '租户不存在';
    case 'IAM_APP_NOT_FOUND':
      return '所选应用不存在或已停用';
    case 'IAM_TENANT_CURRENT_APP_UNBIND':
      return '不能解绑当前租户正在使用的应用';
    case 'IAM_USER_NOT_FOUND':
      return '用户不存在或已停用';
    case 'IAM_TENANT_USER_ALREADY_BOUND':
      return '用户已绑定该租户';
    case 'IAM_TENANT_USER_NOT_BOUND':
      return '用户未绑定该租户';
    case 'IAM_TENANT_USER_SELF_UNBIND':
      return '不能解绑当前租户的当前登录用户';
    case 'IAM_TENANT_USER_KEYWORD_REQUIRED':
      return '请输入账号或姓名';
    default:
      return fallback;
  }
}

/** The failed request may have reached the server. Only count acknowledged operations as completed. */
export function unbindProgress(error: unknown, attempted: string, completed: number, total: number) {
  const remaining = total - completed - 1;
  const result = tenantErrorMessage(error, '未能确认解绑结果');
  const done = completed ? `已确认解绑 ${completed} 人。` : '';
  const skipped = remaining ? `另有 ${remaining} 人尚未执行。` : '';
  return `${done}“${attempted}”${result}。${skipped}请返回成员列表核对。`;
}
