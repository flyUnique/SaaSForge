package io.saasforge.agent.core.policy;

import java.time.Duration;
import java.util.Objects;

public record AgentRetentionPolicy(
        Duration messageContent,
        Duration toolArguments,
        Duration toolResult,
        Duration approvalFrozenArguments
) {
    public AgentRetentionPolicy {
        messageContent = requirePositive(messageContent, "messageContent");
        toolArguments = requirePositive(toolArguments, "toolArguments");
        toolResult = requirePositive(toolResult, "toolResult");
        approvalFrozenArguments = requirePositive(approvalFrozenArguments, "approvalFrozenArguments");
    }

    private static Duration requirePositive(Duration duration, String field) {
        Objects.requireNonNull(duration, field + " must not be null");
        if (duration.isZero() || duration.isNegative()) {
            throw new IllegalArgumentException("agent " + field + " must be positive");
        }
        return duration;
    }
}
