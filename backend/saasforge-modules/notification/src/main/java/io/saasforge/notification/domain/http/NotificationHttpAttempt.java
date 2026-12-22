package io.saasforge.notification.domain.http;

import java.time.Instant;
import java.util.Objects;

/** Technical physical-send fact; the executor is SYSTEM with no invented actor ID. */
public record NotificationHttpAttempt(Long id, Long sourceAppId, Long tenantId, Long bindingId, int generation,
        Long jobId, int physicalAttempt, String callToken, long deliveryVersion, Instant deadline, NotificationHttpPhase phase,
        Integer statusCode, String resultDigest, Instant preparedAt, Instant dispatchedAt, Instant returnedAt,
        Instant publishedAt, Instant updatedAt) {
    public NotificationHttpAttempt {
        for (Long value : new Long[]{id, sourceAppId, tenantId, bindingId, jobId}) {
            if (value == null || value <= 0) throw new IllegalArgumentException("HTTP_ATTEMPT_ID_REQUIRED");
        }
        if (generation < 1 || physicalAttempt < 1 || callToken == null || callToken.isBlank()) {
            throw new IllegalArgumentException("HTTP_ATTEMPT_IDENTITY_REQUIRED");
        }
        Objects.requireNonNull(deadline);
        Objects.requireNonNull(phase);
        Objects.requireNonNull(preparedAt);
        Objects.requireNonNull(updatedAt);
        if (statusCode != null && (statusCode < 100 || statusCode > 599)) throw new IllegalArgumentException("HTTP_STATUS_INVALID");
    }

    public static NotificationHttpAttempt prepare(Long id, Long appId, Long tenantId, Long bindingId, int generation,
            Long jobId, int physicalAttempt, String token, Instant deadline, Instant now) {
        return prepare(id,appId,tenantId,bindingId,generation,jobId,physicalAttempt,token,0L,deadline,now);
    }

    public static NotificationHttpAttempt prepare(Long id, Long appId, Long tenantId, Long bindingId, int generation,
            Long jobId, int physicalAttempt, String token, long deliveryVersion, Instant deadline, Instant now) {
        return new NotificationHttpAttempt(id, appId, tenantId, bindingId, generation, jobId, physicalAttempt, token, deliveryVersion,
                io.saasforge.common.persistence.DatabaseTimestampPrecision.microseconds(deadline), NotificationHttpPhase.PREPARED, null, null, now, null, null, null, now);
    }

    public NotificationHttpAttempt dispatched(Instant now) {
        if (phase != NotificationHttpPhase.PREPARED || !now.isBefore(deadline)) throw new IllegalStateException("HTTP_DISPATCH_FENCED");
        return copy(NotificationHttpPhase.DISPATCHED, null, now, null, null, now);
    }

    public NotificationHttpAttempt returned(int status, Instant now) {
        // Late returns may add facts to the original token, never authorize another send.
        if (phase != NotificationHttpPhase.DISPATCHED && phase != NotificationHttpPhase.UNKNOWN) throw new IllegalStateException("HTTP_RETURN_FENCED");
        return copy(NotificationHttpPhase.RETURNED, status, dispatchedAt, now, null, now);
    }

    public NotificationHttpAttempt returnedAfterStop(int status,Instant now) {
        if (phase!=NotificationHttpPhase.DISPATCHED && phase!=NotificationHttpPhase.UNKNOWN) throw new IllegalStateException("HTTP_RETURN_FENCED");
        return copy(NotificationHttpPhase.UNKNOWN,status,dispatchedAt,now,null,now);
    }

    public NotificationHttpAttempt published(Instant now) {
        if (phase != NotificationHttpPhase.RETURNED) throw new IllegalStateException("HTTP_PUBLICATION_FENCED");
        return copy(NotificationHttpPhase.PUBLISHED, statusCode, dispatchedAt, returnedAt, now, now);
    }

    public NotificationHttpAttempt terminated(Instant now) {
        if (phase == NotificationHttpPhase.PREPARED) return copy(NotificationHttpPhase.NOT_SENT, null, null, null, null, now);
        if (phase == NotificationHttpPhase.DISPATCHED) return copy(NotificationHttpPhase.UNKNOWN, null, dispatchedAt, null, null, now);
        return this;
    }

    private NotificationHttpAttempt copy(NotificationHttpPhase next, Integer status, Instant dispatched, Instant returned,
            Instant published, Instant now) {
        String digest = status == null ? null : io.saasforge.common.crypto.Sha256Digests.framed("HTTP:" + status);
        return new NotificationHttpAttempt(id, sourceAppId, tenantId, bindingId, generation, jobId, physicalAttempt,
                callToken, deliveryVersion, deadline, next, status, digest, preparedAt, dispatched, returned, published, now);
    }
}
