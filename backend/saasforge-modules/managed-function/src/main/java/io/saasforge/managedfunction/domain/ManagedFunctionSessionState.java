package io.saasforge.managedfunction.domain;

public enum ManagedFunctionSessionState {
    CREATING,
    ACTIVE,
    IDLE,
    PAUSED,
    TERMINATING,
    TERMINATED,
    EXPIRED,
    UNKNOWN
}
