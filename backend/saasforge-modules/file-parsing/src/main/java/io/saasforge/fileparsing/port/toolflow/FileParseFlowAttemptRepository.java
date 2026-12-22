package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;

/** All mutations revalidate the real owner under its lock. */
public interface FileParseFlowAttemptRepository {
    io.saasforge.fileparsing.core.toolflow.runtime.AcceptedNodeResult accept(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease lease,
            io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult result);
    io.saasforge.fileparsing.core.toolflow.runtime.AcceptedNodeResult acceptRetryable(
            io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease lease,
            io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult result,
            io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan plan,
            io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor descriptor);
    java.util.Optional<FileParseFlowRuntimeRecords.AttemptSnapshot> find(FileParseFlowRunRef run,Long attemptId);
}
