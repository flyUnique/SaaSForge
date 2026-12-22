package io.saasforge.agent.application.runtime;

import io.saasforge.agent.core.run.AgentRun;

import java.util.Objects;

public record AgentRunCancellationResult(AgentRun run, boolean changed) {
    public AgentRunCancellationResult {
        Objects.requireNonNull(run, "run must not be null");
    }
}
