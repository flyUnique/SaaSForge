package io.saasforge.notification.domain.http;

import java.time.Instant;
import java.util.Objects;

/** Accepted target/content identity and immutable deadline for the current execution generation. */
public record NotificationHttpDelivery(Long id, Long sourceAppId, Long tenantId, Long requestId, Long deliveryId,
        Long accountId, long accountVersion, Long profileId, long profileVersion, String callbackPath,
        String origin, String basePath, String finalPath, String targetDigest, String bodyDigest, String idempotencyKey,
        boolean secret, int generation, Long activeJobId, Instant generationAcceptedAt, Instant generationDeadline,
        long versionNo) {
    public NotificationHttpDelivery {
        for (Long value : new Long[]{id,sourceAppId,tenantId,requestId,deliveryId,accountId,profileId}) {
            if (value == null || value <= 0) throw new IllegalArgumentException("HTTP_BINDING_SCOPE_REQUIRED");
        }
        if (generation < 1 || versionNo < 0 || accountVersion < 0 || profileVersion < 0
                || activeJobId != null && activeJobId <= 0) throw new IllegalArgumentException("HTTP_BINDING_IDENTITY_INVALID");
        Objects.requireNonNull(generationAcceptedAt);
        if (generationDeadline == null || !generationDeadline.isAfter(generationAcceptedAt)) throw new IllegalArgumentException("HTTP_BINDING_DEADLINE_INVALID");
        for (String digest : new String[]{targetDigest,bodyDigest}) {
            if (digest == null || !digest.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("HTTP_BINDING_DIGEST_INVALID");
        }
        if (!("notification:" + deliveryId).equals(idempotencyKey)) throw new IllegalArgumentException("HTTP_BINDING_KEY_INVALID");
        Objects.requireNonNull(callbackPath);
        Objects.requireNonNull(origin);
        Objects.requireNonNull(basePath);
        Objects.requireNonNull(finalPath);
    }

    public NotificationHttpDelivery bindJob(Long jobId) {
        if (activeJobId != null && !activeJobId.equals(jobId)) throw new IllegalStateException("HTTP_GENERATION_ALREADY_BOUND");
        return new NotificationHttpDelivery(id,sourceAppId,tenantId,requestId,deliveryId,accountId,accountVersion,
                profileId,profileVersion,callbackPath,origin,basePath,finalPath,targetDigest,bodyDigest,idempotencyKey,
                secret,generation,jobId,generationAcceptedAt,generationDeadline,versionNo + 1);
    }

    public NotificationHttpDelivery nextGeneration(Instant now, Instant deadline) {
        if (secret) throw new IllegalStateException("HTTP_SECRET_RESUME_FORBIDDEN");
        return new NotificationHttpDelivery(id,sourceAppId,tenantId,requestId,deliveryId,accountId,accountVersion,
                profileId,profileVersion,callbackPath,origin,basePath,finalPath,targetDigest,bodyDigest,idempotencyKey,
                false,generation + 1,null,now,deadline,versionNo + 1);
    }
}
