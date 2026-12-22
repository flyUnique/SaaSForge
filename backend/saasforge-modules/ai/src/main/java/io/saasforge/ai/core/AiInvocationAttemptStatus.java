package io.saasforge.ai.core;

public enum AiInvocationAttemptStatus {
    RUNNING,
    SUCCEEDED,
    RETRYABLE_FAILED,
    FAILED,
    OUTCOME_UNKNOWN
}
