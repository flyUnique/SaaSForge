package io.saasforge.esign.domain;

import io.saasforge.event.model.DomainEvent;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

public record EsignFlowRejected(
        Long tenantId,
        Long sourceAppId,
        Long flowId,
        String flowNo,
        EsignProvider provider,
        String bizType,
        String bizId,
        String sourceFileCode,
        Instant rejectedAt,
        String rejectedSignerKey,
        String rejectReason
) implements DomainEvent {
    public static final String EVENT_TYPE = "esign.flow.rejected";

    public EsignFlowRejected {
        EventSupport.validate(
                tenantId, sourceAppId, flowId, flowNo, provider, bizType, bizId, sourceFileCode, rejectedAt);
    }

    public static EsignFlowRejected from(EsignFlow flow) {
        return from(flow, null, null);
    }

    public static EsignFlowRejected from(EsignFlow flow, String rejectedSignerKey, String rejectReason) {
        EventSupport.requireStatus(flow, EsignFlowStatus.REJECTED);
        return new EsignFlowRejected(
                flow.tenantId(),
                flow.sourceAppId(),
                flow.id(),
                flow.flowNo(),
                flow.provider(),
                flow.bizType(),
                flow.bizId(),
                flow.sourceFileCode(),
                flow.rejectedAt(),
                rejectedSignerKey,
                rejectReason
        );
    }

    @Override public String eventType() { return EVENT_TYPE; }
    @Override public String aggregateType() { return "esign_flow"; }
    @Override public String aggregateId() { return flowId.toString(); }

    @Override public Map<String, Object> payload() {
        Map<String, Object> payload = new LinkedHashMap<>(EventSupport.payload(
                tenantId, sourceAppId, flowId, flowNo, provider, bizType, bizId, sourceFileCode, "rejectedAt", rejectedAt
        ));
        putIfPresent(payload, "rejectedSignerKey", rejectedSignerKey);
        putIfPresent(payload, "rejectReason", rejectReason);
        return Map.copyOf(payload);
    }

    private static void putIfPresent(Map<String, Object> payload, String key, String value) {
        if (value != null && !value.isBlank()) {
            payload.put(key, value);
        }
    }
}
