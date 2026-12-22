package io.saasforge.fileparsing.application.toolflow.runtime;

import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import java.time.Instant;

public sealed interface FileParseFlowAdvanceResult {
    record Complete(FileParseFlowRunRef run,FileParseFlowRuntimeRecords.Payload output) implements FileParseFlowAdvanceResult { }
    record Pending(FileParseFlowRunRef run,Instant nextRunAt,String reason) implements FileParseFlowAdvanceResult { }
    record BlockedUnknown(FileParseFlowRunRef run) implements FileParseFlowAdvanceResult { }
    record Failed(FileParseFlowRunRef run,FileParseToolResult.Failure failure,FileParseFlowRuntimeRecords.FailureSummary summary) implements FileParseFlowAdvanceResult { }
}
