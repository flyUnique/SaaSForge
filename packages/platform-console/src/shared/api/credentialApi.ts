import type { Credential, CredentialBinding, CredentialBindingSummary, CredentialConnection, CredentialCloudVendor, CredentialKind, CredentialMaterial, CredentialPayload, CredentialRecordScope, OAuthConfiguration, OAuthRegistration } from '../../entities/credential/types';
import { credentialCloudVendors, credentialKinds } from '../../entities/credential/types';
import { requestJson } from './httpClient';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import type { PageQuery, PageResult } from './pageTypes';
import { arrayValue, enumValue, internalId, objectValue, optionalText, textValue, versionString } from './strictValues';
export function parseCredential(value:unknown):Credential {
 const r=objectValue(value);
 const kind=enumValue(r.kind,credentialKinds);
 const cloudFacts=kind==='CLOUD_ACCESS_KEY'?{cloudVendor:enumValue(r.cloudVendor,credentialCloudVendors)}:{};
 return {...cloudFacts,id:internalId(r.id),code:textValue(r.code),name:textValue(r.name),kind,status:enumValue(r.status,['ACTIVE','DISABLED','REVOKED'] as const),currentVersion:versionString(r.currentVersion),policyGeneration:versionString(r.policyGeneration),versionNo:versionString(r.versionNo),expiresAt:optionalText(r.expiresAt),createdAt:textValue(r.createdAt),updatedAt:textValue(r.updatedAt)};
}
export function parseCredentialConnection(value:unknown):CredentialConnection {
 const r=objectValue(value);
 return {id:internalId(r.id),credentialId:internalId(r.credentialId),code:textValue(r.code),status:enumValue(r.status,['PENDING_AUTHORIZATION','READY','REAUTH_REQUIRED','REVOKED'] as const),generation:versionString(r.generation),versionNo:versionString(r.versionNo),consentScopes:arrayValue(r.consentScopes,textValue),consentAudiences:arrayValue(r.consentAudiences,textValue),primaryAudience:optionalText(r.primaryAudience)};
}
const endpoints: Record<CredentialRecordScope, string> = {
  tenant: '/credentials', app: '/app-credentials', platform: '/platform-credentials'
};
const path = (id: string, scope: CredentialRecordScope = 'tenant') =>
  `${endpoints[scope]}/${encodeURIComponent(internalId(id))}`;
export type CredentialQuery = PageQuery & {kind?:CredentialKind;cloudVendor?:CredentialCloudVendor;status?:Credential['status'];keyword?:string};
export async function listCredentials(query: CredentialQuery, scope: CredentialRecordScope = 'tenant', signal?: AbortSignal): Promise<PageResult<Credential>> {
 const params=toPageQuerySearchParams(query);if(query.kind)params.set('kind',query.kind);if(query.cloudVendor)params.set('cloudVendor',query.cloudVendor);if(query.status)params.set('status',query.status);if(query.keyword)params.set('keyword',query.keyword);
 return parsePageResult(await requestJson<unknown>(`${endpoints[scope]}?${params}`, { signal, cache: 'no-store' }), parseCredential);
}
export async function getCredential(id: string, scope: CredentialRecordScope = 'tenant', signal?: AbortSignal) {
  const credential = parseCredential(await requestJson<unknown>(path(id, scope), { signal, cache: 'no-store' }));
  if (credential.id !== id) throw new Error('凭据详情与当前选择不一致');
  return credential;
}
export async function createCredential(payload:CredentialPayload, scope: CredentialRecordScope = 'tenant'){return parseCredential(await requestJson<unknown>(endpoints[scope],{method:'POST',body:JSON.stringify(payload)}));}
export async function renameCredential(id:string,name:string,versionNo:string,scope: CredentialRecordScope = 'tenant'){return parseCredential(await requestJson<unknown>(path(id,scope),{method:'PUT',body:JSON.stringify({name,versionNo:versionString(versionNo)})}));}
export async function rotateCredential(id:string,material:CredentialMaterial,versionNo:string,expiresAt?:string,scope: CredentialRecordScope = 'tenant'){return parseCredential(await requestJson<unknown>(`${path(id,scope)}/versions`,{method:'POST',body:JSON.stringify({material,versionNo:versionString(versionNo),expiresAt})}));}
export async function changeCredentialStatus(id:string,action:'activate'|'disable'|'revoke',versionNo:string,scope: CredentialRecordScope = 'tenant'){return parseCredential(await requestJson<unknown>(`${path(id,scope)}/${action}`,{method:'POST',body:JSON.stringify({versionNo:versionString(versionNo)})}));}
export async function credentialHistory(id:string,type:'versions'|'actions',scope: CredentialRecordScope = 'tenant'){return arrayValue(await requestJson<unknown>(`${path(id,scope)}/${type}`),objectValue);}
export async function listCredentialBindings(id:string, scope: CredentialRecordScope = 'tenant'): Promise<CredentialBindingSummary[]> {
  return arrayValue(await requestJson<unknown>(`${path(id,scope)}/bindings`), value => {
    const raw = objectValue(value);
    const consumer = objectValue(raw.consumer);
    const type = textValue(consumer.type);
    // The release slot is the consumer. Only a server-resolved reference identifies its visible target.
    const isReleaseTarget = scope === 'app' && type === 'METADATA_RELEASE_TARGET';
    const reference = isReleaseTarget && raw.resource != null ? objectValue(raw.resource) : undefined;
    return {
      id: internalId(raw.id), consumer: { type, id: internalId(consumer.id) },
      ...(isReleaseTarget ? {
        resource: reference ? { id: internalId(reference.id), code: textValue(reference.code) } : null
      } : {}),
      purpose: textValue(raw.purpose), status: textValue(raw.status), versionNo: versionString(raw.versionNo),
      targetOrigin: optionalText(raw.targetOrigin), targetKind: optionalText(raw.targetKind)
    };
  });
}
export async function unbindCredential(binding:Pick<CredentialBinding, 'id' | 'versionNo'>){return requestJson<unknown>(`/credential-bindings/${encodeURIComponent(internalId(binding.id))}`,{method:'DELETE',body:JSON.stringify({versionNo:versionString(binding.versionNo)})});}
export async function getOAuthRegistration(id:string){return requestJson<OAuthRegistration|null>(`${path(id)}/oauth-registration`);}
export async function saveOAuthRegistration(id:string,configuration:OAuthConfiguration,versionNo:string,registrationVersionNo:string){return requestJson<OAuthRegistration>(`${path(id)}/oauth-registration`,{method:'PUT',body:JSON.stringify({configuration,versionNo:versionString(versionNo),registrationVersionNo:versionString(registrationVersionNo)})});}
export async function listCredentialConnections(id: string, signal?: AbortSignal) {
  const connections = arrayValue(await requestJson<unknown>(`${path(id)}/oauth-connections`, { signal, cache: 'no-store' }), parseCredentialConnection);
  if (connections.some(connection => connection.credentialId !== id)) throw new Error('授权连接与当前凭据不一致');
  return connections;
}
export async function createCredentialConnection(id:string,code:string,scopes:string[],audiences:string[],primaryAudience?:string){return parseCredentialConnection(await requestJson<unknown>(`${path(id)}/oauth-connections`,{method:'POST',body:JSON.stringify({code,scopes,audiences,primaryAudience})}));}
export async function startCredentialAuthorization(connection:CredentialConnection){return requestJson<{attemptId:string;authorizationUrl:string;expiresAt:string}>(`/credential-oauth/connections/${encodeURIComponent(internalId(connection.id))}/authorizations`,{method:'POST',body:JSON.stringify({versionNo:connection.versionNo,scopes:connection.consentScopes,audiences:connection.consentAudiences,primaryAudience:connection.primaryAudience})});}
export async function credentialAuthorizationStatus(attemptId:string){return requestJson<{attemptId:string;connectionId:string;status:string;expiresAt:string;errorCode?:string}>(`/credential-oauth/authorizations/${encodeURIComponent(internalId(attemptId))}`);}
export async function revokeCredentialConnection(connection:CredentialConnection,requestRemote:boolean){return requestJson<{remoteStatus:string}>(`/credential-oauth/connections/${encodeURIComponent(internalId(connection.id))}/revoke`,{method:'POST',body:JSON.stringify({versionNo:connection.versionNo,requestRemote})});}
export async function bindOAuthTls(credentialId:string,registration:OAuthRegistration,purpose:'OAUTH_TOKEN_TLS'|'OAUTH_REVOCATION_TLS'){
 const target=purpose==='OAUTH_TOKEN_TLS'?registration.configuration.endpoints.token:registration.configuration.endpoints.revocation;
 if(!target)throw Error('OAuth endpoint required');
 return requestJson<CredentialBinding>('/credential-bindings',{method:'POST',body:JSON.stringify({credentialId:internalId(credentialId),consumerType:'OAUTH_CLIENT_REGISTRATION',consumerId:internalId(registration.id),purpose,target,scheme:'TLS_CLIENT_CERTIFICATE',scopes:[]})});
}
