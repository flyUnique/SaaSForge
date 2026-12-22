package io.saasforge.contract.domain;

import io.saasforge.event.model.DomainEvent;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record ContractSignerSignUrlReady(
        ContractInstance instance,
        Long esignFlowId,
        String signerKey,
        String signUrl,
        Instant signUrlExpiresAt
) implements DomainEvent {

    public static final String EVENT_TYPE = "contract.signer-sign-url-ready";

    public ContractSignerSignUrlReady {
        Objects.requireNonNull(instance, "instance must not be null");
        Objects.requireNonNull(esignFlowId, "esignFlowId must not be null");
        requireText(signerKey, "signerKey");
        requireText(signUrl, "signUrl");
        Objects.requireNonNull(signUrlExpiresAt, "signUrlExpiresAt must not be null");
    }

    @Override
    public String eventType() {
        return EVENT_TYPE;
    }

    @Override
    public String aggregateType() {
        return "contract_instance";
    }

    @Override
    public String aggregateId() {
        return instance.id().toString();
    }

    @Override
    public Map<String, Object> payload() {
        Map<String, Object> payload = ContractEventSupport.payload(instance);
        payload.put("esignFlowId", esignFlowId);
        payload.put("signerKey", signerKey);
        payload.put("signUrl", signUrl);
        payload.put("signUrlExpiresAt", signUrlExpiresAt);
        return Map.copyOf(payload);
    }

    private static void requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
    }
}
