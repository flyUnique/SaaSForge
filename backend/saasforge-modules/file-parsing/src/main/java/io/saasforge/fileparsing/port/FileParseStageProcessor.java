package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;

import java.util.Set;

public interface FileParseStageProcessor {

    FileParseProcessorDescriptor descriptor();

    default String processorCode() {
        return descriptor().processorCode();
    }

    default String processorVersion() {
        return descriptor().processorVersion();
    }

    default FileParseStageCode stageCode() {
        return descriptor().stageCode();
    }

    default Set<FileParseExecutionTarget> allowedTargets() {
        return descriptor().supportedTargets();
    }

    default boolean skippable() {
        return descriptor().skippable();
    }

    long maximumInputBytes();

    long maximumOutputBytes();

    FileParseProcessorResult execute(FileParseProcessorContext context);
}
