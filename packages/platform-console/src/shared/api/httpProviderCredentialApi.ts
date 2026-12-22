import type { CredentialRecordScope } from '../../entities/credential/types';
import { requestJson } from './httpClient';
import { arrayValue, enumValue, internalId, objectValue, textValue, versionString } from './strictValues';

const path = '/credential-http-providers';
const ownerScopes = { tenant: 'TENANT', app: 'APP', platform: 'GLOBAL' } as const;
const protocols = ['OPENAI_COMPATIBLE', 'CUSTOM_OCR', 'MANAGED_FUNCTION_OPENAI', 'OPENAI_COMPATIBLE_MODELS'] as const;
const schemes = ['API_KEY', 'BEARER'] as const;

export type HttpProviderRegistration = {
  protocol: typeof protocols[number];
  providerCode: string;
  endpoint: string;
  scheme: typeof schemes[number];
};

function parseProvider(value: unknown) {
  const row = objectValue(value);
  if (typeof row.canChange !== 'boolean') throw new Error('Invalid provider permission');
  return {
    id: internalId(row.id), revision: versionString(row.revision),
    ownerScope: enumValue(row.ownerScope, ['TENANT', 'APP', 'GLOBAL'] as const),
    protocol: enumValue(row.protocol, protocols), providerCode: textValue(row.providerCode),
    endpoint: textValue(row.endpoint), scheme: enumValue(row.scheme, schemes),
    credentialId: row.credentialId == null ? undefined : internalId(row.credentialId),
    bindingId: row.bindingId == null ? undefined : internalId(row.bindingId),
    bindingVersion: row.bindingVersion == null ? undefined : versionString(row.bindingVersion),
    canChange: row.canChange
  };
}

export type HttpProviderSelection = ReturnType<typeof parseProvider>;

export async function listHttpProviders(scope: CredentialRecordScope) {
  return arrayValue(await requestJson<unknown>(`${path}?ownerScope=${ownerScopes[scope]}`), parseProvider);
}

export async function registerHttpProvider(scope: CredentialRecordScope, registration: HttpProviderRegistration) {
  return parseProvider(await requestJson<unknown>(path, {
    method: 'POST', body: JSON.stringify({ ...registration, ownerScope: ownerScopes[scope] })
  }));
}

export async function reviseHttpProvider(provider: HttpProviderSelection, endpoint: string, scheme: HttpProviderRegistration['scheme']) {
  return parseProvider(await requestJson<unknown>(path, {
    method: 'PUT', body: JSON.stringify({ ownerScope: provider.ownerScope, providerId: provider.id,
      expectedRevision: provider.revision, endpoint, scheme })
  }));
}

export async function bindHttpProvider(provider: HttpProviderSelection, credentialId: string) {
  return parseProvider(await requestJson<unknown>(`${path}/binding`, {
    method: 'PUT',
    body: JSON.stringify({ ownerScope: provider.ownerScope, providerId: provider.id, revision: provider.revision, credentialId })
  }));
}

export async function unbindHttpProvider(provider: HttpProviderSelection) {
  await requestJson<unknown>(`${path}/binding/unbind`, {
    method: 'POST',
    body: JSON.stringify({ ownerScope: provider.ownerScope, bindingId: provider.bindingId, bindingVersion: provider.bindingVersion })
  });
}
