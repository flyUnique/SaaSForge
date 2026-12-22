export type AuditOutcome = 'SUCCESS' | 'FAILURE';

export type AuditPayloadSensitivity =
  | 'PUBLIC'
  | 'INTERNAL'
  | 'SENSITIVE_MASKED'
  | 'SECRET_REF';

export type AuditPayloadPersistencePolicy =
  | 'NONE'
  | 'SUMMARY_ONLY'
  | 'MASKED'
  | 'FULL_INTERNAL';

export type AuditLogRecord = {
  id: string;
  eventId: string;
  eventType: string;
  schemaVersion: number;
  actorType: string;
  actorId?: string;
  actorName?: string;
  action: string;
  resourceType: string;
  resourceId?: string;
  resourceCode?: string;
  outcome: AuditOutcome;
  failureReason?: string;
  occurredAt: string;
  traceId?: string;
  payloadSensitivity: AuditPayloadSensitivity;
  payloadPersistencePolicy: AuditPayloadPersistencePolicy;
  payload?: string;
  createdAt?: string;
};
