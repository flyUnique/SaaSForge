package io.saasforge.esign.domain;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

final class EventSupport {
    private EventSupport() { }
    static void validate(Long tenantId, Long sourceAppId, Long flowId, String flowNo, EsignProvider provider, String bizType, String bizId, String sourceFileCode, Instant occurredAt) {
        Objects.requireNonNull(tenantId, "tenantId must not be null"); Objects.requireNonNull(sourceAppId, "sourceAppId must not be null"); Objects.requireNonNull(flowId, "flowId must not be null"); Objects.requireNonNull(provider, "provider must not be null"); Objects.requireNonNull(occurredAt, "occurredAt must not be null");
        requireText(flowNo, "flowNo must not be blank"); requireText(bizType, "bizType must not be blank"); requireText(bizId, "bizId must not be blank"); requireText(sourceFileCode, "sourceFileCode must not be blank");
    }
    static void requireStatus(EsignFlow flow, EsignFlowStatus status) { Objects.requireNonNull(flow, "flow must not be null"); if (flow.status() != status) throw new IllegalArgumentException("flow must be " + status); }
    static Map<String, Object> payload(Long tenantId, Long sourceAppId, Long flowId, String flowNo, EsignProvider provider, String bizType, String bizId, String sourceFileCode, String timestampName, Instant timestamp) { return Map.of("tenantId", tenantId, "sourceAppId", sourceAppId, "flowId", flowId, "flowNo", flowNo, "provider", provider, "bizType", bizType, "bizId", bizId, "sourceFileCode", sourceFileCode, timestampName, timestamp); }
    private static void requireText(String value, String message) { if (value == null || value.isBlank()) throw new IllegalArgumentException(message); }
}
