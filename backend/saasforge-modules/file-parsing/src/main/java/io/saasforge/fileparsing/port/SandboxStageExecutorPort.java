package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;

@FunctionalInterface
public interface SandboxStageExecutorPort {

    FileParseProcessorResult execute(FileParseProcessorContext context);
}
