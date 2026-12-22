package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;

@FunctionalInterface
public interface ManagedFunctionStageExecutorPort {

    FileParseProcessorResult execute(FileParseProcessorContext context);

    default FileParseProcessorResult execute(ManagedFunctionStageExecutionContext context) {
        return execute(context.processorContext());
    }
}
