export const credentialKinds = ['USERNAME_PASSWORD','BEARER_TOKEN','API_KEY','OAUTH2_CLIENT','CLIENT_CERTIFICATE','SIGNING_KEY','AES_256_GCM_KEY','AWS_ACCESS_KEY','CLOUD_ACCESS_KEY','ROCKETMQ_ACL'] as const;
export type CredentialKind = typeof credentialKinds[number];
export const wechatPurposes = ['WECHAT_REQUEST_SIGN', 'WECHAT_CALLBACK_DECRYPT', 'WECHAT_CALLBACK_OVERLAP'] as const;
export type WechatPurpose = typeof wechatPurposes[number];

export type CredentialRecordScope = 'tenant' | 'app' | 'platform';
export function credentialKindsFor(scope: CredentialRecordScope) {
  return scope === 'tenant' ? credentialKinds : credentialKinds.filter(kind => kind !== 'OAUTH2_CLIENT');
}
export const credentialCloudVendors = ['ALIYUN', 'TENCENT', 'VOLCENGINE', 'HUAWEI'] as const;
export type CredentialCloudVendor = typeof credentialCloudVendors[number];
export const credentialSigningAlgorithms = ['HMAC_SHA256','NATIVE_HMAC_SHA256','RSA_PKCS8','EC_PKCS8'] as const;
export type CredentialSigningAlgorithm = typeof credentialSigningAlgorithms[number];
export type Credential = { id:string; code:string; name:string; kind:CredentialKind; status:'ACTIVE'|'DISABLED'|'REVOKED'; currentVersion:string; policyGeneration:string; versionNo:string; cloudVendor?:CredentialCloudVendor; expiresAt?:string; createdAt:string; updatedAt:string };
export type CredentialMaterial =
 | {kind:'USERNAME_PASSWORD'; username:string; password:string}
 | {kind:'BEARER_TOKEN'; token:string; expiresAt?:string}
 | {kind:'API_KEY'; key:string}
 | {kind:'OAUTH2_CLIENT'; authentication:'NONE'|'CLIENT_SECRET_BASIC'|'CLIENT_SECRET_POST'|'PRIVATE_KEY_JWT'; clientSecret?:string; privateKey?:{kind:'SIGNING_KEY';algorithm:'RSA_PKCS8'|'EC_PKCS8';key:string}}
 | {kind:'CLIENT_CERTIFICATE';format:'PEM'|'PKCS12';certificate:string;privateKey?:string;password?:string}
 | {kind:'SIGNING_KEY';algorithm:CredentialSigningAlgorithm;key:string}
 | {kind:'AES_256_GCM_KEY';keyBase64:string}
 | {kind:'AWS_ACCESS_KEY';accessKeyId:string;secretAccessKey:string;sessionToken?:string;expiresAt?:string}
 | ({kind:'CLOUD_ACCESS_KEY';vendor:CredentialCloudVendor;accessKeyId:string;secretAccessKey:string} & (
    {sessionToken:string;expiresAt:string} | {sessionToken?:undefined;expiresAt?:undefined}))
 | {kind:'ROCKETMQ_ACL';accessKey:string;secretKey:string};
export type CredentialPayload = {code:string;name:string;material:CredentialMaterial;expiresAt?:string};
export type CredentialConnection = { id:string; credentialId:string; code:string; status:'PENDING_AUTHORIZATION'|'READY'|'REAUTH_REQUIRED'|'REVOKED'; generation:string;versionNo:string;consentScopes:string[];consentAudiences:string[];primaryAudience?:string };
export type OAuthConfiguration = {
 issuer:string;clientId:string;grantType:'CLIENT_CREDENTIALS'|'AUTHORIZATION_CODE';clientAuthentication:'NONE'|'CLIENT_SECRET_BASIC'|'CLIENT_SECRET_POST'|'PRIVATE_KEY_JWT';
 endpoints:{authorization?:string;token:string;revocation?:string;redirect?:string};allowedScopes:string[];allowedAudiences:string[];
 tokenPolicy:{fixedTtlSeconds?:string;timeoutSeconds:number;maximumResponseBytes:number;tlsBindingId?:string;allowPrivateNetwork:boolean;certificateBoundAccessTokens:boolean};
 authorizationPolicy:{responseMode:'QUERY'|'FORM_POST';supportsIssuerParameter:boolean;audienceParameter:'NONE'|'AUDIENCE'|'RESOURCE';assertionKeyId?:string;parameters:Record<string,string>};
};
export type OAuthRegistration = {id:string;versionNo:string;policyGeneration:string;configuration:OAuthConfiguration;callbackUri?:string};
export type CredentialBinding = {id:string;credentialId:string;consumer:{type:string;id:string};purpose:string;targetOrigin:string;scheme:string;bindingGeneration:string;status:string;versionNo:string};
export type CredentialBindingSummary = Pick<CredentialBinding, 'id' | 'consumer' | 'purpose' | 'status' | 'versionNo'> & {
  targetOrigin?: string;
  targetKind?: string;
  resource?: { id: string; code: string } | null;
};
