package io.saasforge.ai.core;

public enum AiDataClassification {
    PUBLIC,
    INTERNAL,
    CONFIDENTIAL,
    RESTRICTED;

    public boolean isRestricted() {
        return this == RESTRICTED;
    }
}
