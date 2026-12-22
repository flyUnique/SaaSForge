package io.saasforge.esign.domain;

import io.saasforge.event.model.DomainEvent;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

public record EsignFlowFailed(
        Long tenantId,
        Long sourceAppId,
        Long flowId,
        String flowNo,
        EsignProvider provider,
        String bizType,
        String bizId,
        String sourceFileCode,
        String lastError,
        Instant failedAt
) implements DomainEvent {

    public static final String EVENT_TYPE = "esign.flow.failed";

    public EsignFlowFailed {
        EventSupport.validate(
                tenantId, sourceAppId, flowId, flowNo, provider, bizType, bizId, sourceFileCode, failedAt
        );
    }

    public static EsignFlowFailed from(EsignFlow flow) {
        EventSupport.requireStatus(flow, EsignFlowStatus.FAILED);
        return new EsignFlowFailed(
                flow.tenantId(), flow.sourceAppId(), flow.id(), flow.flowNo(), flow.provider(),
                flow.bizType(), flow.bizId(), flow.sourceFileCode(), flow.lastError(), flow.updatedAt()
        );
    }

    @Override public String eventType() { return EVENT_TYPE; }
    @Override public String aggregateType() { return "esign_flow"; }
    @Override public String aggregateId() { return flowId.toString(); }
    @Override public Map<String, Object> payload() {
        Map<String, Object> payload = new LinkedHashMap<>(EventSupport.payload(
                tenantId, sourceAppId, flowId, flowNo, provider, bizType, bizId, sourceFileCode,
                "failedAt", failedAt
        ));
        if (lastError != null && !lastError.isBlank()) payload.put("lastError", lastError);
        return Map.copyOf(payload);
    }
}
