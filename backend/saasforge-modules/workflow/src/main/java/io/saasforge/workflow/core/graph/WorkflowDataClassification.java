package io.saasforge.workflow.core.graph;

public enum WorkflowDataClassification {
    NORMAL,
    PERSONAL,
    SENSITIVE,
    RESTRICTED;

    public boolean isSensitive() {
        return this == SENSITIVE || this == RESTRICTED;
    }
}
