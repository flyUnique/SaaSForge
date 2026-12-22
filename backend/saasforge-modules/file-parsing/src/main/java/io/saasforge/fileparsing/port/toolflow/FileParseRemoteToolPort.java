package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;

/** Supplied only by the actual owner invocation; configuration cannot construct a remote dispatch capability. */
@FunctionalInterface
public interface FileParseRemoteToolPort {
    FileParseToolResult invoke(FileParseRemoteTool selected, FileParseToolInput declared);
}
