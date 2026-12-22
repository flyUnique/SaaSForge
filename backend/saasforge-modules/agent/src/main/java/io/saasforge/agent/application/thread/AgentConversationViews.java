package io.saasforge.agent.application.thread;

import io.saasforge.agent.application.query.AgentRuntimeViews;
import io.saasforge.agent.core.run.AgentExecutionPurpose;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.run.AgentRunStepType;
import java.util.List;
import tools.jackson.databind.JsonNode;

public final class AgentConversationViews {
    private AgentConversationViews() {}

    public record Head(
            Long threadId, AgentExecutionPurpose executionPurpose, Long lastMessageSequence, String cursor,
            String continuationBlockCode,
            boolean assistantSourceUnavailable, boolean approvalReadAllowed, Turn latestRun) {}

    public record Turn(
            Long runId, Long inputMessageId, Long finalMessageId, AgentRunStatus status,
            AgentRunStepType phase, String safeErrorCode, List<Long> approvalIds) {
        public Turn {
            approvalIds = List.copyOf(approvalIds);
        }
    }

    public record Message(AgentRuntimeViews.MessageSummary summary, JsonNode content) {}

    public record Snapshot(
            Head head, List<Message> messages, List<Turn> runs, Long nextBeforeSequenceExclusive,
            boolean assistantContentUnavailable) {
        public Snapshot {
            messages = List.copyOf(messages);
            runs = List.copyOf(runs);
        }
    }
}
