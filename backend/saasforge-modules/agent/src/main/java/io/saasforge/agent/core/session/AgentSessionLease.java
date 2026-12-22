package io.saasforge.agent.core.session;

import io.saasforge.agent.core.support.AgentContracts;

import java.time.Instant;
import java.util.Objects;

public record AgentSessionLease(
        Long sessionId,
        AgentSessionKey key,
        Long runId,
        Long asyncJobId,
        long fence,
        Instant expiresAt) {
    public AgentSessionLease {
        sessionId = AgentContracts.requirePositiveId(sessionId, "sessionId");
        Objects.requireNonNull(key, "key");
        runId = AgentContracts.requirePositiveId(runId, "runId");
        asyncJobId = AgentContracts.requirePositiveId(asyncJobId, "asyncJobId");
        if (fence <= 0) throw new IllegalArgumentException("fence must be positive");
        Objects.requireNonNull(expiresAt, "expiresAt");
    }
}
