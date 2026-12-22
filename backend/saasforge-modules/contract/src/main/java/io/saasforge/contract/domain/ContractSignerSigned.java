package io.saasforge.contract.domain;

import io.saasforge.event.model.DomainEvent;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record ContractSignerSigned(
        ContractInstance instance,
        Long esignFlowId,
        String signerKey,
        Instant signedAt
) implements DomainEvent {

    public static final String EVENT_TYPE = "contract.signer-signed";

    public ContractSignerSigned {
        Objects.requireNonNull(instance, "instance must not be null");
        Objects.requireNonNull(esignFlowId, "esignFlowId must not be null");
        Objects.requireNonNull(signedAt, "signedAt must not be null");
        if (signerKey == null || signerKey.isBlank()) {
            throw new IllegalArgumentException("signerKey must not be blank");
        }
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
        payload.put("signedAt", signedAt);
        return Map.copyOf(payload);
    }
}
