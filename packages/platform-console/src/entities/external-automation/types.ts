export type ExternalAuthMode = 'PASSWORD' | 'MFA' | 'CERTIFICATE' | 'OAUTH';
export type ExternalCredentialIdentity={credentialId:string;materialVersion:string;accountBindingGeneration:string};
export type ExternalCredentialSelection={credentialId:string;oauthConnectionId?:string};

export type ExternalSiteAccountStatus =
  | 'PENDING_VERIFICATION'
  | 'ACTIVE'
  | 'REAUTH_REQUIRED'
  | 'LOCKED'
  | 'REVOKED';

export type ExternalSiteAccount = {
  accountId: string;
  ownerType: string;
  ownerId: string;
  siteCode: string;
  accountAlias: string;
  accountDisplayMask: string;
  authMode: ExternalAuthMode;
  siteProfile: Record<string, unknown>;
  status: ExternalSiteAccountStatus;
  credentialId:string;
  credentialBindingId:string;
  accountBindingGeneration:string;
  currentCredentialIdentity:ExternalCredentialIdentity;
  verifiedCredentialIdentity?:ExternalCredentialIdentity;
  currentIdentityVerified:boolean;
  versionNo:string;
  createdAt: string;
  updatedAt: string;
};

export type ExternalSiteAccountPayload = {
  ownerType?: string;
  ownerId?: string;
  siteCode?: string;
  accountAlias: string;
  loginId?: string;
  authMode?: ExternalAuthMode;
  credentialId?:string;
  oauthConnectionId?:string;
  siteProfile: Record<string, unknown>;
};

export type CreateExternalSiteAccountPayload = {
  ownerType: string;
  ownerId: string;
  siteCode: string;
  accountAlias: string;
  loginId: string;
  authMode: ExternalAuthMode;
  credentialId:string;
  oauthConnectionId?:string;
  siteProfile: Record<string, unknown>;
};

export type UpdateExternalSiteAccountPayload = {
  accountAlias: string;
  siteProfile: Record<string, unknown>;
};

export type ExternalAccountVerificationJob = {
  jobId: string;
  status: string;
};
