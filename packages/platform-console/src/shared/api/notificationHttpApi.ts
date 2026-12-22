import { requestJson } from './httpClient';
import { arrayValue, booleanValue, enumValue, integerValue, internalId, objectValue, optionalText, textValue, versionString } from './strictValues';

const phases = ['PREPARED','DISPATCHED','RETURNED','PUBLISHED','NOT_SENT','UNKNOWN'] as const;
const decisions = ['CONFIRM_ACCEPTED','CONTINUE_UNKNOWN','ABANDON','RESUME_NOT_ACCEPTED'] as const;
export type HttpReconciliationDecision = typeof decisions[number];
export type NotificationHttpDetail = ReturnType<typeof parseNotificationHttpDetail>;
export function parseNotificationHttpDetail(value: unknown) {
  const raw = objectValue(value); const binding = objectValue(raw.binding);
  return {
    binding: { id: internalId(binding.id), deliveryId: internalId(binding.deliveryId), accountId: internalId(binding.accountId), profileId: internalId(binding.profileId),
      activeJobId: internalId(binding.activeJobId), generation: integerValue(binding.generation,1), generationDeadline: textValue(binding.generationDeadline),
      generationAcceptedAt: textValue(binding.generationAcceptedAt), versionNo: versionString(binding.versionNo), secret: booleanValue(binding.secret),
      origin: textValue(binding.origin), finalPath: textValue(binding.finalPath), bodyDigest: textValue(binding.bodyDigest), targetDigest: textValue(binding.targetDigest), idempotencyKey: textValue(binding.idempotencyKey) },
    attempts: arrayValue(raw.attempts, value => {
      const row = objectValue(value);
      return { id: internalId(row.id), jobId: internalId(row.jobId), generation: integerValue(row.generation,1), physicalAttempt: integerValue(row.physicalAttempt,1),
        phase: enumValue(row.phase,phases), statusCode: row.statusCode == null ? undefined : integerValue(row.statusCode,100),
        resultDigest: optionalText(row.resultDigest), preparedAt: textValue(row.preparedAt), returnedAt: optionalText(row.returnedAt), callToken: textValue(row.callToken) };
    }),
    actions: arrayValue(raw.actions, value => {
      const row = objectValue(value);
      return { id: internalId(row.id), decision: enumValue(row.decision,decisions), actorId: internalId(row.actorId), occurredAt: textValue(row.occurredAt), evidenceReference: textValue(row.evidenceReference) };
    }),
    safeResumeAvailable: booleanValue(raw.safeResumeAvailable)
  };
}
const path = (id: string) => `/notifications/deliveries/${encodeURIComponent(internalId(id))}/http`;
export async function getNotificationHttpDetail(id: string) { return parseNotificationHttpDetail(await requestJson<unknown>(path(id))); }
export async function reconcileNotificationHttp(id: string, payload: { expectedVersion: string; actionKey: string; decision: HttpReconciliationDecision; evidenceReference: string }) {
  return parseNotificationHttpDetail(await requestJson<unknown>(`${path(id)}/reconcile`, { method:'POST', body:JSON.stringify({ ...payload,expectedVersion:versionString(payload.expectedVersion) }) }));
}
