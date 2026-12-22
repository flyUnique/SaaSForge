import type { BrokerType, MessagingAction, MessagingCatalog, MessagingKind, MessagingObservation, MessagingOwner, MessagingReferences, MessagingResource, MessagingRevision, MessagingScope, MessagingSettings } from '../../entities/messaging/types';
import { messagingTimeoutSeconds } from '../../entities/messaging/settings';
import { requestJson } from './httpClient';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import type { PageQuery } from './pageTypes';
import { arrayValue, booleanValue, enumValue, integerValue, internalId, objectValue, optionalId, optionalText, textValue, versionString } from './strictValues';
const brokers = ['KAFKA', 'ROCKETMQ', 'RABBITMQ'] as const;
const scope = (value: unknown) => enumValue(value, ['APP', 'GLOBAL'] as const);
function owner(value: unknown): MessagingOwner {
  const raw = objectValue(value); const selected = scope(raw.scope);
  if (selected === 'GLOBAL' && raw.appId != null) throw new Error('Invalid global owner');
  return { scope: selected, appId: selected === 'APP' ? internalId(raw.appId) : undefined };
}
function path(kind: MessagingKind, selected: MessagingScope, id?: string, suffix?: string, query?: URLSearchParams) {
  const params = new URLSearchParams({ scope: scope(selected) });
  query?.forEach((value, key) => params.set(key, value));
  return `/messaging/${kind}${id ? `/${internalId(id)}` : ''}${suffix ? `/${suffix}` : ''}?${params}`;
}
export function parseMessagingResource(value: unknown): MessagingResource {
  const raw = objectValue(value);
  return { id: internalId(raw.id), owner: owner(raw.owner), code: textValue(raw.code), name: textValue(raw.name),
    status: enumValue(raw.status, ['ACTIVE', 'DISABLED', 'ARCHIVED'] as const), activeRevisionId: optionalId(raw.activeRevisionId),
    latestRevisionNo: versionString(raw.latestRevisionNo), versionNo: versionString(raw.versionNo),
    brokerType: raw.brokerType == null ? undefined : enumValue(raw.brokerType, brokers),
    channelCode: optionalText(raw.channelCode), defaultTarget: raw.defaultTarget == null ? undefined : booleanValue(raw.defaultTarget), workerGroup: optionalText(raw.workerGroup) };
}
function reference(value: unknown) { const raw = objectValue(value); return { owner: owner(raw.owner), revisionId: internalId(raw.revisionId) }; }
function parseSettings(value: unknown): MessagingSettings {
  const raw = objectValue(value); const brokerType = enumValue(raw.brokerType, brokers);
  messagingTimeoutSeconds(textValue(raw.timeout));
  return { brokerType, endpoints: arrayValue(raw.endpoints, textValue), timeout: textValue(raw.timeout),
    securityProtocol: optionalText(raw.securityProtocol), authentication: optionalText(raw.authentication), producerGroup: optionalText(raw.producerGroup),
    credentialKind: optionalText(raw.credentialKind), tls: raw.tls == null ? undefined : booleanValue(raw.tls), virtualHost: optionalText(raw.virtualHost), managementEndpoint: optionalText(raw.managementEndpoint) };
}
export function parseMessagingRevision(kind: MessagingKind, value: unknown): MessagingRevision {
  const raw = objectValue(value);
  const common = { id: internalId(raw.id), owner: owner(raw.owner), revisionNo: versionString(raw.revisionNo), changedBy: internalId(raw.changedBy), createdAt: textValue(raw.createdAt) };
  if (kind === 'connections') return { ...common, connectionId: internalId(raw.connectionId), settings: parseSettings(raw.settings), credentialConfigured: booleanValue(raw.credentialConfigured) };
  if (kind === 'bindings') {
    const dest = objectValue(raw.destination); const brokerType: BrokerType = enumValue(raw.brokerType, brokers);
    return { ...common, bindingId: internalId(raw.bindingId), connection: reference(raw.connection), connectionId: internalId(raw.connectionId), brokerType,
      publishMode: enumValue(raw.publishMode, ['RELIABLE_OUTBOX', 'DIRECT'] as const), destination: brokerType === 'RABBITMQ'
        ? { exchange: textValue(dest.exchange), routingKey: textValue(dest.routingKey) }
        : { topic: textValue(dest.topic), tag: optionalText(dest.tag), delayLevel: dest.delayLevel == null ? undefined : integerValue(dest.delayLevel) } };
  }
  const consumer = objectValue(raw.settings);
  return { ...common, subscriptionId: internalId(raw.subscriptionId), binding: reference(raw.binding), connectionId: internalId(raw.connectionId), workerGroup: textValue(raw.workerGroup),
    consumerSettings: { consumerCode: textValue(consumer.consumerCode), groupName: optionalText(consumer.groupName), queueName: optionalText(consumer.queueName), bindingKey: optionalText(consumer.bindingKey), initialPosition: enumValue(consumer.initialPosition, ['EARLIEST', 'LATEST', 'NONE'] as const), concurrency: integerValue(consumer.concurrency, 1) },
    physicalGroup: optionalText(raw.physicalGroup), physicalQueue: optionalText(raw.physicalQueue) };
}
export async function getMessagingResource(kind: MessagingKind, selected: MessagingScope, id: string) {
  return parseMessagingResource(await requestJson(path(kind, selected, id)));
}
export async function listMessaging(kind: MessagingKind, selected: MessagingScope, query: PageQuery & { keyword?: string; status?: string }) {
  const params = toPageQuerySearchParams(query); if (query.keyword) params.set('keyword', query.keyword); if (query.status) params.set('status', query.status);
  return parsePageResult(await requestJson(path(kind, selected, undefined, undefined, params)), parseMessagingResource);
}
export async function listMessagingRevisions(kind: MessagingKind, selected: MessagingScope, id: string, query: PageQuery) {
  return parsePageResult(await requestJson(path(kind, selected, id, 'revisions', toPageQuerySearchParams(query))), value => parseMessagingRevision(kind, value));
}
export async function mutateMessaging(kind: MessagingKind, selected: MessagingScope, id: string | undefined, action: 'save' | 'activate' | 'disable' | 'archive' | 'default' | 'clear-default' | 'drain', payload: Record<string, unknown>) {
  if (id) { internalId(id); versionString(payload.versionNo); }
  if (action === 'activate') internalId(payload.revisionId);
  for (const key of ['connectionRevisionId', 'bindingRevisionId']) if (payload[key] !== undefined) internalId(payload[key]);
  for (const key of ['appId', 'tenantId', 'actorId', 'createdBy', 'updatedBy']) if (key in payload) throw new Error('Invalid owner override');
  return parseMessagingResource(await requestJson(path(kind, selected, id, action === 'save' ? undefined : action), { method: action === 'save' && id ? 'PUT' : 'POST', body: JSON.stringify(payload) }));
}
export async function getMessagingConnectionCatalog(selected: MessagingScope): Promise<MessagingCatalog> {
  return readMessagingCatalog(await requestJson(path('connections', selected, undefined, 'catalog')));
}
export async function getMessagingCatalog(selected: MessagingScope): Promise<MessagingCatalog> {
  return readMessagingCatalog(await requestJson(path('bindings', selected, undefined, 'catalog')));
}
function readMessagingCatalog(value: unknown): MessagingCatalog {
  const raw = objectValue(value);
  return { channels: arrayValue(raw.channels, item => { const r = objectValue(item); return { code: textValue(r.code), reliableRequired: booleanValue(r.reliableRequired) }; }),
    consumers: arrayValue(raw.consumers, item => { const r = objectValue(item); return { consumerCode: textValue(r.consumerCode), channelCode: textValue(r.channelCode) }; }),
    brokers: arrayValue(raw.brokers, item => { const r = objectValue(item); const c = r.capabilities == null ? undefined : objectValue(r.capabilities); return { brokerType: enumValue(r.brokerType, brokers), capabilities: c ? { authenticationModes: arrayValue(c.authenticationModes, textValue), credentialKinds: arrayValue(c.credentialKinds, textValue), tlsSupported: booleanValue(c.tlsSupported), tlsPolicy: textValue(c.tlsPolicy) } : undefined }; }) };
}
export async function getMessagingReferences(kind: 'connections' | 'bindings', selected: MessagingScope, id: string): Promise<MessagingReferences> {
  const r = objectValue(await requestJson(path(kind, selected, id, 'references')));
  return { pendingOutbox: versionString(r.pendingOutbox), retainedTaskTargets: versionString(r.retainedTaskTargets), activeSubscriptions: versionString(r.activeSubscriptions), brokerBacklog: enumValue(r.brokerBacklog, ['UNKNOWN'] as const) };
}
export async function getMessagingObservations(selected: MessagingScope, id: string, query: PageQuery) {
  return parsePageResult(await requestJson(path('subscriptions', selected, id, 'observations', toPageQuerySearchParams(query))), (value): MessagingObservation => {
    const r = objectValue(value); const o = objectValue(r.observation); const node = objectValue(o.node);
    return { id: internalId(o.id), revisionId: internalId(o.subscriptionRevisionId), workerGroup: textValue(node.workerGroup), nodeRef: textValue(node.nodeRef), bootRef: textValue(node.bootRef), state: textValue(o.state), effectiveStatus: textValue(r.effectiveStatus), errorCode: optionalText(o.errorCode), heartbeatAt: textValue(o.heartbeatAt) };
  });
}
export async function listMessagingActions(kind: MessagingKind, selected: MessagingScope, id: string, query: PageQuery) {
  return parsePageResult(await requestJson(path(kind, selected, id, 'actions', toPageQuerySearchParams(query))), (value): MessagingAction => {
    const r = objectValue(value); return { id: internalId(r.id), action: textValue(r.action), revisionId: optionalId(r.afterRevisionId), actorId: internalId(r.actorId), occurredAt: textValue(r.occurredAt) };
  });
}
export async function getMessagingDraining(selected: MessagingScope, id: string) { return booleanValue(await requestJson(path('subscriptions', selected, id, 'draining'))); }
export async function probeMessaging(selected: MessagingScope, id: string, revisionId: string) {
  const r = objectValue(await requestJson(path('connections', selected, id, 'test'), { method: 'POST', body: JSON.stringify({ revisionId: internalId(revisionId) }) }));
  return { connected: booleanValue(r.connected), errorCode: optionalText(r.errorCode), checkedAt: textValue(r.checkedAt) };
}
