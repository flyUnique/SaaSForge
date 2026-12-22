package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;

/** Executes one graph for an actual native group under the current Stage receipt. */
@FunctionalInterface
public interface FileParseProjectionStageFlowPort {
    /** Captures a shared coordination frontier once; the returned context stays local to this tick. */
    default FileParseProcessorContext begin(FileParseProcessorContext context) { return context; }
    FileParseQualityFlowProjection.Output execute(FileParseProcessorContext context, FileParseQualityFlowProjection.Input input);
}
