package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult;

@FunctionalInterface
public interface FileParseUnitExecutor {
    FileParseUnitExecutionResult execute(FileParseUnitPlan plan, FileParseProcessorContext context);
}
