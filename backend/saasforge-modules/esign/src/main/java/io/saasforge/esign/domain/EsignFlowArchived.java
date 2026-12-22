package io.saasforge.esign.domain;

import io.saasforge.event.model.DomainEvent;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record EsignFlowArchived(
        Long tenantId,
        Long sourceAppId,
        Long flowId,
        String flowNo,
        EsignProvider provider,
        String bizType,
        String bizId,
        String sourceFileCode,
        String signedFileCode,
        Instant completedAt,
        Instant archivedAt
) implements DomainEvent {

    public static final String EVENT_TYPE = "esign.flow.archived";

    public EsignFlowArchived {
        requireIds(tenantId, sourceAppId, flowId);
        Objects.requireNonNull(provider, "provider must not be null");
        Objects.requireNonNull(completedAt, "completedAt must not be null");
        Objects.requireNonNull(archivedAt, "archivedAt must not be null");
        requireText(flowNo, "flowNo must not be blank");
        requireText(bizType, "bizType must not be blank");
        requireText(bizId, "bizId must not be blank");
        requireText(sourceFileCode, "sourceFileCode must not be blank");
        requireText(signedFileCode, "signedFileCode must not be blank");
    }

    public static EsignFlowArchived from(EsignFlow flow) {
        Objects.requireNonNull(flow, "flow must not be null");
        if (flow.status() != EsignFlowStatus.COMPLETED) {
            throw new IllegalArgumentException("flow must be completed");
        }
        return new EsignFlowArchived(flow.tenantId(), flow.sourceAppId(), flow.id(), flow.flowNo(), flow.provider(),
                flow.bizType(), flow.bizId(), flow.sourceFileCode(), flow.signedFileCode(), flow.completedAt(), flow.archivedAt());
    }

    @Override public String eventType() { return EVENT_TYPE; }
    @Override public String aggregateType() { return "esign_flow"; }
    @Override public String aggregateId() { return flowId.toString(); }
    @Override public Map<String, Object> payload() {
        return Map.ofEntries(
                Map.entry("tenantId", tenantId),
                Map.entry("sourceAppId", sourceAppId),
                Map.entry("flowId", flowId),
                Map.entry("flowNo", flowNo),
                Map.entry("provider", provider),
                Map.entry("bizType", bizType),
                Map.entry("bizId", bizId),
                Map.entry("sourceFileCode", sourceFileCode),
                Map.entry("signedFileCode", signedFileCode),
                Map.entry("completedAt", completedAt),
                Map.entry("archivedAt", archivedAt)
        );
    }

    private static void requireIds(Long tenantId, Long sourceAppId, Long flowId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(flowId, "flowId must not be null");
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
