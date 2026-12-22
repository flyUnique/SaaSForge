package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;

/** Joins the current DB transaction; durable native job submission, with external triggering only after commit. */
@FunctionalInterface
public interface FileParseFlowNodeSchedulingPort {
    Long ensureNodeJob(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node);
}
