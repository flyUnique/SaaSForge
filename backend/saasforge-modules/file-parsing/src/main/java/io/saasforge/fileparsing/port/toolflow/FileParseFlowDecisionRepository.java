package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;

/** All mutations revalidate the real owner under its lock. */
public interface FileParseFlowDecisionRepository {
    FileParseFlowRuntimeRecords.DecisionSnapshot append(io.saasforge.fileparsing.core.toolflow.runtime.FlowDecision decision);
    java.util.List<FileParseFlowRuntimeRecords.DecisionSnapshot> list(FileParseFlowRunRef run,Long nodeId);
}
