import { StatusTag } from '../../shared/ui/StatusTag/StatusTag';
import { ApiError } from '../../shared/api/httpClient';
import type { IamRole, IamUserStatus } from '../../shared/api/iamApi';

export function isAccountConflict(error: unknown) {
  return error instanceof ApiError && error.code === 'IAM_ACCOUNT_ALREADY_EXISTS';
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
