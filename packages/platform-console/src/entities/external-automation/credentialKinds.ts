import type { CredentialKind } from '../credential/types';
import type { ExternalAuthMode } from './types';

const allowed: Record<ExternalAuthMode, readonly CredentialKind[]> = {
  PASSWORD: ['USERNAME_PASSWORD'],
  MFA: ['USERNAME_PASSWORD'],
  CERTIFICATE: ['CLIENT_CERTIFICATE'],
  OAUTH: ['BEARER_TOKEN', 'OAUTH2_CLIENT']
};

export function externalCredentialKinds(mode: unknown): readonly CredentialKind[] {
  return typeof mode === 'string' && Object.prototype.hasOwnProperty.call(allowed, mode)
    ? allowed[mode as ExternalAuthMode]
    : [];
}
