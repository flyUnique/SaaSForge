import { ApiError } from '../../shared/api/httpClient';

type TargetField = 'credentialId' | 'targetCode' | 'targetEnvironmentId' | 'serviceBaseUrl';

export function releaseTargetError(error: unknown): { field: TargetField; message: string } | undefined {
  if (!(error instanceof ApiError)) return;
  switch (error.code) {
    case 'METADATA_RELEASE_CREDENTIAL_DESTINATION_MISMATCH':
      return { field: 'credentialId', message: '此 App 凭据已用于其他发布目标，请为当前目标选择专用凭据' };
    case 'CREDENTIAL_INACTIVE':
      return { field: 'credentialId', message: '当前凭据已停用或过期，请重新选择' };
    case 'METADATA_RELEASE_TARGET_CODE_EXISTS':
      return { field: 'targetCode', message: error.message };
    case 'METADATA_RELEASE_TARGET_ENVIRONMENT_MISMATCH':
      return { field: 'targetEnvironmentId', message: error.message };
    case 'METADATA_RELEASE_TARGET_APP_MISMATCH':
    case 'METADATA_RELEASE_TARGET_HTTPS_REQUIRED':
    case 'METADATA_RELEASE_TARGET_URL_INVALID':
      return { field: 'serviceBaseUrl', message: error.message };
  }
}
