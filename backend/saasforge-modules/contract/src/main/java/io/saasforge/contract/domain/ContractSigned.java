package io.saasforge.contract.domain;

import io.saasforge.event.model.DomainEvent;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record ContractSigned(ContractInstance instance, Long esignFlowId, Instant signedAt) implements DomainEvent {

    public static final String EVENT_TYPE = "contract.signed";

    public ContractSigned {
        Objects.requireNonNull(instance, "instance must not be null");
        Objects.requireNonNull(esignFlowId, "esignFlowId must not be null");
        Objects.requireNonNull(signedAt, "signedAt must not be null");
        if (instance.status() != ContractInstanceStatus.SIGNED) {
            throw new IllegalArgumentException("contract must be signed");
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
        ContractEventSupport.put(payload, "signedFileCode", instance.signedFileCode());
        payload.put("signedAt", signedAt);
        return Map.copyOf(payload);
    }
}
