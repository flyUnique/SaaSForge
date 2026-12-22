package io.saasforge.esign.domain;

import io.saasforge.event.model.DomainEvent;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record EsignSignerSignUrlReady(
        Long tenantId,
        Long sourceAppId,
        Long flowId,
        String signerKey,
        String bizType,
        String bizId,
        String signUrl,
        Instant signUrlExpiresAt
) implements DomainEvent {

    public static final String EVENT_TYPE = "esign.signer.sign-url-ready";

    public EsignSignerSignUrlReady {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(flowId, "flowId must not be null");
        Objects.requireNonNull(signUrlExpiresAt, "signUrlExpiresAt must not be null");
        requireText(signerKey, "signerKey must not be blank");
        requireText(bizType, "bizType must not be blank");
        requireText(bizId, "bizId must not be blank");
        requireText(signUrl, "signUrl must not be blank");
    }

    public static EsignSignerSignUrlReady from(EsignFlow flow, EsignSigner signer) {
        Objects.requireNonNull(flow, "flow must not be null");
        Objects.requireNonNull(signer, "signer must not be null");
        if (signer.status() != EsignSignerStatus.SIGN_URL_READY) {
            throw new IllegalArgumentException("signer sign URL must be ready");
        }
        return new EsignSignerSignUrlReady(
                flow.tenantId(),
                flow.sourceAppId(),
                flow.id(),
                signer.signerKey(),
                flow.bizType(),
                flow.bizId(),
                signer.signUrl(),
                signer.signUrlExpiresAt()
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
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tenantId", tenantId);
        payload.put("sourceAppId", sourceAppId);
        payload.put("flowId", flowId);
        payload.put("signerKey", signerKey);
        payload.put("bizType", bizType);
        payload.put("bizId", bizId);
        payload.put("signUrl", signUrl);
        payload.put("signUrlExpiresAt", signUrlExpiresAt);
        return Map.copyOf(payload);
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
