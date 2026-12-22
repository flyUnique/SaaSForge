package io.saasforge.agent.application;

import io.saasforge.agent.core.run.AgentRunReplay;

public record AgentRunReplayResult(AgentRunReplay replay, SubmitAgentRunResult submission) {
}
