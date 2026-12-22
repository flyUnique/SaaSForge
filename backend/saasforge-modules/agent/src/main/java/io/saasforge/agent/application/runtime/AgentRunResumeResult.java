package io.saasforge.agent.application.runtime;

public enum AgentRunResumeResult {
    RESUMED,
    RUN_NOT_READY,
    JOB_NOT_WAITING,
    STALE_OR_TERMINAL
}
