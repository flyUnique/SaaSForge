package io.saasforge.esign.domain;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record EsignCallbackRecord(
        Long id,
        Long tenantId,
        EsignProvider provider,
        String providerEventId,
        String eventType,
        String providerFlowId,
        Long flowId,
        String payloadDigest,
        Map<String, Object> payloadSnapshot,
        EsignCallbackProcessedResult processedResult,
        Instant receivedAt,
        Instant processedAt,
        String lastError,
        Long versionNo,
        Instant createdAt,
        Instant updatedAt
) {

    public EsignCallbackRecord {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(provider, "provider must not be null");
        Objects.requireNonNull(processedResult, "processedResult must not be null");
        Objects.requireNonNull(receivedAt, "receivedAt must not be null");
        Objects.requireNonNull(versionNo, "versionNo must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        requireText(providerEventId, "providerEventId must not be blank");
        requireText(eventType, "eventType must not be blank");
        requireText(payloadDigest, "payloadDigest must not be blank");
        payloadSnapshot = JsonSnapshot.freezeMap(payloadSnapshot, "payloadSnapshot must not be null");
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
    }

    public static EsignCallbackRecord succeeded(
            Long id,
            Long tenantId,
            EsignProvider provider,
            String providerEventId,
            String eventType,
            String providerFlowId,
            Long flowId,
            String payloadDigest,
            Map<String, Object> payloadSnapshot,
            Instant now
    ) {
        Objects.requireNonNull(now, "now must not be null");
        return new EsignCallbackRecord(
                id, tenantId, provider, providerEventId, eventType, providerFlowId, flowId, payloadDigest,
                payloadSnapshot, EsignCallbackProcessedResult.SUCCEEDED, now, now, null, 0L, now, now
        );
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
