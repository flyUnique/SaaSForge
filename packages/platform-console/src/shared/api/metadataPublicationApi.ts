import type { MetadataIdentity } from '../../entities/metadata-change/types';
import { validateMetadataIdentity } from './metadataChangeApi';
import { requestJson } from './httpClient';
import { arrayValue, booleanValue, enumValue, longString, objectValue, optionalText, textValue } from './strictValues';

const actions = ['PUBLISH', 'ACTIVATE', 'SUBMIT', 'APPROVE', 'ENABLE', 'DISABLE', 'RETIRE'] as const;
export type MetadataPublicationAction = typeof actions[number];
export type MetadataPublicationCapability = { action: MetadataPublicationAction; label: string; available: boolean; reason?: string };
export type MetadataPublicationState = { revisionId: string; contentRevision: string; actions: MetadataPublicationCapability[] };
export type MetadataPublicationCommand = { action: MetadataPublicationAction; expectedContentRevision: string; reason: string };

function endpoint(identity: MetadataIdentity, id: string) {
  validateMetadataIdentity(identity);
  return `/metadata-changes/${encodeURIComponent(identity.resourceType)}/${encodeURIComponent(identity.resourceKey)}/versions/${longString(id)}/publication?metadataScope=${identity.scope}`;
}
export function parseMetadataPublication(value: unknown, expectedId?: string): MetadataPublicationState {
  const raw = objectValue(value), revisionId = longString(raw.revisionId), contentRevision = textValue(raw.contentRevision);
  if (expectedId !== undefined && revisionId !== longString(expectedId)) throw new Error('发布版本身份不匹配');
  if (!contentRevision.trim()) throw new Error('发布内容修订缺失');
  const capabilities = arrayValue(raw.actions, item => {
    const row = objectValue(item), action = enumValue(row.action, actions), label = textValue(row.label);
    const available = booleanValue(row.available), reason = optionalText(row.reason);
    if (!label.trim() || !available && !reason?.trim()) throw new Error('发布动作描述不完整');
    return { action, label, available, reason };
  });
  if (new Set(capabilities.map(item => item.action)).size !== capabilities.length) throw new Error('发布动作重复');
  return { revisionId, contentRevision, actions: capabilities };
}
export async function getMetadataPublication(identity: MetadataIdentity, id: string) {
  return parseMetadataPublication(await requestJson<unknown>(endpoint(identity, id), { cache: 'no-store' }), id);
}
export async function publishMetadata(identity: MetadataIdentity, id: string, command: MetadataPublicationCommand) {
  enumValue(command.action, actions);
  if (!command.expectedContentRevision.trim() || !command.reason.trim() || command.reason.trim().length > 1000) throw new Error('请填写有效的操作原因');
  return parseMetadataPublication(await requestJson<unknown>(endpoint(identity, id), { method: 'POST', body: JSON.stringify(command) }));
}
