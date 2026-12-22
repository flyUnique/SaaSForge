package io.saasforge.fileparsing.core.toolflow.runtime;

public enum FileParseFlowNodeState {
    PENDING, READY, RUNNING, WAITING_RESOURCE, WAITING_RETRY, WAITING_CALLBACK, BLOCKED_UNKNOWN,
    SUCCEEDED, FAILED, CANCELLED, NOT_SELECTED;
    public boolean terminal() { return this == SUCCEEDED || this == FAILED || this == CANCELLED || this == NOT_SELECTED; }
}
