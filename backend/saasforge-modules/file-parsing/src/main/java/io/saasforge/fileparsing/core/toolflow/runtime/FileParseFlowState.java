package io.saasforge.fileparsing.core.toolflow.runtime;

public enum FileParseFlowState {
    RUNNING, WAITING, BLOCKED_UNKNOWN, SUCCEEDED, FAILED, CANCELLED;
    public boolean terminal() { return this == SUCCEEDED || this == FAILED || this == CANCELLED; }
}
