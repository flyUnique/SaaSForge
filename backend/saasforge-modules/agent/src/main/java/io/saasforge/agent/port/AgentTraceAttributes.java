package io.saasforge.agent.port;

import java.util.Objects;

public record AgentTraceAttributes(
        Long appId,
        Long tenantId,
        String traceId,
        String runId,
        String threadId,
        String modelProviderCode,
        String modelProfileCode,
        String capabilityCode,
        String safeCode
) {

    public AgentTraceAttributes {
        Objects.requireNonNull(appId, "appId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        traceId = optional(traceId);
        runId = optional(runId);
        threadId = optional(threadId);
        modelProviderCode = optional(modelProviderCode);
        modelProfileCode = optional(modelProfileCode);
        capabilityCode = optional(capabilityCode);
        safeCode = optional(safeCode);
    }

    public static AgentTraceAttributes runtime(Long appId, Long tenantId, String traceId, Long runId, Long threadId) {
        return new AgentTraceAttributes(
                appId,
                tenantId,
                traceId,
                runId == null ? null : runId.toString(),
                threadId == null ? null : threadId.toString(),
                null,
                null,
                null,
                null
        );
    }

    private static String optional(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
