package io.saasforge.workflow.core.graph;

import java.util.Objects;

public record WorkflowDataField(
        String path,
        WorkflowDataType type,
        WorkflowDataType elementType,
        boolean required,
        boolean nullable,
        WorkflowDataClassification classification,
        boolean exposable,
        boolean writable
) {

    public WorkflowDataField {
        WorkflowDataPathSupport.parseRelative(path, "path");
        Objects.requireNonNull(type, "type must not be null");
        Objects.requireNonNull(classification, "classification must not be null");
        if (type == WorkflowDataType.LIST) {
            Objects.requireNonNull(elementType, "LIST elementType must not be null");
        } else if (elementType != null) {
            throw new IllegalArgumentException("only LIST may have an elementType");
        }
    }
}
