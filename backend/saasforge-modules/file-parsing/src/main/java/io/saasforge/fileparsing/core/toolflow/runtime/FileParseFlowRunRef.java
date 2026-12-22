package io.saasforge.fileparsing.core.toolflow.runtime;

public record FileParseFlowRunRef(FileParseFlowScope scope, Long runId) {
    public FileParseFlowRunRef { java.util.Objects.requireNonNull(scope); runId=io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.positiveId(runId); }
}
