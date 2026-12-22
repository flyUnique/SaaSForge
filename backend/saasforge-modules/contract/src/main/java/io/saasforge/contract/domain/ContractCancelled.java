package io.saasforge.contract.domain;

import io.saasforge.event.model.DomainEvent;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record ContractCancelled(ContractInstance instance, Long esignFlowId, Instant cancelledAt) implements DomainEvent {

    public static final String EVENT_TYPE = "contract.cancelled";

    public ContractCancelled {
        Objects.requireNonNull(instance, "instance must not be null");
        Objects.requireNonNull(cancelledAt, "cancelledAt must not be null");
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
        ContractEventSupport.put(payload, "esignFlowId", esignFlowId);
        payload.put("cancelledAt", cancelledAt);
        return Map.copyOf(payload);
    }
}
