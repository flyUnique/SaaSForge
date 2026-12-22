package io.saasforge.fileparsing.core.flow;

import tools.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import com.fasterxml.jackson.annotation.JsonInclude;

public record FileParseUnitSnapshot(
        Long unitId, FileParseExecutionScope scope, FileParseUnitPlan plan,
        State state, long generation, int attempt, Instant leaseUntil,
        JsonNode result, String resultDigest, List<Long> createdArtifactIds,
        String errorCode, boolean retryable, Integer parentAttempt,
        @JsonInclude(JsonInclude.Include.NON_NULL) FileParseUnitFailure contentFailure,
        @JsonInclude(JsonInclude.Include.NON_NULL) Instant nextRunAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) FileParseUnitFlowSupervision flowSupervision
) {
    public enum State { PENDING, RUNNING, SUCCEEDED, FAILED, CANCELLED, WAITING_RESOURCE, WAITING_NODES }

    public FileParseUnitSnapshot(Long unitId, FileParseExecutionScope scope, FileParseUnitPlan plan,
            State state, long generation, int attempt, Instant leaseUntil, JsonNode result,
            String resultDigest, List<Long> createdArtifactIds, String errorCode, boolean retryable,
            Integer parentAttempt, FileParseUnitFailure contentFailure, Instant nextRunAt) {
        this(unitId, scope, plan, state, generation, attempt, leaseUntil, result, resultDigest,
                createdArtifactIds, errorCode, retryable, parentAttempt, contentFailure, nextRunAt, null);
    }

    public FileParseUnitSnapshot(Long unitId, FileParseExecutionScope scope, FileParseUnitPlan plan,
            State state, long generation, int attempt, Instant leaseUntil, JsonNode result,
            String resultDigest, List<Long> createdArtifactIds, String errorCode, boolean retryable) {
        this(unitId, scope, plan, state, generation, attempt, leaseUntil, result, resultDigest,
                createdArtifactIds, errorCode, retryable, null, null);
    }

    public FileParseUnitSnapshot(Long unitId, FileParseExecutionScope scope, FileParseUnitPlan plan,
            State state, long generation, int attempt, Instant leaseUntil, JsonNode result,
            String resultDigest, List<Long> createdArtifactIds, String errorCode, boolean retryable,
            Integer parentAttempt, FileParseUnitFailure contentFailure) {
        this(unitId, scope, plan, state, generation, attempt, leaseUntil, result, resultDigest,
                createdArtifactIds, errorCode, retryable, parentAttempt, contentFailure, null);
    }

    public FileParseUnitSnapshot {
        if (unitId == null || unitId < 1 || scope == null || plan == null || state == null
                || generation < 0 || attempt < 0) {
            throw new IllegalArgumentException("unit snapshot identity and state are required");
        }
        if (state == State.WAITING_RESOURCE && (nextRunAt == null || leaseUntil != null)) {
            throw new IllegalArgumentException("waiting unit requires a retry time and no execution lease");
        }
        if (state == State.WAITING_NODES && (flowSupervision == null || nextRunAt == null || leaseUntil != null)
                || flowSupervision != null && (flowSupervision.generation() != generation || flowSupervision.attempt() != attempt
                    || !flowSupervision.flow().scope().tenantId().equals(scope.tenantId())
                    || !flowSupervision.flow().scope().sourceAppId().equals(scope.sourceAppId())
                    || plan.kind() == FileParseUnitKind.STRATEGY))
            throw new IllegalArgumentException("unit Flow wait must preserve its exact ROOT/REPAIR supervision");
        result = result == null ? null : result.deepCopy();
        createdArtifactIds = List.copyOf(createdArtifactIds == null ? List.of() : createdArtifactIds);
        if ((parentAttempt != null && (parentAttempt < 1 || plan.parentUnitCode() == null))
                || (plan.parentUnitCode() != null && attempt > 0 && parentAttempt == null)) {
            throw new IllegalArgumentException("attempt lease requires the actual parent attempt fence");
        }
        if (state == State.SUCCEEDED && (result == null || resultDigest == null || resultDigest.isBlank())) {
            throw new IllegalArgumentException("successful unit requires a result and digest");
        }
        if (contentFailure != null && (state != State.FAILED || retryable || contentFailure.evidence() == null
                || !Objects.equals(errorCode, contentFailure.errorCode()) || plan.kind() != FileParseUnitKind.STRATEGY)) {
            throw new IllegalArgumentException("content failure belongs only to a terminal failed strategy unit");
        }
    }

    @Override public JsonNode result() { return result == null ? null : result.deepCopy(); }
}
