package io.saasforge.app.agent.schedule;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.Objects;

public record AgentScheduleBinding(
        Long id,
        AgentRuntimeScope scope,
        Long scheduleId,
        Long definitionId,
        String aliasName,
        AgentStoredPayload storedInput,
        JsonNode safeSummary,
        AgentRunIdentitySnapshot identitySnapshot,
        PrincipalType createdByType,
        Long createdById,
        PrincipalType updatedByType,
        Long updatedById,
        Instant createdAt,
        Instant updatedAt,
        long versionNo
) {
    public AgentScheduleBinding {
        requirePositive(id, "id");
        Objects.requireNonNull(scope, "scope must not be null");
        requirePositive(scheduleId, "scheduleId");
        requirePositive(definitionId, "definitionId");
        aliasName = requireText(aliasName, "aliasName");
        Objects.requireNonNull(storedInput, "storedInput must not be null");
        if (safeSummary == null || !safeSummary.isObject()) {
            throw new IllegalArgumentException("safeSummary must be a JSON object");
        }
        safeSummary = safeSummary.deepCopy();
        identitySnapshot = Objects.requireNonNull(identitySnapshot, "identitySnapshot must not be null");
        identitySnapshot.validateScope(scope);
        Objects.requireNonNull(createdByType, "createdByType must not be null");
        Objects.requireNonNull(updatedByType, "updatedByType must not be null");
        requireActor(createdByType, createdById, "createdById");
        requireActor(updatedByType, updatedById, "updatedById");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        if (versionNo < 0L) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
    }

    @Override
    public JsonNode safeSummary() {
        return safeSummary.deepCopy();
    }

    private static Long requirePositive(Long value, String field) {
        if (value == null || value <= 0L) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    private static String requireText(String value, String field) {
        String text = Objects.requireNonNull(value, field + " must not be null").trim();
        if (text.isEmpty()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return text;
    }

    private static void requireActor(PrincipalType type, Long id, String field) {
        if (type != PrincipalType.SYSTEM) {
            requirePositive(id, field);
        }
    }
}
