package io.saasforge.agent.adapter.asynctask;

import io.saasforge.agent.core.run.AgentRunJobConstants;
import io.saasforge.agent.core.support.AgentContracts;

import java.util.LinkedHashMap;
import io.saasforge.common.json.LongValueContract;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class AgentRunAsyncJobSubmission {

    public static final String JOB_TYPE = AgentRunJobConstants.JOB_TYPE;
    public static final String BIZ_TYPE = AgentRunJobConstants.BIZ_TYPE;
    public static final String RUN_ID_FIELD = "runId";
    public static final String METADATA_FIELD = "metadata";

    private AgentRunAsyncJobSubmission() {
    }

    public static Map<String, Object> payloadFor(Long runId) {
        return payloadFor(runId, Map.of());
    }

    public static Map<String, Object> payloadFor(Long runId, Map<String, Object> metadata) {
        Map<String, Object> copiedMetadata = copyMetadata(metadata);
        if (copiedMetadata.isEmpty()) {
            return Map.of(RUN_ID_FIELD, AgentContracts.requirePositiveId(runId, RUN_ID_FIELD).toString());
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put(RUN_ID_FIELD, AgentContracts.requirePositiveId(runId, RUN_ID_FIELD).toString());
        payload.put(METADATA_FIELD, copiedMetadata);
        return Map.copyOf(payload);
    }

    public static Long parseOnlyRunId(Map<String, Object> payload) {
        Map<String, Object> requiredPayload = Objects.requireNonNull(payload, "payload must not be null");
        if (!requiredPayload.keySet().equals(Set.of(RUN_ID_FIELD))) {
            throw new IllegalArgumentException("payload must contain only runId");
        }
        return parseRunId(requiredPayload);
    }

    public static Long parseRunId(Map<String, Object> payload) {
        Map<String, Object> requiredPayload = Objects.requireNonNull(payload, "payload must not be null");
        if (!Set.of(RUN_ID_FIELD, METADATA_FIELD).containsAll(requiredPayload.keySet())) {
            throw new IllegalArgumentException("payload contains unsupported fields");
        }
        return LongValueContract.positiveString(requiredPayload.get(RUN_ID_FIELD), "runId");
    }

    public static Map<String, Object> metadata(Map<String, Object> payload) {
        Map<String, Object> requiredPayload = Objects.requireNonNull(payload, "payload must not be null");
        Object metadata = requiredPayload.get(METADATA_FIELD);
        if (metadata == null) {
            return Map.of();
        }
        if (!(metadata instanceof Map<?, ?> raw)) {
            throw new IllegalArgumentException("payload metadata must be an object");
        }
        Map<String, Object> copied = new LinkedHashMap<>();
        raw.forEach((key, value) -> {
            if (!(key instanceof String text) || text.isBlank()) {
                throw new IllegalArgumentException("payload metadata keys must be non-blank text");
            }
            copied.put(text, Objects.requireNonNull(value, "payload metadata value must not be null"));
        });
        return Map.copyOf(copied);
    }

    public static String idempotencyKeyFor(Long runId) {
        return "agent-run:" + AgentContracts.requirePositiveId(runId, "runId");
    }

    private static Map<String, Object> copyMetadata(Map<String, Object> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> copied = new LinkedHashMap<>();
        metadata.forEach((key, value) -> {
            copied.put(
                    AgentContracts.requireNonBlank(key, "metadata key"),
                    Objects.requireNonNull(value, "metadata value must not be null")
            );
        });
        return Map.copyOf(copied);
    }
}
