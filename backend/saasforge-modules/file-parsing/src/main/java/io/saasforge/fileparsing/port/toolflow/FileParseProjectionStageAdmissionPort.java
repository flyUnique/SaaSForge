package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowAdmission;
import java.util.function.Supplier;
import tools.jackson.databind.JsonNode;

@FunctionalInterface
public interface FileParseProjectionStageAdmissionPort {
    FileParseFlowAdmission prepare(FileParseProcessorContext context, Long groupId, Supplier<JsonNode> input);
}
