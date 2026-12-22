package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;

/** Reads immutable native metadata only, with no file/network/provider IO. Missing confidence remains absent; Tool JSON cannot grant provenance. */
@FunctionalInterface
public interface FileParseFlowQualityEvidencePort {
    FileParseFlowRuntimeRecords.QualityEvidence observed(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.AttemptSnapshot attempt,FileParseToolResult result);
    default FileParseFlowRuntimeRecords.QualityEvidence observedFromFacts(FileParseFlowRuntimeRecords.FlowRunSnapshot run,
            FileParseFlowRuntimeRecords.AttemptSnapshot attempt,FileParseToolResult result,
            java.util.List<FileParseFlowRuntimeRecords.DecisionSnapshot> originalDecisions) {
        return observed(run,attempt,result);
    }
}
