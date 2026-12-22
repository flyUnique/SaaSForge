package io.saasforge.esign.domain;

import io.saasforge.event.model.DomainEvent;

import java.time.Instant;
import java.util.Map;

public record EsignFlowCancelled(Long tenantId, Long sourceAppId, Long flowId, String flowNo, EsignProvider provider,
                                 String bizType, String bizId, String sourceFileCode, Instant cancelledAt) implements DomainEvent {
    public static final String EVENT_TYPE = "esign.flow.cancelled";
    public EsignFlowCancelled { EventSupport.validate(tenantId, sourceAppId, flowId, flowNo, provider, bizType, bizId, sourceFileCode, cancelledAt); }
    public static EsignFlowCancelled from(EsignFlow flow) { EventSupport.requireStatus(flow, EsignFlowStatus.CANCELLED); return new EsignFlowCancelled(flow.tenantId(), flow.sourceAppId(), flow.id(), flow.flowNo(), flow.provider(), flow.bizType(), flow.bizId(), flow.sourceFileCode(), flow.cancelledAt()); }
    @Override public String eventType() { return EVENT_TYPE; }
    @Override public String aggregateType() { return "esign_flow"; }
    @Override public String aggregateId() { return flowId.toString(); }
    @Override public Map<String, Object> payload() { return EventSupport.payload(tenantId, sourceAppId, flowId, flowNo, provider, bizType, bizId, sourceFileCode, "cancelledAt", cancelledAt); }
}
