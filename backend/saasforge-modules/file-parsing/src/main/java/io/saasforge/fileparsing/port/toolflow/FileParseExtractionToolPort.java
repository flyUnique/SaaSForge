package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;

/** Bound to one frozen extraction capability, current ROOT/page and actual execution lease. */
@FunctionalInterface
public interface FileParseExtractionToolPort { FileParseToolResult execute(FileParseToolInput input); }
