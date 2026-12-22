package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowAdmission;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;

/** Native mandatory actions surround the configurable graph; never exported as removable tools. */
public interface FileParseStageContract {
    FileParseStageCode stageCode();
    FileParseFlowAdmission prepare(FileParseProcessorContext context);
    /** Group coordinators retain the real Stage receipt and use an explicit native group slot. */
    default FileParseFlowAdmission prepareProjection(FileParseProcessorContext context, Long groupId,
            java.util.function.Supplier<tools.jackson.databind.JsonNode> input) {
        throw new IllegalStateException("FLOW_GROUP_STAGE_CONTRACT_UNAVAILABLE");
    }
    FileParseProcessorResult finish(FileParseProcessorContext context, FileParseFlowProof proof, FileParseToolResult output);
}
