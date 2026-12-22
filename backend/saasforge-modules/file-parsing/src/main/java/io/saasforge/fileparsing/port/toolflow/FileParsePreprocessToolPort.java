package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;

/** Bound by trusted preparation to one exact registered atomic operation, owner and current child lease. */
@FunctionalInterface
public interface FileParsePreprocessToolPort {
    FileParseToolResult execute(FileParseToolInput input);
}
