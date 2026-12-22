package io.saasforge.agent.adapter.agentscope.tool;

import io.agentscope.core.tool.ToolSuspendException;

/** Suspension prevents the SDK from asking the model to retry an uncertain side effect. */
public final class AgentToolOutcomeUnknownException extends ToolSuspendException {
    private final Long toolCallId;

    public AgentToolOutcomeUnknownException(Long toolCallId) {
        super("AGENT_TOOL_OUTCOME_UNKNOWN");
        this.toolCallId = toolCallId;
    }

    public Long toolCallId() {
        return toolCallId;
    }
}
