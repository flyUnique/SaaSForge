package io.saasforge.fileparsing.core.workspace;

public enum FileParseCheckpointState {
    OPEN,
    CONFIRMED,
    REJECTED,
    EXPIRED,
    CANCELLED
}
