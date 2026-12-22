import { ApiError } from '../../shared/api/httpClient';

export function passwordChangeErrorMessage(error: unknown): string {
  if (error instanceof ApiError && error.code === 'IAM_INVALID_CURRENT_PASSWORD') {
    return '当前密码不正确';
  }
  return error instanceof ApiError ? error.message : '密码修改失败，请重试。';
}
