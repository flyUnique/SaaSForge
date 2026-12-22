package io.saasforge.agent.application;

import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.support.AgentContracts;

import java.util.Objects;

public record SubmitAgentRunResult(
        Long threadId,
        Long inputMessageId,
        Long runId,
        Long asyncJobId,
        int messageSequence,
        AgentRunStatus status,
        boolean threadCreated,
        boolean idempotentReplay
) {
    public SubmitAgentRunResult {
        threadId = AgentContracts.requirePositiveId(threadId, "threadId");
        inputMessageId = AgentContracts.requirePositiveId(inputMessageId, "inputMessageId");
        runId = AgentContracts.requirePositiveId(runId, "runId");
        asyncJobId = AgentContracts.requirePositiveId(asyncJobId, "asyncJobId");
        messageSequence = AgentContracts.requirePositive(messageSequence, "messageSequence");
        Objects.requireNonNull(status, "status must not be null");
    }
}
