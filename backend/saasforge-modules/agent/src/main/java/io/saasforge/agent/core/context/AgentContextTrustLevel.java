package io.saasforge.agent.core.context;

public enum AgentContextTrustLevel {
    RELEASE_PUBLISHED,
    EXTERNAL_CONTENT,
    USER_INPUT,
    ASSISTANT_OUTPUT,
    TOOL_RESULT_UNTRUSTED
}
