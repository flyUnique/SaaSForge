import { requestJson } from './httpClient';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import type { PageQuery } from './pageTypes';
import { arrayValue, booleanValue, enumValue, internalId, objectValue, optionalInternalId, textValue, versionString } from './strictValues';

const eventKinds = ['CANDIDATE_READY', 'PARSING_FAILED', 'ADOPTED'] as const;
export type FileParseDeliveryEvent = typeof eventKinds[number];

export type FileParseDeliveryConfiguration = {
  endpoint: string;
  eventKinds: FileParseDeliveryEvent[];
  active: boolean;
  credentialId?: string | undefined;
};

export type FileParseDeliverySubscription = Omit<FileParseDeliveryConfiguration, 'credentialId'> & {
  id: string;
  code: string;
  versionNo: string;
  bound: boolean;
  allowLoopbackHttp: boolean;
  credentialId: string | null;
};

const path = '/file-parsing/delivery-subscriptions';

function parseSubscription(value: unknown): FileParseDeliverySubscription {
  const row = objectValue(value);
  return {
    id: internalId(row.id),
    code: textValue(row.code),
    endpoint: textValue(row.endpoint),
    eventKinds: arrayValue(row.eventKinds, kind => enumValue(kind, eventKinds)),
    active: booleanValue(row.active),
    allowLoopbackHttp: booleanValue(row.allowLoopbackHttp),
    versionNo: versionString(row.versionNo),
    bound: booleanValue(row.bound),
    credentialId: optionalInternalId(row.credentialId) ?? null
  };
}

export async function listFileParseDeliverySubscriptions(query: PageQuery, signal: AbortSignal) {
  return parsePageResult(await requestJson<unknown>(`${path}?${toPageQuerySearchParams(query)}`, {
    signal, cache: 'no-store'
  }), parseSubscription);
}

export async function createFileParseDeliverySubscription(input: FileParseDeliveryConfiguration & { code: string }) {
  return parseSubscription(await requestJson<unknown>(path, { method: 'POST', body: JSON.stringify(input) }));
}

export async function updateFileParseDeliverySubscription(id: string, input: FileParseDeliveryConfiguration & { versionNo: string }) {
  return parseSubscription(await requestJson<unknown>(`${path}/${encodeURIComponent(internalId(id))}`, {
    method: 'PUT', body: JSON.stringify({ ...input, versionNo: versionString(input.versionNo) })
  }));
}
