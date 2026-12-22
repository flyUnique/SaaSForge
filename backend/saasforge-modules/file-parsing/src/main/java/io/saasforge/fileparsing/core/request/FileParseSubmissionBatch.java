package io.saasforge.fileparsing.core.request;

import java.time.Instant;
import java.util.Locale;
import java.util.Objects;

public record FileParseSubmissionBatch(
        Long id,
        Long tenantId,
        Long sourceAppId,
        String profileCode,
        String bizType,
        String bizId,
        String idempotencyKey,
        String requestDigest,
        FileParseSubmissionBatchStatus status,
        int expectedItemCount,
        int acceptedItemCount,
        int failedItemCount,
        String requestedByType,
        Long requestedById,
        Instant createdAt,
        Instant updatedAt,
        long versionNo
) {
    public FileParseSubmissionBatch {
        id = requireId(id, "id");
        tenantId = requireId(tenantId, "tenantId");
        sourceAppId = requireId(sourceAppId, "sourceAppId");
        profileCode = requireText(profileCode, "profileCode");
        bizType = requireText(bizType, "bizType");
        bizId = requireText(bizId, "bizId");
        idempotencyKey = requireText(idempotencyKey, "idempotencyKey");
        requestDigest = requireDigest(requestDigest);
        status = Objects.requireNonNull(status, "status must not be null");
        requestedByType = requireText(requestedByType, "requestedByType");
        requestedById = requireId(requestedById, "requestedById");
        createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        if (expectedItemCount < 1 || acceptedItemCount < 0 || failedItemCount < 0
                || acceptedItemCount + failedItemCount > expectedItemCount || versionNo < 0) {
            throw new IllegalArgumentException("submission batch counts and version must be valid");
        }
    }

    public FileParseSubmissionBatch withState(
            FileParseSubmissionBatchStatus nextStatus,
            int acceptedCount,
            int failedCount,
            Instant now
    ) {
        return new FileParseSubmissionBatch(
                id, tenantId, sourceAppId, profileCode, bizType, bizId, idempotencyKey, requestDigest,
                nextStatus, expectedItemCount, acceptedCount, failedCount, requestedByType, requestedById,
                createdAt, now, versionNo + 1
        );
    }

    private static Long requireId(Long value, String name) {
        if (value == null || value < 1) throw new IllegalArgumentException(name + " must be positive");
        return value;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " must not be blank");
        return value.trim();
    }

    private static String requireDigest(String value) {
        String digest = requireText(value, "requestDigest").toLowerCase(Locale.ROOT);
        if (!digest.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("requestDigest must be SHA-256");
        return digest;
    }
}
