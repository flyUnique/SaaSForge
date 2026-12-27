import { StatusTag } from '../../shared/ui/StatusTag/StatusTag';
import { ApiError } from '../../shared/api/httpClient';
import type { IamRole, IamUserStatus } from '../../shared/api/iamApi';

export function isAccountConflict(error: unknown) {
  return error instanceof ApiError && error.code === 'IAM_ACCOUNT_ALREADY_EXISTS';
}

export function iamMembershipError(error: unknown, fallback: string) {
  if (error instanceof ApiError) {
    if (error.code === 'IAM_SUPER_ADMIN_DELETE_FORBIDDEN') return '不能删除超级管理员。请先在角色管理中核对该员工的授权。';
    if (error.code === 'IAM_LAST_SUPER_ADMIN_REQUIRED') return '当前租户至少保留一位已启用的超级管理员。请先添加其他管理员。';
  }
  return fallback;
}

const statusNames: Record<IamUserStatus, string> = {
  ACTIVE: '已启用',
  DISABLED: '已停用',
  LOCKED: '已锁定'
};

export function renderIamStatus(status: IamUserStatus) {
  const tone = status === 'ACTIVE' ? 'success' : status === 'LOCKED' ? 'warning' : 'default';
  return <StatusTag tone={tone}>{statusNames[status]}</StatusTag>;
}

export const userTypeNames: Record<IamRole['userType'], string> = {
  INTERNAL: '内部用户',
  EXTERNAL: '外部用户'
};

export function userTypeName(type: IamRole['userType']) {
  return userTypeNames[type];
}
