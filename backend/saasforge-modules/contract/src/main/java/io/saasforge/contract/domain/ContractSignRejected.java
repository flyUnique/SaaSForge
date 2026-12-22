package io.saasforge.contract.domain;

import io.saasforge.event.model.DomainEvent;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record ContractSignRejected(
        ContractInstance instance,
        Long esignFlowId,
        String rejectedSignerKey,
        String rejectReason,
        Instant rejectedAt
) implements DomainEvent {

    public static final String EVENT_TYPE = "contract.sign-rejected";

    public ContractSignRejected {
        Objects.requireNonNull(instance, "instance must not be null");
        Objects.requireNonNull(esignFlowId, "esignFlowId must not be null");
        Objects.requireNonNull(rejectedAt, "rejectedAt must not be null");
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
        ContractEventSupport.put(payload, "rejectedSignerKey", rejectedSignerKey);
        ContractEventSupport.put(payload, "rejectReason", rejectReason);
        payload.put("rejectedAt", rejectedAt);
        return Map.copyOf(payload);
    }
}
