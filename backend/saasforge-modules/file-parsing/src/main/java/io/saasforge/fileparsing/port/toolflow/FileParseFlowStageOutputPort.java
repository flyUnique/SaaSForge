package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;

/** Independent verified projection/source acceptance, with no native effect dispatch. */
@FunctionalInterface
public interface FileParseFlowStageOutputPort {
    FileParseProcessorResult accept(FileParseProcessorContext context, FileParseFlowProof proof, FileParseToolResult output);
}
