package io.saasforge.esign.domain;

import io.saasforge.event.model.DomainEvent;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record EsignSignerSigned(
        Long tenantId,
        Long sourceAppId,
        Long flowId,
        String signerKey,
        String bizType,
        String bizId,
        Instant signedAt
) implements DomainEvent {

    public static final String EVENT_TYPE = "esign.signer.signed";

    public EsignSignerSigned {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(flowId, "flowId must not be null");
        Objects.requireNonNull(signedAt, "signedAt must not be null");
        requireText(signerKey, "signerKey must not be blank");
        requireText(bizType, "bizType must not be blank");
        requireText(bizId, "bizId must not be blank");
    }

    public static EsignSignerSigned from(EsignFlow flow, EsignSigner signer) {
        Objects.requireNonNull(flow, "flow must not be null");
        Objects.requireNonNull(signer, "signer must not be null");
        if (signer.status() != EsignSignerStatus.SIGNED) {
            throw new IllegalArgumentException("signer must be signed");
        }
        return new EsignSignerSigned(
                flow.tenantId(),
                flow.sourceAppId(),
                flow.id(),
                signer.signerKey(),
                flow.bizType(),
                flow.bizId(),
                signer.signedAt()
        );
    }

    @Override
    public String eventType() {
        return EVENT_TYPE;
    }

    @Override
    public String aggregateType() {
        return "esign_flow";
    }

    @Override
    public String aggregateId() {
        return flowId.toString();
    }

    @Override
    public Map<String, Object> payload() {
        return Map.of(
                "tenantId", tenantId,
                "sourceAppId", sourceAppId,
                "flowId", flowId,
                "signerKey", signerKey,
                "bizType", bizType,
                "bizId", bizId,
                "signedAt", signedAt
        );
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
