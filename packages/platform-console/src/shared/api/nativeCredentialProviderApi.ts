import { getCredential } from './credentialApi';
import { requestJson } from './httpClient';
import { arrayValue, booleanValue, enumValue, internalId, longString, objectValue, textValue, versionString } from './strictValues';

const wechatPath = '/credential-wechat-merchants';
const esignPath = '/credential-esignbao-providers';

export const wechatPurposes = ['WECHAT_REQUEST_SIGN', 'WECHAT_CALLBACK_DECRYPT', 'WECHAT_CALLBACK_OVERLAP'] as const;
export type WechatPurpose = typeof wechatPurposes[number];
export type EsignPurpose = 'OUTBOUND' | 'CALLBACK';

export type WechatRegistration = {
  merchantId: string;
  providerAppId: string;
  endpoint: 'API' | 'APIHK';
  notifyUrl: string;
  merchantSerial: string;
  providerSerial: string;
  providerPublicKeyBase64: string;
  aesOverlapUntil?: string;
};

export type EsignRegistration = {
  providerAppId: string;
  apiOrigin: string;
  callbackUrl: string;
  authorizedApps: string[];
  configuration: {
    timeoutMillis: string;
    urlTtlMillis: string;
    tlsMillis: string;
    maxDownloadBytes: string;
    downloadHosts: string[];
    uploadHosts: string[];
    smsNotice: boolean;
  };
};

function optionalText(value: unknown) {
  return value == null ? undefined : textValue(value);
}

function parseWechatRevision(value: unknown) {
  const row = objectValue(value);
  return {
    id: internalId(row.id),
    merchantId: textValue(row.merchantId),
    providerAppId: textValue(row.providerAppId),
    endpoint: enumValue(row.endpoint, ['API', 'APIHK'] as const),
    notifyUrl: textValue(row.notifyUrl),
    merchantSerial: textValue(row.merchantSerial),
    providerSerial: textValue(row.providerSerial),
    aesOverlapUntil: optionalText(row.aesOverlapUntil),
    selected: booleanValue(row.selected)
  };
}

export async function listWechatMerchants() {
  const catalog = objectValue(await requestJson<unknown>(wechatPath));
  const selection = objectValue(catalog.selection);
  return {
    revisions: arrayValue(catalog.revisions, parseWechatRevision),
    selection: {
      revisionId: selection.revisionId == null ? undefined : internalId(selection.revisionId),
      version: versionString(selection.version)
    }
  };
}

export type WechatMerchantCatalog = Awaited<ReturnType<typeof listWechatMerchants>>;
export type WechatMerchant = WechatMerchantCatalog['revisions'][number];

export async function registerWechatMerchant(registration: WechatRegistration) {
  await requestJson<unknown>(wechatPath, { method: 'POST', body: JSON.stringify(registration) });
}

export async function grantWechatMerchant(revisionId: string, appId: string, merchantProfileCode: string) {
  await requestJson<unknown>(`${wechatPath}/${revisionId}/app-grants`, {
    method: 'POST', body: JSON.stringify({ appId, merchantProfileCode })
  });
}

export async function bindWechatMerchant(revisionId: string, purpose: WechatPurpose, credentialId: string) {
  await requestJson<unknown>(`${wechatPath}/${revisionId}/bindings/${purpose}`, {
    method: 'PUT', body: JSON.stringify({ credentialId })
  });
}

export async function selectWechatMerchant(revisionId: string, selection: WechatMerchantCatalog['selection'],
    previousCallbackUntil?: string) {
  await requestJson<unknown>(`${wechatPath}/selection`, {
    method: 'PUT', body: JSON.stringify({
      revisionId, expectedCurrentRevisionId: selection.revisionId ?? null,
      selectionVersion: selection.version, previousCallbackUntil
    })
  });
}

function parseEsignBinding(value: unknown) {
  if (value == null) return undefined;
  const binding = objectValue(value);
  return {
    id: internalId(binding.id), credentialId: internalId(binding.credentialId),
    materialVersion: versionString(binding.materialVersion), version: versionString(binding.version)
  };
}

function parseEsignConfiguration(value: unknown): EsignRegistration['configuration'] {
  const row = objectValue(value);
  return {
    timeoutMillis: longString(row.timeoutMillis),
    tlsMillis: longString(row.tlsMillis),
    urlTtlMillis: longString(row.urlTtlMillis),
    maxDownloadBytes: longString(row.maxDownloadBytes),
    downloadHosts: arrayValue(row.downloadHosts, textValue),
    uploadHosts: arrayValue(row.uploadHosts, textValue),
    smsNotice: booleanValue(row.smsNotice)
  };
}

function parseEsignProvider(value: unknown) {
  const row = objectValue(value);
  return {
    id: internalId(row.id),
    revision: versionString(row.revision),
    providerAppId: textValue(row.providerAppId),
    apiOrigin: textValue(row.apiOrigin),
    callbackUrl: textValue(row.callbackUrl),
    configuration: parseEsignConfiguration(row.configuration),
    authorizedApps: arrayValue(row.authorizedApps, internalId),
    selected: booleanValue(row.selected),
    selectionVersion: versionString(row.selectionVersion),
    previousCallbackUntil: optionalText(row.previousCallbackUntil),
    outbound: parseEsignBinding(row.outbound),
    callback: parseEsignBinding(row.callback)
  };
}

export async function listEsignProviders() {
  return arrayValue(await requestJson<unknown>(esignPath), parseEsignProvider);
}

export type EsignProvider = Awaited<ReturnType<typeof listEsignProviders>>[number];

export async function registerEsignProvider(registration: EsignRegistration) {
  await requestJson<unknown>(esignPath, { method: 'POST', body: JSON.stringify(registration) });
}

export async function bindEsignProvider(providerId: string, purpose: EsignPurpose, credentialId: string) {
  const credential = await getCredential(credentialId, 'platform');
  await requestJson<unknown>(`${esignPath}/binding`, {
    method: 'PUT', body: JSON.stringify({ providerId, purpose, credentialId, materialVersion: credential.currentVersion })
  });
}

export async function selectEsignProvider(providerId: string, selectionVersion: string, callbackOverlap: boolean) {
  await requestJson<unknown>(`${esignPath}/selection`, {
    method: 'PUT', body: JSON.stringify({ providerId, selectionVersion, callbackOverlap })
  });
}
