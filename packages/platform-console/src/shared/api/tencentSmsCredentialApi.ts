import { requestJson } from './httpClient';
import { arrayValue, booleanValue, internalId, objectValue, textValue, versionString } from './strictValues';

const path = '/notifications/sms-providers/tencent-cloud-credentials';

export type TencentSmsConfiguration = {
  providerCode: string;
  region: string;
  sdkAppId: string;
  sign?: string;
  senderId?: string;
  templateIds: string[];
};

function optionalText(value: unknown) {
  return value == null ? undefined : textValue(value);
}

function revisionView(value: unknown) {
  const row = objectValue(value);
  return {
    registrationId: internalId(row.registrationId), revision: versionString(row.revision),
    origin: textValue(row.origin), region: textValue(row.region), sdkAppId: textValue(row.sdkAppId),
    sign: optionalText(row.sign), senderId: optionalText(row.senderId), templateIds: arrayValue(row.templateIds, textValue),
    credentialId: row.credentialId == null ? undefined : internalId(row.credentialId),
    bindingId: row.bindingId == null ? undefined : internalId(row.bindingId),
    bindingVersion: row.bindingVersion == null ? undefined : versionString(row.bindingVersion),
    ready: booleanValue(row.ready)
  };
}

function providerView(value: unknown) {
  const row = objectValue(value);
  return { providerId: internalId(row.providerId), providerCode: textValue(row.providerCode),
    versionNo: versionString(row.versionNo), revisions: arrayValue(row.revisions, revisionView) };
}

function appGrant(value: unknown) {
  const row = objectValue(value);
  return { appId: internalId(row.appId), providerId: internalId(row.providerId),
    versionNo: versionString(row.versionNo), authorized: booleanValue(row.authorized) };
}

function appSelection(value: unknown) {
  const row = objectValue(value);
  return { appId: internalId(row.appId), providerId: internalId(row.providerId), registrationId: internalId(row.registrationId),
    revision: versionString(row.revision), versionNo: versionString(row.versionNo) };
}

export async function listTencentSmsCredentialProviders() {
  const row = objectValue(await requestJson<unknown>(path));
  return { providers: arrayValue(row.providers, providerView), appGrants: arrayValue(row.appGrants, appGrant),
    appSelections: arrayValue(row.appSelections, appSelection) };
}

export type TencentSmsCredentialWorkspace = Awaited<ReturnType<typeof listTencentSmsCredentialProviders>>;
export type TencentSmsCredentialProvider = TencentSmsCredentialWorkspace['providers'][number];
export type TencentSmsCredentialRevision = TencentSmsCredentialProvider['revisions'][number];

async function mutate(suffix: string, method: 'POST' | 'PUT', body: object) {
  await requestJson<unknown>(path + suffix, { method, body: JSON.stringify(body) });
}

export function registerTencentSmsCredentialProvider(config: TencentSmsConfiguration) {
  return mutate('', 'POST', config);
}

export function reviseTencentSmsCredentialProvider(provider: TencentSmsCredentialProvider, config: TencentSmsConfiguration) {
  return mutate(`/${provider.providerId}/revisions`, 'PUT', { ...config, expectedVersion: provider.versionNo });
}

export function bindTencentSmsCredential(providerId: string, revision: TencentSmsCredentialRevision, credentialId: string) {
  return mutate(`/${providerId}/revisions/${revision.revision}/binding`, 'PUT', {
    credentialId, expectedBindingId: revision.bindingId, expectedBindingVersion: revision.bindingVersion
  });
}

export function unbindTencentSmsCredential(providerId: string, revision: TencentSmsCredentialRevision) {
  return mutate(`/${providerId}/revisions/${revision.revision}/binding/unbind`, 'POST', {
    expectedBindingId: revision.bindingId, expectedBindingVersion: revision.bindingVersion
  });
}

export function grantTencentSmsApp(appId: string, providerId: string, expectedVersion: string, authorized: boolean) {
  return mutate(`/app-grants/${appId}`, 'PUT', { providerId, expectedVersion, authorized });
}

export function selectTencentSmsApp(appId: string, providerId: string, revision: string, expectedVersion: string) {
  return mutate(`/app-selections/${appId}`, 'PUT', { providerId, revision, expectedVersion });
}
