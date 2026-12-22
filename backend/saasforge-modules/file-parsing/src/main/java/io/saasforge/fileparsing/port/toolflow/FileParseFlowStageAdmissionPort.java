package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowAdmission;

/** Resolves the actual owner, exact published stage, trusted manifests and current execution window. */
@FunctionalInterface
public interface FileParseFlowStageAdmissionPort {
    FileParseFlowAdmission prepare(FileParseProcessorContext context);
}
