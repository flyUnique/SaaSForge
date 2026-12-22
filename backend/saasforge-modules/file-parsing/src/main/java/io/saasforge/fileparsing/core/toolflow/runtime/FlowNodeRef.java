package io.saasforge.fileparsing.core.toolflow.runtime;

public record FlowNodeRef(FileParseFlowRunRef run, Long nodeId) {
    public FlowNodeRef { java.util.Objects.requireNonNull(run); nodeId=io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.positiveId(nodeId); }
}
