package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;

/** All mutations revalidate the real owner under its lock. */
public interface FileParseFlowRunRepository {
    FileParseFlowRuntimeRecords.FlowRunSnapshot freeze(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner owner,
            io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan plan,
            io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot input,
            io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow window);
    java.util.Optional<FileParseFlowRuntimeRecords.FlowRunSnapshot> find(FileParseFlowRunRef run);
    /** Exact historical logical slot; this read grants no live execution authority. */
    java.util.Optional<FileParseFlowRuntimeRecords.FlowRunSnapshot> findOwned(
            io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner owner);
    /** Bounded scoped historical reads for the actual Golden Case; no current-lease impersonation. */
    java.util.List<FileParseFlowRuntimeRecords.FlowRunSnapshot> debugCase(
            io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope scope,Long debugRunId,Long runCaseId,long afterId,int limit);
    FileParseFlowRuntimeRecords.FlowRunSnapshot adoptWindow(FileParseFlowRunRef run,
            io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan plan,
            io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow window);
    io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow currentWindow(FileParseFlowRunRef run);
    FileParseFlowRuntimeRecords.Budget reserve(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner owner, FileParseFlowRuntimeRecords.Budget delta);
}
