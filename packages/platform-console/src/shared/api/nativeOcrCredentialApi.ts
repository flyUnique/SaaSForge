import { getCredential } from './credentialApi';
import { requestJson } from './httpClient';
import { arrayValue, booleanValue, enumValue, internalId, objectValue, textValue, versionString } from './strictValues';

const path = '/platform-ocr-native-providers';
export const nativeOcrVendors = ['ALIYUN', 'TENCENT', 'VOLCENGINE', 'HUAWEI'] as const;
const huaweiOperations = ['GENERAL_TEXT', 'BANK_RECEIPT'] as const;
export type NativeOcrVendor = typeof nativeOcrVendors[number];

export type NativeOcrRegistration = {
  vendor: NativeOcrVendor;
  origin: string;
  region: string;
  projectId?: string;
  textOperation?: typeof huaweiOperations[number];
  singleOrientationMode?: boolean;
  eraseSeal?: boolean;
};

function bindingView(value: unknown) {
  if (value == null) return undefined;
  const row = objectValue(value);
  return {
    id: internalId(row.id), version: versionString(row.version),
    credentialId: internalId(row.credentialId), materialVersion: versionString(row.materialVersion)
  };
}

function providerView(value: unknown) {
  const row = objectValue(value);
  return {
    providerId: internalId(row.providerId), revision: versionString(row.revision), version: versionString(row.version),
    vendor: enumValue(row.vendor, nativeOcrVendors), origin: textValue(row.origin), region: textValue(row.region),
    projectId: row.projectId == null ? undefined : textValue(row.projectId),
    textOperation: row.textOperation == null ? undefined : enumValue(row.textOperation, huaweiOperations),
    singleOrientationMode: row.singleOrientationMode == null ? undefined : booleanValue(row.singleOrientationMode),
    eraseSeal: row.eraseSeal == null ? undefined : booleanValue(row.eraseSeal),
    state: enumValue(row.state, ['STAGED', 'ACTIVE', 'RETIRED'] as const),
    source: enumValue(row.source, ['OPERATOR', 'LEGACY_ADOPTION'] as const),
    binding: bindingView(row.binding), appIds: arrayValue(row.appIds, internalId)
  };
}

export async function listNativeOcrCredentialProviders() {
  const row = objectValue(await requestJson<unknown>(path));
  return {
    providers: arrayValue(row.providers, providerView), canManage: booleanValue(row.canManage),
    canBind: booleanValue(row.canBind), selectionRequiresRestart: booleanValue(row.selectionRequiresRestart)
  };
}

export type NativeOcrCredentialProvider = Awaited<ReturnType<typeof listNativeOcrCredentialProviders>>['providers'][number];

function revisionPath(provider: NativeOcrCredentialProvider, suffix: string) {
  return `/${provider.providerId}/${provider.revision}/${suffix}`;
}

async function mutate(suffix: string, method: 'POST' | 'PUT', body: object) {
  await requestJson<unknown>(path + suffix, { method, body: JSON.stringify(body) });
}

export function registerNativeOcrCredentialProvider(configuration: NativeOcrRegistration) {
  return mutate('', 'POST', configuration);
}

export async function bindNativeOcrCredential(provider: NativeOcrCredentialProvider, credentialId: string) {
  const credential = await getCredential(credentialId, 'platform');
  await mutate(revisionPath(provider, 'binding'), 'PUT', {
    credentialId, materialVersion: credential.currentVersion, expectedVersion: provider.version
  });
}

export function grantNativeOcrApp(provider: NativeOcrCredentialProvider, appId: string) {
  return mutate(revisionPath(provider, 'app-grants'), 'POST', { appId, expectedVersion: provider.version });
}

export function revokeNativeOcrApp(provider: NativeOcrCredentialProvider, appId: string) {
  return mutate(revisionPath(provider, `app-grants/${appId}/revoke`), 'POST', { expectedVersion: provider.version });
}

export function activateNativeOcrCredentialProvider(provider: NativeOcrCredentialProvider) {
  return mutate(revisionPath(provider, 'activate'), 'POST', { expectedVersion: provider.version });
}
