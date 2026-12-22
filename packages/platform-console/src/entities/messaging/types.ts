export type MessagingKind = 'connections' | 'bindings' | 'subscriptions';
export type MessagingScope = 'APP' | 'GLOBAL';
export type BrokerType = 'KAFKA' | 'ROCKETMQ' | 'RABBITMQ';
export type MessagingOwner = { scope: MessagingScope; appId?: string };
export type MessagingResource = {
  id: string; owner: MessagingOwner; code: string; name: string;
  status: 'ACTIVE' | 'DISABLED' | 'ARCHIVED'; activeRevisionId?: string;
  latestRevisionNo: string; versionNo: string; brokerType?: BrokerType;
  channelCode?: string; defaultTarget?: boolean; workerGroup?: string;
};
export type MessagingSettings = {
  brokerType: BrokerType; endpoints: string[]; timeout: string;
  securityProtocol?: string; authentication?: string; producerGroup?: string;
  credentialKind?: string; tls?: boolean; virtualHost?: string; managementEndpoint?: string;
};
export type MessagingRevision = {
  id: string; owner: MessagingOwner; revisionNo: string; changedBy: string; createdAt: string;
  settings?: MessagingSettings; credentialConfigured?: boolean;
  connection?: { owner: MessagingOwner; revisionId: string };
  binding?: { owner: MessagingOwner; revisionId: string };
  connectionId?: string; bindingId?: string; subscriptionId?: string; brokerType?: BrokerType;
  destination?: { topic?: string; tag?: string; delayLevel?: number; exchange?: string; routingKey?: string };
  publishMode?: 'RELIABLE_OUTBOX' | 'DIRECT'; workerGroup?: string;
  consumerSettings?: { consumerCode: string; groupName?: string; queueName?: string; bindingKey?: string; initialPosition: string; concurrency: number };
  physicalGroup?: string; physicalQueue?: string;
};
export type MessagingCatalog = {
  channels: Array<{ code: string; reliableRequired: boolean }>;
  consumers: Array<{ consumerCode: string; channelCode: string }>;
  brokers: Array<{ brokerType: BrokerType; capabilities?: { authenticationModes: string[]; credentialKinds: string[]; tlsSupported: boolean; tlsPolicy: string } }>;
};
export type MessagingReferences = { pendingOutbox: string; retainedTaskTargets: string; activeSubscriptions: string; brokerBacklog: 'UNKNOWN' };
export type MessagingObservation = { id: string; revisionId: string; workerGroup: string; nodeRef: string; bootRef: string; state: string; effectiveStatus: string; errorCode?: string; heartbeatAt: string };
export type MessagingAction = { id: string; action: string; revisionId?: string; actorId: string; occurredAt: string };
