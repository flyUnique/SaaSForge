package io.saasforge.im.core;


public enum ImAgentState {
    RUNNING, WAITING_APPROVAL, CANCEL_REQUESTED, SUCCEEDED, FAILED, CANCELLED;
    public boolean terminal() { return this == SUCCEEDED || this == FAILED || this == CANCELLED; }
}
