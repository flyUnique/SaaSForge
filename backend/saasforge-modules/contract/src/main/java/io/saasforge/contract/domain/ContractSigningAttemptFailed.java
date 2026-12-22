package io.saasforge.contract.domain;

import io.saasforge.event.model.DomainEvent;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record ContractSigningAttemptFailed(
        ContractInstance instance,
        Long esignFlowId,
        String lastError,
        Instant failedAt
) implements DomainEvent {

    public static final String EVENT_TYPE = "contract.signing-attempt-failed";

    public ContractSigningAttemptFailed {
        Objects.requireNonNull(instance, "instance must not be null");
        Objects.requireNonNull(esignFlowId, "esignFlowId must not be null");
        Objects.requireNonNull(failedAt, "failedAt must not be null");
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
        ContractEventSupport.put(payload, "lastError", lastError);
        payload.put("failedAt", failedAt);
        return Map.copyOf(payload);
    }
}
