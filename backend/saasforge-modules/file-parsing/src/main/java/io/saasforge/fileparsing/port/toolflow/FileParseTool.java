package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;

public interface FileParseTool {
    FileParseToolDescriptor descriptor();
    FileParseToolResult execute(FileParseToolInput input, FileParseToolExecutionContext execution);
}
