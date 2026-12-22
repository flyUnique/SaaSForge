import type { StatusTone } from '../../../shared/ui/StatusTag/StatusTag';
import type {
  ExternalAuthMode,
  ExternalSiteAccountStatus
} from '../../../entities/external-automation/types';

export const externalAuthModeLabels: Record<ExternalAuthMode, string> = {
  PASSWORD: '密码', MFA:'密码与多因素认证',CERTIFICATE:'客户端证书',OAUTH:'OAuth / Token'
};

export const externalAccountStatusLabels: Record<ExternalSiteAccountStatus, string> = {
  PENDING_VERIFICATION: '待验证',
  ACTIVE: '可用',
  REAUTH_REQUIRED: '需重新认证',
  LOCKED: '已锁定',
  REVOKED: '已停用'
};

export const externalAccountStatusTones: Record<ExternalSiteAccountStatus, StatusTone> = {
  PENDING_VERIFICATION: 'warning',
  ACTIVE: 'success',
  REAUTH_REQUIRED: 'error',
  LOCKED: 'error',
  REVOKED: 'default'
};

export function externalSiteLabel(siteCode: string) {
  return siteCode;
}
