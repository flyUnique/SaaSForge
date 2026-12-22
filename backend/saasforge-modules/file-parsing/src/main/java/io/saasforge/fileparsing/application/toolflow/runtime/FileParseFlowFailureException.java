package io.saasforge.fileparsing.application.toolflow.runtime;

import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import java.util.Objects;

/** Preserves the actual failed graph's typed facts for the native owner; this is not a fabricated content proof. */
public final class FileParseFlowFailureException extends FileParseStageExecutionException {
    private final FileParseFlowRunRef flow;
    private final FileParseToolResult.Failure failure;
    private final FileParseFlowRuntimeRecords.FailureSummary summary;
    public FileParseFlowFailureException(FileParseFlowAdvanceResult.Failed result) {
        super(Objects.requireNonNull(result.failure()).code(),result.failure().kind()==FileParseToolResult.FailureKind.TEMPORARY);
        flow=Objects.requireNonNull(result.run());failure=result.failure();summary=Objects.requireNonNull(result.summary());
    }
    public FileParseFlowRunRef flow() {return flow;}
    public FileParseToolResult.Failure failure() {return failure;}
    public FileParseFlowRuntimeRecords.FailureSummary summary() {return summary;}
}
