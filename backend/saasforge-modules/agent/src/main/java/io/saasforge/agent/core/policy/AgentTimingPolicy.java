package io.saasforge.agent.core.policy;

import java.time.Duration;
import java.util.Objects;

public record AgentTimingPolicy(Duration approvalTtl) {
    public AgentTimingPolicy {
        Objects.requireNonNull(approvalTtl, "approvalTtl must not be null");
        if (approvalTtl.isZero() || approvalTtl.isNegative()) {
            throw new IllegalArgumentException("agent approvalTtl must be positive");
        }
    }
}
