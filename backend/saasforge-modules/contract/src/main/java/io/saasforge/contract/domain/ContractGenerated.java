package io.saasforge.contract.domain;

import io.saasforge.event.model.DomainEvent;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record ContractGenerated(ContractInstance instance, Instant generatedAt) implements DomainEvent {

    public static final String EVENT_TYPE = "contract.generated";

    public ContractGenerated {
        Objects.requireNonNull(instance, "instance must not be null");
        Objects.requireNonNull(generatedAt, "generatedAt must not be null");
        if (instance.status() != ContractInstanceStatus.GENERATED) {
            throw new IllegalArgumentException("contract must be generated");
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
        payload.put("generatedFileCode", instance.generatedFileCode());
        payload.put("generatedAt", generatedAt);
        return Map.copyOf(payload);
    }
}
