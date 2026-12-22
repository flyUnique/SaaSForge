package io.saasforge.esign.port;

import io.saasforge.esign.domain.EsignCallbackEventType;
import io.saasforge.esign.domain.EsignSignerStatus;
import io.saasforge.esign.domain.JsonSnapshot;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record EsignProviderCallback(
        String providerEventId,
        EsignCallbackEventType eventType,
        String providerFlowId,
        String providerSignerId,
        String signerKey,
        EsignSignerStatus signerStatus,
        Map<String, Object> payloadSnapshot,
        String payloadDigest,
        Instant occurredAt
) {

    public EsignProviderCallback {
        requireText(providerEventId, "providerEventId must not be blank");
        Objects.requireNonNull(eventType, "eventType must not be null");
        requireText(providerFlowId, "providerFlowId must not be blank");
        requireText(payloadDigest, "payloadDigest must not be blank");
        Objects.requireNonNull(occurredAt, "occurredAt must not be null");
        payloadSnapshot = JsonSnapshot.freezeMap(payloadSnapshot, "payloadSnapshot must not be null");
    }

    @Override
    public String toString() {
        return "EsignProviderCallback[providerEventId=" + providerEventId
                + ", eventType=" + eventType
                + ", providerFlowId=" + providerFlowId
                + ", providerSignerId=<redacted>, signerKey=" + signerKey + ", signerStatus=" + signerStatus
                + ", payloadSnapshot=<redacted>, payloadDigest=" + payloadDigest
                + ", occurredAt=" + occurredAt + "]";
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
