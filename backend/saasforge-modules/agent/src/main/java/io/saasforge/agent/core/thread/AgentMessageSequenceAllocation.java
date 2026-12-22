package io.saasforge.agent.core.thread;

import io.saasforge.agent.core.support.AgentContracts;

public record AgentMessageSequenceAllocation(Long threadId, int messageSequence, long threadVersionNo) {

    public AgentMessageSequenceAllocation {
        threadId = AgentContracts.requirePositiveId(threadId, "threadId");
        messageSequence = AgentContracts.requirePositive(messageSequence, "messageSequence");
        threadVersionNo = AgentContracts.requirePositive(threadVersionNo, "threadVersionNo");
    }
}
