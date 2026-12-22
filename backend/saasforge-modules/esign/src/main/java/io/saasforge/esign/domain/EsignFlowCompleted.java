package io.saasforge.esign.domain;

import io.saasforge.event.model.DomainEvent;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record EsignFlowCompleted(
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

    public static final String EVENT_TYPE = "esign.flow.completed";

    public EsignFlowCompleted {
        requireIds(tenantId, sourceAppId, flowId);
        Objects.requireNonNull(provider, "provider must not be null");
        Objects.requireNonNull(completedAt, "completedAt must not be null");
        requireText(flowNo, "flowNo must not be blank");
        requireText(bizType, "bizType must not be blank");
        requireText(bizId, "bizId must not be blank");
        requireText(sourceFileCode, "sourceFileCode must not be blank");
        signedFileCode = optionalText(signedFileCode);
    }

    public static EsignFlowCompleted from(EsignFlow flow) {
        Objects.requireNonNull(flow, "flow must not be null");
        if (flow.status() != EsignFlowStatus.COMPLETED_PENDING_ARCHIVE
                && flow.status() != EsignFlowStatus.COMPLETED) {
            throw new IllegalArgumentException("flow must be completed or pending archive");
        }
        return new EsignFlowCompleted(
                flow.tenantId(),
                flow.sourceAppId(),
                flow.id(),
                flow.flowNo(),
                flow.provider(),
                flow.bizType(),
                flow.bizId(),
                flow.sourceFileCode(),
                flow.signedFileCode(),
                flow.completedAt(),
                flow.archivedAt()
        );
    }

    @Override
    public String eventType() {
        return EVENT_TYPE;
    }

    @Override
    public String aggregateType() {
        return "esign_flow";
    }

    @Override
    public String aggregateId() {
        return flowId.toString();
    }

    @Override
    public Map<String, Object> payload() {
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("tenantId", tenantId);
        payload.put("sourceAppId", sourceAppId);
        payload.put("flowId", flowId);
        payload.put("flowNo", flowNo);
        payload.put("provider", provider);
        payload.put("bizType", bizType);
        payload.put("bizId", bizId);
        payload.put("sourceFileCode", sourceFileCode);
        put(payload, "signedFileCode", signedFileCode);
        payload.put("completedAt", completedAt);
        put(payload, "archivedAt", archivedAt);
        return Map.copyOf(payload);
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

    private static String optionalText(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static void put(Map<String, Object> payload, String key, Object value) {
        if (value != null) {
            payload.put(key, value);
        }
    }
}
