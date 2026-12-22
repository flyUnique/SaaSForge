package io.saasforge.agent.core.run;

import io.saasforge.agent.core.support.AgentContracts;

import java.util.Objects;

public record AgentOutputEvent(
        Long runId, Long observationId, String attemptId, long sequence, Kind kind, String text) {
    public enum Kind {
        ANSWER_DELTA,
        ANSWER_COMPLETE,
        ABORTED
    }

    public AgentOutputEvent {
        runId = AgentContracts.requirePositiveId(runId, "runId");
        observationId = AgentContracts.requirePositiveId(observationId, "observationId");
        attemptId = AgentContracts.requireNonBlank(attemptId, "attemptId");
        if (!attemptId.matches("[1-9][0-9]{0,18}:[1-9][0-9]{0,8}") || sequence < 1)
            throw new IllegalArgumentException("AGENT_OUTPUT_ID_INVALID");
        Objects.requireNonNull(kind);
        if (text != null && text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 65536)
            throw new IllegalArgumentException("AGENT_OUTPUT_TOO_LARGE");
        if (kind == Kind.ANSWER_DELTA && (text == null || text.isEmpty()))
            throw new IllegalArgumentException("AGENT_OUTPUT_EMPTY");
    }
}
