package io.saasforge.esign.domain;

import io.saasforge.event.model.DomainEvent;

import java.time.Instant;
import java.util.Map;

public record EsignFlowExpired(Long tenantId, Long sourceAppId, Long flowId, String flowNo, EsignProvider provider,
                               String bizType, String bizId, String sourceFileCode, Instant expiresAt) implements DomainEvent {
    public static final String EVENT_TYPE = "esign.flow.expired";
    public EsignFlowExpired { EventSupport.validate(tenantId, sourceAppId, flowId, flowNo, provider, bizType, bizId, sourceFileCode, expiresAt); }
    public static EsignFlowExpired from(EsignFlow flow) { EventSupport.requireStatus(flow, EsignFlowStatus.EXPIRED); return new EsignFlowExpired(flow.tenantId(), flow.sourceAppId(), flow.id(), flow.flowNo(), flow.provider(), flow.bizType(), flow.bizId(), flow.sourceFileCode(), flow.expiresAt()); }
    @Override public String eventType() { return EVENT_TYPE; }
    @Override public String aggregateType() { return "esign_flow"; }
    @Override public String aggregateId() { return flowId.toString(); }
    @Override public Map<String, Object> payload() { return EventSupport.payload(tenantId, sourceAppId, flowId, flowNo, provider, bizType, bizId, sourceFileCode, "expiresAt", expiresAt); }
}
