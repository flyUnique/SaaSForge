package io.saasforge.agent.core.session;

/** A stale execution or revision is terminal for this attempt; never retry it as an overwrite. */
public final class AgentSessionConflictException extends IllegalStateException {
    public AgentSessionConflictException() {
        super("AGENT_SESSION_CONFLICT");
    }
}
